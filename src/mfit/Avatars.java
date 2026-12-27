package com.hanxing.mifit;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 账号头像加载：内存/文件缓存 + 圆形裁剪；取不到时使用字母默认图。 */
public final class Avatars {
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private static final android.util.LruCache<String, Bitmap> MEM =
            new android.util.LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 32)) {
                @Override protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };

    private Avatars() {}

    public static ImageView roundView(Context c, int dp, int color) {
        ImageView iv = new ImageView(c);
        float d = c.getResources().getDisplayMetrics().density;
        int px = (int) (dp * d);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageBitmap(letter((int) (px * 1.4f), color, ""));
        return iv;
    }

    public static void loadXiaomi(final Context c, final ImageView iv) {
        try {
            String ck = android.webkit.CookieManager.getInstance()
                    .getCookie("https://account.xiaomi.com");
            if (ck != null && ck.length() > 0) WEB_COOKIE = ck;
        } catch (Throwable ignored) {}
        iv.setTag("mi");
        // 用户自己设的头像优先，任何品牌手机都成立
        Bitmap custom = customAvatar(c);
        if (custom != null) {
            iv.setImageBitmap(circle(custom));
            return;
        }
        SharedPreferences sp = c.getSharedPreferences("avatars", Context.MODE_PRIVATE);
        String url = sp.getString("url_mi", "");
        Bitmap cached = url.length() > 0 ? cachedBitmap(c, url) : null;
        if (cached != null) {
            iv.setImageBitmap(circle(cached));
            return;
        }
        iv.setImageBitmap(letter(160, 0xFFF07A2F, "米"));
        IO.execute(new Runnable() {
            @Override public void run() {
                // 优先：系统小米账号 App 里存着本账号头像，root 直接读，比接口稳
                Bitmap local = systemAvatar(c);
                if (local != null) {
                    final Bitmap shown = circle(local);
                    iv.post(new Runnable() {
                        @Override public void run() {
                            if ("mi".equals(iv.getTag())) iv.setImageBitmap(shown);
                        }
                    });
                    return;
                }
                String found = "";
                try { found = xiaomiUrl(c); } catch (Throwable ignored) {}
                if (found == null || found.length() == 0) return;
                final Bitmap bmp = download(c, found);
                if (bmp == null) return;
                c.getSharedPreferences("avatars", Context.MODE_PRIVATE).edit()
                        .putString("url_mi", found).apply();
                iv.post(new Runnable() {
                    @Override public void run() {
                        if ("mi".equals(iv.getTag())) iv.setImageBitmap(circle(bmp));
                    }
                });
            }
        });
    }

    /** 读 /data/data/com.xiaomi.account/files/xiaomi_user_avatar_<userId> */
    private static Bitmap systemAvatar(Context c) {
        try {
            Cloud cl = CloudStore.load(c);
            if (cl == null || cl.userId == null || cl.userId.length() == 0) return null;
            String[] paths = {
                    "/data/data/com.xiaomi.account/files/xiaomi_user_avatar_" + cl.userId,
                    "/data/user/0/com.xiaomi.account/files/xiaomi_user_avatar_" + cl.userId
            };
            RootShell sh = new RootShell();
            if (!sh.start(c)) { sh.stop(); return null; }
            try {
                for (String p : paths) {
                    long n = sh.size(p);
                    if (n <= 0 || n > 8L * 1024 * 1024) continue;
                    byte[] b = sh.cat(p);
                    if (b == null || b.length == 0) continue;
                    Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
                    if (bm != null) {
                        Lg.i("mfit", "miAvatar local " + p + " bytes=" + b.length);
                        return bm;
                    }
                }
            } finally {
                sh.stop();
            }
            Lg.i("mfit", "miAvatar local none");
        } catch (Throwable t) {
            Lg.i("mfit", "miAvatar local fail " + t);
        }
        return null;
    }

    private static volatile String WEB_COOKIE = "";

    /** 用户自选头像（本地文件），任意品牌手机都可用。 */
    public static File customFile(Context c) {
        return new File(c.getFilesDir(), "avatar_mi.jpg");
    }

    public static boolean hasCustom(Context c) {
        File f = customFile(c);
        return f.exists() && f.length() > 0;
    }

    public static Bitmap customAvatar(Context c) {
        try {
            File f = customFile(c);
            if (!f.exists() || f.length() <= 0) return null;
            Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (bm != null) MEM.put(key("custom_mi"), bm);
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 相册选图后存下来，并清掉旧的网络头像缓存。返回可直接显示的图。 */
    public static Bitmap saveCustom(Context c, Uri uri) {
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, o);
            in.close();
            int side = Math.max(1, Math.min(o.outWidth, o.outHeight));
            BitmapFactory.Options d = new BitmapFactory.Options();
            int s = 1;
            while (side / s > 512) s *= 2;
            d.inSampleSize = s;
            InputStream in2 = c.getContentResolver().openInputStream(uri);
            Bitmap bm = BitmapFactory.decodeStream(in2, null, d);
            if (in2 != null) in2.close();
            if (bm == null) return null;
            FileOutputStream fo = new FileOutputStream(customFile(c));
            bm.compress(Bitmap.CompressFormat.JPEG, 92, fo);
            fo.close();
            MEM.put(key("custom_mi"), bm);
            c.getSharedPreferences("avatars", Context.MODE_PRIVATE).edit()
                    .remove("url_mi").apply();
            return bm;
        } catch (Throwable t) {
            Lg.i("mfit", "miAvatar custom save fail " + t);
            return null;
        }
    }

    public static void clearCustom(Context c) {
        try {
            File f = customFile(c);
            if (f.exists()) f.delete();
            MEM.remove(key("custom_mi"));
        } catch (Throwable ignored) {}
    }

    public static void loadGarmin(final Context c, final ImageView iv) {
        bind(c, iv, "g", 0xFF26A269, new UrlLoader() {
            @Override public String load() { return Garm.profileAvatar(c); }
        });
    }

    private interface UrlLoader { String load(); }

    private static void bind(final Context c, final ImageView iv, final String tag,
                            final int color, final UrlLoader loader) {
        final int size = iv.getResources().getDisplayMetrics().widthPixels; // 仅用于解码上限
        iv.setTag(tag);
        SharedPreferences sp = c.getSharedPreferences("avatars", Context.MODE_PRIVATE);
        String url = sp.getString("url_" + tag, "");
        Bitmap cached = url.length() > 0 ? cachedBitmap(c, url) : null;
        if (cached != null) {
            iv.setImageBitmap(circle(cached));
            return;
        }
        iv.setImageBitmap(letter(160, color, tag.equals("mi") ? "米" : "G"));
        IO.execute(new Runnable() {
            @Override public void run() {
                String found = "";
                try { found = loader.load(); } catch (Throwable ignored) {}
                if (found == null) found = "";
                if (found.length() == 0) return;
                c.getSharedPreferences("avatars", Context.MODE_PRIVATE).edit()
                        .putString("url_" + tag, found).apply();
                final Bitmap bmp = download(c, found);
                if (bmp == null) return;
                iv.post(new Runnable() {
                    @Override public void run() {
                        if (tag.equals(iv.getTag())) iv.setImageBitmap(circle(bmp));
                    }
                });
            }
        });
    }

    private static Bitmap cachedBitmap(Context c, String url) {
        Bitmap mem = MEM.get(key(url));
        if (mem != null) return mem;
        File f = file(c, url);
        if (!f.exists() || f.length() <= 0) return null;
        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
        if (b != null) MEM.put(key(url), b);
        return b;
    }

    private static Bitmap download(Context c, String url) {
        try {
            File f = file(c, url);
            if (f.exists() && f.length() > 0) {
                Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) return b;
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android)");
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            conn.disconnect();
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b != null) MEM.put(key(url), b);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private static File file(Context c, String url) {
        File dir = new File(c.getCacheDir(), "avatars");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, key(url) + ".img");
    }

    private static String key(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            return sb.substring(0, 32);
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    public static Bitmap circle(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int d = Math.min(w, h);
        Bitmap out = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Rect srcR = new Rect((w - d) / 2, (h - d) / 2, (w + d) / 2, (h + d) / 2);
        RectF dst = new RectF(0, 0, d, d);
        canvas.drawOval(dst, p);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        canvas.drawBitmap(src, srcR, dst, p);
        return out;
    }

    private static Bitmap letter(int px, int color, String text) {
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(color);
        c.drawOval(new RectF(0, 0, px, px), bg);
        if (text != null && text.length() > 0) {
            Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
            tx.setColor(Color.WHITE);
            tx.setTextSize(px * 0.42f);
            tx.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = tx.getFontMetrics();
            float y = px / 2f - (fm.ascent + fm.descent) / 2f;
            c.drawText(text, px / 2f, y, tx);
        }
        return bmp;
    }

    /** 网络兜底：账号接口已多半失效，取不到就返回空（正常路径走 systemAvatar）。 */
    private static String xiaomiUrl(Context c) {
        try {
            Cloud cl = CloudStore.load(c);
            String cookie = WEB_COOKIE;
            if (cookie.length() == 0 && cl != null && cl.passToken != null && cl.passToken.length() > 0) {
                cookie = "passToken=" + cl.passToken
                        + "; userId=" + cl.userId
                        + "; cUserId=" + cl.cUserId
                        + "; serviceToken=" + cl.serviceToken;
            }
            if (cookie.length() == 0) return "";
            String[] urls = {
                    "https://api.account.xiaomi.com/pass/v2/safe/user/coreInfo",
                    "https://api.account.xiaomi.com/pass/v2/safe/user/coreInfo?userId=" + (cl == null ? "" : cl.userId),
                    "https://account.xiaomi.com/fe/service/profile",
                    "https://open.account.xiaomi.com/user/profile?sid=" + Cloud.SID
            };
            for (String u : urls) {
                String body = httpGet(u, cookie);
                if (body == null) continue;
                int p = body.indexOf('{');
                if (p < 0) continue;
                JSONObject o = new JSONObject(body.substring(p));
                String found = findAvatar(o, false);
                if (found.length() > 0) return found;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String httpGet(String url, String cookie) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Cookie", cookie);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MiFit");
        InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) return "";
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        conn.disconnect();
        return bo.toString("UTF-8");
    }

    private static String findAvatar(Object o, boolean parentMatched) {
        if (o instanceof JSONObject) {
            JSONObject jo = (JSONObject) o;
            String direct = "";
            java.util.Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = jo.opt(k);
                String lk = k.toLowerCase();
                boolean match = parentMatched || lk.contains("avatar") || lk.contains("headimg")
                        || lk.contains("head_img") || lk.contains("portrait")
                        || lk.contains("miliaoicon") || lk.equals("icon");
                if (v instanceof String && match) {
                    String s = (String) v;
                    if (s.startsWith("http") && (lk.contains("avatar") || lk.contains("head")
                            || lk.contains("icon") || lk.contains("portrait") || parentMatched)) {
                        if (direct.length() == 0 || s.contains("large") || s.contains("big")) direct = s;
                    }
                } else {
                    String sub = findAvatar(v, match);
                    if (sub.length() > 0) return sub;
                }
            }
            return direct;
        } else if (o instanceof JSONArray) {
            JSONArray arr = (JSONArray) o;
            for (int i = 0; i < arr.length(); i++) {
                String s = findAvatar(arr.opt(i), parentMatched);
                if (s.length() > 0) return s;
            }
        }
        return "";
    }
}
