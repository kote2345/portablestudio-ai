package com.acestep.mobile;

final class LevoEngine {
    static { System.loadLibrary("levoengine"); }
    static native String run(String lm,String flow,String vae,String caption,String lyrics,
                             String output,String logPath,int seconds,int steps,long seed,float cfg,float flowCfg,float temperature,int threads,
                             boolean npu,String npuPath);
    static native void cancel();
    static native void setPreviewPath(String path);
    static native String status();
    static native String smoke();
}
