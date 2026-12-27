package com.hanxing.mifit;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 云端同步后，在后台把所有小米来源运动的逐点 record / GPS 文件预取并解密落到
 * {@link TrkCache}，让运动助手能分析任意一场，而不只是手动打开过详情的场次。
 *
 * 策略：
 * - 串行 + 场间小睡，避免触发云端限流；只在 App 进程存活期间运行。
 * - 已完成（含云端确认无 GPS / 无逐点文件）的场次用 .done 标记跳过，增量同步只下新场。
 * - 网络/登录/限流等全局错误连续出现时整体中止，不写完成标记，下次同步重试。
 * - 同一场连续失败 3 次也标记跳过，避免一个坏场永久堵在队列最前。
 * - 非小米来源（佳明 / 本机 FIT 导入 / 纯 root 路径）没有云端文件，直接跳过。
 */
public final class TrackPrefetch {

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final long MIN_SCAN_INTERVAL_MS = 5 * 60 * 1000L;
    private static final long MIN_FREE_BYTES = 150L * 1024 * 1024;
    private static final int GLOBAL_FAIL_LIMIT = 5;

    public static volatile boolean running = false;
    public static volatile int total = 0;
    public static volatile int finished = 0;
    public static volatile int failed = 0;

    private TrackPrefetch() {}

    /** 幂等：同一时刻只跑一个队列，距上次扫描太近也不重复起。 */
    public static void start(final Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences("track_prefetch", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - sp.getLong("last_start", 0) < MIN_SCAN_INTERVAL_MS) return;
        if (!RUNNING.compareAndSet(false, true)) return;
        sp.edit().putLong("last_start", now).apply();

        running = true;
        total = 0;
        finished = 0;
        failed = 0;
        new Thread(new Runnable() {
            public void run() {
                try {
                    runQueue(app);
                } catch (Throwable t) {
                    Lg.i("mfit", "prefetch abort " + t);
                } finally {
                    running = false;
                    RUNNING.set(false);
                }
            }
        }, "track-prefetch").start();
    }

    private static void runQueue(Context c) {
        Cloud cl = CloudStore.load(c);
        if (cl == null || !cl.logged()) {
            Lg.i("mfit", "prefetch skip: not logged in");
            return;
        }

        List<Run> runs;
        try {
            runs = Cache.readRuns(c);
        } catch (Exception e) {
            Lg.i("mfit", "prefetch read runs fail " + e);
            return;
        }
        if (runs == null || runs.isEmpty()) return;

        int todo = 0;
        for (Run r : runs) {
            if (needsCloud(r) && !TrkCache.isDone(c, TrkCache.activityKey(r))) todo++;
        }
        total = todo;
        Lg.i("mfit", "prefetch start todo=" + todo + " / " + runs.size());
        if (todo == 0) return;

        int globalFail = 0;
        for (Run r : runs) {
            if (!needsCloud(r)) continue;
            final String key = TrkCache.activityKey(r);
            if (TrkCache.isDone(c, key)) continue;

            if (c.getFilesDir().getUsableSpace() < MIN_FREE_BYTES) {
                Lg.i("mfit", "prefetch stop: storage low");
                break;
            }

            try {
                fetchOne(c, cl, r, key);
                TrkCache.markDone(c, key);
                finished++;
                globalFail = 0;
                if (finished % 20 == 0) {
                    Lg.i("mfit", "prefetch progress " + finished + "/" + total);
                    sleep(1200);
                } else {
                    sleep(300);
                }
            } catch (Cloud.AuthException ae) {
                Lg.i("mfit", "prefetch stop: auth expired");
                break;
            } catch (Exception e) {
                failed++;
                globalFail++;
                int times = TrkCache.markFail(c, key);
                Lg.i("mfit", "prefetch fail start=" + r.start + " try=" + times + " " + e);
                if (globalFail >= GLOBAL_FAIL_LIMIT) {
                    Lg.i("mfit", "prefetch stop: too many consecutive errors");
                    break;
                }
                sleep(1200);
            }
        }
        Lg.i("mfit", "prefetch end ok=" + finished + " fail=" + failed);
    }

    private static boolean needsCloud(Run r) {
        return r != null && r.sid != null && r.sid.length() > 0;
    }

    /** 拉取并落地缺失的 record / gps；云端确认没有某类文件不算异常。 */
    private static void fetchOne(Context c, Cloud cl, Run r, String key) throws Exception {
        JSONObject rep = r.rep;
        int proto = rep == null ? 0 : rep.optInt("proto_type", 0);
        int tz = rep == null ? 0 : rep.optInt("timezone", 0);
        long ts = rep == null ? r.start : rep.optLong("time", r.start);

        boolean needRec = !TrkCache.has(c, key, Fds.RECORD);
        boolean needGps = !TrkCache.has(c, key, Fds.GPS);
        if (!needRec && !needGps) return;

        String recSuf = Fds.suffix(r.sid, ts, tz, proto, Fds.RECORD);
        String gpsSuf = Fds.suffix(r.sid, ts, tz, proto, Fds.GPS);

        JSONArray items = new JSONArray();
        items.put(new JSONObject().put("timestamp", ts).put("suffix", recSuf));
        items.put(new JSONObject().put("timestamp", ts).put("suffix", gpsSuf));

        JSONObject resp = cl.genDownload(r.sid, items);
        JSONObject map = resp == null ? null : resp.optJSONObject("result");
        if (map == null) throw new Exception("云端没返回文件列表");

        if (needRec) {
            byte[] rec = tryDownload(map.optJSONObject(Fds.serverKey(recSuf, ts)));
            if (rec != null) TrkCache.put(c, key, Fds.RECORD, rec);
        }
        if (needGps) {
            byte[] gps = tryDownload(map.optJSONObject(Fds.serverKey(gpsSuf, ts)));
            if (gps != null) TrkCache.put(c, key, Fds.GPS, gps);
        }
    }

    /** 单个文件缺失 / 下载解密失败都允许为空（室内运动本就可能没有 GPS）。 */
    private static byte[] tryDownload(JSONObject e) {
        if (e == null) return null;
        try {
            String url = e.optString("url", null);
            if (url == null || url.length() == 0) return null;
            byte[] body = Fds.fetch(url);
            String objKey = e.optString("obj_key", null);
            if (objKey != null && objKey.length() > 0) return Fds.decrypt(body, objKey);
            return body;
        } catch (Exception ex) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
