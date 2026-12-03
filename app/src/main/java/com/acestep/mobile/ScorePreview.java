package com.acestep.mobile;

import android.app.Activity;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** Offline SVG music notation; no network, file picker, or JavaScript bridge. */
final class ScorePreview {
    private ScorePreview() {}
    static void show(Activity host,String abc) {
        show(host,abc,null);
    }
    static void show(Activity host,String abc,java.util.function.Consumer<String> apply) {
        LinearLayout panel=new LinearLayout(host);panel.setOrientation(LinearLayout.VERTICAL);
        TextView hint=new TextView(host);
        hint.setText(UiText.pick(host,"Ноты можно масштабировать жестом.",
            "Pinch to zoom the score."));
        hint.setTextColor(StudioUi.MUTED);hint.setTextSize(13);
        hint.setPadding(0,0,0,StudioUi.dp(host,12));panel.addView(hint);
        WebView web=new WebView(host);
        web.setBackgroundColor(StudioUi.BG);
        web.setOnTouchListener((view,event)->{
            int action=event.getActionMasked();
            if(action==android.view.MotionEvent.ACTION_DOWN || action==android.view.MotionEvent.ACTION_MOVE)
                view.getParent().requestDisallowInterceptTouchEvent(true);
            else if(action==android.view.MotionEvent.ACTION_UP || action==android.view.MotionEvent.ACTION_CANCEL)
                view.getParent().requestDisallowInterceptTouchEvent(false);
            return false;
        });
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setBlockNetworkLoads(true);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,String url){return true;}
        });
        panel.addView(web,new LinearLayout.LayoutParams(-1,StudioUi.dp(host,300)));
        android.widget.EditText editor=new android.widget.EditText(host);
        editor.setText(abc);editor.setTextSize(14);
        editor.setTextColor(StudioUi.PAGE_TEXT);editor.setHintTextColor(StudioUi.MUTED);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setGravity(android.view.Gravity.TOP);
        editor.setVerticalScrollBarEnabled(true);
        editor.setOverScrollMode(android.view.View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        editor.setOnTouchListener((view,event)->{
            int action=event.getActionMasked();
            if(action==android.view.MotionEvent.ACTION_DOWN || action==android.view.MotionEvent.ACTION_MOVE)
                view.getParent().requestDisallowInterceptTouchEvent(true);
            else if(action==android.view.MotionEvent.ACTION_UP || action==android.view.MotionEvent.ACTION_CANCEL)
                view.getParent().requestDisallowInterceptTouchEvent(false);
            return false;
        });
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE |
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setPadding(StudioUi.dp(host,14),StudioUi.dp(host,12),StudioUi.dp(host,14),StudioUi.dp(host,12));
        editor.setBackground(StudioUi.surface(host,StudioUi.BG,14,true));
        TextView title=new TextView(host);
        title.setText(UiText.pick(host,"Редактор ABC · предпросмотр обновляется автоматически",
            "ABC editor · preview updates automatically"));
        title.setTextSize(12);title.setTextColor(StudioUi.MUTED);
        title.setPadding(0,StudioUi.dp(host,16),0,StudioUi.dp(host,8));panel.addView(title);
        panel.addView(editor,new LinearLayout.LayoutParams(-1,StudioUi.dp(host,180)));
        String script;
        try(java.io.InputStream in=host.getAssets().open("abcjs-basic-min.js");
            java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
            byte[] data=new byte[8192];int n;
            while((n=in.read(data))!=-1)out.write(data,0,n);
            script=out.toString("UTF-8");
        }catch(Exception e){
            web.destroy();
            new android.app.AlertDialog.Builder(host).setMessage(UiText.pick(host,
                "Не удалось открыть нотный просмотр.","Could not open score preview."))
                .setPositiveButton(android.R.string.ok,null).show();return;
        }
        String score=JSONObject.quote(abc).replace("<","\\u003c").replace("\u2028","\\u2028").replace("\u2029","\\u2029");
        String error=JSONObject.quote(UiText.pick(host,"Партитура не распознана как ABC.",
            "The score could not be rendered as ABC."));
        web.loadDataWithBaseURL("https://score.invalid/",
            "<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'>"+
            "<style>body{margin:0;padding:16px;background:#12121a;color:#eee}"+
            "#score{background:#faf8f2;color:#242330;border-radius:14px;padding:12px;overflow:auto}"+
            "svg{fill:currentColor}#error{font:14px sans-serif;color:#ffb4b4;margin-top:10px}</style>"+
            "<div id='score'></div><div id='error'></div><script>"+script+"</script><script>"+
            "function renderScore(abc){document.getElementById('error').textContent='';try{"+
            "var result=ABCJS.renderAbc('score',abc,{responsive:'resize',staffwidth:600,paddingtop:12,paddingbottom:12});"+
            "if(!result.length)document.getElementById('error').textContent="+error+";}"+
            "catch(e){document.getElementById('error').textContent="+error+";}}renderScore("+score+");</script>",
            "text/html","UTF-8",null);
        android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable refresh=()->web.evaluateJavascript("renderScore("+
            JSONObject.quote(editor.getText().toString())+");",null);
        editor.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                handler.removeCallbacks(refresh);handler.postDelayed(refresh,350);
            }
            public void afterTextChanged(android.text.Editable text){}
        });
        TextView save=new TextView(host);
        save.setText(UiText.pick(host,apply==null?"Копировать ABC":"Применить изменения",
            apply==null?"Copy ABC":"Apply changes"));
        save.setTextSize(15);save.setTextColor(android.graphics.Color.WHITE);
        save.setGravity(android.view.Gravity.CENTER);
        save.setPadding(16,StudioUi.dp(host,15),16,StudioUi.dp(host,15));
        save.setBackground(StudioUi.surface(host,StudioUi.ACCENT,14,false));
        android.app.Dialog dialog=StudioUi.showPanel(host,
            UiText.pick(host,"Нотная партитура","Music score"),panel,save);
        save.setOnClickListener(v->{
            String value=editor.getText().toString();
            if(apply!=null){apply.accept(value);dialog.dismiss();}
            else {
                ((android.content.ClipboardManager)host.getSystemService(android.content.Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(android.content.ClipData.newPlainText("ABC",value));
                android.widget.Toast.makeText(host,UiText.pick(host,"Скопировано","Copied"),android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        dialog.setOnDismissListener(d->{handler.removeCallbacks(refresh);web.stopLoading();web.destroy();});
    }
}
