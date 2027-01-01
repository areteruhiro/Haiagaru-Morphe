package app.morphe.extension.chmate;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.lang.reflect.Method;

/** Persist the already captured native reading snapshot after the pause dispatch finishes. */
public final class NativeReadPause {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static Method save;
    private static final java.util.WeakHashMap<Object,Object> pending=new java.util.WeakHashMap<>();
    private static boolean pausing;
    public static void begin() { pausing=true; }
    public static void end() { pausing=false; }
    public static void defer(Object model,Object snapshot) {
        if(model==null||snapshot==null)return;
        if (!pausing) {
            pending.remove(model);
            persist(model,snapshot);
            return;
        }
        pending.put(model,snapshot);
        MAIN.post(() -> {
            if (pending.get(model)!=snapshot)return;
            pending.remove(model);
            persist(model,snapshot);
        });
    }
    private static void persist(Object model,Object snapshot) {
        try {
            if(save==null) {
                save=model.getClass().getMethod("c",snapshot.getClass(),boolean.class);
                save.setAccessible(true);
            }
            save.invoke(model,snapshot,false);
        } catch(Exception error){Log.w("Haiagaru","Native reading snapshot could not be saved",error);}

    }
    private NativeReadPause(){}
}
