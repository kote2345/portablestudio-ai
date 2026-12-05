package com.acestep.mobile;

import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** HeartMuLa uses the application's common controls, picker, console and output. */
final class HeartMuLaPage {
    final LinearLayout modelsView,generationView;
    private final MainActivity host;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Map<String,EditText> fields=new LinkedHashMap<>();
    private final TextView choice,download,status,time;
    private final Spinner backend,threads;
    private final EngineConsole console;
    private final ProgressBar bar;
    private final LinearLayout results;
    private Models.Item selected=Models.HEARTMULA;
    private volatile File logFile;
    private WavePlayer player;
    private LivePreviewSession preview;
    private boolean closed;
    private final Runnable tick=new Runnable(){public void run(){
        if(closed)return;
        boolean running=GenerationService.active && GenerationService.heartmula;
        bar.setVisibility(running?android.view.View.VISIBLE:android.view.View.GONE);
        if(running){
            status.setText(GenerationService.status);
            time.setText(t("Общее время: ","Total time: ")+String.format(Locale.ROOT,"%d:%02d",
                GenerationService.elapsed/60,GenerationService.elapsed%60));
            bar.setIndeterminate(GenerationService.percent<0);bar.setProgress(Math.max(0,GenerationService.percent));
        }
        if(logFile!=null)worker.execute(()->{
            String tail=EngineConsole.readTail(logFile);
            host.runOnUiThread(()->{if(!closed)console.update(tail);});
        });
        handler.postDelayed(this,1000);
    }};
    HeartMuLaPage(MainActivity host){
        this.host=host;
        String name=prefs().getString("model",Models.HEARTMULA.name);
        long size=prefs().getLong("model_size",Models.HEARTMULA.size);
        String sha=prefs().getString("model_sha",Models.HEARTMULA.sha);
        if(Models.isHeartMuLa(name) && size>0 && sha.matches("[a-f0-9]{64}"))selected=new Models.Item(name,size,sha);
        String previous=prefs().getString("log","");
        if(!previous.isEmpty())logFile=new File(previous);
        modelsView=host.card();
        modelsView.addView(host.button(t("Обновить каталог моделей","Refresh model catalog"),false,v->choose()));
        host.gap(modelsView,22);
        modelsView.addView(host.label(t("МУЗЫКАЛЬНАЯ МОДЕЛЬ · LM + КОДЕК","MUSIC MODEL · LM + CODEC"),12,StudioUi.BRAND,true));
        host.gap(modelsView,8);
        choice=host.modelChoice(v->choose());modelsView.addView(choice);host.gap(modelsView,6);
        download=host.modelDownloadAction(t("↓ Скачать выбранную модель","↓ Download selected model"),()->selected.name,v->download());
        modelsView.addView(download);host.gap(modelsView,6);
        modelsView.addView(host.button(t("Импортировать GGUF","Import GGUF"),false,v->host.pickHeartMuLaModel()));
        generationView=host.card();
        generationView.addView(host.label(t("Генерация HeartMuLa","HeartMuLa generation"),22,StudioUi.PAGE_TEXT,true));
        host.gap(generationView,10);
        field("title",t("Название трека","Track title"),"",1,false,false).setSingleLine(true);
        field("tags",t("Стилевые теги","Style tags"),"",3,false,false);
        EditText lyrics=field("lyrics",t("Текст песни","Lyrics"),"[Verse]\n",4,false,false);
        host.gap(generationView,8);
        generationView.addView(host.lyricTags(lyrics,new String[]{
            "[Intro]","[Verse]","[Prechorus]","[Chorus]","[Bridge]","[Outro]"},false));
        host.gap(generationView,12);
        field("duration",t("Длительность (сек)","Duration (seconds)"),"30",1,true,false);
        field("steps",t("Шаги генерации","Generation steps"),"3",1,true,false);
        field("seed","Seed","-1",1,true,true);
        field("temperature","Temperature","1.0",1,true,true);
        field("cfg","LM CFG","1",1,true,true);
        field("codec_cfg","HeartCodec CFG","1",1,true,true);
        field("top_k","LM Top K","50",1,true,false);
        backend=spinner(host.backendOptions(),prefs().getInt("backend",0),"backend",false);
        host.generationField(generationView,"Вычислительный бэкенд","Compute backend",backend);
        int cores=Math.max(1,Runtime.getRuntime().availableProcessors());
        String[] options=new String[cores];
        for(int i=0;i<cores;i++)options[i]=(i+1)+" "+t("потоков","threads");
        threads=spinner(options,prefs().getInt("threads",Math.min(8,cores))-1,"threads",true);
        host.generationField(generationView,"Потоки CPU","CPU threads",threads);
        generationView.addView(host.button(t("✦ Сгенерировать HeartMuLa","✦ Generate HeartMuLa"),true,v->generate()));
        host.gap(generationView,12);
        generationView.addView(host.button(t("■ Остановить","■ Stop"),false,v->{
            if(GenerationService.heartmula)GenerationService.cancelJob();
        }));
        host.gap(generationView,12);
        generationView.addView(host.label(t("СОСТОЯНИЕ ГЕНЕРАЦИИ","GENERATION STATUS"),11,StudioUi.PAGE_MUTED,true));
        status=host.label(t("Ожидание запуска","Ready"),14,StudioUi.PAGE_TEXT,true);generationView.addView(status);
        bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);bar.setVisibility(android.view.View.GONE);generationView.addView(bar);
        time=host.label(t("Общее время: —","Total time: —"),13,StudioUi.PAGE_MUTED,false);generationView.addView(time);
        host.gap(generationView,8);
        results=host.column();
        generationView.addView(results,new LinearLayout.LayoutParams(-1,-2));
        host.gap(generationView,8);
        generationView.addView(host.label(t("КОНСОЛЬ ДВИЖКА","ENGINE CONSOLE"),11,StudioUi.PAGE_MUTED,true));
        console=new EngineConsole(host,value->{});
        generationView.addView(console,new LinearLayout.LayoutParams(-1,StudioUi.dp(host,160)));
        refresh();handler.post(tick);
    }
    private String t(String ru,String en){return UiText.pick(host,ru,en);}
    private android.content.SharedPreferences prefs(){return host.getSharedPreferences("heartmula_settings",0);}
    private File dir(){return new File(StoragePaths.root(),"models");}
    private String value(String key){return fields.get(key).getText().toString();}
    private EditText field(String key,String label,String fallback,int lines,boolean numeric,boolean decimal){
        EditText input=numeric?host.numberInput(label,prefs().getString(key,fallback),decimal):host.input(label,lines);
        if(!numeric)input.setText(prefs().getString(key,fallback));
        fields.put(key,input);
        input.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){prefs().edit().putString(key,s.toString()).apply();}
            public void afterTextChanged(android.text.Editable s){}
        });
        host.generationField(generationView,label,label,input);return input;
    }
    private Spinner spinner(String[] names,int position,String key,boolean oneBased){
        Spinner view=new Spinner(host);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(host,android.R.layout.simple_spinner_item,names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);view.setAdapter(adapter);
        view.setSelection(Math.max(0,Math.min(names.length-1,position)));
        view.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,android.view.View item,int index,long id){prefs().edit().putInt(key,index+(oneBased?1:0)).apply();}
            public void onNothingSelected(AdapterView<?> parent){}
        });return view;
    }
    void refresh(){
        boolean present=new File(dir(),selected.name).length()==selected.size;
        host.setSelectedModelSummary(choice,selected,present);host.setDownloadEnabled(download,!present);
    }
    void onShown(){refresh();}
    void save(){for(Map.Entry<String,EditText> item:fields.entrySet())prefs().edit().putString(item.getKey(),item.getValue().getText().toString()).apply();}
    void close(){closed=true;handler.removeCallbacks(tick);worker.shutdown();if(player!=null)player.release();if(preview!=null)preview.close();}
    void selectModel(Models.Item item){
        selected=item;prefs().edit().putString("model",item.name).putLong("model_size",item.size).putString("model_sha",item.sha).apply();refresh();
    }
    void restore(JSONObject meta){
        for(Map.Entry<String,EditText> item:fields.entrySet())
            if(meta.has(item.getKey()))item.getValue().setText(meta.optString(item.getKey(),""));
        String device=meta.optString("backend","CPU");
        backend.setSelection(device.equals("HTP0")?2:device.equals("Vulkan0")?1:0);
        threads.setSelection(Math.max(0,Math.min(threads.getCount()-1,meta.optInt("threads",8)-1)));
        String name=meta.optString("model_name",new File(meta.optString("model","")).getName());
        if(name.equals(Models.HEARTMULA.name))selectModel(Models.HEARTMULA);
        else if(Models.isHeartMuLa(name) && meta.optLong("model_size",0)>0 && meta.optString("model_sha").matches("[a-f0-9]{64}"))
            selectModel(new Models.Item(name,meta.optLong("model_size"),meta.optString("model_sha")));
        save();
    }
    void showDownloadProgress(String name,String progress){if(selected.name.equals(name))choice.setText(name+"\n"+progress);}
    private void choose(){
        if(host.yueToolsBusy())return;
        worker.execute(()->{
            try{
                Models.Item[] catalog=Models.heartMuLaCatalog();
                host.runOnUiThread(()->EngineModelPicker.show(host,"HeartMuLa",catalog,item->Models.isHeartMuLa(item.name),
                    selected.name,"HeartMuLa",0,this::selectModel));
            }catch(Exception e){host.runOnUiThread(()->host.showError(t("Каталог недоступен","Catalog unavailable"),e.toString()));}
        });
    }
    private void download(){
        Models.Item item=selected;
        new android.app.AlertDialog.Builder(host).setTitle(t("Скачать модель?","Download model?"))
            .setMessage(item.name+String.format(Locale.ROOT,"\n%.2f GB",item.size/1e9))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(t("Скачать","Download"),(d,w)->host.startModelDownload(item,"HeartMuLa",null)).show();
    }
    void importModel(android.net.Uri uri){
        worker.execute(()->{
            File temporary=null;
            try{
                String name="";
                try(android.database.Cursor cursor=host.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(cursor!=null && cursor.moveToFirst())name=cursor.getString(0);
                }
                if(!Models.isHeartMuLa(name) || name.contains("/") || name.contains("\\"))
                    throw new IOException(t("Выберите пакет HeartMuLa GGUF.","Select a HeartMuLa GGUF package."));
                dir().mkdirs();File target=new File(dir(),name);
                if(target.exists())throw new IOException(t("Файл уже существует.","File already exists."));
                temporary=File.createTempFile("heartmula-import-",".part",dir());
                try(InputStream input=host.getContentResolver().openInputStream(uri);FileOutputStream output=new FileOutputStream(temporary)){
                    if(input==null)throw new IOException(t("Не удалось открыть файл.","Could not open file."));
                    byte[] buffer=new byte[1048576];int n;while((n=input.read(buffer))!=-1)output.write(buffer,0,n);
                }
                Models.Item item=new Models.Item(name,temporary.length(),Models.digest(temporary,s->{},name));
                if(!temporary.renameTo(target))throw new IOException(t("Не удалось сохранить модель.","Could not save model."));
                host.runOnUiThread(()->selectModel(item));
            }catch(Exception e){host.runOnUiThread(()->host.showError("HeartMuLa",e.toString()));}
            finally{if(temporary!=null)temporary.delete();}
        });
    }
    private void showOutput(File file){
        if(closed)return;
        if(player!=null)player.release();results.removeAllViews();
        player=new WavePlayer(host);player.setFile(file);
        TrackOutput row=TrackOutput.addTo(results,player,0,1);row.setExport(()->host.exportNativeTrack(file));
    }
    private void generate(){generate(false);}
    private void generate(boolean confirmedVulkan){
        if(host.yueToolsBusy())return;
        if(backend.getSelectedItemPosition()==1 && !confirmedVulkan){
            new android.app.AlertDialog.Builder(host).setTitle("Vulkan GPU")
                .setMessage(t("При проверке на Adreno 840 HeartCodec завершился ошибкой драйвера Vulkan. Работа этого режима не подтверждена. Рекомендуется CPU или Hexagon NPU. Продолжить?",
                    "HeartCodec failed with a Vulkan driver error when tested on Adreno 840. This mode is not validated. CPU or Hexagon NPU is recommended. Continue?"))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("Продолжить","Continue"),(d,w)->generate(true)).show();return;
        }
        if(!Models.present(dir(),new Models.Item[]{selected})){host.showError("HeartMuLa",t("Выберите и скачайте модель.","Select and download the model."));return;}
        final JSONObject request=new JSONObject();
        try{
            int duration=Integer.parseInt(value("duration").trim()),steps=Integer.parseInt(value("steps").trim()),k=Integer.parseInt(value("top_k").trim());
            long seed=Long.parseLong(value("seed").trim());
            double temperature=Double.parseDouble(value("temperature")),cfg=Double.parseDouble(value("cfg")),codecCfg=Double.parseDouble(value("codec_cfg"));
            if(duration<1||duration>240||steps<1||steps>200||k<1||k>8193||seed< -1||
                !Double.isFinite(temperature)||temperature<=0||!Double.isFinite(cfg)||cfg<=0||
                !Double.isFinite(codecCfg)||codecCfg<=0||value("lyrics").trim().isEmpty())throw new IllegalArgumentException();
            if(seed==-1)seed=new java.security.SecureRandom().nextLong()&Long.MAX_VALUE;
            String device=backend.getSelectedItemPosition()==2?"HTP0":backend.getSelectedItemPosition()==1?"Vulkan0":"CPU";
            request.put("model",new File(dir(),selected.name).getAbsolutePath()).put("tags",value("tags")).put("lyrics",value("lyrics"))
                .put("model_name",selected.name).put("model_size",selected.size).put("model_sha",selected.sha)
                .put("duration",duration).put("steps",steps).put("seed",seed).put("temperature",temperature)
                .put("cfg",cfg).put("codec_cfg",codecCfg).put("top_k",k).put("backend",device)
                .put("threads",threads.getSelectedItemPosition()+1).put("title",value("title")).put("family","HeartMuLa");
        }catch(Exception e){host.showError("HeartMuLa",t("Проверьте текст песни и параметры генерации.","Check the lyrics and generation parameters."));return;}
        save();
        if(preview!=null){preview.close();preview=null;}
        if(player!=null){player.release();player=null;}
        results.removeAllViews();
        if(GenerationSettings.previewEnabled(host)){
            preview=new LivePreviewSession(host,results,1,request.optInt("duration",30));
            try{request.put("preview",preview.prefix.getAbsolutePath());}catch(Exception ignored){}
        }
        final LivePreviewSession activePreview=preview;
        GenerationService.heartmula=true;
        try{GenerationService.submit(host,false,()->{
            try{
                if(GenerationService.cancelled)return;
                YueEngine.runTool("unload",new String[0],"");
                if(request.getString("backend").equals("HTP0"))host.prepareNpuLibraries();
                File tracks=new File(StoragePaths.root(),"tracks"),logs=new File(StoragePaths.root(),"logs");tracks.mkdirs();logs.mkdirs();
                String base="heartmula-"+System.currentTimeMillis();
                File output=new File(tracks,base+".wav");logFile=new File(logs,base+".log");
                request.put("output",output.getAbsolutePath());
                prefs().edit().putString("log",logFile.getAbsolutePath()).apply();
                GenerationService.nativeLogFile=logFile;
                try(FileOutputStream out=new FileOutputStream(new File(tracks,base+".request.json"))){out.write(request.toString().getBytes(StandardCharsets.UTF_8));}
                if(GenerationService.cancelled)return;
                int code=HeartMuLaEngine.run(request.toString(),logFile.getAbsolutePath());
                if(GenerationService.cancelled)return;
                if(code!=0||!output.isFile())throw new IOException(t("Ошибка движка HeartMuLa: ","HeartMuLa engine error: ")+code);
                try(FileOutputStream out=new FileOutputStream(output.getPath()+".meta.json")){out.write(request.toString().getBytes(StandardCharsets.UTF_8));}
                prefs().edit().putString("output",output.getAbsolutePath()).apply();
                host.runOnUiThread(()->{if(!closed){status.setText(t("Трек готов","Track ready"));
                    if(activePreview!=null){activePreview.finish(true);activePreview.bindResults(new org.json.JSONArray().put(output.getAbsolutePath()).toString(),host::exportNativeTrack);}
                    else showOutput(output);}});
            }catch(Exception e){GenerationService.failure=e.toString();host.runOnUiThread(()->{if(!closed){if(activePreview!=null)activePreview.finish(false);status.setText(t("Ошибка генерации","Generation failed"));host.showError("HeartMuLa",e.toString());}});}
            finally{if(GenerationService.cancelled && activePreview!=null)host.runOnUiThread(()->activePreview.finish(false));}
        });}catch(Exception e){if(activePreview!=null)activePreview.finish(false);GenerationService.heartmula=false;host.showError("HeartMuLa",e.toString());}
    }
}
