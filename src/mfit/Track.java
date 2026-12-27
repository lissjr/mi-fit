package com.hanxing.mifit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 逐点轨迹解码 + 分析（心率/速度/配速/海拔曲线、累计距离、地图轨迹）。
 * 与网页版 fitcore.js 的 analyze() 口径完全一致。
 */
public class Track {

    public static class Frame {
        long ts;
        int idx;
        double hr, cad, pace, alt, cal, steps, stride, ct, vamp, vsr, speed, power;
        double lat = Double.NaN, lng = Double.NaN;
        double dist;                      // 累计距离（米）
        double w;                         // 旧室内协议帧内原始速度/距离增量权重
        Seg seg;
    }

    public static class Seg {
        long resume;
        double dist, dur, alt0;
        double count;
        int flag;                       // 段头状态字节（proto22/23 偏移12）
        boolean gpsOnly;
        List<double[]> pts = new ArrayList<double[]>(); // hr,cad,alt,spd
    }

    /**
     * 官方分段（小米“分段/计圈”）在逐点序列上的闭区间。
     * 来源是 record 里的独立段块：长距离自动圈（如每 5km）、间歇工作/休息组、手动圈或暂停断点。
     */
    public static class Lap {
        public int f0, f1;              // harness 下标闭区间
        public long startTs, endTs;
        public int timerSec;
        public double dist;
        public int trigger;             // FIT lap_trigger：2=距离自动圈，0=手动/训练组
    }

    public static class Gpt {
        long ts;
        double lat, lng, spd, alt;
    }

    public int recProto, recVer, gpsVer;
    public long startTs;
    public List<Frame> harness = new ArrayList<Frame>();
    public double[] smAlt = new double[0];
    public double totalDist;
    public int timer;
    public int elapsed;
    /** 官方分段；仅当 record 含 ≥2 个有效距离段时非空，否则导出层回退到整公里自动切圈。 */
    public List<Lap> laps;

    // 曲线（抽样后）
    public double[] t, mtArr, hr, pace, alt, cad, spd, stride, ct, vamp, vsr;
    // 地图轨迹：[lat, lng, speed(m/s), dist(米)]
    public List<double[]> track = new ArrayList<double[]>();

    // 汇总（逐点算出来的，用于和官方汇总对照）
    public double avgHr, maxHr, avgCad, maxCad, ascent, descent, maxSpeed, avgSpeed;

    public boolean selfTest = false;   // 有曲线数据

    private static double u8(byte[] b, int o) { return b[o] & 0xFF; }
    private static long u32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8) | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }
    private static int u16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    private static float f32(byte[] b, int o) {
        return Float.intBitsToFloat((int) u32(b, o));
    }

    // ---------- record ----------
    private static final Object[][] V9 = {
            {new String[]{"newCalories", "newSteps"}, 1, new int[][]{{4, 4}, {0, 4}}},
            {new String[]{"heartRate"}, 1, null},
            {new String[]{"altitude"}, 4, null},
            {new String[]{"newDistance"}, 2, null},
            {new String[]{"stride"}, 1, null},
            {new String[]{"impactForce", "contactTime", "flightTime"}, 4, new int[][]{{26, 6}, {13, 13}, {0, 13}}},
            {new String[]{"contactRatio"}, 1, null},
            {new String[]{"cadence"}, 1, null},
            {new String[]{"pace"}, 2, null},
            {new String[]{"equalIntensityPace"}, 2, null},
            {new String[]{"runningPower"}, 2, null},
            {new String[]{"verticalStrideRatio"}, 2, null},
            {new String[]{"verticalAmplitude"}, 2, null}
    };

    private static List<Seg> decodeRecord(byte[] buf, Track out) {
        List<Seg> segs = new ArrayList<Seg>();
        if (buf == null || buf.length < 12) return segs;
        out.startTs = u32(buf, 0);
        out.recVer = (int) u8(buf, 5);
        out.recProto = (int) u8(buf, 6);
        int n = buf.length;

        if (out.recProto == 23) {
            int o = 12;
            while (n - o >= 23) {
                Seg s = new Seg();
                s.alt0 = f32(buf, o);
                long count = u32(buf, o + 4);
                s.resume = u32(buf, o + 8);
                s.flag = (int) u8(buf, o + 12);
                s.dist = u32(buf, o + 13);
                s.dur = u32(buf, o + 17);
                o += 23;
                if (count <= 0 || count > 40000 || o + count * 13 > n + 1) break;
                for (int p = 0; p < count; p++) {
                    int hr = (int) u8(buf, o + 1);
                    int spd10 = (int) u8(buf, o + 8);
                    int alt = u16(buf, o + 2);
                    s.pts.add(new double[]{
                            (hr >= 30 && hr <= 230) ? hr : 0,
                            0,
                            alt,
                            spd10 > 0 ? spd10 / 36.0 : 0});
                    o += 13;
                }
                segs.add(s);
            }
            return segs;
        }
        if (out.recProto == 3) return decodeIndoorFixed(buf, out);
        if (out.recProto != 22) return segs;

        int vlen = 7, off = 8 + vlen;
        int[] validity = new int[vlen];
        for (int i = 0; i < vlen; i++) validity[i] = (int) u8(buf, 8 + i);

        List<Object[]> present = new ArrayList<Object[]>();
        for (int k = 0; k < V9.length; k++) {
            String[] names = (String[]) V9[k][0];
            int size = (Integer) V9[k][1];
            int[][] bits = (int[][]) V9[k][2];
            int nib = ((k % 2 == 0) ? (validity[k >> 1] >> 4) : validity[k >> 1]) & 0x0F;
            if ((nib & 8) != 0) {
                boolean[] valid = new boolean[names.length];
                for (int b = 0; b < names.length; b++) valid[b] = (nib & (4 >> b)) != 0;
                present.add(new Object[]{names, size, bits, valid});
            }
        }

        int o = off;
        int per = 0;                       // 每个点占的字节数（按有效字段算）
        for (Object[] f : present) per += (Integer) f[1];
        while (n - o >= 27) {
            Seg s = new Seg();
            s.alt0 = f32(buf, o);
            long count = u32(buf, o + 4);
            s.resume = u32(buf, o + 8);
            s.flag = (int) u8(buf, o + 12);
            s.dist = u32(buf, o + 13);
            s.dur = u32(buf, o + 17);
            o += 27;
            // 文件被截断或字段表异常时，别按坏掉的 count 一路读到缓冲区外
            if (count <= 0 || per <= 0 || count > 200000L || o + count * per > n) break;
            for (int p = 0; p < count; p++) {
                double hr = 0, cad = 0, alt = 0, stride = 0, ct = 0, vamp = 0, vsr = 0, cal = 0, steps = 0;
                double pace = 0, runPower = 0;
                for (Object[] f : present) {
                    String[] nm = (String[]) f[0];
                    int sz = (Integer) f[1];
                    int[][] bt = (int[][]) f[2];
                    boolean[] vd = (boolean[]) f[3];
                    long val = sz == 1 ? (long) u8(buf, o) : (sz == 2 ? (long) u16(buf, o)
                            : (sz == 4 ? u32(buf, o) : 0L));
                    o += sz;
                    for (int w = 0; w < nm.length; w++) {
                        if (!vd[w]) continue;
                        double v = (bt == null || bt[w] == null) ? val
                                : (val >>> bt[w][0]) & ((1L << bt[w][1]) - 1);
                        switch (nm[w]) {
                            case "heartRate": hr = v; break;
                            case "cadence": cad = v; break;
                            case "altitude": alt = v; break;
                            case "stride": stride = v; break;
                            case "contactTime": ct = v; break;
                            case "verticalAmplitude": vamp = v; break;
                            case "verticalStrideRatio": vsr = v; break;
                            case "newCalories": cal = v; break;
                            case "newSteps": steps = v; break;
                            case "pace": pace = v; break;
                            case "runningPower": runPower = v; break;
                            default: break;
                        }
                    }
                }
                s.pts.add(new double[]{hr, cad, alt, 0, stride, ct, vamp, vsr, cal, steps,
                        pace, runPower});
            }
            segs.add(s);
        }
        return segs;
    }

    // 旧室内跑步定长记录（实测 v9 / proto 3）：8B 文件头 + 汇总/圈信息块，其后为每秒 18B 帧。
    // 已确认帧内偏移：步幅 cm@0、步频@6、心率@16；无累计距离与帧时间戳，时间从起始秒按帧序推算。
    private static final int IF_LEN = 18, IF_STRIDE = 0, IF_CAD = 6, IF_HR = 16, IF_SPD = 17;

    private static boolean indoorFieldOk(byte[] b, int o) {
        int st = (int) u8(b, o + IF_STRIDE);
        int ca = (int) u8(b, o + IF_CAD);
        int hr = (int) u8(b, o + IF_HR);
        return (st == 0 || (st >= 80 && st <= 240))
                && (ca == 0 || (ca >= 60 && ca <= 210))
                && (hr == 0 || (hr >= 50 && hr <= 210));
    }

    private static boolean indoorStrong(byte[] b, int o) {
        int n = 0;
        int st = (int) u8(b, o + IF_STRIDE);
        int ca = (int) u8(b, o + IF_CAD);
        int hr = (int) u8(b, o + IF_HR);
        if (st >= 80 && st <= 240) n++;
        if (ca >= 60 && ca <= 210) n++;
        if (hr >= 50 && hr <= 210) n++;
        return n >= 2;
    }

    private static List<Seg> decodeIndoorFixed(byte[] buf, Track out) {
        List<Seg> segs = new ArrayList<Seg>();
        int n = buf.length;
        if (n < 8 + IF_LEN * 40) return segs;

        // 枚举 18 种对齐相位，选“真实运动帧”最多的；要求数量与覆盖率都足够，避免把其它结构误当秒帧。
        int bestPh = -1, bestStrong = 0;
        for (int ph = 0; ph < IF_LEN; ph++) {
            int cnt = 0;
            for (int o = ph; o + IF_LEN <= n; o += IF_LEN) {
                if (indoorFieldOk(buf, o) && indoorStrong(buf, o)) cnt++;
            }
            if (cnt > bestStrong) { bestStrong = cnt; bestPh = ph; }
        }
        int estFrames = n / IF_LEN;
        if (bestPh < 0 || bestStrong < 40 || bestStrong < estFrames * 0.5) return segs;

        int first = -1, last = -1;
        for (int o = bestPh; o + IF_LEN <= n; o += IF_LEN) {
            if (indoorFieldOk(buf, o) && indoorStrong(buf, o)) {
                if (first < 0) first = o;
                last = o;
            }
        }
        if (first < 0) return segs;

        Seg s = new Seg();
        s.resume = out.startTs;
        s.dist = 0;
        int bad = 0;
        int o = first;
        while (o <= last && o + IF_LEN <= n) {
            if (indoorFieldOk(buf, o)) {
                int hr = (int) u8(buf, o + IF_HR);
                int ca = (int) u8(buf, o + IF_CAD);
                int st = (int) u8(buf, o + IF_STRIDE);
                int sp = (int) u8(buf, o + IF_SPD);
                // 末位 sp 为设备逐秒速度/距离增量（实测约 0.1m/s 或分米），仅作相对权重，总量由官方距离锚定
                s.pts.add(new double[]{hr, ca, 0, 0, st, 0, 0, 0, 0, 0, 0, 0, sp});
                o += IF_LEN;
                bad = 0;
            } else {
                // 个别坏帧/段头：先按帧长跳过；连续异常则在小窗口内重新同步到下一个强帧。
                bad++;
                if (bad > 3) {
                    int nx = -1;
                    for (int q = o + 1; q + IF_LEN <= n && q <= o + 72; q++) {
                        if (indoorFieldOk(buf, q) && indoorStrong(buf, q)) { nx = q; break; }
                    }
                    if (nx < 0 || nx > last) break;
                    o = nx;
                    bad = 0;
                } else {
                    o += IF_LEN;
                }
            }
        }
        if (s.pts.size() < 40) return segs;
        s.count = s.pts.size();
        s.dur = s.pts.size();
        segs.add(s);
        return segs;
    }

    private static List<Gpt> decodeGps(byte[] buf, Track out) {
        List<Gpt> pts = new ArrayList<Gpt>();
        if (buf == null || buf.length < 9) return pts;
        out.gpsVer = (int) u8(buf, 5);
        int o;
        if (out.gpsVer == 2) {
            // 旧版 GPS：9 字节文件头，之后定长 18 字节：
            // u32 时间 + f32 经度 + f32 纬度 + f32 海拔 + u16 速度(cm/s)
            o = 9;
            for (int q = o; q + 18 <= buf.length; q += 18) {
                Gpt g = new Gpt();
                g.ts = u32(buf, q);
                g.lng = f32(buf, q + 4);
                g.lat = f32(buf, q + 8);
                g.alt = f32(buf, q + 12);
                g.spd = u16(buf, q + 16) / 100.0;
                if (!(g.lng > -180 && g.lng < 180 && g.lat > -90 && g.lat < 90)) continue;
                if (g.ts < 1_500_000_000L || g.ts > 2_000_000_000L) continue;
                pts.add(g);
            }
            return pts;
        }
        if (out.gpsVer == 3) {
            o = 9;
            int n3 = (buf.length - o) / 26;
            for (int i = 0; i < n3; i++) {
                int p = o + i * 26;
                Gpt g = new Gpt();
                g.ts = u32(buf, p);
                g.lng = f32(buf, p + 4);
                g.lat = f32(buf, p + 8);
                int sas = u16(buf, p + 16);
                g.alt = f32(buf, p + 18);
                if (!(g.lng > -180 && g.lng < 180 && g.lat > -90 && g.lat < 90)) continue;
                g.spd = ((sas & 0xFFF0) >> 4) / 10.0;
                pts.add(g);
            }
            return pts;
        }
        if (out.gpsVer == 5) {
            o = 10;
            long cnt = u32(buf, o);
            int start = o + 4;
            int avail = (buf.length - start) / 27;
            int lim = (int) Math.min(cnt, avail);
            for (int j = 0; j < lim; j++) {
                int q = start + j * 27;
                Gpt g = new Gpt();
                g.ts = u32(buf, q);
                g.lng = f32(buf, q + 4);
                g.lat = f32(buf, q + 8);
                g.spd = f32(buf, q + 12);
                if (!(g.lng > -180 && g.lng < 180 && g.lat > -90 && g.lat < 90)) continue;
                pts.add(g);
            }
        }
        return pts;
    }

    private static double hav(double lat1, double lng1, double lat2, double lng2) {
        double R = 6371000;
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lng2 - lng1);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * R * Math.asin(Math.sqrt(h));
    }

    private static double median(List<Double> vals) {
        if (vals.isEmpty()) return 0;
        Double[] a = vals.toArray(new Double[0]);
        Arrays.sort(a);
        int m = a.length >> 1;
        return (a.length % 2 == 1) ? a[m] : (a[m - 1] + a[m]) / 2;
    }

    /**
     * 把 proto22/23 的独立段块整理成导出用 lap 区间。段块来自手表的自动距离圈、
     * 间歇训练组、手动圈或暂停恢复；短时间无距离的暂停占位块不单独成圈，长休息组保留。
     */
    private static void buildOfficialLaps(List<Frame> frames, Track out) {
        out.laps = null;
        int n = frames.size();
        if (n < 40 || (out.recProto != 22 && out.recProto != 23)) return;

        List<Lap> laps = new ArrayList<Lap>();
        int i = 0;
        while (i < n) {
            Seg sg = frames.get(i).seg;
            int j = i, move = 0;
            while (j + 1 < n && frames.get(j + 1).seg == sg) {
                j++;
                Frame hj = frames.get(j);
                if (hj.speed > 0.05 || hj.cad > 0) move++;
            }
            Frame f0 = frames.get(i), f1 = frames.get(j);
            double dStart = (i == 0) ? 0.0 : frames.get(i - 1).dist;
            double dSeg = Math.max(0, f1.dist - dStart);
            int spanN = j - i + 1;
            int dur = (int) Math.round(sg.dur);
            if (dur <= 0) dur = Math.max(1, (int) (f1.ts - f0.ts) + 1);

            // 仅过滤几秒~几十秒、无距离且几乎无运动帧的暂停/静止占位；长休息（训练组）保留。
            boolean pauseChip = dSeg < 1.0 && spanN <= 30 && move < Math.max(3, spanN / 4) && dur <= 40;
            if (!pauseChip) {
                if (sg.dist > 1 && Math.abs(sg.dist - dSeg) > Math.max(30, sg.dist * 0.1)) dSeg = sg.dist;
                Lap lp = new Lap();
                lp.f0 = i;
                lp.f1 = j;
                lp.startTs = f0.ts;
                lp.endTs = f1.ts;
                lp.timerSec = dur;
                lp.dist = dSeg;
                double nearKm = Math.round(dSeg / 1000.0) * 1000.0;
                lp.trigger = (dSeg >= 800 && Math.abs(dSeg - nearKm) <= 25) ? 2 : 0;
                laps.add(lp);
            }
            i = j + 1;
        }
        if (laps.size() >= 2) out.laps = laps;
    }

    /** 解码并分析；rec/gps 为空时返回 null */
    public static Track analyze(byte[] recBuf, byte[] gpsBuf) {
        return analyze(recBuf, gpsBuf, 0, 0);
    }

    /**
     * @param extDist 外部官方（可能已校准）总距离（米）。旧室内协议段头无距离时用于锚定累计里程；0 表示不锚定。
     * @param extTimer 官方总时长（秒），仅用于汇总口径兜底。
     */
    public static Track analyze(byte[] recBuf, byte[] gpsBuf, double extDist, int extTimer) {
        if (recBuf == null && gpsBuf == null) return null;
        Track out = new Track();
        List<Seg> segs = decodeRecord(recBuf, out);
        List<Gpt> gpts = decodeGps(gpsBuf, out);

        // 帧
        List<Frame> frames = new ArrayList<Frame>();
        for (Seg s : segs) {
            for (int i = 0; i < s.pts.size(); i++) {
                double[] p = s.pts.get(i);
                Frame f = new Frame();
                f.ts = s.resume + i;
                f.seg = s;
                f.idx = i;
                f.hr = p[0];
                f.cad = p[1];
                f.alt = p[2] / 10.0;
                f.speed = p[3];
                if (p.length > 4) {
                    f.stride = p[4]; f.ct = p[5]; f.vamp = p[6]; f.vsr = p[7];
                    f.cal = p[8]; f.steps = p[9];
                }
                if (p.length > 10) f.pace = p[10];
                if (p.length > 11) f.power = p[11];
                if (p.length > 12) f.w = p[12];
                frames.add(f);
            }
        }
        java.util.Collections.sort(frames, new java.util.Comparator<Frame>() {
            public int compare(Frame a, Frame b) { return Long.compare(a.ts, b.ts); }
        });

        // GPS 时间序列 + 累计距离
        long[] gts = new long[gpts.size()];
        double[] cum = new double[gpts.size()];
        if (!gpts.isEmpty()) {
            double c = 0;
            Gpt prev = gpts.get(0);
            gts[0] = prev.ts;
            cum[0] = 0;
            for (int i = 1; i < gpts.size(); i++) {
                double d = hav(prev.lat, prev.lng, gpts.get(i).lat, gpts.get(i).lng);
                if (d > 50) d = 0;
                c += d;
                cum[i] = c;
                prev = gpts.get(i);
                gts[i] = gpts.get(i).ts;
            }
        }

        if (frames.isEmpty() && !gpts.isEmpty()) {
            Seg sg = new Seg();
            sg.count = gpts.size();
            sg.dist = cum[cum.length - 1];
            sg.dur = gpts.size();
            sg.resume = gpts.get(0).ts;
            sg.alt0 = gpts.get(0).alt;
            sg.gpsOnly = true;
            for (int gg = 0; gg < gpts.size(); gg++) {
                Frame f = new Frame();
                f.ts = gpts.get(gg).ts;
                f.seg = sg;
                f.idx = gg;
                f.alt = gpts.get(gg).alt;
                frames.add(f);
            }
            segs = new ArrayList<Seg>();
            segs.add(sg);
        }

        boolean bikeSpeed = (out.recProto == 23);
        for (Frame f : frames) {
            Gpt g = gpsAt(gpts, gts, cum, f.ts);
            double ds = gpsDistSpeed(gts, cum, f.ts);
            double speed = 0;
            if (bikeSpeed) {
                // 旧骑行协议自带速度（0.1km/h），优先使用；异常时退回 GPS 位移
                if (f.speed > 0.3 && f.speed <= 25) speed = f.speed;
                else if (ds > 0.2 && ds <= 25) speed = ds;
                else if (g != null && g.spd > 0.2 && g.spd <= 25) speed = g.spd;
            } else {
                // 跑步/步行：手表逐点 pace（秒/km）与距离同源，最可信；
                // 其次用相邻 GPS 位移差分；GPS 瞬时速度字段在 v5 上口径不稳，仅最后兜底。
                if (f.pace >= 120 && f.pace <= 1800) {
                    double ps = 1000.0 / f.pace;
                    if (ps <= 12) speed = ps;
                }
                if (speed <= 0 && ds > 0.2 && ds <= 12) speed = ds;
                if (speed <= 0 && g != null && g.spd > 0.2 && g.spd <= 12) speed = g.spd;
            }
            f.speed = speed;
            if (g != null) { f.lat = g.lat; f.lng = g.lng; }
        }

        // 按段分组
        List<Seg> order = new ArrayList<Seg>();
        List<List<Frame>> groups = new ArrayList<List<Frame>>();
        for (Frame h : frames) {
            int i = order.indexOf(h.seg);
            if (i < 0) { order.add(h.seg); groups.add(new ArrayList<Frame>()); i = order.size() - 1; }
            groups.get(i).add(h);
        }

        // 段头距离全部缺失（旧室内 p3）时，用外部官方/校准总距离锚定，避免累计距离为 0、无法计圈。
        boolean fileDistMissing = true;
        for (Seg sg0 : order) if (sg0.dist > 1) { fileDistMissing = false; break; }
        final boolean anchor = fileDistMissing && extDist > 100;

        // 第一遍：计算每段距离权重。p3 优先用帧内速度/距离增量字段 w（间隔缺失按步频门控插值），
        // 其它协议沿用瞬时速度；都没有时退化为均匀权重。
        List<double[]> weights = new ArrayList<double[]>();
        double[] segW = new double[order.size()];
        double globalW = 0;
        for (int si = 0; si < order.size(); si++) {
            List<Frame> rows = groups.get(si);
            int m = rows.size();
            double[] w = new double[m];
            double wsum = 0;
            boolean useRaw = anchor && out.recProto == 3;
            int rawN = 0;
            if (useRaw) {
                for (int i = 0; i < m; i++) if (rows.get(i).w > 0) rawN++;
                useRaw = rawN >= Math.max(20, m / 10);
            }
            if (useRaw) {
                for (int i = 0; i < m; i++) w[i] = rows.get(i).w;
                // 跑步中设备隔帧输出速度：步频仍在但该秒为 0 时，用相邻有效值短缺口插值；真正停步(cad=0)保留 0。
                int last = -1;
                for (int i = 0; i < m; i++) {
                    if (w[i] > 0) { last = i; continue; }
                    Frame h = rows.get(i);
                    if (h.cad <= 0) continue;
                    int next = -1;
                    for (int j = i + 1; j <= Math.min(m - 1, i + 3); j++) if (w[j] > 0) { next = j; break; }
                    if (last >= 0 && i - last <= 3) {
                        if (next > 0) w[i] = w[last] + (w[next] - w[last]) * (i - last) / (next - last);
                        else w[i] = w[last];
                    } else if (next > 0) {
                        w[i] = w[next];
                    }
                }
                // 3 点滑动平均抑制单帧尖峰，并把异常大值压到运动中位的 3 倍
                List<Double> pos = new ArrayList<Double>();
                for (double x : w) if (x > 0) pos.add(x);
                double cap = 0, rawMed = 0;
                if (!pos.isEmpty()) {
                    Double[] arr = pos.toArray(new Double[0]);
                    Arrays.sort(arr);
                    rawMed = arr[arr.length / 2];
                    cap = rawMed * 3.0;
                }
                double[] sm = new double[m];
                for (int i = 0; i < m; i++) {
                    double s = 0; int c = 0;
                    for (int j = Math.max(0, i - 1); j <= Math.min(m - 1, i + 1); j++) { s += w[j]; c++; }
                    sm[i] = s / c;
                    if (cap > 0 && sm[i] > cap) sm[i] = cap;
                }
                w = sm;
                // 平滑后仍为 0 的跑步丢点按典型速度补齐（同一 k17 量纲）；真正停步(cad=0)保持 0。
                for (int i = 0; i < m; i++) {
                    if (w[i] <= 0 && rows.get(i).cad > 0 && rawMed > 0) w[i] = rawMed;
                }
            }
            for (int i = 0; i < m; i++) {
                Frame h = rows.get(i);
                if (!useRaw) {
                    if (h.speed > 0.05) w[i] = h.speed;
                    else if (h.cad > 0 && h.stride > 0) w[i] = h.cad * h.stride;
                    else w[i] = 0.05;
                }
                wsum += w[i];
            }
            if (wsum <= 0) {
                Arrays.fill(w, 1.0);
                wsum = m;
            }
            weights.add(w);
            segW[si] = wsum;
            globalW += wsum;
        }

        // 第二遍：按权重分配段距离；锚定模式下用未取整增量回填逐秒速度/配速。
        double acc = 0;
        for (int si = 0; si < order.size(); si++) {
            List<Frame> rows = groups.get(si);
            double[] w = weights.get(si);
            double wsum = segW[si];
            double total = order.get(si).dist;
            if (anchor) {
                total = extDist * (globalW > 0 ? segW[si] / globalW : 1.0 / order.size());
                order.get(si).dist = total;
            }
            double a = 0;
            for (int i = 0; i < rows.size(); i++) {
                a += total * w[i] / wsum;
                double curRaw = acc + Math.min(a, total);
                rows.get(i).dist = Math.round(curRaw * 10) / 10.0;
            }
            if (anchor) {
                // 设备约每 1~2 秒才给一次距离/速度增量，逐秒差分会把间隔噪声放大成配速尖峰。
                // 累计距离仍逐帧精确（计圈/总量不受影响），显示与导出速度改用约 21 秒居中窗口斜率。
                int m2 = rows.size(), W = 10;
                for (int i = 0; i < m2; i++) {
                    int j1 = Math.max(0, i - W), j2 = Math.min(m2 - 1, i + W);
                    double dd = Math.max(0, rows.get(j2).dist - rows.get(j1).dist);
                    long dt = rows.get(j2).ts - rows.get(j1).ts;
                    if (dt <= 0) dt = Math.max(1, j2 - j1);
                    double sp = dd / dt;
                    if (sp > 12) sp = 12;
                    Frame h = rows.get(i);
                    double pc = sp > 0.05 ? 1000.0 / sp : 0;
                    if (pc >= 150 && pc <= 1200) {
                        h.speed = sp;
                        h.pace = pc;
                    } else {
                        // 真停步/极端抖动不画成 20 分开外的尖峰，配速曲线在此断开
                        h.speed = 0;
                        h.pace = 0;
                    }
                }
            }
            acc += total;
        }
        out.totalDist = acc;
        out.harness = frames;
        out.timer = frames.size();
        if (!frames.isEmpty()) {
            out.elapsed = (int) (frames.get(frames.size() - 1).ts - out.startTs + 1);
        }
        buildOfficialLaps(frames, out);

        // 海拔平滑
        int K = 29;
        List<Double> valid = new ArrayList<Double>();
        for (Frame h : frames) if (h.alt > 0 && h.alt < 9000) valid.add(h.alt);
        double fill = median(valid);
        double[] seq = new double[frames.size()];
        for (int i = 0; i < frames.size(); i++) {
            double a = frames.get(i).alt;
            seq[i] = (a > 0 && a < 9000) ? a : fill;
        }
        out.smAlt = new double[seq.length];
        for (int i = 0; i < seq.length; i++) {
            int lo = Math.max(0, i - K), hi = Math.min(seq.length, i + K + 1);
            double sum = 0;
            for (int j = lo; j < hi; j++) sum += seq[j];
            out.smAlt[i] = sum / (hi - lo);
        }
        double asc = 0, des = 0;
        Double prevA = null;
        for (double a : out.smAlt) {
            if (prevA != null) {
                double d = a - prevA;
                if (d > 0) asc += d; else des -= d;
            }
            prevA = a;
        }
        out.ascent = asc;
        out.descent = des;

        // 汇总
        List<Double> hrs = new ArrayList<Double>(), cads = new ArrayList<Double>(), spds = new ArrayList<Double>();
        for (Frame h : frames) {
            if (h.hr > 0 && h.hr < 260) hrs.add(h.hr);
            if (h.cad > 0 && h.cad < 260) cads.add(h.cad);
            if (h.speed > 0) spds.add(h.speed);
        }
        out.avgHr = avg(hrs);
        out.maxHr = max(hrs);
        out.avgCad = avg(cads);
        out.maxCad = max(cads);
        out.maxSpeed = max(spds);
        out.avgSpeed = out.timer > 0 ? out.totalDist / out.timer : 0;

        // 曲线抽样（最多约 300 点）
        int step = Math.max(1, (int) Math.floor(frames.size() / 300.0));
        int cnt = (frames.size() + step - 1) / step;
        out.t = new double[cnt]; out.mtArr = new double[cnt]; out.hr = new double[cnt];
        out.pace = new double[cnt]; out.alt = new double[cnt]; out.cad = new double[cnt];
        out.spd = new double[cnt]; out.stride = new double[cnt]; out.ct = new double[cnt];
        out.vamp = new double[cnt]; out.vsr = new double[cnt];
        for (int k = 0, i = 0; k < frames.size() && i < cnt; k += step, i++) {
            Frame h = frames.get(k);
            out.t[i] = h.ts > 1e9 ? h.ts : 0;
            out.mtArr[i] = k;
            out.hr[i] = h.hr;
            double pv = h.pace > 0 ? h.pace : (h.speed > 0 ? Math.round(1000 / h.speed) : 0);
            out.pace[i] = (pv >= 180 && pv <= 1200) ? pv : 0;
            out.alt[i] = Math.round(out.smAlt[k] * 10) / 10.0;
            out.cad[i] = h.cad;
            out.stride[i] = h.stride;
            out.ct[i] = h.ct;
            out.vamp[i] = h.vamp > 0 ? Math.round(h.vamp) / 10.0 : 0;
            out.vsr[i] = h.vsr > 0 ? Math.round(h.vsr) / 10.0 : 0;
            out.spd[i] = Math.round(h.speed * 36) / 10.0;
        }
        // 速度 5 点中值滤波
        double[] raw = out.spd.clone();
        for (int i = 0; i < raw.length; i++) {
            if (!(raw[i] > 0)) continue;
            List<Double> win = new ArrayList<Double>();
            for (int j = Math.max(0, i - 2); j <= Math.min(raw.length - 1, i + 2); j++)
                if (raw[j] > 0) win.add(raw[j]);
            if (win.size() >= 3) {
                java.util.Collections.sort(win);
                out.spd[i] = Math.round(win.get(win.size() / 2) * 10) / 10.0;
            }
        }
        // 配速同样做 5 点中值滤波（配速是速度倒数，中值更抗瞬时尖峰），0 为断线不参与
        for (int i = 0; i < cnt; i++) {
            if (!(out.pace[i] > 0)) continue;
            List<Double> win = new ArrayList<Double>();
            for (int j = Math.max(0, i - 2); j <= Math.min(cnt - 1, i + 2); j++)
                if (out.pace[j] > 0) win.add(out.pace[j]);
            if (win.size() >= 3) {
                java.util.Collections.sort(win);
                out.pace[i] = Math.round(win.get(win.size() / 2));
            }
        }

        // 地图轨迹（最多 2000 点）
        if (!frames.isEmpty()) {
            int tstep = Math.max(1, (int) Math.ceil(frames.size() / 2000.0));
            for (int i = 0; i < frames.size(); i += tstep) {
                Frame h = frames.get(i);
                if (Double.isNaN(h.lat) || Double.isNaN(h.lng)) continue;
                out.track.add(new double[]{h.lat, h.lng, h.speed, h.dist});
            }
        }
        out.selfTest = cnt > 0;
        return out;
    }

    private static Gpt gpsAt(List<Gpt> pts, long[] gts, double[] cum, long ts) {
        if (pts.isEmpty()) return null;
        int lo = 0, hi = gts.length;
        while (lo < hi) {
            int mid = (lo + hi) >> 1;
            if (gts[mid] < ts) lo = mid + 1; else hi = mid;
        }
        List<Integer> cand = new ArrayList<Integer>();
        if (lo - 1 >= 0) cand.add(lo - 1);
        if (lo < gts.length) cand.add(lo);
        if (lo + 1 < gts.length) cand.add(lo + 1);
        if (cand.isEmpty()) return null;
        int best = cand.get(0);
        for (int j : cand) if (Math.abs(gts[j] - ts) < Math.abs(gts[best] - ts)) best = j;
        if (Math.abs(gts[best] - ts) > 3) return null;
        return pts.get(best);
    }

    /** 用相邻 GPS 累计距离差/时间差算瞬时位移速度（m/s），比设备瞬时速度字段更贴近距离 */
    private static double gpsDistSpeed(long[] gts, double[] cum, long ts) {
        int n = gts.length;
        if (n < 2 || cum == null || cum.length != n) return 0;
        int lo = 0, hi = n;
        while (lo < hi) {
            int mid = (lo + hi) >> 1;
            if (gts[mid] < ts) lo = mid + 1; else hi = mid;
        }
        int i = lo;
        if (i <= 0) i = 1;
        if (i >= n) i = n - 1;
        for (int j = i; j > 0 && j >= i - 3; j--) {
            long dt = gts[j] - gts[j - 1];
            double dd = cum[j] - cum[j - 1];
            if (dt >= 1 && dt <= 5 && dd >= 0 && dd < 50) return dd / dt;
        }
        return 0;
    }

    private static double avg(List<Double> v) {
        if (v.isEmpty()) return 0;
        double s = 0;
        for (double x : v) s += x;
        return s / v.size();
    }

    private static double max(List<Double> v) {
        double m = 0;
        for (double x : v) if (x > m) m = x;
        return m;
    }
}
