package com.hanxing.mifit;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 云端数据源：把小米健康云的记录包装成和本地库一样的行结构，
 * 这样健康页/运动页的解析逻辑不用改。
 */
public class CloudDb implements Src {

    private final Cloud cl;
    private final Map<String, List<Map<String, Object>>> cache = new HashMap<String, List<Map<String, Object>>>();
    private long today;

    public CloudDb(Cloud cl) {
        this.cl = cl;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        this.today = c.getTimeInMillis() / 1000L;
    }

    public long todayStart() { return today; }

    // =====================================================================
    // 对外：与 Db 同形的两个入口
    // =====================================================================

    public List<Map<String, Object>> readTail(String table, int limit) throws Exception {
        List<Map<String, Object>> rows = rowsOf(table);
        // 与本地库一致：readTail 给的是「最新的 limit 条」，顺序为最新在前
        int to = Math.min(rows.size(), Math.max(0, limit));
        return new ArrayList<Map<String, Object>>(rows.subList(0, to));
    }

    public List<Map<String, Object>> readTableObjects(String table) throws Exception {
        return rowsOf(table);
    }

    private List<Map<String, Object>> rowsOf(String table) throws Exception {
        List<Map<String, Object>> got = cache.get(table);
        if (got != null) return got;
        got = fetch(table);
        cache.put(table, got);
        return got;
    }

    // =====================================================================
    // 表 -> 云端 key
    // =====================================================================

    private List<Map<String, Object>> fetch(String table) throws Exception {
        long now = System.currentTimeMillis() / 1000L;

        if ("hr_record".equals(table)) return raw("heart_rate", today - 86400L, now);
        if ("spo2_record".equals(table)) return raw("spo2", today - 86400L, now);
        if ("step_record".equals(table)) return raw("steps", today - 86400L, now);
        if ("stress_record".equals(table)) return raw("stress", today - 86400L, now);
        if ("stand_record".equals(table)) return raw("valid_stand", today - 86400L, now);
        if ("sleep_segment".equals(table)) return raw("sleep", today - 40L * 86400L, now);
        if ("v02max_record".equals(table)) return raw("vo2_max", today - 60L * 86400L, now);
        if ("training_load_record".equals(table)) return raw("training_load", today - 20L * 86400L, now);
        if ("vitality_record".equals(table)) return raw("vitality", today - 10L * 86400L, now);
        if ("running_ability_record".equals(table)) {
            List<Map<String, Object>> all = new ArrayList<Map<String, Object>>();
            all.addAll(raw("running_ability_index", today - 60L * 86400L, now));
            all.addAll(raw("grade_prediction", today - 60L * 86400L, now));
            java.util.Collections.sort(all, new java.util.Comparator<Map<String, Object>>() {
                public int compare(Map<String, Object> x, Map<String, Object> y) {
                    long a = x.get("time") == null ? 0L : ((Long) x.get("time")).longValue();
                    long b = y.get("time") == null ? 0L : ((Long) y.get("time")).longValue();
                    return a > b ? -1 : (a < b ? 1 : 0);
                }
            });
            return all;
        }
        if ("weight_item_record".equals(table)) return weightRows(today - 365L * 86400L, now);
        if ("sport_report".equals(table)) return sportRows(0, now);
        return new ArrayList<Map<String, Object>>();
    }

    // =====================================================================
    // 拉取
    // =====================================================================

    /** 原始记录（按 key），返回与本地库同形的行 */
    public List<Map<String, Object>> raw(String key, long start, long end) throws Exception {
        JSONObject data = new JSONObject();
        data.put("key", key);
        data.put("start_time", start);
        data.put("end_time", end);
        data.put("reverse", true);

        List<JSONObject> list = cl.paged("data/get_fitness_data_by_time", data, "data_list");
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (JSONObject o : list) {
            Map<String, Object> row = toRow(o);
            if (row != null) out.add(row);
        }
        // 服务端按时间倒序给（最新在前），与本地库读表顺序一致，原样保留
        return out;
    }

    /** 运动记录 */
    public List<Map<String, Object>> sportRows(long start, long end) throws Exception {
        JSONObject data = new JSONObject();
        data.put("start_time", start);
        data.put("end_time", end);
        data.put("reverse", true);
        data.put("limit", 50);
        List<JSONObject> list = cl.paged("data/get_sport_records_by_time", data, "sport_records");
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (JSONObject o : list) {
            Map<String, Object> row = new HashMap<String, Object>();
            row.put("key", o.optString("key", ""));
            row.put("sid", o.optString("sid", ""));
            row.put("time", o.optLong("time", 0));
            row.put("value", o.optString("value", ""));
            Object cat = o.opt("category");
            if (cat instanceof String) row.put("category", cat);
            if (o.optBoolean("deleted", false)) row.put("isDeleted", 1L);
            copyMeta(o, row);
            out.add(row);
        }
        return out;
    }

    /** 体重（云端是 JSON value，展开成库里那种宽表行） */
    public List<Map<String, Object>> weightRows(long start, long end) throws Exception {
        List<Map<String, Object>> src = raw("weight", start, end);
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : src) {
            Object v = row.get("value");
            if (!(v instanceof String)) continue;
            try {
                JSONObject o = new JSONObject((String) v);
                Map<String, Object> w = new HashMap<String, Object>();
                long ts = o.optLong("time", ((Long) row.get("time")).longValue());
                w.put("time", ts);
                w.put("weight", o.optDouble("weight", 0));
                if (o.has("bmi")) w.put("bmi", o.optDouble("bmi", 0));
                if (o.has("body_fat_rate")) w.put("bodyFatRate", o.optDouble("body_fat_rate", 0));
                if (o.has("muscle_rate")) w.put("muscleMass", o.optDouble("muscle_rate", 0));
                if (o.has("basal_metabolism")) w.put("basalMetabolism", (long) o.optDouble("basal_metabolism", 0));
                out.add(w);
            } catch (Exception ignored) { }
        }
        return out;
    }

    private Map<String, Object> toRow(JSONObject o) {
        Map<String, Object> row = new HashMap<String, Object>();
        row.put("key", o.optString("key", ""));
        row.put("sid", o.optString("sid", ""));
        row.put("time", o.optLong("time", 0));
        Object v = o.opt("value");
        if (v instanceof String) row.put("value", v);
        else if (v instanceof JSONObject) row.put("value", v.toString());
        else return null;
        if (o.has("zone_offset")) row.put("zone_offset", o.optLong("zone_offset", 0));
        copyMeta(o, row);
        return row;
    }

    private static final String[] META_KEYS = {
            "version", "update_time", "updated_time", "modify_time", "modified_time",
            "last_modified_time", "sync_time", "upload_time", "report_time",
            "updateTime", "modifyTime", "syncTime", "uploadTime", "reportTime"
    };

    /** 云端外层可能带版本/更新时间；Run.from 会用它们判断同一场记录谁更新 */
    private static void copyMeta(JSONObject src, Map<String, Object> dst) {
        for (String k : META_KEYS) {
            if (!src.has(k)) continue;
            Object v = src.opt(k);
            if (v instanceof Number || v instanceof String) dst.put(k, v);
        }
    }
}
