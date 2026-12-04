package com.acestep.mobile;

import java.nio.charset.StandardCharsets;

final class HeartMuLaEngine {
    static { System.loadLibrary("heartmulaengine"); }
    static int run(String request,String logPath) {
        return runNative(request.getBytes(StandardCharsets.UTF_8),logPath);
    }
    private static native int runNative(byte[] request,String logPath);
    static native void cancel();
    private HeartMuLaEngine() {}
}
