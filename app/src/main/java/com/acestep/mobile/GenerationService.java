package com.acestep.mobile;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Process-local generation owner. Jobs are never automatically replayed after process death. */
public final class GenerationService extends Service {
    private static final Object LOCK=new Object();
    private static final String CHANNEL="generation";
    private static final int ID=1702;
    private static Runnable pending;
    static volatile boolean active, yue, cancelled;
    static volatile boolean minimax;
    static volatile boolean heartmula;
    static volatile java.io.File nativeLogFile;
    static volatile String status="", log="";
    static volatile int percent=-1;
    static volatile long started, elapsed;
    static volatile String failure;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wake;
    private static final Pattern STEPS=Pattern.compile("\\[(?:DiT|NAR|AR)\\] (?:Step|Frame) (\\d+)/(\\d+)");

    static void submit(Context context,boolean family,Runnable job) {
        synchronized(LOCK) {
            if(active)throw new IllegalStateException("Generation already running");
            active=true;yue=family;cancelled=false;percent=-1;log="";failure=null;
            nativeLogFile=null;
            status=UiText.pick(context,"Подготовка","Preparing");
            started=SystemClock.elapsedRealtime();elapsed=0;pending=job;
            try { context.startForegroundService(new Intent(context,GenerationService.class)); }
            catch(RuntimeException e){active=false;pending=null;throw e;}
        }
    }
    static void cancelJob() {
        if(!active)return;
        cancelled=true;
        if(heartmula)HeartMuLaEngine.cancel();else if(minimax)MiniMaxEngine.cancel();else if(yue)YueEngine.cancel();else Engine.cancel();
    }
    private Notification notification(boolean running) {
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b=new Notification.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle((heartmula?"HeartMuLa":minimax?"MiniMax Music 3":yue?"YuE2":"ACE-Step")+" · "+status)
            .setContentText(String.format(java.util.Locale.ROOT,"%d:%02d · %s",elapsed/60,elapsed%60,
                percent<0?UiText.pick(this,"Выполняется","Working"):percent+"%"))
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(running);
        if(running) {
            b.setProgress(100,Math.max(0,percent),percent<0);
            PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,GenerationService.class)
                .setAction("cancel"),PendingIntent.FLAG_IMMUTABLE);
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel,UiText.pick(this,"Остановить","Stop"),stop);
        }
        return b.build();
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(!active)return;
            elapsed=(SystemClock.elapsedRealtime()-started)/1000;
            try {
                log=heartmula?EngineConsole.readTail(nativeLogFile):minimax?"":yue?YueEngine.logTail():Engine.logTail();
                Matcher m=STEPS.matcher(log);int p=-1;
                while(m.find()){
                    int total=Integer.parseInt(m.group(2));
                    if(total>0)p=Math.min(100,Integer.parseInt(m.group(1))*100/total);
                }
                if(log.lastIndexOf("[VAE]")>Math.max(log.lastIndexOf("[DiT] Step"),log.lastIndexOf("[NAR] Step")))p=-1;
                percent=p;
                status=cancelled?UiText.pick(GenerationService.this,"Остановка","Stopping"):
                    p>=0?UiText.pick(GenerationService.this,"Синтез · прогресс этапа","Synthesis · stage progress"):
                    UiText.pick(GenerationService.this,"Генерация","Generating");
                if(!cancelled && p<0){
                    int vae=log.lastIndexOf("[VAE]"), ar=Math.max(log.lastIndexOf("[AR]"),log.lastIndexOf("[LM-Phase"));
                    if(vae>ar && vae>=0)status=UiText.pick(GenerationService.this,"Декодирование аудио","Decoding audio");
                    else if(ar>=0)status=UiText.pick(GenerationService.this,"Языковая модель","Language model");
                    else status=UiText.pick(GenerationService.this,"Подготовка моделей","Preparing models");
                }
            }catch(Throwable ignored){}
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(ID,notification(true));
            handler.postDelayed(this,1000);
        }
    };
    @Override public void onCreate(){
        super.onCreate();
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(
            new NotificationChannel(CHANNEL,UiText.pick(this,"Генерация музыки","Music generation"),NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null && "cancel".equals(intent.getAction())){cancelJob();return START_NOT_STICKY;}
        final Runnable job;
        synchronized(LOCK){job=pending;pending=null;}
        if(job==null){if(!active)stopSelf();return START_NOT_STICKY;}
        startForeground(ID,notification(true));
        wake=((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"PortableStudio:generation");
        wake.acquire();
        handler.post(tick);
        worker.execute(()->{
            try(java.io.RandomAccessFile guard=new java.io.RandomAccessFile(new java.io.File(getFilesDir(),"inference.lock"),"rw");
                java.nio.channels.FileLock held=guard.getChannel().tryLock()){
                if(held==null)throw new IllegalStateException("LeVo generation or model preparation is running");
                job.run();
            }catch(Exception e){failure=e.toString();}
            finally{handler.post(()->{
                elapsed=(SystemClock.elapsedRealtime()-started)/1000;
                active=false;handler.removeCallbacks(tick);
                status=UiText.pick(this,cancelled?"Остановлено":failure!=null?"Ошибка генерации":"Генерация завершена",
                    cancelled?"Stopped":failure!=null?"Generation failed":"Generation complete");
                percent=-1;
                if(wake!=null && wake.isHeld())wake.release();
                stopForeground(false);
                ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(ID,notification(false));
                minimax=false;
                heartmula=false;nativeLogFile=null;
                stopSelf();
            });}
        });
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onDestroy(){
        handler.removeCallbacks(tick);
        if(wake!=null && wake.isHeld())wake.release();
        worker.shutdown();super.onDestroy();
    }
}
