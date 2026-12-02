package com.acestep.mobile;

import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import java.util.Locale;
import java.util.concurrent.*;

/** Shared inline player. Waveform analysis never runs on the UI thread. */
final class WavePlayer extends LinearLayout {
    private static final ExecutorService ANALYSIS = Executors.newFixedThreadPool(2);
    private static WavePlayer active;
    private final TextView play, stop, time;
    private final Wave wave;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private File file;
    private MediaPlayer media;
    private int duration, pendingSeek, version;
    private boolean prepared, detached;
    private Future<?> analysis;
    private static final int BINS = 160;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (media == null || !prepared || detached) return;
            try { update(media.getCurrentPosition()); }
            catch (IllegalStateException ignored) { return; }
            handler.postDelayed(this,100);
        }
    };
    WavePlayer(Context context) {
        super(context); setOrientation(VERTICAL);
        setPadding(dp(12),dp(12),dp(12),dp(12));
        setBackground(StudioUi.surface(context,StudioUi.BG,16,true));
        LinearLayout row = new LinearLayout(context); row.setGravity(Gravity.CENTER_VERTICAL);
        play = control("▶", UiText.pick(context,"Воспроизведение / пауза","Play / pause"));
        stop = control("■", UiText.pick(context,"Остановить","Stop"));
        row.addView(play,new LinearLayout.LayoutParams(dp(48),dp(48)));
        wave = new Wave(context);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0,dp(52),1); wp.leftMargin=dp(10); wp.rightMargin=dp(8);
        row.addView(wave,wp); row.addView(stop,new LinearLayout.LayoutParams(dp(44),dp(48)));
        addView(row);
        time = new TextView(context); time.setTextColor(StudioUi.MUTED); time.setTextSize(12);
        time.setPadding(dp(58),dp(4),0,0); addView(time); update(0);
        play.setOnClickListener(v -> toggle());
        stop.setOnClickListener(v -> stopPlayback());
    }
    private int dp(float value) { return StudioUi.dp(getContext(),value); }
    private TextView control(String label, String description) {
        TextView v = new TextView(getContext()); v.setText(label); v.setTextSize(20);
        v.setTextColor(Color.rgb(139,190,255)); v.setGravity(Gravity.CENTER);
        v.setContentDescription(description); v.setBackground(StudioUi.surface(getContext(),StudioUi.PANEL,24,false));
        return v;
    }
    void setFile(File next) {
        if (next != null && next.equals(file)) return;
        release(); file=next; duration=0; pendingSeek=0; wave.peaks=null; wave.invalidate();
        int token=++version;
        if(analysis!=null)analysis.cancel(true);
        play.setEnabled(next!=null && next.isFile()); stop.setEnabled(play.isEnabled());
        update(0);
        if(!play.isEnabled()) return;
        analysis=ANALYSIS.submit(() -> {
            int length=0; float[] peaks=null;
            MediaMetadataRetriever retriever=new MediaMetadataRetriever();
            try {
                retriever.setDataSource(next.getPath());
                length=Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                peaks=analyze(next,length);
            } catch(Exception ignored) {
            } finally { try {retriever.release();}catch(Exception ignored){} }
            final int ms=length; final float[] result=peaks;
            handler.post(() -> {
                if(token!=version || detached)return;
                duration=ms; wave.peaks=result; update(pendingSeek);
            });
        });
    }
    private void toggle() {
        if(file==null)return;
        if(media!=null && !prepared)return;
        if(media!=null) {
            if(media.isPlaying()) { media.pause(); play.setText("▶"); }
            else { claim(); media.start(); play.setText("Ⅱ"); }
            return;
        }
        claim();
        try {
            media=new MediaPlayer(); media.setDataSource(file.getPath());
            media.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            play.setText("…");
            media.setOnPreparedListener(p -> {
                if(p!=media)return;
                prepared=true; duration=p.getDuration(); p.seekTo(pendingSeek); p.start();
                play.setText("Ⅱ"); handler.post(tick);
            });
            media.setOnCompletionListener(p -> { stopPlayback(); });
            media.setOnErrorListener((p,w,e) -> { error(); return true; });
            media.prepareAsync();
        } catch(Exception e) { error(); }
    }
    private void claim() { if(active!=null && active!=this)active.release(); active=this; }
    private void error() {
        release();
        Toast.makeText(getContext(),UiText.pick(getContext(),"Не удалось воспроизвести аудио","Could not play audio"),Toast.LENGTH_LONG).show();
    }
    private void update(int position) {
        wave.progress=duration>0 ? Math.max(0,Math.min(1,(float)position/duration)) : 0; wave.invalidate();
        time.setText(format(position)+" / "+format(duration));
    }
    private static String format(int ms) { int s=Math.max(0,ms)/1000; return String.format(Locale.ROOT,"%d:%02d",s/60,s%60); }
    private void seek(float fraction) {
        pendingSeek=(int)(duration*Math.max(0,Math.min(1,fraction)));
        if(media!=null && prepared)media.seekTo(pendingSeek);
        update(pendingSeek);
    }
    private void stopPlayback() { release(); pendingSeek=0; update(0); }
    void release() {
        handler.removeCallbacks(tick);
        if(media!=null){media.release();media=null;}
        prepared=false; if(active==this)active=null;
        if(play!=null)play.setText("▶");
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();detached=false;}
    @Override protected void onDetachedFromWindow(){
        detached=true; release(); ++version; if(analysis!=null)analysis.cancel(true); super.onDetachedFromWindow();
    }
    private final class Wave extends View {
        float[] peaks; float progress; final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Wave(Context c){super(c);setContentDescription(UiText.pick(c,"Позиция воспроизведения","Playback position"));setFocusable(true);}
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int count=Math.min(BINS,Math.max(1,getWidth()/dp(4)));
            float step=(float)getWidth()/count, center=getHeight()/2f;
            paint.setStrokeWidth(Math.max(dp(1),step*.45f)); paint.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<count;i++){
                float level=peaks==null ? .04f : peaks[Math.min(BINS-1,i*BINS/count)];
                float height=Math.max(dp(2),level*(getHeight()*.44f));
                paint.setColor((float)i/count<=progress ? Color.rgb(127,188,255) : Color.rgb(69,83,110));
                float x=(i+.5f)*step;canvas.drawLine(x,center-height,x,center+height,paint);
            }
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if(duration<=0)return false;
            if(e.getAction()==MotionEvent.ACTION_DOWN || e.getAction()==MotionEvent.ACTION_MOVE){
                getParent().requestDisallowInterceptTouchEvent(true); seek(e.getX()/Math.max(1,getWidth()));return true;
            }
            if(e.getAction()==MotionEvent.ACTION_UP){seek(e.getX()/Math.max(1,getWidth()));performClick();getParent().requestDisallowInterceptTouchEvent(false);return true;}
            if(e.getAction()==MotionEvent.ACTION_CANCEL){getParent().requestDisallowInterceptTouchEvent(false);return true;}
            return super.onTouchEvent(e);
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
    private static float[] analyze(File file,int duration) throws Exception {
        float[] peaks=new float[BINS];
        if(file.getName().toLowerCase(Locale.ROOT).endsWith(".wav")) {
            try(RandomAccessFile in=new RandomAccessFile(file,"r")){
                byte[] header=new byte[12]; in.readFully(header);
                if(!new String(header,0,4,"US-ASCII").equals("RIFF"))return null;
                int kind=0,bits=0,align=0;long start=0,size=0;
                while(in.getFilePointer()+8<=in.length()){
                    byte[] chunk=new byte[8];in.readFully(chunk);
                    String tag=new String(chunk,0,4,"US-ASCII");
                    long length=Integer.toUnsignedLong(ByteBuffer.wrap(chunk,4,4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                    long pos=in.getFilePointer();
                    if(length>in.length()-pos)break;
                    if(tag.equals("fmt ") && length>=16){
                        byte[] fmt=new byte[(int)Math.min(length,40)];in.readFully(fmt);
                        ByteBuffer b=ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN);
                        kind=Short.toUnsignedInt(b.getShort(0));align=Short.toUnsignedInt(b.getShort(12));bits=Short.toUnsignedInt(b.getShort(14));
                        if(kind==65534 && fmt.length>=40)kind=Short.toUnsignedInt(b.getShort(24));
                    }else if(tag.equals("data")){start=pos;size=length;}
                    in.seek(pos+length+(length&1));
                }
                if(start==0||size==0||align<=0 || !(kind==1||kind==3)||!(bits==16||bits==24||bits==32))return null;
                // Sample evenly through each bin; bounded work even for ten-minute files.
                byte[] block=new byte[8192];int width=bits/8;
                for(int bin=0;bin<BINS;bin++){
                    if(Thread.currentThread().isInterrupted())return null;
                    long first=(size*bin/BINS)/align*align, end=(size*(bin+1)/BINS)/align*align;
                    for(int sample=0;sample<4;sample++){
                        long at=first+((end-first)*sample/4)/align*align;
                        int n=(int)Math.min(block.length,end-at);n-=n%align;if(n<=0)continue;
                        in.seek(start+at);in.readFully(block,0,n);
                        ByteBuffer b=ByteBuffer.wrap(block,0,n).order(ByteOrder.LITTLE_ENDIAN);
                        while(b.remaining()>=width){
                            float v;
                            if(kind==3&&bits==32)v=b.getFloat();
                            else if(bits==16)v=b.getShort()/32768f;
                            else if(bits==32)v=b.getInt()/2147483648f;
                            else {int x=(b.get()&255)|((b.get()&255)<<8)|(b.get()<<16);v=x/8388608f;}
                            if(Float.isFinite(v))peaks[bin]=Math.max(peaks[bin],Math.abs(v));
                        }
                    }
                }
            }
        } else {
            MediaExtractor extractor=new MediaExtractor(); MediaCodec codec=null;
            try {
                extractor.setDataSource(file.getPath());MediaFormat format=null;
                for(int i=0;i<extractor.getTrackCount();i++){
                    MediaFormat f=extractor.getTrackFormat(i);
                    if(f.getString(MediaFormat.KEY_MIME).startsWith("audio/")){format=f;extractor.selectTrack(i);break;}
                }
                if(format==null)return null;
                codec=MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
                codec.configure(format,null,null,0);codec.start();
                boolean inputDone=false,done=false;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                int encoding=AudioFormat.ENCODING_PCM_16BIT;
                int rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE),channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                while(!done && !Thread.currentThread().isInterrupted()){
                    if(!inputDone){int index=codec.dequeueInputBuffer(10000);if(index>=0){
                        ByteBuffer b=codec.getInputBuffer(index);int n=extractor.readSampleData(b,0);
                        if(n<0){codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true;}
                        else{codec.queueInputBuffer(index,0,n,extractor.getSampleTime(),0);extractor.advance();}
                    }}
                    int index=codec.dequeueOutputBuffer(info,10000);
                    if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                        MediaFormat f=codec.getOutputFormat();
                        if(f.containsKey(MediaFormat.KEY_PCM_ENCODING))encoding=f.getInteger(MediaFormat.KEY_PCM_ENCODING);
                        rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    } else if(index>=0){
                        ByteBuffer b=codec.getOutputBuffer(index).order(ByteOrder.LITTLE_ENDIAN);
                        b.position(info.offset);b.limit(info.offset+info.size);
                        int width=encoding==AudioFormat.ENCODING_PCM_FLOAT?4:2;long sample=0;
                        while(b.remaining()>=width){
                            float v=width==4?b.getFloat():b.getShort()/32768f;
                            long us=info.presentationTimeUs+sample++*1000000L/(Math.max(1,rate)*Math.max(1,channels));
                            int bin=(int)Math.min(BINS-1,Math.max(0,us*BINS/Math.max(1,duration*1000L)));
                            if(Float.isFinite(v))peaks[bin]=Math.max(peaks[bin],Math.abs(v));
                        }
                        done=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;codec.releaseOutputBuffer(index,false);
                    }
                }
            } finally {if(codec!=null)codec.release();extractor.release();}
        }
        float max=0;for(float p:peaks)max=Math.max(max,p);
        if(max>0)for(int i=0;i<peaks.length;i++)peaks[i]=(float)Math.sqrt(peaks[i]/max);
        return peaks;
    }
}
