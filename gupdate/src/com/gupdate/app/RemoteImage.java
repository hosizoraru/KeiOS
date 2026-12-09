package com.gupdate.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 网络图标的极简加载器：内存 LRU + 三线程下载 + 视图复用防错位。不引第三方库。 */
final class RemoteImage {

    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(48);
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);

    private RemoteImage() {
    }

    /** 先给占位，再异步替换；列表滚动复用时靠 tag 判断这张图还该不该落到这个格子里。 */
    static void load(final ImageView view, final String url, final int placeholder) {
        if (view == null) return;
        if (url == null || url.length() == 0) {
            view.setImageResource(placeholder);
            return;
        }
        view.setTag(url);
        Bitmap cached = CACHE.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageResource(placeholder);
        POOL.execute(() -> {
            Bitmap bitmap = fetch(url, 160);
            if (bitmap == null) return;
            CACHE.put(url, bitmap);
            final Bitmap ready = bitmap;
            view.post(() -> {
                if (url.equals(view.getTag())) view.setImageBitmap(ready);
            });
        });
    }

    private static Bitmap fetch(String url, int maxPx) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("User-Agent", "G-Update-Android");
            InputStream in = connection.getInputStream();
            Bitmap raw = BitmapFactory.decodeStream(in);
            in.close();
            if (raw == null) return null;
            int side = Math.min(raw.getWidth(), raw.getHeight());
            if (side <= maxPx) return raw;
            int x = (raw.getWidth() - side) / 2;
            int y = (raw.getHeight() - side) / 2;
            Bitmap square = Bitmap.createBitmap(raw, x, y, side, side);
            Bitmap scaled = Bitmap.createScaledBitmap(square, maxPx, maxPx, true);
            if (square != raw) square.recycle();
            return scaled;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** 圆角图标：GitHub 头像本身是方的，直接贴上去在深色卡片上像一块补丁。 */
    static Bitmap rounded(Bitmap source, float radiusPx) {
        if (source == null) return null;
        Bitmap out = Bitmap.createBitmap(source.getWidth(), source.getHeight(),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(new RectF(0, 0, source.getWidth(), source.getHeight()),
                radiusPx, radiusPx, paint);
        return out;
    }
}
