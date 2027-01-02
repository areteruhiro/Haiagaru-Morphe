package app.morphe.extension.chmate;

import android.content.SharedPreferences;
import java.io.IOException;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** Regional Bakusai rankings. Each row belongs to its original board. */
final class BakusaiNewReplies {
    private static final Pattern AREA = Pattern.compile("(newres|newsrank)=([0-9]{1,3})/(?:tab=([0-9]{1,6})/)?");
    private static final Pattern COUNT = Pattern.compile("レス数\\s*([0-9,]{1,9})");
    private static final String STORE = "bakusaiNewRepliesSources";

    static boolean isBoard(SiteBoardProtocol.Board board) {
        return board != null && "bakusai".equals(board.kind) && AREA.matcher(board.path).matches();
    }

    static int areaCode(SiteBoardProtocol.Board board) {
        Matcher area = AREA.matcher(board.path);
        return area.matches() ? Integer.parseInt(area.group(2)) : -1;
    }

    static String boardName(SiteBoardProtocol.Board board) {
        Matcher area = AREA.matcher(board.path);
        if (!area.matches()) return "ランキング";
        int code = Integer.parseInt(area.group(2));
        return area.group(1).equals("newsrank")
                ? area.group(3)==null?SiteBoardMenuProtocol.bakusaiNewsRankingName(code):SiteBoardMenuProtocol.bakusaiNewsRankingName(code,Integer.parseInt(area.group(3)))
                : SiteBoardMenuProtocol.bakusaiRankingName(code);
    }

    static List<SiteBoardProtocol.Topic> read(SharedPreferences prefs, SiteBoardProtocol.Board board,
            Document doc, int limit) throws IOException {
        Matcher area = AREA.matcher(board.path);
        if (!area.matches()) throw new IOException("ランキングの種類または地域が不正です");
        if (area.group(1).equals("newsrank") && area.group(3)!=null) {
            Element panel=doc.selectFirst("#rankList > #tab"+area.group(3));
            if(panel==null)throw new IOException("指定したカテゴリのランキングが見つかりません");
            doc=doc.clone();doc.select("#rankList > ul").remove();doc.selectFirst("#rankList").appendChild(panel.clone());
        }
        LinkedHashMap<String, SiteBoardProtocol.Topic> rows = new LinkedHashMap<>();
        LinkedHashMap<String, String> sources = new LinkedHashMap<>();
        int links = 0, validThreads = 0;
        for (Element link : doc.select("a[href*=/thr_res/]")) {
            links++;
            try {
                SiteBoardProtocol.Board source = SiteBoardProtocol.address(link.absUrl("href"));
                if (!source.kind.equals("bakusai") || source.thread == null) continue;
                SiteThreadIds.nativeId(source.thread);
                validThreads++;
                String title = link.attr("title").trim();
                if (title.isEmpty()) title = link.text().trim();
                if (title.isEmpty() || title.length() > 1000 || rows.containsKey(source.thread)) continue;
                Element row = link.closest("li, tr, article, .ranking_item, .news_rank_item, .newsRankItem");
                if (row == null) row = link.parent();
                Matcher count = COUNT.matcher(row == null ? "" : row.text());
                // Latest-post rankings include a reply count. News rankings only show
                // a rank and headline, so preserve the entries with ChMate's minimum.
                int replies = count.find() ? Integer.parseInt(count.group(1).replace(",", "")) + 1 : 1;
                if (replies > 1_000_000) continue;
                rows.put(source.thread, new SiteBoardProtocol.Topic(source.thread, title, replies));
                sources.put(sourceKey(area.group(1), area.group(2), source.thread), source.threadUrl(source.thread));
                if (rows.size() >= limit) break;
            } catch (IOException | RuntimeException invalid) {
                android.util.Log.w("Haiagaru", "Bakusai ranking link ignored: " + invalid.getMessage());
            }
        }
        if (rows.isEmpty()) {
            android.util.Log.w("Haiagaru", "Bakusai ranking had " + links + " thread links and "
                    + validThreads + " supported thread URLs");
            throw new IOException("爆サイのランキングを取得できませんでした");
        }
        synchronized (BakusaiNewReplies.class) {
            LinkedHashMap<String, String> saved = load(prefs);
            for (Map.Entry<String, String> source : sources.entrySet()) {
                saved.remove(source.getKey());
                saved.put(source.getKey(), source.getValue());
            }
            while (saved.size() > 1024) saved.remove(saved.keySet().iterator().next());
            prefs.edit().putString(STORE, new JSONObject(saved).toString()).apply();
        }
        return new ArrayList<>(rows.values());
    }

    static synchronized String source(SharedPreferences prefs, SiteBoardProtocol.Board board, String id) {
        Matcher area = AREA.matcher(board.path);
        if (!area.matches()) return null;
        LinkedHashMap<String, String> sources = load(prefs);
        String value = sources.get(sourceKey(area.group(1), area.group(2), id));
        // Keep mappings saved by older builds for the existing latest-post ranking.
        if (value == null && area.group(1).equals("newres"))
            value = sources.get(area.group(2) + ":" + id);
        try {
            if (value == null) return null;
            SiteBoardProtocol.Board parsed = SiteBoardProtocol.address(value);
            return "bakusai".equals(parsed.kind) && id.equals(parsed.thread)
                    ? parsed.threadUrl(id) : null;
        } catch (IOException invalid) { return null; }
    }

    private static String sourceKey(String kind, String area, String id) {
        return kind + ":" + area + ":" + id;
    }

    private static LinkedHashMap<String, String> load(SharedPreferences prefs) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        try {
            JSONObject object = new JSONObject(prefs.getString(STORE, "{}"));
            Iterator<String> keys = object.keys();
            while (keys.hasNext() && result.size() < 1024) {
                String key = keys.next();
                result.put(key, object.getString(key));
            }
        } catch (Exception ignored) { }
        return result;
    }
    private BakusaiNewReplies() {}
}
