package com.flaggedlife.tournamentscores;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

final class TeamLogos {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int TARGET_PIXELS = 96;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final LruCache<String, Optional<Bitmap>> cache = new LruCache<>(256);
    private final Map<String, List<WeakReference<ImageView>>> pending = new HashMap<>();

    static boolean supports(String source) {
        return source.startsWith("data:image/") || source.startsWith("https://");
    }

    void load(String source, ImageView view) {
        Optional<Bitmap> cached = cache.get(source);
        if (cached != null) {
            cached.ifPresent(bitmap -> show(view, bitmap));
            return;
        }
        List<WeakReference<ImageView>> waiting = pending.get(source);
        if (waiting != null) {
            waiting.add(new WeakReference<>(view));
            return;
        }
        waiting = new ArrayList<>();
        waiting.add(new WeakReference<>(view));
        pending.put(source, waiting);
        executor.execute(() -> {
            Bitmap bitmap;
            try {
                bitmap = decode(read(source));
            } catch (IOException | IllegalArgumentException error) {
                bitmap = null;
            }
            Bitmap result = bitmap;
            main.post(() -> complete(source, result));
        });
    }

    private void complete(String source, Bitmap bitmap) {
        var waiting = pending.remove(source);
        if (waiting == null) return;
        cache.put(source, Optional.ofNullable(bitmap));
        if (bitmap == null) return;
        for (var reference : waiting) {
            ImageView view = reference.get();
            if (view != null) show(view, bitmap);
        }
    }

    private static void show(ImageView view, Bitmap bitmap) {
        view.setImageBitmap(bitmap);
        view.setVisibility(View.VISIBLE);
    }

    private static byte[] read(String source) throws IOException {
        if (source.startsWith("data:")) {
            int comma = source.indexOf(',');
            if (comma < 0 || !source.substring(0, comma).endsWith(";base64")
                    || source.length() - comma - 1 > ((MAX_BYTES + 2) / 3) * 4) {
                throw new IOException("Invalid logo");
            }
            return Base64.decode(source.substring(comma + 1), Base64.DEFAULT);
        }
        var connection = (HttpsURLConnection) new URL(source).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(4000);
        try {
            if (connection.getResponseCode() != 200 || connection.getContentLength() > MAX_BYTES) {
                throw new IOException("Logo unavailable");
            }
            try (var input = connection.getInputStream(); var output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > MAX_BYTES) throw new IOException("Logo too large");
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static Bitmap decode(byte[] bytes) {
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        int longestEdge = Math.max(options.outWidth, options.outHeight);
        if (longestEdge <= 0) return null;
        options.inSampleSize = 1;
        while (longestEdge / options.inSampleSize > 2 * TARGET_PIXELS) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    void close() {
        executor.shutdownNow();
        pending.clear();
        cache.evictAll();
    }
}
