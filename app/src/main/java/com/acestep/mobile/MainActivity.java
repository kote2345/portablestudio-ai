package com.acestep.mobile;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.media.MediaPlayer;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private static final int PICK_MODELS = 7;
    private static final int PICK_LORA = 22;
    private static final int PICK_ACE_AUDIO = 23;
    private static final int PICK_ACE_REFERENCE = 24;
    private YueAudioTools yueAudioTools;
    private MiniMaxPage miniMaxPage;
    private HeartMuLaPage heartMuLaPage;
    private boolean heartMuLaFamily;
    private boolean miniMaxFamily;
    void exportNativeTrack(File file){libraryPage.export(file);}
    void pickMiniMaxModel(int kind){
        if(!requireStorage()||yueToolsBusy())return;
        getSharedPreferences("minimax_settings",0).edit().putInt("pending_import",kind).apply();
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),47);
    }
    void pickHeartMuLaModel(){
        if(!requireStorage()||yueToolsBusy())return;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),48);
    }
    private TextView yueAudioToolsButton;
    private static final int GENERATION_SECTION_GAP_DP = 12;
    private int importKind = -1;
    private boolean importYue;
    private final int bg = StudioUi.PAGE_BG, panel = StudioUi.CARD_BG;
    private final int text = StudioUi.PAGE_TEXT, muted = StudioUi.PAGE_MUTED;
    private final int accent = StudioUi.BRAND;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private TextView modelStatus;
    private TextView generationStatus;
    private TextView generationTime;
    private TextView generationConsole;
    private ScrollView consoleScroll;
    private boolean consoleTouching;
    private boolean updatingConsole;
    private EditText caption, lyrics;
    private EditText stepsInput, seedInput, bpmInput, shiftInput, guidanceInput;
    private Switch instrumental;
    private EditText duration;
    private int seconds = 30;
    private boolean busy;
    private TextView downloadInfo;
    private String downloadInfoName="";
    private final java.util.ArrayList<DownloadAction> downloadActions=new java.util.ArrayList<>();
    private static final class DownloadAction {
        final java.lang.ref.WeakReference<TextView> view;
        final java.util.function.Supplier<String> name;
        final String title;
        boolean enabled=true;
        DownloadAction(TextView view,java.util.function.Supplier<String> name,String title){
            this.view=new java.lang.ref.WeakReference<>(view);this.name=name;this.title=title;
        }
    }
    TextView modelDownloadAction(String title,java.util.function.Supplier<String> name,View.OnClickListener action){
        TextView view=modelAction(title,v->{
            if(ModelDownloadService.isDownloading(name.get()))ModelDownloadService.cancel(this);
            else action.onClick(v);
        });
        downloadActions.add(new DownloadAction(view,name,title));
        updateDownloadCancelButtons();
        return view;
    }
    private void updateDownloadCancelButtons(){
        java.util.Iterator<DownloadAction> it=downloadActions.iterator();
        while(it.hasNext()){
            DownloadAction item=it.next();TextView button=item.view.get();
            if(button==null){it.remove();continue;}
            boolean downloading=ModelDownloadService.isDownloading(item.name.get());
            button.setText(downloading?UiText.pick(this,"Отменить загрузку","Cancel download"):item.title);
            button.setEnabled(downloading || (item.enabled && !ModelDownloadService.isActive()));
            button.setAlpha(button.isEnabled()?1f:.4f);
            if(downloading)button.setVisibility(View.VISIBLE);
        }
    }
    private final android.content.BroadcastReceiver downloadReceiver=new android.content.BroadcastReceiver(){
        @Override public void onReceive(android.content.Context context,Intent intent){
            String name=intent.getStringExtra("name"),progress=intent.getStringExtra("progress");
            if(name==null)return;
            boolean done=intent.getBooleanExtra("done",false);
            if(miniMaxPage!=null)miniMaxPage.refresh();
            if(heartMuLaPage!=null)heartMuLaPage.refresh();
            if(yueAudioTools!=null)yueAudioTools.updateDownloadProgress();
            updateYueAudioToolsButton();
            if(yuePairRefresh!=null)yuePairRefresh.run();
            updateDownloadCancelButtons();
            if(downloadInfo!=null && name.equals(downloadInfoName))downloadInfo.setText(progress);
            if(done){
                if(downloadInfo!=null && name.equals(downloadInfoName) && downloadInfo.getParent() instanceof LinearLayout)
                    refreshModelActions((LinearLayout)downloadInfo.getParent(),new File(modelDir(),name));
                updateModels();updateYueModels();if(levoPage!=null)levoPage.updateModels();
                String error=intent.getStringExtra("error");
                Toast.makeText(MainActivity.this,intent.getBooleanExtra("cancelled",false)?
                    (error==null?UiText.pick(MainActivity.this,"Загрузка отменена","Download cancelled"):error):
                    error==null?UiText.pick(MainActivity.this,"Модель загружена","Model downloaded"):error,Toast.LENGTH_LONG).show();
            }else showDownloadProgress(name,progress);
        }
    };
    private Runnable yuePairRefresh;
    private MediaPlayer player;
    private TextView trackButton;
    private WavePlayer lastPlayer;
    private Spinner threadSelector;
    private Spinner backendSelector;
    private CheckBox useLm;
    private LivePreviewSession livePreview;
    private LivePreviewSession yueLiveSession;
    private LivePreviewSession levoLiveSession;
    private View modelsPage, generationPage, settingsPage, lastTrackView, lastExportView;
    private final TextView[] modelChoices = new TextView[4];
    private final TextView[] tabs = new TextView[4];
    private int activeTab = 1;
    private LibraryPage libraryPage;
    private View yueModelsPage, yueGenerationPage;
    private LinearLayout familySelector;
    private boolean yueFamily;
    private boolean levoFamily;
    private LevoPage levoPage;
    private static volatile String sessionTracks = "[]";
    private static boolean yueDraftInitialized;
    private static volatile boolean awaitingLevoResult;
    String levoStarted(int seconds){
        clearSessionTracks();
        awaitingLevoResult=true;
        if (levoLiveSession != null) levoLiveSession.close();
        levoLiveSession = GenerationSettings.previewEnabled(this) ?
            new LivePreviewSession(this, lastTracks, 1, seconds) : null;
        return levoLiveSession == null ? "" : levoLiveSession.prefix.getAbsolutePath();
    }
    void levoFailed(){
        if (!awaitingLevoResult) return;
        awaitingLevoResult=false;
        if(levoLiveSession!=null)levoLiveSession.finish(false);
        updateLastPlayer();
    }
    private void clearSessionTracks(){
        sessionTracks="[]";
        awaitingLevoResult=false;
        if(levoLiveSession!=null)levoLiveSession.close();
        if(yueLiveSession!=null)yueLiveSession.close();
        if(livePreview!=null)livePreview.close();
        levoLiveSession=null;yueLiveSession=null;livePreview=null;
        updateLastPlayer();
    }
    void levoFinished(String path){
        if(!awaitingLevoResult)return;
        awaitingLevoResult=false;
        sessionTracks=new org.json.JSONArray().put(path).toString();
        getSharedPreferences("tracks",MODE_PRIVATE).edit().putString("last",path)
            .putString("last_batch",new org.json.JSONArray().put(path).toString()).apply();
        updateLastPlayer();
        if(activeTab==2 && libraryPage!=null)libraryPage.onShown();
    }
    private Models.Item[] yueCatalog = new Models.Item[0];
    private final Models.Item[] yueSelected = new Models.Item[2];
    private final TextView[] yueChoiceButtons = new TextView[2];
    private final TextView[] yueDownloadButtons = new TextView[2];
    private final TextView[] aceDownloadButtons = new TextView[4];
    private TextView yueModelStatus;
    private EditText yueStyle, yueLyrics, yueDuration, yueSteps, yueSeed;
    private EditText aceTitle, yueTitle;
    private Spinner aceKey, aceLanguage, aceTimeSignature;
    private Spinner aceLora,yueLora;
    private final org.json.JSONArray yueExtraLoras=new org.json.JSONArray();
    private CheckBox yueSaveLatents;
    private EditText yueMaxSeq,yueVaeCore,yueVaeHalo;
    private CheckBox yueNoFlash,yueClamp;
    private CheckBox yueKeepLoaded;
    private LinearLayout yueLoraStack;
    private EditText aceLoraScale,yueLoraScale;
    private boolean importingYueLora, updatingLora;
    private EditText yueAbc, yueCfg, yueLmSeed;
    private final EditText[][] yueSampling = new EditText[2][7];
    private final EditText[] aceLmSampling = new EditText[4];
    private EditText aceLmNegative;
    private EditText aceLmSeed,aceAudioCodes,acePeakClip;
    private EditText yuePeakClip,yueSemanticTokens,yueSourceTokens,yueSourceStart,yueSourceEnd;
    private Spinner aceLmMode;
    private Uri aceReference;
    private String aceReferenceSuffix;
    private TextView aceReferenceLabel;
    private CheckBox aceCotCaption;
    private Spinner aceSolver,aceDcwMode;
    private Spinner aceTask;
    private Spinner aceOutput,yueOutput;
    private EditText aceBatch,yueBatch;
    private EditText aceLmBatch,yueLmBatch;
    private LinearLayout lastTracks;
    private final java.util.ArrayList<WavePlayer> batchPlayers=new java.util.ArrayList<>();
    private String exportTrack="";
    private EditText aceBitrate,yueBitrate;
    private static final String[] OUTPUT_FORMATS={"wav16","wav24","wav32","mp3"};
    private LinearLayout aceAudioPanel,aceCoverPanel,aceRegionPanel,aceTrackPanel;
    private EditText aceCoverStrength,aceCoverNoise,aceRegionStart,aceRegionEnd,aceTrack;
    private TextView aceSourceLabel;
    private Uri aceSource;
    private String aceSourceSuffix;
    private static final String[] ACE_TASKS={"text2music","cover","cover-nofsq","repaint","lego","extract","complete"};
    private final EditText[] aceExtra=new EditText[6];
    private static final String[] ACE_EXTRA_KEYS={"stork_substeps","custom_timesteps","dcw_scaler","dcw_high_scaler","latent_shift","latent_rescale"};
    private static final String[] ACE_EXTRA_DEFAULTS={"10","","0","0","0","1"};
    private static final String[] ACE_LM_KEYS={"lm_temperature","lm_cfg_scale","lm_top_p","lm_top_k"};
    private static final String[] ACE_LM_DEFAULTS={"0.85","2","0.9","0"};
    private static final String[] SAMPLING_KEYS={"temperature","top_p","top_k","repetition_penalty","penalty_window","min_tokens","max_tokens"};
    private static final String[][] SAMPLING_DEFAULTS={
        {"0.7","0.9","30","1.005","100","32","4096"},
        {"1.0","0.95","100","1.2","50","200","9000"}};
    private Spinner yueBackend, yueCot, yueThreads;
    private TextView yueStatus, yueTime, yueConsole;
    private android.widget.ProgressBar aceGenerationBar, yueGenerationBar;
    private boolean observingGeneration;
    private final Runnable serviceProgress=new Runnable(){
        public void run(){
            if(GenerationService.active){
                observingGeneration=true;busy=true;
                android.widget.ProgressBar bar=GenerationService.yue?yueGenerationBar:aceGenerationBar;
                TextView state=GenerationService.yue?yueStatus:generationStatus;
                TextView time=GenerationService.yue?yueTime:generationTime;
                TextView console=GenerationService.yue?yueConsole:generationConsole;
                bar.setVisibility(View.VISIBLE);bar.setIndeterminate(GenerationService.percent<0);
                bar.setMax(100);bar.setProgress(Math.max(0,GenerationService.percent));
                state.setText(GenerationService.status);
                time.setText(UiText.pick(MainActivity.this,"Общее время: ","Total time: ")+formatTime(GenerationService.elapsed));
                if(!(GenerationService.yue?yueConsoleTouching:consoleTouching) && !GenerationService.log.contentEquals(console.getText()))
                    console.setText(GenerationService.log);
            }else if(observingGeneration){
                observingGeneration=false;busy=false;
                aceGenerationBar.setVisibility(View.GONE);yueGenerationBar.setVisibility(View.GONE);
                (GenerationService.yue?yueStatus:generationStatus).setText(GenerationService.status);
                updateLastPlayer();
            }
            progressHandler.postDelayed(this,1000);
        }
    };
    private void requestGenerationNotifications(){
        if(android.os.Build.VERSION.SDK_INT>=33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},19);
    }
    private ScrollView yueConsoleScroll;
    private boolean yueConsoleTouching;
    private final android.os.Handler yueProgressHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable yueProgress = new Runnable() {
        @Override public void run() {
            if(!busy || !yueRunning)return;
            if(yueTime!=null)yueTime.setText(UiText.pick(MainActivity.this,"Общее время: ","Total time: ")+formatTime((android.os.SystemClock.elapsedRealtime()-generationStart)/1000));
            try {
                String log=YueEngine.logTail();
                if(!yueConsoleTouching && yueConsole!=null && log!=null && !log.contentEquals(yueConsole.getText())) {
                    ((EngineConsole)yueConsoleScroll).update(log);
                }
            } catch(Throwable ignored) {}
            yueProgressHandler.postDelayed(this,500);
        }
    };
    private boolean yueRunning;
    private ScrollView studioScroll;
    private final int[] tabScroll = new int[4];
    private void selectTab(int tab) {
        if(tab<0 || tab>3)return;
        if(studioScroll!=null && activeTab!=2)tabScroll[activeTab]=studioScroll.getScrollY();
        if(libraryPage!=null) {
            if(tab!=2)libraryPage.onHidden();
            libraryPage.view.setVisibility(tab==2 ? View.VISIBLE : View.GONE);
            if(tab==2 && storageReady && hasStorageAccess())libraryPage.onShown();
        }
        activeTab = tab;
        if(studioScroll!=null) {
            studioScroll.setVisibility(tab==2 ? View.GONE : View.VISIBLE);
            studioScroll.post(() -> { if(activeTab==tab && tab!=2)studioScroll.scrollTo(0,tabScroll[tab]); });
        }
        if(tab!=1)for(WavePlayer p:batchPlayers)p.release();
        getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("tab", tab).apply();
        if (familySelector != null) familySelector.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        if (modelsPage != null) modelsPage.setVisibility(tab == 0 && !yueFamily && !levoFamily ? View.VISIBLE : View.GONE);
        if (generationPage != null) generationPage.setVisibility(tab == 1 && !yueFamily && !levoFamily ? View.VISIBLE : View.GONE);
        if (yueModelsPage != null) yueModelsPage.setVisibility(tab == 0 && yueFamily && !levoFamily ? View.VISIBLE : View.GONE);
        if (yueGenerationPage != null) yueGenerationPage.setVisibility(tab == 1 && yueFamily && !levoFamily ? View.VISIBLE : View.GONE);
        if(levoPage!=null){
            levoPage.modelsView.setVisibility(tab==0 && levoFamily?View.VISIBLE:View.GONE);
            levoPage.generationView.setVisibility(tab==1 && levoFamily?View.VISIBLE:View.GONE);
            if(levoFamily && (tab==0 || tab==1))levoPage.onShown();
        }
        if (settingsPage != null) settingsPage.setVisibility(tab == 3 ? View.VISIBLE : View.GONE);
        if(miniMaxFamily || heartMuLaFamily){
            if(modelsPage!=null)modelsPage.setVisibility(View.GONE);
            if(generationPage!=null)generationPage.setVisibility(View.GONE);
            if(yueModelsPage!=null)yueModelsPage.setVisibility(View.GONE);
            if(yueGenerationPage!=null)yueGenerationPage.setVisibility(View.GONE);
            if(levoPage!=null){levoPage.modelsView.setVisibility(View.GONE);levoPage.generationView.setVisibility(View.GONE);}
        }
        if(miniMaxPage!=null){
            miniMaxPage.modelsView.setVisibility(tab==0 && miniMaxFamily && !heartMuLaFamily?View.VISIBLE:View.GONE);
            miniMaxPage.generationView.setVisibility(tab==1 && miniMaxFamily && !heartMuLaFamily?View.VISIBLE:View.GONE);
            if(miniMaxFamily)miniMaxPage.onShown();
        }
        if(heartMuLaPage!=null){
            heartMuLaPage.modelsView.setVisibility(tab==0 && heartMuLaFamily?View.VISIBLE:View.GONE);
            heartMuLaPage.generationView.setVisibility(tab==1 && heartMuLaFamily?View.VISIBLE:View.GONE);
            if(heartMuLaFamily)heartMuLaPage.onShown();
        }
        if (lastTrackView != null) lastTrackView.setVisibility(tab == 1 && !miniMaxFamily && !heartMuLaFamily ? View.VISIBLE : View.GONE);
        if (lastExportView != null) lastExportView.setVisibility(tab == 1 && !miniMaxFamily && !heartMuLaFamily ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabs.length; i++) if (tabs[i] != null)
            StudioUi.tab(this,tabs[i],i==tab);
    }
    private EditText vkNodes, vkChunk, vkOverlap;
    private CheckBox vkAsync, vkFusion, vkDot, vkFlash, vkCfg;
    private volatile boolean stopRequested;
    private boolean storageReady;
    private boolean storagePromptedThisLaunch;
    private boolean storageMigrating;
    private File publicRoot() { return StoragePaths.root(); }
    private boolean hasStorageAccess() {
        return android.os.Build.VERSION.SDK_INT >= 30 ? android.os.Environment.isExternalStorageManager()
            : checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    private void requestStorage() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        } else requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 90);
    }
    @Override protected void onResume() {
        super.onResume();
        updateDownloadCancelButtons();
        progressHandler.removeCallbacks(serviceProgress);progressHandler.post(serviceProgress);
        updateLastPlayer();
        if(levoPage!=null)levoPage.query();
        if (!hasStorageAccess()) {
            if (!storagePromptedThisLaunch) {
                storagePromptedThisLaunch = true;
                requestStorage();
            }
            return;
        }
        refreshLoraChoices(false,null);refreshLoraChoices(true,null);
        if (storageReady || storageMigrating) {
            if(storageReady && activeTab==2 && libraryPage!=null)libraryPage.onShown();
            return;
        }
        storageMigrating = true; busy = true; modelStatus.setVisibility(View.VISIBLE);
        modelStatus.setText(UiText.pick(this,"Подготовка хранилища…","Preparing storage…"));
        io.execute(() -> {
            try {
                if (!publicRoot().isDirectory() && !publicRoot().mkdirs()) throw new java.io.IOException("Cannot access /sdcard/PortableStudioAI");
                File logs = new File(publicRoot(), "logs");
                if (!logs.isDirectory() && !logs.mkdirs()) throw new java.io.IOException("Не удалось создать logs");
                runOnUiThread(() -> { storageReady = true; storageMigrating = false; busy = false; updateModels();
                    if(activeTab==2 && libraryPage!=null)libraryPage.onShown(); });
            } catch (Exception e) {
                runOnUiThread(() -> { storageMigrating = false; busy = false; showError("Ошибка переноса", e.toString()); });
            }
        });
    }
    private boolean requireStorage() {
        if (storageReady && hasStorageAccess()) return true;
        if (!hasStorageAccess()) requestStorage();
        else Toast.makeText(this, UiText.pick(this,"Дождитесь переноса данных","Wait for the data transfer to finish"), Toast.LENGTH_LONG).show();
        return false;
    }
    private Models.Item[] catalog = Models.ITEMS.clone();
    private Models.Item[] selected = Models.ITEMS.clone();
    private final android.os.Handler progressHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean nativeRunning;
    private String nativeStage = "";
    private long nativeStart;
    private long generationStart;
    private final Runnable totalTick = new Runnable() {
        @Override public void run() {
            if (!busy) return;
            long total = (android.os.SystemClock.elapsedRealtime() - generationStart) / 1000;
            generationTime.setText("Общее время: " + formatTime(total));
            progressHandler.postDelayed(this, 1000);
        }
    };
    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            if (!nativeRunning) return;
            String log = Engine.logTail().trim();
            String display = log.isEmpty() ? "Ожидание сообщений движка…" : log;
            if (!consoleTouching && !display.contentEquals(generationConsole.getText())) {
                int oldY = consoleScroll.getScrollY();
                boolean follow = consoleScroll.getScrollY() + consoleScroll.getHeight()
                    >= generationConsole.getHeight() - dp(32);
                updatingConsole = true;
                generationConsole.setText(display);
                consoleScroll.post(() -> {
                    if (!consoleTouching) {
                        int maxY = Math.max(0, generationConsole.getHeight() - consoleScroll.getHeight());
                        consoleScroll.scrollTo(0, follow ? maxY : Math.min(oldY, maxY));
                    }
                    updatingConsole = false;
                });
            }
            progressHandler.postDelayed(this, 1000);
        }
    };

    private String formatTime(long seconds) {
        return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60);
    }
    private void startNativeProgress(String stage) {
        nativeStage = stage;
        nativeStart = android.os.SystemClock.elapsedRealtime();
        nativeRunning = true;
        progressHandler.removeCallbacks(progressTick);
        progressHandler.post(progressTick);
    }
    private void stopNativeProgress() {
        nativeRunning = false;
        progressHandler.removeCallbacks(progressTick);
        if(aceGenerationBar!=null)aceGenerationBar.setVisibility(View.GONE);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(!yueDraftInitialized) {
            yueDraftInitialized=true;
            getSharedPreferences("yue_settings",MODE_PRIVATE).edit()
                .remove("semantic_tokens").remove("source_tokens").remove("abc")
                .remove("source_start").remove("source_end").apply();
        }
        android.content.IntentFilter filter=new android.content.IntentFilter(ModelDownloadService.UPDATE);
        if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(downloadReceiver,filter,android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(downloadReceiver,filter);
        activeTab = getSharedPreferences("ui", MODE_PRIVATE).getInt("tab", 1);
        yueFamily = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("family_yue2", false);
        levoFamily = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("family_levo2", false);
        miniMaxFamily=getSharedPreferences("ui",MODE_PRIVATE).getBoolean("family_minimax",false);
        heartMuLaFamily=getSharedPreferences("ui",MODE_PRIVATE).getBoolean("family_heartmula",false);
        if(getIntent().getBooleanExtra("open_levo",false))levoFamily=true;
        android.content.SharedPreferences yp=getSharedPreferences("yue_models",MODE_PRIVATE);
        for(int i=0;i<2;i++){
            String name=yp.getString("name"+i,""), sha=yp.getString("sha"+i,"");
            long size=yp.getLong("size"+i,0);
            if(Models.yueKind(name)==i && sha.matches("[0-9a-f]{64}") && size>0)yueSelected[i]=new Models.Item(name,size,sha);
        }
        android.content.SharedPreferences prefs = getSharedPreferences("models", MODE_PRIVATE);
        for (int i = 0; i < selected.length; i++) {
            String name = prefs.getString("name" + i, "");
            String sha = prefs.getString("sha" + i, "");
            long size = prefs.getLong("size" + i, 0);
            if (Models.kind(name) == i && sha.matches("[0-9a-f]{64}") && size > 0)
                selected[i] = new Models.Item(name, size, sha);
        }
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        showStudio();
        if(ModelDownloadService.isActive())showDownloadProgress(ModelDownloadService.name(),ModelDownloadService.progress());
    }

    int dp(float n) { return (int) (n * getResources().getDisplayMetrics().density + .5f); }
    private void showDownloadProgress(String name,String progress) {
        if(levoPage!=null)levoPage.showDownloadProgress(name,progress);
        if(miniMaxPage!=null)miniMaxPage.showDownloadProgress(name,progress);
        if(heartMuLaPage!=null)heartMuLaPage.showDownloadProgress(name,progress);
        for(int i=0;i<selected.length;i++)if(modelChoices[i]!=null && selected[i]!=null && name.equals(selected[i].name))
            modelChoices[i].setText(name+"\n"+progress);
        for(int i=0;i<yueSelected.length;i++)if(yueChoiceButtons[i]!=null && yueSelected[i]!=null && name.equals(yueSelected[i].name))
            yueChoiceButtons[i].setText(name+"\n"+progress);
    }
    private boolean startModelDownload(Models.Item item,boolean yue,TextView info) {
        return startModelDownload(item,yue?"YuE2":"ACE",info);
    }
    boolean startModelDownload(Models.Item item,String family,TextView info) {
        if(busy || ModelDownloadService.isActive()){
            Toast.makeText(this,UiText.pick(this,"Дождитесь завершения текущей задачи","Wait for the current task to finish"),Toast.LENGTH_LONG).show();return false;
        }
        downloadInfo=info;downloadInfoName=item.name;
        try{
            ModelDownloadService.start(this,item,family);
            if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},19);
            return true;
        }catch(Exception e){showError("Ошибка загрузки",e.toString());return false;}
    }
    private void setFamily(boolean yue) {
        if (busy || GenerationService.active) {
            Toast.makeText(this, UiText.pick(this,"Дождитесь завершения текущей задачи","Wait for the current task to finish"),Toast.LENGTH_LONG).show();
            return;
        }
        if(yueFamily==yue && !levoFamily && !miniMaxFamily && !heartMuLaFamily)return;
        clearSessionTracks();
        saveSettings();
        getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_yue2",yue).putBoolean("family_levo2",false).putBoolean("family_minimax",false).putBoolean("family_heartmula",false).apply();
        recreate();
    }
    void prepareNpuLibraries() throws java.io.IOException {
        File dir = new File(getFilesDir(), "npu");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("Cannot create NPU directory");
        for (String arch : new String[]{"v73", "v75", "v79", "v81"}) {
            String name = "libggml-htp-" + arch + ".so";
            try (InputStream in = getAssets().open("npu/" + name);
                 FileOutputStream out = new FileOutputStream(new File(dir, name))) {
                byte[] buffer = new byte[1048576];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
        }
        Engine.setNpuPath(dir.getAbsolutePath());
    }

    private void saveYueSettings() {
        if(yueStyle==null)return;
        getSharedPreferences("lora",MODE_PRIVATE).edit().putString("yue_scale",yueLoraScale.getText().toString()).apply();
        android.content.SharedPreferences.Editor editor=getSharedPreferences("yue_settings",MODE_PRIVATE).edit();
        editor.putString("output_format",(String)yueOutput.getSelectedItem()).putString("mp3_bitrate",yueBitrate.getText().toString());
        editor.putString("synth_batch_size",yueBatch.getText().toString());
        if(yueSaveLatents!=null)editor.putBoolean("save_latents",yueSaveLatents.isChecked());
        if(yueMaxSeq!=null)editor.putString("max_seq",yueMaxSeq.getText().toString())
            .putString("vae_core",yueVaeCore.getText().toString())
            .putString("vae_halo",yueVaeHalo.getText().toString());
        if(yueNoFlash!=null)editor.putBoolean("no_flash",yueNoFlash.isChecked())
            .putBoolean("clamp_fp16",yueClamp.isChecked());
        if(yueKeepLoaded!=null)editor.putBoolean("keep_loaded",yueKeepLoaded.isChecked());
        editor.putString("lm_batch_size",yueLmBatch.getText().toString());
        editor.putString("peak_clip",yuePeakClip.getText().toString())
            .putString("semantic_tokens",yueSemanticTokens.getText().toString())
            .putString("source_tokens",yueSourceTokens.getText().toString())
            .putString("source_start",yueSourceStart.getText().toString()).putString("source_end",yueSourceEnd.getText().toString());
        for(int stage=0;stage<2;stage++)for(int i=0;i<SAMPLING_KEYS.length;i++)
            editor.putString("sampling_"+stage+"_"+SAMPLING_KEYS[i],yueSampling[stage][i].getText().toString());
        editor
            .putString("title",yueTitle.getText().toString())
            .putString("style",yueStyle.getText().toString()).putString("lyrics",yueLyrics.getText().toString())
            .putString("duration",yueDuration.getText().toString()).putString("steps",yueSteps.getText().toString())
            .putString("seed",yueSeed.getText().toString()).putString("lm_seed",yueLmSeed.getText().toString())
            .putString("abc",yueAbc.getText().toString()).putString("cfg_scale",yueCfg.getText().toString()).putInt("cot",yueCot.getSelectedItemPosition())
            .putInt("backend",yueBackend.getSelectedItemPosition()).putInt("threads",yueThreads.getSelectedItemPosition()+1).apply();
    }
    boolean restoreSong(JSONObject meta) {
        if(busy) {
            Toast.makeText(this,UiText.pick(this,"Дождитесь завершения текущей задачи","Wait for the current task to finish"),Toast.LENGTH_LONG).show();
            return false;
        }
        String family=meta.optString("family","");
        String model=meta.optString("model","");
        if(family.equalsIgnoreCase("HeartMuLa")){
            clearSessionTracks();
            heartMuLaFamily=true;miniMaxFamily=false;levoFamily=false;yueFamily=false;
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_heartmula",true)
                .putBoolean("family_minimax",false).putBoolean("family_levo2",false).putBoolean("family_yue2",false).putInt("tab",1).apply();
            if(heartMuLaPage!=null)heartMuLaPage.restore(meta);
            recreate();return true;
        }
        heartMuLaFamily=false;getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_heartmula",false).apply();
        boolean targetLevo=family.equalsIgnoreCase("LeVo 2");
        boolean targetYue=family.equalsIgnoreCase("YuE2") || model.toLowerCase(Locale.ROOT).startsWith("yue2-");
        if(targetLevo!=levoFamily || (!targetLevo && (levoFamily || targetYue!=yueFamily)))clearSessionTracks();
        if(family.equalsIgnoreCase("LeVo 2")){
            levoFamily=true;getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_levo2",true).apply();
            if(levoPage!=null)levoPage.restore(meta);
            selectTab(1);
            return true;
        }
        levoFamily=false;getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_levo2",false).apply();
        boolean yue=family.equalsIgnoreCase("YuE2") || model.toLowerCase(Locale.ROOT).startsWith("yue2-");
        if(family.isEmpty() && meta.length()==0)return false;
        yueFamily=yue;
        getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_yue2",yue).apply();
        boolean modelMissing=false;
        if(yue) {
            yueTitle.setText(meta.optString("title",""));yueStyle.setText(meta.optString("style",meta.optString("caption","")));
            yueLyrics.setText(meta.optString("lyrics",""));
            if(meta.has("duration"))yueDuration.setText(String.valueOf((int)Math.ceil(meta.optDouble("duration",30))));
            if(meta.has("steps"))yueSteps.setText(meta.optString("steps"));
            if(meta.has("seed"))yueSeed.setText(meta.optString("seed"));
            if(meta.has("lm_seed"))yueLmSeed.setText(meta.optString("lm_seed"));
            if(meta.has("abc"))yueAbc.setText(meta.optString("abc"));
            if(meta.has("cfg_scale"))yueCfg.setText(meta.optString("cfg_scale"));
            for(int stage=0;stage<2;stage++){
                JSONObject sampling=meta.optJSONObject(stage==0?"abc_sampling":"semantic_sampling");
                if(sampling!=null)for(int i=0;i<SAMPLING_KEYS.length;i++)
                    if(sampling.has(SAMPLING_KEYS[i]))yueSampling[stage][i].setText(sampling.optString(SAMPLING_KEYS[i]));
            }
            if(meta.has("cpu_threads"))yueThreads.setSelection(Math.max(0,Math.min(yueThreads.getCount()-1,meta.optInt("cpu_threads")-1)));
            org.json.JSONArray adapters=meta.optJSONArray("adapters");
            while(yueExtraLoras.length()>0)yueExtraLoras.remove(0);
            if(adapters!=null && adapters.length()>0) {
                JSONObject adapter=adapters.optJSONObject(0);
                if(adapter!=null){
                    if(!refreshLoraChoices(true,adapter.optString("name","")))modelMissing=true;
                    yueLoraScale.setText(adapter.optString("scale","1"));
                }
                for(int i=1;i<adapters.length();i++){
                    JSONObject extra=adapters.optJSONObject(i);
                    if(extra!=null){
                        yueExtraLoras.put(extra);
                        if(!new File(loraDir(true),extra.optString("name","")).exists())modelMissing=true;
                    }
                }
            } else refreshLoraChoices(true,"");
            renderYueLoraStack();saveYueLoraStack();
            String cot=meta.optString("cot","full");yueCot.setSelection(cot.equals("melody")?1:cot.equals("off")?2:0);
            yuePeakClip.setText(meta.optString("peak_clip","10"));
            yueMaxSeq.setText(meta.optString("max_seq","0"));
            yueVaeCore.setText(meta.optString("vae_core","0"));
            yueVaeHalo.setText(meta.optString("vae_halo","16"));
            yueNoFlash.setChecked(meta.optBoolean("no_flash",false));
            yueClamp.setChecked(meta.optBoolean("clamp_fp16",false));
            yueSaveLatents.setChecked(meta.optBoolean("save_latents",false));
            yueKeepLoaded.setChecked(meta.optBoolean("keep_loaded",false));
            yueLmBatch.setText(meta.optString("lm_batch_size","1"));
            yueBatch.setText(meta.optString("synth_batch_size","1"));
            yueSemanticTokens.setText(meta.optString("semantic_tokens",""));
            yueSourceTokens.setText(meta.optString("source_tokens",""));
            yueSourceStart.setText(meta.optString("source_start","0"));
            yueSourceEnd.setText(meta.optString("source_end","-1"));
            String device=meta.optString("backend","");if(!device.isEmpty())yueBackend.setSelection(device.startsWith("HTP")?2:device.startsWith("Vulkan")?1:0);
            for(int i=0;i<2;i++){
                String wanted=i==0?meta.optString("model",""):meta.optString("vae","");
                if(!wanted.isEmpty() && (yueSelected[i]==null || !wanted.equals(yueSelected[i].name)))modelMissing=true;
            }
            saveYueSettings();
        } else {
            aceTitle.setText(meta.optString("title",""));caption.setText(meta.optString("caption",""));
            String words=meta.optString("lyrics","");boolean isInstrumental=words.trim().equalsIgnoreCase("[Instrumental]");
            instrumental.setChecked(isInstrumental);lyrics.setText(isInstrumental?"":words);
            if(meta.has("duration"))duration.setText(String.valueOf((int)Math.round(meta.optDouble("duration",30))));
            if(meta.has("inference_steps"))stepsInput.setText(meta.optString("inference_steps"));
            if(meta.has("seed"))seedInput.setText(meta.optString("seed"));
            if(meta.has("bpm"))bpmInput.setText(meta.optString("bpm"));
            if(meta.has("keyscale"))selectOption(aceKey,meta.optString("keyscale"));
            if(meta.has("vocal_language"))selectOption(aceLanguage,meta.optString("vocal_language"));
            if(meta.has("timesignature"))selectOption(aceTimeSignature,meta.optString("timesignature"));
            if(meta.has("shift"))shiftInput.setText(meta.optString("shift"));
            if(meta.has("guidance_scale"))guidanceInput.setText(meta.optString("guidance_scale"));
            for(int i=0;i<ACE_LM_KEYS.length;i++)if(meta.has(ACE_LM_KEYS[i]))aceLmSampling[i].setText(meta.optString(ACE_LM_KEYS[i]));
            aceLmNegative.setText(meta.optString("lm_negative_prompt",""));
            aceCotCaption.setChecked(meta.optBoolean("use_cot_caption",true));
            aceLmSeed.setText(meta.optString("lm_seed","-1"));
            selectSpinnerValue(aceLmMode,meta.optString("lm_mode","generate"));
            aceAudioCodes.setText(meta.optString("audio_codes",""));
            acePeakClip.setText(meta.optString("peak_clip","10"));
            for(int i=0;i<ACE_EXTRA_KEYS.length;i++)aceExtra[i].setText(meta.optString(ACE_EXTRA_KEYS[i],ACE_EXTRA_DEFAULTS[i]));
            selectSpinnerValue(aceSolver,meta.optString("solver","euler"));
            selectSpinnerValue(aceDcwMode,meta.optString("dcw_mode","low"));
            if(meta.has("use_lm"))useLm.setChecked(useLm.isEnabled() && meta.optBoolean("use_lm"));
            if(!refreshLoraChoices(false,meta.optString("adapter","")))modelMissing=true;
            if(meta.has("adapter_scale"))aceLoraScale.setText(meta.optString("adapter_scale"));
            if(meta.has("cpu_threads"))threadSelector.setSelection(Math.min(threadSelector.getCount()-1,Math.max(0,meta.optInt("cpu_threads")-1)));
            String device=meta.optString("backend","");if(!device.isEmpty())backendSelector.setSelection(device.startsWith("HTP")?2:device.startsWith("Vulkan")?1:0);
            if(meta.has("nodes_per_submit"))vkNodes.setText(meta.optString("nodes_per_submit"));
            if(meta.has("vae_chunk"))vkChunk.setText(meta.optString("vae_chunk"));
            if(meta.has("vae_overlap"))vkOverlap.setText(meta.optString("vae_overlap"));
            if(meta.has("vulkan_flags")){
                int flags=meta.optInt("vulkan_flags");vkAsync.setChecked((flags&1)!=0);vkFusion.setChecked((flags&2)!=0);
                vkDot.setChecked((flags&4)!=0);vkFlash.setChecked((flags&8)!=0);vkCfg.setChecked((flags&16)!=0);
            }
            String[] keys={"lm_model","text_encoder","synth_model","vae"};
            for(int i=0;i<4;i++){String wanted=meta.optString(keys[i],"");if(!wanted.isEmpty()&&!wanted.equals(selected[i].name))modelMissing=true;}
            saveSettings();
        }
        saveYueSettings();
        getSharedPreferences("draft",MODE_PRIVATE).edit().putString("title",aceTitle.getText().toString())
            .putString("caption",caption.getText().toString()).putString("lyrics",lyrics.getText().toString())
            .putBoolean("instrumental",instrumental.isChecked()).putInt("duration",parseDurationDraft()).apply();
        selectTab(1);
        Toast.makeText(this,modelMissing ? UiText.pick(this,"Параметры перенесены. Проверьте выбранные модели: они отличаются от сохранённых.",
            "Settings restored. Check selected models: they differ from the saved models.") :
            UiText.pick(this,"Доступные параметры перенесены","Available settings restored"),Toast.LENGTH_LONG).show();
        return true;
    }
    private void updateYueModels() {
        if(yueModelStatus==null)return;
        for(int i=0;i<2;i++)if(yueChoiceButtons[i]!=null){
            Models.Item item=yueSelected[i];
            boolean exists=item!=null && new File(modelDir(),item.name).isFile() && new File(modelDir(),item.name).length()==item.size;
            setSelectedModelSummary(yueChoiceButtons[i],item,exists);
            if(yueDownloadButtons[i]!=null)setDownloadEnabled(yueDownloadButtons[i],item!=null && !exists);
        }
        yueModelStatus.setText("");
        yueModelStatus.setVisibility(View.GONE);
        if(ModelDownloadService.isActive())showDownloadProgress(ModelDownloadService.name(),ModelDownloadService.progress());
    }
    private void loadYueCatalog() {
        if(!requireStorage() || busy)return;
        busy=true;yueModelStatus.setVisibility(View.VISIBLE);yueModelStatus.setText(UiText.pick(this,"Загрузка каталога…","Loading catalog…"));
        io.execute(()->{
            try {
                Models.Item[] loaded=Models.catalog(true);
                runOnUiThread(()->{busy=false;yueCatalog=loaded;updateYueModels();});
            } catch(Exception e){runOnUiThread(()->{busy=false;updateYueModels();showError("Каталог недоступен",e.toString());});}
        });
    }
    private void chooseYueModel(int kind) {
        if(!requireStorage() || busy)return;
        refreshCatalogAndOpen(true,kind);
    }
    private void showYueModelPicker(int kind) {
        java.util.ArrayList<Models.Item> list=new java.util.ArrayList<>();
        if(yueSelected[kind]!=null)list.add(yueSelected[kind]);
        for(Models.Item item:yueCatalog)if(Models.yueKind(item.name)==kind &&
            (yueSelected[kind]==null || !item.name.equals(yueSelected[kind].name)))list.add(item);
        if(list.isEmpty()){Toast.makeText(this,UiText.pick(this,"Сначала обновите каталог YuE2","Refresh the YuE2 catalog first"),Toast.LENGTH_LONG).show();return;}
        LinearLayout rows=column();final android.app.Dialog[] dialog={null};
        for(Models.Item item:list){
            boolean present=new File(modelDir(),item.name).isFile() && new File(modelDir(),item.name).length()==item.size;
            LinearLayout row=column(); row.setPadding(dp(14),dp(14),dp(14),dp(14));
            row.setBackground(StudioUi.surface(this,yueSelected[kind]!=null && item.name.equals(yueSelected[kind].name) ? Color.rgb(52,40,82) : StudioUi.BG,16,true));
            row.addView(label(item.name,15,text,true));
            TextView info=label(String.format(Locale.ROOT,"%.2f GB  ·  ",item.size/1e9)+
                UiText.pick(this,present?"✓ На устройстве":"↓ Не скачана",present?"✓ On device":"↓ Not downloaded"),12,present?Color.rgb(113,220,169):muted,false);
            row.addView(info);
            if(yueSelected[kind]!=null && item.name.equals(yueSelected[kind].name))row.addView(label(UiText.pick(this,"Выбрана","Selected"),12,accent,true));
            row.setOnClickListener(v->{
                    if(busy)return;
                    saveYueModelChoice(kind,item);if(dialog[0]!=null)dialog[0].dismiss();
                });
            addModelActions(row,item,true,kind,info);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);rows.addView(row,p);
        }
        dialog[0]=StudioUi.showPanel(this,kind==0?"YuE2-3B":"YuE2 VAE",rows);
    }
    private void downloadYue(int kind) {
        if(!requireStorage() || busy)return;
        Models.Item item=yueSelected[kind];
        if(item==null){Toast.makeText(this,UiText.pick(this,"Сначала выберите модель","Select a model first"),Toast.LENGTH_LONG).show();return;}
        new android.app.AlertDialog.Builder(this)
            .setTitle(UiText.pick(this,"Скачать модель?","Download model?"))
            .setMessage(item.name+String.format(Locale.ROOT,"\n%.2f GB",item.size/1e9))
            .setNegativeButton(UiText.pick(this,"Отмена","Cancel"),null)
            .setPositiveButton(UiText.pick(this,"Скачать","Download"),(d,w)->{
                startModelDownload(item,true,null);
            }).show();
    }
    private void saveYueModelChoice(int kind,Models.Item item) {
        yueSelected[kind]=item;
        getSharedPreferences("yue_models",MODE_PRIVATE).edit().putString("name"+kind,item.name)
            .putLong("size"+kind,item.size).putString("sha"+kind,item.sha).apply();
        updateYueModels();
    }
    private void generateYue() {
        if(!requireStorage())return;
        if(busy || GenerationService.active){
            Toast.makeText(this,UiText.pick(this,"Дождитесь завершения текущей задачи","Wait for the current task to finish"),Toast.LENGTH_LONG).show();
            return;
        }
        String style=yueStyle.getText().toString().trim(), words=yueLyrics.getText().toString().trim();
        final String songTitle=yueTitle.getText().toString().trim();
        final String semanticTokens=yueSemanticTokens.getText().toString().trim(),sourceTokens=yueSourceTokens.getText().toString().trim();
        final int peakClip;final double sourceStart,sourceEnd;
        try{
            peakClip=Integer.parseInt(yuePeakClip.getText().toString().trim());
            sourceStart=Double.parseDouble(yueSourceStart.getText().toString().trim());
            sourceEnd=Double.parseDouble(yueSourceEnd.getText().toString().trim());
            if(peakClip<0 || peakClip>999 || !Double.isFinite(sourceStart) || !Double.isFinite(sourceEnd) ||
                sourceStart<0 || (sourceEnd!=-1 && sourceEnd<=sourceStart) ||
                (!semanticTokens.isEmpty() && !sourceTokens.isEmpty()) ||
                !validYueTokens(semanticTokens) || !validYueTokens(sourceTokens))throw new IllegalArgumentException();
        }catch(Exception e){showError("YuE2",UiText.pick(this,"Проверьте токены, границы источника и peak clip","Check tokens, source range and peak clip"));return;}
        final String outputFormat=(String)yueOutput.getSelectedItem();
        final int bitrate;
        try{bitrate=Integer.parseInt(yueBitrate.getText().toString().trim());if(bitrate<32 || bitrate>320)throw new IllegalArgumentException();}
        catch(Exception e){yueBitrate.setError("32–320");return;}
        final int batch;
        try{batch=Integer.parseInt(yueBatch.getText().toString().trim());if(batch<1 || batch>9)throw new IllegalArgumentException();}
        catch(Exception e){yueBatch.setError("1–9");return;}
        final int lmBatch;
        try{lmBatch=Integer.parseInt(yueLmBatch.getText().toString().trim());if(lmBatch<1 || lmBatch>9)throw new IllegalArgumentException();}
        catch(Exception e){yueLmBatch.setError("1–9");return;}
        if(lmBatch>1 && (!semanticTokens.isEmpty() || !sourceTokens.isEmpty())){
            yueLmBatch.setError(UiText.pick(this,"С заданными токенами доступен один план","Supplied tokens allow one LM plan"));return;
        }
        if(style.isEmpty()){yueStyle.setError(UiText.pick(this,"Опишите музыку","Describe the music"));return;}
        if(!Models.present(modelDir(),yueSelected)){
            showError("Нет моделей",UiText.pick(this,"Выберите и скачайте YuE2-3B и YuE2 VAE.","Select and download YuE2-3B and YuE2 VAE."));return;
        }
        final int seconds,steps;final long seed,lmSeed;final double cfg;
        try{
            seconds=Integer.parseInt(yueDuration.getText().toString().trim());
            steps=Integer.parseInt(yueSteps.getText().toString().trim());
            seed=Long.parseLong(yueSeed.getText().toString().trim());
            lmSeed=Long.parseLong(yueLmSeed.getText().toString().trim());
            cfg=Double.parseDouble(yueCfg.getText().toString().trim());
            if(seconds<1 || seconds>Integer.MAX_VALUE/48000 || steps<1 || seed < -1 || lmSeed < -1 ||
                !Double.isFinite(cfg) || Math.abs(cfg)>Float.MAX_VALUE)throw new IllegalArgumentException();
        }catch(Exception e){showError("Проверьте настройки",UiText.pick(this,
            "Длительность: 1–44739 секунд; шаги: от 1; seed: -1 или больше; CFG: конечное число.",
            "Duration: 1–44739 seconds; steps: at least 1; seed: -1 or greater; CFG: a finite number."));return;}
        final JSONObject[] sampling=new JSONObject[2];
        try {
            for(int stage=0;stage<2;stage++){
                double temperature=Double.parseDouble(yueSampling[stage][0].getText().toString());
                double topP=Double.parseDouble(yueSampling[stage][1].getText().toString());
                int topK=Integer.parseInt(yueSampling[stage][2].getText().toString());
                double penalty=Double.parseDouble(yueSampling[stage][3].getText().toString());
                int window=Integer.parseInt(yueSampling[stage][4].getText().toString());
                int min=Integer.parseInt(yueSampling[stage][5].getText().toString()), max=Integer.parseInt(yueSampling[stage][6].getText().toString());
                if(!Double.isFinite(temperature)||temperature<0||temperature>5||!Double.isFinite(topP)||topP<=0||topP>1||
                    topK<1||!Double.isFinite(penalty)||penalty<=0||window<1||window>100||min<0||max<1||min>max)throw new IllegalArgumentException();
                sampling[stage]=new JSONObject().put("temperature",temperature).put("top_p",topP).put("top_k",topK)
                    .put("repetition_penalty",penalty).put("penalty_window",window).put("min_tokens",min).put("max_tokens",max);
            }
        } catch(Exception e){showError("Проверьте настройки",UiText.pick(this,"Некорректные параметры сэмплирования","Invalid sampling parameters"));return;}
        saveYueSettings();
        final Models.Item backbone=yueSelected[0],vae=yueSelected[1];
        final String cot=(String)yueCot.getSelectedItem(), device=yueBackend.getSelectedItemPosition()==2?"HTP0":yueBackend.getSelectedItemPosition()==1?"Vulkan0":"CPU";
        final int cpuThreads=yueThreads.getSelectedItemPosition()+1;
        final int maxSeq,vaeCore,vaeHalo;
        try {
            maxSeq=Integer.parseInt(yueMaxSeq.getText().toString().trim());
            vaeCore=Integer.parseInt(yueVaeCore.getText().toString().trim());
            vaeHalo=Integer.parseInt(yueVaeHalo.getText().toString().trim());
            if(maxSeq<0 || vaeCore<0 || vaeHalo<0 || vaeCore>65536 || vaeHalo>65536)
                throw new IllegalArgumentException();
        } catch(Exception e) {
            showError("YuE2",UiText.pick(this,"Проверьте параметры памяти и VAE.","Check memory and VAE settings."));return;
        }
        final String lora=selectedLora(true);
        final org.json.JSONArray loraStack;
        try{
            loraStack=new org.json.JSONArray(yueExtraLoras.toString());
            java.util.HashSet<String> seen=new java.util.HashSet<>();
            for(int i=0;i<loraStack.length();i++){
                JSONObject entry=loraStack.getJSONObject(i);String name=entry.getString("name");
                if(name.isEmpty() || name.contains("/") || name.contains("\\") || !seen.add(name) ||
                    !Double.isFinite(entry.getDouble("scale")) || !new File(loraDir(true),name).exists())throw new IllegalArgumentException(name);
            }
            if(!lora.isEmpty() && !seen.add(lora))throw new IllegalArgumentException(lora);
        }catch(Exception e){showError("LoRA",UiText.pick(this,"Проверьте адаптеры: файл отсутствует или выбран повторно","Check adapters: missing file or duplicate selection")+": "+e.getMessage());return;}
        final double loraScale;
        try{loraScale=Double.parseDouble(yueLoraScale.getText().toString().trim());if(!Double.isFinite(loraScale))throw new IllegalArgumentException();}
        catch(Exception e){yueLoraScale.setError(UiText.pick(this,"Введите число","Enter a number"));return;}
        if(!lora.isEmpty() && !new File(loraDir(true),lora).exists()){
            showError("LoRA",UiText.pick(this,"Адаптер не найден","Adapter not found"));return;
        }
        final boolean limitedHtp="HTP0".equals(device) && android.os.Build.VERSION.SDK_INT>=31 &&
            "SM8650".equalsIgnoreCase(android.os.Build.SOC_MODEL);
        final String abc=yueAbc.getText().toString();
        final boolean saveLatents=yueSaveLatents.isChecked();
        final boolean noFlash=yueNoFlash.isChecked(),clampFp16=yueClamp.isChecked();
        final boolean keepLoaded=yueKeepLoaded.isChecked();
        clearSessionTracks();
        final LivePreviewSession preview;
        if (GenerationSettings.previewEnabled(this)) {
            for (WavePlayer player : batchPlayers) player.release();
            batchPlayers.clear();
            preview = new LivePreviewSession(this, lastTracks, batch * lmBatch, seconds);
            yueLiveSession = preview;
        } else {
            preview = null; yueLiveSession = null;
        }
        busy=true;stopRequested=false;generationStart=android.os.SystemClock.elapsedRealtime();
        yueRunning=true;
        yueGenerationBar.setVisibility(View.VISIBLE);
        yueStatus.setText(UiText.pick(this,"Проверка моделей…","Verifying models…"));
        yueConsole.setText("");
        yueProgressHandler.removeCallbacks(yueProgress);yueProgressHandler.post(yueProgress);
        final long started=generationStart;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        yueModelStatus.setText(UiText.pick(this,"Генерация YuE2…","Generating YuE2…"));
        Toast.makeText(this,UiText.pick(this,"Генерация YuE2 запущена","YuE2 generation started"),Toast.LENGTH_LONG).show();
        requestGenerationNotifications();
        GenerationService.submit(this,true,()->{
            boolean previewSucceeded = false;
            try{
                String base="yue2-"+System.currentTimeMillis();
                File logs=new File(publicRoot(),"logs");
                if(!logs.isDirectory()&&!logs.mkdirs())throw new java.io.IOException("Cannot create logs directory");
                File logFile=new File(logs,base+".log");
                try(FileOutputStream out=new FileOutputStream(logFile)){
                    String info="[Android] YuE2 start device="+device+" model="+backbone.name+" vae="+vae.name+
                        " threads="+cpuThreads+" duration="+seconds+" steps="+steps+"\n";
                    out.write(info.getBytes(StandardCharsets.UTF_8));out.getFD().sync();
                }
                for(Models.Item item:new Models.Item[]{backbone,vae}){
                    File model=new File(modelDir(),item.name);
                    String marker=item.sha+":"+model.length()+":"+model.lastModified();
                    android.content.SharedPreferences verified=getSharedPreferences("verified_models",MODE_PRIVATE);
                    if(!marker.equals(verified.getString(item.name,""))){
                        if(!Models.digest(model,s->{if(stopRequested)throw new java.util.concurrent.CancellationException();runOnUiThread(()->yueStatus.setText(s));},item.name).equals(item.sha))
                            throw new Exception("SHA-256 mismatch: "+item.name);
                        verified.edit().putString(item.name,marker).apply();
                    }
                }
                if(stopRequested || GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                File dir=new File(publicRoot(),"tracks");
                if(!dir.isDirectory()&&!dir.mkdirs())throw new java.io.IOException("Cannot create tracks directory");
                if("HTP0".equals(device)) {
                    prepareNpuLibraries();
                }
                File request=new File(dir,base+".request.json"),audio=new File(dir,base+(outputFormat.equals("mp3")?".mp3":".wav"));
                JSONObject json=new JSONObject().put("style",style).put("lyrics",words).put("duration",seconds)
                    .put("steps",steps).put("seed",seed).put("lm_seed",lmSeed).put("cot",cot)
                    .put("abc",abc).put("cfg_scale",cfg).put("output_format",outputFormat).put("mp3_bitrate",bitrate)
                    .put("synth_batch_size",batch).put("lm_batch_size",lmBatch);
                json.put("peak_clip",peakClip).put("semantic_tokens",semanticTokens).put("source_tokens",sourceTokens)
                    .put("source_start",sourceStart).put("source_end",sourceEnd);
                json.put("abc_sampling",sampling[0]).put("semantic_sampling",sampling[1]);
                if(!lora.isEmpty())loraStack.put(new JSONObject().put("name",lora).put("scale",loraScale));
                if(loraStack.length()>0)json.put("adapters",loraStack);
                try(FileOutputStream out=new FileOutputStream(request)){out.write(json.toString(2).getBytes(StandardCharsets.UTF_8));}
                runOnUiThread(()->yueStatus.setText(UiText.pick(this,"Генерация YuE2…","Generating YuE2…")));
                YueEngine.setThreads(cpuThreads);
                java.util.ArrayList<String> args=new java.util.ArrayList<>(java.util.Arrays.asList(
                    "--model",new File(modelDir(),backbone.name).getAbsolutePath(),
                    "--vae",new File(modelDir(),vae.name).getAbsolutePath(),"--request",request.getAbsolutePath(),
                    "--device",device,"--out",audio.getAbsolutePath(),"--vae-core",String.valueOf(vaeCore==0?("HTP0".equals(device)?256:128):vaeCore),"--vae-halo",String.valueOf(vaeHalo)));
                // v75 FastRPC has a smaller mapping budget; full model context exhausts it.
                if(maxSeq>0 || limitedHtp){args.add("--max-seq");args.add(String.valueOf(maxSeq>0?maxSeq:seconds>120?9216:8192));}
                if(loraStack.length()>0){args.add("--adapters");args.add(loraDir(true).getAbsolutePath());}
                if(saveLatents){args.add("--latent");args.add(new File(dir,base+".vae").getAbsolutePath());}
                java.util.Collections.addAll(args,"--score",new File(dir,base+".abc").getAbsolutePath(),
                    "--tokens",new File(dir,base+".csv").getAbsolutePath());
                if(noFlash)args.add("--no-fa");
                if(clampFp16)args.add("--clamp-fp16");
                if(keepLoaded)args.add("--keep-loaded");
                YueEngine.setPreviewPath(preview == null ? "" : preview.prefix.getAbsolutePath());
                int result=YueEngine.run(args.toArray(new String[0]),logFile.getAbsolutePath());
                if(stopRequested || GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                if(result!=0)throw new Exception("YuE2 engine error "+result);
                JSONObject metadata=new JSONObject(json.toString()).put("caption",style).put("title",songTitle.isEmpty()?base:songTitle)
                    .put("family","YuE2").put("backend",device).put("cpu_threads",cpuThreads).put("model",backbone.name).put("vae",vae.name)
                    .put("generation_seconds",(android.os.SystemClock.elapsedRealtime()-started)/1000);
                metadata.put("max_seq",maxSeq).put("vae_core",vaeCore).put("vae_halo",vaeHalo)
                    .put("no_flash",noFlash).put("clamp_fp16",clampFp16).put("save_latents",saveLatents)
                    .put("keep_loaded",keepLoaded);
                org.json.JSONArray results=new org.json.JSONArray();
                for(int n=0;n<lmBatch*batch;n++){
                    int i=n/batch,j=n%batch;
                    File song=lmBatch*batch==1?audio:new File(dir,base+i+j+(outputFormat.equals("mp3")?".mp3":".wav"));
                    if(!song.isFile() || song.length()<=44)throw new Exception("YuE2 output missing: "+song.getName());
                    JSONObject songMeta=new JSONObject(metadata.toString()).put("lm_batch_index",i).put("batch_index",j);
                    try(FileOutputStream out=new FileOutputStream(song.getPath()+".meta.json")){out.write(songMeta.toString(2).getBytes(StandardCharsets.UTF_8));}
                    results.put(song.getAbsolutePath());
                }
                getSharedPreferences("tracks",MODE_PRIVATE).edit().putString("last",results.getString(0)).putString("last_batch",results.toString()).apply();
                sessionTracks=results.toString();
                previewSucceeded = true;
                runOnUiThread(()->{yueConsole.setText(YueEngine.logTail());yueRunning=false;yueGenerationBar.setVisibility(View.GONE);yueProgressHandler.removeCallbacks(yueProgress);
                    yueTime.setText(UiText.pick(this,"Общее время: ","Total time: ")+formatTime((android.os.SystemClock.elapsedRealtime()-started)/1000));
                    yueStatus.setText(UiText.pick(this,"Песня готова","Song ready"));busy=false;generationStart=0;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    updateLastPlayer();Toast.makeText(this,UiText.pick(this,"Песня YuE2 готова","YuE2 song ready"),Toast.LENGTH_LONG).show();});
            }catch(Throwable e){
                GenerationService.failure=e.toString();
                if(GenerationService.cancelled)stopRequested=true;
                runOnUiThread(()->{yueRunning=false;yueGenerationBar.setVisibility(View.GONE);yueProgressHandler.removeCallbacks(yueProgress);
                    yueTime.setText(UiText.pick(this,"Общее время: ","Total time: ")+formatTime((android.os.SystemClock.elapsedRealtime()-started)/1000));
                    try{yueConsole.setText(YueEngine.logTail());}catch(Throwable ignored){}
                    yueStatus.setText(UiText.pick(this,stopRequested?"Остановлено":"Ошибка",stopRequested?"Stopped":"Error"));
                    busy=false;generationStart=0;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    if(stopRequested || e instanceof java.util.concurrent.CancellationException)
                        Toast.makeText(this,UiText.pick(this,"Генерация остановлена","Generation stopped"),Toast.LENGTH_LONG).show();
                    else showError("Ошибка генерации",e.toString());});
            } finally {
                YueEngine.setPreviewPath("");
                final boolean ok = previewSucceeded;
                if (preview != null) runOnUiThread(() -> { preview.finish(ok); updateLastPlayer(); });
            }
        });
    }
    private static boolean validYueTokens(String value) {
        if(value.isEmpty())return true;
        boolean digits=false;
        for(int i=0;i<value.length();i++) {
            char c=value.charAt(i);
            if(c>='0' && c<='9')digits=true;
            else if(c==',') {
                if(!digits)return false;
                digits=false;
            } else if(!Character.isWhitespace(c))return false;
        }
        return digits;
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(focused) StudioUi.immersive(getWindow());
    }
    private void languageSettings() {
        if (busy) {
            Toast.makeText(this, UiText.pick(this, "Смена языка доступна после завершения текущей задачи.", "Change language after the current task finishes."), Toast.LENGTH_LONG).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle(UiText.pick(this, "Настройки · Язык", "Settings · Language"))
            .setSingleChoiceItems(new String[]{"Русский", "English"}, UiText.english(this) ? 1 : 0, (dialog, which) -> {
                boolean english = which == 1;
                dialog.dismiss();
                if (english == UiText.english(this)) return;
                saveSettings();
                getSharedPreferences("ui", MODE_PRIVATE).edit().putString("language", english ? "en" : "ru").apply();
                recreate();
            }).setNegativeButton(UiText.pick(this, "Закрыть", "Close"), null).show();
    }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    TextView label(String value, int size, int color, boolean bold) {
        TextView v = new TextView(this) {
            @Override public void setText(CharSequence value, TextView.BufferType type) {
                super.setText(this == generationConsole || value instanceof android.text.Spanned
                    ? value : UiText.translate(MainActivity.this, value), type);
            }
        };
        v.setText(value); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }
    void gap(LinearLayout parent, int height) {
        View v = new View(this); parent.addView(v, new LinearLayout.LayoutParams(1, dp(height)));
    }
    LinearLayout column() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); return c;
    }
    LinearLayout card() {
        return StudioUi.card(this);
    }
    TextView button(String title, boolean primary, View.OnClickListener click) {
        TextView b = label(title, 15, primary ? Color.WHITE : text, true);
        b.setGravity(Gravity.CENTER); b.setPadding(dp(16), dp(15), dp(16), dp(15));
        b.setBackground(shape(primary ? accent : Color.rgb(43, 41, 58), 14));
        b.setOnClickListener(click); return b;
    }
    EditText input(String hint, int lines) {
        EditText e = new EditText(this);
        e.setTextColor(text); e.setHintTextColor(muted); e.setTextSize(15);
        e.setGravity(Gravity.TOP); e.setSingleLine(false); e.setMinLines(lines);
        e.setPadding(dp(14), dp(14), dp(14), dp(14));
        e.setBackground(shape(Color.rgb(16, 16, 27), 12)); e.setHint(UiText.translate(this, hint));
        return e;
    }
    private void showStudio() {
        ScrollView scroll = new ScrollView(this) {
            @Override public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect rectangle, boolean immediate) {
                return !updatingConsole && super.requestChildRectangleOnScreen(child, rectangle, immediate);
            }
            @Override public void requestChildFocus(View child, View focused) {
                if (!updatingConsole) super.requestChildFocus(child, focused);
            }
        };
        scroll.setFillViewport(true);
        studioScroll=scroll;
        scroll.setBackgroundColor(bg);
        content = column(); StudioUi.pagePadding(this,content);
        scroll.addView(content);
        LinearLayout screen = column(); screen.setBackgroundColor(bg);
        setContentView(screen);
        LinearLayout navigation = new LinearLayout(this);
        String[] tabTitles = {UiText.pick(this, "Модели", "Models"), UiText.pick(this, "Генерация", "Generate"),
            UiText.pick(this, "Библиотека", "Library"), UiText.pick(this, "Настройки", "Settings")};
        for (int i = 0; i < tabs.length; i++) {
            final int tab = i;
            tabs[i] = button(tabTitles[i], i == activeTab, v -> selectTab(tab));
            StudioUi.tab(this,tabs[i],i==activeTab);
            navigation.addView(tabs[i], new LinearLayout.LayoutParams(0, -2, 1));
        }
        navigation.setPadding(dp(8), dp(8), dp(8), dp(8));
        // Keep the toolbar below camera cutouts even while system bars are hidden.
        int statusBarId=getResources().getIdentifier("status_bar_height","dimen","android");
        final int fallbackTop=statusBarId>0 ? getResources().getDimensionPixelSize(statusBarId) : dp(24);
        navigation.setPadding(dp(8),dp(8)+fallbackTop,dp(8),dp(8));
        navigation.setOnApplyWindowInsetsListener((view,insets)->{
            int top=fallbackTop;
            if(android.os.Build.VERSION.SDK_INT>=28 && insets.getDisplayCutout()!=null)
                top=Math.max(top,insets.getDisplayCutout().getSafeInsetTop());
            if(android.os.Build.VERSION.SDK_INT>=30)
                top=Math.max(top,insets.getInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars()).top);
            view.setPadding(dp(8),dp(8)+top,dp(8),dp(8));
            return insets;
        });
        screen.addView(navigation);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        libraryPage=new LibraryPage(this);
        libraryPage.view.setVisibility(View.GONE);
        screen.addView(libraryPage.view,new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout eyebrow = StudioUi.brand(this);
        content.addView(eyebrow,new LinearLayout.LayoutParams(-1,-2)); gap(content, 16);

        familySelector = card();
        familySelector.addView(label(UiText.pick(this,"СЕМЕЙСТВО МОДЕЛЕЙ","MODEL FAMILY"),12,accent,true));
        gap(familySelector,8);
        LinearLayout familyButtons = new LinearLayout(this);
        familyButtons.setOrientation(LinearLayout.VERTICAL);
        TextView aceButton = button("ACE-Step 1.5",!yueFamily && !levoFamily && !miniMaxFamily && !heartMuLaFamily,v -> setFamily(false));
        TextView yueButton = button("YuE2",yueFamily && !levoFamily && !miniMaxFamily && !heartMuLaFamily,v -> setFamily(true));
        TextView levoButton=button("LeVo 2",levoFamily && !miniMaxFamily && !heartMuLaFamily,v -> {
            if(busy || GenerationService.active)return;
            if(levoFamily && !miniMaxFamily && !heartMuLaFamily)return;
            clearSessionTracks();
            saveSettings();if(levoPage!=null)levoPage.save();
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_levo2",true).putBoolean("family_minimax",false).putBoolean("family_heartmula",false).apply();
            recreate();
        });
        TextView miniMaxButton=button("MiniMax Music 3",miniMaxFamily && !heartMuLaFamily,v->{
            if(busy||GenerationService.active)return;
            clearSessionTracks();
            saveSettings();
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_minimax",true)
                .putBoolean("family_levo2",false).putBoolean("family_yue2",false).putBoolean("family_heartmula",false).apply();
            recreate();
        });
        miniMaxButton.setContentDescription("MiniMax Music 3");
        TextView heartMuLaButton=button("HeartMuLa",heartMuLaFamily,v->{
            if(busy||GenerationService.active||heartMuLaFamily)return;
            clearSessionTracks();
            saveSettings();
            getSharedPreferences("ui",MODE_PRIVATE).edit().putBoolean("family_heartmula",true)
                .putBoolean("family_minimax",false).putBoolean("family_levo2",false).putBoolean("family_yue2",false).apply();
            recreate();
        });
        TextView[] familyChoices={aceButton,yueButton,levoButton,miniMaxButton,heartMuLaButton};
        LinearLayout familyRow=null;
        for(int i=0;i<familyChoices.length;i++){
            if(i%3==0){
                familyRow=new LinearLayout(this);
                LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2);
                if(i>0)rowParams.topMargin=dp(6);
                familyButtons.addView(familyRow,rowParams);
            }
            TextView choice=familyChoices[i];
            choice.setSingleLine(true);
            choice.setPadding(dp(4),0,dp(4),0);
            choice.setTextSize(14);
            choice.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(50),1);
            if(i%3>0)params.leftMargin=dp(6);
            familyRow.addView(choice,params);
        }
        familySelector.addView(familyButtons); content.addView(familySelector); gap(content,12);
        levoPage=new LevoPage(this);
        content.addView(levoPage.modelsView);content.addView(levoPage.generationView);
        miniMaxPage=new MiniMaxPage(this);
        content.addView(miniMaxPage.modelsView);content.addView(miniMaxPage.generationView);
        heartMuLaPage=new HeartMuLaPage(this);
        content.addView(heartMuLaPage.modelsView);content.addView(heartMuLaPage.generationView);

        LinearLayout ym = card(); yueModelsPage=ym;
        yueModelStatus=label("",13,muted,false);ym.addView(yueModelStatus);
        ym.addView(button(UiText.pick(this,"Обновить каталог моделей","Refresh model catalog"),false,v->loadYueCatalog()));
        for(int i=0;i<2;i++){
            final int kind=i;gap(ym,22);
            ym.addView(label(i==0 ? UiText.pick(this,"ОСНОВНАЯ МОДЕЛЬ · YuE2-3B","BACKBONE · YuE2-3B") : "VAE",12,accent,true));
            gap(ym,8);
            yueChoiceButtons[i]=modelChoice(v->chooseYueModel(kind));ym.addView(yueChoiceButtons[i]);
            gap(ym,6);yueDownloadButtons[i]=modelDownloadAction(UiText.pick(this,"↓ Скачать выбранную модель","↓ Download selected model"),()->yueSelected[kind]==null?"":yueSelected[kind].name,v->downloadYue(kind));
            ym.addView(yueDownloadButtons[i]);
            gap(ym,6);ym.addView(button(UiText.pick(this,"Импортировать GGUF","Import GGUF"),false,v->pickModels(true,kind)));
        }
        updateYueModels();
        content.addView(ym);
        LinearLayout yg = card(); yueGenerationPage=yg;
        yg.addView(label(UiText.pick(this,"Генерация YuE2","YuE2 generation"),22,text,true)); gap(yg,10);
        yg.addView(generationLabel("Название трека","Track title"));gap(yg,8);
        yueTitle=input(UiText.pick(this,"Название песни","Song title"),1);yueTitle.setSingleLine(true);yg.addView(yueTitle);gap(yg,GENERATION_SECTION_GAP_DP);
        yueStyle=input(UiText.pick(this,"Опишите музыку","Describe the music"),3); generationField(yg,"Описание","Description",yueStyle);
        yueLyrics=input("[Verse]…",4); generationField(yg,"Текст песни","Lyrics",yueLyrics);
        gap(yg,8);yg.addView(lyricTags(yueLyrics,true));gap(yg,GENERATION_SECTION_GAP_DP);
        yueDuration=numberInput("Duration (s)","30",false);generationField(yg,"Длительность (сек)","Duration (seconds)",yueDuration);
        yueSteps=numberInput("Steps","3",false);generationField(yg,"Шаги генерации","Generation steps",yueSteps);
        yueSeed=numberInput("Seed","-1",true);generationField(yg,"Seed","Seed",yueSeed);
        yueLmSeed=numberInput("LM seed","-1",true);generationField(yg,"LM seed","LM seed",yueLmSeed);
        yueCfg=numberInput("CFG (-1 = default)","-1",true);generationField(yg,"CFG scale","CFG scale",yueCfg);
        yueAbc=input(UiText.pick(this,"Партитура ABC (необязательно)","ABC score (optional)"),4);
        generationField(yg,"Партитура ABC","ABC score",yueAbc);
        yueAbc.setMinHeight(dp(110));yueAbc.setMaxHeight(dp(110));
        yueAbc.setVerticalScrollBarEnabled(true);
        yueAbc.setOnTouchListener((view,event)->{
            int action=event.getActionMasked();
            if(action==android.view.MotionEvent.ACTION_DOWN || action==android.view.MotionEvent.ACTION_MOVE)
                view.getParent().requestDisallowInterceptTouchEvent(true);
            else if(action==android.view.MotionEvent.ACTION_UP || action==android.view.MotionEvent.ACTION_CANCEL)
                view.getParent().requestDisallowInterceptTouchEvent(false);
            return false;
        });
        TextView expandAbc=button(UiText.pick(this,"Развернуть партитуру ▾","Expand score ▾"),false,null);
        expandAbc.setOnClickListener(v->{
            boolean expand=yueAbc.getMaxHeight()<=dp(110);
            yueAbc.setMaxHeight(dp(expand?400:110));
            expandAbc.setText(UiText.pick(this,expand?"Свернуть партитуру ▴":"Развернуть партитуру ▾",
                expand?"Collapse score ▴":"Expand score ▾"));
            yueAbc.requestLayout();
        });
        yg.addView(expandAbc);gap(yg,8);
        yg.addView(button(UiText.pick(this,"Показать ноты","View music notation"),false,v->
            ScorePreview.show(this,yueAbc.getText().toString(),value->{yueAbc.setText(value);saveYueSettings();})));
        gap(yg,GENERATION_SECTION_GAP_DP);
        yueAudioTools=new YueAudioTools(this);
        yueAudioToolsButton=button(UiText.pick(this,"Аудиоинструменты YuE2","YuE2 audio tools"),false,v->yueAudioTools.show());
        yg.addView(yueAudioToolsButton);updateYueAudioToolsButton();
        gap(yg,GENERATION_SECTION_GAP_DP);
        yueCot=new Spinner(this);ArrayAdapter<String> cotAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"full","melody","off"});
        cotAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);yueCot.setAdapter(cotAdapter);
        generationField(yg,"Планирование партитуры","Score planning",yueCot);
        yueBackend=new Spinner(this);ArrayAdapter<String> yb=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,backendOptions());
        yb.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);yueBackend.setAdapter(yb);
        generationField(yg,"Вычислительный бэкенд","Compute backend",yueBackend);
        int yueCores=Math.max(1,Runtime.getRuntime().availableProcessors());
        String[] yueThreadOptions=new String[yueCores];
        for(int i=0;i<yueCores;i++)yueThreadOptions[i]=(i+1)+" "+UiText.pick(this,"потоков","threads");
        yueThreads=new Spinner(this);ArrayAdapter<String> yt=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,yueThreadOptions);
        yt.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);yueThreads.setAdapter(yt);
        generationField(yg,"Потоки CPU","CPU threads",yueThreads);
        yueOutput=optionSpinner(OUTPUT_FORMATS,getSharedPreferences("yue_settings",MODE_PRIVATE).getString("output_format","wav16"));
        yueBitrate=numberInput("128",getSharedPreferences("yue_settings",MODE_PRIVATE).getString("mp3_bitrate","128"),false);
        generationField(yg,"Формат сохранения","Output format",yueOutput);
        generationField(yg,"Битрейт MP3 (кбит/с)","MP3 bitrate (kbps)",yueBitrate);
        yuePeakClip=numberInput("10",getSharedPreferences("yue_settings",MODE_PRIVATE).getString("peak_clip","10"),false);
        generationField(yg,"Peak clip (0–999)","Peak clip (0–999)",yuePeakClip);
        yueBatch=numberInput("1",getSharedPreferences("yue_settings",MODE_PRIVATE).getString("synth_batch_size","1"),false);
        generationField(yg,"Количество вариаций","Number of variations",yueBatch);
        yueLmBatch=numberInput("1",getSharedPreferences("yue_settings",MODE_PRIVATE).getString("lm_batch_size","1"),false);
        generationField(yg,"Количество планов LM","Number of LM plans",yueLmBatch);
        yg.addView(label(UiText.pick(this,
            "Каждый план требует отдельного KV-кэша. Длительность также ограничивается контекстом модели и лимитом токенов.",
            "Each plan needs its own KV cache. Duration is also limited by model context and the token budget."),12,muted,false));
        gap(yg,GENERATION_SECTION_GAP_DP);
        addLoraControls(yg,true);
        android.content.SharedPreferences ys=getSharedPreferences("yue_settings",MODE_PRIVATE);
        yueSaveLatents=experimentCheck(yg,UiText.pick(this,"Сохранять аудиолатенты (.vae)","Save audio latents (.vae)"),
            ys.getBoolean("save_latents",false));
        String[] samplingNames={"Temperature","Top P","Top K","Repetition penalty","Penalty window","Min tokens","Max tokens"};
        LinearLayout samplingPanel=column();samplingPanel.setVisibility(View.GONE);
        samplingPanel.setPadding(0,dp(GENERATION_SECTION_GAP_DP),0,0);
        gap(yg,GENERATION_SECTION_GAP_DP);
        yg.addView(button(UiText.pick(this,"Дополнительные параметры ▾","Advanced parameters ▾"),false,v->
            samplingPanel.setVisibility(samplingPanel.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE)));
        yg.addView(samplingPanel);
        yueMaxSeq=numberInput("0",ys.getString("max_seq","0"),false);
        yueVaeCore=numberInput("0",ys.getString("vae_core","0"),false);
        yueVaeHalo=numberInput("16",ys.getString("vae_halo","16"),false);
        generationField(samplingPanel,"Контекст KV (0 — авто)","KV context (0 = auto)",yueMaxSeq);
        generationField(samplingPanel,"Размер блока VAE (0 — авто)","VAE tile size (0 = auto)",yueVaeCore);
        generationField(samplingPanel,"Перекрытие блока VAE","VAE tile halo",yueVaeHalo);
        yueNoFlash=experimentCheck(samplingPanel,UiText.pick(this,"Отключить Flash Attention","Disable Flash Attention"),ys.getBoolean("no_flash",false));
        yueClamp=experimentCheck(samplingPanel,UiText.pick(this,"Ограничить активации диапазоном FP16","Clamp activations to FP16 range"),ys.getBoolean("clamp_fp16",false));
        yueKeepLoaded=experimentCheck(samplingPanel,UiText.pick(this,"Оставлять модели в памяти","Keep models loaded"),ys.getBoolean("keep_loaded",false));
        samplingPanel.addView(label(UiText.pick(this,"Требует памяти для всех моделей одновременно. При нехватке памяти Android может закрыть приложение.",
            "Requires memory for all models at once. Android may close the app if memory runs out."),12,muted,false));
        gap(samplingPanel,12);
        samplingPanel.addView(button(UiText.pick(this,"Выгрузить модели YuE2","Unload YuE2 models"),false,v->unloadYueModels()));
        gap(samplingPanel,GENERATION_SECTION_GAP_DP);
        yueSemanticTokens=input("1,2,3,…",3);
        yueSourceTokens=input("1,2,3,…",3);
        android.text.InputFilter wrapTokens=(source,start,end,dest,dstart,dend)->{
            StringBuilder result=new StringBuilder(end-start+32);
            int column=0;
            for(int i=start;i<end;i++) {
                char c=source.charAt(i);
                result.append(c);
                if(c=='\n' || c=='\r')column=0;
                else if(++column>=120 && c==','){result.append('\n');column=0;}
            }
            return result.toString();
        };
        yueSemanticTokens.setFilters(new android.text.InputFilter[]{wrapTokens});
        yueSourceTokens.setFilters(new android.text.InputFilter[]{wrapTokens});
        yueSourceStart=numberInput("0","0",true);yueSourceEnd=numberInput("-1","-1",true);
        android.content.SharedPreferences tokenPrefs=getSharedPreferences("yue_settings",MODE_PRIVATE);
        yueSemanticTokens.setText(tokenPrefs.getString("semantic_tokens",""));
        yueSourceTokens.setText(tokenPrefs.getString("source_tokens",""));
        yueSourceStart.setText(tokenPrefs.getString("source_start","0"));yueSourceEnd.setText(tokenPrefs.getString("source_end","-1"));
        generationField(samplingPanel,"Готовые семантические токены","Precomputed semantic tokens",yueSemanticTokens);
        generationField(samplingPanel,"Токены источника для продолжения","Source tokens for continuation",yueSourceTokens);
        generationField(samplingPanel,"Начало источника (сек)","Source start (seconds)",yueSourceStart);
        generationField(samplingPanel,"Конец источника (сек; -1 = конец)","Source end (seconds; -1 = end)",yueSourceEnd);
        for(int stage=0;stage<2;stage++){
            if(stage>0)gap(samplingPanel,GENERATION_SECTION_GAP_DP);
            samplingPanel.addView(label(stage==0?UiText.pick(this,"ПАРАМЕТРЫ ПАРТИТУРЫ","SCORE SAMPLING"):UiText.pick(this,"ПАРАМЕТРЫ СЕМАНТИКИ","SEMANTIC SAMPLING"),11,accent,true));
            for(int i=0;i<SAMPLING_KEYS.length;i++){
                yueSampling[stage][i]=numberInput(samplingNames[i],ys.getString("sampling_"+stage+"_"+SAMPLING_KEYS[i],SAMPLING_DEFAULTS[stage][i]),true);
                generationField(samplingPanel,samplingNames[i],samplingNames[i],yueSampling[stage][i]);
            }
        }
        yueTitle.setText(ys.getString("title",""));yueStyle.setText(ys.getString("style",""));yueLyrics.setText(ys.getString("lyrics",""));
        yueDuration.setText(ys.getString("duration","30"));yueSteps.setText(ys.getString("steps","3"));yueSeed.setText(ys.getString("seed","-1"));
        yueLmSeed.setText(ys.getString("lm_seed","-1"));yueCfg.setText(ys.getString("cfg_scale","-1"));yueAbc.setText(ys.getString("abc",""));
        yueCot.setSelection(Math.max(0,Math.min(2,ys.getInt("cot",0))));yueBackend.setSelection(Math.max(0,Math.min(2,ys.getInt("backend",0))));
        yueThreads.setSelection(Math.max(0,Math.min(yueCores-1,ys.getInt("threads",8)-1)));
        gap(yg,GENERATION_SECTION_GAP_DP);
        yg.addView(button(UiText.pick(this,"Сброс по умолчанию","Reset to defaults"),false,v->{
            yueDuration.setText("30");yueSteps.setText("3");yueSeed.setText("-1");yueLmSeed.setText("-1");yueCfg.setText("-1");yueAbc.setText("");yueCot.setSelection(0);
            yueLora.setSelection(0);yueLoraScale.setText("1");
            while(yueExtraLoras.length()>0)yueExtraLoras.remove(0);renderYueLoraStack();saveYueLoraStack();
            yueLmBatch.setText("1");yueBatch.setText("1");
            yuePeakClip.setText("10");yueSemanticTokens.setText("");yueSourceTokens.setText("");
            yueSourceStart.setText("0");yueSourceEnd.setText("-1");
            yueMaxSeq.setText("0");yueVaeCore.setText("0");yueVaeHalo.setText("16");
            yueNoFlash.setChecked(false);yueClamp.setChecked(false);yueSaveLatents.setChecked(false);
            yueKeepLoaded.setChecked(false);
            for(int stage=0;stage<2;stage++)for(int i=0;i<SAMPLING_KEYS.length;i++)yueSampling[stage][i].setText(SAMPLING_DEFAULTS[stage][i]);
            yueBackend.setSelection(0);yueThreads.setSelection(Math.min(7,yueThreads.getCount()-1));saveYueSettings();
        }));
        gap(yg,GENERATION_SECTION_GAP_DP);yg.addView(button(UiText.pick(this,"✦ Сгенерировать YuE2","✦ Generate YuE2"),true,v->generateYue()));
        gap(yg,GENERATION_SECTION_GAP_DP);yg.addView(button(UiText.pick(this,"■ Остановить","■ Stop"),false,v->{if(yueRunning || GenerationService.active){stopRequested=true;yueStatus.setText(UiText.pick(this,"Остановка…","Stopping…"));GenerationService.cancelJob();}}));
        gap(yg,12);yg.addView(label(UiText.pick(this,"СОСТОЯНИЕ ГЕНЕРАЦИИ","GENERATION STATUS"),11,muted,true));
        yueStatus=label(UiText.pick(this,"Ожидание запуска","Ready"),14,text,true);yg.addView(yueStatus);
        yueGenerationBar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        yueGenerationBar.setIndeterminate(true);yueGenerationBar.setVisibility(View.GONE);yg.addView(yueGenerationBar);
        yueTime=label(UiText.pick(this,"Общее время: —","Total time: —"),13,muted,false);yg.addView(yueTime);
        gap(yg,8);yg.addView(label(UiText.pick(this,"КОНСОЛЬ ДВИЖКА","ENGINE CONSOLE"),11,muted,true));
        EngineConsole sharedYueConsole=new EngineConsole(this,touching->yueConsoleTouching=touching);
        yueConsoleScroll=sharedYueConsole;yueConsole=sharedYueConsole.text;
        yg.addView(yueConsoleScroll,new LinearLayout.LayoutParams(-1,dp(160)));
        content.addView(yg);

        LinearLayout modelCard = card();
        modelsPage = modelCard;
        modelStatus = label("", 14, text, false); modelCard.addView(modelStatus);
        modelCard.addView(button(UiText.pick(this, "Обновить каталог моделей", "Refresh model catalog"), false, v -> loadCatalog()));
        for (int i = 0; i < 4; i++) {
            final int kind = i;
            gap(modelCard, 22);
            String[] categories={UiText.pick(this,"ЯЗЫКОВАЯ МОДЕЛЬ · LM","LANGUAGE MODEL · LM"),
                UiText.pick(this,"ТЕКСТОВЫЙ ЭНКОДЕР","TEXT ENCODER"),"DiT","VAE"};
            modelCard.addView(label(categories[i],12,accent,true));gap(modelCard,8);
            modelChoices[i] = modelChoice(v -> chooseIndependentModel(kind));
            modelCard.addView(modelChoices[i]);
            gap(modelCard, 5);
            aceDownloadButtons[i]=modelDownloadAction(UiText.pick(this, "↓ Скачать выбранную модель", "↓ Download selected model"),()->selected[kind].name,
                v -> downloadModels(new Models.Item[]{selected[kind]}));
            modelCard.addView(aceDownloadButtons[i]);
            gap(modelCard,5);
            modelCard.addView(button(UiText.pick(this,"Импортировать GGUF","Import GGUF"),false,v->pickModels(false,kind)));
        }
        content.addView(modelCard); updateModels(); gap(content, 18);

        LinearLayout create = card();
        generationPage = create;
        create.addView(label(UiText.pick(this,"Генерация ACE-Step","ACE-Step generation"),22,text,true)); gap(create,10);
        aceTask=new Spinner(this);
        String[] taskLabels={UiText.pick(this,"Текст → музыка","Text → music"),"Cover","Cover (no FSQ)","Repaint","Lego","Extract","Complete"};
        ArrayAdapter<String> taskAdapter=new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,taskLabels){
            @Override public boolean areAllItemsEnabled(){return false;}
            @Override public boolean isEnabled(int position){return aceTaskSupported(position);}
            @Override public View getDropDownView(int position,View convertView,android.view.ViewGroup parent){
                TextView row=(TextView)super.getDropDownView(position,convertView,parent);
                boolean supported=isEnabled(position);
                row.setEnabled(supported);
                row.setAlpha(supported?1f:.4f);
                row.setText(taskLabels[position]+(supported?"":UiText.pick(MainActivity.this,
                    " — нужна Base DiT"," — requires Base DiT")));
                return row;
            }
        };
        taskAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);aceTask.setAdapter(taskAdapter);
        generationField(create,"Режим генерации","Generation mode",aceTask);
        aceAudioPanel=column();aceCoverPanel=column();aceRegionPanel=column();aceTrackPanel=column();
        aceSourceLabel=label(UiText.pick(this,"Аудио не выбрано","No audio selected"),13,muted,false);
        aceAudioPanel.addView(aceSourceLabel);gap(aceAudioPanel,8);
        aceAudioPanel.addView(button(UiText.pick(this,"Выбрать исходное аудио (WAV/MP3/FLAC)","Select source audio (WAV/MP3/FLAC)"),false,v->{
            if(busy || GenerationService.active)return;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"),PICK_ACE_AUDIO);
        }));gap(aceAudioPanel,GENERATION_SECTION_GAP_DP);
        aceCoverStrength=numberInput("1","1",true);aceCoverNoise=numberInput("0","0",true);
        generationField(aceCoverPanel,"Сила кавера","Cover strength",aceCoverStrength);
        generationField(aceCoverPanel,"Сила шума кавера","Cover noise strength",aceCoverNoise);
        aceRegionStart=numberInput("0","0",true);aceRegionEnd=numberInput("-1","-1",true);
        generationField(aceRegionPanel,"Начало области (сек)","Region start (seconds)",aceRegionStart);
        generationField(aceRegionPanel,"Конец области (сек; -1 = конец)","Region end (seconds; -1 = end)",aceRegionEnd);
        aceTrack=input("vocals, drums, guitar…",1);
        generationField(aceTrackPanel,"Инструмент или дорожка","Instrument or stem",aceTrack);
        create.addView(aceAudioPanel);create.addView(aceCoverPanel);create.addView(aceRegionPanel);create.addView(aceTrackPanel);
        aceReferenceLabel=label(UiText.pick(this,"Референс тембра не выбран","No timbre reference selected"),13,muted,false);
        create.addView(aceReferenceLabel);gap(create,8);
        create.addView(button(UiText.pick(this,"Выбрать референс тембра","Select timbre reference"),false,v->{
            if(!busy && !GenerationService.active)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"),PICK_ACE_REFERENCE);
        }));gap(create,8);
        create.addView(button(UiText.pick(this,"Убрать референс тембра","Clear timbre reference"),false,v->{
            aceReference=null;aceReferenceSuffix=null;
            aceReferenceLabel.setText(UiText.pick(this,"Референс тембра не выбран","No timbre reference selected"));
        }));gap(create,GENERATION_SECTION_GAP_DP);
        aceTask.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(android.widget.AdapterView<?> p){}
            public void onItemSelected(android.widget.AdapterView<?> p,View v,int position,long id){
                if(!aceTaskSupported(position)){aceTask.setSelection(0);return;}
                aceAudioPanel.setVisibility(position>0?View.VISIBLE:View.GONE);
                aceCoverPanel.setVisibility(position==1 || position==2?View.VISIBLE:View.GONE);
                aceRegionPanel.setVisibility(position==3 || position==4?View.VISIBLE:View.GONE);
                aceTrackPanel.setVisibility(position>=4?View.VISIBLE:View.GONE);
            }
        });
        updateAceTaskAvailability();
        create.addView(generationLabel("Название трека","Track title"));gap(create,8);
        aceTitle=input(UiText.pick(this,"Название песни","Song title"),1);aceTitle.setSingleLine(true);
        aceTitle.setText(getSharedPreferences("draft",MODE_PRIVATE).getString("title",""));create.addView(aceTitle);gap(create,GENERATION_SECTION_GAP_DP);
        create.addView(generationLabel("Описание","Description")); gap(create, 8);
        caption = input("Например: атмосферный synthwave, тёплые синтезаторы, ночной город", 4);
        android.content.SharedPreferences draft = getSharedPreferences("draft", MODE_PRIVATE);
        caption.setText(draft.getString("caption", ""));
        create.addView(caption); gap(create, GENERATION_SECTION_GAP_DP);
        instrumental = new Switch(this); instrumental.setText(UiText.translate(this, "Инструментал"));
        instrumental.setTextColor(text); instrumental.setChecked(draft.getBoolean("instrumental", true));
        create.addView(instrumental); gap(create, GENERATION_SECTION_GAP_DP);
        create.addView(generationLabel("Текст песни","Lyrics")); gap(create, 8);
        lyrics = input("[Verse]\nТвой текст...", 4);
        lyrics.setText(draft.getString("lyrics", ""));
        lyrics.setEnabled(!instrumental.isChecked()); lyrics.setAlpha(instrumental.isChecked() ? .45f : 1f);
        create.addView(lyrics);gap(create,8);
        View aceTags=lyricTags(lyrics,false);
        setLyricTagsEnabled(aceTags,!instrumental.isChecked());
        create.addView(aceTags);gap(create,GENERATION_SECTION_GAP_DP);
        instrumental.setOnCheckedChangeListener((b, checked) -> {
            lyrics.setEnabled(!checked); lyrics.setAlpha(checked ? .45f : 1f);
            setLyricTagsEnabled(aceTags,!checked);
        });
        seconds = Math.max(10, Math.min(600, draft.getInt("duration", 30)));
        duration=numberInput("Duration (s)",String.valueOf(seconds),false);
        generationField(create,"Длительность (сек)","Duration (seconds)",duration);
        create.addView(generationLabel("Потоки CPU","CPU threads")); gap(create, 8);
        threadSelector = new Spinner(this);
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        String[] threadOptions = new String[cores];
        for (int i = 0; i < cores; i++) threadOptions[i] = (i+1)+" "+UiText.pick(this,"потоков","threads");
        ArrayAdapter<String> threadsAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, threadOptions);
        threadsAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        threadSelector.setAdapter(threadsAdapter);
        create.addView(threadSelector); gap(create, GENERATION_SECTION_GAP_DP);
        create.addView(generationLabel("Вычислительный бэкенд","Compute backend")); gap(create, 8);
        backendSelector = new Spinner(this);
        ArrayAdapter<String> backendAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
            backendOptions());
        backendAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        backendSelector.setAdapter(backendAdapter);
        create.addView(backendSelector); gap(create,GENERATION_SECTION_GAP_DP);
        addLoraControls(create,false);
        gap(create,GENERATION_SECTION_GAP_DP);
        android.content.SharedPreferences vkPrefs = getSharedPreferences("vulkan_experiment", MODE_PRIVATE);
        LinearLayout vkAdvanced=column();vkAdvanced.setVisibility(View.GONE);
        vkAdvanced.setPadding(0,dp(GENERATION_SECTION_GAP_DP),0,0);
        create.addView(button(UiText.pick(this,"Настройки Vulkan ▾","Vulkan settings ▾"),false,v->
            vkAdvanced.setVisibility(vkAdvanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE)));
        vkAdvanced.addView(label(UiText.pick(this,"Возможны ошибки драйвера и нестабильная работа.","Driver errors and instability are possible."),12,muted,false));
        create.addView(vkAdvanced); gap(create, 8);
        vkNodes = numberInput("Узлы GPU", vkPrefs.getString("nodes", "4"), false);
        vkChunk = numberInput("Блок VAE", vkPrefs.getString("chunk", "128"), false);
        vkOverlap = numberInput("Перекрытие VAE", vkPrefs.getString("overlap", "16"), false);
        gap(vkAdvanced,GENERATION_SECTION_GAP_DP);
        generationField(vkAdvanced,"Узлов на GPU-пакет · 1–100","GPU nodes per batch · 1–100",vkNodes);
        generationField(vkAdvanced,"Размер блока VAE · 64–1024","VAE chunk size · 64–1024",vkChunk);
        generationField(vkAdvanced,"Перекрытие VAE · меньше половины блока","VAE overlap · less than half the chunk",vkOverlap);
        vkAsync = experimentCheck(vkAdvanced, "Асинхронное выполнение", vkPrefs.getBoolean("async", false));
        vkFusion = experimentCheck(vkAdvanced, "Fusion", vkPrefs.getBoolean("fusion", false));
        vkDot = experimentCheck(vkAdvanced, "Integer dot product", vkPrefs.getBoolean("dot", false));
        vkFlash = experimentCheck(vkAdvanced, "Flash attention (Vulkan)", vkPrefs.getBoolean("flash", false));
        vkCfg = experimentCheck(vkAdvanced, "Batched CFG (Vulkan)", vkPrefs.getBoolean("cfg", false));
        vkAdvanced.addView(button("Вернуть осторожный профиль Vulkan", false, v -> {
            vkNodes.setText("4"); vkChunk.setText("128"); vkOverlap.setText("16");
            vkAsync.setChecked(false); vkFusion.setChecked(false); vkDot.setChecked(false);
            vkFlash.setChecked(false); vkCfg.setChecked(false); saveSettings();
        })); gap(create, 14);
        create.addView(label("НАСТРОЙКИ ГЕНЕРАЦИИ", 11, accent, true)); gap(create, 8);
        android.content.SharedPreferences settings = getSharedPreferences("generation_settings", MODE_PRIVATE);
        create.addView(label("МУЗЫКАЛЬНЫЙ ПЛАН · LM", 11, muted, true)); gap(create, 8);
        useLm = experimentCheck(create, "Использовать языковую модель", settings.getBoolean("use_lm", true));
        updateLmAvailability();
        LinearLayout aceAdvanced=column();aceAdvanced.setVisibility(View.GONE);
        aceAdvanced.setPadding(0,dp(GENERATION_SECTION_GAP_DP),0,0);
        gap(create,GENERATION_SECTION_GAP_DP);
        create.addView(button(UiText.pick(this,"Дополнительные параметры LM ▾","Advanced LM settings ▾"),false,v->
            aceAdvanced.setVisibility(aceAdvanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE)));
        create.addView(aceAdvanced);
        String[] aceLmNames={"LM temperature","LM CFG scale","LM Top P","LM Top K"};
        for(int i=0;i<ACE_LM_KEYS.length;i++){
            aceLmSampling[i]=numberInput(aceLmNames[i],settings.getString(ACE_LM_KEYS[i],ACE_LM_DEFAULTS[i]),true);
            generationField(aceAdvanced,aceLmNames[i],aceLmNames[i],aceLmSampling[i]);
        }
        aceLmNegative=input(UiText.pick(this,"Что исключить","What to avoid"),2);
        aceLmNegative.setText(settings.getString("lm_negative_prompt",""));
        generationField(aceAdvanced,"Отрицательный промпт LM","LM negative prompt",aceLmNegative);
        aceCotCaption=experimentCheck(aceAdvanced,UiText.pick(this,"Обогащать описание с помощью LM","Enrich description with LM"),
            settings.getBoolean("use_cot_caption",true));
        gap(aceAdvanced,GENERATION_SECTION_GAP_DP);
        aceLmSeed=numberInput("-1",settings.getString("lm_seed","-1"),true);
        generationField(aceAdvanced,"Seed языковой модели","LM seed",aceLmSeed);
        aceLmMode=optionSpinner(new String[]{"generate","inspire","format"},settings.getString("lm_mode","generate"));
        generationField(aceAdvanced,"Режим языковой модели","LM mode",aceLmMode);
        aceAudioCodes=input("3101,11837,…",3);aceAudioCodes.setText(settings.getString("audio_codes",""));
        generationField(aceAdvanced,"Готовые аудиокоды","Precomputed audio codes",aceAudioCodes);
        gap(create, 14);
        boolean turbo = selected[2].name.toLowerCase(Locale.ROOT).contains("turbo");
        String defaultSteps = turbo ? "8" : "50";
        String defaultShift = turbo ? "3" : "1";
        String savedSteps = settings.getString("steps", defaultSteps);
        String savedShift = settings.getString("shift", defaultShift);
        String savedGuidance = settings.getString("guidance", "1");
        stepsInput = numberInput("Шаги", "0".equals(savedSteps) ? defaultSteps : savedSteps, false);
        seedInput = numberInput("Seed: -1 = случайный", settings.getString("seed", "-1"), true);
        bpmInput = numberInput("BPM: 0 = авто", settings.getString("bpm", "0"), false);
        shiftInput = numberInput("Shift", "0".equals(savedShift) ? defaultShift : savedShift, true);
        guidanceInput = numberInput("Guidance", "0".equals(savedGuidance) ? "1" : savedGuidance, true);
        java.util.ArrayList<String> keys=new java.util.ArrayList<>();keys.add("");
        for(String note:new String[]{"A","B","C","D","E","F","G"})
            for(String accidental:new String[]{"","#","b","♯","♭"})
                for(String mode:new String[]{"major","minor"})keys.add(note+accidental+" "+mode);
        aceKey=optionSpinner(keys.toArray(new String[0]),settings.getString("keyscale",""));
        aceLanguage=optionSpinner(new String[]{"","ar","az","bg","bn","ca","cs","da","de","el","en","es","fa","fi","fr","he","hi","hr","ht","hu","id","is","it","ja","ko","la","lt","ms","ne","nl","no","pa","pl","pt","ro","ru","sa","sk","sr","sv","sw","ta","te","th","tl","tr","uk","ur","vi","yue","zh","unknown"},settings.getString("vocal_language",""));
        aceTimeSignature=optionSpinner(new String[]{"","2","3","4","6"},settings.getString("timesignature",""));
        generationField(create,"Шаги генерации","Generation steps",stepsInput);
        generationField(create,"Seed","Seed",seedInput);
        generationField(create,"Темп · BPM","Tempo · BPM",bpmInput);
        generationField(create,"Тональность","Key",aceKey);
        generationField(create,"Язык вокала","Vocal language",aceLanguage);
        generationField(create,"Музыкальный размер","Time signature",aceTimeSignature);
        generationField(create,"Shift","Shift",shiftInput);
        generationField(create,"Guidance scale","Guidance scale",guidanceInput);
        aceOutput=optionSpinner(OUTPUT_FORMATS,settings.getString("output_format","wav16"));
        aceBitrate=numberInput("128",settings.getString("mp3_bitrate","128"),false);
        generationField(create,"Формат сохранения","Output format",aceOutput);
        generationField(create,"Битрейт MP3 (кбит/с)","MP3 bitrate (kbps)",aceBitrate);
        acePeakClip=numberInput("10",settings.getString("peak_clip","10"),false);
        generationField(create,"Peak clip (0–999)","Peak clip (0–999)",acePeakClip);
        aceBatch=numberInput("1",settings.getString("synth_batch_size","1"),false);
        generationField(create,"Количество вариаций","Number of variations",aceBatch);
        aceLmBatch=numberInput("1",settings.getString("lm_batch_size","1"),false);
        generationField(create,"Количество планов LM","Number of LM plans",aceLmBatch);
        LinearLayout aceExtraPanel=column();aceExtraPanel.setVisibility(View.GONE);
        aceExtraPanel.setPadding(0,dp(GENERATION_SECTION_GAP_DP),0,0);
        create.addView(button(UiText.pick(this,"Дополнительные параметры синтеза ▾","Advanced synthesis settings ▾"),false,v->
            aceExtraPanel.setVisibility(aceExtraPanel.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE)));
        create.addView(aceExtraPanel);
        aceSolver=optionSpinner(new String[]{"euler","sde","dpm3m","stork4"},settings.getString("solver","euler"));
        generationField(aceExtraPanel,"Метод решения","Solver",aceSolver);
        String[] extraNames={"STORK4 substeps","Custom timesteps","DCW scaler","DCW high scaler","Latent shift","Latent rescale"};
        for(int i=0;i<ACE_EXTRA_KEYS.length;i++){
            aceExtra[i]=i==1?input("0.97, 0.76, …, 0",1):numberInput(extraNames[i],ACE_EXTRA_DEFAULTS[i],true);
            aceExtra[i].setText(settings.getString(ACE_EXTRA_KEYS[i],ACE_EXTRA_DEFAULTS[i]));
            generationField(aceExtraPanel,extraNames[i],extraNames[i],aceExtra[i]);
        }
        aceDcwMode=optionSpinner(new String[]{"low","high","double","pix"},settings.getString("dcw_mode","low"));
        generationField(aceExtraPanel,"Режим DCW","DCW mode",aceDcwMode);
        gap(create,GENERATION_SECTION_GAP_DP);
        create.addView(button(UiText.pick(this,"Сброс по умолчанию","Reset to defaults"), false, v -> {
            boolean isTurbo = selected[2].name.toLowerCase(Locale.ROOT).contains("turbo");
            stepsInput.setText(isTurbo ? "8" : "50"); seedInput.setText("-1"); bpmInput.setText("0");
            shiftInput.setText(isTurbo ? "3" : "1"); guidanceInput.setText("1");
            aceKey.setSelection(0);aceLanguage.setSelection(0);aceTimeSignature.setSelection(0);
            aceLora.setSelection(0);aceLoraScale.setText("1");
            aceLmBatch.setText("1");aceBatch.setText("1");
            for(int i=0;i<ACE_LM_KEYS.length;i++)aceLmSampling[i].setText(ACE_LM_DEFAULTS[i]);
            aceLmNegative.setText("");aceCotCaption.setChecked(true);
            aceLmSeed.setText("-1");aceLmMode.setSelection(0);aceAudioCodes.setText("");acePeakClip.setText("10");
            aceSolver.setSelection(0);aceDcwMode.setSelection(0);
            for(int i=0;i<ACE_EXTRA_KEYS.length;i++)aceExtra[i].setText(ACE_EXTRA_DEFAULTS[i]);
            threadSelector.setSelection(Math.min(7,threadSelector.getCount()-1)); backendSelector.setSelection(0); duration.setText("30");
            useLm.setChecked(useLm.isEnabled());
            saveSettings();
            Toast.makeText(this, UiText.pick(this,"Настройки сброшены","Settings reset"), Toast.LENGTH_SHORT).show();
        })); gap(create, GENERATION_SECTION_GAP_DP);
        int savedThreads=settings.getInt("threads",0);
        threadSelector.setSelection(savedThreads<=0 ? Math.min(7,cores-1) : Math.min(cores-1,savedThreads-1));
        backendSelector.setSelection(Math.max(0, Math.min(2, settings.getInt("backend", 0))));
        create.addView(button("✦  Сгенерировать", true, v -> generate()));
        gap(create, GENERATION_SECTION_GAP_DP);
        create.addView(button("■  Остановить генерацию", false, v -> {
            if (!GenerationService.active) {
                Toast.makeText(this, UiText.pick(this,"Генерация не выполняется","No generation is running"), Toast.LENGTH_SHORT).show(); return;
            }
            stopRequested = true;
            GenerationService.cancelJob();
            generationStatus.setText(UiText.pick(this,"Остановка… Дождитесь завершения текущего шага.","Stopping… Waiting for the current step."));
        }));
        gap(create, 20);
        create.addView(label("СОСТОЯНИЕ ГЕНЕРАЦИИ", 11, muted, true)); gap(create, 8);
        generationStatus = label("Ожидание запуска", 14, text, true);
        create.addView(generationStatus); gap(create, 12);
        aceGenerationBar=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        aceGenerationBar.setIndeterminate(true);aceGenerationBar.setVisibility(View.GONE);create.addView(aceGenerationBar);
        generationTime = label("Общее время: —", 13, muted, false);
        create.addView(generationTime); gap(create, 12);
        create.addView(label("КОНСОЛЬ ДВИЖКА", 11, muted, true)); gap(create, 8);
        consoleScroll = new ScrollView(this) {
            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                int action = event.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    consoleTouching = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                } else if (action == android.view.MotionEvent.ACTION_UP
                        || action == android.view.MotionEvent.ACTION_CANCEL) {
                    boolean handled = super.dispatchTouchEvent(event);
                    consoleTouching = false;
                    getParent().requestDisallowInterceptTouchEvent(false);
                    return handled;
                }
                return super.dispatchTouchEvent(event);
            }
        };
        consoleScroll.setBackground(shape(Color.rgb(13, 13, 22), 12));
        consoleScroll.setFillViewport(true);
        consoleScroll.setFocusable(false);
        consoleScroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        generationConsole = label("Сообщения появятся здесь после запуска.", 11, muted, false);
        generationConsole.setTypeface(Typeface.MONOSPACE);
        generationConsole.setPadding(dp(12), dp(12), dp(12), dp(12));
        consoleScroll.addView(generationConsole);
        create.addView(consoleScroll, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(160)));
        content.addView(create); gap(content, 20);
        lastTracks=column();lastTrackView=lastTracks;
        content.addView(lastTracks);updateLastPlayer();gap(content,20);
        LinearLayout settingsCard = card(); settingsPage = settingsCard;
        settingsCard.addView(label(UiText.pick(this, "Настройки приложения", "App settings"), 22, text, true));
        gap(settingsCard, 16);
        settingsCard.addView(button(UiText.pick(this, "Язык · Русский", "Language · English"), false, v -> languageSettings()));
        gap(settingsCard, 24);
        settingsCard.addView(label(UiText.pick(this,"Настройки генерации","Generation settings"),18,text,true));
        gap(settingsCard, 16);
        LinearLayout previewRow=column();
        previewRow.setPadding(dp(16),dp(16),dp(16),dp(16));
        previewRow.setBackground(StudioUi.surface(this,StudioUi.BG,14,true));
        LinearLayout previewHeader=new LinearLayout(this);
        previewHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView previewTitle=label(UiText.pick(this,"Предпрослушивание","Live preview"),15,text,true);
        previewHeader.addView(previewTitle,new LinearLayout.LayoutParams(0,-2,1));
        Switch previewSetting=new Switch(this);
        previewSetting.setContentDescription(UiText.pick(this,"Предпрослушивание","Live preview"));
        previewSetting.setChecked(GenerationSettings.previewEnabled(this));
        previewSetting.setOnCheckedChangeListener((button, checked) ->
            GenerationSettings.setPreviewEnabled(this,checked));
        previewHeader.addView(previewSetting);
        previewRow.addView(previewHeader);
        gap(previewRow, 8);
        previewRow.addView(label(UiText.pick(this,
            "Слушайте песню по мере готовности. Предпрослушивание звучит тише готового трека.",
            "Listen as the song is generated. The preview is quieter than the final track."),
            12,muted,false));
        settingsCard.addView(previewRow);
        content.addView(settingsCard);
        selectTab(activeTab);
    }
    TextView modelAction(String title,View.OnClickListener action) {
        TextView v=button(title,false,action);
        v.setBackground(StudioUi.surface(this,StudioUi.BG,16,true));
        v.setTextColor(text);v.setTextSize(15);v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return v;
    }
    TextView modelChoice(View.OnClickListener action) {
        TextView view=new TextView(this);
        view.setTextSize(15);view.setTextColor(text);
        view.setTypeface(Typeface.DEFAULT,Typeface.NORMAL);
        view.setGravity(Gravity.START);view.setPadding(dp(14),dp(14),dp(14),dp(14));
        view.setBackground(StudioUi.surface(this,Color.rgb(52,40,82),16,true));
        view.setOnClickListener(action);return view;
    }
    void setDownloadEnabled(TextView view,boolean enabled) {
        view.setEnabled(enabled);view.setAlpha(enabled?1f:.4f);
        for(DownloadAction action:downloadActions)if(action.view.get()==view){action.enabled=enabled;break;}
        updateDownloadCancelButtons();
    }
    void setSelectedModelSummary(TextView view,Models.Item item,boolean present) {
        if(item==null){view.setText(UiText.pick(this,"Не выбрана","Not selected"));return;}
        String info=String.format(Locale.ROOT,"%.2f GB  ·  ",item.size/1e9)+
            UiText.pick(this,present?"✓ На устройстве":"↓ Не скачана",present?"✓ On device":"↓ Not downloaded");
        android.text.SpannableStringBuilder value=new android.text.SpannableStringBuilder(item.name+"\n"+info);
        value.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),0,item.name.length(),0);
        int start=item.name.length()+1;
        value.setSpan(new android.text.style.RelativeSizeSpan(12f/15f),start,value.length(),0);
        value.setSpan(new android.text.style.StyleSpan(Typeface.NORMAL),start,value.length(),0);
        value.setSpan(new android.text.style.ForegroundColorSpan(present?Color.rgb(113,220,169):muted),start,value.length(),0);
        view.setText(value);
    }
    EditText numberInput(String hint, String value, boolean decimalOrSigned) {
        EditText e = input(hint, 1);
        e.setSingleLine(true);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER |
            (decimalOrSigned ? android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED : 0));
        e.setText(value); return e;
    }
    private TextView generationLabel(String russian,String english) {
        return label(UiText.pick(this,russian,english),13,muted,true);
    }
    void generationField(LinearLayout parent,String russian,String english,View field) {
        parent.addView(generationLabel(russian,english));
        gap(parent,8);
        parent.addView(field);
        gap(parent,GENERATION_SECTION_GAP_DP);
    }
    private void selectSpinnerValue(Spinner spinner,String value) {
        for(int i=0;i<spinner.getCount();i++)if(value.equals(spinner.getItemAtPosition(i))){spinner.setSelection(i);return;}
        spinner.setSelection(0);
    }
    private File loraDir(boolean yue){return new File(new File(publicRoot(),"lora"),yue?"yue2":"acestep");}
    private void addLoraControls(LinearLayout parent,boolean yue) {
        parent.addView(generationLabel("LoRA","LoRA"));
        gap(parent,8);
        Spinner spinner=new Spinner(this);
        EditText scale=numberInput("1.0",getSharedPreferences("lora",MODE_PRIVATE).getString(yue?"yue_scale":"ace_scale","1"),true);
        if(yue){yueLora=spinner;yueLoraScale=scale;}else{aceLora=spinner;aceLoraScale=scale;}
        parent.addView(spinner);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(android.widget.AdapterView<?> view){}
            public void onItemSelected(android.widget.AdapterView<?> view,View selectedView,int position,long id){
                if(!updatingLora)getSharedPreferences("lora",MODE_PRIVATE).edit()
                    .putString(yue?"yue_name":"ace_name",position==0?"":spinner.getSelectedItem().toString()).apply();
            }
        });
        spinner.setOnTouchListener((v,event)->{
            if(event.getActionMasked()==android.view.MotionEvent.ACTION_DOWN)refreshLoraChoices(yue,null);
            return false;
        });
        gap(parent,GENERATION_SECTION_GAP_DP);
        parent.addView(generationLabel("Сила LoRA","LoRA strength"));
        gap(parent,8);
        parent.addView(scale);
        gap(parent,GENERATION_SECTION_GAP_DP);
        if(yue){
            yueLoraStack=column();parent.addView(yueLoraStack);
            parent.addView(button(UiText.pick(this,"Добавить выбранную LoRA в стек","Add selected LoRA to stack"),false,v->{
                String name=selectedLora(true);
                if(name.isEmpty()){Toast.makeText(this,UiText.pick(this,"Выберите LoRA","Select a LoRA"),Toast.LENGTH_SHORT).show();return;}
                for(int i=0;i<yueExtraLoras.length();i++)if(name.equals(yueExtraLoras.optJSONObject(i).optString("name"))){
                    Toast.makeText(this,UiText.pick(this,"LoRA уже добавлена","LoRA already added"),Toast.LENGTH_SHORT).show();return;
                }
                try{
                    double strength=Double.parseDouble(yueLoraScale.getText().toString().trim());
                    if(!Double.isFinite(strength))throw new IllegalArgumentException();
                    yueExtraLoras.put(new JSONObject().put("name",name).put("scale",strength));
                    yueLora.setSelection(0);renderYueLoraStack();saveYueLoraStack();
                }catch(Exception e){yueLoraScale.setError(UiText.pick(this,"Введите число","Enter a number"));}
            }));gap(parent,GENERATION_SECTION_GAP_DP);
            try{
                org.json.JSONArray saved=new org.json.JSONArray(getSharedPreferences("lora",MODE_PRIVATE).getString("yue_stack","[]"));
                for(int i=0;i<saved.length();i++)if(saved.optJSONObject(i)!=null)yueExtraLoras.put(saved.optJSONObject(i));
            }catch(Exception ignored){}
            renderYueLoraStack();
        }
        parent.addView(button(UiText.pick(this,"Импортировать LoRA","Import LoRA"),false,v->{
            if(!requireStorage() || busy)return;
            importingYueLora=yue;
            getSharedPreferences("lora",MODE_PRIVATE).edit().putBoolean("pending_yue",yue).apply();
            Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            startActivityForResult(intent,PICK_LORA);
        }));
    }
    private void saveYueLoraStack(){
        getSharedPreferences("lora",MODE_PRIVATE).edit().putString("yue_stack",yueExtraLoras.toString()).apply();
    }
    private void renderYueLoraStack(){
        if(yueLoraStack==null)return;
        yueLoraStack.removeAllViews();
        for(int i=0;i<yueExtraLoras.length();i++){
            final int index=i;JSONObject entry=yueExtraLoras.optJSONObject(i);
            if(entry==null)continue;
            yueLoraStack.addView(button(entry.optString("name")+" · "+entry.optString("scale")+"  ✕",false,v->{
                yueExtraLoras.remove(index);renderYueLoraStack();saveYueLoraStack();
            }));
            gap(yueLoraStack,GENERATION_SECTION_GAP_DP);
        }
    }
    private boolean refreshLoraChoices(boolean yue,String requested) {
        Spinner spinner=yue?yueLora:aceLora;
        if(spinner==null || !hasStorageAccess())return requested==null || requested.isEmpty();
        File dir=loraDir(yue);
        if(!dir.isDirectory() && !dir.mkdirs())return false;
        java.util.ArrayList<String> names=new java.util.ArrayList<>();
        File[] files=dir.listFiles();
        if(files!=null)for(File file:files){
            String name=file.getName();
            boolean usable=file.isFile() && name.endsWith(".safetensors");
            if(file.isDirectory()){
                if(yue){File[] inside=file.listFiles(f->f.isFile() && f.getName().endsWith(".safetensors"));usable=inside!=null && inside.length>0;}
                else usable=new File(file,"adapter_model.safetensors").isFile();
            }
            if(usable)names.add(name);
        }
        java.util.Collections.sort(names,String.CASE_INSENSITIVE_ORDER);
        String wanted=requested!=null?requested:getSharedPreferences("lora",MODE_PRIVATE).getString(yue?"yue_name":"ace_name","");
        int position=wanted.isEmpty()?0:names.indexOf(wanted)+1;
        boolean found=wanted.isEmpty() || position>0;
        names.add(0,UiText.pick(this,"Без LoRA","No LoRA"));
        updatingLora=true;
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);spinner.setAdapter(adapter);
        spinner.setSelection(found?position:0);
        updatingLora=false;
        getSharedPreferences("lora",MODE_PRIVATE).edit().putString(yue?"yue_name":"ace_name",found?wanted:"").apply();
        return found;
    }
    private String selectedLora(boolean yue) {
        Spinner spinner=yue?yueLora:aceLora;
        return spinner.getSelectedItemPosition()>0?spinner.getSelectedItem().toString():"";
    }
    private View lyricTags(EditText field,boolean yue) {
        String[] tags=yue
            ? new String[]{"[Intro]","[Verse]","[Pre-Chorus]","[Chorus]","[Post-Chorus]","[Bridge]","[Interlude]","[Instrumental Break]","[Outro]"}
            : new String[]{"[Intro]","[Verse]","[Pre-Chorus]","[Chorus]","[Bridge]","[Instrumental Break]","[Outro]"};
        return lyricTags(field,tags,false);
    }
    View lyricTags(EditText field,String[] tags,boolean sectionSeparator) {
        HorizontalScrollView scroll=new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        for(String tag:tags){
            TextView chip=label(tag,13,text,true);
            chip.setGravity(Gravity.CENTER);chip.setPadding(dp(12),dp(8),dp(12),dp(8));
            chip.setBackground(StudioUi.surface(this,Color.rgb(43,41,58),12,false));
            chip.setFocusable(false);
            chip.setOnClickListener(v->{
                if(!field.isEnabled())return;
                int start=field.getSelectionStart(),end=field.getSelectionEnd();
                if(start<0 || end<0)start=end=field.length();
                int from=Math.min(start,end),to=Math.max(start,end);
                String prefix="";
                if(sectionSeparator && from>0){
                    String before=field.getText().subSequence(0,from).toString().trim();
                    if(!before.isEmpty())prefix=before.endsWith(";")?" ":" ; ";
                }
                String inserted=prefix+tag+" ";
                if(!sectionSeparator)inserted=tag;
                field.getText().replace(from,to,inserted);
                field.requestFocus();field.setSelection(from+inserted.length());
            });
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.rightMargin=dp(8);
            row.addView(chip,lp);
        }
        scroll.addView(row);return scroll;
    }
    private void setLyricTagsEnabled(View tags,boolean enabled) {
        tags.setAlpha(enabled?1f:.45f);
        LinearLayout row=(LinearLayout)((HorizontalScrollView)tags).getChildAt(0);
        for(int i=0;i<row.getChildCount();i++)row.getChildAt(i).setEnabled(enabled);
    }
    String[] backendOptions() { return new String[]{"CPU",UiText.pick(this,"Vulkan GPU (нестабильно)","Vulkan GPU (unstable)"),"Hexagon NPU"}; }
    private Spinner optionSpinner(String[] values,String selectedValue) {
        Spinner spinner=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,values) {
            @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view=(TextView)super.getView(position,convertView,parent);
                if(position==0 && values[0].isEmpty())view.setText(UiText.pick(MainActivity.this,"Не задано","Not specified"));
                return view;
            }
            @Override public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                TextView view=(TextView)super.getDropDownView(position,convertView,parent);
                if(position==0 && values[0].isEmpty())view.setText(UiText.pick(MainActivity.this,"Не задано","Not specified"));
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);selectOption(spinner,selectedValue);return spinner;
    }
    private void selectOption(Spinner spinner,String value) {
        for(int i=0;i<spinner.getCount();i++)if(value.equals(spinner.getItemAtPosition(i))){spinner.setSelection(i);return;}
        spinner.setSelection(0);
    }
    private CheckBox experimentCheck(LinearLayout parent, String title, boolean checked) {
        CheckBox check = new CheckBox(this); check.setText(UiText.translate(this, title)); check.setTextColor(text);
        check.setChecked(checked); parent.addView(check); return check;
    }
    private void saveSettings() {
        if (stepsInput == null) return;
        getSharedPreferences("lora",MODE_PRIVATE).edit().putString("ace_scale",aceLoraScale.getText().toString()).apply();
        getSharedPreferences("vulkan_experiment", MODE_PRIVATE).edit()
            .putString("nodes", vkNodes.getText().toString()).putString("chunk", vkChunk.getText().toString())
            .putString("overlap", vkOverlap.getText().toString()).putBoolean("async", vkAsync.isChecked())
            .putBoolean("fusion", vkFusion.isChecked()).putBoolean("dot", vkDot.isChecked())
            .putBoolean("flash", vkFlash.isChecked()).putBoolean("cfg", vkCfg.isChecked()).apply();
        android.content.SharedPreferences.Editor generationEditor=getSharedPreferences("generation_settings", MODE_PRIVATE).edit();
        for(int i=0;i<ACE_LM_KEYS.length;i++)generationEditor.putString(ACE_LM_KEYS[i],aceLmSampling[i].getText().toString());
        generationEditor.putString("lm_negative_prompt",aceLmNegative.getText().toString())
            .putBoolean("use_cot_caption",aceCotCaption.isChecked());
        generationEditor.putString("lm_seed",aceLmSeed.getText().toString())
            .putString("lm_mode",(String)aceLmMode.getSelectedItem()).putString("audio_codes",aceAudioCodes.getText().toString())
            .putString("peak_clip",acePeakClip.getText().toString());
        generationEditor.putString("output_format",(String)aceOutput.getSelectedItem()).putString("mp3_bitrate",aceBitrate.getText().toString());
        generationEditor.putString("synth_batch_size",aceBatch.getText().toString());
        generationEditor.putString("lm_batch_size",aceLmBatch.getText().toString());
        generationEditor.putString("solver",(String)aceSolver.getSelectedItem()).putString("dcw_mode",(String)aceDcwMode.getSelectedItem());
        for(int i=0;i<ACE_EXTRA_KEYS.length;i++)generationEditor.putString(ACE_EXTRA_KEYS[i],aceExtra[i].getText().toString());
        generationEditor
            .putString("steps", stepsInput.getText().toString())
            .putString("seed", seedInput.getText().toString())
            .putString("bpm", bpmInput.getText().toString())
            .putString("shift", shiftInput.getText().toString())
            .putString("guidance", guidanceInput.getText().toString())
            .putString("keyscale",(String)aceKey.getSelectedItem()).putString("vocal_language",(String)aceLanguage.getSelectedItem())
            .putString("timesignature",(String)aceTimeSignature.getSelectedItem())
            .putBoolean("use_lm", useLm.isChecked())
            .putInt("threads", threadSelector.getSelectedItemPosition()+1)
            .putInt("backend", backendSelector.getSelectedItemPosition()).apply();
    }
    @Override protected void onPause() {
        if(miniMaxPage!=null)miniMaxPage.save();
        if(heartMuLaPage!=null)heartMuLaPage.save();
        if(levoPage!=null)levoPage.save();
        saveYueSettings();
        if(libraryPage!=null)libraryPage.onHidden();
        if(lastPlayer!=null)lastPlayer.release();
        if (caption != null && lyrics != null && instrumental != null) {
            getSharedPreferences("draft", MODE_PRIVATE).edit()
                .putString("caption", caption.getText().toString())
                .putString("title", aceTitle.getText().toString())
                .putString("lyrics", lyrics.getText().toString())
                .putBoolean("instrumental", instrumental.isChecked())
                 .putInt("duration", parseDurationDraft()).apply();
            saveSettings();
        }
        super.onPause();
    }
    private File modelDir() { File d = new File(publicRoot(), "models"); if (hasStorageAccess()) d.mkdirs(); return d; }
    File yueModelsDirectory() { return modelDir(); }
    void openYueAudioTools(File audio) {
        if(yueToolsBusy())return;
        if(yueAudioTools!=null)yueAudioTools.openAudio(audio);
    }
    void decodeYueLatents(File latent) {
        if(yueToolsBusy())return;
        if(yueAudioTools!=null)yueAudioTools.openLatents(latent);
    }
    File yueSelectedVae() {
        return yueSelected[1]==null ? null : new File(modelDir(),yueSelected[1].name);
    }
    boolean yueToolsBusy() { return busy || GenerationService.active; }
    private void updateYueAudioToolsButton() {
        if(yueAudioToolsButton==null)return;
        yueAudioToolsButton.setText(ModelDownloadService.isPair()?
            UiText.pick(this,"Аудиоинструменты · ","Audio tools · ")+ModelDownloadService.progress():
            UiText.pick(this,"Аудиоинструменты YuE2","YuE2 audio tools"));
    }
    void yueImportRecording(Uri uri,String extension,String title) {
        if(yueToolsBusy() || !requireStorage())return;
        busy=true;
        io.execute(()->{
            File target=null;
            try {
                File tracks=new File(publicRoot(),"tracks");
                if(!tracks.isDirectory()&&!tracks.mkdirs())throw new java.io.IOException("Cannot create tracks");
                target=File.createTempFile("yue2-imported-",extension,tracks);
                try(InputStream in=getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(target)){
                    if(in==null)throw new java.io.IOException("Cannot open audio");
                    byte[] data=new byte[1024*1024];int n;
                    while((n=in.read(data))!=-1)out.write(data,0,n);
                }
                if(target.length()<4)throw new java.io.IOException("Empty audio");
                JSONObject metadata=new JSONObject().put("family","YuE2").put("title",title)
                    .put("imported",true);
                try(FileOutputStream out=new FileOutputStream(target.getPath()+".meta.json")){
                    out.write(metadata.toString(2).getBytes(StandardCharsets.UTF_8));
                }
                target=null;
                runOnUiThread(()->{
                    if(libraryPage!=null)libraryPage.onShown();
                    Toast.makeText(this,UiText.pick(this,"Аудио добавлено в библиотеку","Audio added to library"),Toast.LENGTH_LONG).show();
                });
            }catch(Exception e){
                if(target!=null){target.delete();new File(target.getPath()+".meta.json").delete();}
                runOnUiThread(()->showError("YuE2",e.toString()));
            }finally{runOnUiThread(()->busy=false);}
        });
    }
    private void unloadYueModels() {
        if(yueToolsBusy())return;
        busy=true;
        io.execute(()->{
            try{YueEngine.runTool("unload",new String[0],"");}
            finally{runOnUiThread(()->{busy=false;Toast.makeText(this,UiText.pick(this,"Модели выгружены","Models unloaded"),Toast.LENGTH_SHORT).show();});}
        });
    }
    void yueImportText(Uri uri,int kind) {
        if(yueToolsBusy())return;
        io.execute(()->{
            try {
                String value;
                try(InputStream in=getContentResolver().openInputStream(uri);
                    java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
                    if(in==null)throw new java.io.IOException("Cannot open file");
                    byte[] bytes=new byte[8192];int n;
                    while((n=in.read(bytes))!=-1){
                        if(out.size()+n>16*1024*1024)throw new java.io.IOException("File too large");
                        out.write(bytes,0,n);
                    }
                    value=new String(out.toByteArray(),StandardCharsets.UTF_8).replaceFirst("^\\uFEFF","").trim();
                }
                if(value.isEmpty())throw new java.io.IOException("Empty file");
                if(kind==YueAudioTools.PICK_REQUEST) {
                    JSONObject request=new JSONObject(value);request.put("family","YuE2");
                    runOnUiThread(()->restoreSong(request));
                } else if(kind==YueAudioTools.PICK_TOKENS) {
                    if(!validYueTokens(value))throw new java.io.IOException("Invalid tokens CSV");
                    runOnUiThread(()->{yueSemanticTokens.setText(value);yueSourceTokens.setText("");saveYueSettings();});
                } else runOnUiThread(()->{yueAbc.setText(value);saveYueSettings();});
            }catch(Exception e){runOnUiThread(()->showError("YuE2",e.toString()));}
        });
    }
    void yuePlanOnly() {
        if(yueToolsBusy())return;
        if(yueSelected[0]==null){showError("YuE2",UiText.pick(this,"Выберите YuE2-3B","Select YuE2-3B"));return;}
        if(yueCot.getSelectedItemPosition()==2){showError("YuE2",UiText.pick(this,"Выберите full или melody","Select full or melody"));return;}
        yueRunAudioTool("plan",null,".json",new File(modelDir(),yueSelected[0].name));
    }
    void yueToolModelCatalog() {
        if(yueToolsBusy() || !requireStorage())return;
        Toast.makeText(this,UiText.pick(this,"Загрузка каталога…","Loading catalog…"),Toast.LENGTH_SHORT).show();
        io.execute(()->{
            try {
                Models.Item[] items=Models.catalog(true);
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed())return;
                    showYueToolPairs(items);
                });
            } catch(Exception e) {runOnUiThread(()->showError("YuE2",e.toString()));}
        });
    }
    private void showYueToolPairs(Models.Item[] catalog) {
        LinearLayout rows=column();
        java.util.ArrayList<Runnable> refreshers=new java.util.ArrayList<>();
        int count=0;
        for(int kind:new int[]{3,4}) {
          if(kind==4)gap(rows,24);
          rows.addView(label(kind==3?UiText.pick(this,"Модели для кавера","Cover models"):
              UiText.pick(this,"Модели для токенизации","Tokenization models"),18,text,true));
          gap(rows,8);
          rows.addView(label(kind==3?
              UiText.pick(this,"Распознавание партитуры и мелодии · выберите одну пару",
                  "Score and melody transcription · select one pair"):
              UiText.pick(this,"Получение семантических токенов · выберите одну пару",
                  "Semantic token extraction · select one pair"),12,muted,false));
          gap(rows,12);
          for(Models.Item head:catalog) {
            if(Models.yueKind(head.name)!=kind)continue;
            String suffix=head.name.substring(head.name.lastIndexOf('-'));
            Models.Item base=null;
            for(Models.Item candidate:catalog)
                if(Models.yueKind(candidate.name)==2 && candidate.name.endsWith(suffix)){base=candidate;break;}
            if(base==null)continue;
            final Models.Item mert=base,model=head;
            final String selectionKey=kind==3?"transcriber":"tokenizer";
            count++;
            LinearLayout row=column();row.setPadding(dp(14),dp(14),dp(14),dp(14));
            row.setBackground(StudioUi.surface(this,StudioUi.BG,16,true));
            row.addView(label((kind==3?UiText.pick(this,"Кавер · SheetSage2","Cover · SheetSage2"):
                UiText.pick(this,"Токенизация","Tokenization"))+" · "+suffix.substring(1,suffix.length()-5),15,text,true));
            row.addView(label(mert.name+"\n"+model.name,12,muted,false));
            TextView info=label("",12,muted,false);row.addView(info);
            TextView selectedLabel=label(UiText.pick(this,"Выбрана","Selected"),12,accent,true);
            row.addView(selectedLabel);
            LinearLayout actions=new LinearLayout(this);
            TextView download=button(UiText.pick(this,"↓ Скачать","↓ Download"),false,null);
            TextView remove=button(UiText.pick(this,"Удалить","Delete"),false,null);
            LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,-2,1);first.rightMargin=dp(6);
            actions.addView(download,first);actions.addView(remove,new LinearLayout.LayoutParams(0,-2,1));
            LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(-1,-2);ap.topMargin=dp(8);row.addView(actions,ap);
            Runnable refresh=()->{
                boolean haveBase=new File(modelDir(),mert.name).length()==mert.size;
                boolean haveHead=new File(modelDir(),model.name).length()==model.size;
                boolean selected=getSharedPreferences("yue_tool_models",MODE_PRIVATE)
                    .getString(selectionKey,"").equals(model.name);
                row.setBackground(StudioUi.surface(this,selected?Color.rgb(52,40,82):StudioUi.BG,16,true));
                selectedLabel.setVisibility(selected && haveBase && haveHead?View.VISIBLE:View.GONE);
                info.setText(String.format(Locale.ROOT,"%.2f GB · ",(mert.size+model.size)/1e9)+
                    UiText.pick(this,haveBase&&haveHead?"✓ На устройстве":haveBase||haveHead?"Частично скачано":"↓ Не скачана",
                        haveBase&&haveHead?"✓ On device":haveBase||haveHead?"Partially downloaded":"↓ Not downloaded"));
                info.setTextColor(haveBase&&haveHead?Color.rgb(113,220,169):muted);
                download.setVisibility(haveBase&&haveHead?View.GONE:View.VISIBLE);
                remove.setVisibility(haveHead?View.VISIBLE:View.GONE);
                boolean downloading=ModelDownloadService.matchesPair(mert.name,model.name);
                if(downloading) {
                    info.setText(ModelDownloadService.progress());
                    download.setVisibility(View.VISIBLE);
                }
                download.setText(downloading?UiText.pick(this,"Отменить загрузку","Cancel download"):
                    UiText.pick(this,"↓ Скачать","↓ Download"));
                download.setEnabled(downloading || !ModelDownloadService.isActive());
                download.setAlpha(download.isEnabled()?1f:.4f);
            };
            refreshers.add(refresh);
            row.setOnClickListener(v->{
                if(new File(modelDir(),mert.name).length()!=mert.size ||
                    new File(modelDir(),model.name).length()!=model.size) {
                    Toast.makeText(this,UiText.pick(this,"Сначала скачайте обе модели","Download both models first"),Toast.LENGTH_SHORT).show();
                    return;
                }
                getSharedPreferences("yue_tool_models",MODE_PRIVATE).edit().putString(selectionKey,model.name).apply();
                if(yuePairRefresh!=null)yuePairRefresh.run();
                if(yueAudioTools!=null)yueAudioTools.updateDownloadProgress();
            });
            download.setOnClickListener(v->{
                if(ModelDownloadService.matchesPair(mert.name,model.name)){
                    ModelDownloadService.cancel(this);return;
                }
                if(busy || ModelDownloadService.isActive())return;
                new android.app.AlertDialog.Builder(this)
                    .setTitle(UiText.pick(this,"Скачать модели?","Download models?"))
                    .setMessage(mert.name+"\n"+model.name+String.format(Locale.ROOT,"\n%.2f GB",(mert.size+model.size)/1e9))
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(UiText.pick(this,"Скачать","Download"),(d,w)->{
                        try {
                            ModelDownloadService.startPair(this,mert,model);
                            info.setText(UiText.pick(this,"Подготовка загрузки…","Preparing download…"));
                            showDownloadProgress(mert.name,info.getText().toString());
                        }catch(Exception e){showError("YuE2",e.toString());}
                    }).show();
            });
            remove.setOnClickListener(v->{
                if(busy || ModelDownloadService.isActive())return;
                new android.app.AlertDialog.Builder(this)
                    .setTitle(UiText.pick(this,"Удалить модель?","Delete model?"))
                    .setMessage(model.name+"\n\n"+UiText.pick(this,
                        "Общая модель MERT останется: она может использоваться другой функцией.",
                        "The shared MERT model will remain because another feature may use it."))
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(UiText.pick(this,"Удалить","Delete"),(d,w)->{
                        if(!new File(modelDir(),model.name).delete())showError("YuE2",UiText.pick(this,"Не удалось удалить файл","Could not delete file"));
                        refresh.run();
                        if(yueAudioTools!=null)yueAudioTools.updateDownloadProgress();
                    }).show();
            });
            refresh.run();
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.bottomMargin=dp(8);
            rows.addView(row,rp);
          }
        }
        gap(rows,12);
        rows.addView(label(UiText.pick(this,"Общие модели MERT","Shared MERT models"),16,text,true));
        rows.addView(label(UiText.pick(this,
            "MERT — общая базовая модель для обеих функций. Она выбирается автоматически вместе с парой нужного кванта.",
            "MERT is the shared base model for both functions. It is selected automatically with the matching pair."),12,muted,false));
        gap(rows,8);
        for(Models.Item mert:catalog) {
            if(Models.yueKind(mert.name)!=2 || !new File(modelDir(),mert.name).isFile())continue;
            LinearLayout row=column();row.setPadding(dp(14),dp(14),dp(14),dp(14));
            row.setBackground(StudioUi.surface(this,StudioUi.BG,16,true));
            row.addView(label(mert.name,14,text,true));
            row.addView(label(UiText.pick(this,"Используется совместимыми моделями распознавания.",
                "Shared by matching recognition models."),12,muted,false));
            gap(row,8);
            row.addView(button(UiText.pick(this,"Удалить MERT","Delete MERT"),false,v->{
                if(busy || ModelDownloadService.isActive())return;
                new android.app.AlertDialog.Builder(this)
                    .setTitle(UiText.pick(this,"Удалить общую модель?","Delete shared model?"))
                    .setMessage(UiText.pick(this,"После удаления совместимые распознаватели не будут работать до повторного скачивания.",
                        "Matching recognition models will not work until it is downloaded again."))
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(UiText.pick(this,"Удалить","Delete"),(d,w)->{
                        if(new File(modelDir(),mert.name).delete()){
                            row.setVisibility(View.GONE);
                            if(yuePairRefresh!=null)yuePairRefresh.run();
                            if(yueAudioTools!=null)yueAudioTools.updateDownloadProgress();
                        }
                        else showError("YuE2",UiText.pick(this,"Не удалось удалить файл","Could not delete file"));
                    }).show();
            }));
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.bottomMargin=dp(8);rows.addView(row,rp);
        }
        if(count==0)rows.addView(label(UiText.pick(this,"Совместимые пары моделей не найдены","No matching model pairs found"),14,muted,false));
        Runnable update=()->{for(Runnable refresh:refreshers)refresh.run();};
        yuePairRefresh=update;
        android.app.Dialog dialog=StudioUi.showPanel(this,UiText.pick(this,"Дополнительные модели YuE2","Optional YuE2 models"),rows);
        dialog.setOnDismissListener(d->{if(yuePairRefresh==update)yuePairRefresh=null;});
    }
    void yueImportToolModel(Uri uri,String original) {
        if(yueToolsBusy())return;
        final String name=new File(original).getName();
        if(name.isEmpty() || !name.equals(original)) {
            showError("YuE2",UiText.pick(this,"Недопустимое имя модели","Invalid model name")); return;
        }
        File target=new File(modelDir(),name);
        if(target.exists()) {
            showError("YuE2",UiText.pick(this,"Файл уже существует; он не будет перезаписан.",
                "The file already exists and will not be overwritten."));return;
        }
        busy=true; updateModels();
        io.execute(()->{
            File part=new File(target.getParentFile(),name+"."+java.util.UUID.randomUUID()+".part");
            try {
                try(InputStream in=getContentResolver().openInputStream(uri);
                    FileOutputStream out=new FileOutputStream(part)) {
                    if(in==null)throw new java.io.IOException(UiText.pick(this,"Не удалось открыть выбранную модель","Cannot open selected model"));
                    byte[] magic=new byte[4];
                    new java.io.DataInputStream(in).readFully(magic);
                    if(magic[0]!='G' || magic[1]!='G' || magic[2]!='U' || magic[3]!='F')
                        throw new java.io.IOException(UiText.pick(this,"Файл не является GGUF","The file is not a GGUF model"));
                    out.write(magic);
                    byte[] buffer=new byte[1024*1024];int n;
                    while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
                }
                if(target.exists()||!part.renameTo(target))throw new java.io.IOException(UiText.pick(this,"Не удалось установить модель","Cannot install model"));
                runOnUiThread(()->Toast.makeText(this,UiText.pick(this,"Модель импортирована","Model imported"),Toast.LENGTH_LONG).show());
            } catch(Exception e) {
                if(part.isFile())part.delete();
                runOnUiThread(()->showError("YuE2",e.toString()));
            } finally {runOnUiThread(()->{busy=false;updateModels();});}
        });
    }
    void yueRunAudioTool(String action,Uri source,String suffix,File model) {
        if(yueToolsBusy() || !requireStorage())return;
        final String device=yueBackend.getSelectedItemPosition()==2?"HTP0":
            yueBackend.getSelectedItemPosition()==1?"Vulkan0":"CPU";
        final int threads=yueThreads.getSelectedItemPosition()+1;
        final String codecFormat=action.equals("decode24")?"wav24":action.equals("decode32")?"wav32":
            action.equals("decodeMp3")?"mp3":"wav16";
        final JSONObject planRequest;
        try {
            planRequest=new JSONObject().put("style",yueStyle.getText().toString())
                .put("lyrics",yueLyrics.getText().toString()).put("cot",yueCot.getSelectedItem())
                .put("lm_seed",action.equals("plan")?Long.parseLong(yueLmSeed.getText().toString().trim()):-1);
            JSONObject sampling=new JSONObject();
            if(action.equals("plan"))for(int i=0;i<SAMPLING_KEYS.length;i++) {
                String value=yueSampling[0][i].getText().toString().trim();
                if(i==2 || i>=4)sampling.put(SAMPLING_KEYS[i],Integer.parseInt(value));
                else sampling.put(SAMPLING_KEYS[i],Double.parseDouble(value));
            }
            planRequest.put("abc_sampling",sampling);
        }catch(Exception e){showError("YuE2",UiText.pick(this,"Проверьте параметры планирования","Check score planning settings"));return;}
        final int toolCore,toolHalo,toolMaxSeq,toolBitrate;
        try {
            int core=Integer.parseInt(yueVaeCore.getText().toString().trim());
            toolCore=core==0?("HTP0".equals(device)?256:128):core;
            toolHalo=Integer.parseInt(yueVaeHalo.getText().toString().trim());
            toolMaxSeq=Integer.parseInt(yueMaxSeq.getText().toString().trim());
            toolBitrate=Integer.parseInt(yueBitrate.getText().toString().trim());
            if(toolCore<1 || toolCore>65536 || toolHalo<0 || toolHalo>65536 || toolMaxSeq<0 ||
                toolBitrate<32 || toolBitrate>320)throw new IllegalArgumentException();
        }catch(Exception e){showError("YuE2",UiText.pick(this,"Проверьте параметры VAE, контекста и MP3.","Check VAE, context and MP3 settings."));return;}
        final boolean toolNoFlash=yueNoFlash.isChecked(),toolClamp=yueClamp.isChecked();
        busy=true;stopRequested=false;yueRunning=true;
        generationStart=android.os.SystemClock.elapsedRealtime();
        yueConsole.setText("");
        yueProgressHandler.removeCallbacks(yueProgress);yueProgressHandler.post(yueProgress);
        yueGenerationBar.setVisibility(View.VISIBLE);
        yueStatus.setText(UiText.pick(this,"Обработка аудио…","Processing audio…"));
        try { GenerationService.submit(this,true,()->{
            File input=null, output=null;
            try {
                input=File.createTempFile("yue-audio-tool-",suffix,getCacheDir());
                if(action.equals("plan")) {
                    try(FileOutputStream out=new FileOutputStream(input)){out.write(planRequest.toString().getBytes(StandardCharsets.UTF_8));}
                } else try(InputStream in=getContentResolver().openInputStream(source);
                    FileOutputStream out=new FileOutputStream(input)) {
                    if(in==null)throw new java.io.IOException(UiText.pick(this,"Не удалось открыть исходный файл","Cannot open input file"));
                    byte[] buffer=new byte[1024*1024];int n;
                    while((n=in.read(buffer))!=-1) {
                        if(GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                        out.write(buffer,0,n);
                    }
                }
                if("HTP0".equals(device))prepareNpuLibraries();
                YueEngine.setThreads(threads);
                File logs=new File(publicRoot(),"logs");if(!logs.isDirectory()&&!logs.mkdirs())throw new java.io.IOException("Cannot create logs");
                File log=new File(logs,"yue-tool-"+System.currentTimeMillis()+".log");
                java.util.ArrayList<String> args=new java.util.ArrayList<>();
                String tool;
                if(action.startsWith("decode") || action.startsWith("encode")) {
                    File tracks=new File(publicRoot(),"tracks");if(!tracks.isDirectory()&&!tracks.mkdirs())throw new java.io.IOException("Cannot create tracks");
                    boolean encode=action.startsWith("encode");
                    String extension=!encode?(codecFormat.equals("mp3")?".mp3":".wav"):action.equals("encode8")?".nac8":action.equals("encode4")?".nac4":".vae";
                    output=File.createTempFile(encode?"yue2-encoded-":"yue2-decoded-", extension, tracks);
                    tool="codec";
                    java.util.Collections.addAll(args,"--vae",model.getAbsolutePath(),encode?"--encode":"--decode","-i",input.getAbsolutePath(),
                        "-o",output.getAbsolutePath(),"--device",device,"--vae-core",String.valueOf(toolCore),"--vae-halo",String.valueOf(toolHalo));
                    if(action.equals("encode8"))args.add("--q8");
                    if(action.equals("encode4"))args.add("--q4");
                    if(!encode)java.util.Collections.addAll(args,"--format",codecFormat,"--bitrate",String.valueOf(toolBitrate));
                } else if(action.equals("plan")) {
                    output=File.createTempFile("yue-plan-", ".abc",getCacheDir());
                    tool="plan";
                    java.util.Collections.addAll(args,"--model",model.getAbsolutePath(),"--request",input.getAbsolutePath(),
                        "--out",output.getAbsolutePath(),"--device",device);
                    if(toolMaxSeq>0)java.util.Collections.addAll(args,"--max-seq",String.valueOf(toolMaxSeq));
                    if(toolClamp)args.add("--clamp-fp16");
                } else {
                    output=File.createTempFile("yue-result-",action.equals("tokenize")?".csv":".abc",getCacheDir());
                    tool=action.equals("tokenize")?"tokenize":"transcribe";
                    java.util.Collections.addAll(args,"--model",model.getAbsolutePath(),"--audio",input.getAbsolutePath(),
                        "--out",output.getAbsolutePath(),"--device",device);
                    if(action.equals("melody"))args.add("--melody-only");
                }
                if(toolNoFlash && !tool.equals("codec"))args.add("--no-fa");
                if(GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                int result=YueEngine.runTool(tool,args.toArray(new String[0]),log.getAbsolutePath());
                if(GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                if(result!=0 || !output.isFile() || output.length()==0)
                    throw new java.io.IOException("YuE2 "+action+" failed ("+result+"). "+YueEngine.logTail());
                if(action.startsWith("encode")) {
                    final File resultFile=output;output=null;
                    runOnUiThread(()->new android.app.AlertDialog.Builder(this)
                        .setTitle(UiText.pick(this,"Латенты созданы","Latents created"))
                        .setMessage(resultFile.getName())
                        .setPositiveButton(UiText.pick(this,"Сохранить в Downloads","Save to Downloads"),
                            (dialog,which)->libraryPage.export(resultFile))
                        .setNegativeButton(UiText.pick(this,"Закрыть","Close"),null).show());
                } else if(action.startsWith("decode")) {
                    final String path=output.getAbsolutePath();
                    output=null;
                    runOnUiThread(()->{
                        if(yueLiveSession!=null){yueLiveSession.close();yueLiveSession=null;}
                        sessionTracks=new org.json.JSONArray().put(path).toString();
                        getSharedPreferences("tracks",MODE_PRIVATE).edit().putString("last",path)
                            .putString("last_batch",sessionTracks).apply();
                        updateLastPlayer();
                        Toast.makeText(this,UiText.pick(this,"Аудио декодировано","Audio decoded"),Toast.LENGTH_LONG).show();
                    });
                } else {
                    if(output.length()>16*1024*1024)throw new java.io.IOException("Result too large");
                    byte[] data=new byte[(int)output.length()];
                    try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.FileInputStream(output))){in.readFully(data);}
                    String text=new String(data,StandardCharsets.UTF_8).trim();
                    if(source!=null && "file".equals(source.getScheme())) {
                        File original=new File(source.getPath());
                        if(original.isFile() && original.getCanonicalFile().getParentFile().equals(
                            new File(publicRoot(),"tracks").getCanonicalFile()))
                            YueArtifacts.save(original,action.equals("tokenize")?"semantic_tokens":"abc",text);
                    }
                    if(action.equals("tokenize")) {
                        final File reference=input;input=null;
                        runOnUiThread(()->showYueTokenActions(text,reference));
                    } else runOnUiThread(()->{
                        yueAbc.setText(text);
                        if(!action.equals("plan"))yueCot.setSelection(action.equals("melody")?1:0);
                        saveYueSettings();
                        Toast.makeText(this,UiText.pick(this,"Партитура добавлена","Score added"),Toast.LENGTH_LONG).show();
                    });
                }
            } catch(Throwable e) {
                if(!(e instanceof java.util.concurrent.CancellationException)) {
                    GenerationService.failure=e.toString();
                    runOnUiThread(()->showError("YuE2",e.toString()));
                }
            } finally {
                if(input!=null)input.delete();
                if(output!=null)output.delete();
                runOnUiThread(()->{
                    busy=false;yueRunning=false;
                    yueProgressHandler.removeCallbacks(yueProgress);
                    yueGenerationBar.setVisibility(View.GONE);updateModels();
                    yueStatus.setText(UiText.pick(this,GenerationService.cancelled?"Остановлено":
                        GenerationService.failure!=null?"Ошибка обработки":"Обработка завершена",
                        GenerationService.cancelled?"Stopped":GenerationService.failure!=null?"Processing failed":"Processing complete"));
                });
            }
        });
        if(yueAudioTools!=null)yueAudioTools.dismissForWork();
        selectTab(1);
        if(studioScroll!=null)studioScroll.post(()->{
            android.graphics.Rect position=new android.graphics.Rect();
            yueStatus.getDrawingRect(position);
            studioScroll.offsetDescendantRectToMyCoords(yueStatus,position);
            studioScroll.smoothScrollTo(0,Math.max(0,position.top-dp(24)));
        });
        } catch(RuntimeException e) {
            busy=false;yueRunning=false;
            yueProgressHandler.removeCallbacks(yueProgress);
            yueGenerationBar.setVisibility(View.GONE);
            showError("YuE2",e.toString());
        }
    }
    private void showYueTokenActions(String tokens,File audio) {
        new android.app.AlertDialog.Builder(this)
            .setTitle(UiText.pick(this,"Семантические токены","Semantic tokens"))
            .setItems(new String[]{UiText.pick(this,"Повторный рендер","Render again"),
                UiText.pick(this,"Продолжение песни","Continue song")},(dialog,which)->{
                if(which==0) {
                    yueSemanticTokens.setText(tokens);yueSourceTokens.setText("");saveYueSettings();audio.delete();
                    selectTab(1);
                    generateYue();
                    if(yueRunning && studioScroll!=null)studioScroll.post(()->{
                        android.graphics.Rect position=new android.graphics.Rect();
                        yueStatus.getDrawingRect(position);
                        studioScroll.offsetDescendantRectToMyCoords(yueStatus,position);
                        studioScroll.smoothScrollTo(0,Math.max(0,position.top-dp(24)));
                    });
                } else showYueRange(tokens,audio);
            }).setOnCancelListener(dialog->audio.delete()).show();
    }
    void continueYueSong(String tokens,File audio) {
        if(yueToolsBusy())return;
        showYueRange(tokens,audio,false);
    }
    private void showYueRange(String tokens,File audio) { showYueRange(tokens,audio,true); }
    private void showYueRange(String tokens,File audio,boolean temporary) {
        LinearLayout panel=column();
        panel.addView(label(UiText.pick(this,"Перетащите границы выбранного участка на волне.",
            "Drag the selection boundaries on the waveform."),14,text,false));
        gap(panel,12);
        TextView range=label("",13,muted,false);panel.addView(range);gap(panel,8);
        WavePlayer player=new WavePlayer(this);
        panel.addView(player);player.setFile(audio);
        final int[] values={0,0};
        player.setRangeSelection((start,end)->{
            values[0]=start;values[1]=end;
            range.setText(String.format(Locale.ROOT,"%.2f s — %.2f s",start/1000.0,end/1000.0));
        });
        TextView apply=button(UiText.pick(this,"Использовать участок","Use selection"),true,v->{
            if(values[1]<=values[0]){
                Toast.makeText(this,UiText.pick(this,"Выберите непустой участок","Select a non-empty range"),Toast.LENGTH_LONG).show();return;
            }
            yueSemanticTokens.setText("");yueSourceTokens.setText(tokens);
            yueSourceStart.setText(String.format(Locale.ROOT,"%.3f",values[0]/1000.0));
            yueSourceEnd.setText(String.format(Locale.ROOT,"%.3f",values[1]/1000.0));
            saveYueSettings();
            player.release();
            ((android.app.Dialog)panel.getTag()).dismiss();
        });
        android.app.Dialog dialog=StudioUi.showPanel(this,UiText.pick(this,"Участок для продолжения","Continuation section"),panel,apply);
        panel.setTag(dialog);
        dialog.setOnDismissListener(d->{player.release();if(temporary)audio.delete();});
    }
    private int parseDurationDraft() {
        try { return Integer.parseInt(duration.getText().toString().trim()); }
        catch (Exception e) { return seconds; }
    }
    private void updateModels() {
        updateAceTaskAvailability();
        updateLastPlayer();
        updateLmAvailability();
        for (int i = 0; i < modelChoices.length; i++) if (modelChoices[i] != null) {
            File local = new File(modelDir(), selected[i].name);
            setSelectedModelSummary(modelChoices[i],selected[i],local.isFile() && local.length()==selected[i].size);
            if(aceDownloadButtons[i]!=null)setDownloadEnabled(aceDownloadButtons[i],!local.isFile() || local.length()!=selected[i].size);
        }
        if(!busy){modelStatus.setText("");modelStatus.setVisibility(View.GONE);}
        if(ModelDownloadService.isActive())showDownloadProgress(ModelDownloadService.name(),ModelDownloadService.progress());
    }
    private boolean aceTaskSupported(int position) {
        return position>=0 && position<ACE_TASKS.length &&
            (position<4 || (selected!=null && selected[2]!=null &&
                selected[2].name.toLowerCase(Locale.ROOT).contains("base")));
    }
    private void updateAceTaskAvailability() {
        if(aceTask==null)return;
        if(!aceTaskSupported(aceTask.getSelectedItemPosition()))aceTask.setSelection(0);
        if(aceTask.getAdapter() instanceof ArrayAdapter)
            ((ArrayAdapter<?>)aceTask.getAdapter()).notifyDataSetChanged();
    }
    private void updateLmAvailability() {
        if(useLm==null || selected==null || selected[0]==null)return;
        File model=new File(modelDir(),selected[0].name);
        boolean available=model.isFile() && model.length()==selected[0].size;
        if(!available)useLm.setChecked(false);
        useLm.setEnabled(available);
        useLm.setAlpha(available?1f:.45f);
    }
    private void loadCatalog() {
        if (busy) { Toast.makeText(this, UiText.pick(this,"Дождитесь завершения текущей задачи","Wait for the current task to finish"), Toast.LENGTH_SHORT).show(); return; }
        busy = true; modelStatus.setVisibility(View.VISIBLE); modelStatus.setText("Загрузка каталога Hugging Face…");
        io.execute(() -> {
            try {
                Models.Item[] loaded = Models.catalog();
                runOnUiThread(() -> { busy = false; catalog = loaded; updateModels();
                    Toast.makeText(this, UiText.pick(this, "Каталог обновлён. Выберите модель в нужной категории.", "Catalog refreshed. Choose a model in its category."), Toast.LENGTH_LONG).show(); });
            } catch (Exception e) {
                runOnUiThread(() -> { busy = false; updateModels(); showError("Каталог недоступен", e.toString()); });
            }
        });
    }
    private void chooseIndependentModel(int kind) {
        if (!requireStorage()) return;
        if (busy) {
            Toast.makeText(this, UiText.pick(this, "Дождитесь завершения текущей задачи", "Wait for the current task to finish"), Toast.LENGTH_LONG).show();
            return;
        }
        refreshCatalogAndOpen(false,kind);
    }
    private void refreshCatalogAndOpen(boolean yue,int kind) {
        busy=true;
        TextView choice=yue?yueChoiceButtons[kind]:modelChoices[kind];
        if(choice!=null)choice.setText(UiText.pick(this,"Обновление каталога…","Refreshing catalog…"));
        io.execute(()->{
            Models.Item[] loaded=null;
            try { loaded=Models.catalog(yue); } catch(Exception ignored) {}
            final Models.Item[] result=loaded;
            runOnUiThread(()->{
                busy=false;
                if(result!=null){if(yue)yueCatalog=result;else catalog=result;}
                updateModels();updateYueModels();
                if(result==null)Toast.makeText(this,UiText.pick(this,"Каталог недоступен; показаны известные модели","Catalog unavailable; showing known models"),Toast.LENGTH_LONG).show();
                if(yue)showYueModelPicker(kind);else showIndependentModelPicker(kind);
            });
        });
    }
    private void showIndependentModelPicker(int kind) {
        java.util.LinkedHashMap<String, Models.Item> available = new java.util.LinkedHashMap<>();
        available.put(selected[kind].name, selected[kind]);
        for (Models.Item item : catalog) if (Models.kind(item.name) == kind) available.put(item.name, item);
        File[] local = modelDir().listFiles();
        if (local != null) for (File file : local)
            if (file.isFile() && Models.kind(file.getName()) == kind && !available.containsKey(file.getName()))
                available.put(file.getName(), new Models.Item(file.getName(), file.length(), ""));
        java.util.ArrayList<Models.Item> items = new java.util.ArrayList<>(available.values());
        items.sort((a, b) -> {
            boolean al = new File(modelDir(), a.name).length() == a.size;
            boolean bl = new File(modelDir(), b.name).length() == b.size;
            return al == bl ? a.name.compareToIgnoreCase(b.name) : al ? -1 : 1;
        });
        String[] names = new String[items.size()]; int current = 0;
        for (int i = 0; i < names.length; i++) {
            Models.Item item = items.get(i);
            boolean present = new File(modelDir(), item.name).isFile() && new File(modelDir(), item.name).length() == item.size;
            names[i] = item.name + String.format(Locale.ROOT, " · %.2f GB\n", item.size / 1e9) +
                UiText.pick(this, present ? "✓ На устройстве" : "↓ Не скачана", present ? "✓ On device" : "↓ Not downloaded");
            if (item.name.equals(selected[kind].name)) current = i;
        }
        String[] titles = {"LM", UiText.pick(this, "Текстовый энкодер", "Text encoder"), "DiT", "VAE"};
        LinearLayout modelList = column();
        final android.app.Dialog[] picker = {null};
        for(int index=0;index<items.size();index++) {
            Models.Item item=items.get(index);
            LinearLayout row=column(); row.setPadding(dp(14),dp(14),dp(14),dp(14));
            row.setBackground(StudioUi.surface(this,item.name.equals(selected[kind].name) ? Color.rgb(52,40,82) : StudioUi.BG,16,true));
            TextView name=label(item.name,15,text,true); row.addView(name);
            File localFile=new File(modelDir(),item.name);
            boolean downloaded=localFile.isFile()&&localFile.length()==item.size;
            TextView info=label(String.format(Locale.ROOT,"%.2f GB  ·  ",item.size/1e9)+
                UiText.pick(this,downloaded ? "✓ На устройстве" : "↓ Не скачана",downloaded ? "✓ On device" : "↓ Not downloaded"),12,
                downloaded ? Color.rgb(113,220,169) : muted,false);
            row.addView(info);
            if(item.name.equals(selected[kind].name))row.addView(label(UiText.pick(this,"Выбрана","Selected"),12,accent,true));
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2); rp.bottomMargin=dp(10);
            modelList.addView(row,rp);
            row.setOnClickListener(v -> {
                if(busy)return;
                if(picker[0]!=null)picker[0].dismiss();
                if (!item.sha.isEmpty()) { saveModelChoice(kind, item); return; }
                busy = true;
                modelStatus.setVisibility(View.VISIBLE); modelStatus.setText(UiText.pick(this, "Проверка импортированной модели…", "Checking imported model…"));
                io.execute(() -> {
                    try {
                        File file = new File(modelDir(), item.name);
                        String sha = Models.digest(file, s -> runOnUiThread(() -> modelStatus.setText(s)), item.name);
                        Models.Item verified = new Models.Item(item.name, file.length(), sha);
                        runOnUiThread(() -> { busy = false; saveModelChoice(kind, verified); });
                    } catch (Exception e) {
                        runOnUiThread(() -> { busy = false; showError("Ошибка проверки модели", e.toString()); });
                    }
                });
            });
            addModelActions(row,item,false,kind,info);
        }
        picker[0]=StudioUi.showPanel(this,titles[kind],modelList);
    }
    private void saveModelChoice(int kind, Models.Item item) {
        selected[kind] = item;
        getSharedPreferences("models", MODE_PRIVATE).edit().putString("name" + kind, item.name)
            .putString("sha" + kind, item.sha).putLong("size" + kind, item.size).apply();
        updateModels();
    }
    private void chooseModel(int kind, Models.Item[] choices) {
        if (kind == 4) {
            selected = choices;
            android.content.SharedPreferences.Editor edit = getSharedPreferences("models", MODE_PRIVATE).edit();
            for (int i = 0; i < selected.length; i++)
                edit.putString("name" + i, selected[i].name).putString("sha" + i, selected[i].sha).putLong("size" + i, selected[i].size);
            edit.apply(); updateModels(); return;
        }
        String[] titles = {UiText.translate(this, "Языковая модель (LM)"), UiText.translate(this, "Текстовый энкодер"), UiText.translate(this, "Модель DiT"), "VAE"};
        java.util.ArrayList<Models.Item> filtered = new java.util.ArrayList<>();
        for (Models.Item item : catalog) if (Models.kind(item.name) == kind) filtered.add(item);
        if (filtered.isEmpty()) { showError("Каталог неполный", titles[kind] + ": нет доступных файлов"); return; }
        String[] names = new String[filtered.size()]; int current = 0;
        for (int i = 0; i < names.length; i++) {
            Models.Item item = filtered.get(i);
            names[i] = String.format(Locale.ROOT, "%s  ·  %.2f ГБ%s", item.name, item.size / 1e9,
                new File(modelDir(), item.name).length() == item.size ? "  ✓" : "");
            if (item.name.equals(choices[kind].name)) current = i;
        }
        final int[] index = {current};
        new android.app.AlertDialog.Builder(this).setTitle(titles[kind])
            .setSingleChoiceItems(names, current, (dialog, which) -> index[0] = which)
            .setNegativeButton(UiText.translate(this, "Отмена"), null)
            .setPositiveButton(UiText.translate(this, kind == 3 ? "Готово" : "Далее"), (dialog, which) -> {
                choices[kind] = filtered.get(index[0]); chooseModel(kind + 1, choices);
            }).show();
    }
    private void downloadModels() {
        downloadModels(selected.clone());
    }
    private void downloadModels(Models.Item[] downloadSelection) {
        if (!requireStorage()) return;
        if (busy) { Toast.makeText(this, "Дождитесь завершения текущей задачи", Toast.LENGTH_SHORT).show(); return; }
        long total = 0; for (Models.Item item : downloadSelection) total += item.size;
        new android.app.AlertDialog.Builder(this).setTitle(UiText.translate(this, "Скачать модели?"))
            .setMessage(downloadSelection[0].name+String.format(Locale.ROOT,"\n%.2f GB",total/1e9))
            .setNegativeButton(UiText.translate(this, "Отмена"), null).setPositiveButton(UiText.translate(this, "Скачать"), (dialog, which) -> {
                startModelDownload(downloadSelection[0],false,null);
            }).show();
    }
    private void addModelActions(LinearLayout row,Models.Item item,boolean yue,int kind,TextView info) {
        addModelActions(row,item,yue?"YuE2":"ACE",kind,info);
    }
    void addModelActions(LinearLayout row,Models.Item item,String family,int kind,TextView info) {
        LinearLayout actions=new LinearLayout(this);
        TextView download=modelDownloadAction(UiText.pick(this,"↓ Скачать","↓ Download"),()->item.name,v->{
            if(busy)return;
            if(item.sha.isEmpty()){Toast.makeText(this,UiText.pick(this,"Нет данных каталога для загрузки","No catalog data for download"),Toast.LENGTH_LONG).show();return;}
            new android.app.AlertDialog.Builder(this)
                .setTitle(UiText.pick(this,"Скачать модель?","Download model?"))
                .setMessage(item.name+String.format(Locale.ROOT,"\n%.2f GB",item.size/1e9))
                .setNegativeButton(UiText.pick(this,"Отмена","Cancel"),null)
                .setPositiveButton(UiText.pick(this,"Скачать","Download"),(dialog,which)->{
                    if(startModelDownload(item,family,info)){
                        if(family.equals("HeartMuLa"))heartMuLaPage.selectModel(item);
                        else if(family.equals("MiniMax"))miniMaxPage.selectModel(kind,item);
                        else if(family.equals("LeVo"))levoPage.selectModel(kind,item.name);
                        else if(family.equals("YuE2"))saveYueModelChoice(kind,item);else saveModelChoice(kind,item);
                        info.setText(UiText.pick(this,"Подготовка загрузки…","Preparing download…"));
                        showDownloadProgress(item.name,UiText.pick(this,"Подготовка загрузки…","Preparing download…"));
                    }
                }).show();
        });
        TextView remove=button(UiText.pick(this,"Удалить","Delete"),false,v->{
            if(busy || ModelDownloadService.isActive())return;
            File file=new File(modelDir(),item.name);
            if(!file.isFile()){Toast.makeText(this,UiText.pick(this,"Файл не найден","File not found"),Toast.LENGTH_SHORT).show();return;}
            new android.app.AlertDialog.Builder(this)
                .setTitle(UiText.pick(this,"Удалить модель?","Delete model?")).setMessage(item.name)
                .setNegativeButton(UiText.pick(this,"Отмена","Cancel"),null)
                .setPositiveButton(UiText.pick(this,"Удалить","Delete"),(dialog,which)->{
                    if(!file.delete()){showError("Ошибка",UiText.pick(this,"Не удалось удалить файл","Could not delete file"));return;}
                    getSharedPreferences("verified_models",MODE_PRIVATE).edit().remove(item.name).apply();
                    info.setText(UiText.pick(this,"↓ Не скачана","↓ Not downloaded"));info.setTextColor(muted);
                    refreshModelActions(row,file);
                    updateModels();updateYueModels();if(levoPage!=null)levoPage.updateModels();
                }).show();
        });
        LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,-2,1);first.rightMargin=dp(6);
        actions.addView(download,first);actions.addView(remove,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(-1,-2);ap.topMargin=dp(8);row.addView(actions,ap);
        row.setTag(new Object[]{download,remove,item.size});
        refreshModelActions(row,new File(modelDir(),item.name));
        if(ModelDownloadService.isActive() && item.name.equals(ModelDownloadService.name())){
            downloadInfo=info;downloadInfoName=item.name;
            info.setText(ModelDownloadService.progress());
            updateDownloadCancelButtons();
        }
    }
    void refreshModelActions(LinearLayout row,File file) {
        Object tag=row.getTag();if(!(tag instanceof Object[]))return;
        Object[] values=(Object[])tag;
        TextView download=(TextView)values[0],remove=(TextView)values[1];
        boolean exists=file.isFile(), complete=exists && file.length()==(Long)values[2];
        download.setVisibility(complete?View.GONE:View.VISIBLE);
        remove.setVisibility(exists?View.VISIBLE:View.GONE);
        setDownloadEnabled(download,!complete);
    }
    void showError(String title, String message) {
        if(isFinishing() || isDestroyed())return;
        new android.app.AlertDialog.Builder(this).setTitle(UiText.translate(this, title)).setMessage(UiText.translate(this, message)).setPositiveButton(UiText.translate(this, "Понятно"), null).show();
    }
    private void generate() {
        generate(false);
    }
    private void generate(boolean confirmedLongVulkan) {
        if (!requireStorage()) return;
        if(GenerationService.active)return;
        if (busy) { Toast.makeText(this, "Дождитесь завершения текущей задачи", Toast.LENGTH_SHORT).show(); return; }
        String prompt = caption.getText().toString().trim();
        try { seconds=Integer.parseInt(duration.getText().toString().trim()); if(seconds<10 || seconds>600)throw new IllegalArgumentException(); }
        catch(Exception e) { duration.setError("10–600"); return; }
        final String songTitle = aceTitle.getText().toString().trim();
        final String lmMode=(String)aceLmMode.getSelectedItem(),audioCodes=aceAudioCodes.getText().toString().trim();
        final Uri referenceAudio=aceReference;
        final String referenceSuffix=aceReferenceSuffix;
        final long lmSeed;
        final int peakClip;
        try{
            lmSeed=Long.parseLong(aceLmSeed.getText().toString().trim());
            peakClip=Integer.parseInt(acePeakClip.getText().toString().trim());
            if(lmSeed< -1 || lmSeed>0xffffffffL || peakClip<0 || peakClip>999)throw new IllegalArgumentException();
            if(!audioCodes.isEmpty() && !audioCodes.matches("\\d+(\\s*,\\s*\\d+)*"))throw new IllegalArgumentException();
        }catch(Exception e){showError("ACE-Step",UiText.pick(this,"Проверьте LM seed, peak clip и аудиокоды","Check LM seed, peak clip and audio codes"));return;}
        final String outputFormat=(String)aceOutput.getSelectedItem();
        final int bitrate;
        try{bitrate=Integer.parseInt(aceBitrate.getText().toString().trim());if(bitrate<32 || bitrate>320)throw new IllegalArgumentException();}
        catch(Exception e){aceBitrate.setError("32–320");return;}
        final int batch;
        try{batch=Integer.parseInt(aceBatch.getText().toString().trim());if(batch<1 || batch>9)throw new IllegalArgumentException();}
        catch(Exception e){aceBatch.setError("1–9");return;}
        final int lmBatch;
        try{lmBatch=Integer.parseInt(aceLmBatch.getText().toString().trim());if(lmBatch<1 || lmBatch>9 || lmBatch*batch>9)throw new IllegalArgumentException();}
        catch(Exception e){aceLmBatch.setError(UiText.pick(this,"1–9; всего не более 9 треков","1–9; at most 9 tracks total"));return;}
        final String task=ACE_TASKS[aceTask.getSelectedItemPosition()];
        final Uri sourceAudio=aceSource;
        final String sourceSuffix=aceSourceSuffix;
        final String track=aceTrack.getText().toString().trim();
        if(!task.equals("text2music") && sourceAudio==null){showError("ACE-Step",UiText.pick(this,"Выберите исходное аудио WAV, MP3 или FLAC","Select source audio in WAV, MP3 or FLAC format"));return;}
        if((task.equals("lego") || task.equals("extract") || task.equals("complete")) && track.isEmpty()){
            aceTrack.setError(UiText.pick(this,"Укажите дорожку","Enter a stem"));return;
        }
        if(!aceTaskSupported(aceTask.getSelectedItemPosition())){
            showError("ACE-Step",UiText.pick(this,"Для этого режима нужна DiT-модель Base","This mode requires a Base DiT model"));return;
        }
        final double coverStrength,coverNoise,regionStart,regionEnd;
        try{
            coverStrength=Double.parseDouble(aceCoverStrength.getText().toString().trim());
            coverNoise=Double.parseDouble(aceCoverNoise.getText().toString().trim());
            regionStart=Double.parseDouble(aceRegionStart.getText().toString().trim());
            regionEnd=Double.parseDouble(aceRegionEnd.getText().toString().trim());
            if(!Double.isFinite(coverStrength)||!Double.isFinite(coverNoise)||coverStrength<0||coverStrength>1||coverNoise<0||coverNoise>1||
                !Double.isFinite(regionStart)||!Double.isFinite(regionEnd)||(regionEnd!=-1 && regionEnd<=regionStart))throw new IllegalArgumentException();
        }catch(Exception e){showError("ACE-Step",UiText.pick(this,"Проверьте параметры исходного аудио","Check source audio settings"));return;}
        final String musicKey=(String)aceKey.getSelectedItem(), language=(String)aceLanguage.getSelectedItem(),
            timeSignature=(String)aceTimeSignature.getSelectedItem();
        final String lora=selectedLora(false);
        final double loraScale;
        try{loraScale=Double.parseDouble(aceLoraScale.getText().toString().trim());if(!Double.isFinite(loraScale))throw new IllegalArgumentException();}
        catch(Exception e){aceLoraScale.setError(UiText.pick(this,"Введите число","Enter a number"));return;}
        if(!lora.isEmpty() && !new File(loraDir(false),lora).exists()){
            showError("LoRA",UiText.pick(this,"Адаптер не найден","Adapter not found"));return;
        }
        final double lmTemperature,lmCfg,lmTopP;final int lmTopK;
        try {
            lmTemperature=Double.parseDouble(aceLmSampling[0].getText().toString().trim());
            lmCfg=Double.parseDouble(aceLmSampling[1].getText().toString().trim());
            lmTopP=Double.parseDouble(aceLmSampling[2].getText().toString().trim());
            lmTopK=Integer.parseInt(aceLmSampling[3].getText().toString().trim());
            if(!Double.isFinite(lmTemperature)||lmTemperature<=0||lmTemperature>5||!Double.isFinite(lmCfg)||lmCfg<0||lmCfg>100||
                !Double.isFinite(lmTopP)||lmTopP<=0||lmTopP>1||lmTopK<0)throw new IllegalArgumentException();
        } catch(Exception e){showError("Проверьте настройки",UiText.pick(this,"Некорректные параметры LM","Invalid LM settings"));return;}
        if (prompt.isEmpty()) { caption.setError(UiText.translate(this, "Опишите музыку")); return; }
        if(!audioCodes.isEmpty() && !task.equals("text2music")){
            showError("ACE-Step",UiText.pick(this,"Аудиокоды доступны только в режиме «Текст → музыка»","Audio codes are only available in text-to-music mode"));return;
        }
        final boolean runLm = audioCodes.isEmpty() && task.equals("text2music") && useLm.isEnabled() && useLm.isChecked();
        if(!runLm && lmBatch!=1){aceLmBatch.setError(UiText.pick(this,"Для нескольких планов включите LM в режиме «Текст → музыка»","Enable LM in text-to-music mode for multiple plans"));return;}
        final String lmNegative=aceLmNegative.getText().toString();
        final boolean cotCaption=aceCotCaption.isChecked();
        final String solver=(String)aceSolver.getSelectedItem(),dcwMode=(String)aceDcwMode.getSelectedItem();
        final int substeps;
        final String timesteps=aceExtra[1].getText().toString().trim();
        final double[] extraValues=new double[4];
        try {
            substeps=Integer.parseInt(aceExtra[0].getText().toString().trim());
            if(substeps<1 || substeps>100)throw new IllegalArgumentException();
            for(int i=0;i<4;i++){
                extraValues[i]=Double.parseDouble(aceExtra[i+2].getText().toString().trim());
                if(!Double.isFinite(extraValues[i]))throw new IllegalArgumentException();
            }
            if(!timesteps.isEmpty()){
                String[] parts=timesteps.split(",",-1);
                if(parts.length<2 || parts.length>201)throw new IllegalArgumentException();
                double previous=Double.POSITIVE_INFINITY;
                for(String part:parts){
                    double t=Double.parseDouble(part.trim());
                    if(!Double.isFinite(t) || t<0 || t>1 || t>=previous)throw new IllegalArgumentException();
                    previous=t;
                }
            }
        }catch(Exception e){showError("Проверьте настройки",UiText.pick(this,
            "Проверьте параметры синтеза: STORK4 1–100; timesteps — убывающие числа от 0 до 1.",
            "Check synthesis settings: STORK4 1–100; timesteps must descend from 0 to 1."));return;}
        Models.Item[] requiredModels = runLm ? selected :
            new Models.Item[]{selected[1], selected[2], selected[3]};
        if (!Models.present(modelDir(), requiredModels)) { showError("Нет моделей", "Сначала скачайте выбранные модели для этого режима."); return; }
        if (!confirmedLongVulkan && backendSelector.getSelectedItemPosition() == 1 && seconds > 60) {
            new android.app.AlertDialog.Builder(this).setTitle(UiText.translate(this, "Длинная генерация на Vulkan"))
                .setMessage(UiText.translate(this, "Ранее длинный запуск приводил к зависанию телефона. Уменьшенные GPU-пакеты не гарантируют стабильность. Запускайте на свой риск и остановите тест при сильном нагреве или торможениях."))
                .setNegativeButton(UiText.translate(this, "Отмена"), null)
                .setPositiveButton(UiText.translate(this, "Всё равно запустить"), (dialog, which) -> generate(true)).show();
            return;
        }
        String words = instrumental.isChecked() ? "[Instrumental]" : lyrics.getText().toString().trim();
        final int steps, bpm;
        final long seed;
        final double shift, guidance;
        try {
            steps = Integer.parseInt(stepsInput.getText().toString().trim());
            seed = Long.parseLong(seedInput.getText().toString().trim());
            bpm = Integer.parseInt(bpmInput.getText().toString().trim());
            shift = Double.parseDouble(shiftInput.getText().toString().trim());
            guidance = Double.parseDouble(guidanceInput.getText().toString().trim());
            if (steps < 0 || steps > 200 || bpm < 0 || bpm > 300 || seed < -1 ||
                !Double.isFinite(shift) || shift < 0 || shift > 100 ||
                !Double.isFinite(guidance) || guidance < 0 || guidance > 100)
                throw new IllegalArgumentException();
        } catch (Exception e) {
            showError("Проверьте настройки", "Шаги: 0–200, BPM: 0–300, seed: -1 или больше, shift и guidance: 0–100.");
            return;
        }
        saveSettings();
        int length = seconds;
        int threads = threadSelector.getSelectedItemPosition()+1;
        final String device = backendSelector.getSelectedItemPosition() == 2 ? "HTP0" :
            backendSelector.getSelectedItemPosition() == 1 ? "Vulkan0" : "CPU";
        final int selectedThreads = threads;
        final int gpuFlags = (vkAsync.isChecked() ? 1 : 0) | (vkFusion.isChecked() ? 2 : 0)
            | (vkDot.isChecked() ? 4 : 0) | (vkFlash.isChecked() ? 8 : 0) | (vkCfg.isChecked() ? 16 : 0);
        final int nodes, chunk, overlap;
        try {
            nodes = Integer.parseInt(vkNodes.getText().toString().trim());
            chunk = Integer.parseInt(vkChunk.getText().toString().trim());
            overlap = Integer.parseInt(vkOverlap.getText().toString().trim());
            if (nodes < 1 || nodes > 100 || chunk < 64 || chunk > 1024 || overlap < 0 || overlap * 2 >= chunk)
                throw new IllegalArgumentException();
        } catch (Exception e) {
            showError("Проверьте Vulkan", "Узлы: 1–100; блок VAE: 64–1024; перекрытие: от 0 до значения меньше половины блока.");
            return;
        }
        Models.Item[] chosen = selected.clone();
        clearSessionTracks();
        final File previewFile;
        final LivePreviewSession preview;
        if (GenerationSettings.previewEnabled(this)) {
            if (livePreview != null) livePreview.close();
            for (WavePlayer player : batchPlayers) player.release();
            batchPlayers.clear();
            preview = new LivePreviewSession(this, lastTracks, batch * (runLm ? lmBatch : 1), length);
            previewFile = preview.prefix;
            livePreview = preview;
        } else {
            previewFile = null; preview = null;
            if (livePreview != null) livePreview.close();
            livePreview = null;
        }
        busy = true;
        aceGenerationBar.setVisibility(View.VISIBLE);
        stopRequested = false;
        Engine.prepare();
        generationStart = android.os.SystemClock.elapsedRealtime();
        progressHandler.removeCallbacks(totalTick);
        progressHandler.post(totalTick);
        generationStatus.setText("Проверка моделей перед генерацией…");
        generationConsole.setText("Проверка SHA-256 выбранных файлов.");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        requestGenerationNotifications();
        GenerationService.submit(this,false,() -> {
            boolean previewSucceeded = false;
            try {
                YueEngine.runTool("unload",new String[0],"");
                File dir = new File(publicRoot(), "tracks"); if (!dir.exists() && !dir.mkdirs()) throw new Exception("Не удалось создать папку треков");
                String base = "track-" + System.currentTimeMillis();
                Engine.setLogPath(new File(new File(publicRoot(), "logs"), base + ".log").getAbsolutePath());
                if ("HTP0".equals(device)) {
                    prepareNpuLibraries();
                }
                File request = new File(dir, base + ".json");
                File active = new File(getFilesDir(), base + "-models");
                if (!active.mkdir()) throw new Exception("Не удалось создать каталог моделей");
                for (Models.Item item : chosen) {
                    if (!runLm && item == chosen[0]) continue;
                    if (stopRequested || GenerationService.cancelled) throw new java.util.concurrent.CancellationException();
                    File source = new File(modelDir(), item.name);
                    runOnUiThread(() -> generationStatus.setText("Проверка " + item.name));
                    if (source.length() != item.size)
                        throw new Exception("Ошибка проверки модели: " + item.name);
                    android.content.SharedPreferences verified = getSharedPreferences("verified_models", MODE_PRIVATE);
                    String marker = item.sha + ":" + source.length() + ":" + source.lastModified();
                    if (!marker.equals(verified.getString(item.name, ""))) {
                        if (!Models.digest(source, s -> {
                            if (stopRequested || GenerationService.cancelled) throw new java.util.concurrent.CancellationException();
                            runOnUiThread(() -> generationStatus.setText(s));
                        }, item.name).equals(item.sha))
                            throw new Exception("Ошибка проверки модели: " + item.name);
                        verified.edit().putString(item.name, marker).apply();
                    }
                    android.system.Os.symlink(source.getAbsolutePath(), new File(active, item.name).getAbsolutePath());
                }
                JSONObject json = new JSONObject().put("caption", prompt).put("lyrics", words)
                    .put("task_type",task).put("audio_cover_strength",coverStrength).put("cover_noise_strength",coverNoise)
                    .put("repainting_start",regionStart).put("repainting_end",regionEnd).put("track",track)
                    .put("duration", length).put("output_format", outputFormat).put("mp3_bitrate",bitrate).put("synth_batch_size",batch).put("lm_batch_size",lmBatch)
                    .put("inference_steps", steps).put("seed", seed).put("bpm", bpm)
                    .put("shift", shift).put("guidance_scale", guidance)
                    .put("keyscale",musicKey).put("vocal_language",language).put("timesignature",timeSignature)
                    .put("lm_temperature",lmTemperature).put("lm_cfg_scale",lmCfg).put("lm_top_p",lmTopP).put("lm_top_k",lmTopK)
                    .put("lm_negative_prompt",lmNegative).put("use_cot_caption",cotCaption)
                    .put("lm_seed",lmSeed).put("lm_mode",lmMode).put("audio_codes",audioCodes).put("peak_clip",peakClip)
                    .put("solver",solver).put("stork_substeps",substeps).put("custom_timesteps",timesteps)
                    .put("dcw_mode",dcwMode).put("dcw_scaler",extraValues[0]).put("dcw_high_scaler",extraValues[1])
                    .put("latent_shift",extraValues[2]).put("latent_rescale",extraValues[3])
                    .put("lm_model", chosen[0].name)
                    .put("synth_model", chosen[2].name)
                    .put("vae", chosen[3].name);
                if(!lora.isEmpty())json.put("adapter",lora).put("adapter_scale",loraScale);
                try (FileOutputStream out = new FileOutputStream(request)) { out.write(json.toString().getBytes(StandardCharsets.UTF_8)); }
                File enriched = request;
                if (runLm) {
                    runOnUiThread(() -> startNativeProgress("Этап 1/2 · языковая модель"));
                    int lm = Engine.run(active.getAbsolutePath(), request.getAbsolutePath(), false, selectedThreads, device, gpuFlags, nodes, chunk, overlap);
                    if (stopRequested || GenerationService.cancelled) throw new java.util.concurrent.CancellationException();
                    if (lm != 0) throw new Exception("Ошибка языковой модели (код " + lm + "). Проверьте журнал и доступную память.");
                    enriched = new File(dir, base + "0.json");
                }
                runOnUiThread(() -> startNativeProgress(runLm ? "Этап 2/2 · синтез и декодирование" : "Без LM · синтез и декодирование"));
                Engine.setAdaptersPath(lora.isEmpty()?"":loraDir(false).getAbsolutePath());
                File sourceCopy=null;
                File referenceCopy=null;
                try {
                    if(sourceAudio!=null && !task.equals("text2music")){
                        sourceCopy=File.createTempFile("ace-source-", sourceSuffix,getCacheDir());
                        try(InputStream in=getContentResolver().openInputStream(sourceAudio);FileOutputStream out=new FileOutputStream(sourceCopy)){
                            if(in==null)throw new java.io.IOException("Cannot open source audio");
                            byte[] buffer=new byte[1048576];int n;
                            while((n=in.read(buffer))!=-1){
                                if(GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                                out.write(buffer,0,n);
                            }
                        }
                    }
                    Engine.setSourcePath(sourceCopy==null?"":sourceCopy.getAbsolutePath());
                    if(referenceAudio!=null){
                        referenceCopy=File.createTempFile("ace-reference-",referenceSuffix,getCacheDir());
                        try(InputStream in=getContentResolver().openInputStream(referenceAudio);FileOutputStream out=new FileOutputStream(referenceCopy)){
                            if(in==null)throw new java.io.IOException("Cannot open reference audio");
                            byte[] buffer=new byte[1048576];int n;
                            while((n=in.read(buffer))!=-1){
                                if(GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                                out.write(buffer,0,n);
                            }
                        }
                    }
                    Engine.setReferencePath(referenceCopy!=null?referenceCopy.getAbsolutePath():
                        task.equals("cover-nofsq") && sourceCopy!=null?sourceCopy.getAbsolutePath():"");
                    Engine.setPreviewPath(previewFile == null ? "" : previewFile.getAbsolutePath());
                    for(int i=0;i<(runLm?lmBatch:1);i++){
                        File plan=runLm?new File(dir,base+i+".json"):request;
                        int synth=Engine.run(active.getAbsolutePath(),plan.getAbsolutePath(),true,selectedThreads,device,gpuFlags,nodes,chunk,overlap);
                        if(stopRequested || GenerationService.cancelled)throw new java.util.concurrent.CancellationException();
                        if(synth!=0)throw new Exception("Ошибка синтеза (код "+synth+")");
                    }
                } finally {
                    Engine.setSourcePath("");
                    Engine.setReferencePath("");
                    if(sourceCopy!=null)sourceCopy.delete();
                    if(referenceCopy!=null)referenceCopy.delete();
                }
                if (stopRequested || GenerationService.cancelled) throw new java.util.concurrent.CancellationException();
                File audio = new File(dir, base + (runLm ? "00" : "0")+(outputFormat.equals("mp3")?".mp3":".wav"));
                if (!audio.isFile() || audio.length() <= 44) throw new Exception("Движок не создал WAV-файл");
                // Exact sidecar association for library details, independent of CLI suffixes.
                JSONObject metadata = new JSONObject(json.toString()).put("family","ACE-Step 1.5")
                    .put("use_lm", runLm).put("backend", device).put("cpu_threads", selectedThreads)
                    .put("vulkan_flags", gpuFlags).put("nodes_per_submit", nodes)
                    .put("vae_chunk", "HTP0".equals(device) ? 128 : chunk)
                    .put("vae_overlap", "HTP0".equals(device) ? 16 : overlap)
                    .put("title", songTitle.isEmpty()?base:songTitle)
                    .put("text_encoder", chosen[1].name)
                    .put("generation_seconds", (android.os.SystemClock.elapsedRealtime() - generationStart) / 1000);
                org.json.JSONArray results=new org.json.JSONArray();
                for(int n=0;n<(runLm?lmBatch:1)*batch;n++){
                    int i=n/batch,j=n%batch;
                    File song=new File(dir,base+(runLm?Integer.toString(i):"")+j+(outputFormat.equals("mp3")?".mp3":".wav"));
                    if(!song.isFile() || song.length()<=44)throw new Exception("Output missing: "+song.getName());
                    JSONObject songMeta=new JSONObject(metadata.toString()).put("lm_batch_index",i).put("batch_index",j);
                    if(runLm){
                        try(InputStream in=new java.io.FileInputStream(new File(dir,base+i+".json"));
                            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
                            byte[] data=new byte[8192];int count;while((count=in.read(data))!=-1)bytes.write(data,0,count);
                            JSONObject resolved=new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
                            java.util.Iterator<String> keys=resolved.keys();
                            while(keys.hasNext()){String key=keys.next();if(!key.equals("audio_codes"))songMeta.put(key,resolved.get(key));}
                        }
                    }
                    try(FileOutputStream out=new FileOutputStream(song.getPath()+".meta.json")){
                        out.write(songMeta.toString(2).getBytes(StandardCharsets.UTF_8));
                    }
                    results.put(song.getAbsolutePath());
                }
                getSharedPreferences("tracks",MODE_PRIVATE).edit().putString("last",results.getString(0)).putString("last_batch",results.toString()).apply();
                sessionTracks=results.toString();
                long totalSeconds = (android.os.SystemClock.elapsedRealtime() - generationStart) / 1000;
                previewSucceeded = true;
                runOnUiThread(() -> { stopNativeProgress(); progressHandler.removeCallbacks(totalTick); getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); busy = false; generationStart = 0; generationStatus.setText("Трек готов"); generationTime.setText("Время генерации песни: " + formatTime(totalSeconds)); updateModels(); Toast.makeText(this, "Трек готов за " + formatTime(totalSeconds), Toast.LENGTH_LONG).show(); });
            } catch (Throwable e) {
                GenerationService.failure=e.toString();
                if(GenerationService.cancelled)stopRequested=true;
                if (stopRequested || e instanceof java.util.concurrent.CancellationException) {
                    runOnUiThread(() -> { stopNativeProgress(); progressHandler.removeCallbacks(totalTick); getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); busy = false; generationStart = 0; generationStatus.setText("Генерация остановлена"); updateModels(); });
                    return;
                }
                String detail = e.toString();
                try { String log = Engine.logTail().trim(); if (!log.isEmpty()) detail += "\n\n" + log.substring(Math.max(0, log.length() - 2000)); }
                catch (Throwable ignored) {}
                String message = detail;
                runOnUiThread(() -> { stopNativeProgress(); progressHandler.removeCallbacks(totalTick); getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); busy = false; generationStart = 0; generationStatus.setText("Ошибка генерации"); generationConsole.setText(message); updateModels(); showError("Ошибка генерации", message); });
            } finally {
                Engine.setPreviewPath("");
                final boolean ok = previewSucceeded;
                if (preview != null) runOnUiThread(() -> { preview.finish(ok); updateLastPlayer(); });
            }
        });
    }
    private void updateLastPlayer() {
        if(lastTracks==null)return;
        LivePreviewSession preview = levoFamily ? levoLiveSession : yueFamily ? yueLiveSession : livePreview;
        if (preview != null) {
            if (preview.isPending()) return;
            if (preview.bindResults(sessionTracks, file -> libraryPage.export(file))) return;
        }
        for(WavePlayer p:batchPlayers)p.release();
        batchPlayers.clear();lastTracks.removeAllViews();
        org.json.JSONArray paths;
        try{paths=new org.json.JSONArray(sessionTracks);}
        catch(Exception e){paths=new org.json.JSONArray();}
        for(int i=0;i<paths.length();i++){
            final File file=new File(paths.optString(i));
            if(!file.isFile())continue;
            WavePlayer p=new WavePlayer(this);p.setFile(file);batchPlayers.add(p);
            TrackOutput row=TrackOutput.addTo(lastTracks,p,i,paths.length());
            row.setExport(() -> libraryPage.export(file));
        }
    }
    private void playLast() {
        String path = getSharedPreferences("tracks", MODE_PRIVATE).getString("last", "");
        if (!new File(path).isFile()) { Toast.makeText(this, "Пока нет готовых треков", Toast.LENGTH_SHORT).show(); return; }
        try {
            if (player != null) { player.release(); player = null; trackButton.setText("▶  Последний трек"); return; }
            player = new MediaPlayer(); player.setDataSource(path); player.prepare(); player.start();
            trackButton.setText("■  Остановить");
            player.setOnCompletionListener(mp -> { mp.release(); player = null; trackButton.setText("▶  Последний трек"); });
        } catch (Exception e) { if (player != null) player.release(); player = null; showError("Ошибка воспроизведения", e.toString()); }
    }
    private void exportLast() {
        String path = getSharedPreferences("tracks", MODE_PRIVATE).getString("last", "");
        if (!new File(path).isFile()) { Toast.makeText(this, "Пока нет готовых треков", Toast.LENGTH_SHORT).show(); return; }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE); intent.setType("audio/wav");
        intent.putExtra(Intent.EXTRA_TITLE, libraryPage!=null ? libraryPage.nameForExport(new File(path)) : "ace-studio.wav");
        startActivityForResult(intent, 8);
    }
    private void exportTrack(File file) {
        if(!file.isFile())return;
        exportTrack=file.getAbsolutePath();
        getSharedPreferences("tracks",MODE_PRIVATE).edit().putString("pending_export",exportTrack).apply();
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(file.getName().toLowerCase(Locale.ROOT).endsWith(".mp3")?"audio/mpeg":"audio/wav");
        intent.putExtra(Intent.EXTRA_TITLE,libraryPage!=null?libraryPage.nameForExport(file):file.getName());
        startActivityForResult(intent,8);
    }
    private void pickModels(boolean yue, int kind) {
        if (!requireStorage()) return;
        if (busy) { Toast.makeText(this, "Дождитесь завершения текущей задачи", Toast.LENGTH_SHORT).show(); return; }
        importYue=yue; importKind=kind;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
        startActivityForResult(i, PICK_MODELS);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==47){
            if(result==RESULT_OK && data!=null && data.getData()!=null && miniMaxPage!=null)
                miniMaxPage.importModel(data.getData(),getSharedPreferences("minimax_settings",0).getInt("pending_import",0));
            return;
        }
        if(request==48){
            if(result==RESULT_OK && data!=null && data.getData()!=null && heartMuLaPage!=null)
                heartMuLaPage.importModel(data.getData());
            return;
        }
        if(yueAudioTools!=null && yueAudioTools.onResult(request,result,data))return;
        if(request==31 && levoPage!=null){levoPage.onActivityResult(request,result,data);return;}
        if(request==PICK_ACE_AUDIO || request==PICK_ACE_REFERENCE){
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            Uri uri=data.getData();String name=null;
            try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(c!=null && c.moveToFirst())name=c.getString(0);
            }catch(Exception ignored){}
            String lower=name==null?"":name.toLowerCase(Locale.ROOT);
            if(!lower.endsWith(".wav") && !lower.endsWith(".mp3") && !lower.endsWith(".flac")){
                showError("ACE-Step",UiText.pick(this,"Выберите файл WAV, MP3 или FLAC","Select a WAV, MP3 or FLAC file"));return;
            }
            try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
            String suffix=lower.endsWith(".mp3")?".mp3":lower.endsWith(".flac")?".flac":".wav";
            if(request==PICK_ACE_AUDIO){aceSource=uri;aceSourceSuffix=suffix;aceSourceLabel.setText(name);}
            else{aceReference=uri;aceReferenceSuffix=suffix;aceReferenceLabel.setText(name);}
            return;
        }
        if(request==PICK_LORA){
            if(result!=RESULT_OK || data==null || data.getData()==null)return;
            final Uri uri=data.getData();final boolean yue=getSharedPreferences("lora",MODE_PRIVATE).getBoolean("pending_yue",importingYueLora);
            busy=true;
            io.execute(()->{
                File temp=null;
                try {
                    String name=null;
                    try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                        if(c!=null && c.moveToFirst())name=c.getString(0);
                    }
                    if(name==null || !name.endsWith(".safetensors") || name.contains("/") || name.contains("\\") || name.equals(".") || name.equals(".."))
                        throw new IllegalArgumentException("Expected a .safetensors file");
                    File dir=loraDir(yue);
                    if(!dir.isDirectory() && !dir.mkdirs())throw new java.io.IOException("Cannot create LoRA directory");
                    File dest=new File(dir,name);
                    if(dest.exists())throw new java.io.IOException("File already exists: "+name);
                    temp=File.createTempFile("lora-import-", ".part",dir);
                    try(InputStream in=getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(temp)){
                        if(in==null)throw new java.io.IOException("Cannot open file");
                        byte[] bytes=new byte[1048576];int n;while((n=in.read(bytes))!=-1)out.write(bytes,0,n);
                        out.getFD().sync();
                    }
                    if(temp.length()==0)throw new java.io.IOException("Empty file");
                    java.nio.file.Files.move(temp.toPath(),dest.toPath());
                    final String imported=name;
                    runOnUiThread(()->{busy=false;refreshLoraChoices(yue,imported);
                        Toast.makeText(this,UiText.pick(this,"LoRA импортирована","LoRA imported"),Toast.LENGTH_LONG).show();});
                }catch(Exception e){
                    runOnUiThread(()->{busy=false;showError("LoRA",e.toString());});
                }finally{if(temp!=null && temp.exists())temp.delete();}
            });
            return;
        }
        if (request == 8 && result == RESULT_OK && data != null && data.getData() != null) {
            Uri target = data.getData();
            File source = new File(exportTrack.isEmpty()?getSharedPreferences("tracks",MODE_PRIVATE).getString("pending_export",""):exportTrack);
            io.execute(() -> {
                try (InputStream in = new java.io.FileInputStream(source);
                     java.io.OutputStream out = getContentResolver().openOutputStream(target)) {
                    if (out == null) throw new java.io.IOException("Не удалось открыть файл");
                    byte[] buffer = new byte[1024 * 1024]; int n;
                    while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                    runOnUiThread(() -> Toast.makeText(this, "Трек сохранён", Toast.LENGTH_LONG).show());
                } catch (Exception e) { runOnUiThread(() -> showError("Ошибка экспорта", e.toString())); }
            });
            return;
        }
        if (request != PICK_MODELS || result != RESULT_OK || data == null) return;
        java.util.ArrayList<Uri> uris = new java.util.ArrayList<>();
        if (data.getClipData() != null) {
            for (int n = 0; n < data.getClipData().getItemCount(); n++) uris.add(data.getClipData().getItemAt(n).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        final boolean isYue=importYue; final int kind=importKind;
        if(kind<0 || (isYue ? kind>=2 : kind>=4))return;
        busy = true;
        (isYue ? yueChoiceButtons[kind] : modelChoices[kind]).setText(UiText.pick(this,"Импорт и проверка…","Importing and checking…"));
        io.execute(() -> {
            int ok = 0, failed = 0;
            for (Uri uri : uris) {
                File temp = null;
                try {
                    String name = null;
                    try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (c != null && c.moveToFirst()) name = c.getString(0);
                    }
                    if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".gguf") || name.contains("/") || name.contains("\\"))
                        throw new IllegalArgumentException("Нужен файл GGUF");
                    if ((isYue ? Models.yueKind(name) : Models.kind(name)) != kind)
                        throw new IllegalArgumentException("Model filename does not match selected category: " + name);
                    File dest = new File(modelDir(), name);
                    if (dest.exists()) throw new IllegalArgumentException("Файл уже существует");
                    temp = File.createTempFile("import-", ".part", modelDir());
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         FileOutputStream out = new FileOutputStream(temp)) {
                        if (in == null) throw new java.io.IOException("Не удалось открыть файл");
                        byte[] buffer = new byte[1024 * 1024]; int len;
                        while ((len = in.read(buffer)) != -1) out.write(buffer, 0, len);
                    }
                    String sha=Models.digest(temp,s->{},name);
                    if (!temp.renameTo(dest)) throw new java.io.IOException("Не удалось сохранить файл");
                    Models.Item imported=new Models.Item(name,dest.length(),sha);
                    runOnUiThread(()->{
                        if(isYue) {
                            yueSelected[kind]=imported;
                            getSharedPreferences("yue_models",MODE_PRIVATE).edit().putString("name"+kind,imported.name)
                                .putLong("size"+kind,imported.size).putString("sha"+kind,imported.sha).apply();
                        } else saveModelChoice(kind,imported);
                    });
                    ok++;
                } catch (Exception e) { failed++; if (temp != null) temp.delete(); }
            }
            int success = ok, errors = failed;
            runOnUiThread(() -> { busy = false; updateModels(); updateYueModels(); Toast.makeText(this, "Импортировано: " + success + ", ошибок: " + errors, Toast.LENGTH_LONG).show(); });
        });
    }
    @Override protected void onDestroy() { if(miniMaxPage!=null)miniMaxPage.close();if(heartMuLaPage!=null)heartMuLaPage.close();if(levoPage!=null)levoPage.close();if(livePreview!=null)livePreview.close();if(yueLiveSession!=null)yueLiveSession.close();if(levoLiveSession!=null)levoLiveSession.close();for(WavePlayer p:batchPlayers)p.release();progressHandler.removeCallbacks(serviceProgress);unregisterReceiver(downloadReceiver);downloadInfo=null;if(libraryPage!=null)libraryPage.close(); super.onDestroy(); yueProgressHandler.removeCallbacks(yueProgress); stopNativeProgress(); progressHandler.removeCallbacks(totalTick); if (player != null) player.release(); io.shutdown(); }
}
