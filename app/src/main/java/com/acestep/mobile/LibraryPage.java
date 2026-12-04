package com.acestep.mobile;

import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.Color;
import android.media.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

final class LibraryPage extends ContextWrapper {
    private final Activity host;
    final LinearLayout view;
    private ScrollView scroll;
    private long loadedStamp = Long.MIN_VALUE;
    private int refreshVersion;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout list;
    private boolean closed;
    private final ArrayList<WavePlayer> players = new ArrayList<>();
    private int dp(float n) { return StudioUi.dp(this,n); }
    private void runOnUiThread(Runnable task) { host.runOnUiThread(() -> { if(!closed)task.run(); }); }
    private String t(String ru, String en) { return UiText.pick(this, ru, en); }
    private File root() { return new File(StoragePaths.root(), "tracks"); }
    private TextView text(String value, int size) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size);
        v.setTextColor(StudioUi.PAGE_TEXT); v.setPadding(dp(4), dp(6), dp(4), dp(6)); return v;
    }
    private TextView button(String title, View.OnClickListener action) {
        TextView v = text(title, 15); v.setGravity(Gravity.CENTER);v.setTypeface(android.graphics.Typeface.DEFAULT,android.graphics.Typeface.BOLD);
        v.setPadding(dp(16),dp(15),dp(16),dp(15));
        v.setBackground(StudioUi.surface(this,Color.rgb(43,41,58),14,false));
        v.setOnClickListener(action); return v;
    }
    LibraryPage(Activity activity) {
        super(activity); host=activity;
        LinearLayout screen = new LinearLayout(this); screen.setOrientation(1);
        view=screen;
        screen.setBackgroundColor(StudioUi.PAGE_BG);
        scroll = new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout content=new LinearLayout(this);content.setOrientation(1);StudioUi.pagePadding(this,content);
        content.addView(StudioUi.brand(this),new LinearLayout.LayoutParams(-1,-2));
        View brandGap=new View(this);content.addView(brandGap,new LinearLayout.LayoutParams(1,dp(16)));
        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text(t("Мои песни","My songs"),22);title.setTypeface(null,android.graphics.Typeface.BOLD);
        heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        heading.addView(button(t("Обновить","Refresh"),v->refresh()),new LinearLayout.LayoutParams(-2,-2));
        content.addView(heading);
        list = new LinearLayout(this); list.setOrientation(1);
        content.addView(list);scroll.addView(content);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    void onShown() { if(!closed && root().lastModified()!=loadedStamp)refresh(); }
    void onHidden() { for(WavePlayer p:players)p.release(); }
    void close() { closed=true; ++refreshVersion; onHidden(); worker.shutdownNow(); }
    private JSONObject metadata(File audio) {
        File sidecar = new File(audio.getPath() + ".meta.json");
        if (sidecar.isFile()) return read(sidecar);
        String base = audio.getName().replaceFirst("\\.[^.]+$", "");
        // Older CLI outputs append one or two zeroes to the request basename.
        for (int i = 0; i < 3; i++) {
            File candidate = new File(audio.getParentFile(), base + ".json");
            if (candidate.isFile()) return read(candidate);
            if (!base.endsWith("0")) break;
            base = base.substring(0, base.length() - 1);
        }
        return new JSONObject();
    }
    private JSONObject read(File file) {
        try (InputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[8192]; int n;
            while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) { return new JSONObject(); }
    }
    private JSONObject yueReplay(File audio) {
        String path=audio.getPath().replaceFirst("\\.[^.]+$", "")+".json";
        JSONObject replay=read(new File(path));
        JSONObject analysis=YueArtifacts.read(audio);
        try {
            Iterator<String> keys=analysis.keys();
            while(keys.hasNext()){
                String key=keys.next();
                if(replay.optString(key,"").isEmpty())replay.put(key,analysis.get(key));
            }
        }catch(Exception ignored){}
        return replay.optString("semantic_tokens","").trim().isEmpty() &&
            replay.optString("abc","").trim().isEmpty() ? null : replay;
    }
    private void refresh() {
        if(closed)return;
        final int token=++refreshVersion;
        final int previousScroll=scroll.getScrollY();
        for(WavePlayer p:players)p.release();
        players.clear();
        list.removeAllViews(); list.addView(text(t("Загрузка…", "Loading…"), 14));
        worker.execute(() -> {
            File[] files = root().listFiles(f -> f.isFile() && f.getName().matches("(?i).*\\.(wav|mp3|flac|vae|nac8|nac4)$"));
            if (files == null) files = new File[0];
            Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            ArrayList<File> songs = new ArrayList<>();
            ArrayList<JSONObject> metas = new ArrayList<>();
            ArrayList<String> durations = new ArrayList<>();
            for (File file : files) {
                JSONObject meta = metadata(file);
                String duration = "—";
                if(file.getName().matches("(?i).*\\.(vae|nac8|nac4)$")) {
                    songs.add(file);metas.add(meta);durations.add(duration);continue;
                }
                MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                try {
                    retriever.setDataSource(file.getPath());
                    long seconds = Long.parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) / 1000;
                    duration = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
                } catch (Exception ignored) {
                } finally { try { retriever.release(); } catch (Exception ignored) {} }
                songs.add(file); metas.add(meta); durations.add(duration);
            }
            runOnUiThread(() -> {
                if (closed || token!=refreshVersion) return;
                loadedStamp=root().lastModified();
                list.removeAllViews();
                if (songs.isEmpty()) list.addView(text(t("Пока нет песен. Создайте первый трек.", "No songs yet. Create your first track."), 16));
                for (int i = 0; i < songs.size(); i++) addSong(songs.get(i), metas.get(i), durations.get(i));
                scroll.post(() -> { if(!closed && token==refreshVersion)scroll.scrollTo(0,previousScroll); });
            });
        });
    }
    private void addSong(File audio, JSONObject meta, String duration) {
        if(audio.getName().matches("(?i).*\\.(vae|nac8|nac4)$")) {
            addLatent(audio);return;
        }
        LinearLayout card = StudioUi.card(this);
        String title = meta.optString("title", "").trim().replace('\n', ' ');
        if(title.isEmpty())title=audio.getName();
        if (title.length() > 80) title = title.substring(0, 77) + "…";
        TextView name = text(title, 18); name.setTypeface(null,android.graphics.Typeface.BOLD); card.addView(name);
        String model=meta.optString("synth_model","");
        String family=meta.optString("family","");
        if(family.isEmpty() && !model.isEmpty())family="ACE-Step 1.5";
        if(family.isEmpty() && meta.optString("model","").toLowerCase(Locale.ROOT).startsWith("yue2-")){
            family="YuE2"; model=meta.optString("model","");
        }
        if((family.equalsIgnoreCase("YuE2") || family.equalsIgnoreCase("LeVo 2")) && model.isEmpty())model=meta.optString("model","");
        if(family.equalsIgnoreCase("HeartMuLa"))model=meta.optString("model_name",new File(meta.optString("model","")).getName());
        String unknown=t("Неизвестно","Unknown");
        TextView summary = text("♫  " + duration + "  ·  " + String.format(Locale.ROOT,"%.1f MB",audio.length()/1048576.0) +
            "  ·  " + meta.optString("backend","—") + "  ·  " + (family.isEmpty()?unknown:family),13);
        summary.setTextColor(StudioUi.PAGE_MUTED); card.addView(summary);
        TextView modelLine=text((family.equalsIgnoreCase("HeartMuLa") ? "HeartMuLa: " : family.equalsIgnoreCase("LeVo 2") ? "LeLM: " : family.equalsIgnoreCase("YuE2") ? "YuE2-3B: " : "DiT: ")+(model.isEmpty()?unknown:model),12);
        modelLine.setTextColor(StudioUi.PAGE_MUTED); card.addView(modelLine);
        TextView filename=text(audio.getName(),11); filename.setTextColor(StudioUi.PAGE_MUTED); card.addView(filename);
        View.OnLongClickListener details = v -> { details(audio, meta); return true; };
        card.setOnLongClickListener(details); name.setOnLongClickListener(details);
        summary.setOnLongClickListener(details); modelLine.setOnLongClickListener(details); filename.setOnLongClickListener(details);
        card.addView(button(t("Описание и параметры  ›","Prompt & settings  ›"),v -> details(audio,meta)));
        JSONObject replay=yueReplay(audio);
        if(replay!=null && (family.equalsIgnoreCase("YuE2") || audio.getName().startsWith("yue2-"))) {
            LinearLayout.LayoutParams extra=new LinearLayout.LayoutParams(-1,-2);extra.topMargin=dp(10);
            card.addView(button(t("Партитура и токены  ›","Score & tokens  ›"),
                v->showYueArtifacts(audio,meta,replay)),extra);
            File latent=new File(audio.getPath().replaceFirst("\\.[^.]+$", "")+".vae");
            if(latent.isFile()) {
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);
                card.addView(button(t("Сохранить латенты (.vae)","Export latents (.vae)"),
                    v->export(latent)),lp);
                LinearLayout.LayoutParams decodeParams=new LinearLayout.LayoutParams(-1,-2);decodeParams.topMargin=dp(10);
                card.addView(button(t("Декодировать латенты","Decode latents"),
                    v->{if(host instanceof MainActivity)((MainActivity)host).decodeYueLatents(latent);}),decodeParams);
            }
        }
        if(family.equalsIgnoreCase("YuE2")) {
            LinearLayout.LayoutParams toolsParams=new LinearLayout.LayoutParams(-1,-2);toolsParams.topMargin=dp(10);
            card.addView(button(t("Кавер, токенизация и латенты","Cover, tokenization & latents"),
                v->{if(host instanceof MainActivity)((MainActivity)host).openYueAudioTools(audio);}),toolsParams);
        }
        WavePlayer audioPlayer=new WavePlayer(this);
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,-2);pp.topMargin=dp(12);
        card.addView(audioPlayer,pp);audioPlayer.setFile(audio);players.add(audioPlayer);
        LinearLayout actions = new LinearLayout(this);
        actions.addView(button("↓ Downloads", v -> export(audio)), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(button(t("Удалить", "Delete"), v -> new AlertDialog.Builder(this)
            .setTitle(t("Удалить песню?", "Delete song?")).setMessage(audio.getName())
            .setNegativeButton(t("Отмена", "Cancel"), null)
            .setPositiveButton(t("Удалить", "Delete"), (d, w) -> {
                audioPlayer.release();
                if (!audio.delete()) Toast.makeText(this, t("Не удалось удалить файл", "Could not delete file"), Toast.LENGTH_LONG).show();
                else {
                    new File(audio.getPath() + ".meta.json").delete();
                    YueArtifacts.path(audio).delete();
                    if (getSharedPreferences("tracks", 0).getString("last", "").equals(audio.getPath()))
                        getSharedPreferences("tracks", 0).edit().remove("last").apply();
                }
                refresh();
            }).show()), new LinearLayout.LayoutParams(0, -2, 1));
        for(int i=0;i<actions.getChildCount();i++) {
            LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)actions.getChildAt(i).getLayoutParams();
            p.topMargin=dp(10); if(i>0)p.leftMargin=dp(6);
        }
        card.addView(actions);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2); cp.bottomMargin=dp(14);
        list.addView(card,cp);
    }
    private void addLatent(File file) {
        LinearLayout card=StudioUi.card(this);
        TextView name=text(file.getName(),16);name.setTypeface(null,android.graphics.Typeface.BOLD);
        card.addView(name);
        TextView description=text(t("Латенты YuE2","YuE2 latents")+
            String.format(Locale.ROOT," · %.1f MB",file.length()/1048576.0),13);
        description.setTextColor(StudioUi.PAGE_MUTED);card.addView(description);
        LinearLayout.LayoutParams decodeParams=new LinearLayout.LayoutParams(-1,-2);decodeParams.topMargin=dp(12);
        card.addView(button(t("Декодировать в аудио","Decode to audio"),v->{
            if(host instanceof MainActivity)((MainActivity)host).decodeYueLatents(file);
        }),decodeParams);
        LinearLayout.LayoutParams exportParams=new LinearLayout.LayoutParams(-1,-2);exportParams.topMargin=dp(8);
        card.addView(button(t("Сохранить в Downloads","Save to Downloads"),v->export(file)),exportParams);
        LinearLayout.LayoutParams deleteParams=new LinearLayout.LayoutParams(-1,-2);deleteParams.topMargin=dp(8);
        card.addView(button(t("Удалить","Delete"),v->new AlertDialog.Builder(this)
            .setTitle(t("Удалить латенты?","Delete latents?")).setMessage(file.getName())
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(t("Удалить","Delete"),(d,w)->{
                if(!file.delete())Toast.makeText(this,t("Не удалось удалить файл","Could not delete file"),Toast.LENGTH_LONG).show();
                refresh();
            }).show()),deleteParams);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=dp(14);
        list.addView(card,params);
    }
    private void showYueArtifacts(File audio,JSONObject metadata,JSONObject replay) {
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);
        final Dialog[] dialog={null};
        String abc=replay.optString("abc","");
        String tokens=replay.optString("semantic_tokens","");
        detailSection(panel,t("Партитура ABC","ABC score"),
            abc.isEmpty()?t("Партитура отсутствует","No score available"):abc);
        if(!abc.isEmpty()){
            panel.addView(button(t("Показать ноты","View music notation"),v->ScorePreview.show(host,abc)));
            TextView spacer=new TextView(this);
            panel.addView(spacer,new LinearLayout.LayoutParams(1,dp(8)));
        }
        int count=tokens.isEmpty()?0:tokens.split(",").length;
        detailSection(panel,t("Семантические токены","Semantic tokens"),
            t("Количество: ","Count: ")+count);
        panel.addView(button(t("Копировать партитуру","Copy score"),v -> copyText("ABC",abc)));
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(8);
        panel.addView(button(t("Копировать токены","Copy tokens"),v -> copyText("YuE2 tokens",tokens)),cp);
        LinearLayout.LayoutParams replayParams=new LinearLayout.LayoutParams(-1,-2);replayParams.topMargin=dp(8);
        File requestFile=new File(audio.getPath().replaceFirst("\\.[^.]+$", "")+".json");
        if(requestFile.isFile())panel.addView(button(t("Сохранить параметры повтора (JSON)","Export replay request (JSON)"),
            v->export(requestFile)),replayParams);
        for(String extension:new String[]{".abc",".csv"}) {
            File artifact=new File(audio.getPath().replaceFirst("\\.[^.]+$", "")+extension);
            if(!artifact.isFile())continue;
            LinearLayout.LayoutParams artifactParams=new LinearLayout.LayoutParams(-1,-2);artifactParams.topMargin=dp(8);
            panel.addView(button(extension.equals(".abc")?t("Сохранить партитуру ABC","Export ABC score"):
                t("Сохранить токены CSV","Export tokens CSV"),v->export(artifact)),artifactParams);
        }
        LinearLayout.LayoutParams scoreParams=new LinearLayout.LayoutParams(-1,-2);scoreParams.topMargin=dp(8);
        panel.addView(button(t("Редактировать партитуру и создать новую песню","Edit score and create a new song"),v->{
            try {
                JSONObject merged=new JSONObject(metadata.toString());
                merged.put("family","YuE2").put("abc",abc).put("semantic_tokens","").put("source_tokens","")
                    .put("lm_batch_size",1).put("synth_batch_size",1);
                if(merged.optString("cot","full").equals("off"))merged.put("cot","full");
                if(host instanceof MainActivity && ((MainActivity)host).restoreSong(merged))
                    if(dialog[0]!=null)dialog[0].dismiss();
            }catch(Exception e){Toast.makeText(this,t("Не удалось загрузить партитуру","Could not load score"),Toast.LENGTH_LONG).show();}
        }),scoreParams);
        LinearLayout.LayoutParams sourceParams=new LinearLayout.LayoutParams(-1,-2);sourceParams.topMargin=dp(8);
        TextView continueButton=button(t("Продолжить эту песню","Continue this song"),v->{
            if(host instanceof MainActivity) {
                if(dialog[0]!=null)dialog[0].dismiss();
                ((MainActivity)host).continueYueSong(tokens,audio);
            }
        });
        continueButton.setEnabled(!tokens.isEmpty());continueButton.setAlpha(tokens.isEmpty()?.35f:1f);
        panel.addView(continueButton,sourceParams);
        TextView render=button(t("Повторить рендер с этими токенами","Render again with these tokens"),v -> {
            try {
                JSONObject merged=new JSONObject(metadata.toString());
                Iterator<String> keys=replay.keys();
                while(keys.hasNext()){String key=keys.next();merged.put(key,replay.get(key));}
                merged.put("family","YuE2");
                // A replay JSON represents exactly one output, regardless of the original batch.
                merged.put("lm_batch_size",1).put("synth_batch_size",1);
                if(host instanceof MainActivity && ((MainActivity)host).restoreSong(merged)) {
                    if(dialog[0]!=null)dialog[0].dismiss();
                    Toast.makeText(this,t("Токены загружены. Можно изменить шаги и seed звука.",
                        "Tokens loaded. You can change the steps and audio seed."),Toast.LENGTH_LONG).show();
                }
            } catch(Exception e) {
                Toast.makeText(this,t("Не удалось загрузить токены","Could not load tokens"),Toast.LENGTH_LONG).show();
            }
        });
        render.setEnabled(!tokens.isEmpty());
        render.setAlpha(tokens.isEmpty()?.35f:1f);
        dialog[0]=StudioUi.showPanel(host,t("Партитура и токены YuE2","YuE2 score & tokens"),panel,render);
    }
    private void copyText(String label,String value) {
        if(value.isEmpty()) {
            Toast.makeText(this,t("Нет данных для копирования","Nothing to copy"),Toast.LENGTH_SHORT).show();return;
        }
        ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE))
            .setPrimaryClip(ClipData.newPlainText(label,value));
        Toast.makeText(this,t("Скопировано","Copied"),Toast.LENGTH_SHORT).show();
    }
    private void details(File audio, JSONObject meta) {
        StringBuilder settings = new StringBuilder();
        Iterator<String> keys = meta.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key.equals("caption") || key.equals("lyrics") || key.equals("audio_codes")) continue;
            settings.append(key).append(": ").append(meta.opt(key)).append('\n');
        }
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(1);
        if(meta.length()==0)panel.addView(text(t("Сохранённые параметры не найдены.","No saved settings found."),14));
        detailSection(panel,t("Описание","Prompt"),meta.optString("caption",meta.optString("style","—")));
        detailSection(panel,t("Текст песни","Lyrics"),meta.optString("lyrics","—"));
        detailSection(panel,t("Параметры","Settings"),settings.toString().trim());
        final Dialog[] dialog={null};
        TextView restore=button(t("Переместить в генерацию","Move to generation"),v -> {
            if(meta.length()==0){Toast.makeText(this,t("Нет сохранённых параметров","No saved settings"),Toast.LENGTH_LONG).show();return;}
            if(host instanceof MainActivity && ((MainActivity)host).restoreSong(meta)) {
                if(dialog[0]!=null)dialog[0].dismiss();
            }
        });
        String title=meta.optString("title","").trim();
        dialog[0]=StudioUi.showPanel(host,title.isEmpty()?audio.getName():title,panel,restore);
    }
    private void detailSection(LinearLayout parent,String title,String value) {
        LinearLayout section=new LinearLayout(this);section.setOrientation(1);
        section.setPadding(dp(14),dp(12),dp(14),dp(12));
        section.setBackground(StudioUi.surface(this,StudioUi.BG,16,true));
        TextView heading=text(title,13);heading.setTextColor(StudioUi.ACCENT);
        heading.setTypeface(null,android.graphics.Typeface.BOLD);section.addView(heading);
        TextView body=text(value.isEmpty()?"—":value,15);body.setLineSpacing(dp(4),1);body.setTextIsSelectable(true);section.addView(body);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);parent.addView(section,lp);
    }
    void export(File audio) {
        worker.execute(() -> {
            Uri uri = null;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, exportName(audio,metadata(audio)));
                    values.put(MediaStore.MediaColumns.MIME_TYPE, audio.getName().endsWith(".mp3") ? "audio/mpeg" :
                        audio.getName().endsWith(".flac") ? "audio/flac" :
                        audio.getName().endsWith(".json") ? "application/json" :
                        audio.getName().endsWith(".csv") ? "text/csv" :
                        audio.getName().endsWith(".abc") ? "text/plain" :
                        audio.getName().matches("(?i).*\\.(vae|nac8|nac4)$") ? "application/octet-stream" : "audio/wav");
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + StoragePaths.FOLDER);
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) throw new IOException("Could not create download");
                    try (InputStream in = new FileInputStream(audio); OutputStream out = getContentResolver().openOutputStream(uri)) { copy(in, out); }
                    values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(uri, values, null, null);
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), StoragePaths.FOLDER);
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Could not create Downloads/PortableStudioAI");
                    String name=exportName(audio,metadata(audio));
                    File dest = new File(dir, name);
                    if (dest.exists()) dest = new File(dir, System.currentTimeMillis() + "-" + name);
                    try (InputStream in = new FileInputStream(audio); OutputStream out = new FileOutputStream(dest)) { copy(in, out); }
                    MediaScannerConnection.scanFile(this, new String[]{dest.getPath()}, null, null);
                }
                runOnUiThread(() -> Toast.makeText(this, t("Сохранено в Downloads/PortableStudioAI", "Saved to Downloads/PortableStudioAI"), Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                if (uri != null) getContentResolver().delete(uri, null, null);
                runOnUiThread(() -> Toast.makeText(this, e.toString(), Toast.LENGTH_LONG).show());
            }
        });
    }
    static String exportName(File audio, JSONObject metadata) {
        String name=metadata.optString("title","").trim()
            .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("[. ]+$","");
        if(name.isEmpty() || name.equals(".") || name.equals(".."))return audio.getName();
        if(name.length()>100)name=name.substring(0,100).replaceAll("[. ]+$","");
        String original=audio.getName();int dot=original.lastIndexOf('.');
        String ext=dot<0?".wav":original.substring(dot);
        return name.toLowerCase(Locale.ROOT).endsWith(ext.toLowerCase(Locale.ROOT))?name:name+ext;
    }
    String nameForExport(File audio) { return exportName(audio,metadata(audio)); }
    private void copy(InputStream in, OutputStream out) throws IOException {
        if (out == null) throw new IOException("Could not open destination");
        byte[] data = new byte[1048576]; int n;
        while ((n = in.read(data)) != -1) out.write(data, 0, n);
    }
}
