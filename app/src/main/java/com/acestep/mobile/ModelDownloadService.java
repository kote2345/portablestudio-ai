package com.acestep.mobile;

import android.app.*;
import android.content.*;
import android.net.wifi.WifiManager;
import android.os.*;
import java.io.File;
import java.util.concurrent.*;

/** One resumable model download, independent of Activity lifetime. */
public final class ModelDownloadService extends Service {
    static final String UPDATE="com.acestep.mobile.DOWNLOAD_UPDATE";
    private static final String CHANNEL="model_downloads";
    private static final int NOTIFICATION=1701;
    private static volatile boolean active;
    private static volatile String currentName="", currentProgress="";
    private static volatile String pairFirst="",pairSecond="";
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private Models.DownloadControl control;
    private volatile Thread worker;
    private volatile boolean cancelling;

    static boolean isActive(){ return active; }
    static boolean isDownloading(String name){
        return active && name!=null && !name.isEmpty() &&
            (name.equals(currentName) || name.equals(pairFirst) || name.equals(pairSecond));
    }
    static void cancel(Context context) {
        context.startService(new Intent(context,ModelDownloadService.class).setAction("cancel"));
    }
    static String name(){ return currentName; }
    static String progress(){ return currentProgress; }
    static boolean isPair(){return active && !pairFirst.isEmpty();}
    static boolean matchesPair(String first,String second){return isPair() && pairFirst.equals(first) && pairSecond.equals(second);}

    static void start(Context context,Models.Item item,boolean yue) {
        start(context,item,yue?"YuE2":"ACE");
    }
    static void start(Context context,Models.Item item,String family) {
        Intent intent=new Intent(context,ModelDownloadService.class)
            .putExtra("name",item.name).putExtra("size",item.size).putExtra("sha",item.sha).putExtra("family",family);
        if(Build.VERSION.SDK_INT>=26)context.startForegroundService(intent);else context.startService(intent);
    }
    static void startPair(Context context,Models.Item first,Models.Item second) {
        Intent intent=new Intent(context,ModelDownloadService.class)
            .putExtra("name",first.name).putExtra("size",first.size).putExtra("sha",first.sha)
            .putExtra("family","YuE2").putExtra("name2",second.name)
            .putExtra("size2",second.size).putExtra("sha2",second.sha);
        context.startForegroundService(intent);
    }
    @Override public void onCreate(){
        super.onCreate();
        NotificationManager manager=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,UiText.pick(this,"Загрузка моделей","Model downloads"),NotificationManager.IMPORTANCE_LOW));
    }
    private Notification notification(String name,String progress,boolean ongoing) {
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(name).setContentText(progress).setContentIntent(tap).setOnlyAlertOnce(true).setOngoing(ongoing);
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(\\d{1,3})%").matcher(progress);
        if(ongoing){if(m.find())b.setProgress(100,Math.min(100,Integer.parseInt(m.group(1))),false);else b.setProgress(0,0,true);}
        if(ongoing && !cancelling){
            PendingIntent cancel=PendingIntent.getService(this,1,
                new Intent(this,ModelDownloadService.class).setAction("cancel"),
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            b.addAction(android.R.drawable.ic_menu_close_clear_cancel,
                UiText.pick(this,"Отменить загрузку","Cancel download"),cancel);
        }
        return b.build();
    }
    private void report(String status,boolean done,String error) {
        report(status,done,error,false);
    }
    private void report(String status,boolean done,String error,boolean cancelled) {
        status=UiText.translate(this,status);
        currentProgress=status;
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(NOTIFICATION,notification(currentName,status,!done));
        Intent update=new Intent(UPDATE).setPackage(getPackageName()).putExtra("name",currentName)
            .putExtra("progress",status).putExtra("done",done).putExtra("error",error)
            .putExtra("cancelled",cancelled);
        sendBroadcast(update);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null){stopSelf(startId);return START_NOT_STICKY;}
        if("cancel".equals(intent.getAction())){
            if(active && control!=null){
                cancelling=true;control.cancel();
                Thread running=worker;if(running!=null)running.interrupt();
                report(UiText.pick(this,"Отмена загрузки…","Cancelling download…"),false,null);
            }else stopSelf(startId);
            return START_NOT_STICKY;
        }
        String name=intent.getStringExtra("name"),sha=intent.getStringExtra("sha");
        long size=intent.getLongExtra("size",0);String family=intent.getStringExtra("family");
        String name2=intent.getStringExtra("name2"),sha2=intent.getStringExtra("sha2");
        long size2=intent.getLongExtra("size2",0);
        if(family==null)family=intent.getBooleanExtra("yue",false)?"YuE2":"ACE";
        final String selectedFamily=family;
        if(name==null || name.contains("/") || name.contains("\\") || sha==null || !sha.matches("[0-9a-f]{64}") || size<=0){
            stopSelf(startId);return START_NOT_STICKY;
        }
        if(name2!=null && (name2.contains("/") || name2.contains("\\") || sha2==null ||
            !sha2.matches("[0-9a-f]{64}") || size2<=0)) {
            stopSelf(startId);return START_NOT_STICKY;
        }
        if(active)return START_REDELIVER_INTENT;
        active=true;pairFirst=name2==null?"":name;pairSecond=name2==null?"":name2;
        cancelling=false;
        final Models.DownloadControl download=new Models.DownloadControl();
        control=download;
        currentName=name;currentProgress=UiText.pick(this,"Подготовка…","Preparing…");
        startForeground(NOTIFICATION,notification(name,currentProgress,true));
        report(currentProgress,false,null);
        PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
        wake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"PortableStudio:model-download");wake.acquire(6*60*60*1000L);
        WifiManager wm=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
        if(wm!=null)try{wifi=wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,"PortableStudio:model-download");wifi.acquire();}
        catch(RuntimeException ignored){wifi=null;}
        executor.execute(()->{
            worker=Thread.currentThread();
            String error=null;
            boolean cancelled=false;
            try {
                File dir=new File(StoragePaths.root(),"models");
                if(!dir.isDirectory()&&!dir.mkdirs())throw new java.io.IOException("Cannot create models directory");
                Models.Item[] items=name2==null?new Models.Item[]{new Models.Item(name,size,sha)}:
                    new Models.Item[]{new Models.Item(name,size,sha),new Models.Item(name2,size2,sha2)};
                for(int i=0;i<items.length;i++){
                    download.check();
                    Models.Item item=items[i];currentName=item.name;
                    final int index=i;
                    for(int attempt=0;;attempt++){
                        download.check();
                        try {
                            Models.download(dir,new Models.Item[]{item},s->report(
                                items.length==1?s:("["+(index+1)+"/"+items.length+"] "+s),false,null),selectedFamily,download);
                            break;
                        } catch(java.io.IOException e) {
                            download.check();
                            if(attempt>=3)throw e;
                            report(UiText.pick(this,"Соединение прервано. Повтор…","Connection interrupted. Retrying…"),false,null);
                            Thread.sleep((attempt+1)*3000L);
                        }
                    }
                }
            }catch(Exception e){
                cancelled=cancelling || e instanceof CancellationException || e instanceof InterruptedException;
                if(!cancelled)error=UiText.translate(this,e.toString());
            }
            finally {
                if((cancelled || cancelling) && !download.discardPartial())
                    error=UiText.pick(this,"Не удалось удалить неполный файл модели","Could not delete the incomplete model file");
                if(wifi!=null && wifi.isHeld())wifi.release();
                if(wake!=null && wake.isHeld())wake.release();
            }
            worker=null;Thread.interrupted();
            String result=cancelled?UiText.pick(this,"Загрузка отменена","Download cancelled")+
                (error==null?"":": "+error):
                error==null?UiText.pick(this,"Загрузка завершена","Download complete"):
                UiText.pick(this,"Ошибка загрузки: ","Download failed: ")+error;
            final String finalError=error;final boolean wasCancelled=cancelled;
            new Handler(Looper.getMainLooper()).post(()->{
                active=false;pairFirst="";pairSecond="";
                report(result,true,finalError,wasCancelled);
                stopForeground(false);stopSelf();
            });
        });
        return START_REDELIVER_INTENT;
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onDestroy(){if(control!=null)control.cancel();Thread running=worker;if(running!=null)running.interrupt();executor.shutdown();super.onDestroy();}
}
