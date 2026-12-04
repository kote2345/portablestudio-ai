package com.acestep.mobile;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;

/** One console appearance and scroll policy for model families. */
final class EngineConsole extends ScrollView {
    static String readTail(java.io.File file) {
        if(file==null)return "";
        try(java.io.RandomAccessFile input=new java.io.RandomAccessFile(file,"r")){
            input.seek(Math.max(0,input.length()-12000));
            byte[] data=new byte[(int)(input.length()-input.getFilePointer())];input.readFully(data);
            return new String(data,java.nio.charset.StandardCharsets.UTF_8);
        }catch(java.io.IOException ignored){return "";}
    }
    final TextView text;
    private boolean touching;
    private final Consumer<Boolean> touchChanged;
    EngineConsole(Context context,Consumer<Boolean> touchChanged){
        super(context);this.touchChanged=touchChanged;
        setFillViewport(true);setFocusable(false);
        setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        setBackground(StudioUi.surface(context,Color.rgb(13,13,22),12,false));
        text=new TextView(context);text.setTextColor(StudioUi.PAGE_MUTED);text.setTextSize(11);
        text.setTypeface(Typeface.MONOSPACE);
        int padding=StudioUi.dp(context,12);text.setPadding(padding,padding,padding,padding);
        addView(text);
    }
    void update(String log){
        if(touching || log==null || log.contentEquals(text.getText()))return;
        boolean bottom=getScrollY()+getHeight()>=text.getHeight()-StudioUi.dp(getContext(),32);
        text.setText(log);
        if(bottom)post(()->fullScroll(View.FOCUS_DOWN));
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            touching=true;touchChanged.accept(true);getParent().requestDisallowInterceptTouchEvent(true);
        }else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){
            boolean handled=super.dispatchTouchEvent(event);
            touching=false;touchChanged.accept(false);getParent().requestDisallowInterceptTouchEvent(false);
            return handled;
        }
        return super.dispatchTouchEvent(event);
    }
}
