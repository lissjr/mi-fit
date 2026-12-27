package com.hanxing.mifit;

import org.json.JSONObject;

/** 一场运动记录（来自 sport_report 的 JSON） */
public class Run {
    public long start, end;
    public int timer, dist, cal, steps;
    public String key, category, sid;
    public double avgHr, maxHr, avgCad, maxCad;
    public double ascent, descent, avgAlt, minAlt, maxAlt, pace;
    public double stride, ct, vamp, vsr;
    public JSONObject rep;
    public long trackTs = -1;      // 匹配到的轨迹文件时间戳；-1 表示没有
    public int trackProto;
    public String recPath, gpsPath;   // 逐点文件绝对路径
    public String source = "";      // local / cloud，仅用于混合模式日志和选择

    public long rowTime;            // sport_report.time，运动开始/归属时间（秒）
    public long updateTs;           // 能拿到的更新/同步时间（秒）；没有则 0
    public int reportVersion;       // 小米报告 JSON 内的算法/数据版本
    public boolean calibratedDistance; // 使用了手表校准后的距离

    public boolean hasTrack() { return trackTs >= 0 || recPath != null || gpsPath != null; }

    /**
     * 混合模式同一场运动选源：
     * 先比明确的更新/上传时间，再比报告版本和内容完整度；
     * 全部打平时优先保留带本机轨迹文件的一份。
     */
    public int freshnessScore() {
        int metrics = 0;
        if (avgHr > 0) metrics++;
        if (maxHr > 0) metrics++;
        if (avgCad > 0) metrics++;
        if (timer > 0) metrics++;
        if (dist > 0) metrics++;
        if (cal > 0) metrics++;
        if (ascent != 0 || descent != 0) metrics++;
        if (pace > 0) metrics++;
        if (hasTrack()) metrics += 4;
        return metrics;
    }

    public static int compareFreshness(Run a, Run b) {
        if (a == b) return 0;
        long ua = a.updateTs, ub = b.updateTs;
        if (ua != ub) return Long.compare(ua, ub);

        long ea = Math.max(a.end, Math.max(a.start, a.rowTime));
        long eb = Math.max(b.end, Math.max(b.start, b.rowTime));
        if (ea != eb) return Long.compare(ea, eb);

        if (a.reportVersion != b.reportVersion) {
            return Integer.compare(a.reportVersion, b.reportVersion);
        }

        int sa = a.freshnessScore(), sb = b.freshnessScore();
        if (sa != sb) return Integer.compare(sa, sb);

        boolean ta = a.hasTrack(), tb = b.hasTrack();
        if (ta != tb) return ta ? 1 : -1;
        return 0;
    }

    public static final java.util.Map<String, String> LABEL = new java.util.HashMap<String, String>();
    static {
        String[][] m = {
            {"outdoor_running", "户外跑步"}, {"indoor_running", "室内跑步"},
            {"treadmill_running", "跑步机"}, {"trail_running", "越野跑"},
            {"playground_running", "操场跑步"}, {"free_running", "自由跑步"},
            {"outdoor_riding", "户外骑行"}, {"indoor_riding", "室内骑行"},
            {"spinning", "动感单车"}, {"walking", "步行"},
            {"outdoor_walking", "户外步行"}, {"indoor_walking", "室内步行"},
            {"hiking", "徒步"}, {"climbing", "爬山"}, {"mountaineering", "登山"},
            {"strength_training", "力量训练"}, {"physical_training", "体能训练"},
            {"free_training", "自由训练"}, {"high_interval_training", "高强度间歇"},
            {"core_training", "核心训练"}, {"step_training", "台阶训练"},
            {"indoor_fitness", "室内健身"}, {"taichi", "太极"}, {"rope_skipping", "跳绳"},
            {"rowing_machine", "划船机"}, {"elliptical", "椭圆机"}, {"yoga", "瑜伽"},
            {"stretching", "拉伸"}, {"dance", "舞蹈"}, {"boxing", "拳击"},
            {"basketball", "篮球"}, {"football", "足球"}, {"volleyball", "排球"},
            {"badminton", "羽毛球"}, {"pingpong", "乒乓球"}, {"tennis", "网球"},
            {"golf", "高尔夫"}, {"swimming", "游泳"}, {"skiing", "滑雪"},
            {"parallel_skiing", "平行滑雪"}, {"snowboarding", "单板滑雪"},
            {"skate", "滑板"}, {"archery", "射箭"}, {"fencing", "击剑"},
            {"martial_arts", "武术"}, {"rock_climbing", "攀岩"},
            {"e_sports", "电子竞技"}, {"esports", "电子竞技"}, {"esport", "电子竞技"},
            {"motion_sensing_game", "体感游戏"}
        };
        for (String[] p : m) LABEL.put(p[0], p[1]);
    }

    public String label() {
        String s = LABEL.get(key);
        if (s == null) s = LABEL.get(category);
        if (s != null) return s;
        if (key == null || key.length() == 0) return "运动";
        // 兜底：不再直接暴露英文原始 key
        String t = key.replace('_', ' ');
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    public boolean isRide() { return key != null && key.contains("riding"); }
    public boolean isRun() { return key != null && key.contains("running"); }
    public boolean isWalk() { return key != null && key.contains("walking"); }

    /** 云端和本地偶尔一个给细分类、一个给大类，只在能明确判定冲突时拒绝合并 */
    public static boolean sameFamily(Run a, Run b) {
        if (a == null || b == null) return false;
        String x = family(a.key != null ? a.key : a.category);
        String y = family(b.key != null ? b.key : b.category);
        if (x.length() == 0 || y.length() == 0) return true;
        return x.equals(y);
    }

    private static String family(String k) {
        if (k == null) return "";
        k = k.toLowerCase(java.util.Locale.US);
        if (k.contains("running") || k.contains("treadmill")) return "run";
        if (k.contains("riding") || k.contains("cycling") || k.contains("spinning")) return "ride";
        if (k.contains("walking") || k.contains("hiking") || k.contains("mountaineering")) return "walk";
        if (k.contains("swimming")) return "swim";
        if (k.contains("rowing") || k.contains("elliptical")) return "indoor";
        return "";
    }

    public static Run from(java.util.Map<String, Object> row) {
        Object v = row.get("value");
        if (!(v instanceof String)) return null;
        try {
            JSONObject o = new JSONObject((String) v);
            if (!o.has("start_time")) return null;
            Run r = new Run();
            r.rep = o;
            r.key = (String) row.get("key");
            r.category = (String) row.get("category");
            r.sid = (String) row.get("sid");
            r.rowTime = normalizeTs(longValue(row.get("time"), o.optLong("time", 0)));
            r.start = normalizeTs(o.optLong("start_time"));
            r.reportVersion = Math.max(o.optInt("version", 0), intValue(row.get("version"), 0));
            r.updateTs = normalizeTs(Math.max(
                    firstLong(row, UPDATE_KEYS),
                    firstJsonLong(o, UPDATE_KEYS)));
            r.timer = (int) o.optDouble("duration", 0);
            long end = o.optLong("end_time", 0);
            if (end <= 0) end = o.optLong("entityEndTime", 0);
            r.end = normalizeTs(end > 0 ? end : r.start + r.timer);
            double rawDistance = o.optDouble("distance", 0);
            double correctedDistance = firstJsonDouble(o,
                    "corrected_distance", "correct_distance", "calibrated_distance",
                    "distance_corrected", "revised_distance");
            if (correctedDistance > 0) {
                r.dist = (int) Math.round(correctedDistance);
                r.calibratedDistance = true;
            } else {
                r.dist = (int) Math.round(rawDistance);
            }
            r.cal = (int) o.optDouble("calories", 0);
            r.steps = (int) o.optDouble("steps", 0);
            r.avgHr = o.optDouble("avg_hrm", 0);
            r.maxHr = o.optDouble("max_hrm", 0);
            r.avgCad = o.optDouble("avg_cadence", 0);
            r.maxCad = o.optDouble("max_cadence", 0);
            r.ascent = o.optDouble("rise_height", 0);
            r.descent = o.optDouble("fall_height", 0);
            r.avgAlt = o.optDouble("avg_height", 0);
            r.minAlt = o.optDouble("min_height", 0);
            r.maxAlt = o.optDouble("max_height", 0);
            r.stride = o.optDouble("avg_stride", 0);
            r.ct = o.optDouble("avg_touchdown_duration", 0);
            r.vamp = o.optDouble("avg_vertical_amplitude", 0);
            r.vsr = o.optDouble("avg_vertical_stride_ratio", 0);
            r.pace = o.optDouble("avg_pace", 0);
            if ((r.pace <= 0 || r.calibratedDistance) && r.dist > 0 && r.timer > 0) {
                r.pace = r.timer / (r.dist / 1000.0);
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    private static final String[] UPDATE_KEYS = {
            "update_time", "updated_time", "modify_time", "modified_time",
            "last_modified_time", "sync_time", "upload_time", "report_time",
            "updateTime", "modifyTime", "syncTime", "uploadTime", "reportTime"
    };

    private static long firstLong(java.util.Map<String, Object> row, String[] keys) {
        for (String k : keys) {
            Object v = row.get(k);
            long n = longValue(v, 0);
            if (n > 0) return n;
        }
        return 0;
    }

    private static long firstJsonLong(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.has(k)) continue;
            long n = longValue(o.opt(k), 0);
            if (n > 0) return n;
        }
        return 0;
    }

    private static double firstJsonDouble(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.has(k)) continue;
            Object v = o.opt(k);
            if (v instanceof Number) {
                double d = ((Number) v).doubleValue();
                if (d > 0) return d;
            } else if (v instanceof String) {
                try {
                    double d = Double.parseDouble(((String) v).trim());
                    if (d > 0) return d;
                } catch (Exception ignored) { }
            }
        }
        return 0;
    }

    private static long longValue(Object v, long d) {
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try { return Long.parseLong(((String) v).trim()); } catch (Exception ignored) { }
        }
        return d;
    }

    private static int intValue(Object v, int d) {
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try { return Integer.parseInt(((String) v).trim()); } catch (Exception ignored) { }
        }
        return d;
    }

    /** 小米接口同时存在秒和毫秒时间戳，统一成秒 */
    public static long normalizeTs(long ts) {
        return ts > 10_000_000_000L ? ts / 1000L : ts;
    }
}
