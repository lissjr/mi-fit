package com.hanxing.mifit;

import android.content.Context;

/**
 * 统一的逐点轨迹加载：优先云端预取/详情页落地的 {@link TrkCache}（免 root、断网可用），
 * 其次用 root 直接读手表本机文件；root 读到的原始字节顺手回填缓存。
 *
 * <p>批量导出、批量上传、自动上传都走这里，避免 root 一时读不到或记录来自云端时，
 * 生成只有汇总、没有 GPS 轨迹和每公里计圈的 FIT 并先传到佳明（佳明按开始时间判重，
 * 之后补全的版本无法直接覆盖）。
 */
public final class Tracks {

    private Tracks() {}

    public static Track load(Context ctx, RootShell sh, Run r) {
        if (ctx == null || r == null) return null;
        final String key = TrkCache.activityKey(r);

        // 1) 云端预取 / 详情页已下载解密的缓存
        try {
            byte[] rec = TrkCache.get(ctx, key, Fds.RECORD);
            byte[] gps = TrkCache.get(ctx, key, Fds.GPS);
            if (rec != null || gps != null) {
                Track t = Track.analyze(rec, gps, r.dist, r.timer);
                if (usable(t)) return t;
            }
        } catch (Throwable ignored) { }

        // 2) root 读本机原始文件；成功后回填，下次免 root
        if (sh != null && r.recPath != null) {
            try {
                byte[] rec = sh.cat(r.recPath);
                byte[] gps = r.gpsPath != null ? sh.cat(r.gpsPath) : null;
                Track t = Track.analyze(rec, gps, r.dist, r.timer);
                if (usable(t)) {
                    if (rec != null && rec.length > 0) TrkCache.put(ctx, key, Fds.RECORD, rec);
                    if (gps != null && gps.length > 0) TrkCache.put(ctx, key, Fds.GPS, gps);
                    return t;
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private static boolean usable(Track t) {
        return t != null && t.harness != null && !t.harness.isEmpty();
    }

    /**
     * 云端来源、但逐点主序列 record 既没预取到、也没被标记为“云端确认没有”时，
     * 自动上传应等待 {@link TrackPrefetch}，不要抢传无轨迹/无计圈的汇总文件。
     * 室内运动只是缺 GPS，record 仍在，不会落到这里；云端确实无文件时有 .done 标记放行。
     */
    public static boolean pendingCloud(Context ctx, Run r) {
        if (ctx == null || r == null) return false;
        if (r.sid == null || r.sid.length() == 0) return false;
        String key = TrkCache.activityKey(r);
        if (TrkCache.isDone(ctx, key)) return false;
        return !TrkCache.has(ctx, key, Fds.RECORD);
    }
}
