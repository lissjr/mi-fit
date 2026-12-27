package com.hanxing.mifit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

/**
 * 用本机运动记录自建的跑力 / 负荷模型（不依赖小米或佳明云端算法）：
 * - 成绩预测：Daniels VDOT，取近期最高质量的 3 场跑步平均，再解算 5K/10K/半马/全马；
 * - 训练负荷：Banister TRIMP（平均心率 + 时长，按储备心率归一化）；
 * - 急慢性负荷：7 天 / 28 天滚动均值比（ACWR），并结合周负荷波动、单调性、VDOT 趋势。
 * 数据不足时对应字段保持 hasX=false，界面回退到小米原值。
 */
public class FitCalc {

    public boolean hasPred;
    public int vdot;
    public double vdotDelta;          // 近 45 天最佳跑力 - 前一阶段最佳跑力
    public int p5k, p10k, pHalf, pFull;

    public boolean hasLoad;
    public double weekLoad, todayLoad, atl, ctl, acwr;
    public double loadSlope, monotony, strain;
    public String status = "";
    /** 最近 7 天（含今天）每天 0 点秒级时间戳与 TRIMP */
    public final List<double[]> trend = new ArrayList<double[]>();

    public int hrMaxUsed, rhrUsed;

    private static final int DAY = 86400;

    public static FitCalc compute(List<Run> runs, Health h) {
        FitCalc f = new FitCalc();
        if (runs == null || runs.isEmpty()) return f;
        long now = System.currentTimeMillis() / 1000L;
        HrBasis hr = resolveHr(runs, h, now);

        computeVdot(f, runs, now, hr);
        computeLoad(f, runs, now, hr);
        return f;
    }

    // ---------------- VDOT 成绩预测 ----------------

    private static void computeVdot(FitCalc f, List<Run> runs, long now, HrBasis hr) {
        VBest best = windowVdot(runs, now, 150, 0, hr);
        if (best == null || best.vdot < 25) best = windowVdot(runs, now, 400, 0, hr);
        if (best == null || best.vdot < 25) return;        // 低到离谱基本是数据残缺
        f.vdot = (int) Math.round(best.vdot);

        VBest recent = windowVdot(runs, now, 28, 0, hr);
        VBest before = windowVdot(runs, now, 56, 28, hr);
        if (recent != null && before != null && recent.n >= 3 && before.n >= 3) {
            f.vdotDelta = recent.vdot - before.vdot;
        }
        f.p5k = predict(5000, f.vdot);
        f.p10k = predict(10000, f.vdot);
        f.pHalf = predict(21097.5, f.vdot);
        f.pFull = predict(42195, f.vdot);
        f.hasPred = f.p5k > 0 && f.p10k > 0;
        Lg.i("mfit", "vdot=" + f.vdot + " n=" + best.n + " from top"
                + Math.min(3, best.n) + " best="
                + Math.round(best.dist) + "m/" + Math.round(best.sec) + "s start=" + best.start);
    }

    private static class VBest {
        double vdot, dist, sec;
        long start;
        int n;
    }

    /**
     * 窗口内合格跑步的跑力：取最高的 3 场做平均。
     * 不用单个最大值，避免 GPS 飞点；也不用 90 分位，避免比赛/节奏课被当极值排掉。
     */
    private static VBest windowVdot(List<Run> runs, long now, int days, int skipDays, HrBasis hr) {
        long from = now - (days + skipDays) * DAY;
        long to = now - skipDays * DAY;
        List<VBest> list = new ArrayList<VBest>();
        for (Run r : runs) {
            if (r.start < from || r.start > to || r.timer <= 0 || r.dist < 3000) continue;
            if (r.key == null || !r.key.contains("running")) continue;
            double sec = r.timer;
            double speed = r.dist / sec;                   // m/s
            if (speed < 1.8 || speed > 7.0) continue;      // 去掉走路和 GPS 飞点
            if (sec < 480 || sec > 4 * 3600) continue;      // 太短的间歇/太长的异常记录不要
            double v = r.dist / (sec / 60.0);              // m/min
            double vo2 = -4.60 + 0.182258 * v + 0.000104 * v * v;
            double tmin = sec / 60.0;
            double pct = 0.8 + 0.1894393 * Math.exp(-0.012778 * tmin)
                    + 0.2989558 * Math.exp(-0.1932605 * tmin);
            double vdot = vo2 / pct;
            if (vdot < 25 || vdot >= 90) continue;
            // 配速算出高强度、但平均心率明显不支持，多半是距离/GPS 异常或非跑步记录
            if (r.avgHr > 0 && hr.max - hr.rhr >= 60) {
                double ratio = (r.avgHr - hr.rhr) / (double) (hr.max - hr.rhr);
                if (vdot > 43 && ratio < 0.62) continue;
            }
            VBest b = new VBest();
            b.vdot = vdot; b.dist = r.dist; b.sec = sec; b.start = r.start;
            list.add(b);
        }
        if (list.size() < 2) return null;                  // 至少两场，避免单条坏记录决定预测
        list.sort(new java.util.Comparator<VBest>() {
            public int compare(VBest a, VBest b) { return Double.compare(b.vdot, a.vdot); }
        });
        int k = Math.min(3, list.size());
        double sum = 0;
        for (int i = 0; i < k; i++) sum += list.get(i).vdot;
        VBest picked = list.get(0);
        picked.vdot = sum / k;
        picked.n = list.size();
        return picked;
    }

    /** 已知 VDOT，二分求指定距离所需秒数 */
    private static int predict(double distM, int targetVdot) {
        double lo = distM / 7.0;        // 最快边界 ~7m/s
        double hi = distM / 1.3;        // 最慢边界
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) / 2;
            if (vdotAt(distM, mid) > targetVdot) lo = mid;   // 时间太短、强度算高了 → 放大时间
            else hi = mid;
        }
        int sec = (int) Math.round((lo + hi) / 2);
        return sec > 0 && sec < 10 * 3600 ? sec : 0;
    }

    private static double vdotAt(double distM, double sec) {
        double v = distM / (sec / 60.0);
        double vo2 = -4.60 + 0.182258 * v + 0.000104 * v * v;
        double tmin = sec / 60.0;
        double pct = 0.8 + 0.1894393 * Math.exp(-0.012778 * tmin)
                + 0.2989558 * Math.exp(-0.1932605 * tmin);
        return vo2 / pct;
    }

    // ---------------- TRIMP 训练负荷 ----------------

    private static class HrBasis {
        int max = 190, rhr = 55, rhrSamples;
        String rhrSrc = "default";
    }

    private static HrBasis resolveHr(List<Run> runs, Health h, long now) {
        HrBasis hr = new HrBasis();
        // 最大心率：近一年各场最大心率的 95 分位（比单次极值抗飞点）
        List<Double> maxes = new ArrayList<Double>();
        long yearAgo = now - 365 * DAY;
        for (Run r : runs) {
            if (r.start >= yearAgo && r.maxHr >= 150 && r.maxHr <= 220) maxes.add(r.maxHr);
        }
        if (!maxes.isEmpty()) {
            Double[] arr = maxes.toArray(new Double[0]);
            Arrays.sort(arr);
            hr.max = (int) Math.round(arr[(int) (arr.length * 0.95)]);
        }

        // 静息心率优先级：小米每日静息心率 → 睡眠平均心率 → 通用 55
        if (h != null && h.rhr >= 40 && h.rhr < 100) {
            hr.rhr = h.rhr;
            hr.rhrSrc = "rest";
            hr.rhrSamples = h.rhrSamples;
        } else if (h != null && h.sleepHr >= 40 && h.sleepHr < 100) {
            hr.rhr = h.sleepHr;
            hr.rhrSrc = "sleep";
        }
        if (hr.max - hr.rhr < 60) hr.rhr = Math.max(40, hr.max - 150);
        return hr;
    }

    /** 供心率区间等模块复用：返回 {最大心率, 静息心率}，口径同训练负荷。 */
    public static int[] hrBasis(List<Run> runs, Health h) {
        HrBasis b = resolveHr(runs, h, System.currentTimeMillis() / 1000L);
        return new int[]{b.max, b.rhr};
    }

    private static void computeLoad(FitCalc f, List<Run> runs, long now, HrBasis hr) {
        final int hrMax = hr.max;
        final int rhr = hr.rhr;
        final String rhrSrc = hr.rhrSrc;
        f.hrMaxUsed = hrMax;
        f.rhrUsed = rhr;

        // 以今天 0 点为最后一天，建 84 天桶（够 CTL 收敛）
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long today = c.getTimeInMillis() / 1000;
        final int DAYS = 84;
        double[] daily = new double[DAYS];

        boolean anyHr = false;
        Calendar rc = Calendar.getInstance();
        for (Run r : runs) {
            if (r.timer <= 0 || r.avgHr <= 0 || r.start < today - DAYS * DAY) continue;
            // 按本地日历归到「几天前」，不能直接对时间差做整数除法（跨天但不足 24h 会归错）
            rc.setTimeInMillis(r.start * 1000L);
            rc.set(Calendar.HOUR_OF_DAY, 0);
            rc.set(Calendar.MINUTE, 0);
            rc.set(Calendar.SECOND, 0);
            rc.set(Calendar.MILLISECOND, 0);
            long rday = rc.getTimeInMillis() / 1000L;
            int age = (int) Math.round((today - rday) / (double) DAY);
            if (age < 0 || age >= DAYS) continue;
            double ratio = (r.avgHr - rhr) / (double) (hrMax - rhr);
            if (ratio <= 0) continue;
            if (ratio > 1) ratio = 1;
            double minutes = r.timer / 60.0;
            double trimp = minutes * ratio * 0.64 * Math.exp(1.92 * ratio);  // 男性系数
            daily[DAYS - 1 - age] += trimp;
            anyHr = true;
        }
        if (!anyHr) return;

        // 最近 7 天趋势 + 周负荷
        for (int i = DAYS - 7; i < DAYS; i++) {
            f.trend.add(new double[]{today + (i - (DAYS - 1)) * DAY, daily[i]});
            f.weekLoad += daily[i];
        }
        f.todayLoad = daily[DAYS - 1];

        // ACWR：近 7 天日均负荷 / 近 28 天日均负荷（滚动口径，比 EWMA 更直观）
        double acute = avg(daily, DAYS - 7, DAYS);
        double chronic = avg(daily, DAYS - 28, DAYS);
        double prevChronic = avg(daily, DAYS - 56, DAYS - 28);
        double prevWeek = sum(daily, DAYS - 14, DAYS - 7);
        f.atl = acute;
        f.ctl = chronic;
        f.acwr = chronic > 1 ? acute / chronic : 0;
        f.loadSlope = prevChronic > 1 ? (chronic - prevChronic) / prevChronic * 100.0 : 0;

        // 训练单调性与周应变：连续多天同一负荷、缺少波动时，应变会明显升高
        double mean7 = acute;
        double var = 0;
        for (int i = DAYS - 7; i < DAYS; i++) var += (daily[i] - mean7) * (daily[i] - mean7);
        double sd7 = Math.sqrt(var / 7.0);
        f.monotony = sd7 < 1 ? (mean7 > 1 ? 1.0 : 0) : mean7 / sd7;
        f.strain = f.weekLoad * f.monotony;
        double weekSpike = (prevWeek >= 150 && f.weekLoad >= 400) ? f.weekLoad / prevWeek : 1.0;

        double month = sum(daily, DAYS - 28, DAYS);

        // 阈值按该账号近 84 天分布标定：ACWR p75≈1.18、p90≈1.27、p95≈1.33；
        // 同时保留运动科学通用的 1.45 硬保护，避免个人样本里没出现过过载就不报警。
        if (month < 300 || chronic < 8) {
            f.status = "数据不足";
        } else if (f.acwr >= 1.45
                || (f.acwr >= 1.25 && f.strain >= 700)
                || (f.acwr >= 1.30 && weekSpike >= 1.7)) {
            f.status = "过载风险";
        } else if (f.acwr >= 1.28) {
            f.status = "负荷偏高";
        } else if (f.acwr < 0.80 && (f.loadSlope <= -5 || f.vdotDelta <= -1.5)) {
            f.status = "能力下滑";
        } else if (f.acwr < 0.85) {
            f.status = "减量恢复";
        } else if (f.acwr >= 1.00 && f.acwr <= 1.32 && f.vdotDelta >= 1.0) {
            f.status = "高效训练";
        } else {
            f.status = "维持状态";
        }
        f.hasLoad = f.weekLoad > 1 || chronic > 1;
        Lg.i("mfit", "trimp week=" + Math.round(f.weekLoad)
                + " today=" + Math.round(f.todayLoad)
                + " acute=" + Math.round(acute) + " chronic=" + Math.round(chronic)
                + " acwr=" + String.format(java.util.Locale.US, "%.2f", f.acwr)
                + " slope=" + String.format(java.util.Locale.US, "%.1f", f.loadSlope)
                + " mono=" + String.format(java.util.Locale.US, "%.2f", f.monotony)
                + " strain=" + Math.round(f.strain)
                + " vdotD=" + String.format(java.util.Locale.US, "%.1f", f.vdotDelta)
                + " hrMax=" + hrMax + " rhr=" + rhr + "(" + rhrSrc
                + ("rest".equals(rhrSrc) ? " n=" + hr.rhrSamples : "") + ")"
                + " status=" + f.status);
    }

    private static double sum(double[] a, int from, int to) {
        double s = 0;
        for (int i = Math.max(0, from); i < Math.min(a.length, to); i++) s += a[i];
        return s;
    }

    private static double avg(double[] a, int from, int to) {
        int lo = Math.max(0, from), hi = Math.min(a.length, to);
        return hi > lo ? sum(a, lo, hi) / (hi - lo) : 0;
    }
}
