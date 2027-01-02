package app.morphe.extension.chmate;

import android.app.*;
import android.content.*;
import android.os.*;
import android.speech.tts.*;
import android.widget.*;
import java.util.*;

/** Reads downloaded responses using the selected speech engine. */
public final class ThreadSpeech extends Service {
    static final int TOOLBAR = 0x7e000019;
    static final int RESPONSE_ACTION = 0x7e484a0b;
    static final String FROM_RESPONSE = "ここから読み上げ";
    static final String RATE = "threadSpeechRate", PITCH = "threadSpeechPitch", ENGINE = "threadSpeechEngine";
    static final String FOLLOW = "threadSpeechFollowReload";
    static final String PREFETCH = "threadSpeechVoicevoxPrefetch";
    static final int DEFAULT_PREFETCH = 3;
    private static final int MAX_PREFETCH = 10;
    static final String SKIP_NAME = "threadSpeechSkipName", FROM_READ = "threadSpeechFromRead",
            BACKGROUND = "threadSpeechBackground";
    private static final java.util.concurrent.ExecutorService PROGRESS_IO = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static ThreadSpeech active;
    private static final java.util.regex.Pattern SPEECH_URL = java.util.regex.Pattern.compile(
            "(?i)(?:https?://|www\\.)[^\\s<>「」『』【】〈〉。、！？]+");
    private static final Map<android.view.MenuItem, Runnable> RESPONSE_ACTIONS = new WeakHashMap<>();
    static final class Post {
        final int number;
        final String name, body;
        Post(int number, String name, String body) {
            this.number = number;
            this.name = name;
            this.body = body;
        }
        String text(SharedPreferences prefs) {
            String message = clean(android.text.Html.fromHtml(body).toString(), prefs);
            if (message.isEmpty() || name == null || prefs.getBoolean(SKIP_NAME,true)) return SpeechDictionary.apply(message,prefs);
            String speaker = clean(android.text.Html.fromHtml(name).toString(), prefs);
            return SpeechDictionary.apply(speaker.isEmpty() ? message : speaker + "。 " + message,prefs);
        }
    }
    interface Follow {
        List<Post> refresh() throws Exception;
    }
    private static final class Request {
        final List<Post> posts;
        final Follow follow;
        final ThreadWatchRead.Location target;
        final int firstUnread;
        final boolean whole;
        final java.lang.ref.WeakReference<Activity> host;
        Request(Activity activity,List<Post> posts, Follow follow, ThreadWatchRead.Location target, int firstUnread, boolean whole) {
            this.host = new java.lang.ref.WeakReference<>(activity);
            this.posts = posts;
            this.follow = follow;
            this.target = target;
            this.firstUnread = firstUnread;
            this.whole = whole;
        }
    }
    static final String ENABLED="threadSpeechEnabled", URLS="threadSpeechSkipUrls",
            DATES="threadSpeechSkipDates", LAUGHTER="threadSpeechSkipLaughter",
            SCREEN_OFF="threadSpeechScreenOff", WHOLE="threadSpeechWholeThread";
    private static final String CHANNEL="haiagaru_thread_speech";
    private static Request pending;
    private Follow follow;
    private final Runnable refresh = this::speak;
    private List<Post> lines=Collections.emptyList();
    private ThreadWatchRead.Location target;
    private boolean whole, positioned, paused, pausedInBackground;
    private int chunkStart, lastMarked;
    private final Map<Integer,String> prefetchedText = new HashMap<>();
    private TextToSpeech tts;
    private VoicevoxRuntime voicevox;
    private int position, offset, generation;
    private String currentText="", utterance;
    private boolean ready;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Set<Activity> startedActivities = Collections.newSetFromMap(new WeakHashMap<>());
    private final Runnable backgroundCheck = () -> {
        if (active != this || paused || !startedActivities.isEmpty()) return;
        SharedPreferences prefs = FeatureSwitches.prefs(this);
        PowerManager power = getSystemService(PowerManager.class);
        if (!prefs.getBoolean(BACKGROUND,true) && (power.isInteractive() || !prefs.getBoolean(SCREEN_OFF,false))) {
            pause();
            pausedInBackground = true;
        }
    };
    private final Application.ActivityLifecycleCallbacks lifecycle = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(Activity activity,Bundle state) {}
        @Override public void onActivityStarted(Activity activity) {
            startedActivities.add(activity);
            main.removeCallbacks(backgroundCheck);
            if (pausedInBackground) resume();
        }
        @Override public void onActivityResumed(Activity activity) {}
        @Override public void onActivityPaused(Activity activity) {}
        @Override public void onActivityStopped(Activity activity) {
            startedActivities.remove(activity);
            main.removeCallbacks(backgroundCheck);
            main.postDelayed(backgroundCheck,350);
        }
        @Override public void onActivitySaveInstanceState(Activity activity,Bundle state) {}
        @Override public void onActivityDestroyed(Activity activity) { startedActivities.remove(activity); }
    };
    private final BroadcastReceiver screen=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(!FeatureSwitches.prefs(context).getBoolean(SCREEN_OFF,false))stopSelf();
        }
    };
    static android.widget.LinearLayout settings(Activity activity){
        LinearLayout layout=new LinearLayout(activity);layout.setOrientation(LinearLayout.VERTICAL);
        android.content.SharedPreferences prefs=FeatureSwitches.prefs(activity);
        String[] keys={ENABLED,SKIP_NAME,URLS,DATES,LAUGHTER,BACKGROUND,SCREEN_OFF,WHOLE,FROM_READ,FOLLOW};
        String[] names={"読み上げ機能を利用する","投稿者名を読み上げない","URLを読み上げない","日付・時刻を読み上げない",
            "連続するｗ・wを読み上げない","バックグラウンドで再生する","画面オフでも読み上げる","取得済みのスレ全体を読み上げる","「ここまで読んだ」の次から読み上げる","更新で取得した新着レスを続けて読み上げる"};
        boolean[] defaults={false,true,true,true,true,true,false,true,false,false};
        for(int i=0;i<keys.length;i++){
            String key=keys[i];Switch toggle=new Switch(activity);toggle.setText(names[i]);
            SettingsProfiles.booleanKey(key); SettingsProfiles.defaultValue(key,defaults[i]);
            toggle.setChecked(prefs.getBoolean(key,defaults[i]));
            toggle.setOnCheckedChangeListener((v,value)->{prefs.edit().putBoolean(key,value).apply();if(ENABLED.equals(key)&&!value)activity.stopService(new Intent(activity,ThreadSpeech.class));});
            layout.addView(toggle);
        }
        Button dictionary = new Button(activity);
        dictionary.setText("読み替え辞書");
        dictionary.setTag(SettingLinkEntry.KEY_TAG,SpeechDictionary.KEY);
        dictionary.setOnClickListener(v -> SpeechDictionary.show(activity));
        layout.addView(dictionary);
        addScale(layout, activity, prefs, RATE, "読み上げ速度");
        addScale(layout, activity, prefs, PITCH, "読み上げピッチ");
        Button prefetch = new Button(activity);
        Runnable updatePrefetchTitle = () -> prefetch.setText("VOICEVOXで先読みするレス数　" + prefetchCount(prefs));
        updatePrefetchTitle.run();
        prefetch.setTag(SettingLinkEntry.KEY_TAG,PREFETCH);
        prefetch.setOnClickListener(v -> {
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            TextView explanation = new TextView(activity);
            explanation.setText("現在のレスを読み上げながら、指定した数のレスまで順番に音声を準備します。長文は分割して準備します。0は次のレスの先読みを無効にします。数を増やすとメモリや処理負荷が増えます。");
            content.addView(explanation);
            LiveSettings.Range range = new LiveSettings.Range(activity);
            range.setMax(MAX_PREFETCH);
            range.setProgress(prefetchCount(prefs));
            range.setContentDescription("VOICEVOXで先読みするレス数");
            range.setValueLabel(value -> value + "レス");
            content.addView(range);
            new HaiagaruDialog.Builder(activity).setTitle("VOICEVOXで先読みするレス数").setView(content)
                    .setPositiveButton("保存",(dialog,which) -> {
                        prefs.edit().putInt(PREFETCH,range.getProgress()).apply();
                        updatePrefetchTitle.run();
                        if (active != null && active.voicevox != null && active.utterance != null) active.prefetchVoicevox(prefs);
                    }).setNegativeButton("キャンセル",null).show();
        });
        layout.addView(prefetch);
        if (VoicevoxRuntime.supported()) addVoicevoxRetention(activity,layout,prefs);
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
        Button stop=new Button(activity);stop.setText("読み上げを停止してクリア");stop.setOnClickListener(v->clear(activity));layout.addView(stop);
        return layout;
    }

    private static void addVoicevoxRetention(Activity activity,LinearLayout layout,SharedPreferences prefs) {
        String title="VOICEVOX音声モデルをメモリに保持する時間";
        int[] seconds={0,30,60,120,300,900};
        String[] labels={"すぐに解放","30秒","1分","2分","5分","15分"};
        Button setting=new Button(activity);
        setting.setTag(SettingLinkEntry.KEY_TAG,VoicevoxRuntime.KEEP_MODEL_SECONDS);
        Runnable update=()->{
            int current=VoicevoxRuntime.keepModelSeconds(prefs);
            String value=current==0?labels[0]:current%60==0?(current/60)+"分":current+"秒";
            setting.setText(title+"　"+value);
        };
        update.run();
        setting.setOnClickListener(view->{
            int current=VoicevoxRuntime.keepModelSeconds(prefs),selected=-1;
            for(int i=0;i<seconds.length;i++)if(seconds[i]==current)selected=i;
            new HaiagaruDialog.Builder(activity).setTitle(title)
                    .setSingleChoiceItems(labels,selected,(dialog,index)->{
                        prefs.edit().putInt(VoicevoxRuntime.KEEP_MODEL_SECONDS,seconds[index]).apply();
                        VoicevoxRuntime.applyKeepModelSetting(activity);
                        update.run();
                        dialog.dismiss();
                    }).setNegativeButton("閉じる",null).show();
        });
        layout.addView(setting);
        TextView explanation=new TextView(activity);
        explanation.setText("停止や終了のあと、音声モデルを保持する時間です。保持中は次の読み上げを早く始められます。端末のメモリが不足したときは、使用していないモデルを先に解放します。");
        layout.addView(explanation);
    }
    private static void addScale(LinearLayout layout, Activity activity, android.content.SharedPreferences prefs,
                                 String key, String name) {
        Button setting = new Button(activity);
        Runnable updateTitle = () -> setting.setText(name + "　" + prefs.getInt(key,100) + "%");
        updateTitle.run();
        setting.setTag(SettingLinkEntry.KEY_TAG,key);
        setting.setOnClickListener(v -> {
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            LiveSettings.Range bar = new LiveSettings.Range(activity);
            bar.setMax(150);
            bar.setProgress(Math.max(0,Math.min(150,prefs.getInt(key,100)-50)));
            bar.setContentDescription(name);
            bar.setValueLabel(value -> (value+50) + "%");
            SpeechPreview sample = new SpeechPreview(activity);
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                private boolean dragging;
                private void save(int progress) {
                    int value = progress + 50;
                    if (prefs.getInt(key,100) == value) return;
                    prefs.edit().putInt(key,value).apply();
                    updateTitle.run();
                    sample.schedule();
                }
                public void onProgressChanged(SeekBar view,int value,boolean user) {
                    if (user && !dragging) save(value);
                }
                public void onStartTrackingTouch(SeekBar view) { dragging = true; }
                public void onStopTrackingTouch(SeekBar view) { dragging = false; save(view.getProgress()); }
            });
            content.addView(bar);
            Button play = new Button(activity);
            play.setText("サンプルを再生");
            play.setOnClickListener(ignored -> sample.schedule());
            content.addView(play);
            new HaiagaruDialog.Builder(activity).setTitle(name).setView(content)
                    .setPositiveButton("閉じる",null).setOnDismissListener(d -> sample.close()).show();
        });
        layout.addView(setting);
    }

    private static final class SpeechPreview {
        private static final String SAMPLE = "こんにちは。読み上げのサンプルです。";
        private final Activity activity;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable preview = this::play;
        private VoicevoxRuntime voicevox;
        private TextToSpeech tts;
        private boolean ready, closed;

        SpeechPreview(Activity activity) { this.activity = activity; }
        void schedule() { handler.removeCallbacks(preview); handler.postDelayed(preview,250); }
        void play() {
            if (closed || activity.isDestroyed()) return;
            if (active != null) active.pause();
            SharedPreferences prefs = FeatureSwitches.prefs(activity);
            String engine = prefs.getString(ENGINE,"");
            if (VoicevoxRuntime.ENGINE.equals(engine)) {
                if (!VoicevoxRuntime.selected(activity)) { previewError(); return; }
                if (voicevox == null) voicevox = new VoicevoxRuntime(activity);
                voicevox.play(SAMPLE,() -> {},this::previewError);
                return;
            }
            if (tts == null) {
                tts = new TextToSpeech(activity,status -> handler.post(() -> {
                    if (closed) return;
                    ready = status == TextToSpeech.SUCCESS && tts.setLanguage(Locale.JAPANESE) >= TextToSpeech.LANG_AVAILABLE;
                    if (ready) play(); else previewError();
                }),engine.isEmpty() ? null : engine);
            } else if (ready) {
                tts.setSpeechRate(prefs.getInt(RATE,100)/100f);
                tts.setPitch(prefs.getInt(PITCH,100)/100f);
                tts.speak(SAMPLE,TextToSpeech.QUEUE_FLUSH,null,"haiagaru-speech-preview");
            }
        }
        void previewError() { Toast.makeText(activity,"読み上げサンプルを再生できませんでした",Toast.LENGTH_SHORT).show(); }
        void close() {
            closed = true;
            handler.removeCallbacksAndMessages(null);
            if (voicevox != null) voicevox.close();
            if (tts != null) { tts.stop(); tts.shutdown(); }
        }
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

    static void prepareVisibleThread(Activity activity, android.view.View view) {
        if (view == null || active != null) return;
        SharedPreferences prefs=FeatureSwitches.prefs(activity);
        if (!prefs.getBoolean(ENABLED,false) || !VoicevoxRuntime.ENGINE.equals(prefs.getString(ENGINE,""))) return;
        view.postDelayed(() -> {
            if (active == null && view.isShown() && view.hasWindowFocus()
                    && prefs.getBoolean(ENABLED,false) && VoicevoxRuntime.ENGINE.equals(prefs.getString(ENGINE,"")))
                VoicevoxRuntime.warm(activity);
        },2000);
    }

    static void toolbar(Activity activity, Object fragment) {
        ThreadSpeech speech = active;
        if (speech == null) { ExtraQuickFilters.speakCurrentThread(activity,fragment); return; }
        if (speech.paused) { speech.resume(); return; }
        speech.pause();
        new HaiagaruDialog.Builder(activity).setTitle("読み上げを一時停止しました")
                .setItems(new String[]{"再開","クリア"},(dialog,which) -> {
                    if (active != speech) return;
                    if (which == 0) speech.resume(); else clear(activity);
                }).setNegativeButton("閉じる",null).show();
    }

    private static void clear(Context context) {
        synchronized(ThreadSpeech.class) { pending = null; }
        if (active != null) active.pause();
        context.stopService(new Intent(context,ThreadSpeech.class));
    }

    static void start(Activity activity, List<Post> posts, Follow follow, ThreadWatchRead.Location thread, int firstUnread, boolean whole){
        if(!FeatureSwitches.prefs(activity).getBoolean(ENABLED,false)){Toast.makeText(activity,"読み上げ機能を設定でオンにしてください",Toast.LENGTH_SHORT).show();return;}
        synchronized(ThreadSpeech.class){pending=new Request(activity,posts, follow, thread,firstUnread,whole);}
        Intent intent=new Intent(activity,ThreadSpeech.class);
        if(Build.VERSION.SDK_INT>=26)activity.startForegroundService(intent);else activity.startService(intent);
    }
    private void pause() {
        if (paused) return;
        paused = true;
        pausedInBackground = false;
        main.removeCallbacks(refresh);
        if (voicevox != null) { voicevox.pause(); return; }
        if (tts != null && utterance != null) {
            offset = chunkStart;
            utterance = null;
            generation++;
            tts.stop();
        }
    }
    private void resume() {
        if (!paused) return;
        paused = false;
        pausedInBackground = false;
        if (voicevox != null && utterance != null) voicevox.resume();
        else speak();
    }
    @Override public void onCreate(){
        super.onCreate();
        getApplication().registerActivityLifecycleCallbacks(lifecycle);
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
                @Override public void onDone(String id){main.post(()->{if(id != null && id.equals(utterance))finishedChunk();});}
                @Override public void onError(String id){main.post(()->{if(id != null && id.equals(utterance))stopSelf();});}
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
        Request request;
        synchronized(ThreadSpeech.class){request=pending;pending=null;}
        if(request==null){stopSelf();return START_NOT_STICKY;}
        active = this;
        Activity host=request.host.get();
        if (host!=null && !host.isFinishing() && host.getWindow().getDecorView().isShown()) startedActivities.add(host);
        main.removeCallbacks(refresh);
        lines=request.posts;follow=request.follow;target=request.target;whole=request.whole;
        position=0;offset=0;generation++;currentText="";utterance=null;paused=false;pausedInBackground=false;positioned=false;lastMarked=0;
        prefetchedText.clear();
        if(voicevox!=null)voicevox.stop();else if(ready&&tts!=null)tts.stop();
        if (request.firstUnread >= 1 || target == null) {
            moveToFirst(Math.max(1,request.firstUnread));
        } else {
            int ticket=generation;
            PROGRESS_IO.execute(() -> {
                int first = Math.max(1,ThreadWatchRead.count(this,request.target)+1);
                main.post(() -> { if(ticket==generation && active==this) moveToFirst(first); });
            });
        }
        return START_NOT_STICKY;
    }

    private void moveToFirst(int number) {
        while (position < lines.size() && lines.get(position).number < number) position++;
        lastMarked = number - 1;
        positioned = true;
        if (position >= lines.size() && !followsReload())
            Toast.makeText(this,"読み上げる未読レスがありません",Toast.LENGTH_SHORT).show();
        speak();
    }

    private boolean followsReload() {
        return follow != null && FeatureSwitches.prefs(this).getBoolean(FOLLOW,false);
    }

    private static int chunkEnd(String text, int offset, int limit) {
        int end=Math.min(text.length(),offset+limit);
        if (end == text.length()) return end;
        for (int index=end-1;index>=offset+limit/2;index--) {
            if ("。！？!?\n、".indexOf(text.charAt(index))>=0) return index+1;
        }
        return Character.isHighSurrogate(text.charAt(end-1)) ? end-1 : end;
    }

    private void speak(){
        if(!ready || !positioned || paused || utterance != null)return;
        SharedPreferences prefs=FeatureSwitches.prefs(this);
        if (position >= lines.size() && followsReload()) {
            try {
                List<Post> more = follow.refresh();
                if (more == null) follow = null;
                else lines.addAll(more);
            } catch (Exception error) {
                android.util.Log.w("Haiagaru", "Unable to read new responses", error);
                follow = null;
            }
        }
        while(position<lines.size()){
            if(offset==0) {
                currentText=prefetchedText.remove(position);
                if (currentText == null) currentText=lines.get(position).text(prefs);
            }
            if(offset<currentText.length()){
                int limit = voicevox == null ? TextToSpeech.getMaxSpeechInputLength() : voicevoxChunkLimit(offset);
                int end=chunkEnd(currentText,offset,limit);
                String text=currentText.substring(offset,end);
                utterance="reply-"+generation+"-"+position+"-"+offset;
                chunkStart=offset;
                offset=end;
                if (voicevox != null) {
                    voicevox.play(text,this::finishedChunk,()->{Toast.makeText(this,"VOICEVOXで読み上げできませんでした。音声モデルの設定を確認してください",Toast.LENGTH_LONG).show();stopSelf();});
                    prefetchVoicevox(prefs);
                    return;
                }
                tts.setSpeechRate(Math.max(50,Math.min(200,prefs.getInt(RATE,100)))/100f);
                tts.setPitch(Math.max(50,Math.min(200,prefs.getInt(PITCH,100)))/100f);
                if(tts.speak(text,TextToSpeech.QUEUE_FLUSH,null,utterance)==TextToSpeech.SUCCESS)return;
                utterance=null;
                stopSelf();
                return;
            }
            position++;offset=0;currentText="";
        }
        if (followsReload()) main.postDelayed(refresh,2000); else stopSelf();
    }

    private static int prefetchCount(SharedPreferences prefs) {
        return Math.max(0,Math.min(MAX_PREFETCH,prefs.getInt(PREFETCH,DEFAULT_PREFETCH)));
    }

    private static int voicevoxChunkLimit(int offset) {
        return offset == 0 ? 28 : 56;
    }

    private void prefetchVoicevox(SharedPreferences prefs) {
        int count=whole ? prefetchCount(prefs) : 0;
        int last=Math.min(lines.size()-1,position+count);
        prefetchedText.keySet().removeIf(index -> index <= position || index > last);
        List<String> upcoming=new ArrayList<>();
        // Bound the number of prepared audio files even when a response is very long.
        int maxChunks=Math.max(2,count*2+2);
        for (int index=position;index<=last && upcoming.size()<maxChunks;index++) {
            String text=index==position ? currentText : prefetchedText.computeIfAbsent(index,i -> lines.get(i).text(prefs));
            int start=index==position ? offset : 0;
            while (start<text.length() && upcoming.size()<maxChunks) {
                int end=chunkEnd(text,start,voicevoxChunkLimit(start));
                upcoming.add(text.substring(start,end));
                start=end;
            }
        }
        voicevox.prefetch(upcoming);
    }

    private void finishedChunk() {
        if (utterance == null) return;
        utterance = null;
        if (offset >= currentText.length()) {
            Post post=lines.get(position);
            if (post.number > lastMarked && target != null) {
                lastMarked=post.number;
                ThreadWatchRead.Location completed=target;
                PROGRESS_IO.execute(() -> ThreadWatchRead.markThrough(this,completed,post.number));
            }
            position++; offset=0; currentText="";
            if (!whole) { stopSelf(); return; }
        }
        speak();
    }
    static String clean(String text,android.content.SharedPreferences p){
        if(p.getBoolean(URLS,true))text=SPEECH_URL.matcher(text).replaceAll("");
        if(p.getBoolean(DATES,true))text=text.replaceAll("(?<![0-9])(?:[0-9]{2,4}/)?[0-9]{1,2}/[0-9]{1,2}(?:[（(].{1,4}[）)])?|(?<![0-9])[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?(?:\\.[0-9]+)?","");
        if(p.getBoolean(LAUGHTER,true))text=text.replaceAll("[wWｗＷ]{2,}","");
        return text.trim();
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onDestroy(){if(active==this)active=null;generation++;ready=false;if(voicevox!=null)voicevox.close();main.removeCallbacksAndMessages(null);if(tts!=null){tts.stop();tts.shutdown();}unregisterReceiver(screen);getApplication().unregisterActivityLifecycleCallbacks(lifecycle);super.onDestroy();}
}
