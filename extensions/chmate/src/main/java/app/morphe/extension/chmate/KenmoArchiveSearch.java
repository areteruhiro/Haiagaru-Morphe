package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.text.Html;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.Charset;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Uses Kenmo's archive search for titles and a resumable local index for reporter IDs. */
final class KenmoArchiveSearch {
    static final String ACTION = "オルグ:スレタイ/記者IDから過去スレを検索";
    private static final Pattern ROW = Pattern.compile("^(\\d+)\\.dat<>(.*?)(?: \\[([^\\[\\]]+★)\\])? \\((\\d+)\\)<>(\\d+)\\s*$");
    private static final Charset SJIS = Charset.forName("windows-31j");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    static String board(Object board) {
        String scope = EdgeReporterId.scope(board);
        return scope != null && scope.startsWith("kenmo:") ? scope.substring(6) : null;
    }
    private static final class Row {
        final String id, title, reporter, count;
        Row(Matcher m) {
            id=m.group(1); title=Html.fromHtml(m.group(2)).toString();
            String suffix=m.group(3); reporter=suffix==null?null:suffix.substring(0,suffix.length()-1);
            count=m.group(4);
        }
        Row(Cursor c) {
            id=c.getString(0); title=c.getString(1); reporter=c.getString(2); count=c.getString(3);
        }
    }
    private static final class Page {
        final List<Row> rows=new ArrayList<>();
        String cursor; boolean more;
    }
    private static void checkCancelled() throws InterruptedIOException {
        if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }
    private static void paceIndex() throws InterruptedIOException {
        try { Thread.sleep(500); }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException(); }
    }
    private static Page page(String board, String query, String after) throws IOException {
        checkCancelled();
        String url="https://kenmo.org/"+board+"/kako/subject.txt?sort=archived";
        if(query!=null) url+="&q="+URLEncoder.encode(query,"UTF-8");
        if(after!=null) url+="&after="+URLEncoder.encode(after,"UTF-8");
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent","Haiagaru/1.0");
        try {
            int code=c.getResponseCode();
            if(code!=200) throw new IOException("HTTP "+code);
            Page result=new Page();
            int count=0;
            try(BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream(),SJIS))) {
                String line;
                while((line=in.readLine())!=null) {
                    checkCancelled();
                    Matcher m=ROW.matcher(line);
                    if(!m.matches()) continue;
                    count++;
                    if(count>500) { result.more=true; break; }
                    Row row=new Row(m); result.rows.add(row); result.cursor=row.id;
                }
            }
            if(result.more && Objects.equals(after,result.cursor)) throw new IOException("検索位置が進みません");
            return result;
        } finally { c.disconnect(); }
    }
    private static final class Index extends SQLiteOpenHelper {
        Index(Context context) { super(context.getApplicationContext(),"haiagaru-kenmo-archive.db",null,1); }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE threads (board TEXT NOT NULL,id TEXT NOT NULL,title TEXT NOT NULL,reporter TEXT,count TEXT NOT NULL,PRIMARY KEY(board,id))");
            db.execSQL("CREATE INDEX reporter_idx ON threads(board,reporter)");
            db.execSQL("CREATE TABLE progress (board TEXT PRIMARY KEY,cursor TEXT,complete INTEGER NOT NULL,head TEXT,refreshing INTEGER NOT NULL,refresh_cursor TEXT,new_head TEXT)");
        }
        @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion) {}
    }
    private static final class State {
        String cursor,head,refreshCursor,newHead; boolean complete,refreshing;
        static State read(SQLiteDatabase db,String board) {
            State s=new State();
            try(Cursor c=db.rawQuery("SELECT cursor,complete,head,refreshing,refresh_cursor,new_head FROM progress WHERE board=?",new String[]{board})) {
                if(c.moveToFirst()) {
                    s.cursor=c.getString(0);s.complete=c.getInt(1)!=0;s.head=c.getString(2);
                    s.refreshing=c.getInt(3)!=0;s.refreshCursor=c.getString(4);s.newHead=c.getString(5);
                }
            }
            return s;
        }
        void save(SQLiteDatabase db,String board) {
            ContentValues v=new ContentValues();v.put("board",board);v.put("cursor",cursor);
            v.put("complete",complete?1:0);v.put("head",head);v.put("refreshing",refreshing?1:0);
            v.put("refresh_cursor",refreshCursor);v.put("new_head",newHead);
            db.insertWithOnConflict("progress",null,v,SQLiteDatabase.CONFLICT_REPLACE);
        }
    }
    private static void savePage(SQLiteDatabase db,String board,Page page,State state) {
        db.beginTransaction();
        try {
            for(Row r:page.rows) {
                ContentValues v=new ContentValues();v.put("board",board);v.put("id",r.id);
                v.put("title",r.title);v.put("reporter",r.reporter);v.put("count",r.count);
                db.insertWithOnConflict("threads",null,v,SQLiteDatabase.CONFLICT_REPLACE);
            }
            state.save(db,board);db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    private interface Listener { void update(List<Row> rows,String status); }
    private static void reporterSearch(Context context,String board,String reporter,Listener listener) throws IOException {
        Index index=new Index(context);
        try {
            SQLiteDatabase db=index.getWritableDatabase();
            List<Row> cached=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT id,title,reporter,count FROM threads WHERE board=? AND reporter=?",new String[]{board,reporter})) {
                while(c.moveToNext()) cached.add(new Row(c));
            }
            listener.update(cached,"保存済み "+cached.size()+"件");
            State state=State.read(db,board);
            if(state.head!=null && !state.refreshing) {
                state.refreshing=true;state.refreshCursor=null;state.newHead=null;
            }
            int pages=0;
            while(state.refreshing) {
                paceIndex();
                Page p=page(board,null,state.refreshCursor);
                if(state.newHead==null && !p.rows.isEmpty()) state.newHead=p.rows.get(0).id;
                boolean reached=false;
                for(Row r:p.rows) if(r.id.equals(state.head)) { reached=true;break; }
                if(reached || !p.more) {
                    state.head=state.newHead;state.refreshing=false;state.refreshCursor=null;state.newHead=null;
                    if(!reached) { state.cursor=p.cursor;state.complete=true; }
                } else state.refreshCursor=p.cursor;
                savePage(db,board,p,state);
                publishMatches(p,reporter,listener,"新着を確認中: "+(++pages)+"ページ");
            }
            while(!state.complete) {
                if(pages>0) paceIndex();
                Page p=page(board,null,state.cursor);
                if(state.head==null && !p.rows.isEmpty()) state.head=p.rows.get(0).id;
                state.cursor=p.cursor;state.complete=!p.more;
                savePage(db,board,p,state);
                publishMatches(p,reporter,listener,"過去ログを索引中: "+(++pages)+"ページ");
            }
            listener.update(Collections.emptyList(),"検索完了");
        } finally { index.close(); }
    }
    private static void publishMatches(Page p,String reporter,Listener listener,String status) {
        List<Row> matches=new ArrayList<>();
        for(Row r:p.rows) if(reporter.equals(r.reporter)) matches.add(r);
        listener.update(matches,status);
    }
    /** Kenmo rejects punctuation in q. Search a usable token, then check the full phrase. */
    private static String titleToken(String query) {
        String best="",current="";
        for(int i=0;i<query.length();) {
            int cp=query.codePointAt(i);i+=Character.charCount(cp);
            if(Character.isLetterOrDigit(cp)) current+=new String(Character.toChars(cp));
            else {if(current.length()>best.length()) best=current;current="";}
        }
        if(current.length()>best.length()) best=current;
        if(best.codePointCount(0,best.length())<2) return null;
        int length=best.codePointCount(0,best.length());
        return length>40?best.substring(0,best.offsetByCodePoints(0,40)):best;
    }
    private static Page titleSearch(String board,String query,String after) throws IOException {
        String token=titleToken(query);
        if(token==null) throw new IOException("連続する文字を2文字以上入力してください");
        Page result=new Page();String position=after;
        do {
            if(position!=after) paceIndex();
            Page p=page(board,token,position);
            for(int i=0;i<p.rows.size();i++) {
                Row row=p.rows.get(i);result.cursor=row.id;
                if(row.title.toLowerCase(Locale.ROOT).contains(query)) result.rows.add(row);
                if(result.rows.size()>=75) {
                    result.more=i+1<p.rows.size() || p.more;return result;
                }
            }
            result.more=p.more;
            if(!p.more || p.cursor==null) break;
            position=p.cursor;
        } while(true);
        return result;
    }
    static void show(Activity activity,Object board,String title,String suffix) {
        String name=board(board);
        if(name==null || !ReporterSearchUi.enabled()) return;
        LinearLayout content=new LinearLayout(activity);content.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*activity.getResources().getDisplayMetrics().density);content.setPadding(pad,pad,pad,pad);
        Spinner mode=new Spinner(activity);
        mode.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"記者ID（完全一致）","スレタイ（部分一致）"}));content.addView(mode);
        boolean hasId=suffix!=null && suffix.length()>3;
        mode.setSelection(hasId?0:1);
        EditText query=new EditText(activity);query.setSingleLine(true);query.setHint("記者ID／スレタイ");
        String initialId=hasId?suffix.substring(1,suffix.length()-2):"";
        String initialTitle=title==null?"":EdgeReporterId.titleForNextThreadMatch(title);
        query.setText(hasId?initialId:initialTitle);
        final String[] automatic={query.getText().toString()};
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View view,int position,long id) {
                if(!query.getText().toString().equals(automatic[0])) return;
                String value=position==0?initialId:initialTitle;
                query.setText(value);query.setSelection(value.length());automatic[0]=value;
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        content.addView(query);
        TextView help=new TextView(activity);
        help.setText("オルグの "+name+" 板を検索します。記者IDは初回に過去ログを順に索引し、次回から保存した索引を使います。");
        content.addView(help);
        Button run=new Button(activity);run.setText("検索");content.addView(run);
        Button next=new Button(activity);next.setText("次の結果");next.setEnabled(false);content.addView(next);
        TextView status=new TextView(activity);content.addView(status);
        LinearLayout results=new LinearLayout(activity);results.setOrientation(LinearLayout.VERTICAL);content.addView(results);
        ScrollView scroll=new ScrollView(activity);scroll.addView(content);
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle("オルグの過去スレ検索")
                .setView(scroll).setNegativeButton("閉じる",null).create();
        final Future<?>[] pending={null};final boolean[] closed={false};
        final String[] cursor={null},term={null};final Set<String> shown=new HashSet<>();
        dialog.setOnDismissListener(d->{closed[0]=true;if(pending[0]!=null)pending[0].cancel(true);});
        Listener display=(rows,message)->activity.runOnUiThread(()->{
            if(closed[0] || activity.isFinishing()) return;
            for(Row row:rows) {
                if(!shown.add(row.id)) continue;
                Button item=new Button(activity);item.setAllCaps(false);
                item.setText(row.title+" ("+row.count+")"+(row.reporter==null?"":" ["+row.reporter+"★]"));
                item.setOnClickListener(v->{
                    try { activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(
                            "https://kenmo.org/test/read.cgi/"+name+"/"+row.id+"/")).setPackage(activity.getPackageName())); }
                    catch(Exception e){Toast.makeText(activity,"スレを開けませんでした",Toast.LENGTH_LONG).show();}
                });
                results.addView(item);
            }
            status.setText(message+" / "+shown.size()+"件一致");
        });
        Runnable titlePage=()->{
            run.setEnabled(false);next.setEnabled(false);mode.setEnabled(false);query.setEnabled(false);
            final String after=cursor[0], search=term[0];status.setText("検索中…");
            pending[0]=WORKER.submit(()->{
                Page p=null;String error=null;
                try { p=titleSearch(name,search,after); } catch(Exception e){error=e.getMessage();}
                final Page answer=p;final String failure=error;
                activity.runOnUiThread(()->{
                    if(closed[0] || activity.isFinishing()) return;
                    run.setEnabled(true);mode.setEnabled(true);query.setEnabled(true);
                    if(answer==null) {status.setText("検索できませんでした: "+failure);next.setEnabled(after!=null);return;}
                    cursor[0]=answer.cursor;display.update(answer.rows,answer.more?"続きあり":"検索終了");
                    next.setEnabled(answer.more);
                });
            });
        };
        run.setOnClickListener(v->{
            String value=query.getText().toString().trim();boolean id=mode.getSelectedItemPosition()==0;
            if(id && value.startsWith("[") && value.endsWith("★]")) value=value.substring(1,value.length()-2);
            if(value.isEmpty() || (!id && value.codePointCount(0,value.length())<2)) {
                status.setText(id?"記者IDを入力してください":"スレタイは2文字以上で検索してください");return;
            }
            cursor[0]=null;term[0]=value.toLowerCase(Locale.ROOT);shown.clear();results.removeAllViews();
            if(!id) { titlePage.run();return; }
            final String reporter=value;
            run.setEnabled(false);next.setEnabled(false);mode.setEnabled(false);query.setEnabled(false);status.setText("検索中…");
            pending[0]=WORKER.submit(()->{
                String error=null;
                try { reporterSearch(activity,name,reporter,display); } catch(Exception e){error=e.getMessage();}
                final String failure=error;
                activity.runOnUiThread(()->{
                    if(closed[0] || activity.isFinishing()) return;
                    run.setEnabled(true);mode.setEnabled(true);query.setEnabled(true);
                    if(failure!=null) status.setText("検索できませんでした: "+failure+"（索引は保存済み）");
                });
            });
        });
        next.setOnClickListener(v->titlePage.run());
        EddiArchiveSearchUi.bindSearchEnter(query,run);
        dialog.show();
    }
    private KenmoArchiveSearch() {}
}
