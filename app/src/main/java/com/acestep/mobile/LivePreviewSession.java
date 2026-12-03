package com.acestep.mobile;

import android.content.Context;
import android.widget.LinearLayout;
import org.json.JSONArray;
import java.util.function.Consumer;
import java.io.File;
import java.util.ArrayList;
import java.util.UUID;

/** One independent growing player per output, in the same order as saved tracks. */
final class LivePreviewSession {
    final File prefix;
    private final ArrayList<WavePlayer> players = new ArrayList<>();
    private final ArrayList<TrackOutput> rows = new ArrayList<>();
    private boolean finished, successful, closed;
    private String boundResults;
    LivePreviewSession(Context context, LinearLayout host, int count, int seconds) {
        prefix = new File(context.getCacheDir(), "audio-preview-" + UUID.randomUUID() + ".pcm");
        host.removeAllViews();
        for (int i = 0; i < count; ++i) {
            WavePlayer player = new WavePlayer(context);
            player.setGrowingFile(new File(prefix.getPath() + "." + i), seconds);
            players.add(player);
            rows.add(TrackOutput.addTo(host, player, i, count));
        }
    }
    boolean isPending() { return !closed && !finished; }
    boolean bindResults(String json, Consumer<File> export) {
        if (closed || !successful) return false;
        if (json.equals(boundResults)) return true;
        JSONArray paths;
        try { paths = new JSONArray(json); } catch (Exception e) { return false; }
        if (paths.length() != players.size()) return false;
        for (int i = 0; i < paths.length(); i++) if (!new File(paths.optString(i)).isFile()) return false;
        for (int i = 0; i < paths.length(); i++) {
            final File result = new File(paths.optString(i));
            players.get(i).setFinalFile(result);
            rows.get(i).setExport(() -> export.accept(result));
        }
        boundResults = json;
        return true;
    }
    void finish(boolean success) {
        finished = true; successful = success;
        for (WavePlayer player : players) player.finishPreview(success);
    }
    void close() {
        closed = true;
        for (WavePlayer player : players) player.release();
    }
}
