package app.morphe.extension.chmate;

import android.os.SystemClock;
import android.text.TextUtils;
import java.lang.ref.WeakReference;
import android.view.View;
import android.view.ViewParent;
import android.widget.TextView;
import java.util.WeakHashMap;

/** Keep native focus/rectangle reveals from moving a response during text selection. */
public final class CardTextSelection {
    private static final long STARTUP_WINDOW_MS = 350;
    private static final WeakHashMap<TextView, Selection> ACTIVE = new WeakHashMap<>();

    private static final class Selection {
        WeakReference<CharSequence> text;
        final long until = SystemClock.uptimeMillis() + STARTUP_WINDOW_MS;
        boolean started;

        Selection(TextView view) {
            text = new WeakReference<>(view.getText());
        }
    }

    public static void begin(Object object) {
        if (object instanceof TextView) {
            TextView view = (TextView) object;
            ACTIVE.put(view, new Selection(view));
        }
    }

    static void beginDirect(TextView view) {
        if ("o.zzbhp".equals(view.getClass().getName())) begin(view);
    }

    static void end(TextView view) {
        ACTIVE.remove(view);
    }

    public static boolean suppressScroll(Object object) {
        if (!(object instanceof TextView)) return false;
        TextView view = (TextView) object;
        Selection selection = ACTIVE.get(view);
        if (selection == null) return false;
        CharSequence text = view.getText();
        CharSequence original = selection.text.get();
        boolean starting = !selection.started && SystemClock.uptimeMillis() <= selection.until;
        if (view.isAttachedToWindow() && (original == text || starting && TextUtils.equals(original, text))) {
            // Selection handles can be dragged long after the startup window.
            if (view.hasSelection()) {
                if (!selection.started) selection.text = new WeakReference<>(text);
                selection.started = true;
                return true;
            }
            if (starting) return true;
        }
        end(view);
        return false;
    }

    public static boolean suppressChildRectangle(View recycler, View child) {
        View focused = recycler.findFocus();
        if (!suppressScroll(focused)) return false;
        View node = focused;
        while (node != recycler && node != null) {
            if (node == child) return true;
            ViewParent parent = node.getParent();
            node = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private CardTextSelection() {}
}
