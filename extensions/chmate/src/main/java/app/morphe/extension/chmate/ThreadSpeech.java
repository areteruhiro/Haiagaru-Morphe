package app.morphe.extension.chmate;

import android.app.*;
import android.content.*;
import android.os.*;
import android.speech.tts.*;
import android.widget.*;
import java.util.*;

/** Reads downloaded response text through the installed Android TTS engine. */
public final class ThreadSpeech extends Service {
    static final int TOOLBAR = 0x7e000019;
    static final int RESPONSE_ACTION = 0x7e484a0b;
    static final String FROM_RESPONSE = "ここから読み上げ";
    static final String RATE = "threadSpeechRate", PITCH = "threadSpeechPitch", ENGINE = "threadSpeechEngine";
    static final String FOLLOW = "threadSpeechFollowReload";
    private static final Map<android.view.MenuItem, Runnable> RESPONSE_ACTIONS = new WeakHashMap<>();
    interface Follow {
        List<String> refresh() throws Exception;
    }
    private static final class Request {
        final List<String> posts;
        final Follow follow;
        Request(List<String> posts, Follow follow) {
            this.posts = new ArrayList<>(posts);
            this.follow = follow;
        }
    }
    static final String ENABLED="threadSpeechEnabled", URLS="threadSpeechSkipUrls",
            DATES="threadSpeechSkipDates", LAUGHTER="threadSpeechSkipLaughter",
            SCREEN_OFF="threadSpeechScreenOff", WHOLE="threadSpeechWholeThread";
    private static final String CHANNEL="haiagaru_thread_speech";
    private static Request pending;
    private Follow follow;
    private final Runnable refresh = this::speak;
    private List<String> lines=Collections.emptyList();
    private TextToSpeech tts;
    private VoicevoxRuntime voicevox;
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
        String[] keys={ENABLED,URLS,DATES,LAUGHTER,SCREEN_OFF,WHOLE,FOLLOW};
        String[] names={"読み上げ機能を利用する","URLを読み上げない","日付・時刻を読み上げない",
            "連続するｗ・wを読み上げない","画面オフでも読み上げる","取得済みのスレ全体を読み上げる","更新で取得した新着レスを続けて読み上げる"};
        boolean[] defaults={false,true,true,true,false,true,false};
        for(int i=0;i<keys.length;i++){
            String key=keys[i];Switch toggle=new Switch(activity);toggle.setText(names[i]);
            SettingsProfiles.booleanKey(key); SettingsProfiles.defaultValue(key,defaults[i]);
            toggle.setChecked(prefs.getBoolean(key,defaults[i]));
            toggle.setOnCheckedChangeListener((v,value)->{prefs.edit().putBoolean(key,value).apply();if(ENABLED.equals(key)&&!value)activity.stopService(new Intent(activity,ThreadSpeech.class));});
            layout.addView(toggle);
        }
        addScale(layout, activity, prefs, RATE, "読み上げ速度");
        addScale(layout, activity, prefs, PITCH, "読み上げピッチ");
        Button chooseEngine = new Button(activity);
        chooseEngine.setText("使用する音声合成エンジン");
        chooseEngine.setOnClickListener(v -> {
            List<android.content.pm.ResolveInfo> services = activity.getPackageManager().queryIntentServices(
                    new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE),0);
            List<String> engineNames=new ArrayList<>(), packages=new ArrayList<>();
            engineNames.add("端末の標準");packages.add("");
            if (VoicevoxRuntime.supported()) { engineNames.add("VOICEVOX"); packages.add(VoicevoxRuntime.ENGINE); }
            for (android.content.pm.ResolveInfo service : services) {
                if(service.serviceInfo==null || packages.contains(service.serviceInfo.packageName))continue;
                packages.add(service.serviceInfo.packageName);
                engineNames.add(String.valueOf(service.loadLabel(activity.getPackageManager())));
            }
            new HaiagaruDialog.Builder(activity).setTitle("音声合成エンジン")
                    .setSingleChoiceItems(engineNames.toArray(new String[0]),packages.indexOf(prefs.getString(ENGINE,"")),(dialog,which)->{
                        if (VoicevoxRuntime.ENGINE.equals(packages.get(which)) && !VoicevoxRuntime.selected(activity)) {
                            Toast.makeText(activity,"VOICEVOXと音声モデルを取得・選択してください",Toast.LENGTH_LONG).show();
                            dialog.dismiss(); return;
                        }
                        prefs.edit().putString(ENGINE,packages.get(which)).apply();
                        activity.stopService(new Intent(activity,ThreadSpeech.class));
                        dialog.dismiss();
                    }).setNegativeButton("閉じる",null).show();
        });
        layout.addView(chooseEngine);
        VoicevoxRuntime.addSettings(activity,layout);
        Button engines = new Button(activity);
        engines.setText("音声合成エンジン・音声の設定");
        engines.setOnClickListener(v -> {
            try { activity.startActivity(new Intent("com.android.settings.TTS_SETTINGS")); }
            catch (Exception error) { activity.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)); }
        });
        layout.addView(engines);
        TextView help = new TextView(activity);
        help.setText("レスを長押しして「ここから読み上げ」を押すと、そのレスから読み上げます。新着の読み上げをオンにすると、自動リロードなどで開いているスレに追加されたレスを読み上げます。");
        layout.addView(help);
        Button start=new Button(activity);start.setText("開いているスレを読み上げる");start.setOnClickListener(v->ExtraQuickFilters.speakCurrentThread(activity));layout.addView(start);
        Button stop=new Button(activity);stop.setText("読み上げを停止");stop.setOnClickListener(v->activity.stopService(new Intent(activity,ThreadSpeech.class)));layout.addView(stop);
        return layout;
    }
    private static void addScale(LinearLayout layout, Activity activity, android.content.SharedPreferences prefs,
                                 String key, String name) {
        TextView label = new TextView(activity);
        SeekBar bar = new SeekBar(activity);
        bar.setMax(150); bar.setProgress(Math.max(0,Math.min(150,prefs.getInt(key,100)-50)));
        label.setText(name+"　"+(bar.getProgress()+50)+"%");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar view,int value,boolean user) { label.setText(name+"　"+(value+50)+"%"); }
            public void onStartTrackingTouch(SeekBar view) {}
            public void onStopTrackingTouch(SeekBar view) { prefs.edit().putInt(key,view.getProgress()+50).apply(); }
        });
        layout.addView(label);layout.addView(bar);
    }
    static int icon(Context context) {
        if (context == null) return android.R.drawable.ic_lock_silent_mode_off;
        int drawable = context.getResources().getIdentifier("haiagaru_thread_speech", "drawable", context.getPackageName());
        return drawable != 0 ? drawable : android.R.drawable.ic_lock_silent_mode_off;
    }

    static void appendMenu(Object owner, android.view.Menu menu, Object response, Object board) throws Exception {
        if (menu.findItem(RESPONSE_ACTION) != null || !ResponseMenuSettings.visible(RESPONSE_ACTION)) return;
        ResponseArchiveEntry target = ResponseArchiveEntry.snapshot(response, board, null);
        android.view.MenuItem item = menu.add(0, RESPONSE_ACTION,
                ResponseMenuSettings.order(RESPONSE_ACTION, menu.size()), FROM_RESPONSE)
                .setIcon(icon(Haiagaru.applicationContextForExtension()));
        RESPONSE_ACTIONS.put(item, () -> readFrom(owner, target));
        item.setOnMenuItemClickListener(ThreadSpeech::handleResponseAction);
    }

    static boolean handleResponseAction(Object candidate) {
        Runnable action = RESPONSE_ACTIONS.get(candidate);
        if (action == null) return false;
        action.run();
        return true;
    }

    static void appendSheet(Object builder, Object response, Object board) throws Exception {
        if (!ResponseMenuSettings.visible(RESPONSE_ACTION)) return;
        ResponseArchiveEntry target = ResponseArchiveEntry.snapshot(response, board, null);
        ResponseArchive.appendSheetAction(builder, FROM_RESPONSE, icon(Haiagaru.applicationContextForExtension()),
                () -> readFrom(null, target));
    }

    private static void readFrom(Object owner, ResponseArchiveEntry target) {
        Activity activity = Haiagaru.toolbarActivity(owner);
        if (activity == null) activity = Haiagaru.toolbarActivity(null);
        if (activity != null) ExtraQuickFilters.speakFromResponse(activity, owner, target);
    }

    static void start(Activity activity, List<String> posts, Follow follow){
        if(!FeatureSwitches.prefs(activity).getBoolean(ENABLED,false)){Toast.makeText(activity,"読み上げ機能を設定でオンにしてください",Toast.LENGTH_SHORT).show();return;}
        synchronized(ThreadSpeech.class){pending=new Request(posts, follow);}
        Intent intent=new Intent(activity,ThreadSpeech.class);
        if(Build.VERSION.SDK_INT>=26)activity.startForegroundService(intent);else activity.startService(intent);
    }
    @Override public void onCreate(){
        super.onCreate();
        if(Build.VERSION.SDK_INT>=33)registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen,new IntentFilter(Intent.ACTION_SCREEN_OFF));
        String engine=FeatureSwitches.prefs(this).getString(ENGINE,"");
        if (VoicevoxRuntime.ENGINE.equals(engine)) {
            voicevox = new VoicevoxRuntime(this); ready = true; return;
        }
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
        }),engine.isEmpty()?null:engine);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&"stop".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(new NotificationChannel(CHANNEL,"スレの読み上げ",NotificationManager.IMPORTANCE_LOW));
        Intent stop=new Intent(this,ThreadSpeech.class).setAction("stop");
        PendingIntent action=PendingIntent.getService(this,0,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder notification=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        startForeground(0x484956,notification.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("スレの読み上げ中").addAction(android.R.drawable.ic_media_pause,"停止",action).setOngoing(true).build());
        synchronized(ThreadSpeech.class){
            if(pending==null){stopSelf();return START_NOT_STICKY;}
            lines=pending.posts;follow=pending.follow;pending=null;
        }
        main.removeCallbacks(refresh);
        position=0;offset=0;generation++;currentText="";utterance=null;
        if(ready){if(voicevox!=null)voicevox.stop();else if(tts!=null)tts.stop();speak();}
        return START_NOT_STICKY;
    }
    private void speak(){
        if(!ready)return;
        android.content.SharedPreferences p=FeatureSwitches.prefs(this);
        if (position >= lines.size() && follow != null && p.getBoolean(FOLLOW,false)) {
            try {
                List<String> more = follow.refresh();
                if (more != null) {
                    lines.addAll(more);
                    if (more.isEmpty()) {
                        main.removeCallbacks(refresh);
                        main.postDelayed(refresh, 2000);
                        return;
                    }
                } else follow = null;
            } catch (Exception error) {
                android.util.Log.w("Haiagaru", "Unable to read new responses", error);
                follow = null;
            }
        }
        while(position<lines.size()){
            if(offset==0) currentText=clean(lines.get(position),p);
            if(offset<currentText.length()){
                int end=Math.min(currentText.length(),offset+(voicevox!=null?200:TextToSpeech.getMaxSpeechInputLength()));
                if(end<currentText.length()&&Character.isHighSurrogate(currentText.charAt(end-1)))end--;
                String text=currentText.substring(offset,end);
                utterance="reply-"+generation+"-"+position+"-"+offset;
                offset=end;
                if (voicevox != null) {
                    voicevox.play(text,this::speak,()->{Toast.makeText(this,"VOICEVOXで読み上げできませんでした。音声モデルの設定を確認してください",Toast.LENGTH_LONG).show();stopSelf();});
                    return;
                }
                tts.setSpeechRate(Math.max(50,Math.min(200,p.getInt(RATE,100)))/100f);
                tts.setPitch(Math.max(50,Math.min(200,p.getInt(PITCH,100)))/100f);
                if(tts.speak(text,TextToSpeech.QUEUE_FLUSH,null,utterance)==TextToSpeech.SUCCESS)return;
            }
            position++;offset=0;currentText="";
        }
        if (follow != null && p.getBoolean(FOLLOW,false)) {
            main.removeCallbacks(refresh);
            main.postDelayed(refresh, 2000);
        } else stopSelf();
    }
    static String clean(String text,android.content.SharedPreferences p){
        if(p.getBoolean(URLS,true))text=text.replaceAll("(?i)https?://\\S+","");
        if(p.getBoolean(DATES,true))text=text.replaceAll("(?<![0-9])(?:[0-9]{2,4}/)?[0-9]{1,2}/[0-9]{1,2}(?:[（(].{1,4}[）)])?|(?<![0-9])[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?(?:\\.[0-9]+)?","");
        if(p.getBoolean(LAUGHTER,true))text=text.replaceAll("[wWｗＷ]{2,}","");
        return text.trim();
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onDestroy(){ready=false;if(voicevox!=null)voicevox.close();main.removeCallbacksAndMessages(null);if(tts!=null){tts.stop();tts.shutdown();}unregisterReceiver(screen);super.onDestroy();}
}
