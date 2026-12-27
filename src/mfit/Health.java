package com.hanxing.mifit;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 生理数据（心率/睡眠/血氧/压力/步数/体重/最大摄氧量/训练负荷/成绩预测） */
public class Health {
    // 今日心率
    public final List<double[]> hr = new ArrayList<double[]>();      // {ts, bpm}
    public int hrNow, hrMin, hrMax, hrAvg;
    public int rhr;                 // 近 7 天小米静息心率中位数（resting_heart_rate），0 表示没取到
    public long rhrTs;
    public int rhrSamples;
    // 云端数据的最新时间点（用来告诉用户「数据到几点」）
    public long lastTs;
    // 各指标自己的最新时间：混合模式按域选新数据，不能只看一个总时间
    public long hrTs, spo2Ts, stepTs, stressTs, standTs, vo2Ts, loadTs;
    public long abilityTs, predictionTs;
    // 血氧
    public final List<double[]> spo2 = new ArrayList<double[]>();    // {ts, %}
    public int spo2Now, spo2Min, spo2Avg;
    // 步数
    public int steps, stepDistM, stepCal;
    // 压力 / 站立
    public int stressNow, stressAvg, standHours;
    // 睡眠
    public boolean hasSleep;
    public long sleepEnd;
    public int sleepTotal, deepMin, lightMin, remMin, awakeMin, sleepEff;
    public int sleepHr, sleepHrv, sleepSpo2, sleepBreath, sleepWakeCount;
    public final List<double[]> hrvTrend = new ArrayList<double[]>();  // 近 N 晚 {醒来时刻, HRV}
    public final List<int[]> stages = new ArrayList<int[]>();          // {state, minutes}
    // 体重
    public boolean hasWeight;
    public long weightTs;
    public long fatTs;          // 最近一次带体成分的称重时间
    public double kg, bodyFat, bmiVal, muscle;
    public int bmr;
    public final List<double[]> weightTrend = new ArrayList<double[]>(); // {ts, kg}
    public final List<double[]> weightAll = new ArrayList<double[]>();   // 全量称重，供按时间取体重
    // 能力
    public int vo2max, vo2level, vo2Samples;   // vo2Samples=近30天记录条数，0 表示回退到最近一次
    public int loadWeek, loadLevel, loadToday, loadDaysWithValue;
    public final List<double[]> loadTrend = new ArrayList<double[]>();   // {dayTs, load}
    public double ability;
    public int abilityLevel;
    public int p5k, p10k, pHalf, pFull;
    public int vitality;
    public String err;

    /** 从库里读（每张表单独 try，某张表出错不影响其它） */
    public static Health load(Src db) {
        Health h = new Health();
        long now = System.currentTimeMillis() / 1000L;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        long today = c.getTimeInMillis() / 1000L;

        // ---- 心率（1 分钟一条，读尾部两天）----
        try {
            // 多取一些：分钟心率之外，每天一条的 resting_heart_rate 也要能覆盖到
            List<Map<String, Object>> rows = db.readTail("hr_record", 4000);
            long weekAgo = System.currentTimeMillis() / 1000L - 7L * 86400;
            List<Integer> rhrs = new ArrayList<Integer>();
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long colTs = 0;
                Object ct = row.get("time");
                if (ct instanceof Long) colTs = (Long) ct;
                else if (ct instanceof Integer) colTs = ((Integer) ct).longValue();

                String key = row.get("key") instanceof String ? (String) row.get("key") : "";
                if ("resting_heart_rate".equals(key)) {
                    int rb = o.optInt("bpm", 0);
                    long rts = o.optLong("date_time", o.optLong("time", colTs));
                    if (rts > 10_000_000_000L) rts /= 1000L;
                    if (rb >= 35 && rb <= 110 && rts >= weekAgo) {
                        rhrs.add(rb);
                        if (rts > h.rhrTs) h.rhrTs = rts;
                    }
                    continue;
                }

                double bpm = o.optDouble("bpm", 0);
                long ts = o.optLong("time", colTs);
                if (ts > 10_000_000_000L) ts /= 1000L;
                if (bpm > 0 && ts >= today - 3600) h.hr.add(new double[]{ts, bpm});
            }
            if (!rhrs.isEmpty()) {
                Collections.sort(rhrs);
                h.rhrSamples = rhrs.size();
                h.rhr = rhrs.get(rhrs.size() / 2);
            }
            Collections.sort(h.hr, new Comparator<double[]>() {
                public int compare(double[] a, double[] b) { return Double.compare(a[0], b[0]); }
            });
            int mn = 999, mx = 0;
            double sum = 0;
            for (double[] p : h.hr) {
                if (p[0] < today) continue;
                int v = (int) p[1];
                mn = Math.min(mn, v); mx = Math.max(mx, v); sum += v;
            }
            if (sum > 0) {
                h.hrMin = mn; h.hrMax = mx;
                h.hrAvg = (int) Math.round(sum / Math.max(1, countToday(h.hr, today)));
                h.hrNow = (int) h.hr.get(h.hr.size() - 1)[1];
                long ts = (long) h.hr.get(h.hr.size() - 1)[0];
                h.hrTs = ts;
                if (ts > h.lastTs) h.lastTs = ts;
            } else {
                h.hrMin = 0;
            }
        } catch (Exception e) { h.err = "心率 " + Say.human(e, "读不出来"); }

        // ---- 血氧 ----
        try {
            List<Map<String, Object>> rows = db.readTail("spo2_record", 700);
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                double s = o.optDouble("spo2", 0);
                long ts = o.optLong("time", 0);
                if (s > 0 && ts >= today - 3600) h.spo2.add(new double[]{ts, s});
            }
            Collections.sort(h.spo2, new Comparator<double[]>() {
                public int compare(double[] a, double[] b) { return Double.compare(a[0], b[0]); }
            });
            int mn = 999; double sum = 0; int n = 0;
            for (double[] p : h.spo2) {
                if (p[0] < today) continue;
                mn = Math.min(mn, (int) p[1]); sum += p[1]; n++;
            }
            if (n > 0) {
                h.spo2Min = mn; h.spo2Avg = (int) Math.round(sum / n);
                h.spo2Now = (int) h.spo2.get(h.spo2.size() - 1)[1];
                h.spo2Ts = (long) h.spo2.get(h.spo2.size() - 1)[0];
            } else h.spo2Min = 0;
        } catch (Exception e) { h.err = "血氧 " + Say.human(e, "读不出来"); }

        // ---- 步数 / 卡路里（同一分钟常有两条来源，取较大值，避免重复累加）----
        try {
            List<Map<String, Object>> rows = db.readTail("step_record", 1500);
            HashMap<Long, int[]> perMin = new HashMap<Long, int[]>();
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long ts = o.optLong("time", 0);
                if (ts < today) continue;
                int st = (int) o.optDouble("steps", 0);
                int dm = (int) o.optDouble("distance", 0);
                int cl = (int) o.optDouble("calories", 0);
                int[] cur = perMin.get(ts);
                if (cur == null) perMin.put(ts, new int[]{st, dm, cl});
                else if (st > cur[0]) { cur[0] = st; cur[1] = dm; cur[2] = cl; }
            }
            long maxTs = 0;
            for (java.util.Map.Entry<Long, int[]> e : perMin.entrySet()) {
                int[] p = e.getValue();
                h.steps += p[0]; h.stepDistM += p[1]; h.stepCal += p[2];
                if (e.getKey() > maxTs) maxTs = e.getKey();
            }
            h.stepTs = maxTs;
            if (maxTs > h.lastTs) h.lastTs = maxTs;
        } catch (Exception e) { h.err = "步数 " + Say.human(e, "读不出来"); }

        // ---- 压力 / 站立 ----
        try {
            List<Map<String, Object>> rows = db.readTail("stress_record", 600);
            double sum = 0; int n = 0;
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long ts = o.optLong("time", 0);
                if (ts >= today) { sum += o.optDouble("stress", 0); n++; }
                if (ts > h.stressTs) h.stressTs = ts;
            }
            if (n > 0) h.stressAvg = (int) Math.round(sum / n);
            if (!rows.isEmpty()) {
                JSONObject o = new JSONObject((String) rows.get(0).get("value"));
                h.stressNow = (int) o.optDouble("stress", 0);
                long firstTs = o.optLong("time", 0);
                if (firstTs > 0) h.stressTs = Math.max(h.stressTs, firstTs);
            }
        } catch (Exception e) { h.err = "压力 " + Say.human(e, "读不出来"); }
        try {
            List<Map<String, Object>> rows = db.readTail("stand_record", 80);
            HashSet<Integer> hours = new HashSet<Integer>();
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long st = o.optLong("start_time", 0);
                if (st >= today && st < today + 86400) {
                    hours.add((int) ((st + 8L * 3600) / 3600 % 24));
                }
                if (st > h.standTs) h.standTs = st;
            }
            h.standHours = hours.size();
        } catch (Exception e) { h.err = "站立 " + Say.human(e, "读不出来"); }

        // ---- 睡眠（最近一条出分期，近若干条出 HRV 趋势）----
        try {
            List<Map<String, Object>> rows = db.readTail("sleep_segment", 40);
            boolean got = false;
            HashSet<Long> days = new HashSet<Long>();
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                int deep = o.optInt("sleep_deep_duration", 0);
                int light = o.optInt("sleep_light_duration", 0);
                int rem = o.optInt("sleep_rem_duration", -1);
                if (deep == 0 && light == 0) continue;      // 未分级的半条记录
                int hrv = o.optInt("avg_hrv", 0);
                long wake = o.optLong("wake_up_time", o.optLong("time", 0));
                if (hrv > 0 && wake > 0) {
                    long day = (wake + 8L * 3600) / 86400L;
                    if (!days.contains(day)) {
                        days.add(day);
                        h.hrvTrend.add(new double[]{wake, hrv});
                    }
                }
                if (got) continue;
                got = true;
                h.hasSleep = true;
                h.sleepTotal = o.optInt("duration", 0);
                h.deepMin = deep; h.lightMin = light; h.remMin = Math.max(0, rem);
                h.awakeMin = o.optInt("sleep_awake_duration", 0);
                h.sleepEff = o.optInt("sleep_efficiency", 0);
                h.sleepEnd = o.optLong("wake_up_time", o.optLong("time", 0));
                h.sleepHr = o.optInt("avg_hr", 0);
                h.sleepHrv = hrv;
                h.sleepSpo2 = o.optInt("avg_spo2", 0);
                h.sleepBreath = o.optInt("avg_breath", 0);
                h.sleepWakeCount = o.optInt("awake_count", 0);
                JSONArray items = o.optJSONArray("items");
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it == null) continue;
                        long s = it.optLong("start_time", 0), e = it.optLong("end_time", 0);
                        int st = it.optInt("state", 0);
                        int min = (int) Math.round((e - s) / 60.0);
                        if (min > 0) h.stages.add(new int[]{st, min});
                    }
                }
            }
        } catch (Exception e) { h.err = "睡眠 " + Say.human(e, "读不出来"); }

        // ---- 体重 ----
        try {
            List<Map<String, Object>> rows = db.readTableObjects("weight_item_record");
            List<double[]> list = new ArrayList<double[]>();
            for (Map<String, Object> row : rows) {
                Object w = row.get("weight");
                if (!(w instanceof Double) && !(w instanceof Long)) continue;
                double kgv = ((Number) w).doubleValue();
                Object t = row.get("time");
                long ts = t instanceof Long ? ((Long) t).longValue() : 0;
                if (kgv <= 0 || ts <= 0) continue;
                list.add(new double[]{ts, kgv});
                if (row.get("bodyFatRate") instanceof Double) {
                    h.bodyFat = ((Double) row.get("bodyFatRate"));
                }
            }
            Collections.sort(list, new Comparator<double[]>() {
                public int compare(double[] a, double[] b) { return Double.compare(a[0], b[0]); }
            });
            if (!list.isEmpty()) {
                h.hasWeight = true;
                double[] last = list.get(list.size() - 1);
                h.kg = last[1]; h.weightTs = (long) last[0];
                // 体成分取「最近一条带成分的记录」：用普通体重秤称的那几次没有体成分
                long bestFat = 0;
                for (Map<String, Object> row : rows) {
                    Object bf = row.get("bodyFatRate");
                    if (!(bf instanceof Double) || ((Double) bf) <= 0) continue;
                    Object to = row.get("time");
                    long ts = to instanceof Long ? ((Long) to).longValue() : 0L;
                    if (ts <= bestFat) continue;
                    bestFat = ts;
                    h.fatTs = ts;
                    h.bodyFat = (Double) bf;
                    if (row.get("bmi") instanceof Double) h.bmiVal = (Double) row.get("bmi");
                    if (row.get("muscleMass") instanceof Double) h.muscle = (Double) row.get("muscleMass");
                    if (row.get("basalMetabolism") instanceof Long) h.bmr = (int) ((Long) row.get("basalMetabolism")).longValue();
                }
                // 最近一次称重若有自己的成分，就用它
                for (Map<String, Object> row : rows) {
                    Object w = row.get("weight");
                    if (!(w instanceof Double)) continue;
                    Object to = row.get("time");
                    long ts = to instanceof Long ? ((Long) to).longValue() : 0L;
                    if (Math.abs(ts - h.weightTs) > 1) continue;
                    if (row.get("bmi") instanceof Double) h.bmiVal = (Double) row.get("bmi");
                    break;
                }
                int from = Math.max(0, list.size() - 12);
                for (int i = from; i < list.size(); i++) h.weightTrend.add(list.get(i));
                h.weightAll.addAll(list);
            }
        } catch (Exception e) { h.err = "体重 " + Say.human(e, "读不出来"); }

        // ---- 最大摄氧量：取近 30 天最高值；当月没记录再退回最近一次 ----
        try {
            List<Map<String, Object>> rows = db.readTail("v02max_record", 300);
            long nowSec = System.currentTimeMillis() / 1000L;
            int monthMax = 0, monthCount = 0;
            long newestTs = 0;
            int newestVal = 0, newestLevel = 0;
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long ts = o.optLong("time", 0);
                if (ts > 10_000_000_000L) ts /= 1000L;      // 兼容毫秒
                int val = o.optInt("vo2_max", 0);
                if (val <= 0) continue;
                if (ts > newestTs) {
                    newestTs = ts;
                    newestVal = val;
                    newestLevel = o.optInt("vo2_max_level", 0);
                    h.vo2Ts = ts;
                }
                if (ts >= nowSec - 30L * 86400L) {
                    monthCount++;
                    if (val > monthMax) monthMax = val;
                }
            }
            h.vo2level = newestLevel;
            if (monthMax > 0) {
                h.vo2max = monthMax;
                h.vo2Samples = monthCount;
            } else if (newestVal > 0) {
                h.vo2max = newestVal;
                h.vo2Samples = 0;
            }
        } catch (Exception e) { h.err = "摄氧量 " + Say.human(e, "读不出来"); }

        // ---- 训练负荷 ----
        try {
            List<Map<String, Object>> rows = db.readTail("training_load_record", 60);
            List<double[]> list = new ArrayList<double[]>();
            long best = 0, bestDay = 0;
            for (Map<String, Object> row : rows) {
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long ts = o.optLong("date_time", 0);
                double day = o.optDouble("current_day_train_load", -1);
                if (ts > 0 && day >= 0) list.add(new double[]{ts, day});
                if (ts > best) {
                    best = ts;
                    h.loadTs = ts;
                    h.loadWeek = o.optInt("wtl_sum", 0);
                    h.loadLevel = o.optInt("current_train_load_level", 0);
                }
                // 当天没结算的记录里没有 current_day_train_load，取最近一条有值的
                if (day >= 0 && ts > bestDay) {
                    bestDay = ts;
                    h.loadToday = (int) day;
                }
            }
            Collections.sort(list, new Comparator<double[]>() {
                public int compare(double[] a, double[] b) { return Double.compare(a[0], b[0]); }
            });
            // 按天归并：最近 14 天每天一根柱（缺的天补 0），柱子才和横轴时间对应
            HashMap<Long, Double> byDay = new HashMap<Long, Double>();
            for (double[] p : list) {
                long dayTs = ((long) p[0] + 8 * 3600L) / 86400L * 86400L - 8 * 3600L;
                byDay.put(dayTs, p[1]);
            }
            for (int i = 13; i >= 0; i--) {
                long dayTs = today - i * 86400L;
                Double v = byDay.get(dayTs);
                h.loadTrend.add(new double[]{dayTs, v == null ? 0 : v.doubleValue()});
                if (v != null && v > 0) h.loadDaysWithValue++;
            }
        } catch (Exception e) { h.err = "训练负荷 " + Say.human(e, "读不出来"); }

        // ---- 跑步能力 / 成绩预测 ----
        try {
            List<Map<String, Object>> rows = db.readTail("running_ability_record", 30);
            long bestA = 0, bestG = 0;
            for (Map<String, Object> row : rows) {
                Object k = row.get("key");
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                JSONObject o = new JSONObject((String) v);
                long ts = o.optLong("time", 0);
                if ("running_ability_index".equals(k) && ts > bestA) {
                    bestA = ts;
                    h.abilityTs = ts;
                    h.ability = o.optDouble("running_ability_index", 0);
                    h.abilityLevel = o.optInt("running_ability_level", 0);
                } else if ("grade_prediction".equals(k) && ts > bestG) {
                    bestG = ts;
                    h.predictionTs = ts;
                    h.p5k = o.optInt("five_kilometre_grade_prediction_duration", 0);
                    h.p10k = o.optInt("ten_kilometre_grade_prediction_duration", 0);
                    h.pHalf = o.optInt("half_marathon_grade_prediction_duration", 0);
                    h.pFull = o.optInt("full_marathon_grade_prediction_duration", 0);
                }
            }
        } catch (Exception e) { h.err = "跑步能力 " + Say.human(e, "读不出来"); }

        // ---- 活力值 ----
        try {
            List<Map<String, Object>> rows = db.readTail("vitality_record", 3);
            if (!rows.isEmpty()) {
                JSONObject o = new JSONObject((String) rows.get(0).get("value"));
                h.vitality = o.optInt("latest_accumulated_vitality", 0);
            }
        } catch (Exception e) { /* 忽略 */ }

        h.lastTs = maxTs(h.lastTs, h.hrTs, h.spo2Ts, h.stepTs, h.stressTs, h.standTs,
                h.sleepEnd, h.weightTs, h.fatTs, h.vo2Ts, h.loadTs, h.abilityTs, h.predictionTs);
        return h;
    }

    private static long maxTs(long... ts) {
        long m = 0;
        for (long t : ts) if (t > m) m = t;
        return m;
    }

    /**
     * 混合模式健康数据：每个指标域按自己的最新时间选源；
     * 趋势/体重/负荷等序列按时间点合并去重，避免整包二选一丢掉另一源的历史。
     */
    public static Health mix(Health a, Health b) {
        if (a == null) return b;
        if (b == null) return a;

        Health o = new Health();
        o.lastTs = maxTs(a.lastTs, b.lastTs, a.hrTs, b.hrTs, a.spo2Ts, b.spo2Ts,
                a.stepTs, b.stepTs, a.sleepEnd, b.sleepEnd, a.weightTs, b.weightTs,
                a.fatTs, b.fatTs, a.vo2Ts, b.vo2Ts, a.loadTs, b.loadTs);

        boolean hrB = b.hrTs > a.hrTs;
        Health hr = hrB ? b : a;
        o.hrTs = hr.hrTs;
        o.hrNow = hr.hrNow; o.hrMin = hr.hrMin; o.hrMax = hr.hrMax; o.hrAvg = hr.hrAvg;
        o.hr.addAll(mergePoints(a.hr, b.hr, hrB));

        boolean rhrB = b.rhrTs > a.rhrTs;
        Health rhr = rhrB ? b : a;
        o.rhr = rhr.rhr; o.rhrTs = rhr.rhrTs; o.rhrSamples = rhr.rhrSamples;

        boolean oxB = b.spo2Ts > a.spo2Ts;
        Health ox = oxB ? b : a;
        o.spo2Ts = ox.spo2Ts;
        o.spo2Now = ox.spo2Now; o.spo2Min = ox.spo2Min; o.spo2Avg = ox.spo2Avg;
        o.spo2.addAll(mergePoints(a.spo2, b.spo2, oxB));

        boolean stepB = b.stepTs > a.stepTs;
        Health st = stepB ? b : a;
        o.stepTs = st.stepTs;
        o.steps = st.steps; o.stepDistM = st.stepDistM; o.stepCal = st.stepCal;

        boolean stressB = b.stressTs >= a.stressTs;
        Health ss = stressB ? b : a;
        o.stressTs = ss.stressTs;
        o.stressNow = ss.stressNow; o.stressAvg = ss.stressAvg;
        o.standHours = (b.standTs > a.standTs ? b : a).standHours;
        o.standTs = Math.max(a.standTs, b.standTs);

        Health sl = b.sleepEnd > a.sleepEnd ? b : a;
        o.hasSleep = a.hasSleep || b.hasSleep;
        o.sleepEnd = sl.sleepEnd;
        o.sleepTotal = sl.sleepTotal; o.deepMin = sl.deepMin; o.lightMin = sl.lightMin;
        o.remMin = sl.remMin; o.awakeMin = sl.awakeMin; o.sleepEff = sl.sleepEff;
        o.sleepHr = sl.sleepHr; o.sleepHrv = sl.sleepHrv; o.sleepSpo2 = sl.sleepSpo2;
        o.sleepBreath = sl.sleepBreath; o.sleepWakeCount = sl.sleepWakeCount;
        for (int[] p : sl.stages) o.stages.add(p.clone());
        o.hrvTrend.addAll(mergePoints(a.hrvTrend, b.hrvTrend, b.sleepEnd > a.sleepEnd));

        o.weightAll.addAll(mergePoints(a.weightAll, b.weightAll, b.weightTs >= a.weightTs));
        Collections.sort(o.weightAll, new Comparator<double[]>() {
            public int compare(double[] x, double[] y) { return Double.compare(x[0], y[0]); }
        });
        if (!o.weightAll.isEmpty()) {
            o.hasWeight = true;
            double[] last = o.weightAll.get(o.weightAll.size() - 1);
            o.weightTs = (long) last[0];
            o.kg = last[1];
            int from = Math.max(0, o.weightAll.size() - 12);
            for (int i = from; i < o.weightAll.size(); i++) o.weightTrend.add(o.weightAll.get(i));
        }
        Health fat = b.fatTs > a.fatTs ? b : a;
        if (fat.fatTs > 0) {
            o.fatTs = fat.fatTs;
            o.bodyFat = fat.bodyFat; o.bmiVal = fat.bmiVal; o.muscle = fat.muscle; o.bmr = fat.bmr;
        } else {
            Health w = b.weightTs > a.weightTs ? b : a;
            o.bodyFat = w.bodyFat; o.bmiVal = w.bmiVal; o.muscle = w.muscle; o.bmr = w.bmr;
        }

        boolean vo2B = b.vo2Ts > a.vo2Ts;
        Health vo2 = vo2B ? b : a;
        o.vo2Ts = vo2.vo2Ts;
        o.vo2max = vo2.vo2max; o.vo2level = vo2.vo2level; o.vo2Samples = vo2.vo2Samples;

        boolean loadB = b.loadTs > a.loadTs;
        Health ld = loadB ? b : a;
        o.loadTs = ld.loadTs;
        o.loadWeek = ld.loadWeek; o.loadLevel = ld.loadLevel;
        o.loadToday = ld.loadToday; o.loadDaysWithValue = ld.loadDaysWithValue;
        o.loadTrend.addAll(mergeDayLoad(a.loadTrend, b.loadTrend));

        boolean abB = b.abilityTs > a.abilityTs;
        Health ab = abB ? b : a;
        o.abilityTs = ab.abilityTs; o.ability = ab.ability; o.abilityLevel = ab.abilityLevel;

        boolean prB = b.predictionTs > a.predictionTs;
        Health pr = prB ? b : a;
        o.predictionTs = pr.predictionTs;
        o.p5k = pr.p5k; o.p10k = pr.p10k; o.pHalf = pr.pHalf; o.pFull = pr.pFull;

        o.vitality = (a.lastTs >= b.lastTs ? a : b).vitality;
        o.err = a.err != null ? a.err : b.err;
        return o;
    }

    /** 同时间点去重；同一 key 优先用当前更新时间更新的来源 */
    private static List<double[]> mergePoints(List<double[]> x, List<double[]> y, boolean preferY) {
        TreeMap<Long, double[]> map = new TreeMap<Long, double[]>();
        putPoints(map, preferY ? x : y);
        putPoints(map, preferY ? y : x);
        return new ArrayList<double[]>(map.values());
    }

    private static void putPoints(TreeMap<Long, double[]> map, List<double[]> list) {
        if (list == null) return;
        for (double[] p : list) {
            if (p == null || p.length < 2) continue;
            map.put((long) p[0], p.clone());
        }
    }

    /** 日负荷两边可能在同一天重复结算，取较大的有效负荷 */
    private static List<double[]> mergeDayLoad(List<double[]> x, List<double[]> y) {
        TreeMap<Long, Double> map = new TreeMap<Long, Double>();
        addDayLoad(map, x);
        if (y != null) for (double[] p : y) {
            if (p == null || p.length < 2) continue;
            long k = (long) p[0];
            Double old = map.get(k);
            if (old == null || p[1] > old) map.put(k, p[1]);
        }
        List<double[]> out = new ArrayList<double[]>();
        for (Map.Entry<Long, Double> e : map.entrySet()) out.add(new double[]{e.getKey(), e.getValue()});
        return out;
    }

    private static void addDayLoad(TreeMap<Long, Double> map, List<double[]> list) {
        if (list == null) return;
        for (double[] p : list) if (p != null && p.length >= 2) map.put((long) p[0], p[1]);
    }

    private static int countToday(List<double[]> list, long today) {
        int n = 0;
        for (double[] p : list) if (p[0] >= today) n++;
        return n;
    }
}
