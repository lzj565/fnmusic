package com.fnmusic.car;

import java.io.*;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;

/** Optional bounded copy of a single complete audio response. Never block playback on disk. */
final class StreamCache {
    interface Factory { StreamCache begin(long length); }
    interface Commit { void save(File file) throws IOException; }

    private static final byte[] END = new byte[0];
    private final ArrayBlockingQueue<byte[]> pending = new ArrayBlockingQueue<>(32);
    private volatile boolean aborted;

    StreamCache(Executor executor, File directory, long expected, Commit commit) {
        executor.execute(() -> write(directory, expected, commit));
    }

    void offer(byte[] buffer, int count) {
        if (!aborted && !pending.offer(Arrays.copyOf(buffer, count))) abort();
    }

    void finish() {
        if (!pending.offer(END)) abort();
    }

    void abort() {
        aborted = true;
        pending.clear();
        pending.offer(END);
    }

    private void write(File directory, long expected, Commit commit) {
        File temp = null;
        try {
            if (aborted) return;
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
                throw new IOException("cache directory");
            }
            if (AudioCache.available(directory) - AudioCache.RESERVED < expected) {
                throw new IOException("cache space");
            }
            temp = File.createTempFile("stream-", ".part", directory);
            long length = 0;
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(temp))) {
                while (!aborted) {
                    byte[] chunk = pending.take();
                    if (chunk == END) break;
                    if (chunk.length > expected - length) return;
                    out.write(chunk);
                    length += chunk.length;
                }
            }
            if (!aborted && length == expected) commit.save(temp);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | SecurityException error) {
            NasNetwork.failure("audio-cache", error);
        } finally {
            aborted = true;
            if (temp != null) temp.delete();
        }
    }
}
