package com.fnmusic.car;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;
import android.widget.AbsListView;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.Call;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class Covers {
    private static final int PARALLEL = 2;
    private static final long RETRY_DELAY_MS = 30000;

    interface FeatureCallback {
        void loaded(Bitmap bitmap);
    }

    private final Handler main = new Handler();
    private final ExecutorService workers = Executors.newFixedThreadPool(PARALLEL);
    private final Set<Key> running = new HashSet<>();
    private final LruCache<Key, Long> failures = new LruCache<>(64);
    private final LruCache<Key, Bitmap> cache = new LruCache<Key, Bitmap>(1536 * 1024) {
        @Override protected int sizeOf(Key key, Bitmap value) { return value.getByteCount(); }
    };
    private final LruCache<Key, Bitmap> featureCache = new LruCache<Key, Bitmap>(2048 * 1024) {
        @Override protected int sizeOf(Key key, Bitmap value) { return value.getByteCount(); }
    };
    private final Runnable schedule = this::updateVisible;
    private AbsListView list;
    private AbsListView artistIndex;
    private ImageView detailCover;

    void attachDetails(AbsListView index, ImageView cover) {
        artistIndex = index;
        detailCover = cover;
        scheduleVisible();
    }
    private boolean active;
    private boolean playbackBusy;
    private boolean flinging;
    private boolean closed;
    private int placeholderSurface = 0xff222831;
    private int placeholderNote = 0xff788493;
    private int requestSize = 96;
    private Key activeFeatureKey;

    private static final class Key {
        final MusicApi api;
        final String id;
        Key(MusicApi api, String id) { this.api = api; this.id = id; }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Key)) return false;
            Key key = (Key) other;
            if (!id.equals(key.id)) return false;
            if (api == key.api) return true;
            return api instanceof NeteaseSource && key.api instanceof NeteaseSource
                    && api.base.equals(key.api.base);
        }

        @Override public int hashCode() {
            int source = api instanceof NeteaseSource ? api.base.hashCode() : System.identityHashCode(api);
            return 31 * source + id.hashCode();
        }
    }

    private static final class Binding {
        final Key key;
        boolean loaded;

        Binding(Key key) { this.key = key; }
    }

    void attach(AbsListView view) {
        list = view;
        scheduleVisible();
    }

    void setRequestSize(int size) {
        requestSize = size;
    }

    void setActive(boolean active) {
        this.active = active;
        if (active) scheduleVisible();
        else {
            flinging = false;
            main.removeCallbacks(schedule);
            cache.evictAll();
            featureCache.evictAll();
        }
    }

    void setPlaybackBusy(boolean busy) {
        if (playbackBusy == busy) return;
        playbackBusy = busy;
        if (!busy) scheduleVisible();
    }

    void setScrollingFling(boolean scrollingFling) {
        if (flinging == scrollingFling) return;
        flinging = scrollingFling;
        if (!flinging) scheduleVisible();
    }

    void setPlaceholderColors(int surface, int note) {
        placeholderSurface = surface;
        placeholderNote = note;
    }

    void rethemeCover(ImageView image) {
        if (image instanceof CabinCoverView) {
            ((CabinCoverView) image).setPlaceholderColors(placeholderSurface, placeholderNote);
        }
    }

    void bind(ImageView image, MusicApi api, String id) {
        rethemeCover(image);
        Key key = new Key(api, id);
        Binding binding = (Binding) image.getTag();
        if (binding != null && key.equals(binding.key)) {
            if (!binding.loaded) scheduleVisible();
            return;
        }
        binding = new Binding(key);
        image.setTag(binding);
        Bitmap stored = cache.get(key);
        if (stored != null) {
            image.setImageBitmap(stored);
            binding.loaded = true;
        } else {
            image.setImageDrawable(null);
            if (!id.isEmpty()) scheduleVisible();
        }
    }

    void loadFeatureCover(MusicApi api, String coverId, FeatureCallback callback) {
        if (closed || callback == null) return;
        if (api == null || coverId == null || coverId.isEmpty()) {
            activeFeatureKey = null;
            callback.loaded(null);
            return;
        }
        Key key = new Key(api, coverId);
        activeFeatureKey = key;
        Bitmap cached = featureCache.get(key);
        if (cached != null) {
            callback.loaded(cached);
            return;
        }
        Bitmap thumb = cache.get(key);
        if (thumb != null) callback.loaded(thumb);
        workers.execute(() -> {
            if (closed || !key.equals(activeFeatureKey)) return;
            Bitmap full = fetch(api, coverId, 320, 320);
            if (full == null) return;
            main.post(() -> {
                if (closed) return;
                featureCache.put(key, full);
                if (key.equals(activeFeatureKey)) callback.loaded(full);
            });
        });
    }

    void scheduleVisible() {
        if (active && !closed && !flinging) {
            main.removeCallbacks(schedule);
            main.post(schedule);
        }
    }

    private void updateVisible() {
        if (!active || closed || flinging || list == null || !list.isShown()) return;
        long now = SystemClock.elapsedRealtime();
        if (detailCover != null && detailCover.isShown()) request(detailCover, now, 256);
        requestRows(list, now, requestSize);
        if (artistIndex != null && artistIndex.isShown()) requestRows(artistIndex, now, 128);
    }

    private void requestRows(AbsListView list, long now, int size) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child.getBottom() <= list.getPaddingTop()
                    || child.getTop() >= list.getHeight() - list.getPaddingBottom()) continue;
            View target = child.findViewById(R.id.cover_image);
            if (target instanceof ImageView) request((ImageView) target, now, size);
        }
    }

    private void request(ImageView image, long now, int size) {
        if (!(image.getTag() instanceof Binding)) return;
        Binding binding = (Binding) image.getTag();
        Key key = binding.key;
        if (binding.loaded || key.id.isEmpty()) return;
        Bitmap stored = cache.get(key);
        if (stored != null) {
            image.setImageBitmap(stored);
            binding.loaded = true;
            return;
        }
        Long retryAfter = failures.get(key);
        if (playbackBusy || running.size() >= PARALLEL || running.contains(key)
                || retryAfter != null && retryAfter > now) return;
        running.add(key);
        workers.execute(() -> {
            Bitmap bitmap = fetch(key.api, key.id, size, Math.max(128, size));
            main.post(() -> {
                running.remove(key);
                if (closed) return;
                if (bitmap == null) failures.put(key, SystemClock.elapsedRealtime() + RETRY_DELAY_MS);
                else if (active) cache.put(key, bitmap);
                updateVisible();
            });
        });
    }

    private Bitmap fetch(MusicApi api, String cover, int querySize, int maxDecodePx) {
        try {
            Call call = api.coverCall(cover, querySize);
            try (Response response = call.execute()) {
                if (response.code() != 200) return null;
                ResponseBody body = response.body();
                if (body == null) return null;
                long expected = body.contentLength();
                if (expected > 512 * 1024) return null;
                int initialSize = expected > 0 ? (int) expected : 8192;
                ByteArrayOutputStream buffer = new ByteArrayOutputStream(initialSize);
                try (InputStream in = body.byteStream()) {
                    byte[] bytes = new byte[4096];
                    int count;
                    while ((count = in.read(bytes)) != -1) {
                        if (buffer.size() + count > 512 * 1024) return null;
                        buffer.write(bytes, 0, count);
                    }
                }
                byte[] image = buffer.toByteArray();
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(image, 0, image.length, options);
                options.inJustDecodeBounds = false;
                int size = Math.max(options.outWidth, options.outHeight);
                if (size <= 0 || size > 8192) return null;
                options.inSampleSize = 1;
                while (size / options.inSampleSize > maxDecodePx) options.inSampleSize *= 2;
                return BitmapFactory.decodeByteArray(image, 0, image.length, options);
            }
        } catch (Exception e) {
            return null;
        }
    }

    void trim() {
        cache.evictAll();
        featureCache.evictAll();
    }

    void close() {
        closed = true;
        active = false;
        flinging = false;
        list = null;
        artistIndex = null;
        detailCover = null;
        activeFeatureKey = null;
        workers.shutdownNow();
        running.clear();
        trim();
        failures.evictAll();
        main.removeCallbacksAndMessages(null);
    }
}
