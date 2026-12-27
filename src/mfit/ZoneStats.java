package com.hanxing.mifit;

/**
 * 把逐点心率 / 配速按已保存区间分档，统计各档停留时长，并给出曲线色带边界。
 *
 * 心率边界 bpm 递增（hr_zone high_bpm）：v&lt;=b0 为 Z1，依次类推，高于 b4 归 Z5。
 * 配速边界为秒/km 且递减（speed_zone high_value 对应速度上界）：
 * sec&gt;=p0 为 Z1（最慢档），p1&lt;=sec&lt;p0 为 Z2……快于 p4 归 Z5。
 */
public final class ZoneStats {

    public static final String[] HR_LABELS = {"Z1", "Z2", "Z3", "Z4", "Z5"};
    public static final String[] PACE_LABELS = {"E", "M", "T", "I", "R"};

    /** dwell 分档口径：心率/功率为递增上界，配速为递减秒/km。 */
    public static final int KIND_HR = 0, KIND_PACE = 1, KIND_POWER = 2;

    /** 冷→暖的心率五档色。 */
    public static final int[] HR_COLORS = {
            0xFF60A5FA, 0xFF34D399, 0xFFFBBF24, 0xFFFB923C, 0xFFF87171};

    /** 与区间设置页 E/M/T/I/R 一致的五色。 */
    public static final int[] PACE_COLORS = {
            0xFF3B82F6, 0xFF10B981, 0xFFF59E0B, 0xFFF97316, 0xFF8B5CF6};

    private ZoneStats() {}

    /** 心率分档下标 0~4。 */
    public static int hrIndex(double v, int[] b) {
        for (int k = 0; k < 5; k++) {
            if (v <= b[k]) return k;
        }
        return 4;
    }

    /** 配速（秒/km）分档下标 0~4，入参 p 从慢到快（秒数递减）。 */
    public static int paceIndex(double sec, int[] p) {
        for (int k = 0; k < 5; k++) {
            if (p[k] <= sec) return k;
        }
        return 4;
    }

    /**
     * 统计各档秒数。mt 为运动计时（秒）；相邻点按真实时间差计停留。
     * 小米逐点序列可能是 5~15s 稀疏采样，不能把正常间隔钳成 1s；
     * 仅对 &gt;30s 的异常跳变（暂停/数据缺口）按 1s 兜底，避免把空档算进区间。
     */
    public static long[] dwell(double[] vals, double[] mt, int kind, int[] edges) {
        long[] out = new long[5];
        if (vals == null || edges == null || edges.length != 5) return out;
        int n = vals.length;
        for (int i = 0; i < n; i++) {
            double v = vals[i];
            if (v <= 0) continue;
            double dt = 1.0;
            if (mt != null && i > 0 && mt[i] > mt[i - 1]) {
                double d = mt[i] - mt[i - 1];
                if (d > 0 && d <= 30) dt = d;
            }
            int z = (kind == KIND_PACE) ? paceIndex(v, edges) : hrIndex(v, edges);
            out[z] += Math.round(dt);
        }
        return out;
    }

    /** 心率色带数值区间（bpm），lo/hi 各 5 个，超出绘图域由 View 裁剪。 */
    public static double[][] hrBands(int[] b) {
        double[] lo = new double[5];
        double[] hi = new double[5];
        lo[0] = 0;
        hi[0] = b[0];
        for (int k = 1; k < 5; k++) {
            lo[k] = b[k - 1];
            hi[k] = b[k];
        }
        hi[4] = 999;
        return new double[][]{lo, hi};
    }

    /** 配速色带数值区间（秒/km）：Z1 最慢在最上，Z5 最快。 */
    public static double[][] paceBands(int[] p) {
        double[] lo = new double[5];
        double[] hi = new double[5];
        hi[0] = 9999;
        lo[0] = p[0];
        for (int k = 1; k < 5; k++) {
            hi[k] = p[k - 1];
            lo[k] = p[k];
        }
        lo[4] = 0;
        hi[4] = p[4];
        return new double[][]{lo, hi};
    }

    /** 组装心率曲线覆盖层；边界非法或无有效点返回 null。 */
    public static ChartView.Zones hr(double[] hr, double[] mt, int[] b) {
        if (b == null || b.length != 5) return null;
        for (int k = 1; k < 5; k++) if (b[k] <= b[k - 1]) return null;
        long[] sec = dwell(hr, mt, 0, b);
        if (sum(sec) <= 0) return null;
        double[][] bh = hrBands(b);
        return new ChartView.Zones(bh[0], bh[1], sec, HR_LABELS, HR_COLORS);
    }

    /** 组装配速曲线覆盖层；p 为递减秒/km。 */
    public static ChartView.Zones pace(double[] pace, double[] mt, int[] p) {
        if (p == null || p.length != 5) return null;
        for (int k = 1; k < 5; k++) if (p[k] >= p[k - 1]) return null;
        long[] sec = dwell(pace, mt, 1, p);
        if (sum(sec) <= 0) return null;
        double[][] bh = paceBands(p);
        return new ChartView.Zones(bh[0], bh[1], sec, PACE_LABELS, PACE_COLORS);
    }

    public static long sum(long[] a) {
        long s = 0;
        if (a != null) for (long x : a) s += x;
        return s;
    }

    /** 秒 → m:ss 或 h:mm:ss。 */
    public static String dur(long s) {
        if (s >= 3600) {
            return String.format(java.util.Locale.US, "%d:%02d:%02d",
                    s / 3600, (s % 3600) / 60, s % 60);
        }
        return (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60);
    }
}
