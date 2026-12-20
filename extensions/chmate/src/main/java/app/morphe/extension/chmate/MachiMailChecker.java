package app.morphe.extension.chmate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.view.View;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Uses Kyodemo only after the same post carries the same public ID in its index. */
final class MachiMailChecker {
    private static final Pattern ID = Pattern.compile("(?:ID:\\s*)?([A-Za-z0-9+/_\\.-]{3,32})");
    private static final Executor SEARCH = java.util.concurrent.Executors.newSingleThreadExecutor();

    private MachiMailChecker() {}

    private static String id(Object response) throws ReflectiveOperationException {
        String field;
        switch (response.getClass().getName()) {
            case "o.processAdDisplayErrorPostbackForUserError":
            case "o.KeJ11": field = "j"; break;
            case "o.BouncyCastleSocketAdapterCompanion": field = "g"; break;
            default: return null;
        }
        Object raw = ResponseArchiveEntry.field(response, field);
        if (!(raw instanceof String)) return null;
        java.util.regex.Matcher matcher = ID.matcher(((String) raw).trim());
        if (!matcher.matches()) return null;
        String value = matcher.group(1);
        return "sage".equalsIgnoreCase(value) || "age".equalsIgnoreCase(value)
                || value.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}") ? null : value;
    }

    static Spanned decorate(Spanned source, String thread, Object response) throws Exception {
        if (thread == null) return source;
        String host = Uri.parse(thread).getHost();
        if (host == null || !(host.equals("machi.to") || host.endsWith(".machi.to"))) return source;
        String id = id(response);
        if (id == null) return source;
        String text = source.toString();
        int endOfHeader = text.indexOf('\n');
        if (endOfHeader < 0) endOfHeader = text.length();
        SpannableStringBuilder result = new SpannableStringBuilder(source);
        MailLink[] existing = result.getSpans(0, result.length(), MailLink.class);
        if (existing.length != 0) return source;
        // Match the rendered field, including its brackets and any ID prefix.
        String token = Pattern.quote(id);
        java.util.regex.Matcher field = Pattern.compile(
                "[\\[［]\\s*(?:ID[:：]\\s*)?" + token + "\\s*[\\]］]"
                + "|(?<![A-Za-z0-9_])ID[:：]\\s*" + token + "(?![A-Za-z0-9+/_\\.-])")
                .matcher(text).region(0, endOfHeader);
        int start;
        int end;
        if (field.find()) {
            start = field.start();
            end = field.end();
        } else {
            // Some ChMate layouts omit the native mail field. Give the ID its own target.
            String label = "  [メールID: " + id + "]";
            result.insert(endOfHeader, label);
            start = endOfHeader + 2;
            end = endOfHeader + label.length();
        }
        result.setSpan(new MailLink(thread, id, ExtraQuickFilters.number(response)),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return result;
    }

    static final class MailLink extends XPostPreviewTouch.PostLink {
        private final String thread;
        private final String id;
        private final int number;

        MailLink(String thread, String id, int number) {
            super(thread);
            this.thread = thread;
            this.id = id;
            this.number = number;
        }

        @Override public void updateDrawState(TextPaint paint) {}
        @Override public void onClick(View view) {}

        void showMenu(View view) {
            Activity activity = activity(view.getContext());
            if (activity == null || activity.isFinishing()) return;
            String[] actions = {"必死チェッカー（Kyodemo）", "このスレの取得済みレスを検索", "メール欄のIDをコピー"};
            new AlertDialog.Builder(activity).setTitle("ID:" + id).setItems(actions, (dialog, which) -> {
                if (which == 0) openKyodemo(activity, thread, id, number);
                else if (which == 1) showMatches(activity, thread, id);
                else {
                    android.content.ClipboardManager clipboard = activity.getSystemService(android.content.ClipboardManager.class);
                    if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ID", id));
                }
            }).show();
        }
    }

    private static void openKyodemo(Activity activity, String thread, String id, int number) {
        Toast.makeText(activity, "Kyodemoで投稿IDを確認しています", Toast.LENGTH_SHORT).show();
        SEARCH.execute(() -> {
            String address = null;
            try { address = verifiedSearchUrl(thread, id, number); }
            catch (java.io.IOException | RuntimeException ignored) {}
            String result = address;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result == null) {
                    new AlertDialog.Builder(activity).setTitle("KyodemoでIDを確認できませんでした")
                            .setMessage("取得済みのこのスレから、同じメール欄IDを探せます。")
                            .setPositiveButton("このスレを検索", (dialog, which) -> showMatches(activity, thread, id))
                            .setNegativeButton("閉じる", null).show();
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(result));
                if (Haiagaru.dedicatedCheckerViewerAvailable()) {
                    intent.setClass(activity, HissiMenuActivity.class);
                    intent.putExtra("haiagaru.checker.forceHissi", true);
                }
                try { activity.startActivity(intent); }
                catch (android.content.ActivityNotFoundException ignored) {
                    Toast.makeText(activity, "検索結果を開けるアプリがありません", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private static String verifiedSearchUrl(String thread, String id, int number) throws java.io.IOException {
        Uri source = Uri.parse(thread);
        List<String> parts = source.getPathSegments();
        if (parts.size() < 4 || !parts.get(0).equals("bbs") || !parts.get(1).equals("read.cgi")
                || !parts.get(3).matches("[0-9]{8,12}")) return null;
        String slug = KyodemoRouting.boardSlug(source.getHost(), parts.get(2));
        if (slug == null || !slug.matches("m_[A-Za-z0-9_]+")) return null;
        String key = parts.get(3);
        String path = "/sdemo/b/" + slug + "/";
        String document = "https://www.kyodemo.net/sdemo/r/" + slug + "/" + key + "/";
        for (Element header : Jsoup.connect(document).timeout(8_000).maxBodySize(3_000_000)
                .followRedirects(false).get().select(".r-head")) {
            Element response = header.selectFirst("strong");
            if (response == null || !response.text().equals(Integer.toString(number))) continue;
            for (Element link : header.select("a[href]")) {
                Element author = link.selectFirst(".clid");
                if (author == null || !author.text().equals(id)) continue;
                Uri destination = Uri.parse(link.absUrl("href"));
                String date = destination.getQueryParameter("date");
                if (!path.equals(destination.getPath()) || !id.equals(destination.getQueryParameter("hi"))
                        || !key.equals(destination.getQueryParameter("key"))
                        || date == null || !date.matches("[0-9]{8}")) continue;
                return Uri.parse("https://www.kyodemo.net" + path).buildUpon()
                        .appendQueryParameter("hi", id).appendQueryParameter("key", key)
                        .appendQueryParameter("date", date).build().toString();
            }
            break;
        }
        return null;
    }

    private static Activity activity(Context context) {
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) return null;
            context = base;
        }
        return context instanceof Activity ? (Activity) context : null;
    }

    private static void showMatches(Activity activity, String thread, String id) {
        List<ResponseArchiveEntry> matches = new ArrayList<>();
        try {
            FilterPosition.ThreadTarget target = FilterPosition.currentVisibleThread();
            if (target == null || target.activity != activity
                    || !java.util.Objects.equals(HiddenNgUnread.key(thread), target.ngKey))
                throw new IllegalStateException();
            Object adapter = ExtraQuickFilters.adapter(target.fragment);
            String version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            Object board = NativeThreadContext.board(target.fragment, version);
            String listField = version.contains(".191") ? "K" : version.contains(".226") ? "J" : "o";
            List<?> rows = PopularReplies.fullList(ResponseArchiveEntry.field(adapter, listField));
            if (rows != null) for (Object row : rows) {
                if (row != null && id.equals(id(row))) matches.add(ResponseArchiveEntry.snapshot(row, board, ""));
            }
        } catch (Exception unavailable) {
            Toast.makeText(activity, "取得済みレスを確認できませんでした", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[matches.size()];
        for (int i = 0; i < labels.length; i++) {
            ResponseArchiveEntry entry = matches.get(i);
            String body = android.text.Html.fromHtml(entry.body).toString().trim();
            labels[i] = entry.number + "  " + (body.length() > 120 ? body.substring(0, 120) + "…" : body);
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("ID:" + id + "  " + matches.size() + "件")
                .setNegativeButton("閉じる", null);
        if (matches.isEmpty()) dialog.setMessage("このスレの取得済みレスに一致する投稿がありません。");
        else dialog.setItems(labels, (d, position) -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(matches.get(position).url));
            intent.setPackage(activity.getPackageName());
            try { activity.startActivity(intent); }
            catch (android.content.ActivityNotFoundException ignored) {}
        });
        dialog.show();
    }
}
