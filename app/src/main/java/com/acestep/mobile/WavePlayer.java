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

/** Shared player for saved files and growing previews. Audio analysis stays off the UI thread. */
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
    private GrowingPcmAudio growing;
    private File previewFile, finalFile;
    private boolean previewFinished;
    private long readyFrames, previewPosition, previewTotal;
    private final AudioManager audioManager;
    private AudioFocusRequest focus;
    private java.util.function.BiConsumer<Integer,Integer> rangeListener;
    private float rangeStart, rangeEnd=1;
    private boolean draggingStart;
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
        audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        setPadding(dp(12),dp(12),dp(12),dp(12));
        setBackground(StudioUi.surface(context,StudioUi.BG,16,true));
        LinearLayout row = new LinearLayout(context); row.setGravity(Gravity.CENTER_VERTICAL);
        play = control("▶\n"+UiText.pick(context,"Слушать","Play"),
            UiText.pick(context,"Воспроизведение / пауза","Play / pause"), StudioUi.ACCENT);
        stop = control("■\n"+UiText.pick(context,"Стоп","Stop"),
            UiText.pick(context,"Остановить","Stop"), StudioUi.MUTED);
        row.addView(play,new LinearLayout.LayoutParams(dp(64),dp(52)));
        wave = new Wave(context);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0,dp(52),1);
        row.addView(wave,wp); row.addView(stop,new LinearLayout.LayoutParams(dp(56),dp(52)));
        addView(row);
        time = new TextView(context); time.setTextColor(StudioUi.MUTED); time.setTextSize(12);
        addView(time); update(0);
        play.setOnClickListener(v -> toggle());
        stop.setOnClickListener(v -> stopPlayback());
    }
    private int dp(float value) { return StudioUi.dp(getContext(),value); }
    private TextView control(String label, String description, int color) {
        TextView v = new TextView(getContext()); v.setText(label); v.setTextSize(13);
        v.setTextColor(color); v.setGravity(Gravity.CENTER);
        v.setContentDescription(description);
        return v;
    }
    private void showPlaying(boolean playing) {
        play.setText((playing ? "Ⅱ\n" : "▶\n") +
            UiText.pick(getContext(),playing ? "Пауза" : "Слушать",playing ? "Pause" : "Play"));
    }
    void setFile(File next) {
        if (next != null && next.equals(file)) return;
        release(); growing=null; previewFile=null; finalFile=null;
        file=next; duration=0; pendingSeek=0; wave.peaks=null; wave.ready=1; wave.invalidate();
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
                duration=ms; wave.peaks=result; update(pendingSeek); notifyRange();
            });
        });
    }
    void setGrowingFile(File source, int seconds) {
        release();
        if (analysis != null) analysis.cancel(true);
        file = null; previewFile = source; finalFile = null; previewFinished = false;
        readyFrames = previewPosition = 0;
        previewTotal = Math.max(1L, seconds * (long) GrowingPcmAudio.RATE);
        duration = seconds * 1000; pendingSeek = 0;
        wave.peaks = null; wave.ready = 0;
        play.setEnabled(true); stop.setEnabled(true);
        startGrowing();
        update(0);
    }
    private void startGrowing() {
        final int token = ++version;
        growing = new GrowingPcmAudio(previewFile, Math.max(1, duration / 1000), BINS, handler,
            new GrowingPcmAudio.Listener() {
                @Override public void update(float[] peaks, long total, long ready, long at) {
                    if (token != version || detached) return;
                    previewTotal = total; readyFrames = ready; previewPosition = at;
                    duration = (int) (total * 1000 / GrowingPcmAudio.RATE);
                    wave.peaks = peaks; wave.ready = Math.min(1, ready / (float) total);
                    WavePlayer.this.update((int) (at * 1000 / GrowingPcmAudio.RATE));
                    if (ready > 0 && at >= ready && (previewFinished || ready >= total))
                        pausePlayback();
                }
                @Override public void failed() {
                    if (token != version || detached) return;
                    pausePlayback();
                    time.setText(UiText.pick(getContext(), "Предпрослушивание недоступно", "Preview unavailable"));
                }
            });
        if (previewFinished) growing.finish();
    }
    void finishPreview(boolean success) {
        previewFinished = true;
        if (growing != null) growing.finish();
        if (!success) release();
    }
    void setFinalFile(File result) {
        if (growing == null || finalFile != null) return;
        finalFile = result;
        if (!growing.isPlaying()) useFinalFile();
    }
    private void useFinalFile() {
        if (finalFile == null) return;
        File result = finalFile;
        int at = previewPosition >= readyFrames ? 0 :
            (int) (previewPosition * 1000 / GrowingPcmAudio.RATE);
        setFile(result);
        setPosition(at);
    }
    private void toggle() {
        if (growing != null) {
            if (growing.isPlaying()) pausePlayback();
            else if (claim()) {
                if (previewPosition >= readyFrames && (previewFinished || readyFrames >= previewTotal))
                    growing.seek(0);
                growing.play(); showPlaying(true);
            }
            return;
        }
        if(file==null)return;
        if(media!=null && !prepared)return;
        if(media!=null) {
            if(media.isPlaying()) pausePlayback();
            else if (claim()) { media.start(); showPlaying(true); handler.post(tick); }
            return;
        }
        if (!claim()) return;
        try {
            media=new MediaPlayer(); media.setDataSource(file.getPath());
            media.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            play.setText("…\n"+UiText.pick(getContext(),"Загрузка","Loading"));
            media.setOnPreparedListener(p -> {
                if(p!=media)return;
                prepared=true; duration=p.getDuration(); notifyRange(); p.seekTo(pendingSeek);
                if (active == this) { p.start(); showPlaying(true); handler.post(tick); }
            });
            media.setOnCompletionListener(p -> { stopPlayback(); });
            media.setOnErrorListener((p,w,e) -> { error(); return true; });
            media.prepareAsync();
        } catch(Exception e) { error(); }
    }
    private boolean claim() {
        if (active == this) return true;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(change -> { if (change < 0) pausePlayback(); }).build();
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focus = null; return false;
        }
        if (active != null && active != this) active.pausePlayback();
        active = this;
        return true;
    }
    private void abandonFocus() {
        if (active == this) active = null;
        if (focus != null) { audioManager.abandonAudioFocusRequest(focus); focus = null; }
    }
    private void pausePlayback() {
        handler.removeCallbacks(tick);
        if (media != null && prepared) {
            try { media.pause(); pendingSeek = media.getCurrentPosition(); } catch (IllegalStateException ignored) {}
        }
        if (growing != null) growing.pause();
        abandonFocus(); showPlaying(false);
        if (finalFile != null) useFinalFile();
    }
    private void error() {
        release();
        Toast.makeText(getContext(),UiText.pick(getContext(),"Не удалось воспроизвести аудио","Could not play audio"),Toast.LENGTH_LONG).show();
    }
    private void update(int position) {
        wave.progress=duration>0 ? Math.max(0,Math.min(1,(float)position/duration)) : 0; wave.invalidate();
        time.setText(format(position)+" / "+format(duration)
            + (growing == null ? "" : " · " + UiText.pick(getContext(),"Готово ","Ready ")
                + format((int) (readyFrames * 1000 / GrowingPcmAudio.RATE))
                + (previewFinished || readyFrames >= previewTotal ? "" :
                    UiText.pick(getContext()," · серое — ещё генерируется"," · gray — still generating"))));
    }
    private static String format(int ms) { int s=Math.max(0,ms)/1000; return String.format(Locale.ROOT,"%d:%02d",s/60,s%60); }
    private void seek(float fraction) {
        if (growing != null) {
            growing.seek(Math.min(readyFrames, (long) (previewTotal * Math.max(0, Math.min(1, fraction)))));
            return;
        }
        pendingSeek=(int)(duration*Math.max(0,Math.min(1,fraction)));
        if(media!=null && prepared)media.seekTo(pendingSeek);
        update(pendingSeek);
    }
    void setPosition(int milliseconds) {
        pendingSeek = Math.max(0, milliseconds);
        if (media != null && prepared) media.seekTo(pendingSeek);
        update(pendingSeek);
    }
    void setRangeSelection(java.util.function.BiConsumer<Integer,Integer> listener) {
        rangeListener=listener;rangeStart=0;rangeEnd=1;wave.invalidate();
        notifyRange();
    }
    private void notifyRange() {
        if(rangeListener!=null && duration>0)
            rangeListener.accept(Math.round(rangeStart*duration),Math.round(rangeEnd*duration));
    }
    private void stopPlayback() {
        if (growing != null) {
            growing.pause(); growing.seek(0); previewPosition=0;
            abandonFocus(); showPlaying(false);
            if (finalFile != null) useFinalFile(); else update(0);
            return;
        }
        release(); pendingSeek=0; update(0);
    }
    void release() {
        handler.removeCallbacks(tick);
        if(media!=null){media.release();media=null;}
        if (growing != null) growing.close();
        prepared=false; abandonFocus();
        if(play!=null)showPlaying(false);
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();detached=false;
        if (growing != null && growing.isClosed() && !previewFinished) startGrowing();
    }
    @Override protected void onDetachedFromWindow(){
        detached=true; release(); ++version; if(analysis!=null)analysis.cancel(true); super.onDetachedFromWindow();
    }
    private final class Wave extends View {
        float[] peaks; float progress, ready=1; final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Wave(Context c){super(c);setContentDescription(UiText.pick(c,"Позиция воспроизведения","Playback position"));setFocusable(true);}
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int count=Math.min(BINS,Math.max(1,getWidth()/dp(4)));
            float step=(float)getWidth()/count, center=getHeight()/2f;
            if(rangeListener!=null) {
                paint.setColor(Color.argb(65,119,82,220));
                canvas.drawRect(getWidth()*rangeStart,0,getWidth()*rangeEnd,getHeight(),paint);
            }
            if (ready < 1) {
                paint.setColor(Color.rgb(35,38,45));
                canvas.drawRect(getWidth()*ready,0,getWidth(),getHeight(),paint);
            }
            paint.setStrokeWidth(Math.max(dp(1),step*.45f)); paint.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<count;i++){
                boolean available = (float)i/count < ready;
                float level=!available || peaks==null ? .02f : peaks[Math.min(BINS-1,i*BINS/count)];
                float height=Math.max(dp(1),level*(getHeight()*.44f));
                paint.setColor(!available ? Color.rgb(65,65,70) :
                    (float)i/count<=progress ? Color.rgb(127,188,255) : Color.rgb(69,110,155));
                float x=(i+.5f)*step;canvas.drawLine(x,center-height,x,center+height,paint);
            }
            if(rangeListener!=null){
                paint.setColor(StudioUi.ACCENT);paint.setStrokeWidth(dp(2));
                canvas.drawLine(getWidth()*rangeStart,0,getWidth()*rangeStart,getHeight(),paint);
                canvas.drawLine(getWidth()*rangeEnd,0,getWidth()*rangeEnd,getHeight(),paint);
            }
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if(duration<=0)return false;
            if(rangeListener!=null) {
                float x=Math.max(0,Math.min(1,e.getX()/Math.max(1,getWidth())));
                if(e.getAction()==MotionEvent.ACTION_DOWN)
                    draggingStart=Math.abs(x-rangeStart)<=Math.abs(x-rangeEnd);
                if(e.getAction()==MotionEvent.ACTION_DOWN || e.getAction()==MotionEvent.ACTION_MOVE ||
                   e.getAction()==MotionEvent.ACTION_UP){
                    getParent().requestDisallowInterceptTouchEvent(e.getAction()!=MotionEvent.ACTION_UP);
                    if(draggingStart)rangeStart=Math.min(x,rangeEnd);else rangeEnd=Math.max(x,rangeStart);
                    invalidate();notifyRange();
                    if(e.getAction()==MotionEvent.ACTION_UP)performClick();
                    return true;
                }
                if(e.getAction()==MotionEvent.ACTION_CANCEL){getParent().requestDisallowInterceptTouchEvent(false);return true;}
            }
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
