package com.hanxing.mifit;

/**
 * Jack Daniels 训练强度配速（E/M/T/I/R）。
 *
 * 跑力 VDOT 与摄氧-速度公式和 {@link FitCalc} 完全一致：
 *   VO2(v) = -4.60 + 0.182258 v + 0.000104 v^2   (v 为米/分)
 * 给定强度比例 f（相对 VDOT）时，令 VO2 = VDOT*f，反解速度；
 * M 用全马预测成绩、R 用 1 英里预测成绩，比固定百分比更贴近 Daniels 原表。
 *
 * 说明：Daniels 本人以配速/VDOT 为核心，E/M/T/I/R 是目标强度而非严格连续的
 * 心率区间；R（短冲）时心率滞后，不适合用心率上限表达。这里给出的心率只是
 * 储备心率参考档，写入 FIT 后供设备/第三方读取。
 */
public class Daniels {

    public static final String[] CODE = {"E", "M", "T", "I", "R"};
    public static final String[] TITLE = {
            "轻松跑", "马拉松配速", "乳酸阈值", "间歇", "重复"};
    public static final String[] DESC = {
            "有氧基础 · 恢复 · 长距离",
            "马拉松比赛目标配速",
            "节奏跑 / 巡航间歇",
            "3–5 分钟间歇 · 最大摄氧",
            "短距离快速重复 · 速度经济性"};

    // E 取 E 区间偏快端（约 67%），T=88%，I≈98%；M/R 优先用比赛距离预测
    private static final double F_E = 0.67;
    private static final double F_M = 0.84;
    private static final double F_T = 0.88;
    private static final double F_I = 0.98;
    private static final double F_R = 1.05;

    /** 返回 E→R 五档每公里秒数（严格递减）；VDOT 不足返回 null。 */
    public static int[] paces(int vdot) {
        if (vdot < 25) return null;
        int m = racePacePerKm(vdot, 42195.0);
        if (m <= 0) m = atFraction(vdot, F_M);
        int r = racePacePerKm(vdot, 1609.0);
        if (r <= 0) r = atFraction(vdot, F_R);

        int[] p = {
                atFraction(vdot, F_E),
                m,
                atFraction(vdot, F_T),
                atFraction(vdot, F_I),
                r
        };
        // 数值异常保护：落在 2:00–15:00/km，并保证后一档至少快 5 秒
        for (int i = 0; i < 5; i++) {
            if (p[i] < HrZones.PACE_MIN_SEC || p[i] > HrZones.PACE_MAX_SEC) return null;
        }
        for (int i = 1; i < 5; i++) {
            if (p[i] >= p[i - 1] - 4) p[i] = p[i - 1] - 8;
            if (p[i] < HrZones.PACE_MIN_SEC) p[i] = HrZones.PACE_MIN_SEC;
        }
        return p;
    }

    /** 给定 VDOT 与强度比例，反解每公里秒数。 */
    public static int atFraction(int vdot, double f) {
        double target = vdot * f;
        double a = 0.000104, b = 0.182258, c = -4.60 - target;
        double disc = b * b - 4 * a * c;
        if (disc <= 0) return 0;
        double vMPerMin = (-b + Math.sqrt(disc)) / (2 * a);
        if (vMPerMin <= 0) return 0;
        return (int) Math.round(60000.0 / vMPerMin);
    }

    /** 已知 VDOT，预测指定距离（米）的完赛秒数（与 FitCalc.predict 同口径）。 */
    private static int raceSeconds(int vdot, double distM) {
        double lo = distM / 7.0;
        double hi = distM / 1.3;
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) / 2;
            if (vdotAt(distM, mid) > vdot) lo = mid;   // 时间偏短、强度偏高 → 放大时间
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

    private static int racePacePerKm(int vdot, double distM) {
        int sec = raceSeconds(vdot, distM);
        if (sec <= 0) return 0;
        return (int) Math.round(sec / (distM / 1000.0));
    }
}
