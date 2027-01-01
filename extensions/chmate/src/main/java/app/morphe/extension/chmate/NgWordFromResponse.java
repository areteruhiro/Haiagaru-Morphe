package app.morphe.extension.chmate;

import android.app.Activity;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;
import java.util.List;
import java.util.regex.Pattern;

final class NgWordFromResponse {
    private static final int MENU = 0x4847395;
    private static final String TITLE = "本文からNGワードを登録";
    private static final java.util.Map<MenuItem, Runnable> ACTIONS = new java.util.WeakHashMap<>();
    static final int ALSO_ID = 0x100;

    private NgWordFromResponse() {}

    static void append(Object owner, Menu menu, Object response, Object board) {
        if (menu.findItem(MENU) != null) return;
        MenuItem item = menu.add(Menu.NONE, MENU, menu.size(), TITLE)
                .setIcon(android.R.drawable.ic_menu_edit);
        ACTIONS.put(item, () -> show(owner, response, board));
        item.setOnMenuItemClickListener(NgWordFromResponse::handle);
    }

    static boolean handle(Object candidate) {
        if (!(candidate instanceof MenuItem) || ((MenuItem) candidate).getItemId() != MENU) return false;
        Runnable action = ACTIONS.get(candidate);
        if (action == null) return false;
        action.run();
        return true;
    }

    static void appendSheet(Object builder, Object response, Object board) throws Exception {
        ResponseArchive.appendSheetAction(builder, TITLE, android.R.drawable.ic_menu_edit,
                () -> show(null, response, board));
    }

    private static void show(Object owner, Object response, Object board) {
        Activity activity = Haiagaru.toolbarActivity(owner);
        if (activity == null) activity = Haiagaru.toolbarActivity(null);
        if (activity == null) return;
        Activity host = activity;
        host.getWindow().getDecorView().post(() -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            try { open(host, response, board); }
            catch (Exception error) {
                android.util.Log.w("Haiagaru", "Cannot open NGWord registration", error);
                Toast.makeText(host, "このレスからNGワードを登録できませんでした", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void open(Activity activity, Object response, Object board) throws Exception {
        Object boardId;
        String version = RuntimeVersion.get(activity);
        if (version.contains("191")) {
            boardId = board.getClass().getMethod("h").invoke(board);
        } else {
            boardId = board.getClass().getMethod(version.contains("226") ? "e" : "b", board.getClass())
                    .invoke(null, board);
        }
        if (boardId == null) throw new IllegalStateException("NGWord board unavailable");
        String scope = boardId.toString();
        if (scope.isEmpty()) throw new IllegalStateException("NGWord board unavailable");

        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        form.setPadding(padding, 0, padding, 0);
        EditText word = new EditText(activity);
        word.setHint("NGにする語句");
        String sample = org.jsoup.Jsoup.parseBodyFragment(
                ResponseArchiveEntry.snapshot(response, board, null).body).text();
        if (sample.length() <= 100) {
            word.setText(sample);
            word.selectAll();
        }
        form.addView(word);
        CheckBox regex = new CheckBox(activity);
        regex.setText("正規表現");
        form.addView(regex);
        Switch id = new Switch(activity);
        id.setText("一致したレスの投稿者IDもNGにする");
        form.addView(id);
        CheckBox hide = new CheckBox(activity);
        hide.setText("非表示（透明あぼーん）");
        form.addView(hide);

        HaiagaruDialog dialog = new HaiagaruDialog.Builder(activity)
                .setTitle("この板のNGワード登録").setView(form)
                .setNegativeButton("キャンセル", null).setPositiveButton("登録", null).create();
        dialog.show();
        dialog.getButton(-1).setOnClickListener(view -> {
            String pattern = word.getText().toString().trim();
            if (pattern.isEmpty()) {
                word.setError("NGにする語句を入力してください");
                return;
            }
            if (regex.isChecked()) try {
                Pattern.compile(pattern);
            } catch (IllegalArgumentException invalid) {
                word.setError("正規表現を確認してください");
                return;
            }
            try {
                short flags = WacchoiSuffixNg.registrationFlags((short) 0, regex.isChecked(),
                        true, false, hide.isChecked());
                if (id.isChecked()) flags |= ALSO_ID;
                NativeNgStore store = new NativeNgStore(activity, "WORD");
                List<NativeNgStore.Entry> entries = store.entries();
                NativeNgStore.Entry old = ExistingNgActions.find(entries, pattern, scope, flags);
                if (old == null && entries.size() >= Haiagaru.getNgRegistrationLimit())
                    throw new IllegalStateException("NGワードの登録上限に達しました");
                if (old == null || old.flags != flags) {
                    store.updateAndVerify(old == null ? null : old.nativeItem, store.item(pattern, flags,
                            old == null ? System.currentTimeMillis() : old.timestamp, scope));
                    PersonalNgSubmissions.changed();
                }
                dialog.dismiss();
                Toast.makeText(activity, "NGワードを登録しました", Toast.LENGTH_SHORT).show();
            } catch (Exception error) {
                android.util.Log.w("Haiagaru", "NGWord registration failed", error);
                word.setError(error instanceof IllegalStateException ? error.getMessage() : "NGワードを登録できませんでした");
            }
        });
    }
}
