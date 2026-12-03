package com.acestep.mobile;

import android.content.Context;

/** Settings shared by every model family. */
final class GenerationSettings {
    private static final String PREFS = "generation_settings";
    private static final String PREVIEW = "live_preview";
    static boolean previewEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREVIEW, true);
    }
    static void setPreviewEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PREVIEW, enabled).apply();
    }
    private GenerationSettings() {}
}
