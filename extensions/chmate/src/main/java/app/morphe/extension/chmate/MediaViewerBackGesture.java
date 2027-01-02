package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.view.MotionEvent;
import java.lang.reflect.*;

/** Let ChMate decode its own saved Back gesture before gallery navigation claims it. */
public final class MediaViewerBackGesture {
    static final String DOUBLE_BACK="mediaViewerDoubleBack";
    private static final java.util.Map<Object,Long> ARMED=new java.util.WeakHashMap<>();
    private static final java.util.Map<Object,Long> LAST_STROKE=new java.util.WeakHashMap<>();
    private long stroke;
    private Object recognizer;
    private Method touch;
    private boolean returned;
    MediaViewerBackGesture(Activity activity){this(activity,activity::finish);}
    MediaViewerBackGesture(Activity activity,Runnable onBack){
        this(activity,onBack,activity);
    }
    MediaViewerBackGesture(Activity activity,Runnable onBack,Object surface){
        SharedPreferences prefs=PreferenceManager.getDefaultSharedPreferences(activity);
        int back=prefs.getInt("gestureBack",0);
        if(back==0||!prefs.getBoolean("gesture",true))return;
        try{
            Class<?> type=Class.forName(HaiagaruSettingsGestures.recognizerClassName(),false,activity.getClassLoader());
            for(Constructor<?> constructor:type.getConstructors()){
                Class<?>[] p=constructor.getParameterTypes();
                if(p.length!=2||p[0]!=android.content.Context.class||!p[1].isInterface())continue;
                Object listener=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{p[1]},(proxy,method,args)->{
                    if(method.getDeclaringClass()==Object.class){
                        if(method.getName().equals("hashCode"))return System.identityHashCode(proxy);
                        if(method.getName().equals("equals"))return proxy==args[0];return "HaiagaruMediaBack";
                    }
                    if(args!=null&&args.length==3&&args[0] instanceof Integer&&(Integer)args[0]==back){
                        returned=true;
                        if(activity instanceof VideoViewerActivity)((VideoViewerActivity)activity).endHoldSpeed();
                        if (allowBack(activity,surface,stroke)) onBack.run();
                    }return null;
                });
                recognizer=constructor.newInstance(activity,listener);break;
            }
            if(recognizer==null)return;
            for(Method m:type.getDeclaredMethods()){
                if(!Modifier.isPublic(m.getModifiers()))continue;
                if(m.getReturnType()==boolean.class&&java.util.Arrays.equals(m.getParameterTypes(),new Class<?>[]{MotionEvent.class}))touch=m;
                if(m.getReturnType()==void.class&&java.util.Arrays.equals(m.getParameterTypes(),new Class<?>[]{int.class}))m.invoke(recognizer,prefs.getInt("gestureLength",100));
            }
        }catch(ReflectiveOperationException|RuntimeException error){recognizer=null;touch=null;}
    }
    static boolean enabled(android.content.Context context) {
        Activity activity=NativeToolTabs.activity(context);
        if(activity==null)return false;
        String type=activity.getClass().getName();
        boolean viewer=activity instanceof VideoViewerActivity||activity instanceof GifViewerActivity
                ||activity instanceof YouTubeViewerActivity
                ||"jp.syoboi.a2chMate.activity.ImagesViewer2Activity".equals(type);
        return viewer&&VideoViewerSettings.prefs(activity).getBoolean(DOUBLE_BACK,false);
    }
    static boolean hasAssignedBack(Activity activity) {
        SharedPreferences prefs=PreferenceManager.getDefaultSharedPreferences(activity);
        return prefs.getBoolean("gesture",true) && prefs.getInt("gestureBack",0)!=0;
    }
    static void finishDedicated(Activity activity,Runnable close,long stroke){
        if (allowBack(activity,activity,stroke)) close.run();
    }

    static boolean allowBack(android.content.Context context, Object surface) {
        return allowBack(context,surface,0);
    }

    static boolean allowBack(android.content.Context context,Object surface,long stroke) {
        if (!enabled(context)) {
            ARMED.remove(surface);
            LAST_STROKE.remove(surface);
            return true;
        }
        long now=android.os.SystemClock.uptimeMillis();
        if (stroke != 0) {
            Long last = LAST_STROKE.put(surface,stroke);
            if (last != null && last == stroke) return false;
        }
        Long previous = ARMED.get(surface);
        if (previous != null && now - previous <= 1500) {
            ARMED.remove(surface);
            return true;
        }
        ARMED.put(surface, now);
        ShortToasts.show(android.widget.Toast.makeText(context, "もう一度戻るジェスチャーで閉じる", 0));
        return false;
    }

    public static boolean consumeNative(android.view.View surface, int code) {
        if (!VideoViewerSettings.prefs(surface.getContext()).getBoolean(DOUBLE_BACK, false)) return false;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(surface.getContext());
        int back = prefs.getInt("gestureBack", 0);
        return back != 0 && back == code && !allowBack(surface.getContext(), surface);
    }
    boolean returned(){return returned;}
    boolean active(){return recognizer!=null&&touch!=null;}
    boolean dispatch(MotionEvent event){
        if(event.getActionMasked()==MotionEvent.ACTION_DOWN)stroke=event.getDownTime();
        if(active())try{touch.invoke(recognizer,event);}catch(ReflectiveOperationException|RuntimeException error){recognizer=null;touch=null;}
        return returned;
    }
}
