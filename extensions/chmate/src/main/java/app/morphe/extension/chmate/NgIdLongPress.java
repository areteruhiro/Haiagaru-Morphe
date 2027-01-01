package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Toast;
import java.lang.reflect.Method;
import java.util.List;

/** Long press on the native response NGID action, using the exact menu target. */
final class NgIdLongPress {
    static final String ENABLED = "longPressNgIdAboon";

    static void bind(Menu menu, Object response, Object board) {
        if (!FeatureSwitches.enabled(ENABLED, false) || response == null || board == null) return;
        try {
            String version = response.getClass().getName();
            String field = "o.processAdDisplayErrorPostbackForUserError".equals(version) ? "h"
                    : "o.KeJ11".equals(version) ? "g" : null;
            if (field == null) return;
            String id = (String) ResponseArchiveEntry.field(response, field);
            if (id == null || id.isEmpty() || id.indexOf('?') >= 0) return;
            Object nativeBoard = board;
            if (!board.getClass().getName().endsWith("BoardID")) {
                if ("o.processAdDisplayErrorPostbackForUserError".equals(version)) {
                    nativeBoard = board.getClass().getMethod("h").invoke(board);
                } else {
                    Object flow = ResponseArchiveEntry.field(board, "c");
                    Method value = flow.getClass().getMethod("getValue");
                    value.setAccessible(true);
                    nativeBoard = value.invoke(flow);
                }
            }
            if (nativeBoard == null || !nativeBoard.getClass().getName().endsWith("BoardID")) return;
            String scope = nativeBoard.toString();
            if (scope.isEmpty()) return;
            bindRows(menu, new Action(id, scope));
        } catch (Exception e) {
            android.util.Log.w("Haiagaru", "NGID long press target unavailable", e);
        }
    }

    private static void bindRows(Menu menu, Action action) {
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            String title = String.valueOf(item.getTitle()).replaceAll("[\\s　]+", "");
            if (title.equals("NGID") || title.equals("NGIDに追加") || title.equals("NGID登録")) {
                WacchoiLongPressMenu.registerLongPress(item, action);
            }
            if (item.hasSubMenu()) bindRows(item.getSubMenu(), action);
        }
    }

    /** 242's NGID bottom sheet supplies this exact native callback (selected ID and BoardID). */
    static Runnable actionForCallback(Object callback) {
        if (callback == null || !"o.zzabh".equals(callback.getClass().getName())
                || !FeatureSwitches.enabled(ENABLED, false)) return null;
        try {
            String id = (String) ResponseArchiveEntry.field(callback, "a");
            Object board = ResponseArchiveEntry.field(callback, "c");
            if (id == null || id.isEmpty() || id.indexOf('?') >= 0 || board == null) return null;
            String scope = board.toString();
            return scope.isEmpty() ? null : new Action(id, scope);
        } catch (Exception error) {
            android.util.Log.w("Haiagaru", "NGID sheet target unavailable", error);
            return null;
        }
    }

    static final class Action implements Runnable {
        final String id, scope;
        Action(String id, String scope) { this.id = id; this.scope = scope; }
        @Override public void run() {
            Activity activity = Haiagaru.toolbarActivity(null);
            if (activity == null || !FeatureSwitches.enabled(ENABLED, false)) return;
            try {
                register(activity, id, scope);
                Toast.makeText(activity, "NGIDにあぼーん登録しました", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                android.util.Log.w("Haiagaru", "NGID aboon registration failed", e);
                Toast.makeText(activity, "NGIDを登録できませんでした", Toast.LENGTH_SHORT).show();
            }
        }
    }

    static void register(Context context, String id, String scope) throws Exception {
        if (id == null || id.trim().isEmpty() || id.indexOf('?') >= 0 || scope == null || scope.isEmpty())
            throw new IllegalArgumentException("Invalid NGID target");
        NativeNgStore store = new NativeNgStore(context, "ID");
        short flags = WacchoiSuffixNg.registrationFlags((short) 0, false, true, false, false);
        List<NativeNgStore.Entry> entries = store.entries();
        NativeNgStore.Entry existing = ExistingNgActions.find(entries, id, scope, flags);
        if (existing != null && existing.flags == flags) return;
        if (existing == null && entries.size() >= Haiagaru.getNgRegistrationLimit())
            throw new IllegalStateException("NGID登録上限");
        Object before = existing == null ? null : existing.nativeItem;
        long time = existing == null ? System.currentTimeMillis() : existing.timestamp;
        store.updateAndVerify(before, store.item(id, flags, time, scope));
        PersonalNgSubmissions.changed();
    }

    private NgIdLongPress() {}
}
