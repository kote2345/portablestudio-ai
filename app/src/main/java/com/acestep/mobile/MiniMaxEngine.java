package com.acestep.mobile;

final class MiniMaxEngine {
    static { System.loadLibrary("minimaxengine"); }
    static native int run(String[] arguments,String logPath,int threads);
    static native void cancel();
    private MiniMaxEngine() {}
}
