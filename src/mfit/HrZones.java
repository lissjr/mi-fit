package com.hanxing.mifit;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 心率区间设置与计算。
 *
 * 两种来源：
 *  - 手动：用户在「我的 → 心率区间」直接填 5 个区间上限（bpm），优先使用；
 *  - 自动：按近一年各场最大心率 P95 + 近期静息心率（口径同 FitCalc），
 *    用 Karvonen 储备心率法取 60/70/80/90/100% 作为 Z1~Z5 上限。
 *
 * 自动结果会缓存到 mfit，导出 FIT 时只读缓存；缓存缺失时在导出后台线程
 * 同步读一次本地运动/健康缓存重算，任何异常都回退到通用 190/55。
 */
public class HrZones {

    public static final int[] PCT = {60, 70, 80, 90, 100};
    public static final int DEFAULT_MAX = 190;
    public static final int DEFAULT_RHR = 55;

    private static final String PREF = "mfit";
    private static final String K_MANUAL = "hrManualCsv";
    private static final String K_AUTO = "hrAutoCsv";
    private static final String K_MAX = "hrMax";
    private static final String K_RHR = "hrRhr";
    private static final String K_SRC = "hrSrc";
    private static final String K_TS = "hrAutoTs";
    private static final String K_MAX_M = "hrMaxManual";
    private static final String K_RHR_M = "hrRhrManual";

    /** Karvonen 储备心率法：reserve = max - rest，各档上限 = rest + reserve*pct。 */
    public static int[] karvonen(int max, int rest) {
        if (max < 120 || max > 230) max = DEFAULT_MAX;
        if (rest < 35 || rest >= max - 40) rest = Math.max(40, max - 135);
        int span = max - rest;
        int[] b = new int[5];
        for (int i = 0; i < 5; i++) {
            b[i] = (int) Math.round(rest + span * PCT[i] / 100.0);
        }
        b[4] = max;
        // 极端小跨度下保证严格递增，FIT hr_zone 要求 high_bpm 逐档升高
        for (int i = 1; i < 5; i++) {
            if (b[i] <= b[i - 1]) b[i] = Math.min(max, b[i - 1] + 1);
        }
        if (b[4] < max) b[4] = max;
        return b;
    }

    public static int[] defaultBounds() {
        return karvonen(DEFAULT_MAX, DEFAULT_RHR);
    }

    public static String csv(int[] b) {
        if (b == null || b.length != 5) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (i > 0) sb.append(',');
            sb.append(b[i]);
        }
        return sb.toString();
    }

    /** 解析「118,135,152,169,190」这类输入；非法返回 null。兼容空格/中文逗号/顿号。 */
    public static int[] parse(String s) {
        if (s == null) return null;
        String[] parts = s.trim().split("[,，、;；\\s]+");
        List<Integer> vals = new ArrayList<Integer>();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            try {
                int v = (int) Math.round(Double.parseDouble(p));
                vals.add(v);
            } catch (Exception e) {
                return null;
            }
        }
        if (vals.size() != 5) return null;
        int[] b = new int[5];
        for (int i = 0; i < 5; i++) {
            b[i] = vals.get(i);
            if (b[i] < 40 || b[i] > 230) return null;
            if (i > 0 && b[i] <= b[i - 1]) return null;
        }
        if (b[4] - b[0] < 20) return null;   // 五档挤在一起基本是误输入
        return b;
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static int[] manual(Context c) {
        if (c == null) return null;
        return parse(sp(c).getString(K_MANUAL, ""));
    }

    public static boolean isManual(Context c) {
        return manual(c) != null;
    }

    /** 已缓存的自动区间，没有则 null（不在主线程做重活）。 */
    public static int[] cachedAuto(Context c) {
        if (c == null) return null;
        return parse(sp(c).getString(K_AUTO, ""));
    }

    /**
     * 导出 FIT 时取区间：手动合法值优先；否则用自动缓存；缓存也没有时
     * 在当前（后台）线程读本地缓存按历史重算，仍失败用通用默认值。
     */
    public static int[] bounds(Context c) {
        if (c == null) return defaultBounds();
        int[] m = manual(c);
        if (m != null) return m;
        // 没有逐档手动值、但用户单独覆盖了最大/静息时，按覆盖值实时算
        if (manualMax(c) > 0 || manualRhr(c) > 0) {
            return karvonen(effectiveMax(c), effectiveRhr(c));
        }
        int[] a = cachedAuto(c);
        if (a != null) return a;
        return refresh(c);
    }

    /** 用本地运动/健康历史重算自动区间并落盘；可在后台线程调用。 */
    public static int[] refresh(Context c) {
        int max = DEFAULT_MAX;
        int rest = DEFAULT_RHR;
        String src = "default";
        if (c != null) {
            try {
                List<Run> runs = Cache.readRuns(c);
                Health h = Cache.readHealth(c);
                int[] hr = FitCalc.hrBasis(runs, h);
                if (hr != null && hr.length == 2) {
                    max = hr[0];
                    rest = hr[1];
                }
                if (h != null && h.rhr >= 40 && h.rhr < 100) src = "rest";
                else if (h != null && h.sleepHr >= 40 && h.sleepHr < 100) src = "sleep";
                else src = "formula";
            } catch (Throwable t) {
                Lg.w("mfit", "hr zones refresh fail: " + t);
            }
        }
        int[] b = karvonen(max, rest);
        if (c != null) {
            sp(c).edit()
                    .putString(K_AUTO, csv(b))
                    .putInt(K_MAX, max)
                    .putInt(K_RHR, rest)
                    .putString(K_SRC, src)
                    .putLong(K_TS, System.currentTimeMillis())
                    .apply();
        }
        return b;
    }

    public static int storedMax(Context c) {
        return c == null ? 0 : sp(c).getInt(K_MAX, 0);
    }

    public static int storedRhr(Context c) {
        return c == null ? 0 : sp(c).getInt(K_RHR, 0);
    }

    public static String storedSrc(Context c) {
        return c == null ? "" : sp(c).getString(K_SRC, "");
    }

    /** 缓存最近一次从历史算出的最大/静息（不影响手动覆盖）。 */
    public static void cacheBasis(Context c, int max, int rest) {
        if (c == null) return;
        SharedPreferences.Editor e = sp(c).edit();
        if (max >= 120 && max <= 230) e.putInt(K_MAX, max);
        if (rest >= 35 && rest < 100) e.putInt(K_RHR, rest);
        e.putLong(K_TS, System.currentTimeMillis());
        e.apply();
    }

    /** 用户手动覆盖的最大心率，未设置返回 0。 */
    public static int manualMax(Context c) {
        if (c == null) return 0;
        int v = sp(c).getInt(K_MAX_M, 0);
        return (v >= 120 && v <= 230) ? v : 0;
    }

    /** 用户手动覆盖的静息心率，未设置返回 0。 */
    public static int manualRhr(Context c) {
        if (c == null) return 0;
        int v = sp(c).getInt(K_RHR_M, 0);
        return (v >= 35 && v < 100) ? v : 0;
    }

    /** 实际生效的最大心率：手动覆盖优先，其次历史自动值，最后通用默认。 */
    public static int effectiveMax(Context c) {
        if (c == null) return DEFAULT_MAX;
        int m = manualMax(c);
        if (m > 0) return m;
        int a = sp(c).getInt(K_MAX, 0);
        return (a >= 120 && a <= 230) ? a : DEFAULT_MAX;
    }

    /** 实际生效的静息心率：手动覆盖优先，其次历史自动值，最后通用默认。 */
    public static int effectiveRhr(Context c) {
        if (c == null) return DEFAULT_RHR;
        int m = manualRhr(c);
        if (m > 0) return m;
        int a = sp(c).getInt(K_RHR, 0);
        return (a >= 35 && a < 100) ? a : DEFAULT_RHR;
    }

    /** 把最大/静息覆盖写入同一个 editor；传 <=0 表示清除覆盖、跟随历史。 */
    public static void putBasis(SharedPreferences.Editor e, int max, int rhr) {
        if (e == null) return;
        if (max >= 120 && max <= 230) e.putInt(K_MAX_M, max);
        else e.remove(K_MAX_M);
        if (rhr >= 35 && rhr < 100) e.putInt(K_RHR_M, rhr);
        else e.remove(K_RHR_M);
    }

    /**
     * 写入 FIT user_profile 的最大心率：手动覆盖优先；否则用心率区间末档
     * （Karvonen Z5 通常即最大心率）；再退回生效最大心率。
     */
    public static int fitMaxHr(Context c, int[] hrZones) {
        int m = manualMax(c);
        if (m > 0) return m;
        if (hrZones != null && hrZones.length == 5
                && hrZones[4] >= 120 && hrZones[4] <= 230) {
            return hrZones[4];
        }
        return effectiveMax(c);
    }

    /** 「自动 最大190 · 静息55」/「手动 118/…/190」这样的设置行摘要。 */
    public static String summary(Context c) {
        if (c == null) return "自动";
        int[] m = manual(c);
        if (m != null) return "手动 " + csv(m).replace(',', '/');
        int[] a = cachedAuto(c);
        int max = sp(c).getInt(K_MAX, 0);
        int rest = sp(c).getInt(K_RHR, 0);
        if (a != null && max > 0) {
            return "自动 最大" + max + " · 静息" + rest;
        }
        return "按历史自动计算";
    }

    // ---------------- 配速区间（单位：秒/公里） ----------------

    private static final String K_PACE = "paceManualCsv";
    public static final int PACE_MIN_SEC = 120;   // 2:00/km
    public static final int PACE_MAX_SEC = 900;   // 15:00/km

    /** 存储用：解析纯整数秒 csv，要求 Z1(慢、秒数大)→Z5(快、秒数小) 严格递减。 */
    public static int[] parsePaceSec(String s) {
        if (s == null) return null;
        String[] parts = s.trim().split("[,，、;；\\s]+");
        List<Integer> vals = new ArrayList<Integer>();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            try {
                vals.add((int) Math.round(Double.parseDouble(p)));
            } catch (Exception e) {
                return null;
            }
        }
        if (vals.size() != 5) return null;
        int[] b = new int[5];
        for (int i = 0; i < 5; i++) {
            b[i] = vals.get(i);
            if (b[i] < PACE_MIN_SEC || b[i] > PACE_MAX_SEC) return null;
            if (i > 0 && b[i] >= b[i - 1]) return null;   // 配速越快秒数越小
        }
        return b;
    }

    /** 单个配速输入：支持「5:30」分:秒，或分钟小数「5.5」（=5:30）。 */
    private static int parseOnePace(String tok) {
        tok = tok.trim();
        if (tok.isEmpty()) return -1;
        try {
            if (tok.contains(":")) {
                String[] ms = tok.split(":");
                if (ms.length != 2) return -1;
                int m = Integer.parseInt(ms[0].trim());
                int sec = Integer.parseInt(ms[1].trim());
                if (m < 0 || sec < 0 || sec >= 60) return -1;
                return m * 60 + sec;
            }
            double min = Double.parseDouble(tok);
            if (min <= 0) return -1;
            return (int) Math.round(min * 60);
        } catch (Exception e) {
            return -1;
        }
    }

    /** UI 输入解析：5 个配速，从慢到快（秒数递减）。 */
    public static int[] parsePaceInput(String s) {
        if (s == null) return null;
        String[] parts = s.trim().split("[,，、;；\\s]+");
        List<Integer> vals = new ArrayList<Integer>();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            int v = parseOnePace(p);
            if (v < 0) return null;
            vals.add(v);
        }
        if (vals.size() != 5) return null;
        int[] b = new int[5];
        for (int i = 0; i < 5; i++) {
            b[i] = vals.get(i);
            if (b[i] < PACE_MIN_SEC || b[i] > PACE_MAX_SEC) return null;
            if (i > 0 && b[i] >= b[i - 1]) return null;
        }
        return b;
    }

    public static String paceCsv(int[] sec) {
        if (sec == null || sec.length != 5) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (i > 0) sb.append(',');
            sb.append(sec[i]);
        }
        return sb.toString();
    }

    /** 330 -> "5:30"。 */
    public static String fmtPace(int sec) {
        return (sec / 60) + ":" + String.format(java.util.Locale.US, "%02d", sec % 60);
    }

    /** 输入框回显：5:30,5:00,… */
    public static String paceEdit(Context c) {
        int[] p = pace(c);
        if (p == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            if (i > 0) sb.append(',');
            sb.append(fmtPace(p[i]));
        }
        return sb.toString();
    }

    public static int[] pace(Context c) {
        if (c == null) return null;
        return parsePaceSec(sp(c).getString(K_PACE, ""));
    }

    public static boolean hasPace(Context c) {
        return pace(c) != null;
    }
}
