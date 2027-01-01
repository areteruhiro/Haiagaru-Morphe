package app.morphe.extension.chmate;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

final class PostingGestures {
    private PostingGestures() {}

    static void attach(View root, EditText body) {
        Activity activity = NativeToolTabs.activity(root.getContext());
        if (activity == null || !activity.getClass().getName().startsWith(
                "jp.syoboi.a2chMate.activity.ResEditActivity")) return;
        Window window = activity.getWindow();
        if (containsNativeLayout(root.getRootView())) return;
        Window.Callback original = window.getCallback();
        if (original == null) return;
        HaiagaruSettingsGestures gestures = new HaiagaruSettingsGestures(activity, root,
                () -> root.post(activity::onBackPressed),
                () -> body.scrollTo(0, 0),
                () -> {
                    android.text.Layout layout = body.getLayout();
                    if (layout != null) body.scrollTo(0, Math.max(0, layout.getHeight() - body.getHeight()));
                });
        gestures.setCloseAction(() -> root.post(activity::onBackPressed));
        Window.Callback proxy = (Window.Callback) Proxy.newProxyInstance(Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class}, (self, method, args) -> {
                    if (method.getName().equals("dispatchTouchEvent") && root.isShown()) {
                        MotionEvent event = (MotionEvent) args[0];
                        boolean intercepted = gestures.isIntercepted();
                        if (gestures.dispatch(event)) {
                            if (!intercepted) {
                                MotionEvent cancel = MotionEvent.obtain(event);
                                cancel.setAction(MotionEvent.ACTION_CANCEL);
                                try { original.dispatchTouchEvent(cancel); }
                                finally { cancel.recycle(); }
                            }
                            return true;
                        }
                    }
                    try { return method.invoke(original, args); }
                    catch (InvocationTargetException error) { throw error.getCause(); }
                });
        window.setCallback(proxy);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                gestures.close();
                if (window.getCallback() == proxy) window.setCallback(original);
                root.removeOnAttachStateChangeListener(this);
            }
        });
    }

    private static boolean containsNativeLayout(View view) {
        if (view.getClass().getName().equals(GestureGuide.nativeLayoutClassName())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++)
                if (containsNativeLayout(group.getChildAt(index))) return true;
        }
        return false;
    }
}
