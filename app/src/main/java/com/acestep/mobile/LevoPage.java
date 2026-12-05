package com.acestep.mobile;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Main-screen controls; inference and its GGML live only in :levo. */
final class LevoPage extends ContextWrapper {
    private final MainActivity host;
    final LinearLayout modelsView, generationView;
    private LinearLayout content;
    private final Spinner[] selectors=new Spinner[3];
    private final TextView[] modelChoices=new TextView[3],downloadButtons=new TextView[3];
    private final ArrayList<ArrayList<String>> choices=new ArrayList<>();
    private EditText caption,lyrics,title,duration,steps,seed,cfg,flowCfg,temperature;
    private Spinner threads,backend;
    private TextView state;
    private TextView generate,console,time;
    private android.widget.ProgressBar progress;
    private volatile boolean active;
    private boolean serviceBound;
    private final ServiceConnection serviceConnection=new ServiceConnection(){
        @Override public void onServiceConnected(android.content.ComponentName name,android.os.IBinder binder){}
        @Override public void onServiceDisconnected(android.content.ComponentName name){
            if(!active)return;
            active=false;progress.setVisibility(View.GONE);generate.setEnabled(!importing);
            state.setText(t("Процесс LeVo завершился. Проверка причины…","LeVo process stopped. Checking the cause…"));
            if(serviceBound){try{host.unbindService(this);}catch(IllegalArgumentException ignored){}serviceBound=false;}
            query();
        }
        @Override public void onBindingDied(android.content.ComponentName name){onServiceDisconnected(name);}
    };
    private JSONArray catalog=new JSONArray();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private boolean importing;
    private String importName;
    private int importCategory;
    private boolean loadingCatalog;
    private ScrollView logScroll;
    private boolean consoleTouching;
    private String t(String ru,String en){return UiText.pick(this,ru,en);}
    private TextView label(String value){
        TextView v=host.label(value,12,StudioUi.PAGE_TEXT,true);
        host.gap(content,12);content.addView(v);return v;
    }
    private EditText field(String hint,String value,boolean multiline){
        EditText v=host.input(hint,multiline?3:1);v.setText(value);v.setSingleLine(!multiline);
        content.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;
    }
    private TextView button(String text,View.OnClickListener action){
        TextView b=host.button(text,false,action);host.gap(content,8);content.addView(b);return b;
    }
    private static int kind(String name){
        String n=name.toLowerCase(Locale.ROOT);
        if(!n.endsWith(".gguf"))return -1;
        if(n.startsWith("levo2-v2-medium-")||n.startsWith("levo2-v2-large-"))return 0;
        if(n.startsWith("levo2-v2-flow-"))return 1;
        if(n.startsWith("levo2-v2-vae-"))return 2;
        return -1;
    }
    LevoPage(MainActivity activity){
        super(activity);host=activity;
        modelsView=host.card();generationView=host.card();content=modelsView;
        label(t("Только для исследований и образования. Лицензия запрещает коммерческое и production-использование.",
            "Research and education only. The upstream license prohibits commercial and production use."));
        button(t("Лицензия","License"),v->startActivity(new Intent(Intent.ACTION_VIEW,
            Uri.parse("https://github.com/ckadirt/LeVo2.cpp/blob/cfd1635beb5ab400b1c8780a7cfd8eb0629bcafe/LICENSE"))));
        button(t("Обновить каталог моделей","Refresh model catalog"),v->refresh());
        String[] labels={t("ЯЗЫКОВАЯ МОДЕЛЬ · LM","LANGUAGE MODEL · LM"),"Flow","VAE"};
        for(int k=0;k<3;k++){
            final int index=k;choices.add(new ArrayList<>());
            host.gap(content,22);
            content.addView(host.label(labels[k],12,StudioUi.BRAND,true));
            host.gap(content,8);
            selectors[k]=new Spinner(this);
            modelChoices[k]=host.modelChoice(v->refreshAndOpen(index));content.addView(modelChoices[k]);
            selectors[k].setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onItemSelected(AdapterView<?> parent,View view,int position,long id){updateModels();}
                public void onNothingSelected(AdapterView<?> parent){}
            });
            host.gap(content,6);
            downloadButtons[k]=host.modelDownloadAction(t("↓ Скачать выбранную модель","↓ Download selected model"),()->selected(index),v->download(index));
            content.addView(downloadButtons[k]);
            button(t("Импортировать GGUF","Import GGUF"),v->{
                if(active || importing){message(t("Дождитесь завершения задачи","Wait for the current job"));return;}
                importName=null;importCategory=index;
                host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE),31);
            });
        }
        content=generationView;
        android.content.SharedPreferences p=getSharedPreferences("levo-ui",MODE_PRIVATE);
        content.addView(host.label(t("Генерация LeVo 2","LeVo 2 generation"),22,StudioUi.PAGE_TEXT,true));host.gap(content,10);
        title=host.input(t("Название песни","Song title"),1);title.setSingleLine(true);title.setText(p.getString("title",""));
        host.generationField(content,"Название трека","Track title",title);
        caption=host.input(t("Опишите музыку","Describe the music"),3);caption.setText(p.getString("caption","female, pop"));
        host.generationField(content,"Описание","Description",caption);
        lyrics=host.input("[Verse]…",4);lyrics.setText(p.getString("lyrics",""));
        host.generationField(content,"Текст песни","Lyrics",lyrics);
        host.gap(content,8);
        content.addView(host.lyricTags(lyrics,new String[]{"[intro-short]","[intro-medium]","[verse]",
            "[chorus]","[bridge]","[inst-short]","[inst-medium]","[outro-short]","[outro-medium]"},true));
        host.gap(content,12);
        duration=host.numberInput(t("Длительность (сек)","Duration (seconds)"),p.getString("duration","10"),false);
        host.generationField(content,"Длительность (сек)","Duration (seconds)",duration);
        steps=host.numberInput("Steps",p.getString("steps","3"),false);
        host.generationField(content,"Шаги генерации","Generation steps",steps);
        seed=host.numberInput("Seed",p.getString("seed","-1"),true);
        host.generationField(content,"Seed","Seed",seed);
        cfg=host.numberInput("CFG scale",p.getString("cfg_scale","1"),true);
        host.generationField(content,"CFG scale","CFG scale",cfg);
        flowCfg=host.numberInput("Flow CFG scale",p.getString("flow_cfg_scale","1"),true);
        host.generationField(content,"Flow CFG scale","Flow CFG scale",flowCfg);
        temperature=host.numberInput("Temperature",p.getString("temperature","0.9"),true);
        host.generationField(content,"Temperature","Temperature",temperature);
        backend=new Spinner(this);ArrayAdapter<String> backendAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,
            new String[]{"CPU","Hexagon NPU"});
        backendAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);backend.setAdapter(backendAdapter);
        backend.setSelection(Math.max(0,Math.min(1,p.getInt("backend",0))));
        host.generationField(content,"Устройство","Backend",backend);
        int cores=Math.max(1,Runtime.getRuntime().availableProcessors());
        String[] options=new String[cores];for(int i=0;i<cores;i++)options[i]=Integer.toString(i+1);
        threads=new Spinner(this);ArrayAdapter<String> threadAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,options);
        threadAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);threads.setAdapter(threadAdapter);
        threads.setSelection(Math.max(0,Math.min(cores-1,p.getInt("threads",8)-1)));
        host.generationField(content,"Потоки CPU","CPU threads",threads);
        host.gap(content,12);
        content.addView(host.button(t("Сброс по умолчанию","Reset to defaults"),false,v->{duration.setText("10");steps.setText("3");seed.setText("-1");
            cfg.setText("1");flowCfg.setText("1");temperature.setText("0.9");threads.setSelection(Math.min(7,threads.getCount()-1));backend.setSelection(0);}));
        host.gap(content,12);
        generate=host.button(t("✦ Сгенерировать LeVo 2","✦ Generate LeVo 2"),true,v->generate());
        content.addView(generate);
        host.gap(content,12);
        content.addView(host.button(t("■ Остановить","■ Stop"),false,v->{
            if(active)startService(new Intent(this,LevoService.class).setAction("cancel"));
        }));
        host.gap(content,12);content.addView(host.label(t("СОСТОЯНИЕ ГЕНЕРАЦИИ","GENERATION STATUS"),11,StudioUi.PAGE_MUTED,true));
        state=host.label(t("Ожидание запуска","Ready"),14,StudioUi.PAGE_TEXT,true);content.addView(state);
        progress=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);progress.setVisibility(View.GONE);content.addView(progress);
        time=host.label(t("Общее время: —","Total time: —"),13,StudioUi.PAGE_MUTED,false);content.addView(time);
        host.gap(content,8);content.addView(host.label(t("КОНСОЛЬ ДВИЖКА","ENGINE CONSOLE"),11,StudioUi.PAGE_MUTED,true));
        logScroll=new ScrollView(this);
        logScroll.setFillViewport(true);
        logScroll.setFocusable(false);
        logScroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        logScroll.setBackground(StudioUi.surface(this,0xff0d0d16,12,false));
        logScroll.setOnTouchListener((v,event)->{
            consoleTouching=event.getActionMasked()!=android.view.MotionEvent.ACTION_UP &&
                event.getActionMasked()!=android.view.MotionEvent.ACTION_CANCEL;
            v.getParent().requestDisallowInterceptTouchEvent(event.getActionMasked()!=android.view.MotionEvent.ACTION_UP &&
                event.getActionMasked()!=android.view.MotionEvent.ACTION_CANCEL);return false;
        });
        console=host.label("",11,StudioUi.PAGE_MUTED,false);console.setTypeface(android.graphics.Typeface.MONOSPACE);
        console.setPadding(StudioUi.dp(this,12),StudioUi.dp(this,12),StudioUi.dp(this,12),StudioUi.dp(this,12));
        logScroll.addView(console);content.addView(logScroll,new LinearLayout.LayoutParams(-1,StudioUi.dp(this,160)));
        try{catalog=new JSONArray(new String(java.nio.file.Files.readAllBytes(LevoService.catalogFile(this).toPath()),StandardCharsets.UTF_8));}
        catch(Exception ignored){}
        populate();
        IntentFilter filter=new IntentFilter("com.acestep.mobile.LEVO_STATUS");
        if(Build.VERSION.SDK_INT>=33)host.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else host.registerReceiver(receiver,filter);
        query();
    }
    void updateModels(){
        for(int k=0;k<3;k++){
            String name=selected(k);if(modelChoices[k]==null || downloadButtons[k]==null)continue;
            try{JSONObject item=LevoService.entry(catalog,name);Models.Item selectedItem=item(item);
                boolean exists=new File(LevoService.models(),name).isFile() &&
                    new File(LevoService.models(),name).length()==selectedItem.size;
                host.setSelectedModelSummary(modelChoices[k],selectedItem,exists);
                host.setDownloadEnabled(downloadButtons[k],!exists);
            }catch(Exception e){host.setSelectedModelSummary(modelChoices[k],null,false);host.setDownloadEnabled(downloadButtons[k],false);}
        }
        if(ModelDownloadService.isActive())showDownloadProgress(ModelDownloadService.name(),ModelDownloadService.progress());
    }
    void showDownloadProgress(String name,String progress){
        for(int k=0;k<3;k++)if(modelChoices[k]!=null && name.equals(selected(k)))
            modelChoices[k].setText(name+"\n"+progress);
    }
    private Models.Item item(JSONObject value) throws Exception {
        return new Models.Item(value.getString("path"),value.getLong("size"),value.getJSONObject("lfs").getString("oid"));
    }
    void selectModel(int kind,String name){
        int index=choices.get(kind).indexOf(name);
        if(index>=0){selectors[kind].setSelection(index);updateModels();save();}
    }
    private void refreshAndOpen(int kind){
        if(active || importing)return;
        modelChoices[kind].setText(t("Обновление каталога…","Refreshing catalog…"));
        worker.execute(()->{
            JSONArray loaded=null;
            try{loaded=LevoService.catalog();
                try(FileOutputStream out=new FileOutputStream(LevoService.catalogFile(this))){
                    out.write(loaded.toString().getBytes(StandardCharsets.UTF_8));}
            }catch(Exception ignored){}
            final JSONArray result=loaded;
            runOnUiThread(()->{
                if(result!=null){catalog=result;populate();}
                else Toast.makeText(host,t("Каталог недоступен; показаны известные модели",
                    "Catalog unavailable; showing known models"),Toast.LENGTH_LONG).show();
                updateModels();showPicker(kind);
            });
        });
    }
    private void showPicker(int kind){
        ArrayList<Models.Item> items=new ArrayList<>();
        for(int i=0;i<catalog.length();i++)try{
            JSONObject obj=catalog.getJSONObject(i);
            if(kind(obj.optString("path"))==kind)items.add(item(obj));
        }catch(Exception ignored){}
        if(items.isEmpty()){Toast.makeText(host,t("Сначала обновите каталог","Refresh the model catalog first"),Toast.LENGTH_LONG).show();return;}
        items.sort((a,b)->{
            boolean al=new File(LevoService.models(),a.name).length()==a.size;
            boolean bl=new File(LevoService.models(),b.name).length()==b.size;
            return al==bl?a.name.compareToIgnoreCase(b.name):al?-1:1;
        });
        LinearLayout rows=host.column();final Dialog[] picker={null};
        for(Models.Item candidate:items){
            boolean present=new File(LevoService.models(),candidate.name).isFile() &&
                new File(LevoService.models(),candidate.name).length()==candidate.size;
            LinearLayout row=host.column();row.setPadding(host.dp(14),host.dp(14),host.dp(14),host.dp(14));
            row.setBackground(StudioUi.surface(host,candidate.name.equals(selected(kind))?
                android.graphics.Color.rgb(52,40,82):StudioUi.BG,16,true));
            row.addView(host.label(candidate.name,15,StudioUi.PAGE_TEXT,true));
            TextView info=host.label(String.format(Locale.ROOT,"%.2f GB  ·  ",candidate.size/1e9)+
                t(present?"✓ На устройстве":"↓ Не скачана",present?"✓ On device":"↓ Not downloaded"),
                12,present?android.graphics.Color.rgb(113,220,169):StudioUi.PAGE_MUTED,false);
            row.addView(info);
            if(candidate.name.equals(selected(kind)))row.addView(host.label(t("Выбрана","Selected"),12,StudioUi.BRAND,true));
            row.setOnClickListener(v->{selectModel(kind,candidate.name);if(picker[0]!=null)picker[0].dismiss();});
            host.addModelActions(row,candidate,"LeVo",kind,info);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=host.dp(8);rows.addView(row,lp);
        }
        picker[0]=StudioUi.showPanel(host,kind==0?"LeLM":kind==1?"Flow":"VAE",rows);
    }
    private String selected(int k){return selectors[k].getSelectedItem()==null?null:selectors[k].getSelectedItem().toString();}
    private void populate(){
        android.content.SharedPreferences p=getSharedPreferences("levo-ui",MODE_PRIVATE);
        for(int k=0;k<3;k++){
            String old=selected(k);if(old==null)old=p.getString("model"+k,"");
            ArrayList<String> names=choices.get(k);names.clear();
            for(int i=0;i<catalog.length();i++){String n=catalog.optJSONObject(i).optString("path");if(kind(n)==k)names.add(n);}
            Collections.sort(names);
            ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names);
            selectors[k].setAdapter(a);int at=names.indexOf(old);
            if(at<0){String preferred=k==0?"LeVo2-v2-medium-Q4_K_M.gguf":k==1?"LeVo2-v2-flow-Q4_K_M.gguf":"LeVo2-v2-vae-F16.gguf";at=names.indexOf(preferred);}
            if(at>=0)selectors[k].setSelection(at);
        }
    }
    void restore(JSONObject r){
        try{
            title.setText(r.optString("title",""));caption.setText(r.optString("caption",""));
            lyrics.setText(r.optString("lyrics",""));duration.setText(r.optString("duration","10"));
            steps.setText(r.optString("steps","3"));seed.setText(r.optString("seed","0"));
            cfg.setText(r.optString("cfg_scale","1"));flowCfg.setText(r.optString("flow_cfg_scale","1"));
            temperature.setText(r.optString("temperature","0.9"));
            if(r.has("cpu_threads"))threads.setSelection(Math.max(0,Math.min(threads.getCount()-1,r.optInt("cpu_threads")-1)));
            backend.setSelection(r.optString("backend","CPU").equals("HTP0")?1:0);
            String[] keys={"model","flow","vae"};
            for(int k=0;k<3;k++){int at=choices.get(k).indexOf(r.optString(keys[k]));if(at>=0)selectors[k].setSelection(at);}
        }catch(Exception e){message(e.toString());}
    }
    private void refresh(){
        if(loadingCatalog)return;
        loadingCatalog=true;
        state.setText(t("Загрузка каталога…","Loading catalog…"));
        worker.execute(()->{try{
            JSONArray result=LevoService.catalog();
            try(FileOutputStream out=new FileOutputStream(LevoService.catalogFile(this))){out.write(result.toString().getBytes(StandardCharsets.UTF_8));}
            runOnUiThread(()->{catalog=result;populate();state.setText(t("Каталог обновлён","Catalog updated"));});
        }catch(Exception e){runOnUiThread(()->message(e.toString()));}
        finally{loadingCatalog=false;}});
    }
    private void download(int k){
        String name=selected(k);if(name==null)return;
        if(active || importing){message(t("Дождитесь завершения задачи","Wait for the current job"));return;}
        confirmLicense(()->{
            try{JSONObject item=LevoService.entry(catalog,name);
                new AlertDialog.Builder(host).setTitle(name).setMessage(String.format(Locale.ROOT,"%.2f GB",item.getLong("size")/1e9))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(t("Скачать","Download"),(d,w)->{
                        try{host.startModelDownload(item(item),"LeVo",null);}
                        catch(Exception e){message(e.toString());}
                    }).show();
            }catch(Exception e){message(e.toString());}
        });
    }
    private void confirmLicense(Runnable action){
        new AlertDialog.Builder(host).setTitle("LeVo 2")
            .setMessage(t("Используйте только для исследований и образования. Коммерческое и production-использование запрещено лицензией.",
                "Use only for academic, research and education purposes. Commercial and production use are prohibited by the upstream license."))
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(t("Продолжить","Continue"),(d,w)->action.run()).show();
    }
    private void generate(){
        if(active || importing || GenerationService.active){message(t("Дождитесь завершения задачи","Wait for the current job"));return;}
        try{
            int seconds=Integer.parseInt(duration.getText().toString()),count=Integer.parseInt(steps.getText().toString());
            long value=Long.parseLong(seed.getText().toString());
            if(value==-1)value=new java.security.SecureRandom().nextLong()&Long.MAX_VALUE;
            if(value<0)throw new Exception(t("Seed: -1 или больше","Seed: -1 or greater"));
            float guidance=Float.parseFloat(cfg.getText().toString()),flowGuidance=Float.parseFloat(flowCfg.getText().toString()),
                temp=Float.parseFloat(temperature.getText().toString());
            if(!Float.isFinite(guidance)||!Float.isFinite(flowGuidance)||!Float.isFinite(temp)||
                guidance<0||guidance>100||flowGuidance<=0||flowGuidance>100||temp<0||temp>10)
                throw new Exception(t("Некорректное значение CFG scale или Temperature","Invalid CFG scale or temperature"));
            if(seconds<1 || seconds>270 || count<1 || count>200 || caption.getText().toString().trim().isEmpty())
                throw new Exception(t("Проверьте описание, длительность и шаги","Check description, duration and steps"));
            Intent job=new Intent(this,LevoService.class).setAction("generate").putExtra("duration",seconds)
                .putExtra("steps",count).putExtra("seed",value).putExtra("cfg_scale",guidance)
                .putExtra("cpu_threads",threads.getSelectedItemPosition()+1)
                .putExtra("npu",backend.getSelectedItemPosition()==1)
                .putExtra("flow_cfg_scale",flowGuidance).putExtra("temperature",temp).putExtra("caption",caption.getText().toString())
                .putExtra("lyrics",lyrics.getText().toString()).putExtra("title",title.getText().toString());
            String[] keys={"lm","flow","vae"};
            for(int k=0;k<3;k++){
                String name=selected(k);JSONObject item=LevoService.entry(catalog,name);
                if(new File(LevoService.models(),name).length()!=item.getLong("size"))throw new Exception(t("Скачайте или импортируйте ","Download or import ")+name);
                job.putExtra(keys[k],name);
            }
            save();job.putExtra("preview_prefix",host.levoStarted(seconds));startForegroundService(job);
        }catch(Exception e){host.levoFailed();message(e.toString());}
    }
    void save(){
        android.content.SharedPreferences.Editor e=getSharedPreferences("levo-ui",MODE_PRIVATE).edit()
            .putString("title",title.getText().toString()).putString("caption",caption.getText().toString())
            .putString("lyrics",lyrics.getText().toString()).putString("duration",duration.getText().toString())
            .putString("steps",steps.getText().toString()).putString("seed",seed.getText().toString())
            .putString("cfg_scale",cfg.getText().toString()).putString("flow_cfg_scale",flowCfg.getText().toString())
            .putString("temperature",temperature.getText().toString());
        e.putInt("threads",threads.getSelectedItemPosition()+1).putInt("backend",backend.getSelectedItemPosition());
        for(int k=0;k<3;k++)e.putString("model"+k,selected(k));e.apply();
    }
    private void message(String value){new AlertDialog.Builder(host).setMessage(value).setPositiveButton(android.R.string.ok,null).show();}
    private void runOnUiThread(Runnable task){host.runOnUiThread(()->{if(!host.isDestroyed())task.run();});}
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            active=intent.getBooleanExtra("active",false);
            if(active && !serviceBound){
                serviceBound=host.bindService(new Intent(host,LevoService.class),serviceConnection,Context.BIND_AUTO_CREATE);
            }else if(!active && serviceBound){
                host.unbindService(serviceConnection);serviceBound=false;
            }
            state.setText(intent.getStringExtra("state"));
            if(!consoleTouching){
                boolean bottom=logScroll.getChildAt(0).getBottom()<=logScroll.getHeight()+logScroll.getScrollY()+StudioUi.dp(host,32);
                console.setText(intent.getStringExtra("log"));
                if(bottom)logScroll.post(()->logScroll.fullScroll(View.FOCUS_DOWN));
            }
            long seconds=intent.getLongExtra("elapsed",0);
            time.setText(t("Общее время: ","Total time: ")+String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60));
            progress.setVisibility(active?View.VISIBLE:View.GONE);generate.setEnabled(!active && !importing);
            updateModels();
            String output=intent.getStringExtra("output");
            if(!active && output!=null && !output.isEmpty())host.levoFinished(output);
            else if(!active)host.levoFailed();
        }
    };
    void query(){host.startService(new Intent(this,LevoService.class).setAction("query"));}
    void onShown(){if(catalog.length()==0)refresh();}
    void close(){save();if(serviceBound){host.unbindService(serviceConnection);serviceBound=false;}host.unregisterReceiver(receiver);worker.shutdown();}
    void onActivityResult(int request,int result,Intent data){
        if(request!=31 || result!=Activity.RESULT_OK || data==null)return;
        Uri uri=data.getData();final int category=importCategory;
        if(uri==null)return;
        importing=true;modelChoices[category].setText(t("Импорт и проверка…","Importing and checking…"));
        worker.execute(()->{
            File part=null;
            try{
                String filename=null;
                try(android.database.Cursor c=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null && c.moveToFirst())filename=c.getString(0);
                }
                if(filename==null || kind(filename)!=category)throw new IOException(t("Имя модели не соответствует выбранной категории","Model filename does not match selected category"));
                final String name=filename;
                JSONObject item=LevoService.entry(catalog,name);LevoService.models().mkdirs();
                File dest=new File(LevoService.models(),name);if(dest.exists())throw new IOException(t("Модель уже существует","Model already exists"));
                part=File.createTempFile("levo-import-",".part",LevoService.models());long bytes=0;
                java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
                try(InputStream in=getContentResolver().openInputStream(uri);FileOutputStream out=new FileOutputStream(part)){
                    if(in==null)throw new IOException(t("Не удалось открыть модель","Cannot open model"));
                    byte[] b=new byte[1048576];int n;
                    while((n=in.read(b))!=-1){bytes+=n;if(bytes>item.getLong("size"))throw new IOException(t("Размер модели превышает ожидаемый","Model exceeds expected size"));
                        out.write(b,0,n);digest.update(b,0,n);}out.getFD().sync();}
                StringBuilder hex=new StringBuilder();for(byte b:digest.digest())hex.append(String.format("%02x",b&255));
                if(bytes!=item.getLong("size") || !hex.toString().equals(item.getJSONObject("lfs").getString("oid")))
                    throw new IOException(t("Контрольная сумма модели не совпадает","Model checksum mismatch"));
                if(!part.renameTo(dest))throw new IOException(t("Не удалось установить модель","Cannot install model"));
                runOnUiThread(()->{selectModel(category,name);Toast.makeText(host,t("Модель импортирована","Model imported"),Toast.LENGTH_LONG).show();});
            }catch(Exception e){runOnUiThread(()->message(e.toString()));}
            finally{if(part!=null && part.exists())part.delete();importing=false;runOnUiThread(this::updateModels);}
        });
    }
}
