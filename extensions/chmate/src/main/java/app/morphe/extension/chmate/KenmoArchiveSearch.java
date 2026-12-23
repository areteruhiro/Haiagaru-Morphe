package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.Html;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.Charset;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Search the public Kenmo archive subject feed, using its archived-order cursor. */
final class KenmoArchiveSearch {
    static final String ACTION = "オルグ:スレタイ/記者IDから過去スレを検索";
    private static final Pattern ROW = Pattern.compile("^(\\d+)\\.dat<>(.*?)(?: \\[([^\\[\\]]+★)\\])? \\((\\d+)\\)<>(\\d+)\\s*$");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Charset SJIS = Charset.forName("windows-31j");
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
    }
    private static final class Batch {
        final List<Row> rows=new ArrayList<>();
        String cursor; boolean more; int scanned;
    }
    private static Batch search(String board, boolean byId, String query, String cursor) throws IOException {
        Batch batch=new Batch(); batch.cursor=cursor; batch.more=true;
        // The archive returns 500 rows plus a sentinel. Bound each user request.
        for(int page=0; page<10 && batch.more && batch.rows.size()<100; page++) {
            if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            String url="https://kenmo.org/"+board+"/kako/subject.txt?sort=archived";
            if(!byId) url+="&q="+URLEncoder.encode(query,"UTF-8");
            if(batch.cursor!=null) url+="&after="+batch.cursor;
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent","Haiagaru/1.0");
            try {
                int code=c.getResponseCode();
                // Some title queries are rejected by the server. Scan the feed instead.
                if(code==400 && !byId && url.contains("&q=")) {
                    c.disconnect();
                    url="https://kenmo.org/"+board+"/kako/subject.txt?sort=archived"
                            +(batch.cursor==null?"":"&after="+batch.cursor);
                    c=(HttpURLConnection)new URL(url).openConnection();
                    c.setConnectTimeout(15000); c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent","Haiagaru/1.0");
                    code=c.getResponseCode();
                }
                if(code!=200) throw new IOException("HTTP "+code);
                List<Row> rows=new ArrayList<>();
                try(BufferedReader in=new BufferedReader(new InputStreamReader(c.getInputStream(),SJIS))) {
                    String line;
                    while((line=in.readLine())!=null) {
                        Matcher m=ROW.matcher(line);
                        if(m.matches()) rows.add(new Row(m));
                    }
                }
                if(rows.isEmpty()) { batch.more=false; break; }
                int limit=Math.min(500,rows.size());
                batch.more=rows.size()>500;
                String previous=batch.cursor;
                for(int i=0;i<limit;i++) {
                    Row row=rows.get(i); batch.cursor=row.id; batch.scanned++;
                    boolean match=byId?query.equals(row.reporter):
                            row.title.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
                    if(match) batch.rows.add(row);
                    if(batch.rows.size()>=100) { batch.more=i+1<limit || batch.more; break; }
                }
                if(Objects.equals(previous,batch.cursor)) { batch.more=false; break; }
            } finally { c.disconnect(); }
        }
        return batch;
    }
    static void show(Activity activity,Object board,String title,String suffix) {
        String name=board(board);
        if(name==null || !ReporterSearchUi.enabled()) return;
        LinearLayout content=new LinearLayout(activity); content.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*activity.getResources().getDisplayMetrics().density);
        content.setPadding(pad,pad,pad,pad);
        Spinner mode=new Spinner(activity);
        mode.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"記者ID（完全一致）","スレタイ（部分一致）"}));
        content.addView(mode);
        boolean hasId=suffix!=null;
        mode.setSelection(hasId?0:1);
        EditText query=new EditText(activity); query.setSingleLine(true); query.setHint("記者ID／スレタイ");
        final String initialId=hasId?suffix.substring(1,suffix.length()-2):"";
        final String initialTitle=title==null?"":EdgeReporterId.titleForNextThreadMatch(title);
        query.setText(hasId?initialId:initialTitle);
        final String[] automatic={query.getText().toString()};
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id){
                if(!query.getText().toString().equals(automatic[0]))return;
                String value=position==0?initialId:initialTitle;
                query.setText(value);query.setSelection(value.length());automatic[0]=value;
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        content.addView(query);
        TextView help=new TextView(activity);
        help.setText("オルグの "+name+" 板を検索します。記者IDはスレ立て時の★IDです。");
        content.addView(help);
        Button run=new Button(activity);run.setText("検索");content.addView(run);
        Button next=new Button(activity);next.setText("続きを検索");next.setEnabled(false);content.addView(next);
        TextView status=new TextView(activity);content.addView(status);
        LinearLayout results=new LinearLayout(activity);results.setOrientation(LinearLayout.VERTICAL);content.addView(results);
        ScrollView scroll=new ScrollView(activity);scroll.addView(content);
        HaiagaruDialog dialog=new HaiagaruDialog.Builder(activity).setTitle("オルグの過去スレ検索")
                .setView(scroll).setNegativeButton("閉じる",null).create();
        final Future<?>[] pending={null}; final boolean[] closed={false};
        final String[] cursor={null}, activeQuery={null}; final boolean[] activeId={false};
        final int[] scanned={0}, found={0};
        dialog.setOnDismissListener(d->{closed[0]=true;if(pending[0]!=null)pending[0].cancel(true);});
        Runnable load=()->{
            run.setEnabled(false);next.setEnabled(false);mode.setEnabled(false);query.setEnabled(false);
            status.setText("検索中…");
            final String start=cursor[0], term=activeQuery[0]; final boolean id=activeId[0];
            pending[0]=WORKER.submit(()->{
                Batch result=null;String failure=null;
                try { result=search(name,id,term,start); }
                catch(Exception e){failure=e.getMessage();if(failure==null)failure=e.getClass().getSimpleName();}
                final Batch answer=result;final String error=failure;
                activity.runOnUiThread(()->{
                    if(closed[0]||activity.isFinishing())return;
                    run.setEnabled(true);mode.setEnabled(true);query.setEnabled(true);
                    if(answer==null){status.setText("検索できませんでした: "+error);next.setEnabled(start!=null);return;}
                    cursor[0]=answer.cursor;scanned[0]+=answer.scanned;found[0]+=answer.rows.size();
                    status.setText(scanned[0]+"件確認、"+found[0]+"件一致"+(answer.more?"（続きあり）":"（検索終了）"));
                    next.setEnabled(answer.more);
                    for(Row row:answer.rows) {
                        Button item=new Button(activity);item.setAllCaps(false);
                        item.setText(row.title+" ("+row.count+")"+(row.reporter==null?"":" ["+row.reporter+"★]"));
                        item.setOnClickListener(v->{
                            try { activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(
                                    "https://kenmo.org/test/read.cgi/"+name+"/"+row.id+"/")).setPackage(activity.getPackageName())); }
                            catch(Exception e){Toast.makeText(activity,"スレを開けませんでした",Toast.LENGTH_LONG).show();}
                        });
                        results.addView(item);
                    }
                });
            });
        };
        run.setOnClickListener(v->{
            String term=query.getText().toString().trim();
            if(mode.getSelectedItemPosition()==0 && term.startsWith("[") && term.endsWith("★]"))
                term=term.substring(1,term.length()-2);
            if(term.isEmpty()){status.setText("検索語を入力してください");return;}
            activeQuery[0]=term;activeId[0]=mode.getSelectedItemPosition()==0;
            cursor[0]=null;scanned[0]=0;found[0]=0;results.removeAllViews();load.run();
        });
        next.setOnClickListener(v->load.run());
        EddiArchiveSearchUi.bindSearchEnter(query,run);
        dialog.show();
    }
    private KenmoArchiveSearch(){}
}
