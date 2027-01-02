package app.morphe.extension.chmate;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import org.jsoup.safety.Safelist;

/** Reddit public-page adapter. Unsupported, authentication and interstitial pages stay in the Web reader. */
final class RedditProtocol {
    static final String KIND="reddit", HOME="https://www.reddit.com/";
    private static final String COMMUNITY = "[A-Za-z0-9_]{2,21}";
    private static final String POST_ID = "[a-z0-9]{1,10}";
    private static final String COMMENT_ID = "[a-z0-9]{1,24}";
    private static final int PATH_FLAGS = Pattern.CASE_INSENSITIVE;
    private static final Pattern SUB = Pattern.compile(
            "^/r/(" + COMMUNITY + ")(?:/comments/(" + POST_ID + ")(?:/[^/?#]*)?(?:/(" + COMMENT_ID
                    + "))?/?|/(?:hot|new|top|rising|controversial|best)/?|/?)$", PATH_FLAGS);
    private static final Pattern GLOBAL_POST = Pattern.compile(
            "/(?:comments/" + POST_ID + "(?:/[^/?#]*)?(?:/" + COMMENT_ID + ")?|gallery/" + POST_ID + ")/?", PATH_FLAGS);
    private static final Pattern SHARED = Pattern.compile("/r/" + COMMUNITY + "/s/[A-Za-z0-9_-]{4,64}/?");
    private static final Pattern SHORT = Pattern.compile("/" + POST_ID + "/?", PATH_FLAGS);
    private static final Pattern NAME=Pattern.compile("[A-Za-z0-9_]{2,21}");
    private static final Pattern ID=Pattern.compile("[a-z0-9]{1,10}",Pattern.CASE_INSENSITIVE);
    private static final int MAX_HTML=8*1024*1024;
    private static final Safelist SAFE=Safelist.basic().addTags("del","s","blockquote","pre","code","hr","span").addAttributes("a","href").addProtocols("a","href","http","https");

    static boolean host(String host) { return "reddit.com".equalsIgnoreCase(host) || "www.reddit.com".equalsIgnoreCase(host) || "old.reddit.com".equalsIgnoreCase(host) || "sh.reddit.com".equalsIgnoreCase(host) || "m.reddit.com".equalsIgnoreCase(host) || "np.reddit.com".equalsIgnoreCase(host) || "redd.it".equalsIgnoreCase(host); }
    static String webUrl(String raw) {
        if(raw==null)return null;
        try {
            URI u=URI.create(raw.trim());
            if(!host(u.getHost()) || u.getRawUserInfo()!=null || u.getPort()!=-1 || !("http".equalsIgnoreCase(u.getScheme())||"https".equalsIgnoreCase(u.getScheme())))return null;
            return "https://"+u.getHost().toLowerCase(Locale.ROOT)+(u.getRawPath()==null||u.getRawPath().isEmpty()?"/":u.getRawPath())+(u.getRawQuery()==null?"":"?"+u.getRawQuery())+(u.getRawFragment()==null?"":"#"+u.getRawFragment());
        }catch(IllegalArgumentException error){return null;}
    }
    static String publicLink(String raw){
        if(raw==null)return null;
        String input=raw.trim();
        if(input.matches("(?i)(?:www[.]|old[.]|sh[.]|m[.]|np[.])?reddit[.]com/.*|redd[.]it/.*"))input="https://"+input;
        if(input.matches("(?i)/?r/.*"))input=HOME+(input.startsWith("/")?input.substring(1):input);
        else if(NAME.matcher(input).matches())input=HOME+"r/"+input+"/";
        String url=webUrl(input);
        if(url==null)return null;
        URI uri=URI.create(url);
        String path=uri.getPath();
        if("redd.it".equals(uri.getHost())){
            if(!SHORT.matcher(path).matches())return null;
        }else if(!SUB.matcher(path).matches()&&!GLOBAL_POST.matcher(path).matches()&&!SHARED.matcher(path).matches())return null;
        return "https://"+uri.getHost()+uri.getRawPath();
    }
    /** These links need Reddit to supply the canonical subreddit and post ID. */
    static boolean needsResolution(String url){
        String link=publicLink(url);
        if(link==null)return false;
        URI uri=URI.create(link);
        return "redd.it".equals(uri.getHost())||GLOBAL_POST.matcher(uri.getPath()).matches()
                ||SHARED.matcher(uri.getPath()).matches();
    }
    static SiteBoardProtocol.Board resolvePost(String address)throws IOException {
        String current=publicLink(address);
        if(current==null)throw new IOException("Reddit投稿URLが不正です");
        Set<String> visited=new HashSet<>();
        for(int hop=0;hop<5&&visited.add(current);hop++){
            try {
                SiteBoardProtocol.Board direct=address(current);
                if(direct.thread!=null)return direct;
                throw new Unavailable(current,"転送先がRedditの投稿ではありません");
            }catch(Unavailable error){throw error;}
            catch(IOException unresolved){if(!needsResolution(current))throw unresolved;}
            HttpURLConnection connection=(HttpURLConnection)new URL(current).openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(3500);
                connection.setReadTimeout(4500);
                connection.setRequestProperty("Accept","text/html,application/xhtml+xml");
                int status=connection.getResponseCode();
                if(status>=300&&status<400){
                    String location=connection.getHeaderField("Location");
                    current=location==null?null:publicLink(URI.create(current).resolve(location).toString());
                    if(current==null)throw new Unavailable(address,"Reddit投稿への転送先を確認できませんでした");
                    continue;
                }
                if(status!=200)throw new Unavailable(address,"Redditの転送先を取得できませんでした (HTTP "+status+")");
                String type=connection.getContentType();
                if(type==null||!type.toLowerCase(Locale.ROOT).contains("text/html"))break;
                {
                    Document page=parse(readHtml(connection,current),current);
                    for(Element canonical:page.select("link[rel=canonical][href], meta[property=og:url][content], shreddit-post[permalink]")){
                        String candidate=canonical.hasAttr("href")?canonical.absUrl("href")
                                :canonical.hasAttr("content")?canonical.attr("content"):canonical.absUrl("permalink");
                        try {
                            SiteBoardProtocol.Board target=address(candidate);
                            if(target.thread!=null)return target;
                        }catch(IOException ignored){}
                    }
                }
                break;
            }catch(IllegalArgumentException invalid){throw new Unavailable(address,"Reddit投稿の転送先が不正です");}
            finally{connection.disconnect();}
        }
        throw new Unavailable(address,"Reddit投稿の転送先を確認できませんでした");
    }
    static String displayAddress(String raw){
        String url=webUrl(raw);if(url==null)return "Reddit";
        URI uri=URI.create(url);return "https://"+uri.getHost()+uri.getRawPath();
    }
    static SiteBoardProtocol.Board address(String raw)throws IOException {
        String input=raw==null?"":raw.trim();
        if(input.regionMatches(true,0,"r/",0,2))input=HOME+input;
        else if(input.regionMatches(true,0,"/r/",0,3))input=HOME+input.substring(1);
        else if(NAME.matcher(input).matches())input=HOME+"r/"+input+"/";
        String url=webUrl(input);if(url==null)throw new IOException("Redditの板URLを入力してください");
        URI uri=URI.create(url);Matcher match=SUB.matcher(uri.getPath());
        if(!match.matches()||"redd.it".equalsIgnoreCase(uri.getHost()))throw new IOException("RedditのサブレディットURLを入力してください");
        String name=match.group(1).toLowerCase(Locale.ROOT),id=match.group(2)==null?null:sourceId(match.group(2));
        return new SiteBoardProtocol.Board(KIND,HOME+"r/"+name+"/","www.reddit.com",name,id);
    }
    static String sourceId(String id)throws IOException {
        if(id==null||!ID.matcher(id).matches())throw new IOException("Reddit投稿IDが不正です");
        try { long value=Long.parseLong(id,36); if(value<=0||value>=SiteThreadIds.BASE)throw new IOException("Reddit投稿IDが対応範囲を超えています"); return Long.toString(value); }
        catch(NumberFormatException invalid){throw new IOException("Reddit投稿IDが不正です",invalid);}
    }
    static String threadUrl(SiteBoardProtocol.Board board,String id) {
        try { return board.url+"comments/"+Long.toString(Long.parseLong(SiteThreadIds.original(id)),36)+"/"; }
        catch(IOException|NumberFormatException error){throw new IllegalArgumentException("Invalid Reddit post",error);}
    }
    static final class Unavailable extends IOException {
        final String url;
        Unavailable(String url,String message){super(message);this.url=url;}
    }
    static String fetch(String url)throws IOException {
        String normalized=webUrl(url);
        if(normalized==null)throw new IOException("Reddit URLが不正です");
        android.content.Context context=Haiagaru.applicationContextForExtension();
        return RedditRenderedPage.fetch(context,normalized);
    }
    static String fetchHtml(String url)throws IOException {
        String normalized=webUrl(url);if(normalized==null)throw new IOException("Reddit URLが不正です");
        HttpURLConnection connection=null;
        try {
            // No WebView cookies, impersonation, challenge execution or hidden endpoints.
            connection=(HttpURLConnection)new URL(normalized).openConnection();
            connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(2500);connection.setReadTimeout(4000);
            connection.setRequestProperty("Accept","text/html,application/xhtml+xml");
            int code=connection.getResponseCode();
            if(code!=200)throw new Unavailable(normalized,"Redditの応答 HTTP "+code);
            String contentType=connection.getContentType();if(contentType==null||!contentType.toLowerCase(Locale.ROOT).contains("text/html"))throw new Unavailable(normalized,"RedditのHTMLを取得できませんでした");
            return readHtml(connection,normalized);
        } catch(Unavailable error){throw error;} catch(IOException error){throw new Unavailable(normalized,"Redditに接続できませんでした");}
        finally{if(connection!=null)connection.disconnect();}
    }
    private static String readHtml(HttpURLConnection connection,String url)throws IOException {
        try(InputStream input=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];
            int size;
            while((size=input.read(buffer))!=-1){
                if(out.size()+size>MAX_HTML)throw new Unavailable(url,"Redditページが大きすぎます");
                out.write(buffer,0,size);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
    private static Document parse(String html,String url)throws Unavailable {
        Document doc=Jsoup.parse(html,url);doc.outputSettings().prettyPrint(false);
        if(doc.selectFirst("input[name=js_challenge], form[action*=challenge], #challenge-form, #cf-challenge-running")!=null)throw new Unavailable(url,"Redditのブラウザ確認が必要です");
        return doc;
    }
    private static final int LIST_LIMIT=500;
    private static final class Listing {
        final long at=android.os.SystemClock.elapsedRealtime();
        final java.util.concurrent.CountDownLatch ready=new java.util.concurrent.CountDownLatch(1);
        List<SiteBoardProtocol.Topic> topics=Collections.emptyList();
        List<SiteBoardProtocol.Topic> fallback=Collections.emptyList();
        boolean running=true;
        int revision,served;
    }
    private static final Map<String,Listing> LISTINGS=new LinkedHashMap<String,Listing>(8,.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,Listing> e){return size()>16;}
    };
    private static final java.util.concurrent.Executor LIST_IO=new java.util.concurrent.ThreadPoolExecutor(
            2,2,30,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(4));

    static List<SiteBoardProtocol.Topic> listing(SiteBoardProtocol.Board board,String key)throws IOException{
        Listing current;
        synchronized(LISTINGS){
            Listing previous=LISTINGS.get(board.url);
            long age=previous==null?Long.MAX_VALUE:android.os.SystemClock.elapsedRealtime()-previous.at;
            if(previous!=null&&(previous.running||age<30000))current=previous;
            else{
                Listing next=new Listing();
                if(age<600000)next.fallback=previous.topics.isEmpty()?previous.fallback:previous.topics;
                LISTINGS.put(board.url,next);
                try{LIST_IO.execute(()->collectListing(board,key,next));}
                catch(java.util.concurrent.RejectedExecutionException busy){next.running=false;next.ready.countDown();}
                current=next;
            }
            if(!current.topics.isEmpty()||!current.fallback.isEmpty())return serveListing(current);
        }
        try{current.ready.await(9000,java.util.concurrent.TimeUnit.MILLISECONDS);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        synchronized(LISTINGS){
            List<SiteBoardProtocol.Topic> rows=serveListing(current);
            if(!rows.isEmpty())return rows;
        }
        throw new Unavailable(board.url,"Redditの投稿一覧を取得できませんでした");
    }

    private static List<SiteBoardProtocol.Topic> serveListing(Listing listing){
        listing.served=listing.revision;
        if(listing.topics.isEmpty())return listing.fallback;
        if(listing.fallback.isEmpty()||listing.topics.size()>=LIST_LIMIT)return listing.topics;
        LinkedHashMap<String,SiteBoardProtocol.Topic> rows=new LinkedHashMap<>();
        for(SiteBoardProtocol.Topic row:listing.topics)rows.put(row.id,row);
        for(SiteBoardProtocol.Topic row:listing.fallback){
            if(rows.size()>=LIST_LIMIT)break;
            rows.putIfAbsent(row.id,row);
        }
        return new ArrayList<>(rows.values());
    }

    private static void collectListing(SiteBoardProtocol.Board board,String key,Listing listing){
        try{
            String address=board.indexUrl();
            RedditRenderedPage.Result result=RedditRenderedPage.collectListing(
                    Haiagaru.applicationContextForExtension(),address,html->publishListing(board,key,listing,html));
            publishListing(board,key,listing,result.html);
        }catch(IOException|RuntimeException unavailable){
            android.util.Log.d("Haiagaru","Reddit listing ended without more posts",unavailable);
        }finally{
            synchronized(LISTINGS){listing.running=false;}
            listing.ready.countDown();
        }
    }

    private static void publishListing(SiteBoardProtocol.Board board,String key,Listing listing,String html){
        try{
            List<SiteBoardProtocol.Topic> parsed=topics(board,html,(id,created)->SiteThreadMetadata.remember(key,id,created));
            boolean grew;
            synchronized(LISTINGS){
                LinkedHashMap<String,SiteBoardProtocol.Topic> rows=new LinkedHashMap<>();
                for(SiteBoardProtocol.Topic row:listing.topics)rows.put(row.id,row);
                for(SiteBoardProtocol.Topic row:parsed){
                    if(rows.size()==LIST_LIMIT&&!rows.containsKey(row.id))break;
                    rows.put(row.id,row);
                }
                grew=rows.size()!=listing.topics.size();
                if(grew)listing.revision++;
                listing.topics=Collections.unmodifiableList(new ArrayList<>(rows.values()));
            }
            listing.ready.countDown();
            if(grew)BakusaiListPaging.redditListingChanged(key);
        }catch(IOException ignored){}
    }

    static int listingUpdate(SiteBoardProtocol.Board board){
        synchronized(LISTINGS){
            Listing listing=LISTINGS.get(board.url);
            if(listing==null)return 0;
            if(listing.revision>listing.served)return 1;
            return listing.running?0:-1;
        }
    }
    static List<SiteBoardProtocol.Topic> topics(SiteBoardProtocol.Board board,String html)throws IOException {
        return topics(board,html,(id,created)->{});
    }
    static List<SiteBoardProtocol.Topic> topics(SiteBoardProtocol.Board board,String html,java.util.function.BiConsumer<String,Long> dates)throws IOException {
        Document doc=Jsoup.parse(html,board.url);doc.outputSettings().prettyPrint(false);LinkedHashMap<String,SiteBoardProtocol.Topic> rows=new LinkedHashMap<>();
        for(Element link:doc.select("a[data-haiagaru-post-link][href]")){
            String id=SiteBoardProtocol.threadIn(board,link.absUrl("href"));
            String title=link.text().trim();
            if(id!=null&&!title.isEmpty())rows.putIfAbsent(id,new SiteBoardProtocol.Topic(id,title,1));
            if(rows.size()>=LIST_LIMIT)break;
        }
        for(Element post:doc.select("shreddit-post[permalink], shreddit-post[post-id], shreddit-post[id^=t3_]")){
            String id=SiteBoardProtocol.threadIn(board,post.absUrl("permalink"));
            if(id==null&&!post.hasAttr("permalink")){
                String fullname=post.hasAttr("post-id")?post.attr("post-id"):post.id();
                if(fullname.startsWith("t3_"))try{id=sourceId(fullname.substring(3));}catch(IOException ignored){}
            }
            if(id==null)continue;
            String title=post.attr("post-title").trim();if(title.isEmpty())continue;
            int replies;
            try{replies=Math.min(999999,Math.max(0,Integer.parseInt(post.attr("comment-count"))));}catch(NumberFormatException invalid){replies=0;}
            if(rows.size()==LIST_LIMIT&&!rows.containsKey(id))continue;
            rows.put(id,new SiteBoardProtocol.Topic(id,title,replies+1));
            long created=createdAt(post.attr("created-timestamp"));
            if(created>0)dates.accept(id,created);
        }
        if(rows.isEmpty())throw new Unavailable(board.url,"Redditの投稿一覧を標準形式に変換できませんでした");
        return new ArrayList<>(rows.values());
    }
    static long createdAt(String value){
        try{
            String timestamp=value.replaceFirst("([+-][0-9]{2})([0-9]{2})$","$1:$2");
            long created=java.time.OffsetDateTime.parse(timestamp).toEpochSecond();
            return created>0&&created<=System.currentTimeMillis()/1000+300?created:0;
        }catch(RuntimeException invalid){return 0;}
    }

    static SiteBoardProtocol.ThreadPage readingActions(SiteBoardProtocol.Board board,String id,
            SiteBoardProtocol.ThreadPage page){
        if(page.entries.isEmpty())return page;
        SiteBoardProtocol.Entry first=page.entries.get(0);
        if(!"0".equals(first.original))return page;
        String sample=page.title+" "+Jsoup.parseBodyFragment(
                first.body.substring(0,Math.min(first.body.length(),1600))).text();
        long letters=sample.codePoints().filter(Character::isLetter).count();
        long latin=sample.codePoints().filter(c->c>='A'&&c<='Z'||c>='a'&&c<='z').count();
        if(latin<12||latin*100<letters*80)return page;
        String address=threadUrl(board,id);
        String actions="<a href=\""+address+"?haiagaru_view=translate\">翻訳</a>　"
                +"<a href=\""+address+"?haiagaru_view=original\">原文を開く</a><br><br>";
        List<SiteBoardProtocol.Entry> entries=new ArrayList<>(page.entries);
        entries.set(0,new SiteBoardProtocol.Entry(first.original,first.name,first.date,actions+first.body,first.media));
        return new SiteBoardProtocol.ThreadPage(page.title,entries);
    }
    private static String nativeDate(String value){
        long created=createdAt(value);
        if(created==0)return value;
        return java.time.Instant.ofEpochSecond(created).atZone(java.time.ZoneId.of("Asia/Tokyo"))
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss",Locale.ROOT));
    }
    static SiteBoardProtocol.ThreadPage thread(SiteBoardProtocol.Board board,String id,String html)throws IOException {
        id=SiteThreadIds.original(id);
        String url=board.threadUrl(id);
        // Reddit can include a hidden challenge form alongside a usable post.
        // Validate the requested post below instead of rejecting the entire document.
        Document doc=Jsoup.parse(html,url);doc.outputSettings().prettyPrint(false);Element root=null;
        for(Element post:doc.select("shreddit-post[post-id], shreddit-post[id^=t3_]")){
            String raw=post.hasAttr("post-id")?post.attr("post-id"):post.id();if(raw.startsWith("t3_")&&sourceId(raw.substring(3)).equals(id)){root=post;break;}
        }
        if(root==null||root.attr("post-title").trim().isEmpty())throw new Unavailable(url,"Redditの投稿データを確認できませんでした");
        String title=root.attr("post-title").trim();List<SiteBoardProtocol.Entry> rows=new ArrayList<>();
        Element content=root.selectFirst("[slot=text-body], [slot=post-text-body]");String body=clean(content,url);
        if(body.isEmpty())body="<a href=\""+url+"\">Reddit公式の投稿を表示</a>";
        rows.add(new SiteBoardProtocol.Entry("0",root.attr("author"),nativeDate(root.attr("created-timestamp")),body,media(root.selectFirst("[slot=post-media-container], [slot=post-media]"))));
        Map<String,String> numbers=new HashMap<>();numbers.put(root.hasAttr("post-id")?root.attr("post-id"):root.id(),"0");
        for(Element comment:doc.select("shreddit-comment[thingid]")){
            String thing=comment.attr("thingid");
            if(thing.matches("t1_[a-z0-9]{1,24}")&&comment.selectFirst("[slot=comment]")!=null)
                numbers.put(thing,new java.math.BigInteger(thing.substring(3),36).toString());
        }
        Set<String> added=new HashSet<>();
        for(Element comment:doc.select("shreddit-comment[thingid]")){
            String thing=comment.attr("thingid");if(!numbers.containsKey(thing)||!added.add(thing))continue;
            Element contentNode=comment.selectFirst("[slot=comment]");if(contentNode==null)continue;
            // The HTML's own order and ancestry are used, without a second sorting pass.
            String parent=comment.attr("parentid");if(parent.isEmpty()){Element parentComment=comment.parent();while(parentComment!=null&&!parentComment.normalName().equals("shreddit-comment"))parentComment=parentComment.parent();if(parentComment!=null)parent=parentComment.attr("thingid");}
            String parentNumber=numbers.get(parent);String text=clean(contentNode,url);
            if(parentNumber!=null&&!parentNumber.equals("0"))text="&gt;&gt;"+parentNumber+"<br>"+text;
            String number=numbers.get(thing);rows.add(new SiteBoardProtocol.Entry(number,comment.attr("author"),nativeDate(comment.attr("created")),text,media(contentNode)));
            if(rows.size()>=10000)break;
        }
        return new SiteBoardProtocol.ThreadPage(title,rows);
    }
    private static final Map<String,CachedThread> THREAD_CACHE=new LinkedHashMap<String,CachedThread>(4,.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,CachedThread> entry){return size()>2;}
    };
    private static final class CachedThread {
        long at=android.os.SystemClock.elapsedRealtime();
        final List<SiteBoardProtocol.ThreadPage> pages=new ArrayList<>();
        final Set<String> seen=new HashSet<>();
        RedditRenderedPage.Result cursor;
        SiteBoardProtocol.Entry first;
        String title;
        int expected;
    }
    static SiteBoardProtocol.ThreadPage loadThread(SiteBoardProtocol.Board board,String id)throws IOException{
        String original=SiteThreadIds.original(id),key=board.url+original;
        int part=SiteThreadIds.part(id);
        CachedThread cached;
        synchronized(THREAD_CACHE){
            cached=THREAD_CACHE.get(key);
            long ttl=part>0?600000:30000;
            if(cached==null||android.os.SystemClock.elapsedRealtime()-cached.at>=ttl){
                if(part>0)throw new Unavailable(board.threadUrl(original),"続きの取得情報がありません。元のスレを開き直してください");
                cached=new CachedThread();THREAD_CACHE.put(key,cached);
            }
        }
        synchronized(cached){
            while(cached.pages.size()<=part){
                if(cached.pages.size()>=91||cached.seen.size()>=10000)
                    throw new Unavailable(board.threadUrl(original),"コメント取得の上限に達しました");
                if(cached.cursor!=null&&cached.cursor.pending.isEmpty())
                    throw new Unavailable(board.threadUrl(original),"続きのコメントを取得できませんでした");
                String url=board.threadUrl(original);
                RedditRenderedPage.Result result;
                try{result=RedditRenderedPage.collect(Haiagaru.applicationContextForExtension(),url,cached.cursor);}
                catch(Unavailable unavailable){throw unavailable;}
                SiteBoardProtocol.ThreadPage page=thread(board,original,result.html);
                if(cached.first==null){
                    cached.first=page.entries.get(0);cached.title=page.title;
                    Element root=Jsoup.parse(result.html,url).selectFirst("shreddit-post[post-title]");
                    if(root!=null)try{cached.expected=Integer.parseInt(root.attr("comment-count"));}catch(NumberFormatException ignored){}
                }
                cached.cursor=result;addPages(cached,page.entries);
                if(cached.pages.isEmpty())throw new Unavailable(url,"コメントを取得できませんでした");
                // A continuation may contain only comments already seen. Try the next public link.
                if(cached.pages.size()<=part&&(result.pending.isEmpty()||result.visited.size()>=90))
                    throw new Unavailable(url,"続きのコメントを取得できませんでした");
            }
            cached.at=android.os.SystemClock.elapsedRealtime();
            if(part>=cached.pages.size())throw new Unavailable(board.threadUrl(original),"続きのコメントを取得できませんでした");
            return cached.pages.get(part);
        }
    }
    private static void addPages(CachedThread cached,List<SiteBoardProtocol.Entry> entries){
        List<SiteBoardProtocol.Entry> fresh=new ArrayList<>();
        for(int i=1;i<entries.size()&&cached.seen.size()<10000;i++){
            SiteBoardProtocol.Entry entry=entries.get(i);
            if(cached.seen.add(entry.original))fresh.add(entry);
        }
        if(fresh.isEmpty()&&cached.pages.isEmpty())
            cached.pages.add(new SiteBoardProtocol.ThreadPage(cached.title,Collections.singletonList(cached.first)));
        for(int from=0;from<fresh.size()&&cached.pages.size()<91;from+=999){
            List<SiteBoardProtocol.Entry> chunk=new ArrayList<>();chunk.add(cached.first);
            chunk.addAll(fresh.subList(from,Math.min(fresh.size(),from+999)));
            cached.pages.add(new SiteBoardProtocol.ThreadPage(cached.title,chunk));
        }
    }
    /** Split long discussions into native threads of at most 1000 entries. */
    static SiteBoardProtocol.ThreadPage part(SiteBoardProtocol.Board board,SiteBoardProtocol.ThreadPage page,String id,String nativePrefix)throws IOException{
        int part=SiteThreadIds.part(id);
        CachedThread cached; synchronized(THREAD_CACHE){cached=THREAD_CACHE.get(board.url+SiteThreadIds.original(id));}
        boolean hasNext=cached!=null&&(part+1<cached.pages.size()||
                cached.cursor!=null&&!cached.cursor.pending.isEmpty()&&cached.cursor.visited.size()<90&&cached.seen.size()<10000);
        SiteBoardProtocol.Entry first=page.entries.get(0);String body=first.body;
        if(part>0){
            String previous=SiteThreadIds.nativeId(SiteThreadIds.continuation(id,part-1))+"";
            body+="<br><a href=\""+nativePrefix+previous+"/\">前のコメントへ</a>";
        }
        if(hasNext&&part<90){
            String next=Long.toString(SiteThreadIds.nativeId(SiteThreadIds.continuation(id,part+1)));
            body+="<br><a href=\""+nativePrefix+next+"/\">次のコメントへ</a>";
        }
        if(!hasNext&&cached!=null&&cached.expected>cached.seen.size()){
            body+="<br>（取得済み "+cached.seen.size()+" / "+cached.expected+" 件。<a href=\""+board.threadUrl(SiteThreadIds.original(id))+"\">残りをRedditで表示</a>）";
        }
        if(part==0&&body.equals(first.body))return page;
        List<SiteBoardProtocol.Entry> entries=new ArrayList<>();
        entries.add(new SiteBoardProtocol.Entry(first.original,first.name,first.date,body,first.media));
        entries.addAll(page.entries.subList(1,page.entries.size()));
        return new SiteBoardProtocol.ThreadPage(page.title+(part==0?"":"［続き "+(part+1)+"］"),entries);
    }
    private static List<String> media(Element root){
        if(root==null)return Collections.emptyList();LinkedHashSet<String> urls=new LinkedHashSet<>();
        for(Element element:root.select("img[src],video[src],source[src]")){
            String value=element.absUrl("src");try{URI uri=URI.create(value);String host=uri.getHost();if("https".equalsIgnoreCase(uri.getScheme())&&uri.getUserInfo()==null&&uri.getPort()==-1&&host!=null&&Arrays.asList("i.redd.it","v.redd.it","preview.redd.it","external-preview.redd.it").contains(host.toLowerCase(Locale.ROOT)))urls.add(value);}catch(RuntimeException ignored){}
        }return new ArrayList<>(urls);
    }
    /** A reordered Reddit tree cannot safely append to ChMate's numbered DAT. */
    static synchronized SiteBoardProtocol.ThreadPage checkOrder(android.content.Context context,String key,SiteBoardProtocol.Board board,String id,SiteBoardProtocol.ThreadPage page)throws Unavailable {
        if(context==null)return page;
        android.content.SharedPreferences prefs=context.getSharedPreferences("haiagaru.reddit.order",0);
        String name=key+":"+id;StringBuilder order=new StringBuilder();for(SiteBoardProtocol.Entry entry:page.entries)order.append(entry.original).append(',');
        String current=order.toString(),previous=prefs.getString(name,"");
        if(!previous.isEmpty()&&!current.startsWith(previous)){
            Map<String,SiteBoardProtocol.Entry> available=new LinkedHashMap<>();
            for(SiteBoardProtocol.Entry entry:page.entries)available.put(entry.original,entry);
            List<SiteBoardProtocol.Entry> ordered=new ArrayList<>();
            for(String original:previous.split(",")){
                SiteBoardProtocol.Entry entry=available.remove(original);
                if(entry==null)entry=new SiteBoardProtocol.Entry(original,"取得できないコメント","",
                        "以前表示したコメントは現在の公開ページから取得できません。",Collections.emptyList());
                ordered.add(entry);
            }
            for(SiteBoardProtocol.Entry entry:available.values())if(ordered.size()<10000)ordered.add(entry);
            page=new SiteBoardProtocol.ThreadPage(page.title,ordered);
            order.setLength(0);for(SiteBoardProtocol.Entry entry:page.entries)order.append(entry.original).append(',');
            current=order.toString();
        }
        android.content.SharedPreferences.Editor edit=prefs.edit();
        Map<String,?> saved=prefs.getAll();int excess=saved.size()-(saved.containsKey(name)?512:511);
        for(String old:saved.keySet())if(excess>0&&!old.equals(name)){edit.remove(old);excess--;}
        edit.putString(name,current).apply();return page;
    }
    private static String clean(Element node,String url){return node==null?"":Jsoup.clean(node.html(),url,SAFE,new Document.OutputSettings().prettyPrint(false));}
    private RedditProtocol(){}
}
