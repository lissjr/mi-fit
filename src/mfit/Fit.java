package com.hanxing.mifit;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** FIT 编码，口径与网页版 fitcore.js 完全一致（含 DeviceInfo，避免佳明做高程校正） */
public class Fit {
    private static final int ENUM = 0x00, U8 = 0x02, S16 = 0x83, U16 = 0x84, S32 = 0x85, U32 = 0x86,
            U32Z = 0x8C, F32 = 0x88;
    private static final long FIT_EPOCH = 631065600L;
    private static final double SCALE = 11930464.7111;

    private static long fitSec(long unixSec) { return unixSec - FIT_EPOCH; }

    private static int num(double v, boolean valid, int type) {
        if (!valid) {
            if (type == U8 || type == ENUM) return 0xFF;
            if (type == S32) return 0x7FFFFFFF;
            if (type == U32 || type == U32Z) return 0xFFFFFFFF;
            return 0xFFFF;
        }
        if (type == U8 || type == ENUM) return (int) Math.max(0, Math.min(254, Math.round(v)));
        if (type == S32 || type == S16) return (int) Math.round(v);
        return (int) Math.max(0, Math.round(v));
    }

    private static class W {
        List<byte[]> chunks = new ArrayList<byte[]>();
        Map<Integer, int[][]> defs = new HashMap<Integer, int[][]>();

        void def(int lt, int global, int[][] fields) {
            byte[] b = new byte[fields.length * 3 + 6];
            b[0] = (byte) (0x40 | lt);
            b[1] = 0; b[2] = 0;
            b[3] = (byte) (global & 0xFF);
            b[4] = (byte) ((global >> 8) & 0xFF);
            b[5] = (byte) fields.length;
            for (int i = 0; i < fields.length; i++) {
                b[6 + i * 3] = (byte) fields[i][0];
                b[7 + i * 3] = (byte) fields[i][1];
                b[8 + i * 3] = (byte) fields[i][2];
            }
            chunks.add(b);
            defs.put(lt, fields);
        }

        void data(int lt, Map<Integer, Double> vals) {
            data(lt, vals, null);
        }

        /**
         * @param arrays 数组型字段（如 time_in_hr_zone）已编码好的原始整数值，
         *               元素按 uint32 小端连续写入；普通标量仍走 vals。
         */
        void data(int lt, Map<Integer, Double> vals, Map<Integer, long[]> arrays) {
            int[][] fields = defs.get(lt);
            int size = 1;
            for (int[] f : fields) size += f[1];
            byte[] b = new byte[size];
            b[0] = (byte) (lt & 0x0F);
            int o = 1;
            for (int[] f : fields) {
                int fid = f[0], fsz = f[1], ftype = f[2];
                long[] arr = arrays == null ? null : arrays.get(fid);
                if (arr != null) {
                    int slots = fsz / 4;
                    for (int j = 0; j < slots; j++) {
                        long ev = j < arr.length ? arr[j] : 0L;
                        int p = o + j * 4;
                        b[p] = (byte) (ev & 0xFF);
                        b[p + 1] = (byte) ((ev >> 8) & 0xFF);
                        b[p + 2] = (byte) ((ev >> 16) & 0xFF);
                        b[p + 3] = (byte) ((ev >> 24) & 0xFF);
                    }
                    o += fsz;
                    continue;
                }
                Double dv = vals.get(fid);
                boolean valid = dv != null;
                double v = valid ? dv : 0;
                int iv = num(v, valid, ftype);
                if (fsz == 1) b[o] = (byte) iv;
                else if (fsz == 2) { b[o] = (byte) (iv & 0xFF); b[o + 1] = (byte) ((iv >> 8) & 0xFF); }
                else {
                    b[o] = (byte) (iv & 0xFF);
                    b[o + 1] = (byte) ((iv >> 8) & 0xFF);
                    b[o + 2] = (byte) ((iv >> 16) & 0xFF);
                    b[o + 3] = (byte) ((iv >> 24) & 0xFF);
                }
                o += fsz;
            }
            chunks.add(b);
        }

        byte[] build() {
            int total = 0;
            for (byte[] c : chunks) total += c.length;
            byte[] out = new byte[12 + total + 2];
            out[0] = 12; out[1] = 0x20;
            int prof = 21218;
            out[2] = (byte) (prof & 0xFF);
            out[3] = (byte) ((prof >> 8) & 0xFF);
            out[4] = (byte) (total & 0xFF);
            out[5] = (byte) ((total >> 8) & 0xFF);
            out[6] = (byte) ((total >> 16) & 0xFF);
            out[7] = (byte) ((total >> 24) & 0xFF);
            out[8] = 0x2E; out[9] = 0x46; out[10] = 0x49; out[11] = 0x54;
            int p = 12;
            for (byte[] c : chunks) { System.arraycopy(c, 0, out, p, c.length); p += c.length; }
            int crc = crc16(out, 12 + total);
            out[12 + total] = (byte) (crc & 0xFF);
            out[13 + total] = (byte) ((crc >> 8) & 0xFF);
            return out;
        }
    }

    private static int crc16(byte[] b, int len) {
        int crc = 0;
        for (int i = 0; i < len; i++) {
            crc ^= (b[i] & 0xFF);
            for (int j = 0; j < 8; j++)
                crc = ((crc & 1) != 0) ? ((crc >> 1) ^ 0xA001) : (crc >> 1);
        }
        return crc & 0xFFFF;
    }

    private static void deviceInfo(W w, int lt, long startSec) {
        w.def(lt, 23, new int[][]{
                {253, 4, U32}, {0, 1, U8}, {1, 1, U8}, {2, 2, U16},
                {3, 4, U32Z}, {4, 2, U16}, {5, 2, U16}});
        Map<Integer, Double> v = new HashMap<Integer, Double>();
        v.put(253, (double) fitSec(startSec));
        v.put(0, 0.0); v.put(1, 0.0); v.put(2, 1.0);
        v.put(3, 3702826104.0); v.put(4, 2700.0); v.put(5, 700.0);
        w.data(lt, v);
    }

    /**
     * 写入心率区间配置：user_profile(global 3) 的最大跑步/最大心率，
     * 以及 5 条 hr_zone(global 8)，message_index 0~4 对应 Z1~Z5 的 high_bpm。
     * local type 7/8 在运动文件中原本空闲（0 file_id/1 event/2 record/3 session/
     * 4 activity/5 device_info/6 lap）。
     */
    private static void writeHrZones(W w, int[] z, int maxHr, int rhr) {
        if (z == null || z.length != 5) return;
        for (int i = 0; i < 5; i++) {
            if (z[i] < 40 || z[i] > 230) return;
            if (i > 0 && z[i] <= z[i - 1]) return;
        }
        int max = (maxHr >= 120 && maxHr <= 230) ? maxHr : z[4];
        boolean hasRhr = rhr >= 35 && rhr < 100 && rhr < max - 30;

        // user_profile(global 3)：8=resting_heart_rate，9=default_max_running_hr，
        // 11=default_max_heart_rate；字段按号升序，静息非法时不写 8。
        List<int[]> uf = new ArrayList<int[]>();
        uf.add(new int[]{254, 2, U16});
        if (hasRhr) uf.add(new int[]{8, 1, U8});
        uf.add(new int[]{9, 1, U8});
        uf.add(new int[]{11, 1, U8});
        w.def(7, 3, uf.toArray(new int[0][]));
        Map<Integer, Double> up = new HashMap<Integer, Double>();
        up.put(254, 0.0);
        if (hasRhr) up.put(8, (double) rhr);  // resting_heart_rate
        up.put(9, (double) max);    // default_max_running_heart_rate
        up.put(11, (double) max);   // default_max_heart_rate
        w.data(7, up);

        w.def(8, 8, new int[][]{{254, 2, U16}, {1, 1, U8}});
        for (int i = 0; i < 5; i++) {
            Map<Integer, Double> hz = new HashMap<Integer, Double>();
            hz.put(254, (double) i);
            hz.put(1, (double) z[i]);   // high_bpm
            w.data(8, hz);
        }
    }

    /**
     * 配速区间写成 speed_zone(global 53)。入参是 Z1(慢)→Z5(快) 的每公里秒数，
     * 必须递减；FIT 的 high_value(field 0, uint16, scale 1000, m/s) 是速度上界，
     * 随区间序号递增，因此由 1000/sec 换算。local type 9。
     */
    private static void writePaceZones(W w, int[] secPerKm) {
        if (secPerKm == null || secPerKm.length != 5) return;
        double[] speed = new double[5];
        for (int i = 0; i < 5; i++) {
            if (secPerKm[i] < 120 || secPerKm[i] > 900) return;
            if (i > 0 && secPerKm[i] >= secPerKm[i - 1]) return;
            speed[i] = 1000.0 / secPerKm[i];   // m/s，递增
        }
        w.def(9, 53, new int[][]{{254, 2, U16}, {0, 2, U16}});
        for (int i = 0; i < 5; i++) {
            Map<Integer, Double> sz = new HashMap<Integer, Double>();
            sz.put(254, (double) i);
            sz.put(0, (double) Math.round(speed[i] * 1000.0));  // high_value
            w.data(9, sz);
        }
    }

    /**
     * 功率区间写成 power_zone(global 9)：message_index 0~4 + high_value(field1, uint16, W)。
     * 阈值为递增瓦数上界。local type 10（0~9 已被 file_id/event/record/session/activity/
     * device_info/lap/user_profile/hr_zone/speed_zone 占用）。
     */
    private static void writePowerZones(W w, int[] watts) {
        if (watts == null || watts.length != 5) return;
        for (int i = 0; i < 5; i++) {
            if (watts[i] < 30 || watts[i] > 2000) return;
            if (i > 0 && watts[i] <= watts[i - 1]) return;
        }
        w.def(10, 9, new int[][]{{254, 2, U16}, {1, 2, U16}});
        for (int i = 0; i < 5; i++) {
            Map<Integer, Double> pz = new HashMap<Integer, Double>();
            pz.put(254, (double) i);
            pz.put(1, (double) watts[i]);   // high_value (watts)
            w.data(10, pz);
        }
    }

    /** 心率五档边界是否合法（递增 bpm）。 */
    private static boolean validHrEdges(int[] e) {
        if (e == null || e.length != 5) return false;
        for (int v : e) if (v < 40 || v > 230) return false;
        for (int i = 1; i < 5; i++) if (e[i] <= e[i - 1]) return false;
        return true;
    }

    /** 配速五档边界是否合法（递减 秒/km）。 */
    private static boolean validPaceEdges(int[] e) {
        if (e == null || e.length != 5) return false;
        for (int v : e) if (v < 120 || v > 900) return false;
        for (int i = 1; i < 5; i++) if (e[i] >= e[i - 1]) return false;
        return true;
    }

    /**
     * 按本场逐帧估算功率（W）的分布生成 5 档递增上界：P10/P35/P60/P85/最大值。
     * 功率本身是体重+速度+坡度的估算值，且匀速场分布可能过窄；样本不足或无法拉开
     * 五个有效档时返回 null（不写功率区间，避免编造阈值）。
     */
    private static int[] estimatePowerZones(double[] pw) {
        if (pw == null) return null;
        List<Integer> s = new ArrayList<Integer>();
        for (double p : pw) if (p >= 30 && p <= 2000) s.add((int) Math.round(p));
        if (s.size() < 120) return null;
        java.util.Collections.sort(s);
        int n = s.size();
        int[] e = new int[5];
        int[] q = {10, 35, 60, 85};
        for (int k = 0; k < 4; k++) e[k] = s.get(Math.min(n - 1, n * q[k] / 100));
        e[4] = Math.min(800, s.get(n - 1));
        if (e[4] < 80 || e[4] - e[0] < 40) return null;
        for (int k = 1; k < 5; k++) {
            if (e[k] < e[k - 1] + 5) e[k] = Math.min(800, e[k - 1] + 5);
        }
        if (e[4] < e[3] + 5) return null;
        return e;
    }

    /** 秒数组转 FIT time_in_zone 的编码值（uint32，scale 1000，即毫秒）。 */
    private static long[] toZoneMs(long[] sec) {
        if (sec == null) return null;
        long[] ms = new long[sec.length];
        for (int i = 0; i < sec.length; i++) ms[i] = sec[i] * 1000L;
        return ms;
    }

    /** 小米 category/key → FIT sport */
    public static int sportOf(String cat, String key) {
        String[][] m = {
                {"running", "1"}, {"outdoor_running", "1"}, {"indoor_running", "1"},
                {"playground_running", "1"}, {"trail_running", "1"},
                {"outdoor_riding", "2"}, {"indoor_riding", "2"},
                {"walking", "11"}, {"outdoor_walking", "11"}, {"indoor_walking", "11"},
                {"strength_training", "10"}, {"physical_training", "10"}, {"free_training", "10"},
                {"high_interval_training", "10"}, {"indoor_fitness", "10"}, {"taichi", "10"},
                {"rope_skipping", "10"}, {"rowing_machine", "15"}, {"climbing", "16"},
                {"basketball", "6"}, {"parallel_skiing", "13"}, {"pingpong", "4"},
                {"e_sports", "0"}, {"esports", "0"}, {"motion_sensing_game", "0"}
        };
        for (String[] p : m) if (key != null && p[0].equals(key)) return Integer.parseInt(p[1]);
        for (String[] p : m) if (cat != null && p[0].equals(cat)) return Integer.parseInt(p[1]);
        return 0;
    }

    /**
     * 体重 + 体脂率 + 肌肉量 + 基础代谢 + BMI，写成 weight_scale 消息。
     * 佳明的体重曲线只认这条通道，心率/睡眠/血氧没有写入入口。
     */
    public static byte[] buildBody(long ts, double kg, double fat, double muscle, int bmr, double bmi) {
        W w = new W();
        w.def(0, 0, new int[][]{{0, 1, ENUM}, {1, 2, U16}, {2, 2, U16}, {3, 4, U32Z}, {4, 4, U32}});
        Map<Integer, Double> fid = new HashMap<Integer, Double>();
        fid.put(0, 9.0); fid.put(1, 1.0); fid.put(2, 2700.0);
        fid.put(3, 3702826104.0); fid.put(4, (double) fitSec(ts));
        w.data(0, fid);

        w.def(1, 49, new int[][]{{0, 2, U16}, {1, 1, U8}});
        Map<Integer, Double> fc = new HashMap<Integer, Double>();
        fc.put(0, 700.0); fc.put(1, 0.0);
        w.data(1, fc);

        deviceInfo(w, 2, ts);

        w.def(3, 30, new int[][]{
                {253, 4, U32}, {0, 2, U16}, {1, 2, U16}, {5, 2, U16}, {7, 2, U16}, {13, 2, U16}});
        Map<Integer, Double> ws = new HashMap<Integer, Double>();
        ws.put(253, (double) fitSec(ts));
        ws.put(0, kg * 100.0);
        if (fat > 0) ws.put(1, fat * 100.0);
        if (muscle > 0) ws.put(5, muscle * 100.0);
        if (bmr > 0) ws.put(7, bmr * 4.0);
        if (bmi > 0) ws.put(13, bmi * 10.0);
        w.data(3, ws);

        return w.build();
    }

    /**
     * 由官方汇总（Run）+ 可选逐点数据（Track）生成 FIT。
     * tr 为 null 时只写汇总，Session 里的平均速度等仍取官方字段。
     * kg > 0 时给跑步/步行写入估算功率（record power + session 平均/最大）。
     */
    public static byte[] build(Run r, Track tr) {
        return build(r, tr, 0, null, null);
    }

    public static byte[] build(Run r, Track tr, double kg) {
        return build(r, tr, kg, null, null);
    }

    public static byte[] build(Run r, Track tr, double kg, int[] hrZones) {
        return build(r, tr, kg, hrZones, null);
    }

    /** 兼容旧调用：未显式给最大心率时由心率区间末档推断。 */
    public static byte[] build(Run r, Track tr, double kg, int[] hrZones, int[] paceSec) {
        return build(r, tr, kg, hrZones, paceSec, 0, 0);
    }

    /**
     * hrZones 非 null 且为 5 个递增 bpm 上限时，额外写入 user_profile 最大心率
     * 与 5 条 hr_zone（Z1~Z5）；paceSec 为 5 个递减的每公里秒数（慢→快），
     * 非 null 时写入 5 条 speed_zone；maxHr>0 时作为 user_profile 最大心率。
     * 供佳明/第三方读取。
     */
    public static byte[] build(Run r, Track tr, double kg, int[] hrZones,
                               int[] paceSec, int zoneMaxHr, int zoneRhr) {
        long start = r.start;
        int dur = r.timer;
        long end = r.end > 0 ? r.end : start + dur;
        int elapsed = end > start ? (int) (end - start) : dur;

        double dist = r.dist;
        int cal = r.cal, steps = r.steps;
        double avgSpeed = (!r.calibratedDistance && r.rep.optDouble("avg_speed", 0) > 0)
                ? r.rep.optDouble("avg_speed", 0) / 3.6
                : (dur > 0 ? dist / dur : 0);
        double maxSpeed = r.rep.optDouble("max_speed", 0) > 0
                ? r.rep.optDouble("max_speed", 0) / 3.6 : avgSpeed;
        int avgHr = (int) Math.round(r.avgHr), maxHr = (int) Math.round(r.maxHr);
        int sport = sportOf(r.category, r.key);
        boolean half = (sport == 1);
        int avgCad = r.avgCad > 0 ? Math.max(1, (int) Math.round(r.avgCad / (half ? 2 : 1))) : 0;
        int maxCad = r.maxCad > 0 ? Math.max(1, (int) Math.round(r.maxCad / (half ? 2 : 1))) : 0;
        int ascent = (int) Math.round(r.ascent), descent = (int) Math.round(r.descent);
        double vamp = r.vamp, ct = r.ct, vsr = r.vsr, stride = r.stride;

        // 功率只对跑步和步行做（骑行没有可靠的功率来源，宁可不写）
        boolean wantPower = kg > 0 && (sport == 1 || sport == 11);
        boolean walk = (sport == 11);
        double pAvg = 0, pMax = 0;

        W w = new W();
        w.def(0, 0, new int[][]{{0, 1, ENUM}, {1, 2, U16}, {2, 2, U16}, {3, 4, U32Z}, {4, 4, U32}});
        Map<Integer, Double> fileId = new HashMap<Integer, Double>();
        fileId.put(0, 4.0); fileId.put(1, 1.0); fileId.put(2, 2700.0);
        fileId.put(3, 3702826104.0); fileId.put(4, (double) fitSec(start));
        w.data(0, fileId);

        deviceInfo(w, 5, start);

        writeHrZones(w, hrZones, zoneMaxHr, zoneRhr);
        writePaceZones(w, paceSec);

        w.def(1, 21, new int[][]{{253, 4, U32}, {0, 1, ENUM}, {1, 1, ENUM}});
        Map<Integer, Double> ev = new HashMap<Integer, Double>();
        ev.put(253, (double) fitSec(start)); ev.put(0, 0.0); ev.put(1, 0.0);
        w.data(1, ev);

        if (tr != null && !tr.harness.isEmpty()) {
            List<Track.Frame> hs = tr.harness;
            // 旧室内协议（如记录 v9 p3）帧内没有距离、段汇总也解不出里程，Track 累计距离为 0。
            // 此时用官方校准总距离按采样秒均匀铺开，否则 record distance 全 0、每公里自动计圈无法切分。
            // 已有官方分段（proto22/23 段块）时不能覆盖，否则 5km/间歇段距离会被抹平。
            if (r.dist > 100 && tr.totalDist < r.dist * 0.5
                    && (tr.laps == null || tr.laps.isEmpty())) {
                int dm = hs.size();
                for (int di = 0; di < dm; di++) {
                    hs.get(di).dist = r.dist * (di + 1) / dm;
                }
                tr.totalDist = r.dist;
            }
            boolean hasGps = false, hasHr = false, hasCad = false, hasStep = false,
                    hasStance = false, hasVamp = false, hasVsr = false, hasAlt = false;
            for (int i = 0; i < hs.size(); i++) {
                Track.Frame h = hs.get(i);
                if (!Double.isNaN(h.lat)) hasGps = true;
                if (h.hr > 0 && h.hr < 260) hasHr = true;
                if (h.cad > 0 && h.cad < 260) hasCad = true;
                if (h.stride > 30 && h.stride < 300) hasStep = true;
                if (h.ct > 50 && h.ct < 1000) hasStance = true;
                if (h.vamp > 0 && h.vamp < 500) hasVamp = true;
                if (h.vsr > 0 && h.vsr < 500) hasVsr = true;
                double a = tr.smAlt[i];
                if (a > 0 && a < 9000) hasAlt = true;
            }
            List<int[]> rf = new ArrayList<int[]>();
            rf.add(new int[]{253, 4, U32});
            if (hasGps) { rf.add(new int[]{0, 4, S32}); rf.add(new int[]{1, 4, S32}); }
            if (hasAlt) rf.add(new int[]{2, 2, U16});
            if (hasHr) rf.add(new int[]{3, 1, U8});
            if (hasCad) rf.add(new int[]{4, 1, U8});
            rf.add(new int[]{5, 4, U32});
            rf.add(new int[]{6, 2, U16});
            if (wantPower) rf.add(new int[]{7, 2, U16});
            if (hasVamp) rf.add(new int[]{39, 2, U16});
            if (hasStance) rf.add(new int[]{41, 2, U16});
            if (hasVsr) rf.add(new int[]{83, 2, U16});
            if (hasStep) rf.add(new int[]{85, 2, U16});
            w.def(2, 20, rf.toArray(new int[0][]));

            double ps = 0;
            int pc = 0;
            for (int i = 0; i < hs.size(); i++) {
                Track.Frame h = hs.get(i);
                Map<Integer, Double> v = new HashMap<Integer, Double>();
                v.put(253, (double) fitSec(h.ts));
                v.put(5, Math.round(h.dist * 100) * 1.0);
                if (h.speed > 0) v.put(6, Math.round(h.speed * 1000) * 1.0);
                if (wantPower) {
                    double p = framePower(kg, h, i, hs, tr, walk);
                    if (p > 0) {
                        v.put(7, Math.round(p) * 1.0);
                        ps += p;
                        pc++;
                        if (p > pMax) pMax = p;
                    }
                }
                if (hasGps) {
                    if (!Double.isNaN(h.lat)) v.put(0, Math.round(h.lat * SCALE) * 1.0);
                    if (!Double.isNaN(h.lng)) v.put(1, Math.round(h.lng * SCALE) * 1.0);
                }
                double a = tr.smAlt[i];
                if (hasAlt && a > 0 && a < 9000) v.put(2, Math.round((a + 500) * 5) * 1.0);
                if (hasHr && h.hr > 0 && h.hr < 260) v.put(3, Math.round(h.hr) * 1.0);
                if (hasCad && h.cad > 0 && h.cad < 260) v.put(4, Math.max(1, Math.round(h.cad / 2)) * 1.0);
                if (hasVamp && h.vamp > 0 && h.vamp < 500) v.put(39, Math.round(h.vamp * 10) * 1.0);
                if (hasStance && h.ct > 50 && h.ct < 1000) v.put(41, Math.round(h.ct * 10) * 1.0);
                if (hasVsr && h.vsr > 0 && h.vsr < 500) v.put(83, Math.round(h.vsr / 10 * 100) * 1.0);
                if (hasStep && h.stride > 30 && h.stride < 300) v.put(85, Math.round(h.stride * 100) * 1.0);
                w.data(2, v);
            }
            if (pc > 0) pAvg = ps / pc;
            ev = new HashMap<Integer, Double>();
            ev.put(253, (double) fitSec(end)); ev.put(0, 0.0); ev.put(1, 1.0);
            w.data(1, ev);
        } else {
            ev = new HashMap<Integer, Double>();
            ev.put(253, (double) fitSec(end)); ev.put(0, 0.0); ev.put(1, 1.0);
            w.data(1, ev);
        }

        // 区间时长统计序列：与 record 同源的完整帧 + 真实时间戳。
        // 详情页 tr.hr/pace/mtArr 是最多 300 点抽样且横轴存的是帧索引，不能用于精确时长。
        int zn = (tr != null && tr.harness != null) ? tr.harness.size() : 0;
        double[] zHr = new double[zn], zPace = new double[zn],
                zPw = new double[zn], zMt = new double[zn];
        int[] powerZones = null;
        if (zn > 0) {
            for (int zi = 0; zi < zn; zi++) {
                Track.Frame zh = tr.harness.get(zi);
                zMt[zi] = zh.ts;
                zHr[zi] = zh.hr;
                zPace[zi] = zh.pace > 0 ? zh.pace : (zh.speed > 0 ? 1000.0 / zh.speed : 0);
                if (wantPower) zPw[zi] = framePower(kg, zh, zi, tr.harness, tr, walk);
            }
            if (wantPower) {
                powerZones = estimatePowerZones(zPw);
                if (powerZones != null) writePowerZones(w, powerZones);
            }
        }
        long[] hrDwell = (zn > 0 && validHrEdges(hrZones))
                ? ZoneStats.dwell(zHr, zMt, ZoneStats.KIND_HR, hrZones) : null;
        long[] paceDwell = (zn > 0 && validPaceEdges(paceSec))
                ? ZoneStats.dwell(zPace, zMt, ZoneStats.KIND_PACE, paceSec) : null;
        long[] powerDwell = (powerZones != null)
                ? ZoneStats.dwell(zPw, zMt, ZoneStats.KIND_POWER, powerZones) : null;
        if (hrDwell != null && ZoneStats.sum(hrDwell) <= 0) hrDwell = null;
        if (paceDwell != null && ZoneStats.sum(paceDwell) <= 0) paceDwell = null;
        if (powerDwell != null && ZoneStats.sum(powerDwell) <= 0) powerDwell = null;

        // 计圈/分段：优先用手表 record 里的官方段块（长距离 5km 自动圈、间歇工作/休息组、手动圈）；
        // 没有官方多分段时，再按整公里刻度自动切，最后一段为余数。
        int lapCount = 0;
        if (tr != null && !tr.harness.isEmpty() && r.dist > 100) {
            List<Track.Frame> lh = tr.harness;
            List<int[]> lf = new ArrayList<int[]>();
            lf.add(new int[]{253, 4, U32});
            lf.add(new int[]{254, 2, U16});
            lf.add(new int[]{2, 4, U32});
            lf.add(new int[]{7, 4, U32}); lf.add(new int[]{8, 4, U32}); lf.add(new int[]{9, 4, U32});
            lf.add(new int[]{13, 2, U16}); lf.add(new int[]{14, 2, U16});
            if (avgHr > 0) { lf.add(new int[]{15, 1, U8}); lf.add(new int[]{16, 1, U8}); }
            if (avgCad > 0) { lf.add(new int[]{17, 1, U8}); lf.add(new int[]{18, 1, U8}); }
            if (pAvg > 0) { lf.add(new int[]{19, 2, U16}); lf.add(new int[]{20, 2, U16}); }
            lf.add(new int[]{21, 2, U16}); lf.add(new int[]{22, 2, U16});
            lf.add(new int[]{24, 1, ENUM}); lf.add(new int[]{25, 1, ENUM}); lf.add(new int[]{39, 1, ENUM});
            if (vamp > 0) lf.add(new int[]{77, 2, U16});
            if (ct > 0) lf.add(new int[]{79, 2, U16});
            if (vsr > 0) lf.add(new int[]{118, 2, U16});
            if (stride > 0) lf.add(new int[]{120, 2, U16});
            // 每圈 time_in_hr_zone(57)/speed(58)/power(60)，各 5 档 uint32 毫秒
            if (hrDwell != null) lf.add(new int[]{57, 5 * 4, U32});
            if (paceDwell != null) lf.add(new int[]{58, 5 * 4, U32});
            if (powerDwell != null) lf.add(new int[]{60, 5 * 4, U32});
            w.def(6, 19, lf.toArray(new int[0][]));

            int n = lh.size();
            List<LapSpan> spans = new ArrayList<LapSpan>();

            if (tr.laps != null && tr.laps.size() >= 2) {
                // 官方分段：区间、距离、时长都以段块为准，不再二次按公里切。
                for (int li = 0; li < tr.laps.size(); li++) {
                    Track.Lap L = tr.laps.get(li);
                    int k0 = Math.max(0, L.f0);
                    int k1 = Math.min(n - 1, L.f1);
                    if (k1 < k0) continue;
                    long t0 = L.startTs, t1 = L.endTs;
                    if (t1 <= t0) t1 = t0 + 1;
                    int sec = L.timerSec > 0 ? L.timerSec : (int) (t1 - t0);
                    if (sec < 1) sec = 1;
                    double dL = L.dist;
                    if (!(dL > 0.5)) {
                        double d0 = (k0 == 0) ? 0 : lh.get(k0 - 1).dist;
                        dL = Math.max(0, lh.get(k1).dist - d0);
                    }
                    spans.add(new LapSpan(k0, k1, t0, t1, dL, sec, L.trigger));
                }
            } else {
                // 整公里自动圈：帧累计距离按秒会越过公里线 1~3m，圈距离直接用刻度值，
                // 保证佳明里每圈精确 1.00km，末段为余数。
                int si = 0, li = 0;
                long lapStartTs = lh.get(0).ts;
                double totalD = lh.get(n - 1).dist;
                double cut = 1000.0;
                for (int i = 0; i < n; i++) {
                    double d = lh.get(i).dist;
                    if (i != n - 1 && d < cut) continue;
                    long t0 = lapStartTs, t1 = lh.get(i).ts;
                    if (t1 <= t0) t1 = t0 + 1;
                    double d0 = (si == 0) ? 0 : lh.get(si - 1).dist;
                    double dFrame = lh.get(i).dist - d0;
                    double dL = Math.max(0, Math.min(1000.0, totalD - li * 1000.0));
                    if (dL < 0.5) dL = dFrame;
                    int sec = (int) (t1 - t0);
                    if (sec < 1) sec = 1;
                    spans.add(new LapSpan(si, i, t0, t1, dL, sec, 2));
                    li++;
                    si = i + 1;
                    lapStartTs = t1;
                    while (cut <= lh.get(i).dist) cut += 1000.0;
                }
            }

            // 先收集每圈原始平滑爬升，最后统一锚定到官方总爬升，避免圈之和与 Session 不一致
            List<Map<Integer, Double>> lapRows = new ArrayList<Map<Integer, Double>>();
            List<Map<Integer, long[]>> lapZoneArrays = new ArrayList<Map<Integer, long[]>>();
            List<Double> lapAscRaw = new ArrayList<Double>();
            List<Double> lapDescRaw = new ArrayList<Double>();
            double rawAscAll = 0, rawDescAll = 0;
            for (int zi = 0; zi < spans.size(); zi++) {
                LapSpan sp = spans.get(zi);
                int si = sp.k0, i = sp.k1;
                long t0 = sp.t0, t1 = sp.t1;
                int sec = sp.sec;
                double dL = sp.dist;
                double vMaxL = 0;
                int hrSum = 0, hrN = 0, hrMaxL = 0, cadSum = 0, cadN = 0, cadMaxL = 0;
                double pSum = 0, pMaxL = 0; int pN = 0;
                double ascL = 0, descL = 0;
                double vpSum = 0, ctSum = 0, vsSum = 0, stSum = 0;
                int vpN = 0, ctN = 0, vsN = 0, stN = 0;
                for (int k = si; k <= i; k++) {
                    Track.Frame h = lh.get(k);
                    if (h.speed > 0) { if (h.speed > vMaxL) vMaxL = h.speed; }
                    int hrV = (int) Math.round(h.hr);
                    if (hrV > 0 && hrV < 260) { hrSum += hrV; hrN++; if (hrV > hrMaxL) hrMaxL = hrV; }
                    if (h.cad > 0 && h.cad < 260) {
                        int c = Math.max(1, (int) Math.round(h.cad / 2));
                        cadSum += c; cadN++; if (c > cadMaxL) cadMaxL = c;
                    }
                    if (wantPower) {
                        double p = framePower(kg, h, k, lh, tr, walk);
                        if (p > 0) { pSum += p; pN++; if (p > pMaxL) pMaxL = p; }
                    }
                    if (k > si && tr.smAlt != null && tr.smAlt.length > k) {
                        double a0 = tr.smAlt[k - 1], a1 = tr.smAlt[k];
                        if (a0 > 0 && a1 > 0) { double dd = a1 - a0; if (dd > 0) ascL += dd; else descL -= dd; }
                    }
                    if (h.vamp > 0 && h.vamp < 500) { vpSum += h.vamp; vpN++; }
                    if (h.ct > 50 && h.ct < 1000) { ctSum += h.ct; ctN++; }
                    if (h.vsr > 0 && h.vsr < 500) { vsSum += h.vsr; vsN++; }
                    if (h.stride > 30 && h.stride < 300) { stSum += h.stride; stN++; }
                }
                Map<Integer, Double> lv = new HashMap<Integer, Double>();
                lv.put(253, (double) fitSec(t1));
                lv.put(254, (double) zi);
                lv.put(2, (double) fitSec(t0));
                lv.put(7, Math.round(sec * 1000) * 1.0);
                lv.put(8, Math.round(sec * 1000) * 1.0);
                lv.put(9, Math.round(dL * 100) * 1.0);
                lv.put(13, Math.round((sec > 0 ? dL / sec : 0) * 1000) * 1.0);
                lv.put(14, Math.round(vMaxL * 1000) * 1.0);
                if (avgHr > 0) {
                    lv.put(15, hrN > 0 ? (double) (hrSum / hrN) : 255.0);
                    lv.put(16, hrN > 0 ? (double) hrMaxL : 255.0);
                }
                if (avgCad > 0) {
                    lv.put(17, cadN > 0 ? (double) (cadSum / cadN) : 255.0);
                    lv.put(18, cadN > 0 ? (double) cadMaxL : 255.0);
                }
                if (pAvg > 0) {
                    lv.put(19, pN > 0 ? Math.round(pSum / pN) * 1.0 : 0.0);
                    lv.put(20, Math.round(pMaxL) * 1.0);
                }
                lv.put(21, Math.round(ascL) * 1.0);
                lv.put(22, Math.round(descL) * 1.0);
                rawAscAll += ascL;
                rawDescAll += descL;
                // 2=距离自动计圈；0=手动/训练组（间歇工作与休息段）
                lv.put(24, (double) sp.trigger);
                lv.put(25, (double) sport);
                lv.put(39, 0.0);
                if (vamp > 0) lv.put(77, vpN > 0 ? Math.round(vpSum / vpN * 10) * 1.0 : 0.0);
                if (ct > 0) lv.put(79, ctN > 0 ? Math.round(ctSum / ctN * 10) * 1.0 : 0.0);
                if (vsr > 0) lv.put(118, vsN > 0 ? Math.round(vsSum / vsN / 10 * 100) * 1.0 : 0.0);
                if (stride > 0) lv.put(120, stN > 0 ? Math.round(stSum / stN * 100) * 1.0 : 0.0);
                lapRows.add(lv);
                lapAscRaw.add(ascL);
                lapDescRaw.add(descL);

                // 该圈各档停留毫秒；字段是否在 definition 中由整场是否有有效区间决定
                Map<Integer, long[]> lz = new HashMap<Integer, long[]>();
                if (hrDwell != null) {
                    lz.put(57, toZoneMs(ZoneStats.dwell(
                            java.util.Arrays.copyOfRange(zHr, si, i + 1),
                            java.util.Arrays.copyOfRange(zMt, si, i + 1),
                            ZoneStats.KIND_HR, hrZones)));
                }
                if (paceDwell != null) {
                    lz.put(58, toZoneMs(ZoneStats.dwell(
                            java.util.Arrays.copyOfRange(zPace, si, i + 1),
                            java.util.Arrays.copyOfRange(zMt, si, i + 1),
                            ZoneStats.KIND_PACE, paceSec)));
                }
                if (powerDwell != null) {
                    lz.put(60, toZoneMs(ZoneStats.dwell(
                            java.util.Arrays.copyOfRange(zPw, si, i + 1),
                            java.util.Arrays.copyOfRange(zMt, si, i + 1),
                            ZoneStats.KIND_POWER, powerZones)));
                }
                lapZoneArrays.add(lz);
            }
            lapCount = lapRows.size();
            // 有官方总爬升时，把各圈平滑爬升等比锚定到该总量，保证 Lap 之和 = Session；
            // 官方值缺失则保留逐点平滑累加。
            double kAsc = (ascent > 0 && rawAscAll > 1.0) ? ascent / rawAscAll : 1.0;
            double kDesc = (descent > 0 && rawDescAll > 1.0) ? descent / rawDescAll : 1.0;
            for (int li2 = 0; li2 < lapRows.size(); li2++) {
                Map<Integer, Double> row = lapRows.get(li2);
                double aV = lapAscRaw.get(li2) * kAsc;
                double dV = lapDescRaw.get(li2) * kDesc;
                row.put(21, (double) Math.max(0, Math.round(aV)));
                row.put(22, (double) Math.max(0, Math.round(dV)));
                w.data(6, row, lapZoneArrays.get(li2));
            }
        }

        // 整场区间时长 hrDwell/paceDwell/powerDwell 已在计圈前基于完整帧算好。
        List<int[]> sf = new ArrayList<int[]>();
        sf.add(new int[]{2, 4, U32}); sf.add(new int[]{5, 1, ENUM}); sf.add(new int[]{6, 1, ENUM});
        sf.add(new int[]{7, 4, U32}); sf.add(new int[]{8, 4, U32}); sf.add(new int[]{9, 4, U32});
        sf.add(new int[]{10, 4, U32});
        sf.add(new int[]{11, 2, U16}); sf.add(new int[]{14, 2, U16}); sf.add(new int[]{15, 2, U16});
        sf.add(new int[]{16, 1, U8}); sf.add(new int[]{17, 1, U8}); sf.add(new int[]{18, 1, U8});
        sf.add(new int[]{19, 1, U8});
        if (ascent > 0) sf.add(new int[]{22, 2, U16});
        if (descent > 0) sf.add(new int[]{23, 2, U16});
        if (vamp > 0) sf.add(new int[]{89, 2, U16});
        if (ct > 0) sf.add(new int[]{91, 2, U16});
        if (vsr > 0) sf.add(new int[]{132, 2, U16});
        if (stride > 0) sf.add(new int[]{134, 2, U16});
        if (pAvg > 0) { sf.add(new int[]{20, 2, U16}); sf.add(new int[]{21, 2, U16}); }
        if (lapCount > 0) {
            sf.add(new int[]{25, 2, U16});   // first_lap_index
            sf.add(new int[]{26, 2, U16});   // num_laps
        }
        // time_in_hr_zone(65)/speed(66)/power(68)：各 5 档 uint32，scale 1000（毫秒）
        if (hrDwell != null) sf.add(new int[]{65, 5 * 4, U32});
        if (paceDwell != null) sf.add(new int[]{66, 5 * 4, U32});
        if (powerDwell != null) sf.add(new int[]{68, 5 * 4, U32});
        w.def(3, 18, sf.toArray(new int[0][]));

        Map<Integer, Double> sv = new HashMap<Integer, Double>();
        sv.put(2, (double) fitSec(start));
        sv.put(5, (double) sport);
        sv.put(6, 0.0);
        sv.put(7, Math.round(elapsed * 1000) * 1.0);
        sv.put(8, Math.round(dur * 1000) * 1.0);
        sv.put(9, dist * 100);
        if (steps > 0) sv.put(10, (double) steps);
        if (cal > 0) sv.put(11, (double) cal);
        sv.put(14, Math.round(avgSpeed * 1000) * 1.0);
        sv.put(15, Math.round(maxSpeed * 1000) * 1.0);
        if (avgHr > 0) sv.put(16, (double) avgHr);
        if (maxHr > 0) sv.put(17, (double) maxHr);
        if (avgCad > 0) sv.put(18, (double) avgCad);
        if (maxCad > 0) sv.put(19, (double) maxCad);
        if (ascent > 0) sv.put(22, (double) ascent);
        if (descent > 0) sv.put(23, (double) descent);
        if (vamp > 0) sv.put(89, Math.round(vamp * 100) * 1.0);
        if (ct > 0) sv.put(91, Math.round(ct * 10) * 1.0);
        if (vsr > 0) sv.put(132, Math.round(vsr * 100) * 1.0);
        if (stride > 0) sv.put(134, Math.round(stride * 100) * 1.0);
        if (pAvg > 0) { sv.put(20, Math.round(pAvg) * 1.0); sv.put(21, Math.round(pMax) * 1.0); }
        if (lapCount > 0) { sv.put(25, 0.0); sv.put(26, (double) lapCount); }
        Map<Integer, long[]> zoneArrays = new HashMap<Integer, long[]>();
        if (hrDwell != null) zoneArrays.put(65, toZoneMs(hrDwell));
        if (paceDwell != null) zoneArrays.put(66, toZoneMs(paceDwell));
        if (powerDwell != null) zoneArrays.put(68, toZoneMs(powerDwell));
        w.data(3, sv, zoneArrays.isEmpty() ? null : zoneArrays);

        w.def(4, 34, new int[][]{{253, 4, U32}, {0, 4, U32}, {1, 2, U16},
                {2, 1, ENUM}, {3, 1, ENUM}, {4, 1, ENUM}});
        Map<Integer, Double> av = new HashMap<Integer, Double>();
        av.put(253, (double) fitSec(end));
        av.put(0, Math.round(dur * 1000) * 1.0);
        av.put(1, 1.0); av.put(2, 0.0); av.put(3, 26.0); av.put(4, 1.0);
        w.data(4, av);

        return w.build();
    }

    /** 一个待写 FIT lap 的逐点闭区间及其官方距离/时长/触发类型。 */
    private static final class LapSpan {
        final int k0, k1, trigger;
        final long t0, t1;
        final double dist;
        final int sec;
        LapSpan(int k0, int k1, long t0, long t1, double dist, int sec, int trigger) {
            this.k0 = k0; this.k1 = k1; this.t0 = t0; this.t1 = t1;
            this.dist = dist; this.sec = sec; this.trigger = trigger;
        }
    }

    /** 单帧功率：优先设备真实 runningPower，否则用体重 + 速度 + 坡度（平滑海拔差分）估算 */
    private static double framePower(double kg, Track.Frame h, int i, List<Track.Frame> hs,
                                     Track tr, boolean walk) {
        if (h == null) return 0;
        if (h.power > 0 && h.power < 2000) return h.power;
        double v = h.speed;
        if (kg <= 0 || v <= 0.2) return 0;
        double grade = 0;
        if (i > 0 && tr.smAlt != null && tr.smAlt.length > i) {
            double a0 = tr.smAlt[i - 1], a1 = tr.smAlt[i];
            double d0 = hs.get(i - 1).dist, d1 = hs.get(i).dist;
            if (a1 > 0 && a0 > 0 && d1 > d0) {
                grade = (a1 - a0) / (d1 - d0);
                if (grade > 0.15) grade = 0.15;
                if (grade < -0.15) grade = -0.15;
            }
        }
        double cr = walk ? Power.WALK_CR : Power.RUN_CR;
        double p = kg * v * 9.81 * (cr + grade);
        // 估算兜底：坏速度/海拔残余尖峰不应产生上千瓦的离谱功率
        if (p > 800) p = 800;
        return p > 0 ? p : 0;
    }

    /** 文件名：2026-11-11_2004_户外跑步_12.5km.fit */
    public static String fileName(Run r) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(r.start * 1000);
        String label = r.label().replace("/", "");
        return String.format("%04d-%02d-%02d_%02d%02d_%s_%.1fkm.fit",
                c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE), label, r.dist / 1000.0);
    }
}
