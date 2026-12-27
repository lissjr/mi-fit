package com.hanxing.mifit;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 按问题在本机全部运动记录上做检索：时间窗、运动类型、指定场次（最近/第 N 次/最远/最快）、
 * 分桶聚合与明细。所有数字端侧计算，模型只负责组织语言，避免只拿到最近 300 场而答错历史。
 *
 * 时间均为秒级；解析不了时间或没有运动意图时返回 null，不强行注入。
 */
public final class RunQuery {

    private RunQuery() {}

    private static final Pattern P_DATE_FULL =
            Pattern.compile("(20\\d{2})\\s*[-/年.]\\s*(\\d{1,2})\\s*[-/月.]\\s*(\\d{1,2})");
    private static final Pattern P_DATE_MD =
            Pattern.compile("(?<![\\d])(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]");
    private static final Pattern P_YM =
            Pattern.compile("(20\\d{2})\\s*[-/年.]\\s*(\\d{1,2})\\s*月?");
    private static final Pattern P_RECENT_N =
            Pattern.compile("(?:最近|近|过去)\\s*(\\d+)\\s*(天|日|周|个?月|年)");
    private static final Pattern P_NTH =
            Pattern.compile("第\\s*([0-9]{1,3}|[一二三四五六七八九十]{1,3})\\s*(?:场|次|回)");
    private static final Pattern P_WEEKDAY =
            Pattern.compile("(上|这|本)?\\s*(?:周|星期)\\s*([一二三四五六日天])");

    private static final String SPORT_HINT =
            "跑|运动|训练|骑|自行车|单车|走|步行|徒步|游泳|健身|力量|有氧|公里|km|配速|"
          + "心率|消耗|热量|卡路里|爬升|步频|马拉松|间歇|有氧|有氧跑";
    private static final String SINGLE_HINT =
            "最近一次|上一次|上次|前一次|那场|这场|那一次|一次|最远|最长|最久|最快|"
          + "最高心率|最大心率|最慢|第[0-9一二三四五六七八九十]+\\s*(场|次|回)";
    // 没有明确时间词、但显然在问“近期/趋势/状态”时，本地兜底取近 8 周。
    private static final String RECENT_HINT =
            "最近|近来|近期|趋势|变化|变快|变慢|提高|提升|下降|减少|增加|跑量|状态|怎么样|如何";
    // 开放分析/建议类不做报表直答，交给模型（但仍给它兜底窗口数据）。
    private static final String ANALYSIS_HINT =
            "怎么样|如何|建议|怎么练|训练计划|疲劳|恢复|原因|为什么|状态";

    private static final SimpleDateFormat DF_DAY =
            new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
    private static final SimpleDateFormat DF_MIN =
            new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

    // =====================================================================
    // 对外
    // =====================================================================

    /** 生成注入给模型的检索文本；无明确运动检索意图时返回 null。云端默认保留完整明细。 */
    public static String augment(Context c, String q) {
        return augment(c, q, false);
    }

    /**
     * @param compact 本地小模型紧凑模式：只给汇总/分桶结论，默认不铺长明细，
     *                空时间窗时附最近一场，避免小模型抄错行或误以为完全无数据。
     */
    public static String augment(Context c, String q, boolean compact) {
        if (c == null || q == null || q.length() == 0) return null;
        if (!find(q, SPORT_HINT)) return null;

        List<Run> runs = LocalData.runs(c);
        if (runs.isEmpty()) return null;

        long now = System.currentTimeMillis() / 1000L;
        int type = parseType(q);
        long[] win = parseRange(q, now);
        Run single = pick(runs, q, win, type);

        StringBuilder sb = new StringBuilder(2048);
        if (single != null) {
            appendSingle(c, sb, single);
            return sb.toString();
        }

        long[] effWin = win;
        if (effWin == null && compact) effWin = fallbackWindow(q, now);
        if (effWin != null) {
            appendWindow(sb, runs, q, effWin[0], effWin[1], type, compact, false);
            return sb.toString();
        }
        return null;
    }

    /** 裸“最近/趋势/状态”等无明确范围问法的本地兜底窗口（近 8 周）；不影响云端默认行为。 */
    private static long[] fallbackWindow(String q, long now) {
        if (q != null && find(q, RECENT_HINT)) {
            return new long[]{now - 56L * 86400L, now + 1};
        }
        return null;
    }

    /**
     * 确定性时间窗统计的“可直接展示”答案：能明确解析出时间范围、且不是单场指代时，
     * 端侧已全量聚合，直接返回面向用户的中文结论（不经过小模型，避免选错数字/抄明细）。
     * 解析不出明确范围或属于单场/逐点问题时返回 null，交回模型检索流程。
     */
    public static String directWindowAnswer(Context c, String q) {
        if (c == null || q == null || q.length() == 0) return null;
        if (!find(q, SPORT_HINT)) return null;

        List<Run> runs = LocalData.runs(c);
        if (runs.isEmpty()) return null;

        long now = System.currentTimeMillis() / 1000L;
        int type = parseType(q);
        long[] parsed = parseRange(q, now);
        // “最近一次/最快那场/第 N 场”等是单场问题，交给单场检索与模型。
        if (pick(runs, q, parsed, type) != null) return null;

        long[] win = parsed;
        if (win == null) {
            // 开放分析/建议类交给模型（模型侧 compact 检索仍会拿到兜底数据），不做报表直答。
            if (find(q, ANALYSIS_HINT)) return null;
            win = fallbackWindow(q, now);
        }
        if (win == null) return null;

        StringBuilder sb = new StringBuilder(1024);
        appendWindow(sb, runs, q, win[0], win[1], type, true, true);
        String ans = sb.toString().trim();
        return ans.length() == 0 ? null : ans;
    }

    /**
     * 精确选一场（供逐点详情使用）。优先日期/时间窗 + 类型 + 序号/极值；
     * 没有明确单场指代时返回 null，由调用方回退到“最近有缓存的一场”。
     */
    public static Run pick(List<Run> runs, String q) {
        if (runs == null || runs.isEmpty() || q == null) return null;
        long now = System.currentTimeMillis() / 1000L;
        return pick(runs, q, parseRange(q, now), parseType(q));
    }

    private static Run pick(List<Run> runs, String q, long[] win, int type) {
        if (!find(q, SINGLE_HINT)) return null;

        List<Run> cand = new ArrayList<>();
        for (Run r : runs) { // runs 已按开始时间倒序
            if (type >= 0 && catOf(r) != type) continue;
            if (win != null && (r.start < win[0] || r.start >= win[1])) continue;
            cand.add(r);
        }
        if (cand.isEmpty()) return null;

        // 第 N 场/次：按时间倒序（最近为第 1 次）
        Matcher mn = P_NTH.matcher(q);
        if (mn.find()) {
            int n = parseCount(mn.group(1));
            if (n >= 1 && n <= cand.size()) return cand.get(n - 1);
            return null;
        }

        if (q.contains("最远") || q.contains("距离最长") || q.contains("最长距离")) {
            return extreme(cand, true, "dist", true);
        }
        if (q.contains("最久") || q.contains("时间最长") || q.contains("时长最长")) {
            return extreme(cand, true, "timer", true);
        }
        if (q.contains("最快") || q.contains("配速最高") || q.contains("速度最快")) {
            return extreme(cand, true, "pace", false); // 配速秒数越小越快
        }
        if (q.contains("最慢")) {
            return extreme(cand, true, "pace", true);
        }
        if (q.contains("最高心率") || q.contains("最大心率")) {
            return extreme(cand, true, "hr", true);
        }
        // 默认：时间最近的一场（指定日期时即当天最近一场）
        return cand.get(0);
    }

    // =====================================================================
    // 单场
    // =====================================================================

    private static void appendSingle(Context c, StringBuilder sb, Run r) {
        sb.append("\n【指定场次 · 端侧检索】")
          .append(DF_MIN.format(new Date(r.start * 1000L)))
          .append(' ').append(r.label());
        if (r.dist > 0) sb.append(' ').append(Math.round(r.dist)).append('m');
        if (r.timer > 0) sb.append(' ').append(dur(r.timer));
        sb.append('\n');
        if (r.pace > 0) sb.append("平均配速 ").append(pace(Math.round(r.pace))).append("/km；");
        if (r.avgHr > 0) sb.append("平均心率 ").append(Math.round(r.avgHr)).append("bpm；");
        if (r.maxHr > 0) sb.append("最大心率 ").append(Math.round(r.maxHr)).append("bpm；");
        if (r.avgCad > 0) sb.append("平均步频 ").append(Math.round(r.avgCad)).append("；");
        if (r.ascent > 1) sb.append("累计爬升 ").append(Math.round(r.ascent)).append("m；");
        if (r.cal > 0) sb.append("消耗 ").append(Math.round(r.cal)).append("kcal；");
        if (r.steps > 0) sb.append("步数 ").append(Math.round(r.steps)).append("；");
        sb.append('\n');

        String key = TrkCache.activityKey(r);
        boolean hasRec = TrkCache.has(c, key, Fds.RECORD);
        boolean hasGps = TrkCache.has(c, key, Fds.GPS);
        sb.append("逐点缓存：").append(hasRec || hasGps ? "有" : "无");
        if (hasRec) sb.append("（记录");
        if (hasRec && hasGps) sb.append("+GPS");
        if (hasRec || hasGps) sb.append("）");
        sb.append("。");
        if (!hasRec && !hasGps) {
            sb.append("该场尚未缓存逐秒数据，不要编造每公里/心率曲线；可提示用户打开一次该场详情触发下载。");
        } else {
            sb.append("若用户问分段/逐秒，以下方【单场逐点】为准。");
        }
        sb.append('\n');
    }

    // =====================================================================
    // 时间窗聚合
    // =====================================================================

    private static void appendWindow(StringBuilder sb, List<Run> runs, String q,
                                     long from, long to, int type, boolean compact,
                                     boolean userFacing) {
        List<Run> in = new ArrayList<>();
        double km = 0, sec = 0, cal = 0, ascent = 0, hrSum = 0;
        int hrN = 0, paceN = 0;
        double paceSum = 0;
        for (Run r : runs) {
            if (r.start < from || r.start >= to) continue;
            if (type >= 0 && catOf(r) != type) continue;
            in.add(r);
            km += r.dist / 1000.0;
            sec += r.timer;
            cal += r.cal;
            ascent += r.ascent;
            if (r.avgHr > 0) { hrSum += r.avgHr; hrN++; }
            if (catOf(r) == 0 && r.dist > 1000 && r.timer > 0) {
                paceSum += r.timer / (r.dist / 1000.0);
                paceN++;
            }
        }
        String typeName = type < 0 ? "全部运动" : new String[]{"跑步", "骑行", "步行", "其他"}[type];
        sb.append('\n');
        if (userFacing) sb.append("统计区间 ");
        else sb.append("【时间窗统计 · 端侧全量计算】");
        sb.append(DF_DAY.format(new Date(from * 1000L))).append(" 至 ")
          .append(DF_DAY.format(new Date((to - 1) * 1000L)))
          .append("（").append(typeName).append("）\n");
        if (in.isEmpty()) {
            sb.append("该时间段没有符合条件的运动记录。\n");
            if (compact) {
                Run last = null;
                for (Run r : runs) { // runs 已按开始时间倒序
                    if (type < 0 || catOf(r) == type) { last = r; break; }
                }
                if (last != null) {
                    sb.append("最近一场是 ")
                      .append(DF_MIN.format(new Date(last.start * 1000L))).append(' ')
                      .append(shortType(last)).append(' ');
                    if (last.dist > 0) sb.append(r1(last.dist / 1000.0)).append("km ");
                    if (last.timer > 0) sb.append(dur(last.timer));
                    sb.append(userFacing ? "。\n" : "，可据此说明最近一次运动。\n");
                }
            }
            return;
        }
        sb.append("共 ").append(in.size()).append(" 场，总距离 ").append(r1(km)).append(" km，")
          .append("总时长 ").append(dur((long) sec)).append("，");
        if (paceN > 0) sb.append("跑步平均配速 ").append(pace(Math.round(paceSum / paceN))).append("/km，");
        if (hrN > 0) sb.append("平均心率 ").append(Math.round(hrSum / hrN)).append("bpm，");
        if (cal > 0) sb.append("总消耗 ").append(Math.round(cal)).append("kcal，");
        if (ascent > 1) sb.append("总爬升 ").append(Math.round(ascent)).append("m");
        sb.append('\n');

        appendBuckets(sb, in, from, to, compact);
        appendDetails(sb, in, q, compact);
    }

    private static void appendBuckets(StringBuilder sb, List<Run> in, long from, long to,
                                      boolean compact) {
        long spanDays = Math.max(1, (to - from) / 86400L);
        final int mode; // 0 日 1 周 2 月
        if (spanDays <= 45) mode = 0;
        else if (spanDays <= 150) mode = 1;
        else mode = 2;

        TreeMap<Long, double[]> buckets = new TreeMap<>();
        Calendar cal = Calendar.getInstance();
        for (Run r : in) {
            long b;
            cal.setTimeInMillis(r.start * 1000L);
            if (mode == 2) {
                cal.set(Calendar.DAY_OF_MONTH, 1);
                trim(cal);
            } else {
                trim(cal);
                if (mode == 1) {
                    int dow = cal.get(Calendar.DAY_OF_WEEK);
                    int delta = (dow + 5) % 7; // 周一为一周起点
                    cal.add(Calendar.DAY_OF_MONTH, -delta);
                }
            }
            b = cal.getTimeInMillis() / 1000L;
            double[] a = buckets.get(b);
            if (a == null) { a = new double[5]; buckets.put(b, a); }
            a[0] += 1;
            a[1] += r.dist / 1000.0;
            a[2] += r.timer;
            if (catOf(r) == 0 && r.dist > 1000 && r.timer > 0) {
                a[3] += r.timer / (r.dist / 1000.0);
                a[4] += 1;
            }
        }
        if (buckets.size() <= 1) return; // 单桶无需趋势
        String unit = mode == 0 ? "日" : mode == 1 ? "周" : "月";
        sb.append("按").append(unit).append("（场数/距离km/时长/跑步均配）：");
        int shown = 0;
        int bucketCap = compact ? 16 : 40;
        for (Map.Entry<Long, double[]> e : buckets.entrySet()) {
            if (shown++ >= bucketCap) { sb.append(" …"); break; }
            double[] a = e.getValue();
            sb.append('\n').append(DF_DAY.format(new Date(e.getKey() * 1000L))).append(' ')
              .append((int) a[0]).append("场 ")
              .append(r1(a[1])).append("km ")
              .append(dur((long) a[2]));
            if (a[4] > 0) sb.append(' ').append(pace(Math.round(a[3] / a[4]))).append("/km");
            sb.append('；');
        }
        sb.append('\n');
    }

    private static void appendDetails(StringBuilder sb, List<Run> in, String q, boolean compact) {
        // 本地小模型默认只吃汇总/分桶结论；明确要“明细/分别列出”时才给少量逐场行。
        boolean wantList = find(q, "明细|每一次|每场|分别|列出|具体哪|记录列表|所有场|各场");
        if (compact && !wantList) return;
        // in 为时间倒序；云端最多列最近 60 场，本地最多 8 场，反转为时间正序便于阅读
        int rowCap = compact ? 8 : 60;
        int cap = Math.min(rowCap, in.size());
        List<Run> tail = new ArrayList<>(in.subList(0, cap));
        java.util.Collections.reverse(tail);
        sb.append("明细");
        if (in.size() > cap) sb.append("（仅最近 ").append(cap).append(" 场，共 ").append(in.size()).append(" 场）");
        sb.append("：\n");
        for (Run r : tail) {
            sb.append(DF_MIN.format(new Date(r.start * 1000L))).append(' ')
              .append(shortType(r)).append(' ');
            if (r.dist > 0) sb.append(r1(r.dist / 1000.0)).append("km ");
            if (r.timer > 0) sb.append(dur(r.timer)).append(' ');
            if (r.pace > 0 && catOf(r) == 0) sb.append(pace(Math.round(r.pace))).append("/km ");
            if (r.avgHr > 0) sb.append(Math.round(r.avgHr)).append("bpm");
            sb.append('\n');
        }
    }

    // =====================================================================
    // 时间解析
    // =====================================================================

    static long[] parseRange(String q, long now) {
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(now * 1000L);

        Matcher mf = P_DATE_FULL.matcher(q);
        if (mf.find()) {
            return dayRange(gmt(Integer.parseInt(mf.group(1)),
                    Integer.parseInt(mf.group(2)), Integer.parseInt(mf.group(3))));
        }
        Matcher mm = P_DATE_MD.matcher(q);
        if (mm.find()) {
            int year = base.get(Calendar.YEAR);
            int mo = Integer.parseInt(mm.group(1));
            int dy = Integer.parseInt(mm.group(2));
            long[] d = dayRange(gmt(year, mo, dy));
            if (d[0] > now + 86400L) d = dayRange(gmt(year - 1, mo, dy));
            return d;
        }
        Matcher ym = P_YM.matcher(q);
        if (ym.find() && !P_DATE_FULL.matcher(q).find()) {
            int y = Integer.parseInt(ym.group(1));
            int mo = Integer.parseInt(ym.group(2));
            Calendar c = gmt(y, mo, 1);
            long from = c.getTimeInMillis() / 1000L;
            c.add(Calendar.MONTH, 1);
            return new long[]{from, c.getTimeInMillis() / 1000L};
        }

        // 上周几 / 这周几
        Matcher wd = P_WEEKDAY.matcher(q);
        if (wd.find()) {
            int target = weekdayCn(wd.group(2)); // 周一=1..周日=7
            Calendar c = atStart(base);
            int today = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1; // 周一=1
            int delta = today - target;
            boolean last = "上".equals(wd.group(1));
            if (last) delta += 7;
            c.add(Calendar.DAY_OF_MONTH, -delta);
            long from = c.getTimeInMillis() / 1000L;
            return new long[]{from, from + 86400L};
        }

        if (q.contains("大前天")) return offsetDay(base, 3);
        if (q.contains("前天")) return offsetDay(base, 2);
        if (q.contains("昨天") || q.contains("昨晚")) return offsetDay(base, 1);
        if (q.contains("今天") || q.contains("今晚") || q.contains("今早")) return offsetDay(base, 0);

        if (q.contains("上周") || q.contains("上星期")) {
            Calendar c = atStart(base);
            int dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
            c.add(Calendar.DAY_OF_MONTH, -dow - 7);
            long from = c.getTimeInMillis() / 1000L;
            return new long[]{from, from + 7 * 86400L};
        }
        if (q.contains("本周") || q.contains("这周") || q.contains("这星期")) {
            Calendar c = atStart(base);
            int dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
            c.add(Calendar.DAY_OF_MONTH, -dow);
            return new long[]{c.getTimeInMillis() / 1000L, now + 1};
        }
        if (q.contains("上个月") || q.contains("上月")) {
            Calendar c = atStart(base);
            c.set(Calendar.DAY_OF_MONTH, 1);
            c.add(Calendar.MONTH, -1);
            long from = c.getTimeInMillis() / 1000L;
            c.add(Calendar.MONTH, 1);
            return new long[]{from, c.getTimeInMillis() / 1000L};
        }
        if (q.contains("本月") || q.contains("这个月") || q.contains("这月")) {
            Calendar c = atStart(base);
            c.set(Calendar.DAY_OF_MONTH, 1);
            return new long[]{c.getTimeInMillis() / 1000L, now + 1};
        }
        if (q.contains("去年")) {
            int y = base.get(Calendar.YEAR) - 1;
            return new long[]{gmt(y, 1, 1).getTimeInMillis() / 1000L,
                    gmt(y + 1, 1, 1).getTimeInMillis() / 1000L};
        }
        if (q.contains("前年")) {
            int y = base.get(Calendar.YEAR) - 2;
            return new long[]{gmt(y, 1, 1).getTimeInMillis() / 1000L,
                    gmt(y + 1, 1, 1).getTimeInMillis() / 1000L};
        }
        if (q.contains("今年")) {
            int y = base.get(Calendar.YEAR);
            return new long[]{gmt(y, 1, 1).getTimeInMillis() / 1000L, now + 1};
        }

        Matcher rn = P_RECENT_N.matcher(q);
        if (rn.find()) {
            int n = Integer.parseInt(rn.group(1));
            String unit = rn.group(2);
            Calendar c = atStart(base);
            if (unit.startsWith("年")) c.add(Calendar.YEAR, -n);
            else if (unit.contains("月")) c.add(Calendar.MONTH, -n);
            else if (unit.contains("周")) c.add(Calendar.DAY_OF_MONTH, -n * 7);
            else c.add(Calendar.DAY_OF_MONTH, -n);
            return new long[]{c.getTimeInMillis() / 1000L, now + 1};
        }
        if (q.contains("最近一周") || q.contains("近一周") || q.contains("过去一周")) {
            return new long[]{now - 7 * 86400L, now + 1};
        }
        if (q.contains("最近一月") || q.contains("近一月") || q.contains("最近一个月")) {
            return new long[]{now - 30L * 86400, now + 1};
        }
        return null;
    }

    private static long[] offsetDay(Calendar base, int back) {
        Calendar c = atStart(base);
        c.add(Calendar.DAY_OF_MONTH, -back);
        long from = c.getTimeInMillis() / 1000L;
        return new long[]{from, from + 86400L};
    }

    private static long[] dayRange(Calendar dayStart) {
        long from = dayStart.getTimeInMillis() / 1000L;
        return new long[]{from, from + 86400L};
    }

    private static Calendar atStart(Calendar src) {
        Calendar c = (Calendar) src.clone();
        trim(c);
        return c;
    }

    private static void trim(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
    }

    private static Calendar gmt(int y, int m, int d) {
        Calendar c = Calendar.getInstance(Locale.CHINA);
        c.clear();
        c.set(y, m - 1, d, 0, 0, 0);
        return c;
    }

    private static int weekdayCn(String s) {
        if ("一".equals(s)) return 1;
        if ("二".equals(s)) return 2;
        if ("三".equals(s)) return 3;
        if ("四".equals(s)) return 4;
        if ("五".equals(s)) return 5;
        if ("六".equals(s)) return 6;
        return 7; // 日/天
    }

    // =====================================================================
    // 类型 / 工具
    // =====================================================================

    private static int parseType(String q) {
        if (find(q, "骑|自行车|单车|cycl|bik")) return 1;
        if (find(q, "步行|走路|徒步|健走|散步|walk|hike")) return 2;
        if (find(q, "跑|马拉松|半马|全马|间歇|配速|步频|jog|run|pace")) return 0;
        if (find(q, "游泳|力量|健身|球类|瑜伽|自由训练")) return 3;
        return -1;
    }

    private static int catOf(Run r) {
        return LocalData.catIndex(r);
    }

    private static String shortType(Run r) {
        switch (catOf(r)) {
            case 0: return "跑步";
            case 1: return "骑行";
            case 2: return "步行";
            default: return r.label();
        }
    }

    private static Run extreme(List<Run> cand, boolean unused, String field, boolean max) {
        Run best = null;
        double bestV = max ? -1 : Double.MAX_VALUE;
        for (Run r : cand) {
            double v;
            switch (field) {
                case "dist": v = r.dist; break;
                case "timer": v = r.timer; break;
                case "pace": v = r.pace; break;
                case "hr": v = r.maxHr > 0 ? r.maxHr : r.avgHr; break;
                default: v = 0;
            }
            if (v <= 0) continue;
            boolean better = max ? v > bestV : v < bestV;
            if (better) { bestV = v; best = r; }
        }
        return best != null ? best : cand.get(0);
    }

    private static int parseCount(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return cnNum(s);
        }
    }

    /** 简单中文数字：一..九十九。 */
    private static int cnNum(String s) {
        if (s == null || s.length() == 0) return 0;
        if (s.contains("十")) {
            String[] p = s.split("十");
            int tens = p[0].length() == 0 ? 1 : cnDigit(p[0].charAt(0));
            int ones = p.length > 1 && p[1].length() > 0 ? cnDigit(p[1].charAt(0)) : 0;
            return tens * 10 + ones;
        }
        return cnDigit(s.charAt(0));
    }

    private static int cnDigit(char c) {
        switch (c) {
            case '一': return 1;
            case '二': return 2;
            case '两': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            default: return 0;
        }
    }

    private static boolean find(String q, String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(q).find();
    }

    private static double r1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    static String dur(long sec) {
        if (sec <= 0) return "0分";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return h + "小时" + (m > 0 ? m + "分" : "");
        if (m > 0) return m + "分" + (s > 0 ? s + "秒" : "");
        return s + "秒";
    }

    static String pace(long secPerKm) {
        if (secPerKm <= 0) return "--";
        return (secPerKm / 60) + "'" + String.format(Locale.US, "%02d", secPerKm % 60) + "\"";
    }
}
