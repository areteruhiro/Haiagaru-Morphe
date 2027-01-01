package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** A document URI lets external editors keep control of the user's replacement TXT. */
public final class ReplacementSettingsActivity extends HaiagaruComposeActivity {
    private TextView status;
    private Button create;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!StringReplacement.supported(this)) { finish(); return; }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(padding, padding, padding, padding);
        if (Build.VERSION.SDK_INT >= 21) layout.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(padding, padding + insets.getSystemWindowInsetTop(), padding,
                    padding + insets.getSystemWindowInsetBottom());
            return insets;
        });
        TextView title = new TextView(this);
        title.setText("本文の文字列置換"); title.setTextSize(22); layout.addView(title);
        Switch selectors=new Switch(this);selectors.setText("投稿・表示時に絵文字の異体字セレクタを除く");
        selectors.setChecked(StringReplacement.prefs(this).getBoolean("removeEmojiSelectors",true));
        selectors.setOnCheckedChangeListener((button,checked)->{StringReplacement.prefs(this).edit().putBoolean("removeEmojiSelectors",checked).apply();StringReplacement.cleanupOptions(this);});layout.addView(selectors);
        Switch replacement=new Switch(this);replacement.setText("表示時に文字化け記号（�）を非表示にする");
        replacement.setChecked(StringReplacement.prefs(this).getBoolean("hideReplacementCharacter",true));
        replacement.setOnCheckedChangeListener((button,checked)->{StringReplacement.prefs(this).edit().putBoolean("hideReplacementCharacter",checked).apply();StringReplacement.cleanupOptions(this);});layout.addView(replacement);
        TextView cleanupHelp=new TextView(this);cleanupHelp.setText("初期ON。異体字セレクタはFE0E・FE0Fが対象です。文字化け記号の非表示は <ex2>�［タブ］［タブ］msg と同じ置換です。TXTの選択は不要です。保存済みDAT・入力中の下書きは変更しません。変更後はスレを開き直してください。");layout.addView(cleanupHelp);
        Switch enabled = new Switch(this);
        enabled.setText("表示する本文を置換する");
        enabled.setChecked(StringReplacement.prefs(this).getBoolean("enabled", false));
        enabled.setOnCheckedChangeListener((button, checked) -> StringReplacement.setEnabled(this, checked));
        layout.addView(enabled);
        TextView description = new TextView(this);
        description.setText("置換ルールはアプリ内に保存されます。UTF-8・タブ区切りTXTを読み込み・書き出しできます。"
                + "\n例: https://example■.com/ → https://example.com/"
                + "\nリンク認識前に本文を置換します。投稿本文・保存DAT・NG判定は変更しません。"
                + "\n<ex>は通常置換（大小区別なし）、<ex2>は区別あり。"
                + "<rx>は正規表現（大小区別なし）、<rx2>は区別あり。$1や${name}でグループ参照できます。"
                + "正規表現は処理時間・結果の文字数に上限があります。名前・タイトル置換とURL条件には未対応です。"
                + "\n編集・保存後、スレを開き直してください。"
                + "\nバックアップの設定データに置換ルールも含めます。");
        layout.addView(description);
        button(layout, "置換ルールを編集", this::editRules);
        create = button(layout, "サンプルを開く", () -> editRules(StringReplacement.SAMPLE));
        button(layout, "置換TXTを書き出す", () -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"ReplaceStr.txt"), 2));
        button(layout, "置換TXTを読み込む", () -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { startActivityForResult(picker, 1); }
            catch (Exception e) { status.setText("ファイル選択を開けません: " + e.getMessage()); }
        });
        button(layout, "再読み込み", () -> reload());
        button(layout, "戻る", this::finish);
        status = new TextView(this); layout.addView(status);
        ScrollView scroll = new ScrollView(this); scroll.addView(layout); HaiagaruUi.showModel(this, "置換TXTの設定", scroll);
    }
    @Override protected void onResume() { super.onResume(); reload(); }
    private void reload() {
        if (status == null) return;
        status.setText("読み込み中…");
        StringReplacement.reload(this, true, () -> runOnUiThread(() -> {
            if (!isFinishing()) status.setText(StringReplacement.status);
        }));
    }
    private Button button(LinearLayout layout, String label, Runnable action) {
        Button b = new Button(this); b.setText(label); b.setOnClickListener(v -> action.run()); layout.addView(b); return b;
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                if (request == 1) StringReplacement.save(this, StringReplacement.readDocument(this, uri));
                else if (request == 2) try (OutputStream out = getContentResolver().openOutputStream(uri,"wt")) {
                    if (out == null) throw new java.io.IOException("TXTを開けません");
                    out.write(StringReplacement.prefs(this).getString(StringReplacement.CONTENT,"").getBytes(StandardCharsets.UTF_8));
                }
                runOnUiThread(this::reload);
            } catch (Exception e) { runOnUiThread(() -> status.setText(e.getMessage())); }
        }, "Haiagaru-ReplaceStr-document").start();
    }
    private void editRules() { editRules(StringReplacement.prefs(this).getString(StringReplacement.CONTENT,"")); }
    private void editRules(String initial) {
        android.widget.EditText field = new android.widget.EditText(this);
        field.setText(initial); field.setMinLines(8); field.setGravity(android.view.Gravity.TOP);
        HaiagaruDialog dialog = new HaiagaruDialog.Builder(this).setTitle("置換ルールを編集").setView(field)
                .setNegativeButton("キャンセル",null).setPositiveButton("保存",null).create();
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v -> {
            String text=field.getText().toString();
            new Thread(() -> {
                try { StringReplacement.save(this,text); runOnUiThread(() -> { dialog.dismiss(); reload(); }); }
                catch(Exception error) { runOnUiThread(() -> field.setError(error.getMessage())); }
            },"Haiagaru-ReplaceStr-save").start();
        });
    }
}
