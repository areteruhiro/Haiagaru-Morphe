package app.morphe.extension.chmate;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.*;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.*;
import org.json.*;

/** Collects public page content and expands the site's visible reply controls. */
final class RedditRenderedPage {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final Semaphore SLOT=new Semaphore(2,true);
    private static final int MAX_HTML=16*1024*1024;
    private static final String DOM="""
        (function(step) {
          const detail=location.pathname.includes('/comments/');
          const seen=window.__haiagaruSeen||(window.__haiagaruSeen=new Set());
          const clicks=window.__haiagaruClicks||(window.__haiagaruClicks=new WeakMap());
          const rows=[]; let size=0, clicked=false;
          function add(key, html) {
            if (!key || seen.has(key) || (size+html.length>196608 && rows.length)) return;
            if (html.length>16777216 || seen.size>=10050) return;
            rows.push([key,html]); size+=html.length; seen.add(key);
          }
          if (!detail) for (const link of document.querySelectorAll('a.block.no-underline[href]')) {
            if (!link.pathname.includes('/comments/') || link.closest('shreddit-post') || !link.innerText.trim()) continue;
            const a=document.createElement('a'); a.setAttribute('data-haiagaru-post-link','');
            a.href=link.href; a.textContent=link.innerText.trim(); add(a.href,a.outerHTML);
          }
          const posts=[...document.querySelectorAll('shreddit-post[permalink],shreddit-post[post-id],shreddit-post[id^=t3_]')];
          for (const p of posts.slice(0,500)) {
            const id=p.getAttribute('post-id')||p.id||p.getAttribute('permalink');
            if (id && p.getAttribute('post-title') && !seen.has('post:'+id))
              add('post:'+id,detail?p.outerHTML:p.cloneNode(false).outerHTML);
          }
          let comments=0, expected=0, more=false, moved=false, actions=0, focusTarget=null; const links=[];
          if (detail && posts.length) {
            expected=Number(posts[0]?.getAttribute('comment-count')||0);
            for (const c of document.querySelectorAll('shreddit-comment[thingid]')) {
              const id=c.getAttribute('thingid');
              if (!c.querySelector('[slot=comment]')) continue;
              comments++;
              if (seen.has('comment:'+id)) continue;
              const copy=c.cloneNode(true), parent=c.parentElement?.closest('shreddit-comment');
              if (!copy.getAttribute('parentid') && parent) copy.setAttribute('parentid',parent.getAttribute('thingid'));
              for (const child of copy.querySelectorAll('shreddit-comment')) child.remove();
              add('comment:'+id,copy.outerHTML);
            }
            const moreSelector='shreddit-more-comments,[slot=more-comments],[slot=more-comments-permalink]';
            let roots=window.__haiagaruRoots||[document];
            if (!window.__haiagaruScanAt || Date.now()-window.__haiagaruScanAt>1500) {
              roots=[document];
              for (let i=0;i<roots.length&&i<64;i++) {
                const hosts=i===0 ? roots[i].querySelectorAll('shreddit-more-comments,shreddit-comment-tree,shreddit-comment,faceplate-button,faceplate-tracker')
                  : roots[i].querySelectorAll('*');
                for (const host of hosts) {
                  if (host.shadowRoot && roots.length<64) roots.push(host.shadowRoot);
                }
              }
              window.__haiagaruRoots=roots;window.__haiagaruScanAt=Date.now();
            }
            for (const root of roots) {
              for (const a of root.querySelectorAll('a.more-comments-link,a[slot=more-comments-permalink],shreddit-more-comments a[href],[slot=more-comments-permalink] a[href]')) {
                if (links.length>=30) break;
                const label=(a.getAttribute('aria-label')||'')+' '+(a.innerText||'');
                if (a.matches('a.more-comments-link,[slot=more-comments-permalink]') ||
                    a.closest('shreddit-more-comments,[slot=more-comments-permalink]') ||
                    /continue this thread|view the rest of the thread|スレッドの続きを|続きを表示/i.test(label)) links.push(a.href);
              }
              for (const el of root.querySelectorAll('button,[role=button]')) {
                const label=(el.getAttribute('aria-label')||'')+' '+(el.innerText||'');
                const host=el.closest(moreSelector);
                let ancestor=root.host, moreHost=false;
                for(let n=0;ancestor&&n<10;n++){
                  if(ancestor.matches(moreSelector)){moreHost=true;break;}
                  ancestor=ancestor.getRootNode().host;
                }
                if (!host && !moreHost && !/more replies|more comments|view.*repl|continue this thread|返信をさらに|他の返信|もっと.*返信/i.test(label)) continue;
                more=true;
                const rect=el.getBoundingClientRect(), prior=clicks.get(el)||{time:0,count:0};
                if (step && actions<3 && !el.disabled && rect.width && rect.height && rect.bottom>=0 && rect.top<innerHeight
                    && prior.count<3 && Date.now()-prior.time>1800) {
                  clicks.set(el,{time:Date.now(),count:prior.count+1}); el.click(); clicked=true; actions++;
                } else if (!focusTarget && !el.disabled && rect.width && rect.height && prior.count<3
                    && (rect.bottom<0 || rect.top>=innerHeight) && Date.now()-prior.time>1800) focusTarget=el;
              }
            }
          }
          const height=Math.max(document.documentElement.scrollHeight,document.body?.scrollHeight||0);
          const bottom=scrollY+innerHeight>=height-8;
          if (step && !clicked && focusTarget) {
            const before=scrollY; focusTarget.scrollIntoView({block:'center'}); moved=scrollY!==before;
          } else if (step && posts.length && !bottom) {
            const before=scrollY; window.scrollBy(0,Math.max(700,innerHeight*0.9)); moved=scrollY!==before;
          }
          return JSON.stringify({rows,links,comments,expected,more,bottom,clicked,moved});
        })
        """;

    static String fetch(Context context,String address)throws IOException {
        return collect(context,address,null).html;
    }
    static final class Result {
        final String html;
        final java.util.List<String> pending;
        final java.util.Set<String> visited;
        Result(String html,Request request){
            this.html=html;pending=new java.util.ArrayList<>(request.next);
            visited=new java.util.HashSet<>(request.visited);
        }
        Result(String html){
            this.html=html;pending=java.util.Collections.emptyList();visited=java.util.Collections.emptySet();
        }
    }
    private static final ExecutorService HTTP=Executors.newFixedThreadPool(2);
    static Result collect(Context context,String address,Result previous)throws IOException {
        return collect(context,address,previous,null);
    }

    static Result collectListing(Context context,String address,java.util.function.Consumer<String> initial)throws IOException {
        return collect(context,address,null,initial);
    }

    private static Result collect(Context context,String address,Result previous,
            java.util.function.Consumer<String> initial)throws IOException {
        if(context==null||Looper.myLooper()==Looper.getMainLooper())
            throw new RedditProtocol.Unavailable(address,"Redditページを取得できません");
        try {
            if(!SLOT.tryAcquire(2,TimeUnit.SECONDS))
                throw new RedditProtocol.Unavailable(address,"Redditの別のページを読み込み中です");
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new RedditProtocol.Unavailable(address,"Redditの読み込みを中断しました");
        }
        Request request=new Request(context.getApplicationContext(),address,previous,initial!=null);
        MAIN.post(request::start);
        Future<String> direct=previous==null?HTTP.submit(()->RedditProtocol.fetchHtml(address)):null;
        try {
            if(initial!=null){
                boolean directDelivered=false, renderedDelivered=false;
                while(!request.done.await(250,TimeUnit.MILLISECONDS)&&SystemClock.elapsedRealtime()<request.deadline+2000){
                    if(!directDelivered&&direct!=null&&direct.isDone()){
                        directDelivered=true;
                        try{initial.accept(direct.get());}catch(ExecutionException ignored){}
                    }
                    if(!renderedDelivered&&request.listingHead!=null){
                        renderedDelivered=true;
                        initial.accept(request.listingHead);
                    }
                }
            }else if(direct!=null&&!address.contains("/comments/")){
                try{
                    String html=direct.get(250,TimeUnit.MILLISECONDS);
                    if(enoughListing(html))return new Result(html);
                }catch(ExecutionException|TimeoutException ignored){}
            }
            if((initial==null&&!request.done.await(request.budget+2000,TimeUnit.MILLISECONDS))||request.html==null)
                throw new RedditProtocol.Unavailable(address,"Redditの公開ページから投稿を取得できませんでした");
            return new Result(request.html,request);
        }catch(RedditProtocol.Unavailable failure){
            if(direct!=null)try{
                String html=direct.get(500,TimeUnit.MILLISECONDS);
                if(html.contains("<shreddit-post"))return new Result(html);
            }catch(ExecutionException|TimeoutException ignored){}
            catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();
                throw new RedditProtocol.Unavailable(address,"Redditの読み込みを中断しました");
            }
            throw failure;
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new RedditProtocol.Unavailable(address,"Redditの読み込みを中断しました");
        }finally{
            if(direct!=null)direct.cancel(true);
            request.cancelled=true;
            MAIN.post(()->{request.close();SLOT.release();});
        }
    }
    private static boolean enoughListing(String html){
        int pos=0;
        for(int n=0;n<8;n++){
            pos=html.indexOf("<shreddit-post",pos);
            if(pos<0)return false;
            pos+=14;
        }
        return true;
    }

    private static final class Request {
        final Context context; final String address; final boolean detail;
        final long budget,deadline;
        final CountDownLatch done=new CountDownLatch(1);
        final Map<String,String> rows=new LinkedHashMap<>();
        final java.util.ArrayDeque<String> next=new java.util.ArrayDeque<>();
        final java.util.Set<String> visited=new java.util.HashSet<>();
        volatile boolean cancelled; volatile String html,listingHead;
        final boolean extendedListing;
        WebView web; int polls,scrolls,bytes,commentRows; long first,lastChange;

        String active;
        Request(Context context,String address,Result previous,boolean extendedListing){
            this.context=context;this.address=address;
            this.extendedListing=extendedListing;
            detail=address.contains("/comments/");budget=detail?8000:extendedListing?21000:9000;
            if(previous!=null){visited.addAll(previous.visited);next.addAll(previous.pending);}
            active=next.isEmpty()?address:next.removeFirst();
            visited.add(active);
            deadline=SystemClock.elapsedRealtime()+budget;
        }
        void start(){
            if(cancelled)return;
            try {
                web=new WebView(context);
                android.util.DisplayMetrics screen=context.getResources().getDisplayMetrics();
                web.measure(android.view.View.MeasureSpec.makeMeasureSpec(screen.widthPixels,android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(screen.heightPixels,android.view.View.MeasureSpec.EXACTLY));
                web.layout(0,0,screen.widthPixels,screen.heightPixels);
                WebSettings settings=web.getSettings();
                settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
                settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
                settings.setBlockNetworkImage(true);settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
                settings.setJavaScriptCanOpenWindowsAutomatically(false);
                web.setWebViewClient(new WebViewClient(){
                    @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
                        return request.isForMainFrame()&&RedditProtocol.webUrl(request.getUrl().toString())==null;
                    }
                    @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return RedditProtocol.webUrl(url)==null;}
                    @Override public void onPageStarted(WebView view,String url,android.graphics.Bitmap icon){
                        if(RedditProtocol.webUrl(url)==null){view.stopLoading();done.countDown();}
                    }
                    @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){
                        if(request.isForMainFrame())done.countDown();
                    }
                });
                web.loadUrl(active);MAIN.postDelayed(this::inspect,150);
            }catch(RuntimeException unavailable){done.countDown();}
        }
        void inspect(){
            if(cancelled||done.getCount()==0||web==null)return;
            long now=SystemClock.elapsedRealtime();
            if(now>=deadline){finish();return;}
            try {
                boolean advance=detail||extendedListing||scrolls<4&&polls%2==0;
                web.evaluateJavascript(DOM+"("+(advance?1:0)+")",value->{
                    if(cancelled||done.getCount()==0)return;
                    try {
                        Object raw=value==null?null:new JSONTokener(value).nextValue();
                        if(raw instanceof String){
                            JSONObject batch=new JSONObject((String)raw);
                            JSONArray items=batch.getJSONArray("rows");
                            long time=SystemClock.elapsedRealtime();
                            if(detail)queueLinks(batch.optJSONArray("links"));
                            for(int i=0;i<items.length();i++){
                                JSONArray pair=items.getJSONArray(i);String key=pair.getString(0),row=pair.getString(1);
                                if(!rows.containsKey(key)&&bytes+row.length()<=MAX_HTML){
                                    rows.put(key,row);bytes+=row.length();lastChange=time;
                                    if(key.startsWith("comment:"))commentRows++;
                                }
                            }
                            if(items.length()>0&&first==0){first=time;lastChange=time;}
                            if(extendedListing&&listingHead==null&&!rows.isEmpty()){
                                listingHead=String.join("",rows.values());
                            }
                            if(batch.optBoolean("clicked")||batch.optBoolean("moved"))lastChange=time;
                            if(advance&&batch.optBoolean("moved"))scrolls++;
                            polls++;
                            if(!rows.isEmpty()&&first!=0){
                                if(detail&&commentRows>=9999){finish();return;}
                                if(extendedListing&&rows.size()>=500){finish();return;}
                                boolean bottom=batch.optBoolean("bottom");
                                int count=batch.optInt("comments"),expected=batch.optInt("expected");
                                boolean settled=time-lastChange>=(extendedListing?2000:detail&&expected>count&&next.isEmpty()?1200:700);
                                if(settled&&time-first>=900&&(!detail&&!extendedListing&&scrolls>=4||bottom)){
                                    finish();return;
                                }
                            }
                        }
                    }catch(Exception unavailable){ }
                    MAIN.postDelayed(this::inspect,500);
                });
            }catch(RuntimeException unavailable){finish();}
        }
        void queueLinks(JSONArray links){
            if(links==null)return;
            try{
                SiteBoardProtocol.Board original=RedditProtocol.address(address);
                for(int i=0;i<links.length()&&next.size()<32;i++){
                    String link=RedditProtocol.webUrl(links.optString(i));
                    if(link==null||visited.contains(link)||next.contains(link))continue;
                    try{
                        SiteBoardProtocol.Board candidate=RedditProtocol.address(link);
                        if(original.thread!=null&&original.thread.equals(candidate.thread)&&original.url.equals(candidate.url))next.add(link);
                    }catch(IOException ignored){}
                }
            }catch(IOException ignored){}
        }
        void finish(){
            if(detail&&first==0&&!active.equals(address)){
                visited.remove(active);next.addFirst(active);
            }
            StringBuilder result=new StringBuilder(bytes);
            for(String row:rows.values())result.append(row);
            if(result.length()>0)html=result.toString();
            done.countDown();
        }
        void close(){if(web!=null){web.stopLoading();web.destroy();web=null;}}
    }
    private RedditRenderedPage(){}
}
