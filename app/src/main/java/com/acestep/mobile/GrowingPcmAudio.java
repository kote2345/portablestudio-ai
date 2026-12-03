package com.acestep.mobile;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import java.io.File;
import java.io.RandomAccessFile;

/** Audio source for native preview files: frame-count header followed by stereo PCM16. */
final class GrowingPcmAudio implements AutoCloseable {
    static final int RATE = 48000;
    interface Listener {
        void update(float[] peaks, long total, long ready, long position);
        void failed();
    }
    private final File file;
    private final Handler ui;
    private final Listener listener;
    private final int bins;
    private final Thread worker;
    private volatile boolean closed, playing, finished;
    private volatile long seekFrame = -1;
    private volatile int revision;
    private long totalFrames;

    GrowingPcmAudio(File file, int seconds, int bins, Handler ui, Listener listener) {
        this.file = file; this.bins = bins; this.ui = ui; this.listener = listener;
        totalFrames = Math.max(1L, seconds * (long) RATE);
        worker = new Thread(this::pump, "growing-pcm-audio");
        worker.start();
    }
    boolean isPlaying() { return playing; }
    boolean isClosed() { return closed; }
    void play() { if (!closed) playing = true; }
    void pause() { playing = false; }
    void seek(long frame) { seekFrame = Math.max(0, frame); revision++; }
    void finish() { finished = true; if (closed) file.delete(); }
    @Override public void close() {
        closed = true; playing = false; worker.interrupt();
        if (finished) file.delete();
    }
    private void pump() {
        AudioTrack track = null;
        float[] peaks = new float[bins];
        long scanned = 0, cursor = 0, base = 0;
        byte[] data = new byte[16384];
        try {
            int size = Math.max(RATE * 4, AudioTrack.getMinBufferSize(RATE,
                AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT));
            while (!closed) {
                if (!file.isFile()) { Thread.sleep(200); continue; }
                int token = revision;
                try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                    if (in.length() < 8) { Thread.sleep(50); continue; }
                    long expected = Long.reverseBytes(in.readLong());
                    if (expected > 0) totalFrames = expected;
                    long ready = (in.length() - 8) / 4;
                    in.seek(8 + scanned * 4);
                    while (scanned < ready && !closed) {
                        int n = in.read(data, 0, (int) Math.min(data.length, (ready - scanned) * 4));
                        n -= Math.max(0, n) % 4; if (n <= 0) break;
                        for (int i = 0; i < n; i += 4) {
                            int bin = (int) Math.min(bins - 1, scanned * bins / totalFrames);
                            short l = (short) ((data[i] & 255) | (data[i+1] << 8));
                            short r = (short) ((data[i+2] & 255) | (data[i+3] << 8));
                            peaks[bin] = Math.max(peaks[bin],
                                Math.max(Math.abs((int) l), Math.abs((int) r)) / 32768f);
                            scanned++;
                        }
                    }
                    long requested = seekFrame;
                    if (requested >= 0) {
                        seekFrame = -1;
                        if (track != null) { track.pause(); track.flush(); }
                        cursor = base = Math.min(requested, ready);
                    }
                    if (playing) {
                        if (track == null) {
                            track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                                .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build();
                        }
                        track.play();
                        if (cursor < ready) {
                            in.seek(8 + cursor * 4);
                            int n = in.read(data, 0, (int) Math.min(data.length, (ready - cursor) * 4));
                            n -= Math.max(0, n) % 4;
                            if (n > 0) {
                                int wrote = track.write(data, 0, n, AudioTrack.WRITE_NON_BLOCKING);
                                if (wrote < 0) throw new java.io.IOException("AudioTrack: " + wrote);
                                cursor += wrote / 4;
                            }
                        }
                    } else if (track != null) track.pause();
                    long at = Math.min(ready, base + (track == null ? 0 :
                        Integer.toUnsignedLong(track.getPlaybackHeadPosition())));
                    long total = totalFrames;
                    float[] snapshot = peaks.clone();
                    ui.post(() -> {
                        if (!closed && token == revision) listener.update(snapshot, total, ready, at);
                    });
                }
                Thread.sleep(50);
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            ui.post(() -> { if (!closed) listener.failed(); });
        } finally {
            if (track != null) {
                try { track.pause(); track.flush(); } catch (Exception ignored) {}
                track.release();
            }
        }
    }
}
