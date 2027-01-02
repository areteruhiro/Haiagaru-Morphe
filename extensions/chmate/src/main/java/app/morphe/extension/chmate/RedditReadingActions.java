package app.morphe.extension.chmate;

import android.app.Activity;
import android.net.Uri;
import android.view.View;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.URLSpan;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

/** Makes Reddit translation controls use the native response-link touch route. */
final class RedditReadingActions {
    private static final ThreadLocal<Boolean> WRITING = new ThreadLocal<>();

    static void onBound(Object object) {
        if (!(object instanceof TextView) || object instanceof EditText || Boolean.TRUE.equals(WRITING.get())) return;
        TextView view=(TextView)object;
        CharSequence source=view.getText();
        if (source==null || source.length()==0) return;
        Spanned spans=source instanceof Spanned?(Spanned)source:null;
        URLSpan[] links=spans==null?new URLSpan[0]:spans.getSpans(0,source.length(),URLSpan.class);
        SpannableStringBuilder result=null;
        for (URLSpan link:links) {
            if (link instanceof ActionLink || !isActionUrl(link.getURL())) continue;
            if (result==null) result=new SpannableStringBuilder(source);
            int start=spans.getSpanStart(link),end=spans.getSpanEnd(link),flags=spans.getSpanFlags(link);
            result.removeSpan(link);
            result.setSpan(new ActionLink(link.getURL()),start,end,flags);
        }
        String text=source.toString();
        int translateStart=labelStart(text,"翻訳","原文を開く");
        int originalStart=translateStart<0?-1:text.indexOf("原文を開く",translateStart+2);
        Spanned current=result==null?spans:result;
        boolean addTranslate=translateStart>=0&&!hasActionLink(current,translateStart,translateStart+2);
        boolean addOriginal=originalStart>=0&&!hasActionLink(current,originalStart,originalStart+5);
        if(addTranslate||addOriginal) {
            String thread=currentThreadUrl(view);
            if(thread!=null) {
                if(result==null)result=new SpannableStringBuilder(source);
                if(addTranslate)result.setSpan(new ActionLink(actionUrl(thread,"translate")),translateStart,translateStart+2,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if(addOriginal)result.setSpan(new ActionLink(actionUrl(thread,"original")),originalStart,originalStart+5,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (result==null) return;
        WRITING.set(true);
        try { view.setText(result,TextView.BufferType.SPANNABLE); }
        finally { WRITING.remove(); }
        view.setLinksClickable(true);
        if(view.getMovementMethod()==null)
            view.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    }

    private static int labelStart(String text,String first,String second) {
        int start=text.indexOf(first);
        if(start<0||start>2)return -1;
        int next=text.indexOf(second,start+first.length());
        return next>=0&&next-start<=16?start:-1;
    }

    private static boolean hasActionLink(Spanned spans,int start,int end) {
        if(spans==null)return false;
        for(ActionLink link:spans.getSpans(start,end,ActionLink.class))
            if(spans.getSpanStart(link)<end&&spans.getSpanEnd(link)>start)return true;
        return false;
    }

    private static String currentThreadUrl(TextView view) {
        Activity activity=NativeToolTabs.activity(view.getContext());
        if(activity==null)return null;
        String address=activity.getIntent()==null?null:activity.getIntent().getDataString();
        if(address==null)return null;
        String url=RedditProtocol.webUrl(address);
        if(url==null) {
            try { url=RedditProtocol.webUrl(SiteBoardGateway.get(activity).originalUrl(address)); }
            catch(RuntimeException unavailable) { return null; }
        }
        if(url==null)return null;
        try {
            SiteBoardProtocol.Board board=RedditProtocol.address(url);
            return board.thread==null?null:board.threadUrl(board.thread);
        } catch(java.io.IOException|RuntimeException invalid) { return null; }
    }

    private static String actionUrl(String thread,String action) {
        return Uri.parse(thread).buildUpon().appendQueryParameter("haiagaru_view",action).build().toString();
    }

    static ActionLink hitLabel(TextView view,CharSequence source,int offset) {
        String text=source.toString();
        int translateStart=labelStart(text,"翻訳","原文を開く");
        if(translateStart<0)return null;
        int originalStart=text.indexOf("原文を開く",translateStart+2);
        String action=offset>=translateStart&&offset<translateStart+2?"translate":
                originalStart>=0&&offset>=originalStart&&offset<originalStart+5?"original":null;
        if(action==null)return null;
        String thread=currentThreadUrl(view);
        return thread==null?null:new ActionLink(actionUrl(thread,action));
    }

    static boolean isActionUrl(String address) {
        if (RedditProtocol.webUrl(address) == null) return false;
        try {
            String action = Uri.parse(address).getQueryParameter("haiagaru_view");
            return "translate".equals(action) || "original".equals(action);
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    static final class ActionLink extends XPostPreviewTouch.PostLink {
        ActionLink(String address) { super(address); }

        @Override public void onClick(View view) {
            Activity activity = NativeToolTabs.activity(view.getContext());
            if (activity != null && RedditIntegration.openReadingAction(activity, getURL())) return;
            Toast.makeText(view.getContext(), "Redditの翻訳画面を開けませんでした", Toast.LENGTH_SHORT).show();
        }
    }

    private RedditReadingActions() {}
}
