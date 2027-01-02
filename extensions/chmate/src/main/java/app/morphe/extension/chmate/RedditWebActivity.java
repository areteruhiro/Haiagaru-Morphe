package app.morphe.extension.chmate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.*;
import android.widget.*;
import java.util.*;

/** Official Reddit UI, with optional filling of a user supplied draft. */
public final class RedditWebActivity extends Activity {
    static final String COMPOSE="haiagaru.reddit.compose";
    static final String TRANSLATE="haiagaru.reddit.translate";
    private static final int PICK=0x5244;
    private WebView web;
    private TextView address;
    private ProgressBar progress;
    private ValueCallback<Uri[]> picker;
    private String requested,draftTitle,draftBody;
    private boolean compose,reply,translate;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        requested=RedditProtocol.webUrl(getIntent().getStringExtra("url"));
        draftTitle=getIntent().getStringExtra("draftTitle");draftBody=getIntent().getStringExtra("draftBody");
        compose=getIntent().getBooleanExtra(COMPOSE,false);
        reply=getIntent().getBooleanExtra("reply",false);
        translate=!compose&&getIntent().getBooleanExtra(TRANSLATE,false);
        if(requested==null||!RedditIntegration.enabled(this)){finish();return;}
        setTitle(compose?"Reddit書き込み専用ビューア":"Reddit");
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        if(android.os.Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;});
        HorizontalScrollView scroll=new HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toolbar=new LinearLayout(this);toolbar.setOrientation(LinearLayout.HORIZONTAL);scroll.addView(toolbar);root.addView(scroll);
        button(toolbar,compose?"閉じる":"戻る",v->{if(compose)finish();else onBackPressed();});
        if(compose){
            TextView destination=new TextView(this);
            String community=getIntent().getStringExtra("community");
            destination.setText((reply?"返信":"新規投稿")+(community==null?"":"　r/"+community));
            destination.setTextSize(16);
            root.addView(destination,0,new LinearLayout.LayoutParams(-1,-2));
            button(toolbar,"投稿先に戻る",v->web.loadUrl(requested));
            button(toolbar,"ログイン",v->web.loadUrl(RedditProtocol.HOME+"login/"));
            if(reply)button(toolbar,"返信欄へ",v->focusReply());
            if(hasDraft())button(toolbar,"下書きを入力",v->fillDraft(true));
        }else if(translate){
            button(toolbar,"原文を開く",v->{RedditIntegration.open(this,requested);finish();});
        }else{
            button(toolbar,"ホーム",v->web.loadUrl(RedditProtocol.HOME));
            button(toolbar,"ログイン",v->web.loadUrl(RedditProtocol.HOME+"login/"));
            button(toolbar,"保存した板",v->RedditIntegration.show(this));
            button(toolbar,"この板・投稿を保存",v->saveLink());
            button(toolbar,"書き込み専用ビューア",v->composeCurrent());
        }
        button(toolbar,"更新",v->web.reload());
        if(draftTitle!=null&&!draftTitle.isEmpty())button(toolbar,"下書きタイトルをコピー",v->copyDraft(draftTitle));
        if(draftBody!=null&&!draftBody.isEmpty())button(toolbar,"下書き本文をコピー",v->copyDraft(draftBody));
        if(!compose&&!translate)button(toolbar,"URLコピー",v->{String value=RedditProtocol.publicLink(web.getUrl());if(value!=null)((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Reddit",value));else Toast.makeText(this,"公開の板・投稿URLを開いてください",Toast.LENGTH_SHORT).show();});
        if(!compose)button(toolbar,"閉じる",v->finish());
        address=new TextView(this);address.setSingleLine(true);address.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);root.addView(address);
        if(!compose&&hasDraft()){
            LinearLayout draft=new LinearLayout(this);root.addView(draft);
            button(draft,"投稿先に戻る",v->web.loadUrl(requested));
            button(draft,"下書きを入力",v->fillDraft(true));
        }
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);root.addView(progress,new LinearLayout.LayoutParams(-1,Math.round(3*getResources().getDisplayMetrics().density)));
        web=new WebView(this);WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setJavaScriptCanOpenWindowsAutomatically(false);settings.setSupportMultipleWindows(false);
        CookieManager.getInstance().setAcceptCookie(true);CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        web.setWebViewClient(new WebViewClient(){
            private boolean navigate(String url,boolean userTap){
                if(allowedPage(url))return false;
                Uri target=Uri.parse(url);
                if(userTap&&"https".equalsIgnoreCase(target.getScheme())&&target.getHost()!=null)openExternal(url);
                else address.setText("Reddit以外への自動移動を停止しました");
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return navigate(url,false);}
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
                return request.isForMainFrame()&&navigate(request.getUrl().toString(),
                        request.hasGesture()&&(android.os.Build.VERSION.SDK_INT<24||!request.isRedirect()));
            }
            @Override public void onPageStarted(WebView view,String url,android.graphics.Bitmap icon){
                if(!allowedPage(url)){view.stopLoading();address.setText("Reddit以外への自動移動を停止しました");return;}
                address.setText(translate?"Google 翻訳　"+RedditProtocol.displayAddress(requested):RedditProtocol.displayAddress(url));
            }
            @Override public void onPageFinished(WebView view,String url){
                CookieManager.getInstance().flush();
                if(hasDraft()&&isDraftPage(url)){
                    view.postDelayed(()->fillDraft(false),800);
                    view.postDelayed(()->fillDraft(false),2200);
                }
            }
            @Override public void onReceivedSslError(WebView view,SslErrorHandler handler,android.net.http.SslError error){handler.cancel();address.setText("証明書エラーのため接続を停止しました");}
            @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){if(request.isForMainFrame())address.setText("ページを取得できませんでした。更新してください。");}
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView view,int value){progress.setProgress(value);progress.setVisibility(value>=100?View.GONE:View.VISIBLE);}
            @Override public boolean onShowFileChooser(WebView view,ValueCallback<Uri[]> callback,FileChooserParams params){
                if(translate||RedditProtocol.webUrl(view.getUrl())==null)return false;
                cancelPicker();picker=callback;
                try{Intent intent=params.createIntent();intent.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(intent,PICK);return true;}
                catch(ActivityNotFoundException error){cancelPicker();return false;}
            }
        });
        root.addView(web,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        if(saved==null||web.restoreState(saved)==null){
            String initial=translate?translatedPage(requested):requested;
            web.loadUrl(initial);
        }
    }

    static String translatedPage(String address){
        Uri source=Uri.parse(address);
        return new Uri.Builder().scheme("https").authority("www-reddit-com.translate.goog")
                .encodedPath(source.getEncodedPath()).appendQueryParameter("_x_tr_sl","auto")
                .appendQueryParameter("_x_tr_tl","ja").appendQueryParameter("_x_tr_hl","ja")
                .build().toString();
    }

    private boolean allowedPage(String url){
        if(RedditProtocol.webUrl(url)!=null)return true;
        if(!translate||url==null)return false;
        Uri uri=Uri.parse(url);
        String host=uri.getHost();
        return "https".equalsIgnoreCase(uri.getScheme())&&uri.getUserInfo()==null&&uri.getPort()==-1
                &&("translate.google.com".equalsIgnoreCase(host)||"www-reddit-com.translate.goog".equalsIgnoreCase(host));
    }

    private boolean hasDraft(){
        return draftTitle!=null&&!draftTitle.isEmpty()||draftBody!=null&&!draftBody.isEmpty();
    }

    private void composeCurrent(){
        if(web==null)return;
        try{
            SiteBoardProtocol.Board target=RedditProtocol.address(web.getUrl());
            RedditIntegration.openComposer(this,target,null,null);
        }catch(java.io.IOException | RuntimeException invalid){
            Toast.makeText(this,"投稿先の板かスレを開いてください",Toast.LENGTH_SHORT).show();
        }
    }

    private void focusReply(){
        if(web==null||!isDraftPage(web.getUrl())){
            Toast.makeText(this,"ログイン後に「投稿先に戻る」を押してください",Toast.LENGTH_SHORT).show();
            return;
        }
        web.evaluateJavascript("""
            (function(){
              const roots=[document];
              const scope='shreddit-comment-composer, shreddit-composer, reddit-composer, [slot=comment-composer]';
              const edit='textarea, [contenteditable=true], [role=textbox]';
              for(let i=0;i<roots.length&&i<30;i++){
                const root=roots[i], composer=root.querySelector(scope);
                const input=composer&&(composer.querySelector(edit)||composer.shadowRoot?.querySelector(edit));
                if(composer){
                  (input||composer).scrollIntoView({block:'center'});
                  if(input)input.focus();
                  return true;
                }
                for(const host of root.querySelectorAll('shreddit-comment-tree,faceplate-textarea-input,shreddit-comment-composer,shreddit-composer'))
                  if(host.shadowRoot)roots.push(host.shadowRoot);
              }
              return false;
            })()
            """,result->{
                if(!"true".equals(result))Toast.makeText(this,"公式ページのコメント欄を開いてください",Toast.LENGTH_SHORT).show();
                if(hasDraft())fillDraft(false);
            });
    }
    private boolean isDraftPage(String url){
        if(url==null||requested==null||RedditProtocol.webUrl(url)==null)return false;
        try{
            Uri current=Uri.parse(url),target=Uri.parse(requested);
            String path=current.getPath(),wanted=target.getPath();
            if(path==null||wanted==null)return false;
            if(wanted.contains("/submit"))return path.equalsIgnoreCase(wanted)||path.equalsIgnoreCase(wanted+"/");
            SiteBoardProtocol.Board a=RedditProtocol.address(requested),b=RedditProtocol.address(url);
            return a.thread!=null&&a.thread.equals(b.thread)&&a.url.equals(b.url);
        }catch(Exception invalid){return false;}
    }
    private void fillDraft(boolean feedback){
        if(web==null||!isDraftPage(web.getUrl())){
            if(feedback)Toast.makeText(this,"投稿先の画面を開いてください",Toast.LENGTH_SHORT).show();
            return;
        }
        String title=org.json.JSONObject.quote(draftTitle==null?"":draftTitle).replace("\u2028","\\u2028").replace("\u2029","\\u2029");
        String body=org.json.JSONObject.quote(draftBody==null?"":draftBody).replace("\u2028","\\u2028").replace("\u2029","\\u2029");
        String script="""
            (function(title,body){
              function put(el,value){
                if(!el||!value)return false;
                const old=el.value===undefined?el.innerText:el.value;
                if(old&&old.trim())return old===value;
                el.focus();
                if(el.isContentEditable){
                  document.execCommand('insertText',false,value);
                  if(!el.innerText)el.textContent=value;
                }else{
                  const proto=el.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
                  Object.getOwnPropertyDescriptor(proto,'value').set.call(el,value);
                }
                el.dispatchEvent(new Event('input',{bubbles:true,composed:true}));
                el.dispatchEvent(new Event('change',{bubbles:true}));return true;
              }
              const submit=location.pathname.includes('/submit');
              function find(selector){
                const roots=[document];
                for(let i=0;i<roots.length&&i<30;i++){
                  const root=roots[i],match=root.querySelector(selector);
                  if(match)return match;
                  for(const host of root.querySelectorAll('faceplate-textarea-input,faceplate-text-input,shreddit-composer,shreddit-composer-input,reddit-composer'))
                    if(host.shadowRoot)roots.push(host.shadowRoot);
                }
                return null;
              }
              const t=submit&&find('input[name=title],textarea[name=title],input[placeholder*=Title i],textarea[placeholder*=Title i]');
              const b=find('textarea[name=body],textarea[placeholder*=comment i],textarea[placeholder*=text i],'
                +'[contenteditable=true][role=textbox],[contenteditable=true][data-lexical-editor=true]');
              return [!title||!submit||put(t,title),!body||put(b,body)];
            })
            """+"("+title+","+body+")";
        web.evaluateJavascript(script,result->{
            if(feedback)Toast.makeText(this,"[true,true]".equals(result)?"下書きを入力しました。内容を確認して投稿してください。":"入力欄が見つからないか、既に入力されています。",Toast.LENGTH_LONG).show();
        });
    }
    private void copyDraft(String value){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Reddit下書き",value));}
    private void saveLink(){
        String value=RedditProtocol.publicLink(web.getUrl());
        if(value==null){Toast.makeText(this,"公開の板・投稿URLを開いてください",Toast.LENGTH_SHORT).show();return;}
        SiteBoardProtocol.Board page;
        try{page=RedditProtocol.needsResolution(value)?null:RedditProtocol.address(value);}catch(java.io.IOException unsupported){page=null;}
        if(page!=null&&page.thread==null){
            try {
                RedditIntegration.registerBoard(this,page);
                SiteBoardProtocol.Board board=page;
                new AlertDialog.Builder(this).setTitle("r/"+board.path+"を保存しました")
                        .setMessage("「保存した板」からいつでも開けます。標準の板タブへ追加するには板一覧を更新してください。")
                        .setPositiveButton("スレ一覧を開く",(d,w)->RedditIntegration.openBoard(this,board))
                        .setNegativeButton("閲覧を続ける",null).show();
            }catch(java.io.IOException error){Toast.makeText(this,"板を保存できませんでした",Toast.LENGTH_SHORT).show();}
            return;
        }
        RedditIntegration.savePost(this,value,web.getTitle());
    }
    private void button(LinearLayout row,String text,View.OnClickListener listener){Button button=new Button(this);button.setText(text);button.setOnClickListener(listener);row.addView(button);}
    private void openExternal(String url){
        Intent view=new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        List<Intent> candidates=new ArrayList<>();for(android.content.pm.ResolveInfo item:getPackageManager().queryIntentActivities(view,0))if(item.activityInfo!=null&&!getPackageName().equals(item.activityInfo.packageName))candidates.add(new Intent(view).setComponent(new ComponentName(item.activityInfo.packageName,item.activityInfo.name)));
        if(candidates.isEmpty())return;Intent chooser=Intent.createChooser(candidates.remove(0),"リンクを開く");if(!candidates.isEmpty())chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS,candidates.toArray(new Intent[0]));try{startActivity(chooser);}catch(ActivityNotFoundException ignored){}
    }
    @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else super.onBackPressed();}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(web!=null)web.saveState(state);}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request!=PICK||picker==null)return;ValueCallback<Uri[]> callback=picker;picker=null;Uri[] values=WebChromeClient.FileChooserParams.parseResult(result,data);if(values!=null)for(Uri uri:values)if(uri==null||!"content".equals(uri.getScheme())){values=null;break;}callback.onReceiveValue(values);}
    private void cancelPicker(){if(picker!=null){picker.onReceiveValue(null);picker=null;}}
    @Override protected void onDestroy(){cancelPicker();if(web!=null){web.stopLoading();web.destroy();web=null;}super.onDestroy();}
}
