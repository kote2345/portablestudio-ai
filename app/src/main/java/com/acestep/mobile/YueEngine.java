package com.acestep.mobile;

final class YueEngine {
    static { System.loadLibrary("yueengine"); }
    static native int run(String[] arguments, String logPath);
    static native void cancel();
    static native void setThreads(int threads);
    static native void setPreviewPath(String path);
    static native String logTail();
}
