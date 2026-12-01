package app.morphe.extension.chmate;

import android.content.Context;
import android.widget.*;
import java.io.File;

/** Age-based removal of opted-in media caches only; never visits DAT or user downloads. */
final class MediaCacheMaintenance {
    static final String NATIVE_ONLY="mediaNativeStorageOnly", DAYS="mediaCacheRetentionDays";
    private static long lastRun;
    private static boolean watching;
    private static final java.util.concurrent.atomic.AtomicBoolean cleaning=new java.util.concurrent.atomic.AtomicBoolean();
    static boolean nativeOnly(){return FeatureSwitches.enabled(NATIVE_ONLY,false);}
    static synchronized void schedule(Context context){
        if(!watching&&context.getApplicationContext() instanceof android.app.Application){
            watching=true;((android.app.Application)context.getApplicationContext()).registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks(){
                public void onActivityResumed(android.app.Activity a){schedule(a);}
                public void onActivityCreated(android.app.Activity a,android.os.Bundle b){} public void onActivityStarted(android.app.Activity a){} public void onActivityPaused(android.app.Activity a){} public void onActivityStopped(android.app.Activity a){} public void onActivitySaveInstanceState(android.app.Activity a,android.os.Bundle b){} public void onActivityDestroyed(android.app.Activity a){}
            });
        }
        long now=System.currentTimeMillis();if(now-lastRun<3600000)return;lastRun=now;
        int days=SettingsProfiles.prefs(context).getInt(DAYS,0);if(days<=0)return;
        Context app=context.getApplicationContext();
        if(!cleaning.compareAndSet(false,true))return;
        new Thread(()->{try{clean(app,now-days*86400000L);}finally{cleaning.set(false);}},"Haiagaru-media-expiry").start();
    }
    static void clean(Context c,long cutoff){
        for(String name:new String[]{"haiagaru-gif-files","haiagaru-gif-posters","haiagaru-video-frames","haiagaru-video-errors","haiagaru-site-cards"})expire(new File(c.getCacheDir(),name),cutoff,0);
        File[] roots=c.getExternalFilesDirs(null);if(roots!=null)for(File root:roots)if(root!=null)expire(new File(root,"2chMate/media"),cutoff,0);
    }
    static void expire(File file,long cutoff,int depth){
        if(depth>16||Thread.currentThread().isInterrupted())return;
        try{if(android.system.OsConstants.S_ISLNK(android.system.Os.lstat(file.getAbsolutePath()).st_mode))return;
            if(!file.getAbsoluteFile().equals(file.getCanonicalFile()))return;
            if(file.isDirectory()){File[] children=file.listFiles();if(children!=null)for(File child:children)expire(child,cutoff,depth+1);}
            else if(file.isFile()&&file.lastModified()>0&&file.lastModified()<cutoff)file.delete();
        }catch(java.io.IOException|android.system.ErrnoException ignored){}
    }
    static void addSettings(LinearLayout root,android.app.Activity activity){
        LiveSettings live=new LiveSettings(SettingsProfiles.prefs(activity),()->{GifAutoFetch.changed();ThreadListThumbnail.refresh();synchronized(MediaCacheMaintenance.class){lastRun=0;}schedule(activity);});
        LiveSettings.Toggle only=new LiveSettings.Toggle(activity);only.setText("Haiagaruのメディア先行取得・プレビュー生成を停止");only.setChecked(nativeOnly());root.addView(only);live.toggle(only,NATIVE_ONLY);
        TextView help=new TextView(activity);help.setText("ONではHaiagaru独自のGIF静止画・動画サムネイル生成、巡回画像保存とスレ一覧画像の先行取得を停止します。通常の画像はChMateで取得できます。既存キャッシュは下の自動削除を設定するまで保持します。カード画像等、各機能のキャッシュは別です。");root.addView(help);
        Spinner age=Haiagaru.addSpinner(root,activity,"画像・動画キャッシュの自動削除",new String[]{"削除しない","1日より古い","3日より古い","7日より古い","30日より古い"},0);
        int[] days={0,1,3,7,30};int saved=SettingsProfiles.prefs(activity).getInt(DAYS,0);for(int i=0;i<days.length;i++)if(saved==days[i])age.setSelection(i);
        live.choice(age,DAYS,i->days[i]);
        TextView notice=new TextView(activity);notice.setText("アプリ利用時に約1時間に1回、最終更新日時が期限より古いキャッシュを削除します。ChMateの外部保存画像・動画も対象です。取得済みスレ本文・設定・メモ・共有ダウンロードは対象外です。再表示には再通信が必要で、削除済みの画像は再取得できない場合があります。");root.addView(notice);
    }
    private MediaCacheMaintenance(){}
}
