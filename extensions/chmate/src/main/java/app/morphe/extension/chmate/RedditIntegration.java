package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.*;

/** Entry points shared by the native board catalogue and the official Web reader. */
public final class RedditIntegration {
    static final int ACTION=0x7e00001a;
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static WeakReference<Object> selected=new WeakReference<>(null);
    private static String selectedBoard, selectedUrl, lastFallback;
    private static long lastFallbackAt;

    static boolean enabled(Context context){return context!=null&&context.getSharedPreferences(SiteBoardGateway.PREFS,0).getBoolean(SiteBoardGateway.siteFlag(RedditProtocol.KIND),false);}
    static void addSettings(Activity activity,LinearLayout parent){
        Button manage=new Button(activity);manage.setText("Redditの板・ログイン・閲覧");
        manage.setOnClickListener(v->show(activity));parent.addView(manage);
    }
    static void toolbar(Object fragment){
        Activity activity=Haiagaru.toolbarActivity(fragment);if(activity==null)return;
        if(!enabled(activity)){show(activity);return;}
        if(fragment!=null){
            identify(fragment);
            if(fragment==selected.get()&&selectedUrl!=null&&!RedditDirectory.URL.equals(selectedUrl)){
                open(activity,selectedUrl);return;
            }
            if(fragment==selected.get()&&RedditDirectory.URL.equals(selectedUrl)){show(activity);return;}
        }
        openBoard(activity,RedditDirectory.board());
    }
    static void show(Activity activity){
        SiteBoardGateway gateway=SiteBoardGateway.get(activity);
        LinearLayout content=new LinearLayout(activity);content.setOrientation(LinearLayout.VERTICAL);
        TextView help=new TextView(activity);
        help.setText("板をタップすると標準のスレ一覧を開きます。長押しで公式Web画面や板の設定を開けます。");
        content.addView(help);
        Button open=new Button(activity);open.setText("Reddit公式Webを開く");
        open.setOnClickListener(v->open(activity,RedditProtocol.HOME));content.addView(open);
        Button login=new Button(activity);login.setText("Redditにログイン");
        login.setOnClickListener(v->open(activity,RedditProtocol.HOME+"login/"));content.addView(login);
        Button directory=new Button(activity);directory.setText("Redditのスレ一覧を開く");
        directory.setOnClickListener(v->openBoard(activity,RedditDirectory.board()));content.addView(directory);
        Button add=new Button(activity);add.setText("板・投稿URLを登録");
        add.setOnClickListener(v->showAdd(activity));content.addView(add);
        Map<String,SiteBoardProtocol.Board> saved=new TreeMap<>();
        for(SiteBoardProtocol.Board board:gateway.boards.values())if(RedditProtocol.KIND.equals(board.kind)&&!RedditDirectory.isDirectory(board))saved.put(board.path,board);
        // Older builds saved Reddit links in the general picker, without registering the board.
        for(BoardUrlPicker.Entry entry:BoardUrlPicker.custom(activity))try {
            SiteBoardProtocol.Board board=RedditProtocol.address(entry.url);saved.putIfAbsent(board.path,board);
        }catch(java.io.IOException ignored){}
        List<SiteBoardProtocol.Board> boards=new ArrayList<>(saved.values());
        List<String> labels=new ArrayList<>();for(SiteBoardProtocol.Board board:boards)labels.add("r/"+board.path);
        Button compose=new Button(activity);compose.setText("Reddit書き込み専用ビューア");
        compose.setEnabled(enabled(activity)&&!boards.isEmpty());
        compose.setOnClickListener(v->new HaiagaruDialog.Builder(activity).setTitle("新規投稿する板")
                .setItems(labels.toArray(new String[0]),(picker,index)->openComposer(activity,boards.get(index),null,null))
                .setNegativeButton("キャンセル",null).show());
        content.addView(compose);
        ListView list=new ListView(activity);
        list.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_list_item_1,labels));
        content.addView(list,new LinearLayout.LayoutParams(-1,Math.round(240*activity.getResources().getDisplayMetrics().density)));
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle("Redditの保存した板")
                .setView(content).setNegativeButton("閉じる",null).create();
        list.setOnItemClickListener((parentView,view,index,id)->{
            dialog.dismiss();openBoard(activity,boards.get(index));
        });
        list.setOnItemLongClickListener((parentView,view,index,id)->{
            SiteBoardProtocol.Board board=boards.get(index);
            new HaiagaruDialog.Builder(activity).setTitle(labels.get(index))
                    .setItems(new String[]{"公式Web画面で開く","標準一覧での表示をオン／オフ"},(choice,which)->{
                        if(which==0){dialog.dismiss();open(activity,board.url);return;}
                        try {
                            String key=gateway.register(board.url,"r/"+board.path);
                            boolean value=!gateway.boardEnabled(key);gateway.boardEnabled(key,value);
                            Toast.makeText(activity,value?"板を有効にしました":"板を停止しました",Toast.LENGTH_SHORT).show();
                        }catch(java.io.IOException error){Toast.makeText(activity,"板の設定を更新できませんでした",Toast.LENGTH_SHORT).show();}
                    }).setNegativeButton("閉じる",null).show();
            return true;
        });
        dialog.show();
    }
    static String registerBoard(Activity activity,SiteBoardProtocol.Board board)throws java.io.IOException {
        SiteBoardGateway gateway=SiteBoardGateway.get(activity);
        String key=gateway.register(board.url,RedditDirectory.isDirectory(board)?RedditDirectory.TITLE:"r/"+board.path);
        if(!gateway.boardEnabled(key))gateway.boardEnabled(key,true);
        return key;
    }
    static void openBoard(Activity activity,SiteBoardProtocol.Board board){
        try{openNative(activity,SiteBoardGateway.get(activity),registerBoard(activity,board));}
        catch(java.io.IOException error){Toast.makeText(activity,"Redditの板を開けませんでした",Toast.LENGTH_SHORT).show();}
    }
    static List<SiteBoardProtocol.Topic> savedTopics(Context context,SiteBoardProtocol.Board board){
        if(context==null)return Collections.emptyList();
        Map<String,SiteBoardProtocol.Topic> result=new LinkedHashMap<>();
        List<BoardUrlPicker.Entry> saved=BoardUrlPicker.custom(context);
        for(int i=saved.size()-1;i>=0;i--){
            BoardUrlPicker.Entry entry=saved.get(i);
            try {
                if(RedditProtocol.needsResolution(entry.url))continue;
                SiteBoardProtocol.Board post=RedditProtocol.address(entry.url);
                if(post.thread!=null&&board.url.equals(post.url))result.putIfAbsent(post.thread,new SiteBoardProtocol.Topic(post.thread,"［保存］"+entry.name,1));
            }catch(java.io.IOException ignored){}
        }
        return new ArrayList<>(result.values());
    }
    static List<SiteBoardProtocol.Topic> mergeTopics(List<SiteBoardProtocol.Topic> saved,List<SiteBoardProtocol.Topic> fetched){
        Map<String,SiteBoardProtocol.Topic> resolved=new HashMap<>();
        for(SiteBoardProtocol.Topic post:fetched)resolved.put(post.id,post);
        Map<String,SiteBoardProtocol.Topic> combined=new LinkedHashMap<>();
        for(SiteBoardProtocol.Topic post:saved){
            SiteBoardProtocol.Topic current=resolved.get(post.id);
            combined.put(post.id,current==null?post:new SiteBoardProtocol.Topic(post.id,post.title,current.count));
        }
        for(SiteBoardProtocol.Topic post:fetched)combined.putIfAbsent(post.id,post);
        return new ArrayList<>(combined.values());
    }
    private static void showAdd(Activity activity){showAdd(activity,null);}
    static void showAdd(Activity activity,Runnable onDismiss){
        EditText input=new EditText(activity);input.setHint("r/Android または Redditの板・投稿URL");input.setSingleLine(true);
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle("Redditのコミュニティ・投稿を登録").setView(input).setPositiveButton("追加",(d,w)->{
            String url=RedditProtocol.publicLink(input.getText().toString());
            if(url==null){Toast.makeText(activity,"Redditの板・投稿URLを確認してください",Toast.LENGTH_LONG).show();return;}
            try{
                if(!RedditProtocol.needsResolution(url)){
                    SiteBoardProtocol.Board board=RedditProtocol.address(url);
                    if(board.thread==null){openBoard(activity,board);return;}
                }
                savePost(activity,url,null);
            }catch(java.io.IOException failure){Toast.makeText(activity,"Redditの投稿URLを確認してください",Toast.LENGTH_LONG).show();}
        }).setNegativeButton("キャンセル",null).create();
        if(onDismiss!=null)dialog.setOnDismissListener(ignored->onDismiss.run());
        dialog.show();
    }
    static void savePost(Activity activity,String url,String title){
        SiteBoardProtocol.Board post=null;
        try {
            if(!RedditProtocol.needsResolution(url))post=RedditProtocol.address(url);
        }catch(java.io.IOException invalid){Toast.makeText(activity,"Redditの投稿URLを確認してください",Toast.LENGTH_SHORT).show();return;}
        SiteBoardProtocol.Board nativePost=post;
        String savedUrl=nativePost==null?url:nativePost.threadUrl(nativePost.thread);
        String label=title==null||title.trim().isEmpty()?RedditProtocol.displayAddress(url):title.trim();
        EditText name=new EditText(activity);name.setSingleLine(true);name.setText(label.substring(0,Math.min(label.length(),160)));
        new HaiagaruDialog.Builder(activity).setTitle("投稿を保存").setMessage("「Reddit」板のスレ一覧から開けます。")
                .setView(name).setPositiveButton("保存",(d,w)->{
            try {
                List<BoardUrlPicker.Entry> rows=BoardUrlPicker.custom(activity);
                for(BoardUrlPicker.Entry entry:rows)if(savedUrl.equals(entry.url)||samePost(nativePost,entry.url)){
                    if(nativePost!=null)registerBoard(activity,nativePost);
                    Toast.makeText(activity,"登録済みです",Toast.LENGTH_SHORT).show();return;
                }
                if(nativePost!=null)registerBoard(activity,nativePost);
                rows.add(BoardUrlPicker.manualEntry(name.getText().toString(),savedUrl,false));
                BoardUrlPicker.store(activity,rows);
                Toast.makeText(activity,"「Reddit」板に保存しました",Toast.LENGTH_SHORT).show();
            }catch(java.io.IOException | IllegalArgumentException error){
                Toast.makeText(activity,"保存を完了できませんでした",Toast.LENGTH_SHORT).show();
            }
        }).setNegativeButton("キャンセル",null).show();
    }
    private static boolean samePost(SiteBoardProtocol.Board post,String url){
        if(post==null||RedditProtocol.needsResolution(url))return false;
        try{
            SiteBoardProtocol.Board other=RedditProtocol.address(url);
            return post.url.equals(other.url)&&post.thread.equals(other.thread);
        }catch(java.io.IOException invalid){return false;}
    }
    static void openNative(Activity activity,SiteBoardGateway gateway,String key)throws java.io.IOException {
        if(!gateway.boardEnabled(key))gateway.boardEnabled(key,true);
        activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(gateway.nativeUrl(key,null))).setClassName(activity,"jp.syoboi.a2chMate.activity.ThreadListActivity"));
    }
    static void open(Activity activity,String address){
        String url=RedditProtocol.webUrl(address);if(activity==null||url==null)return;
        if(!enabled(activity)){Toast.makeText(activity,"外部掲示板設定でRedditを使用するをオンにしてください",Toast.LENGTH_SHORT).show();return;}
        activity.startActivity(new Intent(activity,RedditWebActivity.class).putExtra("url",url));
    }

    static boolean openReadingAction(Activity activity,String address){
        try{
            Uri uri=Uri.parse(address);
            String action=uri.getQueryParameter("haiagaru_view");
            if(!"translate".equals(action)&&!"original".equals(action))return false;
            SiteBoardProtocol.Board post=RedditProtocol.address(address);
            if(post.thread==null)return false;
            String url=post.threadUrl(post.thread);
            activity.startActivity(new Intent(activity,RedditWebActivity.class).putExtra("url",url)
                    .putExtra(RedditWebActivity.TRANSLATE,"translate".equals(action)));
            return true;
        }catch(java.io.IOException|RuntimeException invalid){return false;}
    }
    static void openPosting(SiteBoardProtocol.Board board,String key,String title,String body){
        final String id;
        try {
            id=key==null||key.isEmpty()||key.equals("0")?null:SiteThreadIds.original(key);
        } catch(java.io.IOException invalid) { return; }
        SiteBoardProtocol.Board target=new SiteBoardProtocol.Board(board.kind,board.url,board.host,board.path,id);
        MAIN.post(()->openComposer(Haiagaru.toolbarActivity(null),target,title,body));
    }

    static void openComposer(Activity activity,SiteBoardProtocol.Board target,String title,String body){
        if(activity==null||activity.isFinishing()||activity.isDestroyed()||!enabled(activity)
                ||!RedditProtocol.KIND.equals(target.kind)||RedditDirectory.isDirectory(target))return;
        boolean reply=target.thread!=null;
        String url=reply?target.threadUrl(target.thread):target.url+"submit/";
        activity.startActivity(new Intent(activity,RedditWebActivity.class)
                .putExtra(RedditWebActivity.COMPOSE,true).putExtra("reply",reply)
                .putExtra("community",target.path).putExtra("url",url)
                .putExtra("draftTitle",title).putExtra("draftBody",body));
    }
    /** Route the known native BBS descriptor, without touching any unrelated board. */
    public static void boardResumed(Object fragment){
        if(fragment==null)return;
        Activity activity=ExternalBoardAuth.activity(fragment);if(!enabled(activity))return;
        try {
            String version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;Object info;
            if("0.8.10.191 dev".equals(version))info=NativeFields.find(fragment.getClass(),"e").get(fragment);
            else if("0.8.10.226 dev".equals(version))info=NativeFields.find(fragment.getClass(),"o").get(fragment);
            else {Object lazy=NativeFields.find(fragment.getClass(),"m").get(fragment);java.lang.reflect.Method method=lazy.getClass().getMethod("getValue");method.setAccessible(true);Object model=method.invoke(lazy);info=NativeThreadContext.flow(model,"f","d");}
            if(info==null)return;
            String[] fields=ExternalBoardEditor.infoFields().split(",");if(fields.length<2)return;
            Object host=NativeFields.find(info.getClass(),fields[0]).get(info), alias=NativeFields.find(info.getClass(),fields[1]).get(info);
            if(!(host instanceof String)||!(alias instanceof String))return;
            SiteBoardGateway gateway=SiteBoardGateway.get(activity);String key=gateway.registeredKey((String)host,(String)alias);SiteBoardProtocol.Board board=key==null?null:gateway.boards.get(key);
            if(board!=null&&RedditProtocol.KIND.equals(board.kind)){selected=new WeakReference<>(fragment);selectedBoard=board.url;selectedUrl=board.url;}
        }catch(Exception ignored){}
    }
    public static void threadResumed(Object fragment){
        if(fragment==null)return;
        Activity activity=ExternalBoardAuth.activity(fragment);if(!enabled(activity))return;
        try {
            String version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;
            String url=NativeThreadContext.url(NativeThreadContext.board(fragment,version),version,0);
            if(url==null)return;
            SiteBoardGateway gateway=SiteBoardGateway.get(activity);
            String original=gateway.originalUrl(url);
            SiteBoardProtocol.Board board=RedditProtocol.address(original);
            selected=new WeakReference<>(fragment);selectedBoard=board.url;selectedUrl=original;
        }catch(Exception ignored){}
    }
    /** Consume only a tap on a registered link in the local directory. */
    public static boolean openDirectoryLink(Object fragment,String local){
        if(local==null||!(local.startsWith("http://127.0.0.1:")||local.startsWith("https://127.0.0.1:")))return false;
        Activity activity=ExternalBoardAuth.activity(fragment);
        if(!enabled(activity))return false;
        RedditDirectory.Link link=SiteBoardGateway.get(activity).directoryLink(activity,local);
        if(link==null||RedditProtocol.needsResolution(link.url))return false;
        openDirectoryEntry(activity,link);
        return true;
    }
    static void openDirectoryEntry(Activity activity,RedditDirectory.Link entry){
        switch(entry.action){
            case ADD_COMMUNITY: showAdd(activity); break;
            case HOME: open(activity,RedditProtocol.HOME); break;
            default: openRegisteredLink(activity,entry.url);
        }
    }
    static void openRegisteredLink(Activity activity,String url){
        try {
            SiteBoardProtocol.Board board=RedditProtocol.address(url);
            if(board.thread==null){openBoard(activity,board);return;}
            registerBoard(activity,board);
        }catch(java.io.IOException ignored){ /* An unclassified public link opens in the official web reader. */ }
        activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)).setClass(activity,OpenUrlActivity.class));
    }
    private static void identify(Object fragment){
        String name=fragment.getClass().getName();
        if(name.equals("o.r8lambdaGCnF6WpW_bFarRe7yCX2B6KzQ")||name.equals("o.Yhp5")||name.equals("jp.syoboi.a2chMate.ui.threadlist.ThreadListFragment"))boardResumed(fragment);
        else if(name.equals("o.pa")||name.equals("jp.syoboi.a2chMate.ui.reslist.ResListFragment"))threadResumed(fragment);
    }
    private static Object call(Object target,String method)throws ReflectiveOperationException{
        java.lang.reflect.Method result=target.getClass().getMethod(method);result.setAccessible(true);return result.invoke(target);
    }
    private static boolean visible(Object fragment){
        try{Object view=call(fragment,"getView");return Boolean.TRUE.equals(call(fragment,"isResumed"))&&Boolean.TRUE.equals(call(fragment,"isVisible"))&&view instanceof android.view.View&&((android.view.View)view).isShown();}
        catch(Exception ignored){return false;}
    }
    private static Object fragmentManager(Activity activity)throws ReflectiveOperationException{
        try{return DeleteReadThreads.fragmentManager(activity);}
        catch(ClassNotFoundException legacy){
            Class<?> owner=Class.forName("o.javaLetter",false,activity.getClassLoader());
            if(!owner.isInstance(activity))throw legacy;
            return owner.getMethod("o").invoke(activity);
        }
    }
    private static boolean locate(Object manager,Activity activity,String target,int depth)throws ReflectiveOperationException{
        if(manager==null||depth>6)return false;Object items=DeleteReadThreads.fragmentsMethod(manager).invoke(manager);if(!(items instanceof List))return false;
        for(Object fragment:(List<?>)items){if(fragment==null||!visible(fragment))continue;
            identify(fragment);
            if(selected.get()==fragment&&target.equals(selectedBoard)&&ExternalBoardAuth.activity(fragment)==activity)return true;
            try{if(locate(call(fragment,"getChildFragmentManager"),activity,target,depth+1))return true;}catch(Exception ignored){}
        }return false;
    }
    /** Only a foreground native list for this subreddit may trigger automatic Web fallback. */
    static void unavailable(RedditProtocol.Unavailable error){MAIN.post(()->fallback(error,0));}
    private static void fallback(RedditProtocol.Unavailable error,int attempt){
        Activity activity=Haiagaru.toolbarActivity(null);
        if(activity==null||activity.isFinishing()||activity.isDestroyed()||activity instanceof RedditWebActivity||!enabled(activity))return;
        try{
            String target=RedditProtocol.address(error.url).url;
            Object fragment=selected.get();
            boolean matched=fragment!=null&&visible(fragment)&&target.equals(selectedBoard)&&ExternalBoardAuth.activity(fragment)==activity;
            if(!matched){try{matched=locate(fragmentManager(activity),activity,target,0);}catch(Exception ignored){}}
            if(!matched||!activity.hasWindowFocus()){
                if(attempt<8)MAIN.postDelayed(()->{if(Haiagaru.toolbarActivity(null)==activity)fallback(error,attempt+1);},250);return;
            }
            long now=SystemClock.elapsedRealtime();if(error.url.equals(lastFallback)&&now-lastFallbackAt<15000)return;
            lastFallback=error.url;lastFallbackAt=now;Toast.makeText(activity,error.getMessage(),Toast.LENGTH_LONG).show();
        }catch(Exception ignored){}
    }
    static boolean redirect(Context owner,Intent target){
        if(owner==null||target==null||!Intent.ACTION_VIEW.equals(target.getAction())||!enabled(owner))return false;
        String url=RedditProtocol.webUrl(target.getDataString());if(url==null)return false;
        if(target.getComponent()!=null&&!owner.getPackageName().equals(target.getComponent().getPackageName()))return false;
        if(target.getPackage()!=null&&!owner.getPackageName().equals(target.getPackage()))return false;
        target.setClass(owner,OpenUrlActivity.class);target.setData(Uri.parse(url));return true;
    }
    private RedditIntegration(){}
}
