package com.acestep.mobile;

import android.graphics.Color;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** MiniMax controls reuse the same cards, fields, pickers and download actions as other families. */
final class MiniMaxPage {
    final LinearLayout modelsView,generationView;
    private final MainActivity host;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Models.Item[] selected=new Models.Item[5];
    private final TextView[] choices=new TextView[5];
    private final TextView[] downloads=new TextView[5];
    private final java.util.Map<String,EditText> fields=new java.util.LinkedHashMap<>();
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final TextView console,time;
    private final EngineConsole consoleScroll;
    private final ProgressBar generationBar;
    private final Spinner threads;
    private volatile File logFile;
    private boolean closed,touching;
    private final Runnable progress=new Runnable(){public void run(){
        if(closed)return;
        if(GenerationService.active && GenerationService.minimax){
            status.setText(GenerationService.status);
            time.setText(t("Общее время: ","Total time: ")+String.format(Locale.ROOT,"%d:%02d",GenerationService.elapsed/60,GenerationService.elapsed%60));
            worker.execute(()->{
                String tail=readLog();
                host.runOnUiThread(()->{if(!closed)consoleScroll.update(tail);});
            });
            generationBar.setVisibility(android.view.View.VISIBLE);
            generationBar.setIndeterminate(GenerationService.percent<0);
            generationBar.setMax(100);generationBar.setProgress(Math.max(0,GenerationService.percent));
        }else{
            generationBar.setVisibility(android.view.View.GONE);
        }
        handler.postDelayed(this,1000);
    }};
    private final String[] keys={"lm_model","depth_model","cond_model","dit_model","vae_model"};
    private final String[] names;
    private final EditText caption,lyrics,title,duration,steps,seed,lmSeed,lmCfg,ditCfg,topK;
    private final TextView status;
    private final LinearLayout results;
    private final Spinner backend;
    MiniMaxPage(MainActivity host) {
        this.host=host;
        names=new String[]{t("ЯЗЫКОВАЯ МОДЕЛЬ · LM","LANGUAGE MODEL · LM"),
            t("ДЕКОДЕР КОДОВ","DEPTH DECODER"),t("ЭНКОДЕР УСЛОВИЯ","CONDITION ENCODER"),"DiT","VAE"};
        modelsView=host.card();
        modelsView.addView(host.button(t("Обновить каталог моделей","Refresh model catalog"),false,v->loadCatalog()));
        for(int i=0;i<5;i++){
            final int index=i;
            String name=prefs().getString(keys[i],"");
            long size=prefs().getLong(keys[i]+"_size",0);String sha=prefs().getString(keys[i]+"_sha","");
            if(Models.miniMaxKind(name)==i && size>0 && sha.matches("[a-f0-9]{64}"))selected[i]=new Models.Item(name,size,sha);
            host.gap(modelsView,22);
            modelsView.addView(host.label(names[i],12,StudioUi.BRAND,true));host.gap(modelsView,8);
            choices[i]=host.modelChoice(v->choose(index));modelsView.addView(choices[i]);host.gap(modelsView,6);
            downloads[i]=host.modelAction(t("↓ Скачать выбранную модель","↓ Download selected model"),v->download(index));
            modelsView.addView(downloads[i]);host.gap(modelsView,6);
            modelsView.addView(host.button(t("Импортировать GGUF","Import GGUF"),false,v->host.pickMiniMaxModel(index)));
        }
        generationView=host.card();
        generationView.addView(host.label(t("Генерация MiniMax Music 3","MiniMax Music 3 generation"),22,StudioUi.PAGE_TEXT,true));
        host.gap(generationView,10);
        title=field(t("Название трека","Track title"),"title","",1);
        title.setSingleLine(true);
        caption=field(t("Описание","Description"),"caption","",3);
        lyrics=field(t("Текст песни","Lyrics"),"lyrics","[Verse]\n",4);
        duration=field(t("Длительность (сек)","Duration (seconds)"),"duration","30",1);
        steps=field(t("Шаги генерации","Generation steps"),"steps","30",1);
        seed=field("Seed","seed","-1",1);
        lmSeed=field("LM seed","lm_seed","-1",1);
        lmCfg=field("LM CFG","lm_cfg","1.5",1);
        ditCfg=field("DiT CFG","dit_cfg","1.7",1);
        topK=field("LM Top K","lm_top_k","50",1);
        backend=new Spinner(host);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(host,android.R.layout.simple_spinner_item,host.backendOptions());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);backend.setAdapter(adapter);
        backend.setSelection(Math.max(0,Math.min(2,prefs().getInt("backend",0))));
        backend.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View view,int position,long id){prefs().edit().putInt("backend",position).apply();}
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        host.generationField(generationView,"Вычислительный бэкенд","Compute backend",backend);
        threads=new Spinner(host);
        int cores=Math.max(1,Runtime.getRuntime().availableProcessors());
        String[] threadOptions=new String[cores];
        for(int i=0;i<cores;i++)threadOptions[i]=(i+1)+" "+t("потоков","threads");
        ArrayAdapter<String> threadAdapter=new ArrayAdapter<>(host,android.R.layout.simple_spinner_item,threadOptions);
        threadAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);threads.setAdapter(threadAdapter);
        threads.setSelection(Math.max(0,Math.min(cores-1,prefs().getInt("threads",Math.min(8,cores))-1)));
        threads.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,android.view.View view,int position,long id){prefs().edit().putInt("threads",position+1).apply();}
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        host.generationField(generationView,"Потоки CPU","CPU threads",threads);
        generationView.addView(host.button(t("✦ Сгенерировать MiniMax","✦ Generate MiniMax"),true,v->generate()));host.gap(generationView,12);
        generationView.addView(host.button(t("■ Остановить","■ Stop"),false,v->{if(GenerationService.minimax)GenerationService.cancelJob();}));
        host.gap(generationView,12);
        generationView.addView(host.label(t("СОСТОЯНИЕ ГЕНЕРАЦИИ","GENERATION STATUS"),11,StudioUi.PAGE_MUTED,true));
        status=host.label(t("Ожидание запуска","Ready"),14,StudioUi.PAGE_TEXT,true);generationView.addView(status);
        generationBar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        generationBar.setIndeterminate(true);generationBar.setVisibility(android.view.View.GONE);generationView.addView(generationBar);
        time=host.label(t("Общее время: —","Total time: —"),13,StudioUi.PAGE_MUTED,false);generationView.addView(time);
        host.gap(generationView,8);
        generationView.addView(host.label(t("КОНСОЛЬ ДВИЖКА","ENGINE CONSOLE"),11,StudioUi.PAGE_MUTED,true));
        consoleScroll=new EngineConsole(host,value->touching=value);console=consoleScroll.text;
        generationView.addView(consoleScroll,new LinearLayout.LayoutParams(-1,StudioUi.dp(host,160)));
        results=host.column();generationView.addView(results);
        refresh();handler.post(progress);
    }
    private String t(String ru,String en){return UiText.pick(host,ru,en);}
    private android.content.SharedPreferences prefs(){return host.getSharedPreferences("minimax_settings",0);}
    private File dir(){return new File(StoragePaths.root(),"models");}
    private EditText field(String label,String key,String fallback,int lines){
        boolean numeric=key.equals("duration") || key.equals("steps") || key.equals("seed") ||
            key.equals("lm_seed") || key.equals("lm_cfg") || key.equals("dit_cfg") || key.equals("lm_top_k");
        EditText edit=numeric?host.numberInput(label,prefs().getString(key,fallback),
            key.equals("seed")||key.equals("lm_seed")||key.equals("lm_cfg")||key.equals("dit_cfg")):
            host.input(label,lines);
        if(!numeric)edit.setText(prefs().getString(key,fallback));
        fields.put(key,edit);
        edit.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){prefs().edit().putString(key,s.toString()).apply();}
            public void afterTextChanged(android.text.Editable s){}
        });
        host.generationField(generationView,label,label,edit);return edit;
    }
    void refresh(){
        for(int i=0;i<5;i++){
            Models.Item item=selected[i];
            boolean present=item!=null && new File(dir(),item.name).length()==item.size;
            host.setSelectedModelSummary(choices[i],item,present);
            host.setDownloadEnabled(downloads[i],item!=null && !present);
        }
    }
    private void download(int kind){
        Models.Item item=selected[kind];if(item==null)return;
        new android.app.AlertDialog.Builder(host).setTitle(t("Скачать модель?","Download model?"))
            .setMessage(item.name+String.format(Locale.ROOT,"\n%.2f GB",item.size/1e9))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(t("Скачать","Download"),(d,w)->host.startModelDownload(item,"MiniMax",null)).show();
    }
    String readLog(){
        File file=logFile;if(file==null)return "";
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            in.seek(Math.max(0,in.length()-12000));byte[] data=new byte[(int)(in.length()-in.getFilePointer())];in.readFully(data);
            return new String(data,StandardCharsets.UTF_8);
        }catch(IOException ignored){return "";}
    }
    void save(){for(java.util.Map.Entry<String,EditText> field:fields.entrySet())prefs().edit().putString(field.getKey(),field.getValue().getText().toString()).apply();}
    void close(){closed=true;handler.removeCallbacks(progress);worker.shutdown();}
    void onShown(){refresh();}
    void importModel(android.net.Uri uri,int kind){
        worker.execute(()->{
            File temporary=null;
            try{
                String name="";
                try(android.database.Cursor cursor=host.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(cursor!=null && cursor.moveToFirst())name=cursor.getString(0);
                }
                if(Models.miniMaxKind(name)!=kind || name.contains("/") || name.contains("\\"))
                    throw new IOException(t("Выберите GGUF нужного компонента.","Select a GGUF for this component."));
                dir().mkdirs();File target=new File(dir(),name);
                if(target.exists())throw new IOException(t("Файл уже существует.","File already exists."));
                temporary=File.createTempFile("minimax-import-", ".part",dir());
                try(InputStream in=host.getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(temporary)){
                    if(in==null)throw new IOException(t("Не удалось открыть файл.","Could not open file."));
                    byte[] bytes=new byte[1048576];int n;while((n=in.read(bytes))!=-1)out.write(bytes,0,n);
                }
                String sha=Models.digest(temporary,s->{},name);long size=temporary.length();
                if(!temporary.renameTo(target))throw new IOException(t("Не удалось сохранить модель.","Could not save model."));
                Models.Item item=new Models.Item(name,size,sha);
                host.runOnUiThread(()->selectModel(kind,item));
            }catch(Exception e){host.runOnUiThread(()->host.showError("MiniMax",e.toString()));}
            finally{if(temporary!=null)temporary.delete();}
        });
    }
    void selectModel(int kind,Models.Item item){
        selected[kind]=item;
        prefs().edit().putString(keys[kind],item.name).putLong(keys[kind]+"_size",item.size)
            .putString(keys[kind]+"_sha",item.sha).apply();refresh();
    }
    private void choose(int kind){
        if(host.yueToolsBusy())return;
        worker.execute(()->{
            try {
                Models.Item[] catalog=Models.miniMaxCatalog();
                host.runOnUiThread(()->showPicker(kind,catalog));
            }catch(Exception e){host.runOnUiThread(()->host.showError("MiniMax",e.toString()));}
        });
    }
    private void showPicker(int kind,Models.Item[] catalog) {
                    if(host.isFinishing() || host.isDestroyed())return;
                    LinearLayout rows=host.column();
                    final android.app.Dialog[] dialog={null};
                    for(Models.Item item:catalog){
                        if(Models.miniMaxKind(item.name)!=kind)continue;
                        boolean present=new File(dir(),item.name).length()==item.size;
                        boolean chosen=selected[kind]!=null && selected[kind].name.equals(item.name);
                        LinearLayout row=host.column();int padding=StudioUi.dp(host,14);
                        row.setPadding(padding,padding,padding,padding);
                        row.setBackground(StudioUi.surface(host,chosen?Color.rgb(52,40,82):StudioUi.BG,16,true));
                        row.addView(host.label(item.name,15,StudioUi.PAGE_TEXT,true));
                        TextView info=host.label(String.format(Locale.ROOT,"%.2f GB · ",item.size/1e9)+
                            t(present?"✓ На устройстве":"↓ Не скачана",present?"✓ On device":"↓ Not downloaded"),
                            12,present?Color.rgb(113,220,169):StudioUi.PAGE_MUTED,false);
                        row.addView(info);
                        if(chosen)row.addView(host.label(t("Выбрана","Selected"),12,StudioUi.BRAND,true));
                        row.setOnClickListener(v->{selectModel(kind,item);dialog[0].dismiss();});
                        host.addModelActions(row,item,"MiniMax",kind,info);
                        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=StudioUi.dp(host,8);rows.addView(row,p);
                    }
                    dialog[0]=StudioUi.showPanel(host,names[kind],rows);
    }
    private void loadCatalog(){
        if(host.yueToolsBusy())return;
        worker.execute(()->{
            try{Models.miniMaxCatalog();host.runOnUiThread(()->Toast.makeText(host,
                t("Каталог обновлён. Выберите модель в нужной категории.","Catalog refreshed. Choose a model in its category."),Toast.LENGTH_LONG).show());}
            catch(Exception e){host.runOnUiThread(()->host.showError(t("Каталог недоступен","Catalog unavailable"),e.toString()));}
        });
    }
    void showDownloadProgress(String name,String progress){
        for(int i=0;i<selected.length;i++)if(selected[i]!=null && selected[i].name.equals(name))
            choices[i].setText(name+"\n"+progress);
    }
    private void generate(){
        if(host.yueToolsBusy())return;
        if(!prefs().getBoolean("license_acknowledged",false)){
            new android.app.AlertDialog.Builder(host).setTitle("MiniMax Music 3")
                .setMessage(t("Веса распространяются по MiniMax Music 3 Community License, а не Apache/MIT. Перед использованием ознакомьтесь с условиями лицензии на странице MiniMaxAI/MiniMax-Music3.",
                    "Weights use the MiniMax Music 3 Community License, not Apache/MIT. Review its terms on the MiniMaxAI/MiniMax-Music3 model page before use."))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(t("Продолжить","Continue"),(d,w)->{
                    prefs().edit().putBoolean("license_acknowledged",true).apply();generate();
                }).show();return;
        }
        if(!Models.present(dir(),selected)){host.showError("MiniMax",t("Выберите и скачайте все пять моделей.","Select and download all five models."));return;}
        final JSONObject request=new JSONObject();
        try {
            int seconds=Integer.parseInt(duration.getText().toString().trim()),count=Integer.parseInt(steps.getText().toString().trim());
            int k=Integer.parseInt(topK.getText().toString().trim());
            double lcfg=Double.parseDouble(lmCfg.getText().toString()),dcfg=Double.parseDouble(ditCfg.getText().toString());
            long noise=Long.parseLong(seed.getText().toString().trim()),lm=Long.parseLong(lmSeed.getText().toString().trim());
            if(seconds<1||seconds>300||count<1||count>200||k<1||noise< -1||lm< -1||
                !Double.isFinite(lcfg)||!Double.isFinite(dcfg)||lcfg<0||dcfg<0||
                caption.getText().toString().trim().isEmpty()||lyrics.getText().toString().trim().isEmpty())throw new IllegalArgumentException();
            request.put("caption",caption.getText().toString()).put("lyrics",lyrics.getText().toString())
                .put("duration",seconds).put("steps",count).put("seed",noise).put("lm_seed",lm)
                .put("lm_cfg",lcfg).put("dit_cfg",dcfg).put("lm_top_k",k).put("output_format","wav16");
            for(int i=0;i<5;i++)request.put(keys[i],selected[i].name);
        }catch(Exception e){host.showError("MiniMax",t("Проверьте описание, текст песни и параметры генерации.","Check the description, lyrics and generation parameters."));return;}
        android.content.SharedPreferences.Editor settings=prefs().edit();
        String[] saveKeys={"title","caption","lyrics","duration","steps","seed","lm_seed","lm_cfg","dit_cfg","lm_top_k"};
        EditText[] values={title,caption,lyrics,duration,steps,seed,lmSeed,lmCfg,ditCfg,topK};
        for(int i=0;i<values.length;i++)settings.putString(saveKeys[i],values[i].getText().toString());settings.apply();
        final String device=backend.getSelectedItemPosition()==2?"HTP0":backend.getSelectedItemPosition()==1?"Vulkan0":"CPU",songTitle=title.getText().toString();
        final int cpuThreads=threads.getSelectedItemPosition()+1;
        GenerationService.minimax=true;
        status.setText(t("Генерация MiniMax…","Generating MiniMax…"));
        try{GenerationService.submit(host,false,()->{
            try {
                YueEngine.runTool("unload",new String[0],"");
                if(device.equals("HTP0"))host.prepareNpuLibraries();
                File tracks=new File(StoragePaths.root(),"tracks"),logs=new File(StoragePaths.root(),"logs");tracks.mkdirs();logs.mkdirs();
                String base="minimax-"+System.currentTimeMillis();
                File input=new File(tracks,base+".request.json"),output=new File(tracks,base+".wav");
                try(FileOutputStream out=new FileOutputStream(input)){out.write(request.toString().getBytes(StandardCharsets.UTF_8));}
                logFile=new File(logs,base+".log");
                int result=MiniMaxEngine.run(new String[]{"--models",dir().getAbsolutePath(),"--request",input.getAbsolutePath(),
                    "--device",device,"--out",output.getAbsolutePath()},logFile.getAbsolutePath(),
                    cpuThreads);
                if(GenerationService.cancelled)return;
                if(result!=0||!output.isFile())throw new IOException(t("Ошибка движка MiniMax: ","MiniMax engine error: ")+result);
                request.put("family","MiniMax Music 3").put("title",songTitle).put("backend",device);
                try(FileOutputStream out=new FileOutputStream(output.getPath()+".meta.json")){out.write(request.toString().getBytes(StandardCharsets.UTF_8));}
                host.runOnUiThread(()->{
                    status.setText(t("Трек готов","Track ready"));results.removeAllViews();
                    WavePlayer player=new WavePlayer(host);player.setFile(output);
                    TrackOutput row=TrackOutput.addTo(results,player,0,1);row.setExport(()->host.exportMiniMax(output));
                });
            }catch(Exception e){GenerationService.failure=e.toString();host.runOnUiThread(()->{status.setText(t("Ошибка генерации","Generation failed"));host.showError("MiniMax",e.toString());});}
        });}catch(Exception e){GenerationService.minimax=false;host.showError("MiniMax",e.toString());}
    }
}
