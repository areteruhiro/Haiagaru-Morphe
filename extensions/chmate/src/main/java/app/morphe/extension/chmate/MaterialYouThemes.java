package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.widget.*;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Optional palette editor. NativeThemeSync owns the actual ChMate theme selection. */
final class MaterialYouThemes {
    static final String PALETTE = "materialYouPalette";
    private static final String ASSET = "haiagaru-material-you.json";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile String selected;
    private static volatile Boolean available;
    static boolean enabled() { return Boolean.TRUE.equals(available); }
    private static Context app;
    private MaterialYouThemes() {}

    static boolean available(Context context) {
        if (available == null) {
            try (InputStream input = context.getAssets().open(ASSET)) {
                available = input.read() >= 0;
            } catch (IOException absent) { available = false; }
        }
        return available;
    }

    static String selected() { return selected; }
    static Context context() { return app; }

    static void initialize(Context context) {
        if (!available(context) || app != null) return;
        app = context.getApplicationContext();
        IO.execute(()->{
            MaterialYouIconPack.load(app);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(EmojiFontFallback::refreshVisibleRows);
        });
        FeatureSwitches.prefs(app).registerOnSharedPreferenceChangeListener(LISTENER);
        app.registerComponentCallbacks(new android.content.ComponentCallbacks() {
            public void onConfigurationChanged(android.content.res.Configuration config) {
                if ("wallpaper".equals(FeatureSwitches.prefs(app).getString(PALETTE, ""))) reload();
            }
            public void onLowMemory() {}
        });
        reload();
    }

    private static final SharedPreferences.OnSharedPreferenceChangeListener LISTENER = (prefs, key) -> {
        if (key == null || PALETTE.equals(key)) reload();
        if (key == null || key.startsWith("materialYouScreen_") || MaterialYouEditor.STYLE.equals(key)
                || MaterialYouEditor.DETAILS.equals(key) || MaterialYouEditor.ICON.equals(key)) {
            NativeThemeSync.materialPaletteChanged();
            new android.os.Handler(android.os.Looper.getMainLooper()).post(EmojiFontFallback::refreshVisibleRows);
        }
    };

    private static void reload() {
        Context context = app;
        if (context == null) return;
        IO.execute(() -> {
            String value = FeatureSwitches.prefs(context).getString(PALETTE, "");
            try {
                if (value.isEmpty()) selected = null;
                else {
                    int[] colors = "wallpaper".equals(value) ? wallpaper(context) : parse(value);
                    JSONObject json = new JSONObject();
                    int background = colors[0], text = colors[1], accent = colors[2];
                    for (String key : new String[]{"windowBackgroundColor","actionBarBackgroundColor","listBackgroundColor",
                            "listPopupBackgroundColor","resHeaderBackgroundColor","editBackgroundColor","resBodyBackgroundColor",
                            "dialogBackgroundColor","progressBarBackgroundColor"}) json.put(key, background);
                    json.put("textPrimaryColor", text);
                    json.put("primaryColor", accent);
                    json.put("progressBarPrimaryColor", accent);
                    for (String prefix : new String[]{"toolbar","tabbar","titlebar","listCategory","resCategory"})
                        for (String suffix : new String[]{"LightColor","DarkColor","HighlightColor","ShadowColor","TopBorderColor","BottomBorderColor"})
                            json.put(prefix + suffix, background);
                    String filename = "haiagaru-material-" + Integer.toHexString(background) + "-"
                            + Integer.toHexString(text) + "-" + Integer.toHexString(accent)
                            + (Color.luminance(background) < .179f ? ".night.txt" : ".day.txt");
                    File target = new File(context.getFilesDir(), filename);
                    AtomicFile file = new AtomicFile(target);
                    FileOutputStream stream = file.startWrite();
                    try {
                        stream.write(json.toString().getBytes(StandardCharsets.UTF_8));
                        file.finishWrite(stream);
                    } catch (IOException failure) { file.failWrite(stream); throw failure; }
                    if (value.equals(FeatureSwitches.prefs(context).getString(PALETTE, ""))) {
                        selected = target.getAbsolutePath();
                        File[] obsolete = context.getFilesDir().listFiles((dir, name) ->
                                name.startsWith("haiagaru-material-") && name.endsWith(".txt"));
                        if (obsolete != null) for (File old : obsolete)
                            if (!old.equals(target) && old.lastModified() < System.currentTimeMillis() - 86400000L)
                                old.delete();
                    }
                }
                NativeThemeSync.materialPaletteChanged();
            } catch (Exception error) {
                android.util.Log.w("Haiagaru", "Material You palette could not be applied", error);
            }
        });
    }

    static int[] wallpaper(Context context) {
        boolean dark = NativeThemeSync.isNight(context.getResources().getConfiguration().uiMode);
        int bg = dark ? 0xff202124 : 0xfffaf8ff, text = dark ? 0xffeeeeee : 0xff24232a, accent = dark ? 0xffafbcff : 0xff505ca8;
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            bg = systemColor(context, dark ? "system_neutral1_900" : "system_neutral1_50", bg);
            text = systemColor(context, dark ? "system_neutral1_100" : "system_neutral1_900", text);
            accent = systemColor(context, dark ? "system_accent1_200" : "system_accent1_600", accent);
        }
        return new int[]{bg,text,accent};
    }

    private static int systemColor(Context context, String name, int fallback) {
        int resource = context.getResources().getIdentifier(name, "color", "android");
        return resource == 0 ? fallback : context.getResources().getColor(resource, null);
    }

    static int[] parse(String value) {
        String[] parts = value.split(",", -1);
        if (parts.length != 3) throw new IllegalArgumentException("3色を指定してください");
        int[] colors = new int[3];
        for (int i=0;i<3;i++) {
            if (!parts[i].matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("色は #RRGGBB 形式です");
            colors[i] = Color.parseColor(parts[i]);
        }
        return colors;
    }

    static String hex(int color) { return String.format(Locale.ROOT,"#%06X",color & 0xFFFFFF); }
    private static String encode(int[] colors) { return hex(colors[0])+","+hex(colors[1])+","+hex(colors[2]); }
    private static JSONArray presets(Context context) throws Exception {
        try (InputStream input = context.getAssets().open(ASSET); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int n;
            while ((n = input.read(buffer)) != -1) {
                if (out.size() + n > 65536) throw new IOException("配色データが大きすぎます");
                out.write(buffer,0,n);
            }
            JSONObject json = new JSONObject(out.toString("UTF-8"));
            if (json.optInt("version") != 1) throw new IOException("非対応の配色データ");
            return json.getJSONArray("presets");
        }
    }

    static void addSettings(Activity activity, LinearLayout root) {
        if (!available(activity)) return;
        Button button = new Button(activity);
        button.setText("Material You・テーマ編集");
        button.setOnClickListener(v -> MaterialYouEditor.open(activity));
        root.addView(button);
    }

    static void choosePalette(Activity activity) {
        SharedPreferences prefs = FeatureSwitches.prefs(activity);
        ArrayList<String> names = new ArrayList<>(Arrays.asList("ChMateの現在の配色","壁紙に連動"));
        ArrayList<String> values = new ArrayList<>(Arrays.asList("","wallpaper"));
        try {
            JSONArray presets = presets(activity);
            for(int i=0;i<presets.length();i++) {
                JSONObject item=presets.getJSONObject(i);
                String value=item.getString("background")+","+item.getString("text")+","+item.getString("accent");
                parse(value); names.add(item.getString("name")); values.add(value);
            }
        } catch(Exception error) { android.util.Log.w("Haiagaru","Invalid optional palette presets",error); }
        names.add("手動で配色を編集"); values.add("custom");
        String current=prefs.getString(PALETTE,"");
        LinearLayout body=new LinearLayout(activity); body.setOrientation(LinearLayout.VERTICAL);
        TextView preview=new TextView(activity); preview.setText("見本のスレです\n>>1 返信の見本\n名前・ID・日時");
        int[] initial;
        try { initial = current.isEmpty() ? nativeColors(activity) : "wallpaper".equals(current) ? wallpaper(activity) : parse(current); }
        catch(RuntimeException invalid) { initial=wallpaper(activity); }
        preview.setTextColor(initial[1]);preview.setBackgroundColor(initial[0]);
        body.addView(preview);
        new HaiagaruDialog.Builder(activity).setTitle("Material You・テーマ編集")
                .setView(body).setSingleChoiceItems(names.toArray(new String[0]),values.indexOf(current),(dialog,index)->{
                    String value=values.get(index);
                    if ("custom".equals(value)) { dialog.dismiss(); custom(activity, prefs); }
                    else { prefs.edit().putString(PALETTE,value).apply(); dialog.dismiss(); }
                }).setNegativeButton("戻る",null).show();
    }

    static int[] colors(Context context, String selection) {
        if ("wallpaper".equals(selection)) return wallpaper(context);
        return selection.isEmpty() ? nativeColors(context) : parse(selection);
    }

    static int[] nativeColors(Context context) {
        int[] palette=NativeThemeColors.colors(context);
        return palette!=null&&palette.length>=3 ? new int[]{palette[0],palette[1],palette[2]} : wallpaper(context);
    }

    private static void custom(Activity activity, SharedPreferences prefs) {
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
        int[] colors=colors(activity, prefs.getString(PALETTE, ""));
        EditText[] fields=new EditText[3];
        String[] labels={"背景色","文字色","アクセント色"};
        for(int i=0;i<3;i++){TextView label=new TextView(activity);label.setText(labels[i]);body.addView(label);fields[i]=new EditText(activity);fields[i].setSingleLine();fields[i].setText(hex(colors[i]));body.addView(fields[i]);}
        Button apply=new Button(activity);apply.setText("適用");body.addView(apply);
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle("配色を編集").setView(body).setNegativeButton("戻る",null).create();
        apply.setOnClickListener(v->{try{String value=fields[0].getText()+","+fields[1].getText()+","+fields[2].getText();parse(value);prefs.edit().putString(PALETTE,value).apply();dialog.dismiss();}catch(IllegalArgumentException error){Toast.makeText(activity,error.getMessage(),Toast.LENGTH_SHORT).show();}});
        dialog.show();
    }
}
