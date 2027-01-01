package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.LinearLayout;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Configurable gestures for native multi-image viewers. Page changes use the current native screen. */
public final class NativeImagePaging {
    static final String ENABLED="imagePagingGestures", NEXT="imagePagingNext", PREVIOUS="imagePagingPrevious";
    static final String DISABLED="imagePagingDisabled";
    static final int UP=1, DOWN=2, LEFT=3, RIGHT=4;
    private static final String[] DIRECTIONS={"割り当てなし","↑ 上","↓ 下","← 左","→ 右"};
    private static final WeakHashMap<View, WeakReference<Object>> CONTAINERS=new WeakHashMap<>();
    private static final WeakHashMap<Object, Swipe> SWIPES=new WeakHashMap<>();

    private static final class Swipe {
        float x,y,threshold,claim;
        int next,previous;
        boolean claimed,cancelling,multiTouch,doubleBack,verticalClose;
        MediaViewerBackGesture back;
        boolean horizontalPriority;
    }
    private NativeImagePaging(){}

    // The previous "disable gestures" choice now means to leave handling to ChMate.
    // Keep reading its key until the user next changes the mode, without blocking native input.
    static boolean disabled(Context context){return false;}
    static boolean enabled(Context context){SharedPreferences prefs=VideoViewerSettings.prefs(context);return !prefs.getBoolean(DISABLED,false)&&prefs.getBoolean(ENABLED,false);}
    static void resetDirections(SharedPreferences prefs){
        prefs.edit().remove(NEXT).remove(PREVIOUS).putBoolean(ENABLED,true).remove(DISABLED).apply();
    }
    static boolean legacy191(Context context){
        return "0.8.10.191 dev".equals(RuntimeVersion.get(context));
    }
    static boolean assignedHorizontal(float dx,float dy,float threshold,int next,int previous){
        int direction=axis(dx,dy,threshold);
        return (direction==LEFT||direction==RIGHT)&&step(direction,next,previous)!=0;
    }
    static int defaultDirection(Context context,String key){
        boolean horizontal=false;
        horizontal="0.8.10.242 dev".equals(RuntimeVersion.get(context));
        return NEXT.equals(key)?(horizontal?RIGHT:UP):(horizontal?LEFT:DOWN);
    }
    static int direction(SharedPreferences prefs,String key){
        int fallback=defaultDirection(Haiagaru.applicationContextForExtension(),key);
        int value=prefs.getInt(key,fallback);
        return value>=0&&value<=RIGHT?value:fallback;
    }
    static int axis(float dx,float dy,float threshold){
        float x=Math.abs(dx),y=Math.abs(dy);
        if(x>=threshold&&x>y*1.5f)return dx<0?LEFT:RIGHT;
        if(y>=threshold&&y>x*1.5f)return dy<0?UP:DOWN;
        return 0;
    }
    static int step(int direction,int next,int previous){
        return direction==0?0:direction==next?1:direction==previous?-1:0;
    }
    static boolean mixed(Activity activity){
        if(!Haiagaru.mediaViewerAvailable())return false;
        Intent intent=activity.getIntent();
        boolean thread=intent.getBooleanExtra(MediaViewerNavigation.THREAD_EXTRA,false);
        if(!VideoViewerSettings.prefs(activity).getBoolean(thread?VideoViewerSettings.THREAD_MEDIA:VideoViewerSettings.MEDIA_SWIPE,!thread))return false;
        ArrayList<String> gallery=intent.getStringArrayListExtra(MediaViewerNavigation.EXTRA);
        if(gallery==null)gallery=intent.getStringArrayListExtra("links");
        return MediaGallery.needsExternalPaging(gallery,VideoViewerSettings.nativeGif(activity),VideoViewerSettings.nativeVideo(activity));
    }

    static void addSettingsButton(LinearLayout group,Activity activity){
        String version=RuntimeVersion.get(activity);
        if(!"0.8.10.191 dev".equals(version)&&!"0.8.10.226 dev".equals(version)&&!"0.8.10.242 dev".equals(version))return;
        Button button=new Button(activity);button.setText("画像の切り替えジェスチャー");
        SettingsSection.searchForm(button,()->SettingsSection.searchLabels(activity,
                "Haiagaruの画像切り替え設定を使う","次の画像","前の画像","初期設定に戻す"),
                label->showSettings(activity,label));
        button.setOnClickListener(v->showSettings(activity));group.addView(button);
    }
    private static void showSettings(Activity activity){showSettings(activity,"");}
    private static void showSettings(Activity activity,String highlight){
        SharedPreferences prefs=VideoViewerSettings.prefs(activity);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
        int padding=Math.round(16*activity.getResources().getDisplayMetrics().density);body.setPadding(padding,padding,padding,padding);
        android.widget.Switch toggle=new LiveSettings.Toggle(activity);
        toggle.setText("Haiagaruの画像切り替え設定を使う");toggle.setChecked(enabled(activity));body.addView(toggle);
        android.widget.TextView help=new android.widget.TextView(activity);
        help.setText("ON：下の方向指定を使います。\nOFF：この設定を適用せず、ChMate標準の操作を使います。");body.addView(help);
        Button next=new Button(activity),previous=new Button(activity),reset=new Button(activity);
        body.addView(next);body.addView(previous);body.addView(reset);
        reset.setText("初期設定（"+DIRECTIONS[defaultDirection(activity,NEXT)]+" 次へ／"+DIRECTIONS[defaultDirection(activity,PREVIOUS)]+" 前へ）に戻す");
        Runnable refresh=()->{
            next.setText("次の画像："+DIRECTIONS[direction(prefs,NEXT)]);
            previous.setText("前の画像："+DIRECTIONS[direction(prefs,PREVIOUS)]);
            next.setEnabled(toggle.isChecked());previous.setEnabled(toggle.isChecked());
        };
        toggle.setOnCheckedChangeListener((button,on)->{prefs.edit().putBoolean(ENABLED,on).remove(DISABLED).apply();refresh.run();});
        reset.setOnClickListener(view->{
            // Reset only the direction assignments. Persist the enabled state even
            // when the switch is already checked (setChecked(true) emits no change
            // callback in that case).
            resetDirections(prefs);
            toggle.setChecked(true);refresh.run();
        });
        refresh.run();
        String actual=highlight.equals("次の画像")?next.getText().toString():highlight.equals("前の画像")?previous.getText().toString():
                highlight.equals("初期設定に戻す")?reset.getText().toString():highlight;
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle("画像の切り替えジェスチャー").setSettingHighlight(actual)
                .setView(body).setNegativeButton("閉じる",null).create();
        next.setOnClickListener(view->{dialog.dismiss();choose(activity,NEXT);});
        previous.setOnClickListener(view->{dialog.dismiss();choose(activity,PREVIOUS);});
        dialog.show();
    }
    private static void choose(Activity activity,String key){
        SharedPreferences prefs=VideoViewerSettings.prefs(activity);
        String other=NEXT.equals(key)?PREVIOUS:NEXT;
        int old=direction(prefs,key),assigned=direction(prefs,other);
        String[] labels=DIRECTIONS.clone();
        if(assigned!=0)labels[assigned]+="（現在の割り当てと入れ替え）";
        new HaiagaruDialog.Builder(activity).setTitle(NEXT.equals(key)?"次の画像へ":"前の画像へ")
                .setSingleChoiceItems(labels,old,(dialog,which)->{
                    SharedPreferences.Editor edit=prefs.edit().putBoolean(ENABLED,true).putBoolean(DISABLED,false).putInt(key,which);
                    if(which!=0&&which==assigned)edit.putInt(other,old==which?0:old);
                    edit.apply();dialog.dismiss();showSettings(activity);
                }).setNegativeButton("戻る",(dialog,which)->showSettings(activity)).show();
    }

    /** 242 uses this root in both forms; intercept before its native drag-to-close handler. */
    public static void registerContainer(Object fragment){
        try{
            Object binding=NativeFields.find(fragment.getClass(),"d").get(fragment);
            Object container=NativeFields.find(binding.getClass(),"i").get(binding);
            if(container instanceof View)CONTAINERS.put((View)container,new WeakReference<>(fragment));
        }catch(ReflectiveOperationException|RuntimeException ignored){}
    }
    public static boolean onContainerTouch(View container,MotionEvent event){
        WeakReference<Object> reference=CONTAINERS.get(container);
        Object fragment=reference==null?null:reference.get();
        if(fragment==null)return false;
        try{
            if(event.getActionMasked()!=MotionEvent.ACTION_DOWN&&!SWIPES.containsKey(container))return false;
            Activity activity=(Activity)fragment.getClass().getMethod("getActivity").invoke(fragment);
            if(activity==null)return false;
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN){
                SWIPES.remove(container);
                boolean doubleBack=MediaViewerBackGesture.enabled(activity);
                if(isNativeActivity(activity) && (mixed(activity) || activity.getIntent().getBooleanExtra(MediaViewerNavigation.THREAD_EXTRA,false))) return false;
                if (!doubleBack && (!enabled(activity) || pageCount(fragment)<2)) return false;
            }
            Runnable close=()->{
                try { closeViewer(fragment); }
                catch (ReflectiveOperationException error) { android.util.Log.w("Haiagaru","Cannot close image overlay",error); }
            };
            return touch(container,activity,container,event,container::dispatchTouchEvent,close,step->{
                Object binding=NativeFields.find(fragment.getClass(),"d").get(fragment);
                Object pager=NativeFields.find(binding.getClass(),"m").get(binding);
                int index=NativeFields.find(pager.getClass(),"b").getInt(pager);
                int count=pageCount(fragment);
                if(index<0||index>=count)return;
                int next=index+step;
                if(next<0||next>=count){
                    // Same native callback as the viewer's Back action; it closes only the overlay.
                    if (!MediaViewerBackGesture.enabled(activity)) close.run();
                }else invokePage(fragment,"e",next,true);
            });
        }catch(ReflectiveOperationException|RuntimeException ignored){return false;}
    }
    private static void closeViewer(Object fragment)throws ReflectiveOperationException {
        Method close=fragment.getClass().getDeclaredMethod("e",fragment.getClass());
        close.setAccessible(true);
        close.invoke(null,fragment);
    }
    private static int pageCount(Object fragment)throws ReflectiveOperationException{
        Object lazy=NativeFields.find(fragment.getClass(),"s").get(fragment);
        Method get=lazy.getClass().getMethod("getValue");get.setAccessible(true);
        Object model=get.invoke(lazy);
        return ((List<?>)NativeFields.find(model.getClass(),"h").get(model)).size();
    }

    static boolean isNativeActivity(Activity activity){
        return activity.getClass().getName().equals("jp.syoboi.a2chMate.activity.ImagesViewer2Activity");
    }
    public static boolean onActivityTouch(Activity activity,MotionEvent event){
        try{
            // Whole-thread galleries use MediaViewerNavigation's thread snapshot and
            // configured directions. The native-page handler must not compete with it.
            if(activity.getIntent().getBooleanExtra(MediaViewerNavigation.THREAD_EXTRA,false)){
                if(event.getActionMasked()==MotionEvent.ACTION_DOWN)SWIPES.remove(activity);
                return false;
            }
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN){
                SWIPES.remove(activity);
                ArrayList<String> links=activity.getIntent().getStringArrayListExtra("links");
                if (mixed(activity)) return false;
                if (!MediaViewerBackGesture.enabled(activity) && (!enabled(activity) || links==null || links.size()<2)) return false;
            }else if(!SWIPES.containsKey(activity))return false;
            View root=activity.getWindow().getDecorView();
            return touch(activity,activity,root,event,activity::dispatchTouchEvent,activity::finish,step->{
                boolean old;
                try{old=activity.getClass().getDeclaredField("f").getType()==int.class;}
                catch(NoSuchFieldException not191){old=false;}
                int index=NativeFields.find(activity.getClass(),old?"f":"o").getInt(activity);
                int next=index+step;
                ArrayList<String> links=activity.getIntent().getStringArrayListExtra("links");
                if(links==null||index<0||index>=links.size())return;
                if(next<0||next>=links.size()) {
                    if (!MediaViewerBackGesture.enabled(activity)) activity.finish();
                } else invokePage(activity,old?"d":"a",next,false);
            });
        }catch(ReflectiveOperationException|RuntimeException ignored){return false;}
    }
    private static void invokePage(Object target,String method,int next,boolean pager)throws ReflectiveOperationException{
        Method change=pager?target.getClass().getDeclaredMethod(method,int.class,boolean.class)
                :target.getClass().getDeclaredMethod(method,int.class);
        change.setAccessible(true);
        if(pager)change.invoke(target,next,false);else change.invoke(target,next);
    }
    private interface Cancel {boolean dispatch(MotionEvent event);}
    private interface Page {void move(int step)throws ReflectiveOperationException;}
    private static boolean touch(Object key,Activity activity,View surface,MotionEvent event,Cancel cancel,Runnable close,Page page)
            throws ReflectiveOperationException {
        int action=event.getActionMasked();
        Swipe swipe=SWIPES.get(key);
        if(swipe!=null&&swipe.cancelling)return false;
        if(action==MotionEvent.ACTION_DOWN){
            float x=event.getRawX(),y=event.getRawY();
            if(MediaViewerNavigation.zoomed(surface)||MediaViewerNavigation.controlAt(activity.getWindow().getDecorView(),x,y))return false;
            SharedPreferences prefs=VideoViewerSettings.prefs(activity);
            swipe=new Swipe();swipe.x=x;swipe.y=y;
            swipe.doubleBack=MediaViewerBackGesture.enabled(activity);
            swipe.verticalClose = swipe.doubleBack && !MediaViewerBackGesture.hasAssignedBack(activity);
            swipe.next=enabled(activity)?direction(prefs,NEXT):LEFT;
            swipe.previous=enabled(activity)?direction(prefs,PREVIOUS):RIGHT;
            if(disabled(activity))swipe.next=swipe.previous=0;
            swipe.horizontalPriority=true;
            swipe.threshold=48*surface.getResources().getDisplayMetrics().density;
            swipe.claim=ViewConfiguration.get(activity).getScaledTouchSlop();
            swipe.back=new MediaViewerBackGesture(activity,close,key);
            swipe.back.dispatch(event);
            SWIPES.put(key,swipe);return false;
        }
        if(swipe==null)return false;
        if(action==MotionEvent.ACTION_CANCEL){SWIPES.remove(key);return swipe.claimed;}
        if(event.getPointerCount()>1||action==MotionEvent.ACTION_POINTER_DOWN){swipe.multiTouch=true;return swipe.claimed;}
        if(swipe.multiTouch){if(action==MotionEvent.ACTION_UP)SWIPES.remove(key);return swipe.claimed;}
        float dx=event.getRawX()-swipe.x,dy=event.getRawY()-swipe.y;
        boolean pageFlick=swipe.horizontalPriority&&step(axis(dx,dy,swipe.claim),swipe.next,swipe.previous)!=0;
        if((swipe.doubleBack||!pageFlick)&&swipe.back.dispatch(event)){SWIPES.remove(key);return true;}
        // Claim before the old horizontal pager crosses its own drag threshold.
        // This also prevents an unassigned direction from silently changing pages.
        if(action==MotionEvent.ACTION_MOVE&&!swipe.claimed&&axis(dx,dy,swipe.claim)!=0){
            swipe.claimed=true;swipe.cancelling=true;
            MotionEvent stop=MotionEvent.obtain(event);stop.setAction(MotionEvent.ACTION_CANCEL);
            try{cancel.dispatch(stop);}finally{stop.recycle();swipe.cancelling=false;}
        }
        if(action!=MotionEvent.ACTION_UP)return swipe.claimed;
        SWIPES.remove(key);
        if(!swipe.claimed)return false;
        int finalAxis=axis(dx,dy,swipe.threshold);
        int step=step(finalAxis,swipe.next,swipe.previous);
        if (step==0 && swipe.verticalClose && (finalAxis==UP || finalAxis==DOWN)) {
            if (MediaViewerBackGesture.allowBack(activity,key,event.getDownTime())) close.run();
        } else if(step!=0){
            if((swipe.doubleBack||!pageFlick)&&swipe.back.active()){
                MediaViewerBackGesture back=swipe.back;
                surface.post(()->{if(!back.returned()&&surface.isShown()&&!activity.isFinishing())
                    try{page.move(step);}catch(ReflectiveOperationException|RuntimeException ignoredError){}});
            }else page.move(step);
        }
        return true;
    }
}
