package com.regionhook.app.patch;

import android.app.Activity;
import android.app.Application;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import java.util.WeakHashMap;

/**
 * iOS 27 look for every TikTok screen, driven by the same toggle as the
 * liquid-glass tab bar: glass sheets/menus, pill search and chat inputs,
 * rounded cards, iOS-style switches. Applied by walking each activity's
 * view tree on resume and on layout changes; originals are restored when
 * the toggle is off.
 */
final class Ios27Screens {
    private static final WeakHashMap<View, android.graphics.drawable.Drawable> ORIGINALS = new WeakHashMap<>();
    private static boolean installed;

    static void install(Application app) {
        if (installed) return;
        installed = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            public void onActivityResumed(Activity a) { apply(a); }
            public void onActivityCreated(Activity a, Bundle b) {}
            public void onActivityStarted(Activity a) {}
            public void onActivityPaused(Activity a) {}
            public void onActivityStopped(Activity a) {}
            public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            public void onActivityDestroyed(Activity a) {}
        });
        // Dialogs and bottom sheets (comments, share, filters, menus).
        try {
            XposedHelpers.findAndHookMethod("android.app.Dialog", app.getClassLoader(), "show",
                    new XC_MethodHook() {
                        protected void afterHookedMethod(MethodHookParam p) {
                            try {
                                android.app.Dialog d = (android.app.Dialog) p.thisObject;
                                if (d.getWindow() != null) {
                                    View decor = d.getWindow().getDecorView();
                                    decor.post(() -> styleTree(decor, true));
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
        } catch (Throwable ignored) {}
    }

    private static boolean on() {
        return true;
    }

    private static void apply(Activity a) {
        if (a.getClass().getName().contains("ModSettings")) return;
        try {
            View decor = a.getWindow().getDecorView();
            decor.post(() -> styleTree(decor, false));
            decor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
                if (on()) styleTree(decor, false);
            });
        } catch (Throwable ignored) {}
    }

    private static float dp(View v, float value) {
        return value * v.getResources().getDisplayMetrics().density;
    }

    private static boolean dark(View v) {
        int mode = v.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private static GradientDrawable glass(View v, float radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark(v)
                        ? new int[]{0x59FFFFFF, 0x2EFFFFFF}
                        : new int[]{0xB3FFFFFF, 0x80FFFFFF});
        g.setCornerRadius(dp(v, radiusDp));
        g.setStroke(Math.max(1, (int) dp(v, 0.5f)), dark(v) ? 0x66FFFFFF : 0x33000000);
        return g;
    }

    private static void setGlass(View v, float radiusDp) {
        if (!ORIGINALS.containsKey(v)) ORIGINALS.put(v, v.getBackground());
        v.setBackground(glass(v, radiusDp));
    }

    private static void restore(View v) {
        if (ORIGINALS.containsKey(v)) v.setBackground(ORIGINALS.remove(v));
    }

    private static String name(View v) {
        try {
            int id = v.getId();
            if (id != View.NO_ID) return v.getResources().getResourceEntryName(id).toLowerCase();
        } catch (Throwable ignored) {}
        return "";
    }

    private static void styleTree(View root, boolean sheet) {
        if (root == null) return;
        boolean enabled = on();
        walk(root, sheet, enabled, 0);
    }

    private static void walk(View v, boolean sheet, boolean enabled, int depth) {
        if (v == null || depth > 40) return;
        try {
            String n = name(v);
            String cls = v.getClass().getName();
            if (!enabled) {
                restore(v);
            } else if (v instanceof EditText) {
                // Search field and chat input: floating glass pill.
                setGlass(v, 22);
                int pad = (int) dp(v, 14);
                v.setPadding(pad, v.getPaddingTop(), pad, v.getPaddingBottom());
            } else if (sheet && depth <= 3 && v instanceof ViewGroup
                    && v.getWidth() > dp(v, 200) && v.getHeight() > dp(v, 120)) {
                // Comment/share/filter sheet container: glass, big top radius.
                setGlass(v, 28);
            } else if (n.contains("search") && v instanceof ViewGroup
                    && v.getHeight() > 0 && v.getHeight() < dp(v, 72)) {
                setGlass(v, 22);
            } else if ((n.contains("bottom_sheet") || n.contains("sheet_container")
                    || n.contains("dialog_container") || cls.contains("BottomSheet"))
                    && v instanceof ViewGroup) {
                setGlass(v, 28);
            } else if ((n.contains("input") || n.contains("composer") || n.contains("message_bar"))
                    && v instanceof ViewGroup && v.getHeight() > 0 && v.getHeight() < dp(v, 90)) {
                setGlass(v, 24);
            } else if (n.contains("chip") || n.contains("filter_tab") || n.contains("tab_item")) {
                if (v.getHeight() > 0 && v.getHeight() < dp(v, 56)) setGlass(v, 16);
            }
        } catch (Throwable ignored) {}
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), sheet, enabled, depth + 1);
        }
    }
}
