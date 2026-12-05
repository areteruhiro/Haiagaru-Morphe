package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.lang.ref.WeakReference;

/** Noninteractive status for a Bakusai thread or thread-list request. */
final class BakusaiReadProgress implements AutoCloseable {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static BakusaiReadProgress visible;

    private final Runnable tick = this::render;
    private final boolean paced;

    BakusaiReadProgress() { this(true); }

    BakusaiReadProgress(boolean paced) { this.paced = paced; }
    private volatile long estimatedEnd;
    private volatile boolean closed;
    private WeakReference<Activity> owner;
    private PopupWindow popup;
    private TextView label;

    void start() {
        // Avoid flashing the banner when the first list page is available immediately.
        MAIN.postDelayed(tick, 500);
    }

    void remaining(int pages) {
        if (pages <= 0 || closed) return;
        waiting(pages * SiteBoardGateway.BAKUSAI_READ_INTERVAL_MS);
    }

    void waiting(long delay) {
        if (delay <= 0 || closed) return;
        estimatedEnd = SystemClock.elapsedRealtime() + delay;
        MAIN.removeCallbacks(tick);
        MAIN.post(tick);
    }

    private void render() {
        if (closed) return;
        Activity activity = Haiagaru.toolbarActivity(null);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || owner != null && owner.get() != activity) {
            dismiss();
            return;
        }
        if (popup == null && !activity.hasWindowFocus()) {
            MAIN.postDelayed(tick, 500);
            return;
        }
        long seconds = Math.max(0, (estimatedEnd - SystemClock.elapsedRealtime() + 999) / 1000);
        String status = seconds == 0 ? "取得中…" : "残り約 " + seconds + " 秒";
        if (popup == null) {
            if (visible != null && visible != this) visible.close();
            owner = new WeakReference<>(activity);
            label = new TextView(activity);
            label.setTextColor(0xfff5f5f5);
            label.setTextSize(14);
            label.setGravity(Gravity.CENTER);
            label.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10));
            GradientDrawable background = new GradientDrawable();
            background.setColor(0xf2323232);
            background.setCornerRadius(dp(activity, 10));
            label.setBackground(background);
            popup = new PopupWindow(label, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, false);
            popup.setTouchable(false);
            popup.setElevation(dp(activity, 4));
            View anchor = activity.getWindow().getDecorView();
            try {
                label.setText(message(status));
                popup.showAtLocation(anchor, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, dp(activity, 64));
                visible = this;
            } catch (RuntimeException unavailable) {
                dismiss();
                return;
            }
        } else {
            label.setText(message(status));
        }
        if (seconds != 0) MAIN.postDelayed(tick, 1000);
    }

    private String message(String status) {
        if (!paced) return "爆サイのスレ一覧を取得中…";
        return "レート制限にならないようにゆっくり読み込みしています。\n" + status;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private void dismiss() {
        if (visible == this) visible = null;
        if (popup != null) popup.dismiss();
        popup = null;
        label = null;
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        MAIN.removeCallbacks(tick);
        MAIN.post(this::dismiss);
    }
}
