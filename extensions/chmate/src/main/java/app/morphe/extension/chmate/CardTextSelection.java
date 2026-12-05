package app.morphe.extension.chmate;

import android.os.SystemClock;
import android.widget.TextView;
import java.util.WeakHashMap;

/** Keeps the tapped text in place while 242 starts native text selection. */
public final class CardTextSelection {
    private static final long STARTUP_WINDOW_MS = 350;
    private static final WeakHashMap<TextView, Long> STARTING = new WeakHashMap<>();

    public static void begin(Object object) {
        if (object instanceof TextView) {
            STARTING.put((TextView) object, SystemClock.uptimeMillis() + STARTUP_WINDOW_MS);
        }
    }

    public static boolean suppressScroll(Object object) {
        if (!(object instanceof TextView)) return false;
        Long until = STARTING.get(object);
        if (until == null) return false;
        if (SystemClock.uptimeMillis() <= until) return true;
        STARTING.remove(object);
        return false;
    }

    private CardTextSelection() {}
}
