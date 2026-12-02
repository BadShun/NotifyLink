package com.badshun.notifylink;

import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class AppIconLoader {
    record Key(String packageName, String activityName, String sourcePath, int size, int nightMode) {}
    record Request(Key key, ResolveInfo launcher) {}

    private static final LruCache<Key, Bitmap> CACHE = new LruCache<>(12 * 1024 * 1024) {
        @Override protected int sizeOf(Key key, Bitmap icon) {
            return icon.getAllocationByteCount();
        }
    };

    private final PackageManager packages;
    private final Runnable onIconReady;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayDeque<Request> pending = new ArrayDeque<>();
    private Key loading;
    private boolean draining;
    private boolean closed;

    AppIconLoader(PackageManager packages, Runnable onIconReady) {
        this.packages = packages;
        this.onIconReady = onIconReady;
    }

    Bitmap cached(Key key) {
        return CACHE.get(key);
    }

    synchronized void setVisible(List<Request> visible) {
        if (closed) return;
        pending.clear();
        for (Request request : visible) {
            if (!request.key().equals(loading) && CACHE.get(request.key()) == null) {
                pending.addLast(request);
            }
        }
        if (!draining && !pending.isEmpty()) {
            draining = true;
            worker.execute(this::drain);
        }
    }

    synchronized void close() {
        closed = true;
        pending.clear();
        main.removeCallbacks(onIconReady);
        worker.shutdownNow();
    }

    private void drain() {
        while (true) {
            Request request;
            synchronized (this) {
                request = pending.pollFirst();
                if (request == null) {
                    draining = false;
                    return;
                }
                loading = request.key();
            }
            Bitmap icon = load(request);
            synchronized (this) {
                CACHE.put(request.key(), icon);
                loading = null;
                if (!closed) {
                    main.removeCallbacks(onIconReady);
                    main.post(onIconReady);
                }
            }
        }
    }

    private Bitmap load(Request request) {
        int size = request.key().size();
        try {
            Drawable icon = request.launcher() == null
                    ? packages.getApplicationIcon(request.key().packageName())
                    : request.launcher().loadIcon(packages);
            return rasterize(icon, size);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return rasterize(packages.getDefaultActivityIcon(), size);
        }
    }

    static Bitmap rasterize(Drawable icon, int size) {
        Bitmap result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int width = icon.getIntrinsicWidth();
        int height = icon.getIntrinsicHeight();
        float scale = (float) size / Math.max(1, Math.max(width, height));
        int scaledWidth = width > 0 && height > 0 ? Math.round(width * scale) : size;
        int scaledHeight = width > 0 && height > 0 ? Math.round(height * scale) : size;
        int left = (size - scaledWidth) / 2;
        int top = (size - scaledHeight) / 2;
        icon.setBounds(left, top, left + scaledWidth, top + scaledHeight);
        icon.draw(new Canvas(result));
        return result;
    }
}
