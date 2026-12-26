package com.scanpro.smartyt.core;

import android.content.Context;
import android.content.SharedPreferences;

public class AppPrefs {
    public static final String PREFS_NAME = "smartyt_prefs";
    public static final String KEY_AUTOPLAY = "pref_autoplay_next";
    public static final String KEY_DEFAULT_QUALITY = "pref_default_quality"; // 0=Auto, 1080, 720, 480, 360, -1=Audio saja

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isAutoplayEnabled(Context ctx) {
        return sp(ctx).getBoolean(KEY_AUTOPLAY, true);
    }

    public static void setAutoplayEnabled(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean(KEY_AUTOPLAY, enabled).apply();
    }

    public static int getDefaultQuality(Context ctx) {
        return sp(ctx).getInt(KEY_DEFAULT_QUALITY, 0);
    }

    public static void setDefaultQuality(Context ctx, int maxHeight) {
        sp(ctx).edit().putInt(KEY_DEFAULT_QUALITY, maxHeight).apply();
    }

    public static String qualityLabel(int maxHeight) {
        if (maxHeight == -1) return "Audio saja";
        if (maxHeight <= 0) return "Auto (Terbaik <=1080p)";
        return maxHeight + "p";
    }
}