package com.hanxing.mifit;

import android.content.Context;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 健康历史按需检索：按问题里的时间窗和指标，从小米云分段拉取并在端侧按日/周/月聚合。
 *
 * 与只含“当天快照”的 {@link LocalData} 互补。所有数值来自云端原始记录，模型只组织语言。
 * 高频分钟级接口受分页（约 1500 条/次）限制，心率/血氧/压力/步数/站立按天分段且只回溯近期；
 * 睡眠、训练负荷、体重、最大摄氧量等低频指标支持更长周期。未登录或拉取失败时如实说明。
 */
public final class HealthHistory {

    private HealthHistory() {}

    private static final String HINT =
            "睡眠|睡了|睡得|深睡|浅睡|快速眼动|REM|入睡|起床|心率|心跳|静息|血氧|压力|"
          + "步数|走了多少|步行|活动量|站立|体重|体脂|脂肪|BMI|肌肉|代谢|减肥|减重|瘦身|"
          + "训练负荷|负荷|摄氧|VO2|活力|HRV|血氧饱和";
    /** 明显是在问某一场运动的逐点数据时，不触发健康历史拉取。 */
    private static final String SPORT_GUARD =
            "每公里|公里配速|分段|第.*公里|逐秒|逐点|曲线|间歇|冲刺|后程|触地|步幅|垂直振幅";

    private static final long DAY = 86400L;
    private static final long HIGH_FREQ_MAX_DAYS = 14;
    private static final long SLEEP_MAX_DAYS = 400;
    private static final long LOAD_MAX_DAYS = 120;
    private static final long LOW_FREQ_MAX_DAYS = 730;

    private static final SimpleDateFormat DF_MD = new SimpleDateFormat("MM-dd", Locale.CHINA);
    private static final SimpleDateFormat DF_YMD = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);

    public static String augment(Context c, String q) {
        if (c == null || q == null) return null;
        if (!find(q, HINT)) return null;
        if (find(q, SPORT_GUARD)) return null;

        long now = System.currentTimeMillis() / 1000L;
        long[] win = RunQuery.parseRange(q, now);
        long from = win != null ? win[0] : now - 7 * DAY;
        long to = win != null ? win[1] : now + 1;
        long reqDays = Math.max(1, (to - from) / DAY);

        boolean wantSleep = find(q, "睡|深睡|浅睡|rem|入睡|起床|hrv");
        boolean wantHr = find(q, "心率|心跳|静息");
        boolean wantSpo2 = find(q, "血氧");
        boolean wantStress = find(q, "压力");
        boolean wantStep = find(q, "步数|走了多少|步行|站立|活动量");
        boolean wantStand = find(q, "站立");
        boolean wantWeight = find(q, "体重|体脂|脂肪|bmi|肌肉|代谢|减肥|减重|瘦身");
        boolean wantLoad = find(q, "负荷|训练量|过度训练|trimp");
        boolean wantVo2 = find(q, "摄氧|vo2");
        boolean anySpecific = wantSleep || wantHr || wantSpo2 || wantStress || wantStep
                || wantStand || wantWeight || wantLoad || wantVo2;
        // 泛健康问题：给最有代表性的几项，避免一次拉全部高频序列。
        boolean broad = !anySpecific;
        if (broad) {
            wantSleep = true;
            wantHr = true;
            wantStep = true;
            wantWeight = true;
            wantLoad = true;
        }

        Cloud cl = CloudStore.load(c);
        if (cl == null || !cl.logged()) {
            return "\n【健康历史】需要小米账号登录态才能读取云端健康历史；当前未登录或登录已失效，"
                    + "只能依据已同步到本机的当天快照回答，并提示用户到「我的」重新登录。";
        }
        CloudDb db = new CloudDb(cl);

        StringBuilder sb = new StringBuilder(2048);
        sb.append("\n【健康历史 · 端侧按时间窗聚合】")
          .append(DF_YMD.format(new Date(from * 1000L))).append(" 至 ")
          .append(DF_YMD.format(new Date((to - 1) * 1000L))).append('\n');

        boolean anyData = false;
        List<String> notes = new ArrayList<>();

        if (wantSleep) {
            long f = clampFrom(now, from, SLEEP_MAX_DAYS);
            try {
                TreeMap<Long, SleepDay> sleep = pullSleep(db, f, to);
                if (!sleep.isEmpty()) {
                    anyData = true;
                    appendSleep(sb, sleep, reqDays);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("睡眠读取失败");
            }
        }

        if (wantHr) {
            long f = clampFrom(now, from, HIGH_FREQ_MAX_DAYS);
            if (f > from) notes.add("分钟级心率仅回溯最近 " + HIGH_FREQ_MAX_DAYS + " 天");
            try {
                HrResult hr = pullHr(db, f, to);
                if (!hr.hr.isEmpty()) {
                    anyData = true;
                    appendAgg(sb, "心率", "bpm", hr.hr, reqDays, false);
                }
                if (!hr.rhr.isEmpty()) {
                    anyData = true;
                    appendAgg(sb, "静息心率", "bpm", hr.rhr, reqDays, false);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("心率读取失败");
            }
        }

        if (wantSpo2) {
            long f = clampFrom(now, from, HIGH_FREQ_MAX_DAYS);
            if (f > from) notes.add("血氧仅回溯最近 " + HIGH_FREQ_MAX_DAYS + " 天");
            try {
                TreeMap<Long, DayAgg> ox = pullSimple(db, "spo2", f, to, 3, "spo2");
                if (!ox.isEmpty()) {
                    anyData = true;
                    appendAgg(sb, "血氧", "%", ox, reqDays, false);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("血氧读取失败");
            }
        }

        if (wantStress) {
            long f = clampFrom(now, from, HIGH_FREQ_MAX_DAYS);
            if (f > from) notes.add("压力仅回溯最近 " + HIGH_FREQ_MAX_DAYS + " 天");
            try {
                TreeMap<Long, DayAgg> st = pullSimple(db, "stress", f, to, 3, "stress");
                if (!st.isEmpty()) {
                    anyData = true;
                    appendAgg(sb, "压力", "", st, reqDays, false);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("压力读取失败");
            }
        }

        if (wantStep) {
            long f = clampFrom(now, from, HIGH_FREQ_MAX_DAYS);
            if (f > from) notes.add("步数分钟明细仅回溯最近 " + HIGH_FREQ_MAX_DAYS + " 天");
            try {
                TreeMap<Long, StepDay> steps = pullSteps(db, f, to);
                if (!steps.isEmpty()) {
                    anyData = true;
                    appendSteps(sb, steps, reqDays);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("步数读取失败");
            }
        }

        if (wantStand) {
            long f = clampFrom(now, from, HIGH_FREQ_MAX_DAYS);
            try {
                TreeMap<Long, DayAgg> stand = pullStand(db, f, to);
                if (!stand.isEmpty()) {
                    anyData = true;
                    appendAgg(sb, "站立小时", "h", stand, reqDays, true);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("站立读取失败");
            }
        }

        if (wantLoad) {
            long f = clampFrom(now, from, LOAD_MAX_DAYS);
            if (f > from) notes.add("训练负荷仅回溯最近 " + LOAD_MAX_DAYS + " 天");
            try {
                TreeMap<Long, DayAgg> load = pullLoad(db, f, to);
                if (!load.isEmpty()) {
                    anyData = true;
                    appendAgg(sb, "训练负荷", "", load, reqDays, true);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("训练负荷读取失败");
            }
        }

        if (wantWeight) {
            long f = clampFrom(now, from, LOW_FREQ_MAX_DAYS);
            try {
                List<Map<String, Object>> rows = db.weightRows(f, to);
                List<double[]> pts = new ArrayList<>();
                for (Map<String, Object> r : rows) {
                    Object w = r.get("weight"), t = r.get("time");
                    if (w instanceof Number && t instanceof Number) {
                        double kg = ((Number) w).doubleValue();
                        long ts = norm(((Number) t).longValue());
                        if (kg > 20 && kg < 400 && ts >= f && ts <= to) pts.add(new double[]{ts, kg});
                    }
                }
                if (!pts.isEmpty()) {
                    anyData = true;
                    appendWeight(sb, pts, reqDays);
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("体重读取失败");
            }
        }

        if (wantVo2) {
            long f = clampFrom(now, from, LOW_FREQ_MAX_DAYS);
            try {
                TreeMap<Long, DayAgg> vo2 = pullSimple(db, "vo2_max", f, to, 180, "vo2_max");
                if (!vo2.isEmpty()) {
                    anyData = true;
                    sb.append("最大摄氧量（取各时间点最高）：");
                    int shown = 0;
                    for (Map.Entry<Long, DayAgg> e : vo2.entrySet()) {
                        if (shown++ >= 30) break;
                        sb.append(DF_MD.format(new Date(e.getKey() * 1000L))).append(' ')
                          .append(Math.round(e.getValue().max)).append("；");
                    }
                    sb.append('\n');
                }
            } catch (Cloud.AuthException ae) {
                return authBlock();
            } catch (Exception e) {
                notes.add("摄氧量读取失败");
            }
        }

        if (!anyData) {
            sb.append("该时间段云端没有返回对应健康记录（可能超出云端保留期，或该指标未同步）。")
              .append("不要编造数值，直接说明缺少历史记录。\n");
        }
        if (!notes.isEmpty()) sb.append("注：").append(join(notes)).append("。\n");
        return sb.toString();
    }

    private static String authBlock() {
        return "\n【健康历史】小米登录已失效，无法读取云端健康历史；提示用户到「我的」重新登录，"
                + "不要编造历史数值。";
    }

    // =====================================================================
    // 拉取
    // =====================================================================

    private static TreeMap<Long, DayAgg> pullSimple(CloudDb db, String key, long from, long to,
                                                    int chunkDays, String field) throws Exception {
        TreeMap<Long, DayAgg> out = new TreeMap<>();
        for (long s = from; s < to; s += chunkDays * DAY) {
            long e = Math.min(to, s + chunkDays * DAY);
            List<Map<String, Object>> rows = db.raw(key, s, e);
            for (Map<String, Object> row : rows) {
                JSONObject o = obj(row);
                if (o == null) continue;
                long ts = norm(o.optLong("time", rowTime(row)));
                double v = o.optDouble(field, 0);
                if (v <= 0 || ts < from || ts > to) continue;
                add(out, day(ts), v);
            }
            sleep(80);
        }
        return out;
    }

    private static HrResult pullHr(CloudDb db, long from, long to) throws Exception {
        TreeMap<Long, DayAgg> hr = new TreeMap<>();
        TreeMap<Long, DayAgg> rhr = new TreeMap<>();
        for (long s = from; s < to; s += DAY) {
            long e = Math.min(to, s + DAY);
            List<Map<String, Object>> rows = db.raw("heart_rate", s, e);
            for (Map<String, Object> row : rows) {
                JSONObject o = obj(row);
                if (o == null) continue;
                String k = row.get("key") instanceof String ? (String) row.get("key") : "";
                long ts = "resting_heart_rate".equals(k)
                        ? norm(o.optLong("date_time", o.optLong("time", rowTime(row))))
                        : norm(o.optLong("time", rowTime(row)));
                if (ts < from || ts > to) continue;
                int bpm = o.optInt("bpm", 0);
                if (bpm < 30 || bpm > 230) continue;
                if ("resting_heart_rate".equals(k)) add(rhr, day(ts), bpm);
                else add(hr, day(ts), bpm);
            }
            sleep(80);
        }
        return new HrResult(hr, rhr);
    }

    private static TreeMap<Long, StepDay> pullSteps(CloudDb db, long from, long to) throws Exception {
        TreeMap<Long, StepDay> out = new TreeMap<>();
        for (long s = from; s < to; s += DAY) {
            long e = Math.min(to, s + DAY);
            List<Map<String, Object>> rows = db.raw("steps", s, e);
            // 同一分钟可能多条来源，取步数最大者，避免重复累加。
            TreeMap<Long, int[]> perMin = new TreeMap<>();
            for (Map<String, Object> row : rows) {
                JSONObject o = obj(row);
                if (o == null) continue;
                long ts = norm(o.optLong("time", rowTime(row)));
                if (ts < from || ts > to) continue;
                int st = (int) o.optDouble("steps", 0);
                int dm = (int) o.optDouble("distance", 0);
                int cl = (int) o.optDouble("calories", 0);
                int[] cur = perMin.get(ts);
                if (cur == null || st > cur[0]) perMin.put(ts, new int[]{st, dm, cl});
            }
            StepDay sd = new StepDay();
            for (int[] p : perMin.values()) {
                sd.steps += p[0];
                sd.dist += p[1];
                sd.cal += p[2];
            }
            if (sd.steps > 0) out.put(day(s), sd);
            sleep(80);
        }
        return out;
    }

    private static TreeMap<Long, DayAgg> pullStand(CloudDb db, long from, long to) throws Exception {
        TreeMap<Long, DayAgg> out = new TreeMap<>();
        for (long s = from; s < to; s += 7 * DAY) {
            long e = Math.min(to, s + 7 * DAY);
            List<Map<String, Object>> rows = db.raw("valid_stand", s, e);
            TreeMap<Long, java.util.HashSet<Integer>> hours = new TreeMap<>();
            for (Map<String, Object> row : rows) {
                JSONObject o = obj(row);
                if (o == null) continue;
                long st = norm(o.optLong("start_time", rowTime(row)));
                if (st < from || st > to) continue;
                long dk = day(st);
                java.util.HashSet<Integer> set = hours.get(dk);
                if (set == null) { set = new java.util.HashSet<>(); hours.put(dk, set); }
                Calendar c = Calendar.getInstance(Locale.CHINA);
                c.setTimeInMillis((st + 8 * 3600L) * 1000L);
                set.add(c.get(Calendar.HOUR_OF_DAY));
            }
            for (Map.Entry<Long, java.util.HashSet<Integer>> en : hours.entrySet()) {
                DayAgg d = new DayAgg();
                d.add(en.getValue().size());
                out.put(en.getKey(), d);
            }
            sleep(80);
        }
        return out;
    }

    private static TreeMap<Long, DayAgg> pullLoad(CloudDb db, long from, long to) throws Exception {
        TreeMap<Long, DayAgg> out = new TreeMap<>();
        for (long s = from; s < to; s += 31 * DAY) {
            long e = Math.min(to, s + 31 * DAY);
            List<Map<String, Object>> rows = db.raw("training_load", s, e);
            for (Map<String, Object> row : rows) {
                JSONObject o = obj(row);
                if (o == null) continue;
                long ts = norm(o.optLong("date_time", rowTime(row)));
                double v = o.optDouble("current_day_train_load", -1);
                if (v < 0 || ts < from || ts > to) continue;
                long dk = day(ts);
                DayAgg d = out.get(dk);
                if (d == null) { d = new DayAgg(); out.put(dk, d); }
                // 一天可能多条结算，取最大日负荷。
                if (d.n == 0 || v > d.max) { d.max = v; d.sum = v; d.n = 1; }
            }
            sleep(80);
        }
        return out;
    }

    private static TreeMap<Long, SleepDay> pullSleep(CloudDb db, long from, long to) throws Exception {
        TreeMap<Long, SleepDay> out = new TreeMap<>();
        for (long s = from; s < to; s += 31 * DAY) {
            long e = Math.min(to, s + 31 * DAY);
            List<Map<String, Object>> rows = db.raw("sleep", s, e);
            for (Map<String, Object> row : rows) {
                JSONObject o = obj(row);
                if (o == null) continue;
                int deep = o.optInt("sleep_deep_duration", 0);
                int light = o.optInt("sleep_light_duration", 0);
                if (deep == 0 && light == 0) continue;
                long wake = norm(o.optLong("wake_up_time", o.optLong("time", rowTime(row))));
                if (wake < from || wake > to) continue;
                long dk = day(wake);
                SleepDay sd = new SleepDay();
                sd.total = o.optInt("duration", 0);
                sd.deep = deep;
                sd.light = light;
                sd.rem = Math.max(0, o.optInt("sleep_rem_duration", 0));
                sd.awake = o.optInt("sleep_awake_duration", 0);
                sd.eff = o.optInt("sleep_efficiency", 0);
                sd.hr = o.optInt("avg_hr", 0);
                sd.hrv = o.optInt("avg_hrv", 0);
                sd.spo2 = o.optInt("avg_spo2", 0);
                SleepDay old = out.get(dk);
                // 同一天可能有多段（午睡/夜间），保留时长最长的主睡眠。
                if (old == null || sd.total > old.total) out.put(dk, sd);
            }
            sleep(80);
        }
        return out;
    }

    // =====================================================================
    // 输出
    // =====================================================================

    private static void appendSleep(StringBuilder sb, TreeMap<Long, SleepDay> map, long reqDays) {
        sb.append("睡眠（按醒来日期，时长分钟）：");
        if (reqDays <= 14) {
            sb.append('\n');
            for (Map.Entry<Long, SleepDay> e : map.entrySet()) {
                SleepDay s = e.getValue();
                sb.append(DF_MD.format(new Date(e.getKey() * 1000L))).append(' ')
                  .append(durMin(s.total))
                  .append(" 深").append(s.deep).append("m 浅").append(s.light).append("m");
                if (s.rem > 0) sb.append(" REM").append(s.rem).append("m");
                if (s.eff > 0) sb.append(" 效率").append(s.eff).append('%');
                if (s.hr > 0) sb.append(" 睡眠心率").append(s.hr);
                if (s.hrv > 0) sb.append(" HRV").append(s.hrv);
                if (s.spo2 > 0) sb.append(" 血氧").append(s.spo2).append('%');
                sb.append('\n');
            }
        } else {
            // 长周期：按周/月平均
            TreeMap<Long, double[]> bk = bucketSleep(map, reqDays);
            for (Map.Entry<Long, double[]> e : bk.entrySet()) {
                double[] a = e.getValue(); // total,deep,light,rem,eff,hr,hrv,n
                int n = (int) a[7];
                sb.append('\n').append(bucketLabel(e.getKey(), reqDays)).append(' ')
                  .append(durMin(Math.round(a[0] / n)))
                  .append(" 深").append(Math.round(a[1] / n)).append("m")
                  .append(" 浅").append(Math.round(a[2] / n)).append("m");
                if (a[3] > 0) sb.append(" REM").append(Math.round(a[3] / n)).append("m");
                if (a[4] > 0) sb.append(" 效率").append(Math.round(a[4] / n)).append('%');
                if (a[5] > 0) sb.append(" 心率").append(Math.round(a[5] / n));
                if (a[6] > 0) sb.append(" HRV").append(Math.round(a[6] / n));
                sb.append("（").append(n).append("晚）");
            }
            sb.append('\n');
        }
    }

    private static TreeMap<Long, double[]> bucketSleep(TreeMap<Long, SleepDay> map, long reqDays) {
        boolean month = reqDays > 90;
        TreeMap<Long, double[]> out = new TreeMap<>();
        for (Map.Entry<Long, SleepDay> e : map.entrySet()) {
            long bk = bucketKey(e.getKey(), month);
            SleepDay s = e.getValue();
            double[] a = out.get(bk);
            if (a == null) { a = new double[8]; out.put(bk, a); }
            a[0] += s.total; a[1] += s.deep; a[2] += s.light; a[3] += s.rem;
            a[4] += s.eff; a[5] += s.hr; a[6] += s.hrv; a[7] += 1;
        }
        return out;
    }

    private static void appendSteps(StringBuilder sb, TreeMap<Long, StepDay> map, long reqDays) {
        long sum = 0, dist = 0, cal = 0;
        for (StepDay s : map.values()) { sum += s.steps; dist += s.dist; cal += s.cal; }
        int n = map.size();
        sb.append("步数：共 ").append(sum).append(" 步，有记录 ").append(n).append(" 天，日均 ")
          .append(n > 0 ? Math.round(sum / (double) n) : 0);
        if (dist > 0) sb.append("，距离约 ").append(r1(dist / 1000.0)).append("km");
        if (cal > 0) sb.append("，消耗 ").append(Math.round(cal)).append("kcal");
        sb.append('\n');
        if (reqDays <= 14) {
            sb.append("每日：");
            for (Map.Entry<Long, StepDay> e : map.entrySet()) {
                sb.append(DF_MD.format(new Date(e.getKey() * 1000L))).append(' ')
                  .append(e.getValue().steps).append("；");
            }
            sb.append('\n');
        } else {
            TreeMap<Long, DayAgg> agg = new TreeMap<>();
            for (Map.Entry<Long, StepDay> e : map.entrySet()) {
                DayAgg d = new DayAgg();
                d.add(e.getValue().steps);
                agg.put(e.getKey(), d);
            }
            appendBuckets(sb, "日均步数", "", agg, reqDays, false);
        }
    }

    private static void appendWeight(StringBuilder sb, List<double[]> pts, long reqDays) {
        double first = pts.get(0)[1], last = pts.get(pts.size() - 1)[1];
        sb.append("体重：最新 ").append(r1(last)).append("kg（")
          .append(DF_MD.format(new Date((long) (pts.get(pts.size() - 1)[0] * 1000L)))).append("），区间 ")
          .append(r1(minW(pts))).append("~").append(r1(maxW(pts))).append("kg，变化 ")
          .append(r1(last - first)).append("kg");
        if (pts.size() <= 30) {
            sb.append('\n');
            for (double[] p : pts) {
                sb.append(DF_MD.format(new Date((long) (p[0] * 1000L)))).append(' ')
                  .append(r1(p[1])).append("kg；");
            }
        } else {
            // 按月均
            TreeMap<Long, DayAgg> monthly = new TreeMap<>();
            for (double[] p : pts) add(monthly, monthKey((long) p[0]), p[1]);
            sb.append('\n');
            for (Map.Entry<Long, DayAgg> e : monthly.entrySet()) {
                sb.append(DF_YMD.format(new Date(e.getKey() * 1000L))).append(' ')
                  .append(r1(e.getValue().avg())).append("kg；");
            }
        }
        sb.append('\n');
    }

    private static void appendAgg(StringBuilder sb, String title, String unit,
                                 TreeMap<Long, DayAgg> map, long reqDays, boolean sumKind) {
        double all = 0, mn = Double.MAX_VALUE, mx = 0;
        int n = 0;
        for (DayAgg d : map.values()) {
            double v = sumKind ? d.sum : d.avg();
            all += v;
            n++;
            mn = Math.min(mn, d.min);
            mx = Math.max(mx, d.max);
        }
        if (n == 0) return;
        sb.append(title).append("：").append(sumKind ? "日均" : "区间均值").append(' ')
          .append(Math.round(all / n)).append(unit);
        if (!sumKind) sb.append("，范围 ").append(Math.round(mn)).append('~').append(Math.round(mx)).append(unit);
        sb.append('\n');
        if (reqDays <= 14) {
            sb.append("每日：");
            for (Map.Entry<Long, DayAgg> e : map.entrySet()) {
                DayAgg d = e.getValue();
                sb.append(DF_MD.format(new Date(e.getKey() * 1000L))).append(' ')
                  .append(Math.round(sumKind ? d.sum : d.avg())).append(unit).append("；");
            }
            sb.append('\n');
        } else {
            appendBuckets(sb, title + (sumKind ? "日均" : "周/月均"), unit, map, reqDays, sumKind);
        }
    }

    private static void appendBuckets(StringBuilder sb, String title, String unit,
                                     TreeMap<Long, DayAgg> daily, long reqDays, boolean sumKind) {
        boolean month = reqDays > 90;
        TreeMap<Long, double[]> bk = new TreeMap<>();
        for (Map.Entry<Long, DayAgg> e : daily.entrySet()) {
            long key = bucketKey(e.getKey(), month);
            double v = sumKind ? e.getValue().sum : e.getValue().avg();
            double[] a = bk.get(key);
            if (a == null) { a = new double[2]; bk.put(key, a); }
            a[0] += v;
            a[1] += 1;
        }
        sb.append(title).append("：");
        for (Map.Entry<Long, double[]> e : bk.entrySet()) {
            sb.append('\n').append(bucketLabel(e.getKey(), reqDays)).append(' ')
              .append(Math.round(e.getValue()[0] / e.getValue()[1])).append(unit);
        }
        sb.append('\n');
    }

    // =====================================================================
    // 工具
    // =====================================================================

    private static long clampFrom(long now, long requestedFrom, long maxDays) {
        long floor = now - maxDays * DAY;
        return Math.max(requestedFrom, floor);
    }

    private static long day(long tsSec) {
        return (tsSec + 8 * 3600L) / DAY * DAY - 8 * 3600L;
    }

    private static long monthKey(long tsSec) {
        Calendar c = Calendar.getInstance(Locale.CHINA);
        c.setTimeInMillis(tsSec * 1000L);
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis() / 1000L;
    }

    private static long bucketKey(long daySec, boolean month) {
        if (month) return monthKey(daySec);
        Calendar c = Calendar.getInstance(Locale.CHINA);
        c.setTimeInMillis(daySec * 1000L);
        int dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        c.add(Calendar.DAY_OF_MONTH, -dow);
        return c.getTimeInMillis() / 1000L;
    }

    private static String bucketLabel(long key, long reqDays) {
        if (reqDays > 90) return DF_YMD.format(new Date(key * 1000L)).substring(0, 7);
        return DF_MD.format(new Date(key * 1000L)) + "周";
    }

    private static void add(TreeMap<Long, DayAgg> map, long day, double v) {
        DayAgg d = map.get(day);
        if (d == null) { d = new DayAgg(); map.put(day, d); }
        d.add(v);
    }

    private static JSONObject obj(Map<String, Object> row) {
        Object v = row.get("value");
        if (!(v instanceof String)) return null;
        try {
            return new JSONObject((String) v);
        } catch (Exception e) {
            return null;
        }
    }

    private static long rowTime(Map<String, Object> row) {
        Object t = row.get("time");
        return t instanceof Number ? norm(((Number) t).longValue()) : 0;
    }

    /** 兼容毫秒/秒。 */
    private static long norm(long ts) {
        return ts > 100_000_000_000L ? ts / 1000L : ts;
    }

    private static double minW(List<double[]> p) {
        double m = Double.MAX_VALUE;
        for (double[] x : p) m = Math.min(m, x[1]);
        return m;
    }

    private static double maxW(List<double[]> p) {
        double m = 0;
        for (double[] x : p) m = Math.max(m, x[1]);
        return m;
    }

    private static String durMin(long min) {
        if (min <= 0) return "0m";
        return (min / 60) + "h" + (min % 60) + "m";
    }

    private static String r1(double v) {
        return String.format(Locale.CHINA, "%.1f", v);
    }

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(l.get(i));
        }
        return sb.toString();
    }

    private static boolean find(String q, String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(q).find();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class DayAgg {
        double sum, min = Double.MAX_VALUE, max;
        int n;

        void add(double v) {
            sum += v;
            n++;
            min = Math.min(min, v);
            max = Math.max(max, v);
        }

        double avg() {
            return n > 0 ? sum / n : 0;
        }
    }

    private static final class HrResult {
        final TreeMap<Long, DayAgg> hr;
        final TreeMap<Long, DayAgg> rhr;

        HrResult(TreeMap<Long, DayAgg> hr, TreeMap<Long, DayAgg> rhr) {
            this.hr = hr;
            this.rhr = rhr;
        }
    }

    private static final class StepDay {
        int steps, dist, cal;
    }

    private static final class SleepDay {
        int total, deep, light, rem, awake, eff, hr, hrv, spo2;
    }
}
