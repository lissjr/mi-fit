package com.hanxing.mifit;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 聊天图表的数据聚合。全部基于本机 Run 记录计算，不让模型填数值，避免抄错。
 * 距离 km、时长分钟、配速秒/km、心率 bpm。
 */
public final class Charts {

    public static class Data {
        public String title = "";
        public String unit = "";
        public String kind = "bar";      // bar / line
        public String fmt = "num1";      // num1 / int / pace
        public String[] labels = new String[0];
        public double[] values = new double[0];
        public boolean adaptiveMin = false; // 配速类不从 0 起，按值域留边距
    }

    private Charts() {}

    public static Data build(Context c, String metric, int n) {
        if (metric == null) return null;
        List<Run> runs = LocalData.runs(c);
        long now = System.currentTimeMillis() / 1000L;

        switch (metric) {
            case "weekly_distance": return weekly(runs, now, clamp(n, 4, 12, 8), "distance");
            case "weekly_duration": return weekly(runs, now, clamp(n, 4, 12, 8), "duration");
            case "weekly_sessions": return weekly(runs, now, clamp(n, 4, 12, 8), "sessions");
            case "weekly_pace":     return weekly(runs, now, clamp(n, 4, 12, 8), "pace");
            case "weekly_hr":       return weekly(runs, now, clamp(n, 4, 12, 8), "hr");
            case "runs_distance":   return recentRuns(runs, clamp(n, 5, 20, 10), "distance");
            case "runs_pace":       return recentRuns(runs, clamp(n, 5, 20, 10), "pace");
            case "runs_hr":         return recentRuns(runs, clamp(n, 5, 20, 10), "hr");
            default: return null;
        }
    }

    // ---------------- 周聚合（自然周，周一起） ----------------

    private static Data weekly(List<Run> runs, long now, int weeks, String metric) {
        long weekStart = mondayOfWeek(now);
        long firstStart = weekStart - (weeks - 1) * 7L * 86400L;

        double[] sumKm = new double[weeks];
        long[] sumSec = new long[weeks];
        int[] sessions = new int[weeks];
        double[] runKm = new double[weeks];
        long[] runSec = new long[weeks];
        double[] hrSum = new double[weeks];
        int[] hrN = new int[weeks];

        for (Run r : runs) {
            if (r.start < firstStart || r.start >= weekStart + 7L * 86400L) continue;
            int idx = (int) ((r.start - firstStart) / (7L * 86400L));
            if (idx < 0 || idx >= weeks) continue;
            sumKm[idx] += r.dist / 1000.0;
            sumSec[idx] += r.timer;
            sessions[idx]++;
            if (LocalData.catIndex(r) == 0 && r.dist > 1000 && r.timer > 0) {
                runKm[idx] += r.dist / 1000.0;
                runSec[idx] += r.timer;
            }
            if (r.avgHr > 0) {
                hrSum[idx] += r.avgHr;
                hrN[idx]++;
            }
        }

        Data d = new Data();
        d.labels = new String[weeks];
        d.values = new double[weeks];
        SimpleDateFormat df = new SimpleDateFormat("M/d", Locale.CHINA);
        for (int i = 0; i < weeks; i++) {
            d.labels[i] = df.format(new Date((firstStart + i * 7L * 86400L) * 1000L));
        }
        fillMeta(d, "weekly", metric, weeks);
        for (int i = 0; i < weeks; i++) {
            switch (metric) {
                case "distance": d.values[i] = round1(sumKm[i]); break;
                case "duration": d.values[i] = Math.round(sumSec[i] / 60.0); break;
                case "sessions": d.values[i] = sessions[i]; break;
                case "pace":
                    d.values[i] = runKm[i] > 0 ? runSec[i] / runKm[i] : Double.NaN;
                    break;
                case "hr":
                    d.values[i] = hrN[i] > 0 ? Math.round(hrSum[i] / hrN[i]) : Double.NaN;
                    break;
            }
        }
        return d;
    }

    // ---------------- 最近 N 场 ----------------

    private static Data recentRuns(List<Run> desc, int count, String metric) {
        List<String> labels = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        SimpleDateFormat df = new SimpleDateFormat("MM-dd", Locale.CHINA);

        // desc 为时间倒序；从最近往前挑有效场次，再反转为时间正序展示
        for (Run r : desc) {
            if (labels.size() >= count) break;
            double v;
            if ("distance".equals(metric)) {
                if (r.dist <= 0) continue;
                v = round1(r.dist / 1000.0);
            } else if ("pace".equals(metric)) {
                if (!(LocalData.catIndex(r) == 0 && r.dist > 1000 && r.timer > 0)) continue;
                v = r.timer / (r.dist / 1000.0);
            } else {
                if (r.avgHr <= 0) continue;
                v = Math.round(r.avgHr);
            }
            labels.add(df.format(new Date(r.start * 1000L)));
            values.add(v);
        }
        java.util.Collections.reverse(labels);
        java.util.Collections.reverse(values);

        Data d = new Data();
        d.labels = labels.toArray(new String[0]);
        d.values = new double[values.size()];
        for (int i = 0; i < values.size(); i++) d.values[i] = values.get(i);
        fillMeta(d, "runs", metric, d.labels.length);
        return d;
    }

    private static void fillMeta(Data d, String scope, String metric, int n) {
        boolean weekly = "weekly".equals(scope);
        switch (metric) {
            case "distance":
                d.title = weekly ? "近" + n + "周跑量 (km)" : "最近" + n + "场距离 (km)";
                d.unit = "km"; d.kind = "bar"; d.fmt = "num1"; break;
            case "duration":
                d.title = "近" + n + "周运动时长 (分钟)";
                d.unit = "分"; d.kind = "bar"; d.fmt = "int"; break;
            case "sessions":
                d.title = "近" + n + "周运动次数";
                d.unit = "次"; d.kind = "bar"; d.fmt = "int"; break;
            case "pace":
                d.title = weekly ? "近" + n + "周平均跑步配速" : "最近场次平均配速";
                d.unit = ""; d.kind = "line"; d.fmt = "pace"; d.adaptiveMin = true; break;
            case "hr":
                d.title = weekly ? "近" + n + "周平均心率 (bpm)" : "最近场次平均心率 (bpm)";
                d.unit = "bpm"; d.kind = "line"; d.fmt = "int"; d.adaptiveMin = true; break;
        }
    }

    private static long mondayOfWeek(long nowSec) {
        Calendar cal = Calendar.getInstance(Locale.CHINA);
        cal.setTimeInMillis(nowSec * 1000L);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        int dow = cal.get(Calendar.DAY_OF_WEEK); // 周日=1
        int back = dow == Calendar.SUNDAY ? 6 : dow - Calendar.MONDAY;
        cal.add(Calendar.DAY_OF_MONTH, -back);
        return cal.getTimeInMillis() / 1000L;
    }

    private static int clamp(int v, int min, int max, int def) {
        if (v <= 0) return def;
        return Math.max(min, Math.min(max, v));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
