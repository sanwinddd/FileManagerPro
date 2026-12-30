package com.filemanager.utils;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;

/**
 * ThumbnailCache — 异步缩略图加载 + LRU缓存
 * 对应 Godot FilePanel 的缩略图异步生成系统
 */
public class ThumbnailCache {

    private static ThumbnailCache instance;

    private final LinkedHashMap<String, Bitmap> lruCache;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> pendingPaths = Collections.synchronizedSet(new HashSet<>());

    // Max cache entries and max thumbnail dimension
    private static final int MAX_CACHE = 200;
    private static final int THUMB_SIZE = 120; // px

    private ThumbnailCache() {
        lruCache = new LinkedHashMap<String, Bitmap>(MAX_CACHE, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                if (size() > MAX_CACHE) {
                    if (eldest.getValue() != null && !eldest.getValue().isRecycled())
                        eldest.getValue().recycle();
                    return true;
                }
                return false;
            }
        };
    }

    public static ThumbnailCache getInstance() {
        if (instance == null) instance = new ThumbnailCache();
        return instance;
    }

    /** Get cached thumbnail immediately, or load async and call callback */
    public Bitmap get(String path, Callback callback) {
        synchronized (lruCache) {
            Bitmap cached = lruCache.get(path);
            if (cached != null && !cached.isRecycled()) return cached;
        }
        loadAsync(path, callback);
        return null;
    }

    private void loadAsync(String path, Callback callback) {
        if (pendingPaths.contains(path)) return;
        pendingPaths.add(path);

        executor.execute(() -> {
            Bitmap thumb = null;
            try {
                String lower = path.toLowerCase();
                if (lower.matches(".*\\.(jpg|jpeg|png|gif|bmp|webp)$")) {
                    thumb = decodeImageThumb(path);
                } else if (lower.endsWith(".apk")) {
                    thumb = decodeApkIcon(path);
                } else if (lower.matches(".*\\.(mp4|3gp|mkv|avi|mov)$")) {
                    thumb = decodeVideoThumb(path);
                }
            } catch (Exception ignored) {}

            if (thumb != null) {
                final Bitmap finalThumb = thumb;
                synchronized (lruCache) { lruCache.put(path, finalThumb); }
                mainHandler.post(() -> callback.onLoaded(path, finalThumb));
            }
            pendingPaths.remove(path);
        });
    }

    private Bitmap decodeImageThumb(String path) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;

        opts.inSampleSize = calcSample(opts.outWidth, opts.outHeight, THUMB_SIZE, THUMB_SIZE);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.RGB_565; // save memory
        Bitmap raw = BitmapFactory.decodeFile(path, opts);
        if (raw == null) return null;

        // Crop to square
        return cropSquare(raw);
    }

    private Bitmap decodeApkIcon(String path) {
        try {
            // Use PackageManager to get APK icon
            android.content.pm.PackageManager pm = null; // no context here, skip
            // Decode from zip: META-INF/... or just return null
            return null;
        } catch (Exception e) { return null; }
    }

    private Bitmap decodeVideoThumb(String path) {
        try {
            android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
            mmr.setDataSource(path);
            Bitmap frame = mmr.getFrameAtTime(1_000_000); // 1 second
            mmr.release();
            if (frame == null) return null;
            return cropSquare(scaleBitmap(frame, THUMB_SIZE));
        } catch (Exception e) { return null; }
    }

    private Bitmap cropSquare(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int size = Math.min(w, h);
        int x = (w - size) / 2, y = (h - size) / 2;
        Bitmap cropped = Bitmap.createBitmap(src, x, y, size, size);
        if (cropped != src) src.recycle();
        return scaleBitmap(cropped, THUMB_SIZE);
    }

    private Bitmap scaleBitmap(Bitmap src, int size) {
        if (src.getWidth() == size && src.getHeight() == size) return src;
        Bitmap scaled = Bitmap.createScaledBitmap(src, size, size, true);
        if (scaled != src) src.recycle();
        return scaled;
    }

    private int calcSample(int w, int h, int maxW, int maxH) {
        int sample = 1;
        while (w / sample > maxW * 2 || h / sample > maxH * 2) sample *= 2;
        return sample;
    }

    public void evict(String path) {
        synchronized (lruCache) {
            Bitmap b = lruCache.remove(path);
            if (b != null && !b.isRecycled()) b.recycle();
        }
    }

    public void clearAll() {
        synchronized (lruCache) {
            for (Bitmap b : lruCache.values()) if (b != null && !b.isRecycled()) b.recycle();
            lruCache.clear();
        }
    }

    public interface Callback {
        void onLoaded(String path, Bitmap thumb);
    }
}
