package com.fnmusic.car;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.Call;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class AudioCache {
    private static final int DEFAULT_MEGABYTES = 1024;
    private static final long MIB = 1024L * 1024;
    private static final long RESERVED = 32 * MIB;
    private static AudioCache instance;
    private final File directory;
    final SharedPreferences settings;
    private final ExecutorService downloads = Executors.newSingleThreadExecutor();
    private volatile long generation;
    private volatile Call activeCall;
    private Future<?> currentDownload;
    private File playingFile;
    private File deleteOnRelease;

    static synchronized AudioCache get(Context context) {
        if (instance == null) instance = new AudioCache(context.getApplicationContext());
        return instance;
    }

    private AudioCache(Context context) {
        directory = new File(context.getFilesDir(), "audio-cache");
        settings = context.getSharedPreferences("audio_cache", Context.MODE_PRIVATE);
        File[] stale = directory.listFiles((dir, name) -> name.endsWith(".part"));
        if (stale != null) for (File part : stale) part.delete();
    }

    synchronized long sizeOf(MusicApi source, String account, Track track) {
        File file = target(source, account, track);
        return file.isFile() ? file.length() : 0;
    }

    synchronized File acquire(MusicApi source, String account, Track track) {
        File candidate = target(source, account, track);
        if (!candidate.isFile() || candidate.length() == 0) return null;
        playingFile = candidate;
        candidate.setLastModified(System.currentTimeMillis());
        return candidate;
    }

    synchronized void release() {
        boolean trimmed = false;
        if (playingFile != null && playingFile.equals(deleteOnRelease)) {
            trimmed = playingFile.delete();
            deleteOnRelease = null;
        }
        playingFile = null;
        if (trimmed) trim(limit());
    }

    synchronized void discardPlayingFile() {
        deleteOnRelease = playingFile;
    }

    long revision() { return generation; }

    boolean enabled() { return settings.getBoolean("enabled", false); }

    synchronized long schedule(MusicApi source, String account, Track track) {
        if (!enabled()) return -1;
        File file = target(source, account, track);
        if (file.isFile()) return -1;
        cancel();
        long ticket = generation;
        currentDownload = downloads.submit(() -> download(source, track, file, ticket));
        return ticket;
    }

    synchronized void cancel(long ticket) {
        if (ticket >= 0 && generation == ticket) cancel();
    }

    synchronized void cancel() {
        generation++;
        if (currentDownload != null) currentDownload.cancel(true);
        currentDownload = null;
        Call call = activeCall;
        if (call != null) call.cancel();
    }

    synchronized long bytes() {
        long total = 0;
        for (File file : completeFiles()) total += file.length();
        return total;
    }

    synchronized void clear() {
        cancel();
        for (File file : completeFiles()) {
            if (file.equals(playingFile)) deleteOnRelease = file;
            else file.delete();
        }
    }

    synchronized void updateLimit(int megabytes) {
        settings.edit().putInt("megabytes", megabytes).apply();
        trim(limit());
    }

    int limitMegabytes() { return settings.getInt("megabytes", DEFAULT_MEGABYTES); }

    long usableBytes() {
        File volume = directory.isDirectory() ? directory : directory.getParentFile();
        return volume == null ? 0 : volume.getUsableSpace();
    }

    private long limit() { return limitMegabytes() * MIB; }

    private boolean allowed(long ticket) {
        return generation == ticket && !Thread.currentThread().isInterrupted();
    }

    private void download(MusicApi api, Track track, File file, long ticket) {
        if (!allowed(ticket) || (!directory.isDirectory() && !directory.mkdirs())) return;
        if (directory.getUsableSpace() <= RESERVED) return;
        File temp = new File(directory, file.getName() + ".part");
        Call call = null;
        try {
            call = api.newMediaCall("/track/stream?guid=" + MusicApi.encode(track.id), "GET", null, 12000);
            synchronized (this) {
                if (!allowed(ticket)) return;
                activeCall = call;
            }
            try (Response response = call.execute()) {
                if (response.code() != 200) return;
                String mime = response.header("Content-Type");
                if (mime == null || !(mime.startsWith("audio/") || mime.startsWith("application/octet-stream")
                        || mime.startsWith("application/flac") || mime.startsWith("application/ogg"))) return;
                ResponseBody body = response.body();
                if (body == null) return;
                long expected = body.contentLength();
                if (expected <= 0 || expected > limit() || directory.getUsableSpace() - RESERVED < expected) return;
                long length = 0;
                try (InputStream input = body.byteStream(); FileOutputStream output = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[16384];
                    int count;
                    while (allowed(ticket) && (count = input.read(buffer)) != -1) {
                        length += count;
                        if (length > expected || length > limit()) return;
                        output.write(buffer, 0, count);
                    }
                }
                synchronized (this) {
                    if (!allowed(ticket) || length != expected || length > limit()) return;
                    trim(limit() - length);
                    if (bytes() + length <= limit() && !file.exists() && temp.renameTo(file)) {
                        file.setLastModified(System.currentTimeMillis());
                    }
                }
            }
        } catch (Exception ignored) {
            // Online playback is independent from cache writes.
        } finally {
            synchronized (this) {
                if (activeCall == call) activeCall = null;
            }
            temp.delete();
        }
    }

    private File[] completeFiles() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".audio"));
        return files == null ? new File[0] : files;
    }

    private void trim(long maximum) {
        File[] files = completeFiles();
        Arrays.sort(files, (left, right) -> Long.compare(left.lastModified(), right.lastModified()));
        long used = 0;
        for (File file : files) used += file.length();
        for (File file : files) {
            if (used <= maximum) break;
            if (file.equals(playingFile)) continue;
            long size = file.length();
            if (file.delete()) used -= size;
        }
    }

    private File target(MusicApi source, String account, Track track) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256")
                    .digest((source.base + "\n" + account + "\n" + track.id).getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte digit : key) {
                name.append(Character.forDigit((digit & 255) >>> 4, 16));
                name.append(Character.forDigit(digit & 15, 16));
            }
            return new File(directory, name + ".audio");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
