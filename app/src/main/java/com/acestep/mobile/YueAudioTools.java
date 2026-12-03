package com.acestep.mobile;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.File;
import java.util.Locale;

/** Optional audio-to-score, tokenization, and VAE tools for YuE2. */
final class YueAudioTools {
    static final int PICK_AUDIO=41, PICK_MODEL=42, PICK_LATENT=43, PICK_REQUEST=44, PICK_SCORE=45, PICK_TOKENS=46;
    private final MainActivity host;
    private Uri audio, latent;
    private String audioSuffix=".wav";
    private String audioName="";
    private android.widget.TextView downloadButton;
    private android.widget.TextView scoreButton,melodyButton,tokenButton;
    private android.widget.TextView audioButton,importButton,encodeButton;
    private android.app.Dialog toolsDialog;
    YueAudioTools(MainActivity host){this.host=host;}
    private String t(String ru,String en){return UiText.pick(host,ru,en);}
    private void toast(String s){Toast.makeText(host,s,Toast.LENGTH_LONG).show();}
    private void pick(int request,String type){
        host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(type),request);
    }
    void show() {
        if(host.yueToolsBusy()){toast(t("Дождитесь завершения задачи","Wait for the current task"));return;}
        LinearLayout panel=host.column();
        panel.addView(host.button(t("Создать только партитуру","Generate score only"),false,v->host.yuePlanOnly()));
        host.gap(panel,12);
        panel.addView(host.button(t("Открыть параметры повтора (JSON)","Open replay request (JSON)"),false,v->pick(PICK_REQUEST,"*/*")));
        host.gap(panel,8);
        panel.addView(host.button(t("Открыть партитуру ABC","Open ABC score"),false,v->pick(PICK_SCORE,"*/*")));
        host.gap(panel,8);
        panel.addView(host.button(t("Открыть семантические токены CSV","Open semantic tokens CSV"),false,v->pick(PICK_TOKENS,"*/*")));
        host.gap(panel,12);
        panel.addView(host.label(t("Аудио для кавера или продолжения","Audio for a cover or continuation"),14,
            StudioUi.PAGE_TEXT,true));
        host.gap(panel,8);
        audioButton=host.button("",false,v->pick(PICK_AUDIO,"audio/*"));
        audioButton.setAllCaps(false);
        panel.addView(audioButton);
        host.gap(panel,8);
        importButton=host.button(t("Добавить выбранное аудио в библиотеку","Add selected audio to library"),false,v->{
            if(audio==null){toast(t("Сначала выберите аудио","Choose audio first"));return;}
            host.yueImportRecording(audio,audioSuffix,displayName(audio));
        });
        panel.addView(importButton);
        host.gap(panel,12);
        panel.addView(host.button(t("Импортировать MERT, SheetSage2 или токенизатор GGUF",
            "Import MERT, SheetSage2 or tokenizer GGUF"),false,v->pick(PICK_MODEL,"*/*")));
        host.gap(panel,12);
        downloadButton=host.button(t("Модели для кавера и токенизации","Cover and tokenization models"),
            false,v->host.yueToolModelCatalog());
        downloadButton.setAllCaps(false);
        panel.addView(downloadButton);
        updateDownloadProgress();
        host.gap(panel,12);
        scoreButton=host.button(t("Распознать партитуру","Transcribe score"),false,v->chooseModel("transcribe"));
        panel.addView(scoreButton);
        host.gap(panel,8);
        melodyButton=host.button(t("Распознать только мелодию","Transcribe melody only"),false,v->chooseModel("melody"));
        panel.addView(melodyButton);
        host.gap(panel,8);
        tokenButton=host.button(t("Получить семантические токены","Extract semantic tokens"),false,v->chooseModel("tokenize"));
        panel.addView(tokenButton);
        updateAvailability();
        host.gap(panel,8);
        encodeButton=host.button(t("Создать латенты из аудио","Encode audio to latents"),false,v->chooseEncoding());
        panel.addView(encodeButton);updateAvailability();
        host.gap(panel,12);
        panel.addView(host.button(latent==null?t("Выбрать латенты (.vae / .nac8 / .nac4)","Choose latents (.vae / .nac8 / .nac4)"):
            t("Латенты выбраны · изменить","Latents selected · change"),false,v->pick(PICK_LATENT,"*/*")));
        host.gap(panel,8);
        panel.addView(host.button(t("Декодировать латенты","Decode latents"),false,v->runCodec()));
        host.gap(panel,12);
        panel.addView(host.label(t("Для транскрипции и токенизации нужны MERT и соответствующая модель одной квантизации в папке моделей.",
            "Transcription and tokenization require MERT and the corresponding model with matching quantization in the models folder."),
            12,StudioUi.MUTED,false));
        toolsDialog=StudioUi.showPanel(host,t("Аудиоинструменты YuE2","YuE2 audio tools"),panel);
    }
    void dismissForWork() {
        if(toolsDialog!=null){toolsDialog.dismiss();toolsDialog=null;}
    }
    void updateDownloadProgress() {
        updateAvailability();
        if(downloadButton==null)return;
        File cover=selectedModel(false),token=selectedModel(true);
        String title=t("Модели для кавера и токенизации","Cover and tokenization models");
        String coverStatus=t("Кавер: ","Cover: ")+(cover==null?t("не выбрана","not selected"):cover.getName());
        String tokenStatus=t("Токенизация: ","Tokenization: ")+(token==null?t("не выбрана","not selected"):token.getName());
        android.text.SpannableString text=new android.text.SpannableString(title+"\n"+coverStatus+"\n"+tokenStatus+
            (ModelDownloadService.isPair()?"\n"+ModelDownloadService.progress():""));
        int start=title.length()+1;
        text.setSpan(new android.text.style.ForegroundColorSpan(cover==null?0xffff7d87:0xff71dca9),
            start,start+coverStatus.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        start+=coverStatus.length()+1;
        text.setSpan(new android.text.style.ForegroundColorSpan(token==null?0xffff7d87:0xff71dca9),
            start,start+tokenStatus.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        downloadButton.setText(text,android.widget.TextView.BufferType.SPANNABLE);
    }
    private void updateAvailability() {
        boolean score=audio!=null && selectedModel(false)!=null,tokens=audio!=null && selectedModel(true)!=null;
        if(scoreButton!=null)scoreButton.setAlpha(score?1f:.4f);
        if(melodyButton!=null)melodyButton.setAlpha(score?1f:.4f);
        if(tokenButton!=null)tokenButton.setAlpha(tokens?1f:.4f);
        if(importButton!=null)importButton.setAlpha(audio!=null?1f:.4f);
        if(encodeButton!=null)encodeButton.setAlpha(audio!=null?1f:.4f);
        if(audioButton!=null) {
            String title=t("Аудиофайл","Audio file");
            String status=audio==null?t("Не выбран","Not selected"):
                audioName+" · "+t("Изменить","Change");
            android.text.SpannableString label=new android.text.SpannableString(title+"\n"+status);
            label.setSpan(new android.text.style.ForegroundColorSpan(audio==null?0xffff7d87:0xff71dca9),
                title.length()+1,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            audioButton.setText(label,android.widget.TextView.BufferType.SPANNABLE);
        }
    }
    private File selectedModel(boolean tokenizer) {
        String name=host.getSharedPreferences("yue_tool_models",0)
            .getString(tokenizer?"tokenizer":"transcriber","");
        if(name.isEmpty() || name.contains("/") || name.contains("\\"))return null;
        File head=new File(host.yueModelsDirectory(),name);
        int dash=name.lastIndexOf('-');
        if(dash<0 || !head.isFile() || head.length()==0)return null;
        File base=new File(head.getParentFile(),"MERT-v2-FullSong"+name.substring(dash));
        return base.isFile() && base.length()>0?head:null;
    }
    boolean onResult(int request,int result,Intent data) {
        if(request!=PICK_AUDIO && request!=PICK_MODEL && request!=PICK_LATENT &&
            request!=PICK_REQUEST && request!=PICK_SCORE && request!=PICK_TOKENS)return false;
        if(result!=Activity.RESULT_OK || data==null || data.getData()==null)return true;
        Uri uri=data.getData();
        if(request==PICK_REQUEST || request==PICK_SCORE || request==PICK_TOKENS){
            host.yueImportText(uri,request);return true;
        }
        try{host.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
        String name=displayName(uri),lower=name.toLowerCase(Locale.ROOT);
        if(request==PICK_AUDIO){
            if(!lower.endsWith(".wav")&&!lower.endsWith(".mp3")&&!lower.endsWith(".flac")){toast(t("Выберите WAV, MP3 или FLAC","Choose WAV, MP3 or FLAC"));return true;}
            audio=uri;audioSuffix=lower.endsWith(".mp3")?".mp3":lower.endsWith(".flac")?".flac":".wav";
            audioName=name;
            updateAvailability();
            toast(t("Аудио выбрано","Audio selected"));return true;
        }
        if(request==PICK_LATENT){
            if(!lower.endsWith(".vae")&&!lower.endsWith(".nac8")&&!lower.endsWith(".nac4")){
                toast(t("Выберите файл латентов","Choose a latent file"));return true;
            }
            latent=uri;toast(t("Латенты выбраны","Latents selected"));return true;
        }
        if(!lower.endsWith(".gguf") || !(lower.startsWith("mert-v2-fullsong-") ||
            lower.startsWith("sheetsage2-") || lower.startsWith("yue2-mothersuperior-realaudio-tokenizer-"))) {
            toast(t("Выберите GGUF MERT, SheetSage2 или токенизатора","Choose a MERT, SheetSage2 or tokenizer GGUF"));return true;
        }
        host.yueImportToolModel(uri,name);
        return true;
    }
    private String displayName(Uri uri){
        try(Cursor c=host.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst())return c.getString(0);
        }catch(Exception ignored){}
        return "";
    }
    private void chooseModel(String action){
        if(audio==null){toast(t("Сначала выберите аудиофайл","Choose an audio file first"));return;}
        File selected=selectedModel(action.equals("tokenize"));
        if(selected==null) {
            toast(t("Выберите модели в разделе «Модели для кавера и токенизации».",
                "Select models in “Cover and tokenization models”."));
            return;
        }
        host.yueRunAudioTool(action,audio,audioSuffix,selected);
    }
    private void runCodec(){
        if(latent==null){toast(t("Сначала выберите латенты","Choose latents first"));return;}
        File vae=host.yueSelectedVae();
        if(vae==null||!vae.isFile()){toast(t("Выберите модель VAE","Select a VAE model"));return;}
        new android.app.AlertDialog.Builder(host).setTitle(t("Формат аудио","Audio format"))
            .setItems(new String[]{"WAV · 16-bit","WAV · 24-bit","WAV · float32","MP3"},
                (d,which)->host.yueRunAudioTool(new String[]{"decode","decode24","decode32","decodeMp3"}[which],latent,".vae",vae))
            .setNegativeButton(android.R.string.cancel,null).show();
    }
    void openAudio(File file){
        audio=Uri.fromFile(file);
        audioName=file.getName();
        String name=file.getName().toLowerCase(Locale.ROOT);
        audioSuffix=name.endsWith(".mp3")?".mp3":name.endsWith(".flac")?".flac":".wav";
        show();
    }
    void openLatents(File file){latent=Uri.fromFile(file);runCodec();}
    private void chooseEncoding(){
        if(audio==null){toast(t("Сначала выберите аудио","Choose audio first"));return;}
        File vae=host.yueSelectedVae();
        if(vae==null||!vae.isFile()){toast(t("Выберите модель VAE","Select a VAE model"));return;}
        new android.app.AlertDialog.Builder(host)
            .setTitle(t("Формат латентов","Latent format"))
            .setItems(new String[]{"VAE · float32","NAC8 · int8","NAC4 · 4-bit"},(d,which)->
                host.yueRunAudioTool(which==0?"encode":which==1?"encode8":"encode4",audio,audioSuffix,vae))
            .setNegativeButton(android.R.string.cancel,null).show();
    }
}
