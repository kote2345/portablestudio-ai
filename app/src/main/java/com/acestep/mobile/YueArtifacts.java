package com.acestep.mobile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Per-recording analysis, kept separate from the exact generated replay request. */
final class YueArtifacts {
    private YueArtifacts() {}
    static File path(File audio) { return new File(audio.getPath()+".yue.json"); }
    static JSONObject read(File audio) {
        try(FileInputStream in=new FileInputStream(path(audio));
            ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] data=new byte[8192];int n;
            while((n=in.read(data))!=-1) {
                if(out.size()+n>16*1024*1024)return new JSONObject();
                out.write(data,0,n);
            }
            return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8));
        } catch(Exception ignored) { return new JSONObject(); }
    }
    static void save(File audio,String key,String value) throws Exception {
        JSONObject data=read(audio);data.put(key,value);
        File target=path(audio);
        File temporary=File.createTempFile("yue-analysis-", ".part",audio.getParentFile());
        try {
            try(FileOutputStream out=new FileOutputStream(temporary)) {
                out.write(data.toString().getBytes(StandardCharsets.UTF_8));out.getFD().sync();
            }
            java.nio.file.Files.move(temporary.toPath(),target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally { temporary.delete(); }
    }
}
