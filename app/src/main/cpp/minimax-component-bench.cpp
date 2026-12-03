// Diagnostic binary; not packaged in the application.
#include "qwen3-lm.h"
#include "depth-decoder.h"
#include "dit.h"
#include "vae.h"
#include "timer.h"
#include <random>
#include <string>
#include <vector>

int main(int argc,char ** argv){
    if(argc!=4){fprintf(stderr,"usage: bench lm|depth|dit|vae model.gguf device\n");return 1;}
    if(!backend_set_device(argv[3]))return 1;
    const std::string component=argv[1];
    std::mt19937 rng(42);
    std::uniform_real_distribution<float> dist(-.1f,.1f);
    auto input=[&](size_t n){std::vector<float> v(n);for(float & x:v)x=dist(rng);return v;};
    Timer total;
    if(component=="lm"){
        Qwen3LM lm;
        if(!qw3lm_load(&lm,argv[2],512,2))return 2;
        std::vector<int> tokens(32,100),sets{0,1};
        std::vector<float> logits((size_t)2*lm.cfg.vocab_size),hidden((size_t)2*lm.cfg.hidden_size);
        auto embeddings=input((size_t)2*lm.cfg.hidden_size);
        qw3lm_forward(&lm,tokens.data(),32,0,logits.data(),nullptr,hidden.data());
        qw3lm_forward(&lm,tokens.data(),32,1,logits.data(),nullptr,hidden.data());
        for(int i=0;i<6;i++){Timer t;
            qw3lm_forward_batch(&lm,nullptr,sets.data(),2,logits.data(),0,0,embeddings.data(),hidden.data());
            fprintf(stderr,"[Bench] lm iteration=%d ms=%.3f\n",i,t.ms());
        }
        qw3lm_free(&lm);
    }else if(component=="depth"){
        DepthDecoder model={};if(!model.load(argv[2]))return 2;
        auto seq=input(2*2*4096);std::vector<float> u(7,.4f),hidden(7*4096);int codes[7];
        for(int i=0;i<6;i++){Timer t;
            if(!model.forward_frame(seq.data(),u.data(),1.0f,50,1,codes,hidden.data()))return 3;
            fprintf(stderr,"[Bench] depth iteration=%d ms=%.3f\n",i,t.ms());
        }
        model.free();
    }else if(component=="dit"){
        DiT model={};if(!model.load(argv[2]))return 2;
        const int T=430,B=2;auto x=input(T*B*128),cond=input(T*B*2048);std::vector<float> v(x.size());
        for(int i=0;i<4;i++){Timer t;
            if(!model.forward(x.data(),cond.data(),T,B,.5f,v.data()))return 3;
            fprintf(stderr,"[Bench] dit iteration=%d ms=%.3f\n",i,t.ms());
        }
        model.free();
    }else if(component=="vae"){
        FlowVAE model={};if(!model.load(argv[2]))return 2;
        auto latent=input(430*128);std::vector<float> audio;
        for(int i=0;i<3;i++){Timer t;
            if(!model.decode(latent,430,audio))return 3;
            fprintf(stderr,"[Bench] vae iteration=%d ms=%.3f\n",i,t.ms());
        }
        if(const char * path=std::getenv("MM3_BENCH_OUTPUT")){
            FILE * out=fopen(path,"wb");
            if(!out)return 4;
            fwrite(audio.data(),sizeof(float),audio.size(),out);fclose(out);
        }
        model.free();
    }else return 1;
    fprintf(stderr,"[Bench] %s total_ms=%.3f\n",component.c_str(),total.ms());
    return 0;
}
