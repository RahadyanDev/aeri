package id.rahadev.aeri;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Cover art loading with a small memory cache. */
public class ImageLoader {
    private static final ImageLoader INSTANCE = new ImageLoader();

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache =
            new LruCache<String, Bitmap>(24 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };

    public static ImageLoader get() {
        return INSTANCE;
    }

    public interface Callback {
        void onBitmap(Bitmap bitmap);
    }

    public void loadInto(final ImageView view, final String url) {
        if (url == null || url.isEmpty()) {
            view.setTag(null);
            view.setImageDrawable(new ColorDrawable(Color.rgb(38, 38, 46)));
            return;
        }
        Bitmap cached = cache.get(url);
        view.setTag(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(new ColorDrawable(Color.rgb(38, 38, 46)));
        load(url, new Callback() {
            @Override
            public void onBitmap(Bitmap bitmap) {
                if (bitmap != null && url.equals(view.getTag())) {
                    view.setImageBitmap(bitmap);
                }
            }
        });
    }

    public void load(final String url, final Callback callback) {
        if (url == null || url.isEmpty()) {
            callback.onBitmap(null);
            return;
        }
        Bitmap cached = cache.get(url);
        if (cached != null) {
            callback.onBitmap(cached);
            return;
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = null;
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    conn.setRequestProperty("User-Agent", Ytm.VISIONOS_UA);
                    InputStream in = conn.getInputStream();
                    bitmap = BitmapFactory.decodeStream(in);
                    in.close();
                } catch (Exception ignored) {
                }
                final Bitmap result = bitmap;
                if (result != null) cache.put(url, result);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onBitmap(result);
                    }
                });
            }
        });
    }
}
