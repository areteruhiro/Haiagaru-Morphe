package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;
import dalvik.system.DexClassLoader;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;

/** Official VOICEVOX CORE, ONNX Runtime and VVM assets, installed on demand. */
final class VoicevoxRuntime {
    static final String ENGINE = "haiagaru:voicevox";
    static final String MODEL = "threadSpeechVoicevoxModel", STYLE = "threadSpeechVoicevoxStyle";
    private static final String PREFIX = "jp.hiroshiba.voicevoxcore.";
    private static final String BASE = "https://github.com/";
    private static final long CORE_BYTES = 25367032L, DICT_BYTES = 23646843L;
    private static final String DICT = "open_jtalk_dic_utf_8-1.11";
    static final String KEEP_MODEL_SECONDS = "threadSpeechVoicevoxKeepModelSeconds";
    static final int DEFAULT_KEEP_MODEL_SECONDS = 30;
    static final int MAX_KEEP_MODEL_SECONDS = 900;
    private static final ScheduledThreadPoolExecutor WORK = new ScheduledThreadPoolExecutor(1);
    static { WORK.setRemoveOnCancelPolicy(true); }
    private static final Object MODEL_LIFETIME = new Object();
    private static ScheduledFuture<?> pendingRelease;
    private static int modelUsers, releaseGeneration;
    private static boolean memoryCallbacksRegistered;
    private static volatile int warmGeneration;
    private static volatile boolean warming;
    private static DexClassLoader loader;
    private static Object synthesizer;
    private static UUID loadedId;
    private static String loadedModel;
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Clip> queue = new ArrayDeque<>();
    private Clip active;
    private boolean paused;
    private boolean holdingModel;

    private final class Clip {
        final String text, key, model;
        final int style, rate, pitch;
        volatile boolean canceled;
        File file;
        MediaPlayer player;
        boolean prepared, playing, error;
        Runnable done, failed;
        Clip(String text) {
            this.text=text;
            android.content.SharedPreferences prefs=FeatureSwitches.prefs(app);
            model=prefs.getString(MODEL,""); style=prefs.getInt(STYLE,-1);
            rate=prefs.getInt(ThreadSpeech.RATE,100); pitch=prefs.getInt(ThreadSpeech.PITCH,100);
            key=model+":"+style+":"+rate+":"+pitch+":"+text;
        }
    }

    VoicevoxRuntime(Context context) { app = context.getApplicationContext(); }

    static int keepModelSeconds(android.content.SharedPreferences prefs) {
        return Math.max(0,Math.min(MAX_KEEP_MODEL_SECONDS,
                prefs.getInt(KEEP_MODEL_SECONDS,DEFAULT_KEEP_MODEL_SECONDS)));
    }

    private static void registerMemoryCallbacks(Context app) {
        synchronized (MODEL_LIFETIME) {
            if (memoryCallbacksRegistered) return;
            app.registerComponentCallbacks(new android.content.ComponentCallbacks2() {
                @Override public void onConfigurationChanged(android.content.res.Configuration config) {}
                @Override public void onLowMemory() { releaseIdleModelUnderPressure(); }
                @Override public void onTrimMemory(int level) {
                    if (level==TRIM_MEMORY_RUNNING_LOW || level==TRIM_MEMORY_RUNNING_CRITICAL
                            || level>=TRIM_MEMORY_MODERATE) releaseIdleModelUnderPressure();
                }
            });
            memoryCallbacksRegistered=true;
        }
    }

    private static void releaseIdleModelUnderPressure() {
        synchronized (MODEL_LIFETIME) {
            if (modelUsers!=0) return;
            warmGeneration++;
            scheduleModelRelease(0);
        }
    }

    static void applyKeepModelSetting(Context context) {
        scheduleModelRelease(keepModelSeconds(FeatureSwitches.prefs(context)));
    }

    private static void cancelReleaseLocked() {
        releaseGeneration++;
        if (pendingRelease!=null) pendingRelease.cancel(false);
        pendingRelease=null;
    }

    private static void scheduleModelRelease(int seconds) {
        synchronized (MODEL_LIFETIME) {
            if (modelUsers!=0) return;
            cancelReleaseLocked();
            int generation=releaseGeneration;
            pendingRelease=WORK.schedule(()->{
                synchronized (MODEL_LIFETIME) {
                    if (modelUsers!=0 || generation!=releaseGeneration) return;
                    pendingRelease=null;
                }
                releaseModel();
            },seconds,TimeUnit.SECONDS);
        }
    }

    private void useModel() {
        registerMemoryCallbacks(app);
        synchronized (MODEL_LIFETIME) {
            warmGeneration++;
            cancelReleaseLocked();
            if (!holdingModel) {
                holdingModel=true;
                modelUsers++;
            }
        }
    }

    private void idleModel() {
        synchronized (MODEL_LIFETIME) {
            if (!holdingModel) return;
            holdingModel=false;
            modelUsers--;
            applyKeepModelSetting(app);
        }
    }
    static boolean supported() {
        return Build.VERSION.SDK_INT >= 26 && android.os.Process.is64Bit()
                && (Build.SUPPORTED_64_BIT_ABIS.length > 0)
                && ("arm64-v8a".equals(Build.SUPPORTED_64_BIT_ABIS[0]) || "x86_64".equals(Build.SUPPORTED_64_BIT_ABIS[0]));
    }
    private static File root(Context app) { return new File(app.getFilesDir(), "haiagaru/voicevox-0.17.3"); }
    private static File modelFile(Context app, String name) { return new File(root(app), name); }
    static boolean installed(Context app) { return new File(root(app), "runtime-ready").isFile(); }
    static long bytes() { return CORE_BYTES + DICT_BYTES + (arm() ? 6459115L : 7115144L); }
    private static boolean arm() { return Build.SUPPORTED_64_BIT_ABIS.length > 0 && "arm64-v8a".equals(Build.SUPPORTED_64_BIT_ABIS[0]); }
    private static void mkdir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("保存先を作成できません");
    }
    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }
    private static void save(InputStream in, File file) throws IOException {
        mkdir(file.getParentFile());
        try (OutputStream out = new FileOutputStream(file)) { copy(in, out); }
    }
    private static void download(String path, long size, String sha, File target) throws Exception {
        mkdir(target.getParentFile());
        File temp = File.createTempFile("download-", ".part", target.getParentFile());
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BASE + path).openConnection();
            connection.setConnectTimeout(30000); connection.setReadTimeout(60000);
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = connection.getInputStream(); OutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536]; int n; long count = 0;
                while ((n = input.read(buffer)) != -1) {
                    count += n;
                    if (count > size) throw new IOException("ダウンロードサイズが一致しません");
                    digest.update(buffer, 0, n); output.write(buffer, 0, n);
                }
                if (count != size) throw new IOException("ダウンロードサイズが一致しません");
            }
            StringBuilder actual = new StringBuilder();
            for (byte b : digest.digest()) actual.append(String.format(Locale.ROOT, "%02x", b & 255));
            if (!sha.equalsIgnoreCase(actual.toString())) throw new IOException("ダウンロードの検証に失敗しました");
            if (!temp.renameTo(target)) throw new IOException("ファイルを保存できません");
        } finally { if (connection != null) connection.disconnect(); temp.delete(); }
    }
    private static void untar(File archive, File destination, String prefix, Set<String> allowed) throws IOException {
        try (DataInputStream input = new DataInputStream(new GZIPInputStream(new FileInputStream(archive)))) {
            byte[] header = new byte[512], buffer = new byte[65536];
            while (true) {
                input.readFully(header);
                if (header[0] == 0) break;
                String path = new String(header, 0, 100, "UTF-8").split("\\x00", 2)[0];
                long size = Long.parseLong(new String(header, 124, 12, "US-ASCII").trim(), 8);
                String name = path.startsWith(prefix) ? path.substring(prefix.length()) : "";
                boolean extract = allowed.contains(name) && (header[156] == 0 || header[156] == '0');
                OutputStream out = extract ? new FileOutputStream(new File(destination, name)) : null;
                try {
                    long left = size;
                    while (left > 0) {
                        int count = (int)Math.min(left, buffer.length);
                        input.readFully(buffer, 0, count);
                        if (out != null) out.write(buffer, 0, count);
                        left -= count;
                    }
                } finally { if (out != null) out.close(); }
                int pad = (int)((512 - size % 512) % 512);
                input.readFully(buffer, 0, pad);
            }
        }
        for (String name : allowed) if (!new File(destination, name).isFile()) throw new IOException("展開ファイル不足: " + name);
    }
    static synchronized void install(Context app) throws Exception {
        if (installed(app)) return;
        if (!supported()) throw new IOException("64ビットAndroid 8.0以上が必要です");
        File dir = root(app), lib = new File(dir,"lib"), dict = new File(dir,DICT);
        mkdir(lib); mkdir(dict);
        File core = new File(dir,"core.zip"), runtime = new File(dir,"runtime.tgz"), dictionary = new File(dir,"dictionary.tgz");
        try {
            download("VOICEVOX/voicevox_core/releases/download/0.17.3/java_packages.zip", CORE_BYTES,
                    "a7f21bf8bb0e2ff5b81fa6c6c4130a999512edb44a07cd566263bd893707d12e", core);
            String abi = arm() ? "arm64-v8a" : "x86_64";
            File aar = new File(dir,"core.aar");
            try {
                try (ZipFile zip = new ZipFile(core)) {
                    ZipEntry entry = zip.getEntry("jp/hiroshiba/voicevoxcore/voicevoxcore-android/0.17.3/voicevoxcore-android-0.17.3.aar");
                    if (entry == null) throw new IOException("Android AARがありません");
                    try (InputStream in = zip.getInputStream(entry)) { save(in, aar); }
                }
                try (ZipFile zip = new ZipFile(aar)) {
                    for (String name : new String[]{"libc++_shared.so","libvoicevox_core_java_api.so"}) {
                        ZipEntry entry = zip.getEntry("jni/" + abi + "/" + name);
                        if (entry == null) throw new IOException("Androidライブラリがありません");
                        try (InputStream in = zip.getInputStream(entry)) { save(in, new File(lib,name)); }
                    }
                }
            } finally { aar.delete(); core.delete(); }
            String rt = "voicevox_onnxruntime-android-" + (arm() ? "arm64" : "x64") + "-1.23.2";
            download("VOICEVOX/onnxruntime-builder/releases/download/voicevox_onnxruntime-1.23.2/" + rt + ".tgz",
                    arm() ? 6459115L : 7115144L, arm() ? "43e6fc2a89ea6412d4cc20215042a3b34da22fdf05c1bb76256a686f82378d46" :
                    "807e2ea50dfb2a309416adb1cee6edc53d3d8eae1d702ad4e6f199a0f91f2d24", runtime);
            untar(runtime, lib, rt + "/lib/", Collections.singleton("libvoicevox_onnxruntime.so"));
            runtime.delete();
            download("r9y9/open_jtalk/releases/download/v1.11.1/" + DICT + ".tar.gz", DICT_BYTES,
                    "fe6ba0e43542cef98339abdffd903e062008ea170b04e7e2a35da805902f382a", dictionary);
            untar(dictionary, dict, DICT + "/", new HashSet<>(Arrays.asList("matrix.bin","sys.dic","char.bin","unk.dic","right-id.def","left-id.def","pos-id.def","rewrite.def","COPYING")));
            try (InputStream in = app.getAssets().open("haiagaru-voicevox-api.zip")) {
                File dex = new File(dir,"api.zip");
                dex.delete();
                save(in, dex);
                if (!dex.setReadOnly()) throw new IOException("音声APIに書き込み保護を設定できません");
            }
            if (!new File(dir,"runtime-ready").createNewFile()) throw new IOException("インストール結果を保存できません");
        } finally { core.delete(); runtime.delete(); dictionary.delete(); }
    }
    private static JSONArray catalog(Context app) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = app.getAssets().open("haiagaru-voicevox-models.json")) { copy(in,out); }
        return new JSONArray(out.toString("UTF-8"));
    }
    static boolean selected(Context app) {
        String name = FeatureSwitches.prefs(app).getString(MODEL,"");
        return installed(app) && name.matches("(?:[0-9]+|n0)\\.vvm") && modelFile(app,name).isFile();
    }
    static void addSettings(Activity activity, LinearLayout root) {
        Button button = new Button(activity);
        button.setText("VOICEVOX・音声モデルの管理");
        button.setOnClickListener(v -> show(activity));
        root.addView(button);
    }
    private static void show(Activity activity) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(activity); scroll.addView(layout);
        HaiagaruDialog dialog = new HaiagaruDialog.Builder(activity).setTitle("VOICEVOX")
                .setView(scroll).setNegativeButton("閉じる",null).create();
        TextView info = new TextView(activity);
        info.setText("VOICEVOX CORE 0.17.3 / ONNX Runtime 1.23.2 / VVM 0.17.1\n端末内で音声を合成します。音声モデルは必要なものだけ取得できます。");
        layout.addView(info);
        if (!supported()) {
            info.append("\n64ビットAndroid 8.0以上が必要です");
            dialog.show(); return;
        }
        Button terms = new Button(activity); terms.setText("VOICEVOX・音声モデル利用規約");
        terms.setOnClickListener(v -> activity.startActivity(new Intent(Intent.ACTION_VIEW,
                android.net.Uri.parse("https://github.com/VOICEVOX/voicevox_vvm/releases/tag/0.17.1"))));
        layout.addView(terms);
        TextView coreName = new TextView(activity);
        coreName.setText("VOICEVOX本体・日本語辞書");
        layout.addView(coreName);
        OptionalRuntimeAssets.addDownload(activity, layout, bytes(), installed(activity), () -> install(activity), () -> {});
        try {
            JSONArray models = catalog(activity);
            for (int i = 0; i < models.length(); i++) {
                JSONObject model = models.getJSONObject(i);
                String file = model.getString("file");
                JSONArray styles = model.getJSONArray("styles");
                LinkedHashSet<String> names = new LinkedHashSet<>();
                ArrayList<String> labels = new ArrayList<>();
                ArrayList<Integer> ids = new ArrayList<>();
                for (int j = 0; j < styles.length(); j++) {
                    JSONObject style = styles.getJSONObject(j);
                    names.add(style.getString("name"));
                    labels.add("VOICEVOX:" + style.getString("name") + "（" + style.getString("style") + "）");
                    ids.add(style.getInt("id"));
                }
                TextView name = new TextView(activity);
                name.setText(file + "  " + android.text.TextUtils.join("・",names));
                layout.addView(name);
                File target = modelFile(activity,file);
                Button choose = new Button(activity); choose.setText("このモデルの音声を選択");
                choose.setEnabled(target.isFile());
                long bytes = model.getLong("size");
                String sha = model.getString("sha");
                OptionalRuntimeAssets.addDownload(activity, layout, bytes, target.isFile(),
                        () -> download("VOICEVOX/voicevox_vvm/releases/download/0.17.1/" + file, bytes, sha, target),
                        () -> choose.setEnabled(true));
                choose.setOnClickListener(v -> new HaiagaruDialog.Builder(activity).setTitle("音声を選択")
                        .setSingleChoiceItems(labels.toArray(new String[0]), -1, (d,which) -> {
                            FeatureSwitches.prefs(activity).edit().putString(MODEL,file).putInt(STYLE,ids.get(which))
                                    .putString(ThreadSpeech.ENGINE, ENGINE).apply();
                            activity.stopService(new Intent(activity,ThreadSpeech.class));
                            choose.setText(labels.get(which)); d.dismiss();
                        }).setNegativeButton("閉じる",null).show());
                if (file.equals(FeatureSwitches.prefs(activity).getString(MODEL,""))) {
                    int index = ids.indexOf(FeatureSwitches.prefs(activity).getInt(STYLE,-1));
                    if (index >= 0) choose.setText(labels.get(index));
                }
                layout.addView(choose);
            }
        } catch (Exception error) { info.append("\n音声一覧の読み込みに失敗しました"); }
        dialog.show();
    }
    private static Object call(Object object, String method, Class<?>[] types, Object... args) throws Exception {
        return object.getClass().getMethod(method,types).invoke(object,args);
    }
    private static Class<?> type(String name) throws Exception { return loader.loadClass(PREFIX+name); }
    private static void prepareModel(Context app,String model) throws Exception {
        File dir = root(app);
        if (loader == null) loader = new DexClassLoader(new File(dir,"api.zip").getPath(), app.getCodeCacheDir().getPath(),
                new File(dir,"lib").getPath(), ClassLoader.getSystemClassLoader());
        if (synthesizer == null) {
            Class<?> onnxClass = type("blocking.Onnxruntime"), dictClass = type("blocking.OpenJtalk");
            Object config = onnxClass.getMethod("loadOnce").invoke(null);
            call(config,"filename",new Class<?>[]{String.class},new File(dir,"lib/libvoicevox_onnxruntime.so").getPath());
            Object onnx = call(config,"perform",new Class<?>[0]);
            Object jtalk = dictClass.getConstructor(String.class).newInstance(new File(dir,DICT).getPath());
            Object builder = type("blocking.Synthesizer").getMethod("builder",onnxClass,dictClass).invoke(null,onnx,jtalk);
            call(builder,"cpuNumThreads",new Class<?>[]{int.class},Math.max(2,Math.min(4,Runtime.getRuntime().availableProcessors()/2)));
            synthesizer = call(builder,"build",new Class<?>[0]);
        }
        if (!model.equals(loadedModel)) {
            if (loadedId != null) { call(synthesizer,"unloadVoiceModel",new Class<?>[]{UUID.class},loadedId); loadedId = null; loadedModel = null; }
            Class<?> fileClass = type("blocking.VoiceModelFile");
            try (Closeable voice = (Closeable)fileClass.getConstructor(String.class).newInstance(modelFile(app,model).getPath())) {
                Object config = call(synthesizer,"loadVoiceModel",new Class<?>[]{fileClass},voice);
                call(config,"perform",new Class<?>[0]);
                loadedId = (UUID)fileClass.getField("id").get(voice);
                loadedModel = model;
            }
        }
    }
    private static byte[] synthesize(Context app, String text, String model, int style, int rate, int pitch) throws Exception {
        prepareModel(app,model);
        Object query = call(synthesizer,"createAudioQuery",new Class<?>[]{String.class,int.class},text,style);
        Class<?> queryClass = type("AudioQuery");
        queryClass.getField("speedScale").setDouble(query,Math.max(50,Math.min(200,rate))/100.0);
        queryClass.getField("pitchScale").setDouble(query,Math.log(Math.max(50,Math.min(200,pitch))/100.0)/Math.log(2)*0.15);
        // Avoid adding artificial silence on both sides of every short chunk.
        queryClass.getField("prePhonemeLength").setDouble(query,0.035);
        queryClass.getField("postPhonemeLength").setDouble(query,0.035);
        Object config = call(synthesizer,"synthesis",new Class<?>[]{queryClass,int.class},query,style);
        return (byte[])call(config,"perform",new Class<?>[0]);
    }
    /** Prepare a selected model while a thread is already visible. Synthesis claims it on demand. */
    static void warm(Context context) {
        if (warming || !selected(context)) return;
        Context app=context.getApplicationContext();
        registerMemoryCallbacks(app);
        String model=FeatureSwitches.prefs(app).getString(MODEL,"");
        int ticket;
        synchronized (MODEL_LIFETIME) {
            if (warming || modelUsers!=0) return;
            ticket=++warmGeneration;
            warming=true;
            cancelReleaseLocked();
        }
        WORK.execute(() -> {
            int priority=android.os.Process.getThreadPriority(android.os.Process.myTid());
            try {
                if (ticket != warmGeneration) return;
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                prepareModel(app,model);
            } catch (Exception | LinkageError error) {
                android.util.Log.d("Haiagaru","VOICEVOX warm-up unavailable",error);
            } finally {
                android.os.Process.setThreadPriority(priority);
                warming=false;
                if (ticket==warmGeneration) applyKeepModelSetting(app);
            }
        });
    }

    private String synthesisKey(String text) {
        android.content.SharedPreferences prefs = FeatureSwitches.prefs(app);
        return prefs.getString(MODEL,"") + ":" + prefs.getInt(STYLE,-1) + ":"
                + prefs.getInt(ThreadSpeech.RATE,100) + ":" + prefs.getInt(ThreadSpeech.PITCH,100) + ":" + text;
    }
    private byte[] render(Clip clip) throws Exception {
        if (!installed(app) || !clip.model.matches("(?:[0-9]+|n0)\\.vvm") || !modelFile(app,clip.model).isFile())
            throw new IOException("VOICEVOXの音声モデルを設定してください");
        return synthesize(app,clip.text,clip.model,clip.style,clip.rate,clip.pitch);
    }
    /** Keep existing work in playback order and synthesize only newly requested chunks. */
    void prefetch(List<String> texts) {
        List<Clip> old=new ArrayList<>(queue);
        int keep=0;
        while (keep<old.size() && keep<texts.size() && old.get(keep).key.equals(synthesisKey(texts.get(keep)))) keep++;
        while (queue.size()>keep) release(queue.removeLast());
        for (int index=keep;index<texts.size();index++) {
            Clip clip=new Clip(texts.get(index));
            queue.addLast(clip);
            synthesizeClip(clip);
        }
        prepare(queue.peekFirst());
    }

    void play(String text, Runnable done, Runnable failed) {
        useModel();
        paused=false;
        if (active!=null) release(active);
        Clip clip=queue.peekFirst();
        if (clip!=null && clip.key.equals(synthesisKey(text))) {
            queue.removeFirst();
        } else {
            clearQueue();
            clip=new Clip(text);
            synthesizeClip(clip);
        }
        active=clip;
        clip.done=done;
        clip.failed=failed;
        if (clip.error) { fail(clip); return; }
        prepare(clip);
        startPlayer(clip);
        prepare(queue.peekFirst());
    }

    private void synthesizeClip(Clip clip) {
        WORK.execute(() -> {
            if (clip.canceled) return;
            File wav=null;
            try {
                byte[] data=render(clip);
                if (clip.canceled) return;
                wav=File.createTempFile("voicevox-", ".wav",app.getCacheDir());
                try (OutputStream out=new FileOutputStream(wav)) { out.write(data); }
                File file=wav;
                main.post(() -> {
                    if (clip.canceled) { file.delete(); return; }
                    clip.file=file;
                    if (clip==active || clip==queue.peekFirst()) prepare(clip);
                });
            } catch (Exception | LinkageError error) {
                if (wav!=null) wav.delete();
                android.util.Log.e("Haiagaru","VOICEVOX synthesis failed",error);
                main.post(() -> fail(clip));
            }
        });
    }

    /** Prepare the immediate successor during playback, so handoff requires only start(). */
    private void prepare(Clip clip) {
        if (clip==null || clip.canceled || clip.error || clip.file==null || clip.player!=null) return;
        try {
            MediaPlayer player=new MediaPlayer();
            clip.player=player;
            player.setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
            player.setDataSource(clip.file.getPath());
            player.setOnCompletionListener(p -> {
                if (clip!=active || clip.canceled) return;
                Runnable done=clip.done;
                active=null;
                release(clip);
                done.run();
                if(active==null)idleModel();
            });
            player.setOnErrorListener((p,w,e) -> { fail(clip); return true; });
            player.setOnPreparedListener(p -> {
                if (clip.canceled) return;
                clip.prepared=true;
                startPlayer(clip);
            });
            player.prepareAsync();
        } catch (Exception error) { fail(clip); }
    }

    private void fail(Clip clip) {
        if (clip.canceled) return;
        clip.error=true;
        if (clip==active) {
            Runnable failed=clip.failed;
            stop();
            failed.run();
        }
    }

    void pause() {
        paused=true;
        if (active!=null && active.playing) {
            active.player.pause();
            active.playing=false;
        }
    }
    void resume() {
        paused=false;
        startPlayer(active);
    }
    private void startPlayer(Clip clip) {
        if (clip==null || clip!=active || paused || !clip.prepared || clip.playing || clip.canceled) return;
        clip.player.start();
        clip.playing=true;
    }
    void close() {
        stop();
    }
    private static void releaseModel() {
        try {
            if (synthesizer != null && loadedId != null)
                call(synthesizer,"unloadVoiceModel",new Class<?>[]{UUID.class},loadedId);
        } catch (Exception | LinkageError error) {
            android.util.Log.w("Haiagaru","Unable to unload VOICEVOX model",error);
            synthesizer = null;
        } finally { loadedId = null; loadedModel = null; }
    }
    void stop() {
        paused=false;
        if (active!=null) { release(active); active=null; }
        clearQueue();
        idleModel();
    }
    private void clearQueue() {
        while (!queue.isEmpty()) release(queue.removeFirst());
    }
    private void release(Clip clip) {
        clip.canceled=true;
        if (clip.player!=null) { clip.player.release(); clip.player=null; }
        if (clip.file!=null) { clip.file.delete(); clip.file=null; }
    }
}
