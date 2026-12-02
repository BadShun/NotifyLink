package com.badshun.notifylink;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.util.Base64;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class RelayIcons {
    record Icon(String id, byte[] png) {
        String encoded() { return Base64.encodeToString(png, Base64.NO_WRAP); }
    }

    private record Key(String packageName, long updated, int density, int nightMode) {}
    private record Entry(Icon icon) {}

    private static final int SIZE = 64;
    private static final int MAX_PNG = 20 * 1024;
    private static final String HEX = "0123456789abcdef";

    private final Context context;
    private final PackageManager packages;
    private final LruCache<Key, Entry> cache = new LruCache<>(64);

    RelayIcons(Context context) {
        this.context = context;
        packages = context.getPackageManager();
    }

    Icon find(String packageName) {
        try {
            PackageInfo info = packages.getPackageInfo(packageName, 0);
            if (info.applicationInfo == null) return null;
            Configuration config = context.getResources().getConfiguration();
            Key key = new Key(packageName, info.lastUpdateTime, config.densityDpi,
                    config.uiMode & Configuration.UI_MODE_NIGHT_MASK);
            Entry cached = cache.get(key);
            if (cached != null) return cached.icon();

            Icon icon = encode(info);
            cache.put(key, new Entry(icon));
            return icon;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            // An unavailable icon does not prevent forwarding the notification.
            return null;
        }
    }

    private Icon encode(PackageInfo info) {
        var drawable = packages.getApplicationIcon(info.applicationInfo);
        Bitmap image = AppIconLoader.rasterize(drawable, SIZE);
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            if (!image.compress(Bitmap.CompressFormat.PNG, 100, buffer) || buffer.size() > MAX_PNG) return null;
            byte[] png = buffer.toByteArray();
            return new Icon(sha256(png), png);
        } finally {
            image.recycle();
        }
    }

    private static String sha256(byte[] png) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(png);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(HEX.charAt((value & 0xff) >>> 4));
                hex.append(HEX.charAt(value & 0x0f));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
