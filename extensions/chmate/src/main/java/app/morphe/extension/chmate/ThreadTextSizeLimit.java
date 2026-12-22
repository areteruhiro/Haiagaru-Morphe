package app.morphe.extension.chmate;

import android.content.Context;

public final class ThreadTextSizeLimit {
    static final String KEY = "threadTextSizeMaximum50";

    private ThreadTextSizeLimit() {}

    public static float maximum(float original) {
        Context context = Haiagaru.applicationContextForExtension();
        if (context == null) return original;
        return context.getSharedPreferences(Haiagaru.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY, true) ? 50f : original;
    }
}
