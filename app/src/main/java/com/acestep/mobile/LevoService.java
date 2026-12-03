package com.acestep.mobile;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.concurrent.*;
import org.json.*;

/** Runs only in :levo: its GGML cannot bind symbols from ACE-Step or YuE2. */
public final class LevoService extends Service {
    static volatile boolean active, cancelled;
    static volatile String state="", output="";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wake;
    private boolean generating;
    private long started;
    private File logFile;
    private String console="";
    private long archivedElapsed;
    private void publish(){
        if(logFile!=null && logFile.isFile()){
            try(RandomAccessFile in=new RandomAccessFile(logFile,"r")){
                long length=in.length();in.seek(Math.max(0,length-12000));
                byte[] bytes=new byte[(int)Math.min(12000,length)];in.readFully(bytes);
                console=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
            }catch(IOException ignored){}
        }
        Intent update=new Intent("com.acestep.mobile.LEVO_STATUS").setPackage(getPackageName())
            .putExtra("active",active).putExtra("state",state).putExtra("log",console)
            .putExtra("output",output).putExtra("elapsed",started==0?archivedElapsed:(SystemClock.elapsedRealtime()-started)/1000);
        sendBroadcast(update);
    }
    static final String REV="9d7b5746fdc74fdc80f85295e7b6c783be3703da";
    static File models(){return new File(StoragePaths.root(),"models");}
    static File catalogFile(Context c){return new File(c.getFilesDir(),"levo-catalog.json");}
    static JSONArray catalog() throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL("https://huggingface.co/api/models/ckadirt/LeVo2-GGUF/tree/"+REV+"?recursive=false&expand=false&limit=1000").openConnection();
        c.setConnectTimeout(30000);c.setReadTimeout(60000);
        try {
            if(c.getResponseCode()!=200)throw new IOException("Catalog HTTP "+c.getResponseCode());
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))!=-1){b.write(buf,0,n);if(b.size()>2000000)throw new IOException("Catalog too large");}}
            return new JSONArray(b.toString("UTF-8"));
        }finally{c.disconnect();}
    }
    static JSONObject entry(JSONArray list,String name) throws Exception {
        if(name==null || name.contains("/") || name.contains("\\") || !name.endsWith(".gguf"))
            throw new IOException("Invalid model name");
        for(int i=0;i<list.length();i++){
            JSONObject o=list.getJSONObject(i);
            if(name.equals(o.optString("path")) && o.has("lfs") &&
                o.getJSONObject("lfs").optString("oid").matches("[0-9a-f]{64}"))return o;
        }
        throw new IOException("Model not in pinned catalog: "+name);
    }
    private void verify(File file,JSONObject item) throws Exception {
        if(file.length()!=item.getLong("size"))throw new IOException("Size mismatch: "+file.getName());
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){byte[] b=new byte[1048576];int n;
            while((n=in.read(b))!=-1){if(cancelled)throw new IOException("Cancelled");digest.update(b,0,n);}}
        StringBuilder hex=new StringBuilder();for(byte b:digest.digest())hex.append(String.format("%02x",b&255));
        if(!hex.toString().equals(item.getJSONObject("lfs").getString("oid")))throw new IOException("SHA-256 mismatch: "+file.getName());
    }
    private String prepareNpuLibraries() throws IOException {
        File dir=new File(getFilesDir(),"levo-npu-compat-v1");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot create LeVo NPU directory");
        for(String arch:new String[]{"v73","v75","v79","v81"}){
            String name="libggml-htp-"+arch+".so";
            try(InputStream in=getAssets().open("levo-npu-compat/"+name);FileOutputStream out=new FileOutputStream(new File(dir,name))){
                byte[] buffer=new byte[1048576];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
            }
        }
        return dir.getAbsolutePath();
    }
    private Notification notification(boolean running) {
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).putExtra("open_levo",true),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b=new Notification.Builder(this,"levo").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("LeVo 2").setContentText(state).setContentIntent(open).setOnlyAlertOnce(true).setOngoing(running);
        if(running)b.addAction(android.R.drawable.ic_menu_close_clear_cancel,"Stop",
            PendingIntent.getService(this,1,new Intent(this,LevoService.class).setAction("cancel"),PendingIntent.FLAG_IMMUTABLE));
        return b.build();
    }
    private final Runnable tick=new Runnable(){public void run(){
        if(!active)return;
        if(generating)state=LevoEngine.status();
        publish();
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(1703,notification(true));
        handler.postDelayed(this,1000);
    }};
    @Override public void onCreate(){super.onCreate();
        android.content.SharedPreferences previous=getSharedPreferences("levo-status",MODE_PRIVATE);
        if(!active){
            state=previous.getBoolean("running",false)?exitReason():previous.getString("state","Ready");
            output=previous.getString("output","");archivedElapsed=previous.getLong("elapsed",0);
            String path=previous.getString("log","");if(!path.isEmpty())logFile=new File(path);
        }
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(
            new NotificationChannel("levo","LeVo 2",NotificationManager.IMPORTANCE_LOW));}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        if("query".equals(intent.getAction())){publish();if(!active)stopSelf();return START_NOT_STICKY;}
        if("cancel".equals(intent.getAction())){
            cancelled=true;if(generating)LevoEngine.cancel();if(!active)stopSelf();return START_NOT_STICKY;}
        if(active)return START_NOT_STICKY;
        active=true;cancelled=false;state="Preparing";output="";console="";
        started=SystemClock.elapsedRealtime();logFile=null;
        getSharedPreferences("levo-status",MODE_PRIVATE).edit().putBoolean("running",true).putString("output","").apply();
        startForeground(1703,notification(true));
        wake=((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"PortableStudio:levo");
        wake.acquire();handler.post(tick);
        worker.execute(()->{
            try(RandomAccessFile guard=new RandomAccessFile(new File(getFilesDir(),"inference.lock"),"rw");
                java.nio.channels.FileLock held=guard.getChannel().tryLock()){
                if(held==null)throw new IOException("Another engine is running");
                JSONArray list=new JSONArray(new String(java.nio.file.Files.readAllBytes(catalogFile(this).toPath()),
                    java.nio.charset.StandardCharsets.UTF_8));
                try(FileOutputStream out=new FileOutputStream(catalogFile(this))){out.write(list.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
                {
                    File logs=new File(StoragePaths.root(),"logs");logs.mkdirs();
                    logFile=new File(logs,"levo2-"+System.currentTimeMillis()+".log");
                    getSharedPreferences("levo-status",MODE_PRIVATE).edit().putString("log",logFile.getPath()).apply();
                    String[] names={intent.getStringExtra("lm"),intent.getStringExtra("flow"),intent.getStringExtra("vae")};
                    for(String name:names){state="Verifying "+name;verify(new File(models(),name),entry(list,name));}
                    int seconds=intent.getIntExtra("duration",10),steps=intent.getIntExtra("steps",3);
                    if(seconds<1 || seconds>270 || steps<1 || steps>200)throw new IOException("Invalid duration or steps");
                    File tracks=new File(StoragePaths.root(),"tracks");tracks.mkdirs();
                    File audio=new File(tracks,"levo2-"+System.currentTimeMillis()+".wav");
                    if(cancelled)throw new IOException("Cancelled");
                    boolean npu=intent.getBooleanExtra("npu",false);
                    int threads=intent.getIntExtra("cpu_threads",1);
                    String npuPath=npu?prepareNpuLibraries():"";
                    generating=true;
                    String previewPrefix=intent.getStringExtra("preview_prefix");
                    LevoEngine.setPreviewPath(previewPrefix==null?"":previewPrefix);
                    String error;
                    try { error=LevoEngine.run(new File(models(),names[0]).getPath(),new File(models(),names[1]).getPath(),
                        new File(models(),names[2]).getPath(),intent.getStringExtra("caption"),intent.getStringExtra("lyrics"),
                        audio.getPath(),logFile.getPath(),seconds,steps,intent.getLongExtra("seed",0),
                        intent.getFloatExtra("cfg_scale",1f),intent.getFloatExtra("flow_cfg_scale",1f),
                        intent.getFloatExtra("temperature",0.9f),threads,npu,npuPath);
                    } finally { LevoEngine.setPreviewPath(""); }
                    generating=false;
                    if(!error.isEmpty())throw new IOException(error);
                    JSONObject meta=new JSONObject().put("family","LeVo 2").put("backend",npu?"HTP0":"CPU")
                        .put("title",intent.getStringExtra("title")).put("caption",intent.getStringExtra("caption"))
                        .put("lyrics",intent.getStringExtra("lyrics")).put("duration",seconds).put("steps",steps)
                        .put("cfg_scale",intent.getFloatExtra("cfg_scale",1f))
                        .put("flow_cfg_scale",intent.getFloatExtra("flow_cfg_scale",1f))
                        .put("temperature",intent.getFloatExtra("temperature",0.9f))
                        .put("cpu_threads",threads)
                        .put("seed",intent.getLongExtra("seed",0)).put("model",names[0]).put("flow",names[1]).put("vae",names[2]);
                    try(FileOutputStream out=new FileOutputStream(audio.getPath()+".meta.json")){
                        out.write(meta.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
                    output=audio.getPath();state="Song ready";
                }
            }catch(Throwable e){
                state=cancelled?"Stopped":e.toString();
                if(logFile!=null)try(FileOutputStream log=new FileOutputStream(logFile,true)){
                    log.write(("\n"+state+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }catch(IOException ignored){}
            }
            finally{generating=false;active=false;handler.removeCallbacks(tick);
                getSharedPreferences("levo-status",MODE_PRIVATE).edit().putBoolean("running",false)
                    .putString("state",state).putString("output",output)
                    .putLong("elapsed",(SystemClock.elapsedRealtime()-started)/1000).apply();
                publish();
                if(wake!=null && wake.isHeld())wake.release();
                ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(1703,notification(false));
                stopForeground(false);stopSelf();}
        });
        return START_NOT_STICKY;
    }
    private String exitReason(){
        String message="LeVo generation was interrupted";
        if(Build.VERSION.SDK_INT>=30)try{
            ActivityManager manager=(ActivityManager)getSystemService(ACTIVITY_SERVICE);
            for(ApplicationExitInfo info:manager.getHistoricalProcessExitReasons(getPackageName(),0,20)){
                if((getPackageName()+":levo").equals(info.getProcessName())){
                    if(info.getReason()==ApplicationExitInfo.REASON_LOW_MEMORY)
                        return "LeVo stopped: not enough memory (Android LOW_MEMORY).";
                    return message+" (Android reason "+info.getReason()+").";
                }
            }
        }catch(RuntimeException ignored){}
        return message+". See the LeVo log for details.";
    }
    private final android.os.IBinder monitorBinder=new android.os.Binder();
    @Override public android.os.IBinder onBind(Intent intent){return monitorBinder;}
    @Override public void onDestroy(){
        handler.removeCallbacks(tick);
        if(active){cancelled=true;if(generating)LevoEngine.cancel();}
        if(wake!=null && wake.isHeld())wake.release();
        worker.shutdown();super.onDestroy();
    }
}
