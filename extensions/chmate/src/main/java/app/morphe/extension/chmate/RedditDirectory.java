package app.morphe.extension.chmate;

import android.content.Context;
import java.io.IOException;
import java.util.*;

/** A local ChMate board containing links that the user registered or saved. */
final class RedditDirectory {
    static final String URL = "https://reddit.haiagaru.invalid/";
    static final String TITLE = "Reddit(実験的)";
    private static final String PATH = "registered";

    static SiteBoardProtocol.Board board() {
        return new SiteBoardProtocol.Board(RedditProtocol.KIND, URL, "reddit.haiagaru.invalid", PATH, null);
    }

    static boolean isDirectory(SiteBoardProtocol.Board board) {
        return board != null && URL.equals(board.url);
    }

    static final class Link {
        enum Action { OPEN, ADD_COMMUNITY, HOME }
        final String url;
        final SiteBoardProtocol.Topic topic;
        final Action action;
        Link(String url, String title) {
            this(url,title,Action.OPEN);
        }
        Link(String url,String title,Action action) {
            this.url = url;
            this.action = action;
            this.topic = new SiteBoardProtocol.Topic(FutabaRanking.resultId(url), title, 1);
        }
    }

    private static Map<String, Link> links(Context context, SiteBoardGateway gateway) {
        Map<String, Link> byUrl = new TreeMap<>();
        for (SiteBoardProtocol.Board board : gateway.boards.values()) {
            if (RedditProtocol.KIND.equals(board.kind) && !isDirectory(board)) addBoard(byUrl, board);
        }
        List<BoardUrlPicker.Entry> shortcuts = context == null ? Collections.emptyList() : BoardUrlPicker.custom(context);
        for (BoardUrlPicker.Entry saved : shortcuts) {
            String url = RedditProtocol.publicLink(saved.url);
            if (url == null) continue;
            if (RedditProtocol.needsResolution(url)) {
                byUrl.putIfAbsent(url, new Link(url, "［スレ］" + saved.name));
                continue;
            }
            try {
                SiteBoardProtocol.Board target = RedditProtocol.address(url);
                if (target.thread == null) addBoard(byUrl, target);
                else {
                    String canonical = target.threadUrl(target.thread);
                    byUrl.putIfAbsent(canonical, new Link(canonical, "［スレ］" + saved.name));
                }
            } catch (IOException unsupported) {
                byUrl.putIfAbsent(url, new Link(url, "［リンク］" + saved.name));
            }
        }
        Map<String, Link> byId = new LinkedHashMap<>();
        Link add = new Link(RedditProtocol.HOME+"subreddits/", "コミュニティを追加", Link.Action.ADD_COMMUNITY);
        Link home = new Link(RedditProtocol.HOME, "Redditホームを開く", Link.Action.HOME);
        byId.put(add.topic.id,add);
        byId.put(home.topic.id,home);
        Set<String> collisions = new HashSet<>();
        for (Link link : byUrl.values()) {
            if (byId.putIfAbsent(link.topic.id, link) != null) collisions.add(link.topic.id);
        }
        // A hash collision must never send an existing ChMate thread to a different URL.
        for (String collision : collisions) byId.remove(collision);
        return byId;
    }

    private static void addBoard(Map<String, Link> rows, SiteBoardProtocol.Board board) {
        rows.putIfAbsent(board.url, new Link(board.url, "［板］r/" + board.path));
    }

    static List<SiteBoardProtocol.Topic> topics(Context context, SiteBoardGateway gateway) {
        List<SiteBoardProtocol.Topic> result = new ArrayList<>();
        for (Link link : links(context, gateway).values()) result.add(link.topic);
        return result;
    }

    static Link link(Context context, SiteBoardGateway gateway, String id) {
        return links(context, gateway).get(id);
    }

    private RedditDirectory() {}
}
