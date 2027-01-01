package app.morphe.extension.chmate;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.widget.*;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Siki-compatible priority groups, resolved by board, site, then global settings. */
public final class PriorityThreadWords {
    static final String ALWAYS = "priorityThreadWordsAlways";
    static final String SCOPES = "priorityThreadWordScopes";
    private static final Map<Object,String> LABELS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<TextView,BoundTitle> TITLES=new WeakHashMap<>();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static String cachedText;
    private static List<Rule> cachedRules=Collections.emptyList();

    private static final class Rule {
        final String literal, label;
        final Pattern regex;
        Rule(String source) {
            if (source.startsWith("/")) {
                int end=source.lastIndexOf('/');
                if(end==0)throw new IllegalArgumentException("正規表現を / / で囲んでください");
                String suffix=source.substring(end+1).trim();
                if(!suffix.isEmpty()&&!suffix.startsWith("|"))throw new IllegalArgumentException("正規表現の後は |ラベル を指定してください");
                regex=Pattern.compile(source.substring(1,end));
                label=suffix.isEmpty()?source.substring(1,end):suffix.substring(1).trim();
                literal=null;
            } else { literal=source.toLowerCase(Locale.ROOT);label=source;regex=null; }
            if(label.isEmpty())throw new IllegalArgumentException("優先ワードのラベルが空です");
        }
        boolean matches(String title,String lower) {
            if(regex==null)return lower.contains(literal);
            try{return regex.matcher(new TimedTitle(title,System.nanoTime()+2_000_000L)).find();}
            catch(RegexTimeout|StackOverflowError e){return false;}
        }
    }
    private static final class RegexTimeout extends RuntimeException {}
    private static final class TimedTitle implements CharSequence {
        final String value; final long deadline;
        TimedTitle(String value,long deadline){this.value=value;this.deadline=deadline;}
        public int length(){return value.length();}
        public char charAt(int index){if(System.nanoTime()>deadline)throw new RegexTimeout();return value.charAt(index);}
        public CharSequence subSequence(int from,int to){return new TimedTitle(value.substring(from,to),deadline);}
        public String toString(){return value;}
    }

    private static List<Rule> parse(String text) {
        List<Rule> rules=new ArrayList<>();
        for(String line:text.split("\\r?\\n")){
            line=line.trim();if(line.isEmpty())continue;
            if(line.startsWith("/"))rules.add(new Rule(line));
            else for(String word:line.split(",")){word=word.trim();if(!word.isEmpty())rules.add(new Rule(word));}
        }
        return rules;
    }
    private static synchronized List<Rule> rules(String text) {
        if(!text.equals(cachedText)){
            try{cachedRules=parse(text);}catch(IllegalArgumentException error){cachedRules=Collections.emptyList();}
            cachedText=text;
        }
        return cachedRules;
    }
    private static String site(String host){
        host=host.toLowerCase(Locale.ROOT);
        for(String root:new String[]{"5ch.io","5ch.net","2ch.net","bbspink.com","shitaraba.net","machi.to","eddibb.cc","eddibb.org","kenmo.org"})
            if(host.equals(root)||host.endsWith("."+root)){
                if(root.equals("5ch.net")||root.equals("2ch.net"))return "5ch.io";
                if(root.equals("eddibb.org"))return "eddibb.cc";
                return root;
            }
        return host;
    }
    private static String key(String host,String path){
        return site(host)+(path==null||path.isEmpty()?"":"/"+path.replaceAll("^/+|/+$",""));
    }
    private static Object board(Object owner)throws Exception{
        if(owner==null)return null;
        switch(owner.getClass().getName()){
            case "o.r8lambdaGCnF6WpW_bFarRe7yCX2B6KzQ":return ResponseArchiveEntry.field(owner,"e");
            case "o.m8a$5":return ResponseArchiveEntry.field(ResponseArchiveEntry.field(owner,"e"),"r");
            case "o.m8a":return ResponseArchiveEntry.field(owner,"r");
            case "o.zzavb":return ResponseArchiveEntry.field(owner,"c");
            case "jp.syoboi.a2chMate.client.BBSUrlInfo":return owner;
            default:return null;
        }
    }
    private static JSONObject scopes(SharedPreferences p){
        try{return new JSONObject(p.getString(SCOPES,"{}"));}catch(Exception ignored){return new JSONObject();}
    }
    private static List<Rule> selected(SharedPreferences p,Object owner){
        try{
            Object info=board(owner);
            if(info!=null){
                String[] fields=ExternalBoardEditor.infoFields().split(",");
                String host=(String)ResponseArchiveEntry.field(info,fields[0]);
                String path=(String)ResponseArchiveEntry.field(info,fields[1]);
                JSONObject config=scopes(p),entry=config.optJSONObject(key(host,path));
                if(entry==null)entry=config.optJSONObject(key(host,null));
                if(entry!=null)return entry.optBoolean("enabled",false)?rules(entry.optString("words","")):Collections.emptyList();
            }
        }catch(Exception ignored){}
        return p.getBoolean(SiteMomentumSort.PRIORITY_ENABLED,false)?rules(p.getString(SiteMomentumSort.PRIORITY_WORDS,"")):Collections.emptyList();
    }
    private static String title(Object row)throws Exception{
        String name=row.getClass().getName();
        String member=name.equals("o.MaxAdViewImplExternalSyntheticLambda2")?"a":name.equals("o.zzauw")?"i":null;
        return member==null?null:(String)ResponseArchiveEntry.field(ResponseArchiveEntry.field(row,member),"c");
    }
    /** Called after the native list has been sorted and any descending reversal has run. */
    @SuppressWarnings({"rawtypes","unchecked"})
    public static void order(List rows,Object boardOwner){
        if(rows==null||rows.isEmpty())return;
        Context context=Haiagaru.applicationContextForExtension();if(context==null)return;
        List<Rule> rules=selected(FeatureSwitches.prefs(context),boardOwner);
        boolean previouslyLabeled=false;
        for(Object row:rows)previouslyLabeled |= LABELS.remove(row)!=null;
        if(rules.isEmpty()){
            if(previouslyLabeled)MAIN.post(PriorityThreadWords::refreshTitles);
            return;
        }
        List<List<Object>> groups=new ArrayList<>();for(int i=0;i<=rules.size();i++)groups.add(new ArrayList<>());
        for(Object row:rows){
            int rank=rules.size();
            try{String title=title(row);if(title!=null){String lower=title.toLowerCase(Locale.ROOT);for(int i=0;i<rules.size();i++)if(rules.get(i).matches(title,lower)){rank=i;break;}}}catch(Exception ignored){}
            groups.get(rank).add(row);
        }
        int position=0;
        for(int i=0;i<groups.size();i++){
            List<Object> group=groups.get(i);
            if(i<rules.size()&&!group.isEmpty()){
                LABELS.put(group.get(0),rules.get(i).label);
                previouslyLabeled=true;
            }
            for(Object row:group)rows.set(position++,row);
        }
        if(previouslyLabeled)MAIN.post(PriorityThreadWords::refreshTitles);
    }
    /** Reapply after the native display-row grouping/copy, including sort-only refreshes. */
    @SuppressWarnings({"rawtypes","unchecked"})
    public static List displayOrder(List display, Object owner) {
        Context context=Haiagaru.applicationContextForExtension();
        if (context==null || !FeatureSwitches.prefs(context).getBoolean(ALWAYS,true) || display==null) return display;
        if (selected(FeatureSwitches.prefs(context),owner).isEmpty()) return display;
        List<Object> rows = new ArrayList<>();
        List<Integer> positions = new ArrayList<>();
        IdentityHashMap<Object,Object> wrappers = new IdentityHashMap<>();
        for (int i=0;i<display.size();i++) {
            Object item=display.get(i);
            if(item==null || !item.getClass().getName().equals("o.zzavl$read")) continue;
            try {
                Object row=ResponseArchiveEntry.field(item,"a");
                if(row!=null && !wrappers.containsKey(row)) {
                    rows.add(row); positions.add(i); wrappers.put(row,item);
                }
            }catch(Exception ignored){}
        }
        if(rows.size()<2)return display;
        order(rows,owner);
        List<Object> result=new ArrayList<>(display);
        for(int i=0;i<rows.size();i++) result.set(positions.get(i),wrappers.get(rows.get(i)));
        return result;
    }

    private static final class BoundTitle {
        final WeakReference<Object> row;
        final CharSequence original;
        String label;
        BoundTitle(Object row,CharSequence original){this.row=new WeakReference<>(row);this.original=original;}
        void apply(TextView title){
            String next=LABELS.get(row.get());
            if(Objects.equals(label,next))return;
            label=next;
            if(next==null){title.setText(original);return;}
            SpannableStringBuilder text=new SpannableStringBuilder(next).append('\n');
            text.setSpan(new RelativeSizeSpan(.75f),0,next.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new StyleSpan(Typeface.BOLD),0,next.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.append(original);title.setText(text);
        }
    }
    private static void refreshTitles(){
        for(Map.Entry<TextView,BoundTitle> entry:new ArrayList<>(TITLES.entrySet())){
            TextView title=entry.getKey();
            if(title!=null&&title.isAttachedToWindow())entry.getValue().apply(title);
        }
    }
    /** Group label is a display-only header above the first matching title. */
    public static void decorate(TextView title,Object row){
        if(title==null||row==null)return;
        BoundTitle bound=new BoundTitle(row,title.getText());
        TITLES.put(title,bound);bound.apply(title);
    }

    static void edit(Activity activity){
        SharedPreferences p=FeatureSwitches.prefs(activity);
        JSONObject config=scopes(p);ArrayList<String> keys=new ArrayList<>();config.keys().forEachRemaining(keys::add);Collections.sort(keys);
        ArrayList<String> options=new ArrayList<>();options.add("全体設定");options.addAll(keys);options.add("サイト別・板別設定を追加");
        new HaiagaruDialog.Builder(activity).setTitle("優先ワードの適用範囲")
            .setItems(options.toArray(new String[0]),(d,i)->{
                if(i==0)editRules(activity,null);else if(i<=keys.size())editRules(activity,keys.get(i-1));else addScope(activity);
            }).setNegativeButton("閉じる",null).show();
    }
    private static void addScope(Activity activity){
        EditText url=new EditText(activity);url.setHint("例 https://egg.5ch.io/android/");url.setSingleLine(true);
        new HaiagaruDialog.Builder(activity).setTitle("サイトまたは板のURL").setView(url)
            .setNeutralButton("サイト別",(d,w)->openScope(activity,url.getText().toString(),false))
            .setPositiveButton("板別",(d,w)->openScope(activity,url.getText().toString(),true)).setNegativeButton("キャンセル",null).show();
    }
    private static void openScope(Activity activity,String value,boolean board){
        try{URI uri=URI.create(value.trim());String host=uri.getHost(),path=uri.getPath();
            if(host==null||board&&(path==null||path.replace("/","").isEmpty()))throw new IllegalArgumentException();
            editRules(activity,key(host,board?path:null));
        }catch(Exception error){Toast.makeText(activity,"サイトまたは板のURLを入力してください",Toast.LENGTH_SHORT).show();}
    }
    private static void editRules(Activity activity,String scope){
        SharedPreferences p=FeatureSwitches.prefs(activity);JSONObject existing=scopes(p).optJSONObject(scope==null?"":scope);
        LinearLayout content=new LinearLayout(activity);content.setOrientation(LinearLayout.VERTICAL);
        int inset=(int)(16*activity.getResources().getDisplayMetrics().density);content.setPadding(inset,0,inset,0);
        Switch enabled=new Switch(activity);enabled.setText("優先ワードを優先表示");
        enabled.setChecked(scope==null?p.getBoolean(SiteMomentumSort.PRIORITY_ENABLED,false):existing==null||existing.optBoolean("enabled",false));content.addView(enabled);
        TextView hint=new TextView(activity);hint.setText("1行1グループ。上の行ほど優先します。\n例: 猫\n/猫|ねこ|ネコ/|猫のスレ\n同じグループ内は現在のスレ順を維持します。");content.addView(hint);
        EditText words=new EditText(activity);words.setMinLines(4);words.setText(scope==null?p.getString(SiteMomentumSort.PRIORITY_WORDS,""):existing==null?"":existing.optString("words",""));content.addView(words);
        HaiagaruDialog.Builder builder=new HaiagaruDialog.Builder(activity).setTitle(scope==null?"優先ワード（全体設定）":scope).setView(content).setNegativeButton("キャンセル",null);
        if(scope!=null)builder.setNeutralButton("継承に戻す",(d,w)->{JSONObject config=scopes(p);config.remove(scope);p.edit().putString(SCOPES,config.toString()).apply();});
        HaiagaruDialog dialog=builder.setPositiveButton("保存",null).create();dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{String value=words.getText().toString();try{parse(value);
            if(scope==null)p.edit().putBoolean(SiteMomentumSort.PRIORITY_ENABLED,enabled.isChecked()).putString(SiteMomentumSort.PRIORITY_WORDS,value).apply();
            else{JSONObject config=scopes(p);config.put(scope,new JSONObject().put("enabled",enabled.isChecked()).put("words",value));p.edit().putString(SCOPES,config.toString()).apply();}
            dialog.dismiss();Toast.makeText(activity,"次のスレ一覧更新から反映します",Toast.LENGTH_SHORT).show();
        }catch(Exception error){words.setError("優先ワードまたは正規表現を確認してください");}});
    }
    private PriorityThreadWords(){}
}
