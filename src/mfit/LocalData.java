package com.hanxing.mifit;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 本机运动 + 健康数据的只读聚合。
 *
 * 不联网、不存用户码、不写云端；只把缓存里的数据组织成 JSON，
 * 供本机 AI 问答或系统助手函数读取。距离单位米，时长/时间戳单位秒。
 */
public final class LocalData {

    private LocalData() {}

    public static List<Run> runs(Context c) {
        List<Run> runs = null;
        try {
            runs = Cache.readRuns(c);
        } catch (Throwable ignored) {
        }
        if (runs == null) runs = new ArrayList<Run>();
        Collections.sort(runs, new Comparator<Run>() {
            public int compare(Run a, Run b) {
                return Long.compare(b.start, a.start);
            }
        });
        return runs;
    }

    public static Health health(Context c) {
        try {
            return Cache.readHealth(c);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 完整结构化快照（最近 300 场 + 健康 + 训练负荷 + 周序列）。 */
    public static JSONObject json(Context c) throws Exception {
        List<Run> runs = runs(c);
        Health h = health(c);
        long now = System.currentTimeMillis() / 1000L;

        JSONObject root = new JSONObject();
        root.put("schema", 2);
        root.put("generated_at", now);
        root.put("source", "on-device");

        if (h != null) {
            JSONObject body = new JSONObject();
            if (h.hasWeight) {
                body.put("weight_kg", round(h.kg, 1));
                if (h.bodyFat > 0) body.put("body_fat_pct", round(h.bodyFat, 1));
                if (h.bmiVal > 0) body.put("bmi", round(h.bmiVal, 1));
                if (h.muscle > 0) body.put("muscle_kg", round(h.muscle, 1));
                if (h.bmr > 0) body.put("bmr_kcal", h.bmr);
            }
            if (h.rhr > 0) body.put("resting_hr", h.rhr);
            if (h.vo2max > 0) {
                body.put("vo2max", h.vo2max);
                body.put("vo2max_samples_30d", h.vo2Samples);
            }
            root.put("body", body);

            if (h.hasSleep && h.sleepTotal > 0) {
                JSONObject s = new JSONObject();
                s.put("total_min", h.sleepTotal);
                if (h.deepMin > 0) s.put("deep_min", h.deepMin);
                if (h.lightMin > 0) s.put("light_min", h.lightMin);
                if (h.remMin > 0) s.put("rem_min", h.remMin);
                if (h.awakeMin > 0) s.put("awake_min", h.awakeMin);
                if (h.sleepEff > 0) s.put("efficiency_pct", h.sleepEff);
                if (h.sleepHr > 0) s.put("hr_avg", h.sleepHr);
                if (h.sleepHrv > 0) s.put("hrv_ms", h.sleepHrv);
                if (h.sleepWakeCount > 0) s.put("wake_count", h.sleepWakeCount);
                if (h.sleepSpo2 > 0) s.put("spo2", h.sleepSpo2);
                if (h.sleepBreath > 0) s.put("breath_per_min", h.sleepBreath);
                s.put("end_ts", h.sleepEnd);
                root.put("sleep", s);
            }

            JSONObject today = new JSONObject();
            if (h.steps > 0) today.put("steps", h.steps);
            if (h.stepDistM > 0) today.put("step_distance_m", h.stepDistM);
            if (h.stepCal > 0) today.put("step_calories", h.stepCal);
            if (h.spo2Now > 0) today.put("spo2", h.spo2Now);
            if (h.spo2Min > 0) today.put("spo2_min", h.spo2Min);
            if (h.stressNow > 0) today.put("stress", h.stressNow);
            if (h.stressAvg > 0) today.put("stress_avg", h.stressAvg);
            if (h.standHours > 0) today.put("stand_hours", h.standHours);
            if (h.hrNow > 0) today.put("hr_now", h.hrNow);
            if (h.hrMin > 0) today.put("hr_min", h.hrMin);
            if (h.hrMax > 0) today.put("hr_max", h.hrMax);
            if (h.hrAvg > 0) today.put("hr_avg", h.hrAvg);
            if (h.spo2Avg > 0) today.put("spo2_avg", h.spo2Avg);
            if (today.length() > 0) root.put("today", today);

            JSONObject tr = new JSONObject();
            if (h.loadWeek > 0) tr.put("load_7d_xiaomi", h.loadWeek);
            if (h.loadToday > 0) tr.put("load_today_xiaomi", h.loadToday);
            double[] acr = acuteChronic(runs, now);
            if (acr[1] > 0) {
                tr.put("acute_7d_est", round(acr[0], 1));
                tr.put("chronic_28d_est", round(acr[1], 1));
                tr.put("acute_chronic_ratio_est", round(acr[0] / acr[1], 2));
            }
            if (h.p5k > 0) tr.put("predict_5k_sec_xiaomi", h.p5k);
            if (h.p10k > 0) tr.put("predict_10k_sec_xiaomi", h.p10k);
            if (h.pHalf > 0) tr.put("predict_half_sec_xiaomi", h.pHalf);
            if (h.pFull > 0) tr.put("predict_full_sec_xiaomi", h.pFull);
            if (h.ability > 0) tr.put("ability", round(h.ability, 1));
            if (h.abilityLevel > 0) tr.put("ability_level", h.abilityLevel);
            if (h.vitality > 0) tr.put("vitality", h.vitality);
            if (h.loadLevel > 0) tr.put("load_level", h.loadLevel);
            if (h.loadDaysWithValue > 0) tr.put("load_days", h.loadDaysWithValue);
            try {
                FitCalc lf = FitCalc.compute(runs, h);
                if (lf != null && lf.hasPred) {
                    if (lf.p5k > 0) tr.put("predict_5k_sec_local", lf.p5k);
                    if (lf.p10k > 0) tr.put("predict_10k_sec_local", lf.p10k);
                    if (lf.pHalf > 0) tr.put("predict_half_sec_local", lf.pHalf);
                    if (lf.pFull > 0) tr.put("predict_full_sec_local", lf.pFull);
                    if (lf.vdot > 0) tr.put("vdot_local", lf.vdot);
                }
                if (lf != null && lf.hasLoad) {
                    if (lf.weekLoad > 0) tr.put("load_7d_local", Math.round(lf.weekLoad));
                    if (lf.todayLoad > 0) tr.put("load_today_local", Math.round(lf.todayLoad));
                    if (lf.acwr > 0) tr.put("acwr_local", round(lf.acwr, 2));
                    if (lf.atl > 0) tr.put("atl_local", round(lf.atl, 1));
                    if (lf.ctl > 0) tr.put("ctl_local", round(lf.ctl, 1));
                    if (lf.monotony > 0) tr.put("monotony_local", round(lf.monotony, 2));
                    if (lf.strain > 0) tr.put("strain_local", round(lf.strain, 1));
                    if (lf.status != null && lf.status.length() > 0) tr.put("status_local", lf.status);
                }
            } catch (Throwable ignored) {
            }
            if (tr.length() > 0) root.put("training", tr);
        }

        JSONObject totals = new JSONObject();
        totals.put("sessions", runs.size());
        double km = 0;
        long sec = 0;
        int[] catCount = new int[4];
        double[] catKm = new double[4];
        for (Run r : runs) {
            km += r.dist / 1000.0;
            sec += r.timer;
            int i = catIndex(r);
            catCount[i]++;
            catKm[i] += r.dist / 1000.0;
        }
        totals.put("distance_km", round(km, 2));
        totals.put("duration_hours", round(sec / 3600.0, 1));
        JSONArray cats = new JSONArray();
        String[] names = {"running", "riding", "walking", "other"};
        for (int i = 0; i < 4; i++) {
            if (catCount[i] == 0) continue;
            JSONObject o = new JSONObject();
            o.put("category", names[i]);
            o.put("sessions", catCount[i]);
            o.put("distance_km", round(catKm[i], 2));
            cats.put(o);
        }
        totals.put("by_category", cats);
        root.put("totals", totals);

        JSONObject spans = new JSONObject();
        spans.put("last_7d", span(runs, now - 7 * 86400L, now));
        spans.put("last_30d", span(runs, now - 30 * 86400L, now));
        root.put("spans", spans);

        JSONArray weeks = new JSONArray();
        for (int w = 0; w < 12; w++) {
            long to = now - w * 7 * 86400L;
            JSONObject o = span(runs, to - 7 * 86400L, to);
            o.put("week_offset", w);
            weeks.put(o);
        }
        root.put("weeks", weeks);

        JSONArray arr = new JSONArray();
        int n = 0;
        for (Run r : runs) {
            if (n++ >= 300) break;
            JSONObject o = new JSONObject();
            o.put("start_ts", r.start);
            o.put("category", names[catIndex(r)]);
            o.put("sport", r.label());
            if (r.dist > 0) o.put("distance_m", Math.round(r.dist));
            if (r.timer > 0) o.put("duration_sec", r.timer);
            if (r.pace > 0) o.put("pace_sec_per_km", Math.round(r.pace));
            if (r.avgHr > 0) o.put("hr_avg", Math.round(r.avgHr));
            if (r.maxHr > 0) o.put("hr_max", Math.round(r.maxHr));
            if (r.avgCad > 0) o.put("cadence_avg", Math.round(r.avgCad));
            if (r.maxCad > 0) o.put("cadence_max", Math.round(r.maxCad));
            if (r.ascent > 1) o.put("ascent_m", Math.round(r.ascent));
            if (r.descent > 1) o.put("descent_m", Math.round(r.descent));
            if (r.avgAlt != 0) o.put("avg_altitude_m", Math.round(r.avgAlt));
            if (r.stride > 0) o.put("stride_cm", round(r.stride, 1));
            if (r.ct > 0) o.put("ground_contact_ms", Math.round(r.ct));
            if (r.vamp > 0) o.put("vertical_amplitude", round(r.vamp, 1));
            if (r.vsr > 0) o.put("vertical_ratio_pct", round(r.vsr, 1));
            if (r.steps > 0) o.put("steps", Math.round(r.steps));
            if (r.cal > 0) o.put("calories", Math.round(r.cal));
            if (r.calibratedDistance) o.put("distance_calibrated", true);
            if (r.source != null && r.source.length() > 0) o.put("source", r.source);
            arr.put(o);
        }
        root.put("runs", arr);
        return root;
    }

    private static JSONObject span(List<Run> runs, long from, long to) throws Exception {
        JSONObject o = new JSONObject();
        int n = 0;
        double km = 0, paceSum = 0;
        long sec = 0;
        int paceN = 0;
        for (Run r : runs) {
            if (r.start < from || r.start > to) continue;
            n++;
            km += r.dist / 1000.0;
            sec += r.timer;
            if (catIndex(r) == 0 && r.dist > 1000 && r.timer > 0) {
                paceSum += r.timer / (r.dist / 1000.0);
                paceN++;
            }
        }
        o.put("sessions", n);
        o.put("distance_km", round(km, 2));
        o.put("duration_sec", sec);
        if (paceN > 0) o.put("run_pace_sec_per_km", Math.round(paceSum / paceN));
        return o;
    }

    private static double[] acuteChronic(List<Run> runs, long now) {
        double acute = 0, chronic = 0;
        for (Run r : runs) {
            if (r.timer <= 0) continue;
            double hr = r.avgHr > 0 ? r.avgHr : 140;
            double load = Math.max(0.5, (hr - 50) / 60.0 * 1.6) * (r.timer / 60.0);
            if (r.start >= now - 7 * 86400L) acute += load;
            if (r.start >= now - 28 * 86400L) chronic += load;
        }
        return new double[]{acute / 7.0, chronic / 28.0};
    }

    public static int catIndex(Run r) {
        String k = r.key != null ? r.key : (r.category != null ? r.category : "");
        k = k.toLowerCase(Locale.US);
        if (k.contains("run") || k.contains("jog") || k.contains("tread")) return 0;
        if (k.contains("rid") || k.contains("bik") || k.contains("cycl")) return 1;
        if (k.contains("walk") || k.contains("hike")) return 2;
        return 3;
    }

    private static double round(double v, int d) {
        double f = Math.pow(10, d);
        return Math.round(v * f) / f;
    }
}
