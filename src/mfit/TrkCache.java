package com.hanxing.mifit;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;

/**
 * 云端逐点文件落地缓存：解密后的 record / gps 二进制存本机，
 * 同一场再看就不必重新走云端的下载链接，断网也能开地图。
 *
 * 注意：sport_report.sid 是来源 App/设备 ID（全库只有几个），不是每场运动唯一 ID，
 * 因此缓存键必须再拼上本场开始时间，否则同来源的不同运动会互相覆盖。
 */
public class TrkCache {

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "trk2");
        if (!d.exists()) {
            // 旧版按 sid 命名，同来源多场共用文件，可能已经串轨迹；首次升级直接清掉。
            File old = new File(c.getFilesDir(), "trk");
            if (old.exists()) deleteRecursively(old);
            d.mkdirs();
        }
        return d;
    }

    /** 一场运动的缓存标识：来源/设备 + 开始秒级时间，避免 sid 重复和 hashCode 碰撞。 */
    public static String activityKey(Run r) {
        String sid = r == null || r.sid == null ? "-" : r.sid;
        long ts = r == null ? 0 : r.start;
        return sha256Hex(sid + "|" + ts);
    }

    private static File f(Context c, String key, int type) {
        String s = key == null ? "-" : key;
        return new File(dir(c), s + "_" + type + ".bin");
    }

    public static byte[] get(Context c, String key, int type) {
        File x = f(c, key, type);
        if (!x.exists() || x.length() == 0) return null;
        try {
            byte[] b = new byte[(int) x.length()];
            FileInputStream in = new FileInputStream(x);
            int got = 0;
            while (got < b.length) {
                int n = in.read(b, got, b.length - got);
                if (n <= 0) break;
                got += n;
            }
            in.close();
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    /** 只判断有没有落地字节，不把整文件读进内存；批量扫场时用。 */
    public static boolean has(Context c, String key, int type) {
        File x = f(c, key, type);
        return x.exists() && x.length() > 0;
    }

    /** 该场已经走过云端拉取流程（含确认无 GPS / 无逐点文件），批量预取不再重复请求。 */
    public static boolean isDone(Context c, String key) {
        return marker(c, key, "done").exists();
    }

    public static void markDone(Context c, String key) {
        try {
            File d = marker(c, key, "done");
            FileOutputStream out = new FileOutputStream(d);
            out.write((System.currentTimeMillis() / 1000L + "").getBytes("UTF-8"));
            out.close();
            File retry = marker(c, key, "retry");
            if (retry.exists()) retry.delete();
        } catch (Exception ignored) { }
    }

    /**
     * 记录一次整场拉取失败（多为网络/限流）。同一坏场累计到上限也标记完成，
     * 避免它在每次同步时反复阻塞队列最前面；返回当前失败次数。
     */
    public static int markFail(Context c, String key) {
        int n = 1;
        File rf = marker(c, key, "retry");
        try {
            if (rf.exists()) {
                byte[] old = getFileBytes(rf);
                if (old != null) n = Integer.parseInt(new String(old, "UTF-8").trim()) + 1;
            }
            FileOutputStream out = new FileOutputStream(rf);
            out.write(String.valueOf(n).getBytes("UTF-8"));
            out.close();
            if (n >= 3) markDone(c, key);
        } catch (Exception ignored) { }
        return n;
    }

    private static File marker(Context c, String key, String kind) {
        String s = key == null ? "-" : key;
        return new File(dir(c), s + "." + kind);
    }

    private static byte[] getFileBytes(File x) {
        try {
            byte[] b = new byte[(int) x.length()];
            FileInputStream in = new FileInputStream(x);
            int got = 0;
            while (got < b.length) {
                int n = in.read(b, got, b.length - got);
                if (n <= 0) break;
                got += n;
            }
            in.close();
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    public static void put(Context c, String key, int type, byte[] body) {
        if (body == null || body.length == 0) return;
        try {
            FileOutputStream out = new FileOutputStream(f(c, key, type));
            out.write(body);
            out.close();
        } catch (Exception ignored) { }
    }

    public static int count(Context c) {
        String[] l = dir(c).list();
        return l == null ? 0 : l.length;
    }

    public static void clear(Context c) {
        File[] l = dir(c).listFiles();
        if (l == null) return;
        for (File x : l) x.delete();
    }

    private static void deleteRecursively(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursively(k);
        }
        f.delete();
    }

    private static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                    .append(Character.forDigit(b & 0xF, 16));
            return sb.toString();
        } catch (Exception e) {
            // SHA-256 在 Android 上必然存在；兜底也不能退回会碰撞的 sid.hashCode。
            return Long.toHexString(s.length()) + Long.toHexString(s.hashCode())
                    + Long.toHexString(System.identityHashCode(s));
        }
    }
}
