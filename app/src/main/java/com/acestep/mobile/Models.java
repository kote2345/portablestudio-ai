package com.acestep.mobile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.ArrayList;
import org.json.JSONArray;
import org.json.JSONObject;

final class Models {
    static final class Item {
        final String name, sha;
        final long size;
        Item(String name, long size, String sha) { this.name = name; this.size = size; this.sha = sha; }
    }
    static final Item[] ITEMS = {
        new Item("acestep-5Hz-lm-0.6B-Q8_0.gguf", 709846656L, "bdaf9e292d4470f31c19cafeaca1b74936a114667e3a85e5d33b65247e9908ec"),
        new Item("Qwen3-Embedding-0.6B-Q8_0.gguf", 784144960L, "972f23255e46adfe744a0eb9a0039f3c63988f65753b0968d776e8b27168c321"),
        new Item("acestep-v15-turbo-Q4_K_M.gguf", 1445710272L, "55b4d8514850f3d0f82536f37e99673aaf48df802b5ae5b153eea32a2e2daa5e"),
        new Item("vae-BF16.gguf", 337420928L, "0599862ac5d15cd308e1d2e368373aea6c02e25ebd1737ad4a4562a0901b0ef8")
    };
    static final Item HEARTMULA = new Item("heartmula-q8_0.gguf",7659674144L,
        "8262fa15b06651fb8f8549fa1b8e506bcf45e21d29439b62ae25e10599ed91b3");
    interface Progress { void update(String text); }
    static final class DownloadControl {
        private volatile boolean cancelled;
        private HttpURLConnection connection;
        private File partial;
        synchronized void trackPartial(File file) {
            check();partial=file;
        }
        // Called by the worker only after streams and connections are closed.
        synchronized boolean discardPartial() {
            if(partial==null)return true;
            boolean removed=!partial.exists() || partial.delete();
            if(removed)partial=null;
            return removed;
        }
        void check() {
            if(cancelled)throw new java.util.concurrent.CancellationException();
        }
        synchronized void attach(HttpURLConnection value) {
            check();connection=value;
        }
        synchronized void detach(HttpURLConnection value) {
            if(connection==value)connection=null;
        }
        void cancel() {
            HttpURLConnection value;
            synchronized(this){cancelled=true;value=connection;}
            // Disconnect may block on a network operation; never do it on the UI thread.
            if(value!=null)new Thread(value::disconnect,"cancel-model-download").start();
        }
        synchronized boolean install(File part,File destination) {
            check();
            if(!part.renameTo(destination))return false;
            partial=null;return true;
        }
    }
    static boolean present(File dir, Item[] items) {
        for (Item item : items) if (item == null || new File(dir, item.name).length() != item.size) return false;
        return true;
    }
    static int kind(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.startsWith("acestep-5hz-lm-")) return 0;
        if (n.startsWith("qwen3-embedding-")) return 1;
        if (n.startsWith("acestep-v15-")) return 2;
        if (n.startsWith("vae-")) return 3;
        return -1;
    }
    static Item[] catalog() throws Exception {
        return catalog(false);
    }
    static Item[] catalog(boolean yue) throws Exception {
        String repo = yue ? "YuE2-GGUF" : "ACE-Step-1.5-GGUF";
        return catalog(repo,yue);
    }
    static Item[] miniMaxCatalog() throws Exception { return catalog("MiniMax-Music3-GGUF",false); }
    static Item[] heartMuLaCatalog() throws Exception { return catalog("themindstudio/HeartMuLa-GGUF",false); }
    static boolean isHeartMuLa(String name) { return name!=null && name.startsWith("heartmula-") && name.endsWith(".gguf"); }
    private static Item[] catalog(String repo,boolean yue) throws Exception {
        URL url = new URL("https://huggingface.co/api/models/" + (repo.contains("/")?repo:"Serveurperso/"+repo) + "/tree/main?recursive=false&expand=false&limit=1000");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(30000); conn.setReadTimeout(60000);
        if (conn.getResponseCode() != 200) throw new Exception("Каталог HTTP " + conn.getResponseCode());
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (InputStream in = conn.getInputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) != -1) {
                bytes.write(buf, 0, n);
                if (bytes.size() > 2_000_000) throw new Exception("Слишком большой каталог");
            }
        } finally { conn.disconnect(); }
        JSONArray array = new JSONArray(bytes.toString("UTF-8"));
        ArrayList<Item> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i); String name = obj.optString("path");
            JSONObject lfs = obj.optJSONObject("lfs");
            boolean supported = repo.equals("themindstudio/HeartMuLa-GGUF") ? isHeartMuLa(name) :
                repo.equals("MiniMax-Music3-GGUF") ? miniMaxKind(name)>=0 : yue ? yueKind(name) >= 0 : kind(name) >= 0;
            if (!supported || !name.endsWith(".gguf") || name.contains("/") || lfs == null) continue;
            String sha = lfs.optString("oid"); long size = obj.optLong("size");
            if (sha.matches("[0-9a-f]{64}") && size > 0) result.add(new Item(name, size, sha));
        }
        if (result.isEmpty()) throw new Exception("Каталог моделей пуст");
        return result.toArray(new Item[0]);
    }
    static int yueKind(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.startsWith("yue2-3b-") && n.endsWith(".gguf")) return 0;
        if (n.startsWith("yue2-vae-") && n.endsWith(".gguf")) return 1;
        if (n.startsWith("mert-v2-fullsong-") && n.endsWith(".gguf")) return 2;
        if (n.startsWith("sheetsage2-") && n.endsWith(".gguf")) return 3;
        if (n.startsWith("yue2-mothersuperior-realaudio-tokenizer-") && n.endsWith(".gguf")) return 4;
        return -1;
    }
    static int miniMaxKind(String name) {
        String[] components={"language_model","rvq_depth_decoder","condition_encoder","transformer","vocoder"};
        for(int i=0;i<components.length;i++)
            if(name.startsWith("MiniMax-Music3-"+components[i]+"-") && name.endsWith(".gguf"))return i;
        return -1;
    }
    static String digest(File file, Progress progress, String name) throws Exception {
        return digest(file,progress,name,new DownloadControl());
    }
    private static String digest(File file, Progress progress, String name,DownloadControl control) throws Exception {
        control.check();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[1024 * 1024];
        try (InputStream in = new FileInputStream(file)) {
            int n; long total = 0, last = 0;
            while ((n = in.read(buf)) != -1) {
                control.check();
                md.update(buf, 0, n); total += n;
                if (total - last >= 64L * 1024 * 1024) { progress.update("Проверка " + name + " · " + total / 1048576 + " МБ"); last = total; }
            }
        }
        StringBuilder out = new StringBuilder();
        control.check();
        for (byte b : md.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    static void download(File dir, Item[] items, Progress progress) throws Exception {
        download(dir, items, progress, false);
    }
    static void download(File dir, Item[] items, Progress progress, boolean yue) throws Exception {
        download(dir,items,progress,yue?"YuE2":"ACE");
    }
    static void download(File dir, Item[] items, Progress progress, String family) throws Exception {
        download(dir,items,progress,family,new DownloadControl());
    }
    static void download(File dir, Item[] items, Progress progress, String family,DownloadControl control) throws Exception {
        for (Item item : items) {
            control.check();
            File destination = new File(dir, item.name);
            if (destination.exists()) {
                progress.update("Проверка " + item.name);
                if (destination.length() == item.size && digest(destination, progress, item.name,control).equals(item.sha)) continue;
                throw new Exception("Повреждён или несовместим: " + item.name + ". Удалите файл вручную через настройки приложения и повторите загрузку.");
            }
            File part = new File(dir, item.name + ".download");
            control.trackPartial(part);
            long offset = part.exists() ? part.length() : 0;
            if (offset > item.size) { if (!part.delete()) throw new Exception("Не удалось удалить неполный файл"); offset = 0; }
            if (dir.getUsableSpace() < item.size - offset + 32L * 1024 * 1024) throw new Exception("Недостаточно свободного места");
            if (offset < item.size) {
                String base=family.equals("LeVo")?"https://huggingface.co/ckadirt/LeVo2-GGUF/resolve/"+LevoService.REV+"/":
                    family.equals("HeartMuLa")?"https://huggingface.co/themindstudio/HeartMuLa-GGUF/resolve/main/":
                    "https://huggingface.co/Serveurperso/"+(family.equals("MiniMax")?"MiniMax-Music3-GGUF":family.equals("YuE2")?"YuE2-GGUF":"ACE-Step-1.5-GGUF")+"/resolve/main/";
                URL url = new URL(base + item.name);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                control.attach(conn);
                try {
                conn.setConnectTimeout(30000); conn.setReadTimeout(60000);
                if (offset > 0) conn.setRequestProperty("Range", "bytes=" + offset + "-");
                int code = conn.getResponseCode();
                control.check();
                if (code != 200 && code != 206) { conn.disconnect(); throw new Exception("HTTP " + code + " при загрузке " + item.name); }
                if (code == 200) offset = 0;
                else {
                    String range = conn.getHeaderField("Content-Range");
                    if (range == null || !range.startsWith("bytes " + offset + "-")) {
                        conn.disconnect(); throw new Exception("Сервер вернул неверный диапазон");
                    }
                }
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part, offset > 0)) {
                    byte[] buf = new byte[1024 * 1024]; int n; long last = 0;
                    while ((n = in.read(buf)) != -1) {
                        control.check();
                        out.write(buf, 0, n); offset += n;
                        if (offset > item.size) throw new Exception("Размер файла превышает ожидаемый");
                        if (offset - last > 4L * 1024 * 1024) {
                            progress.update(String.format(Locale.ROOT, "%s · %d%%", item.name, offset * 100 / item.size)); last = offset;
                        }
                    }
                }
                } finally { control.detach(conn);conn.disconnect(); }
            }
            progress.update("Проверка " + item.name);
            control.check();
            if (part.length() != item.size || !digest(part, progress, item.name,control).equals(item.sha)) {
                if (part.length() == item.size) part.delete();
                throw new Exception("Ошибка размера или SHA-256: " + item.name + ". Повторите загрузку.");
            }
            if (!control.install(part,destination)) throw new Exception("Не удалось сохранить " + item.name);
        }
    }
}
