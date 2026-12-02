#pragma once

#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "levo-android-threads.h"
#include <algorithm>
#include <atomic>
#include <cstdio>
#include <memory>
#include <stdexcept>
#include <string>

// Keep the fallback backend (and its CPU worker pool) alive across graphs
// owned by one session/decoder. Do not share it between concurrent engines.
class levo_android_fallback {
    ggml_backend_t cpu_ = nullptr;
public:
    levo_android_fallback() = default;
    levo_android_fallback(const levo_android_fallback &) = delete;
    levo_android_fallback & operator=(const levo_android_fallback &) = delete;
    ~levo_android_fallback() { if (cpu_) ggml_backend_free(cpu_); }
    ggml_backend_t get(ggml_backend_t primary) {
        if (std::string(ggml_backend_name(primary)).rfind("HTP", 0) != 0) return nullptr;
        if (!cpu_) {
            cpu_ = ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU, nullptr);
            if (!cpu_) throw std::runtime_error("Cannot initialize LeVo CPU fallback");
        }
        levo_android_set_threads(cpu_);
        return cpu_;
    }
};

// One workspace per KV session, used only for single-token decode graphs.
// Reset routing between graphs while retaining scheduler allocation buffers.
class levo_android_decode_workspace {
    ggml_backend_sched_t scheduler_ = nullptr;
    size_t capacity_ = 0;
public:
    levo_android_decode_workspace() = default;
    levo_android_decode_workspace(const levo_android_decode_workspace &) = delete;
    levo_android_decode_workspace & operator=(const levo_android_decode_workspace &) = delete;
    ~levo_android_decode_workspace() { if (scheduler_) ggml_backend_sched_free(scheduler_); }
    ggml_backend_sched_t get(ggml_backend_t primary, ggml_backend_t cpu, size_t capacity) {
        if (!scheduler_ || capacity > capacity_) {
            if (scheduler_) ggml_backend_sched_free(scheduler_);
            ggml_backend_t backends[] = {primary, cpu};
            scheduler_ = ggml_backend_sched_new(backends, nullptr, 2, capacity, false, true);
            capacity_ = capacity;
        }
        if (scheduler_) ggml_backend_sched_reset(scheduler_);
        return scheduler_;
    }
};

// Preserve the upstream direct CPU path. For Hexagon, allocate and compute
// each graph through a scheduler so unsupported ops can run on CPU.
class levo_android_graph {
    ggml_backend_t primary_;
    ggml_backend_t cpu_ = nullptr;
    ggml_backend_sched_t scheduler_ = nullptr;
    ggml_gallocr_t allocator_ = nullptr;
    bool owns_cpu_ = false;
    bool owns_scheduler_ = true;
public:
    explicit levo_android_graph(ggml_backend_t primary, ggml_cgraph * graph,
                                ggml_backend_t fallback = nullptr,
                                levo_android_decode_workspace * workspace = nullptr) : primary_(primary) {
        if (!primary || !graph) throw std::runtime_error("Invalid GGML backend or graph");
        const char * name = ggml_backend_name(primary);
        if (name && std::string(name).rfind("HTP", 0) == 0) {
            cpu_ = fallback ? fallback : ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU, nullptr);
            owns_cpu_ = !fallback;
            if (!cpu_) throw std::runtime_error("Cannot initialize LeVo CPU fallback");
            levo_android_set_threads(cpu_);
            ggml_backend_t backends[] = {primary_, cpu_};
            const size_t capacity = std::max<size_t>(GGML_DEFAULT_GRAPH_SIZE,
                static_cast<size_t>(ggml_graph_n_nodes(graph))*2+1024);
            owns_scheduler_ = workspace == nullptr;
            scheduler_ = workspace ? workspace->get(primary_, cpu_, capacity) :
                ggml_backend_sched_new(backends, nullptr, 2, capacity, false, true);
            // DSP repeat rejects extended buffers. Model weights may reside
            // in one such buffer even when the repeated tensor is very small.
            // Keep this workaround local to LeVo, not the shared backend.
            if (scheduler_) for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
                ggml_tensor * node = ggml_graph_node(graph, i);
                ggml_tensor * source = node->src[0];
                while (source && source->view_src) source = source->view_src;
                if (node->op == GGML_OP_REPEAT && source && source->buffer &&
                    ggml_backend_buffer_get_usage(source->buffer) == GGML_BACKEND_BUFFER_USAGE_WEIGHTS)
                    ggml_backend_sched_set_tensor_backend(scheduler_, node, cpu_);
            }
            if (!scheduler_ || !ggml_backend_sched_alloc_graph(scheduler_, graph)) {
                if (scheduler_) {
                    if (owns_scheduler_) ggml_backend_sched_free(scheduler_);
                    else ggml_backend_sched_reset(scheduler_);
                }
                if (owns_cpu_) ggml_backend_free(cpu_);
                scheduler_=nullptr;cpu_=nullptr;
                throw std::runtime_error("Cannot allocate LeVo HTP/CPU graph");
            }
            int htp = 0, cpu = 0;
            for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
                ggml_backend_t assigned=ggml_backend_sched_get_tensor_backend(scheduler_,ggml_graph_node(graph,i));
                if (assigned == primary_) ++htp;
                else if (assigned == cpu_) ++cpu;
            }
            static std::atomic<unsigned> graphCount{0};
            unsigned count=++graphCount;
            if(count<=10 || count%100==0)
                fprintf(stderr,"[LeVo] HTP/CPU graph %u: HTP nodes %d, CPU nodes %d, splits %d\n",
                    count,htp,cpu,ggml_backend_sched_get_n_splits(scheduler_));
        } else {
            allocator_=ggml_gallocr_new(ggml_backend_get_default_buffer_type(primary_));
            if (!allocator_ || !ggml_gallocr_alloc_graph(allocator_, graph)) {
                if (allocator_) ggml_gallocr_free(allocator_);
                allocator_=nullptr;
                throw std::runtime_error("Cannot allocate LeVo GGML graph");
            }
        }
    }
    ~levo_android_graph() {
        if (scheduler_) {
            if (owns_scheduler_) ggml_backend_sched_free(scheduler_);
            else ggml_backend_sched_reset(scheduler_);
        }
        if (cpu_ && owns_cpu_) ggml_backend_free(cpu_);
        if (allocator_) ggml_gallocr_free(allocator_);
    }
    levo_android_graph(const levo_android_graph &) = delete;
    levo_android_graph & operator=(const levo_android_graph &) = delete;
    ggml_status compute(ggml_cgraph * graph) {
        if (!scheduler_) return ggml_backend_graph_compute(primary_, graph);
        // The synchronous scheduler API already synchronizes every backend.
        return ggml_backend_sched_graph_compute(scheduler_, graph);
    }
};
