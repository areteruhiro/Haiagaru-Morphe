package app.morphe.extension.chmate;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

public final class ShortToasts {
    private ShortToasts() {}

    public static void show(Toast toast) {
        toast.setDuration(Toast.LENGTH_SHORT);
        if (Build.VERSION.SDK_INT >= 30) Timed.show(toast);
        else toast.show();
    }

    private static final class Timed {
        private static final Handler MAIN = new Handler(Looper.getMainLooper());

        static void show(Toast toast) {
            toast.addCallback(new Toast.Callback() {
                private final Runnable dismiss = toast::cancel;

                @Override public void onToastShown() {
                    MAIN.postDelayed(dismiss, 1250);
                }

                @Override public void onToastHidden() {
                    MAIN.removeCallbacks(dismiss);
                    toast.removeCallback(this);
                }
            });
            toast.show();
        }
    }
}
