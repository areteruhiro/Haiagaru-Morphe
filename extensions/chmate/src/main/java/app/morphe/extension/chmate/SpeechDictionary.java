package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

/** Literal readings shared by all speech engines. */
final class SpeechDictionary {
    static final String KEY = "threadSpeechDictionary";
    private static final int MAX_ENTRIES = 100, MAX_LENGTH = 80;
    private static String cachedJson;
    private static LinkedHashMap<String,String> cachedEntries;
    private static Pattern cachedPattern;

    private static LinkedHashMap<String,String> entries(String json) {
        LinkedHashMap<String,String> result = new LinkedHashMap<>();
        try {
            JSONObject rules = new JSONObject(json);
            java.util.Iterator<String> keys = rules.keys();
            while (keys.hasNext() && result.size() < MAX_ENTRIES) {
                String word = keys.next(), reading = rules.optString(word,"");
                if (!word.isEmpty() && word.length() <= MAX_LENGTH && !reading.isEmpty() && reading.length() <= MAX_LENGTH)
                    result.put(word,reading);
            }
        } catch (JSONException invalid) { /* An invalid imported dictionary is treated as empty. */ }
        return result;
    }

    static synchronized String apply(String text, SharedPreferences prefs) {
        String json = prefs.getString(KEY,"{}");
        if (!json.equals(cachedJson)) {
            cachedEntries = entries(json);
            ArrayList<String> words = new ArrayList<>(cachedEntries.keySet());
            words.sort((left,right) -> Integer.compare(right.length(),left.length()));
            StringBuilder pattern = new StringBuilder();
            for (String word : words) {
                if (pattern.length() != 0) pattern.append('|');
                pattern.append(Pattern.quote(word));
            }
            cachedPattern = pattern.length() == 0 ? null : Pattern.compile(pattern.toString());
            cachedJson = json;
        }
        if (cachedPattern == null || text.isEmpty()) return text;
        Matcher matches = cachedPattern.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matches.find()) matches.appendReplacement(result,Matcher.quoteReplacement(cachedEntries.get(matches.group())));
        return matches.appendTail(result).toString();
    }

    static void show(Activity activity) {
        SharedPreferences prefs = FeatureSwitches.prefs(activity);
        LinkedHashMap<String,String> rules = entries(prefs.getString(KEY,"{}"));
        ArrayList<String> words = new ArrayList<>(rules.keySet());
        ArrayList<String> rows = new ArrayList<>();
        for (String word : words) rows.add(word + " → " + rules.get(word));
        new HaiagaruDialog.Builder(activity).setTitle("読み替え辞書")
                .setItems(rows.toArray(new String[0]),(dialog,index) -> edit(activity,prefs,rules,words.get(index)))
                .setPositiveButton("追加",(dialog,index) -> {
                    if (rules.size() < MAX_ENTRIES) edit(activity,prefs,rules,null);
                    else Toast.makeText(activity,"読み替えは100件まで登録できます",Toast.LENGTH_SHORT).show();
                }).setNegativeButton("閉じる",null).show();
    }

    private static void edit(Activity activity, SharedPreferences prefs, LinkedHashMap<String,String> rules, String key) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        EditText word = field(activity,"置換する文字",key);
        EditText reading = field(activity,"読み方",rules.get(key));
        content.addView(word);
        content.addView(reading);
        HaiagaruDialog.Builder builder = new HaiagaruDialog.Builder(activity)
                .setTitle(key == null ? "読み替えを追加" : "読み替えを編集").setView(content)
                .setPositiveButton("保存",(dialog,index) -> {
                    String source = word.getText().toString().trim(), destination = reading.getText().toString().trim();
                    if (source.isEmpty() || destination.isEmpty()) {
                        Toast.makeText(activity,"置換する文字と読み方を入力してください",Toast.LENGTH_SHORT).show();
                    } else {
                        if (key != null) rules.remove(key);
                        rules.put(source,destination);
                        prefs.edit().putString(KEY,new JSONObject(rules).toString()).apply();
                    }
                    show(activity);
                }).setNegativeButton("戻る",(dialog,index) -> show(activity));
        if (key != null) builder.setNeutralButton("削除",(dialog,index) -> {
            rules.remove(key);
            prefs.edit().putString(KEY,new JSONObject(rules).toString()).apply();
            show(activity);
        });
        builder.show();
    }
    private static EditText field(Activity activity,String label,String value) {
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setHint(label);
        field.setContentDescription(label);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_LENGTH)});
        field.setText(value);
        return field;
    }
    private SpeechDictionary() {}
}
