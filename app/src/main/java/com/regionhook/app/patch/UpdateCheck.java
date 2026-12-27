package com.regionhook.app.patch;

import android.content.Context;

/** Update checking removed in the merged Region Hook build. */
final class UpdateCheck {
    static final class Result {
        final boolean newer;
        final int versionCode;
        final String versionName;
        final String url;

        Result(boolean newer, int versionCode, String versionName, String url) {
            this.newer = newer;
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.url = url;
        }
    }

    interface Callback {
        void onDone(Result result);
    }

    private UpdateCheck() { }

    static void maybeCheck(Context context) {
    }

    static void checkAsync(Callback callback) {
        if (callback != null) callback.onDone(null);
    }

    static String availableVersion() {
        return "";
    }

    static String availableUrl() {
        return "";
    }
}
