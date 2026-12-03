package com.acestep.mobile;

final class Engine {
    static { System.loadLibrary("acestep"); }
    static native int run(String models, String request, boolean synth, int threads, String device, int flags, int nodes, int chunk, int overlap);
    static native void prepare();
    static native void setLogPath(String path);
    static native void setPreviewPath(String path);
    static native void setNpuPath(String path);
    static native void setAdaptersPath(String path);
    static native void setSourcePath(String path);
    static native void setReferencePath(String path);
    static native void cancel();
    static native String logTail();
}
