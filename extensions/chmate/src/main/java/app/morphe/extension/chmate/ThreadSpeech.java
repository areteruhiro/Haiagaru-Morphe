package app.morphe.extension.chmate;

import android.app.*;
import android.content.*;
import android.os.*;
import android.speech.tts.*;
import android.widget.*;
import java.util.*;

/** Reads downloaded response text through the installed Android TTS engine. */
public final class ThreadSpeech extends Service {
    static final String ENABLED="threadSpeechEnabled", URLS="threadSpeechSkipUrls",
            DATES="threadSpeechSkipDates", LAUGHTER="threadSpeechSkipLaughter",
            SCREEN_OFF="threadSpeechScreenOff", WHOLE="threadSpeechWholeThread";
    private static final String CHANNEL="haiagaru_thread_speech";
    private static List<String> pending;
    private List<String> lines=Collections.emptyList();
    private TextToSpeech tts;
    private int position, offset, generation;
    private String currentText="", utterance;
    private boolean ready;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final BroadcastReceiver screen=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(!FeatureSwitches.prefs(context).getBoolean(SCREEN_OFF,false))stopSelf();
        }
    };
    static android.widget.LinearLayout settings(Activity activity){
        LinearLayout layout=new LinearLayout(activity);layout.setOrientation(LinearLayout.VERTICAL);
        android.content.SharedPreferences prefs=FeatureSwitches.prefs(activity);
        String[] keys={ENABLED,URLS,DATES,LAUGHTER,SCREEN_OFF,WHOLE};
        String[] names={"読み上げ機能を利用する","URLを読み上げない","日付・時刻を読み上げない",
            "連続するｗ・wを読み上げない","画面オフでも読み上げる","取得済みのスレ全体を読み上げる"};
        boolean[] defaults={false,true,true,true,false,true};
        for(int i=0;i<keys.length;i++){
            String key=keys[i];Switch toggle=new Switch(activity);toggle.setText(names[i]);
            SettingsProfiles.booleanKey(key); SettingsProfiles.defaultValue(key,defaults[i]);
            toggle.setChecked(prefs.getBoolean(key,defaults[i]));
            toggle.setOnCheckedChangeListener((v,value)->{prefs.edit().putBoolean(key,value).apply();if(ENABLED.equals(key)&&!value)activity.stopService(new Intent(activity,ThreadSpeech.class));});
            layout.addView(toggle);
        }
        Button start=new Button(activity);start.setText("開いているスレを読み上げる");start.setOnClickListener(v->ExtraQuickFilters.speakCurrentThread(activity));layout.addView(start);
        Button stop=new Button(activity);stop.setText("読み上げを停止");stop.setOnClickListener(v->activity.stopService(new Intent(activity,ThreadSpeech.class)));layout.addView(stop);
        return layout;
    }
    static void start(Activity activity,List<String> posts){
        if(!FeatureSwitches.prefs(activity).getBoolean(ENABLED,false)){Toast.makeText(activity,"読み上げ機能を設定でオンにしてください",Toast.LENGTH_SHORT).show();return;}
        synchronized(ThreadSpeech.class){pending=new ArrayList<>(posts);}
        Intent intent=new Intent(activity,ThreadSpeech.class);
        if(Build.VERSION.SDK_INT>=26)activity.startForegroundService(intent);else activity.startService(intent);
    }
    @Override public void onCreate(){
        super.onCreate();
        if(Build.VERSION.SDK_INT>=33)registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_OFF));
        tts=new TextToSpeech(this,status->main.post(()->{
            if(status!=TextToSpeech.SUCCESS || tts==null){stopSelf();return;}
            if(tts.setLanguage(Locale.JAPANESE)<TextToSpeech.LANG_AVAILABLE){stopSelf();return;}
            ready=true;
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){
                @Override public void onStart(String id){}
                @Override public void onDone(String id){main.post(()->{if(id != null && id.equals(utterance))speak();});}
                @Override public void onError(String id){onDone(id);}
            });
            speak();
        }));
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&"stop".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(new NotificationChannel(CHANNEL,"スレの読み上げ",NotificationManager.IMPORTANCE_LOW));
        Intent stop=new Intent(this,ThreadSpeech.class).setAction("stop");
        PendingIntent action=PendingIntent.getService(this,0,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder notification=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        startForeground(0x484956,notification.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("スレの読み上げ中").addAction(android.R.drawable.ic_media_pause,"停止",action).setOngoing(true).build());
        synchronized(ThreadSpeech.class){if(pending==null){stopSelf();return START_NOT_STICKY;}lines=pending;pending=null;}
        position=0;offset=0;generation++;currentText="";utterance=null;
        if(ready){tts.stop();speak();}
        return START_NOT_STICKY;
    }
    private void speak(){
        if(!ready)return;
        android.content.SharedPreferences p=FeatureSwitches.prefs(this);
        int limit=p.getBoolean(WHOLE,true)?lines.size():Math.min(1,lines.size());
        while(position<limit){
            if(offset==0) currentText=clean(lines.get(position),p);
            if(offset<currentText.length()){
                int end=Math.min(currentText.length(),offset+TextToSpeech.getMaxSpeechInputLength());
                if(end<currentText.length()&&Character.isHighSurrogate(currentText.charAt(end-1)))end--;
                String text=currentText.substring(offset,end);
                utterance="reply-"+generation+"-"+position+"-"+offset;
                offset=end;
                if(tts.speak(text,TextToSpeech.QUEUE_FLUSH,null,utterance)==TextToSpeech.SUCCESS)return;
            }
            position++;offset=0;currentText="";
        }
        stopSelf();
    }
    static String clean(String text,android.content.SharedPreferences p){
        if(p.getBoolean(URLS,true))text=text.replaceAll("(?i)https?://\\S+","");
        if(p.getBoolean(DATES,true))text=text.replaceAll("(?<![0-9])(?:[0-9]{2,4}/)?[0-9]{1,2}/[0-9]{1,2}(?:[（(].{1,4}[）)])?|(?<![0-9])[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?(?:\\.[0-9]+)?","");
        if(p.getBoolean(LAUGHTER,true))text=text.replaceAll("[wWｗＷ]{2,}","");
        return text.trim();
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onDestroy(){ready=false;main.removeCallbacksAndMessages(null);if(tts!=null){tts.stop();tts.shutdown();}unregisterReceiver(screen);super.onDestroy();}
}
