package com.regionhook.app.patch;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Serves the Liquid Glass config. The dock hook queries
 * content://com.regionhook.app.liquidglass.prefs/config for its settings; Region Hook
 * answers it from the iOS 27 look toggle in Settings → Liquid Glass.
 */
public final class LiquidGlassProvider extends ContentProvider {
    private static final String PREFS = "liquid_glass_config";

    @Override public boolean onCreate() { return true; }

    private SharedPreferences prefs() {
        Context context = getContext();
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        SharedPreferences prefs = prefs();
        if ("set_config".equals(method)) {
            if (prefs != null && extras != null) {
                SharedPreferences.Editor e = prefs.edit();
                for (String k : extras.keySet()) e.putBoolean(k, extras.getBoolean(k, false));
                e.apply();
            }
            Context context = getContext();
            if (context != null) {
                context.getContentResolver().notifyChange(
                        Uri.parse("content://com.regionhook.app.liquidglass.prefs/config"), null);
            }
            return new Bundle();
        }
        if ("get_config".equals(method)) {
            Bundle bundle = new Bundle();
            bundle.putBoolean("enabled", true);
            bundle.putFloat("blur_radius_dp", 14f);
            bundle.putFloat("bar_opacity", 0.24f);
            bundle.putFloat("refraction_intensity", 1.0f);
            bundle.putBoolean("chromatic_aberration", prefs != null ? prefs.getBoolean("chromatic_aberration", true) : true);
            bundle.putBoolean("mercury_stretch", prefs != null ? prefs.getBoolean("mercury_stretch", true) : true);
            bundle.putBoolean("use_native_icons", prefs != null ? prefs.getBoolean("use_native_icons", true) : true);
            bundle.putBoolean("use_profile_avatar", prefs != null ? prefs.getBoolean("use_profile_avatar", true) : true);
            bundle.putFloat("bottom_offset_dp", 52f);
            bundle.putBoolean("haptic_feedback", prefs != null ? prefs.getBoolean("haptic_feedback", true) : true);
            bundle.putInt("badge_mode", 0);
            bundle.putFloat("badge_intro_seconds", 3.0f);
            bundle.putBoolean("liquid_top_bar", prefs != null ? prefs.getBoolean("liquid_top_bar", false) : false);
            bundle.putBoolean("liquid_seek_bar", prefs != null ? prefs.getBoolean("liquid_seek_bar", true) : true);
            bundle.putInt("nav_bar_position", 1);
            return bundle;
        }
        return null;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
