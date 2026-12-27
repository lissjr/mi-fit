package com.hanxing.mifit;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 按问题按需读取某场运动的逐点缓存，生成逐公里分段与降采样序列。
 *
 * 只读 App 自己解密落地的 TrkCache，不联网、不申请 root；
 * 没有缓存就明确告诉模型缺失，绝不编造分段。
 */
public final class TrackDetail {

    private static final String[] SEG_WORDS = {
            "分段", "每公里", "公里配速", "掉速", "后程", "间歇", "冲刺", "复盘",
            "节奏", "爬升", "步频", "触地", "步幅", "垂直", "这场", "上次跑",
            "最近一次", "那一场", "配速怎么样", "心率怎么样", "详细数据", "详细分析",
            "数据详情", "数据报告", "技术分析", "动力学", "功率"
    };
    private static final String[] SERIES_WORDS = {
            "每秒", "逐秒", "每一秒", "曲线", "采样", "明细点", "原始序列", "逐点", "逐帧"
    };

    private TrackDetail() {}

    public static String maybe(Context c, String question) {
        if (c == null || question == null) return "";
        if (!containsAny(question, SEG_WORDS) && !containsAny(question, SERIES_WORDS)) return "";
        try {
            List<Run> runs = LocalData.runs(c);
            Run chosen = null;
            byte[] rec = null, gps = null;

            // 优先按日期/序号/极值精确锁定用户问的那一场。
            Run targeted = RunQuery.pick(runs, question);
            if (targeted != null) {
                String key = TrkCache.activityKey(targeted);
                if (TrkCache.has(c, key, Fds.RECORD) || TrkCache.has(c, key, Fds.GPS)) {
                    chosen = targeted;
                    rec = TrkCache.get(c, key, Fds.RECORD);
                    gps = TrkCache.get(c, key, Fds.GPS);
                } else {
                    String when = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                            .format(new Date(targeted.start * 1000L));
                    return "\n[单场逐点] 用户指定的是 " + when + " " + targeted.label()
                            + "，但该场还没有逐点缓存（云端老文件可能已被清理，或需要打开一次该场详情触发下载）。"
                            + "不要编造这场的每公里/心率数据；可依据 runs 汇总字段回答，并说明缺少逐秒明细。";
                }
            } else {
                // 没有明确场次时，回退到最近一个有逐点缓存的场次；只按文件存在筛选，命中后才读字节。
                int scanned = 0;
                for (Run r : runs) {
                    if (scanned++ >= 849) break;
                    String key = TrkCache.activityKey(r);
                    if (TrkCache.has(c, key, Fds.RECORD) || TrkCache.has(c, key, Fds.GPS)) {
                        chosen = r;
                        rec = TrkCache.get(c, key, Fds.RECORD);
                        gps = TrkCache.get(c, key, Fds.GPS);
                        break;
                    }
                }
            }
            if (chosen == null) {
                return "\n[单场逐点] 本机还没有已缓存的逐点文件。"
                        + "小米云端场次会在联网同步后于后台自动缓存（也可打开该场详情立即下载）；"
                        + "若该场是纯本机/佳明来源则需要先在对应记录里读取。"
                        + "此时不要编造每公里数据，直接说明该场缺少逐点记录。";
            }
            Track t = Track.analyze(rec, gps);
            if (t == null || t.harness == null || t.harness.isEmpty()) return "";

            StringBuilder sb = new StringBuilder(2048);
            sb.append("\n【单场逐点】")
                    .append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                            .format(new Date(chosen.start * 1000L)))
                    .append(' ').append(chosen.label());
            if (chosen.dist > 0) sb.append(' ').append(Math.round(chosen.dist)).append('m');
            if (chosen.timer > 0) sb.append(' ').append(dur(chosen.timer));
            sb.append("（帧为约 1Hz，暂停时段无帧；距离为逐点累计）\n");

            appendSummary(t, sb);
            appendKilometers(t, sb);
            if (!appendWindow(t, sb, question) && containsAny(question, SERIES_WORDS)) {
                appendSeries(t, sb);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 全场汇总：优先用逐帧累加，口径与每公里一致（帧数≈运动秒）。 */
    private static void appendSummary(Track t, StringBuilder sb) {
        List<Track.Frame> fs = t.harness;
        int n = fs.size();
        if (n == 0) return;
        double dist = t.totalDist > 0 ? t.totalDist : fs.get(n - 1).dist;
        double hr = 0, cad = 0, stride = 0, ct = 0, vamp = 0, vsr = 0, spd = 0;
        int hrN = 0, cadN = 0, strideN = 0, ctN = 0, vampN = 0, vsrN = 0, spdN = 0;
        int hrMax = 0;
        for (Track.Frame f : fs) {
            if (f.hr > 0) { hr += f.hr; hrN++; if (f.hr > hrMax) hrMax = (int) Math.round(f.hr); }
            if (f.cad > 0) { cad += f.cad; cadN++; }
            if (f.stride > 0) { stride += f.stride; strideN++; }
            if (f.ct > 0) { ct += f.ct; ctN++; }
            if (f.vamp > 0) { vamp += f.vamp; vampN++; }
            if (f.vsr > 0) { vsr += f.vsr; vsrN++; }
            if (f.speed > 0.3) { spd += f.speed; spdN++; }
        }
        sb.append("全场逐点汇总：").append(dur(n));
        if (dist > 0) sb.append("，").append(r1(dist / 1000.0)).append("km");
        if (dist > 0 && n > 0) sb.append("，均配 ").append(pace((int) Math.round(n / (dist / 1000.0))));
        if (hrN > 0) sb.append("，均心率 ").append(Math.round(hr / hrN)).append("（最高 ").append(hrMax).append("）");
        if (cadN > 0) sb.append("，均步频 ").append(Math.round(cad / cadN));
        if (strideN > 0) sb.append("，均步幅 ").append(Math.round(stride / strideN)).append("cm");
        if (ctN > 0) sb.append("，均触地 ").append(Math.round(ct / ctN)).append("ms");
        if (vampN > 0) sb.append("，均垂直振幅 ").append(r1(vamp / vampN)).append("cm");
        if (vsrN > 0) sb.append("，垂直步幅比 ").append(r1(vsr / vsrN)).append("%");
        if (t.ascent > 1) sb.append("，累计爬升 ").append(Math.round(t.ascent)).append("m");
        if (t.descent > 1) sb.append("，下降 ").append(Math.round(t.descent)).append("m");
        if (spdN > 0) sb.append("，均速 ").append(r1((spd / spdN) * 3.6)).append("km/h");
        sb.append('\n');
    }

    private static void appendKilometers(Track t, StringBuilder sb) {
        List<Track.Frame> fs = t.harness;
        int curKm = -1;
        int frames = 0, hrN = 0, cadN = 0, altN = 0, strideN = 0, ctN = 0, vampN = 0;
        double hrSum = 0, cadSum = 0, altSum = 0, strideSum = 0, ctSum = 0, vampSum = 0;
        double segStartDist = 0, lastDist = 0, prevAlt = Double.NaN, asc = 0;
        int segIndex = 0;

        for (int i = 0; i < fs.size(); i++) {
            Track.Frame f = fs.get(i);
            double d = f.dist;
            if (i == 0) segStartDist = d;
            double alt = (t.smAlt != null && i < t.smAlt.length) ? t.smAlt[i] : f.alt;
            if (!Double.isNaN(prevAlt) && alt > 0 && prevAlt > 0) {
                double up = alt - prevAlt;
                if (up > 0 && up < 50) asc += up; // 过滤 GPS/海拔跳变
            }
            prevAlt = alt;

            int km = (int) Math.floor(d / 1000.0);
            if (curKm < 0) curKm = km;
            if (km > curKm) {
                double segDist = Math.max(1, lastDist - segStartDist);
                flushKm(sb, segIndex, frames, segDist, hrSum, hrN, cadSum, cadN, altSum, altN,
                        strideSum, strideN, ctSum, ctN, vampSum, vampN, asc);
                segIndex += (km - curKm);
                curKm = km;
                frames = 0;
                hrSum = 0; hrN = 0; cadSum = 0; cadN = 0; altSum = 0; altN = 0;
                strideSum = 0; strideN = 0; ctSum = 0; ctN = 0; vampSum = 0; vampN = 0;
                asc = 0;
                segStartDist = lastDist;
            }
            frames++;
            lastDist = d;
            if (f.hr > 0) { hrSum += f.hr; hrN++; }
            if (f.cad > 0) { cadSum += f.cad; cadN++; }
            if (alt > 0 && alt < 9000) { altSum += alt; altN++; }
            if (f.stride > 0) { strideSum += f.stride; strideN++; }
            if (f.ct > 0) { ctSum += f.ct; ctN++; }
            if (f.vamp > 0) { vampSum += f.vamp; vampN++; }
        }
        double tailDist = lastDist - segStartDist;
        if (frames > 0 && tailDist > 30) {
            flushKm(sb, segIndex, frames, tailDist, hrSum, hrN, cadSum, cadN, altSum, altN,
                    strideSum, strideN, ctSum, ctN, vampSum, vampN, asc);
        }
    }

    private static void flushKm(StringBuilder sb, int index, int frames, double distM,
                                double hrSum, int hrN, double cadSum, int cadN,
                                double altSum, int altN, double strideSum, int strideN,
                                double ctSum, int ctN, double vampSum, int vampN, double asc) {
        if (frames <= 0 || distM <= 0) return;
        double km = distM / 1000.0;
        int pace = (int) Math.round(frames / km);
        sb.append(index + 1).append("km ")
                .append(dur(frames)).append(" 配速").append(pace(pace));
        if (hrN > 0) sb.append(" 均心率").append(Math.round(hrSum / hrN));
        if (cadN > 0) sb.append(" 步频").append(Math.round(cadSum / cadN));
        if (strideN > 0) sb.append(" 步幅").append(Math.round(strideSum / strideN)).append("cm");
        if (ctN > 0) sb.append(" 触地").append(Math.round(ctSum / ctN)).append("ms");
        if (vampN > 0) sb.append(" 垂直").append(r1(vampSum / vampN)).append("cm");
        if (asc > 1) sb.append(" 爬升").append(Math.round(asc)).append("m");
        if (altN > 0) sb.append(" 均海拔").append(Math.round(altSum / altN)).append('m');
        sb.append('\n');
    }

    private static double r1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /** 最多约 300 个等间隔采样，避免一场全马几万行撑爆上下文。 */
    private static void appendSeries(Track t, StringBuilder sb) {
        List<Track.Frame> fs = t.harness;
        int n = fs.size();
        int step = Math.max(1, (int) Math.ceil(n / 300.0));
        sb.append("降采样序列（列：运动秒,累计距离m,心率,配速秒/km,步频,海拔m,步幅cm,触地ms,垂直振幅cm）：\n");
        int sec = 0;
        for (int i = 0; i < n; i += step) {
            Track.Frame f = fs.get(i);
            int pace = 0;
            if (f.speed > 0.3) pace = (int) Math.round(1000.0 / f.speed);
            frameRow(sb, sec, f, pace);
            sec += step;
        }
    }

    private static void frameRow(StringBuilder sb, int sec, Track.Frame f, int pace) {
        sb.append(sec).append(',')
                .append(Math.round(f.dist)).append(',')
                .append(f.hr > 0 ? Math.round(f.hr) : "-").append(',')
                .append(pace > 0 ? pace : "-").append(',')
                .append(f.cad > 0 ? Math.round(f.cad) : "-").append(',')
                .append(f.alt > 0 ? Math.round(f.alt) : "-").append(',')
                .append(f.stride > 0 ? Math.round(f.stride) : "-").append(',')
                .append(f.ct > 0 ? Math.round(f.ct) : "-").append(',')
                .append(f.vamp > 0 ? r1(f.vamp) : "-").append('\n');
    }

    /** 识别“第N公里 / 最后一公里 / 前X分钟 / 最后X分钟 / 后程”，只输出该区间原始帧。 */
    private static boolean appendWindow(Track t, StringBuilder sb, String q) {
        List<Track.Frame> fs = t.harness;
        int n = fs.size();
        int i0 = -1, i1 = -1;
        String label = null;

        Integer km = parseKm(q);
        if (km != null) {
            double lo = (km - 1) * 1000.0, hi = km * 1000.0;
            for (int i = 0; i < n; i++) {
                double d = fs.get(i).dist;
                if (d >= lo && d < hi) {
                    if (i0 < 0) i0 = i;
                    i1 = i + 1;
                }
            }
            label = "第" + km + "公里";
        } else {
            int[] tm = parseMinutes(q);
            if (tm != null) {
                int sec = tm[0];
                if (tm[1] == 1) {
                    i0 = Math.max(0, n - sec);
                    i1 = n;
                    label = "最后约" + Math.round(sec / 60.0) + "分钟";
                } else {
                    i0 = 0;
                    i1 = Math.min(n, sec);
                    label = "前约" + Math.round(sec / 60.0) + "分钟";
                }
            }
        }
        if (i0 < 0 || i1 <= i0) return false;

        int count = i1 - i0;
        int step = Math.max(1, (int) Math.ceil(count / 600.0));
        sb.append("【").append(label).append("逐秒】约 ").append(count).append(" 秒，")
                .append(step > 1 ? ("每 " + step + " 秒采样一点（区间较长）") : "每秒一点")
                .append("；列：运动秒,累计距离m,心率,配速秒/km,步频,海拔m,步幅cm,触地ms,垂直振幅cm\n");
        for (int i = i0; i < i1; i += step) {
            Track.Frame f = fs.get(i);
            int pace = f.speed > 0.3 ? (int) Math.round(1000.0 / f.speed) : 0;
            frameRow(sb, i, f, pace);
        }
        return true;
    }

    private static Integer parseKm(String q) {
        Matcher m = Pattern.compile("第\\s*(\\d+)\\s*公里").matcher(q);
        if (m.find()) return Integer.parseInt(m.group(1));
        m = Pattern.compile("第\\s*([一二两三四五六七八九十]+)\\s*公里").matcher(q);
        if (m.find()) return cnNum(m.group(1));
        if (q.contains("最后一公里") || q.contains("最后1公里") || q.contains("最近一公里")) return 1;
        return null;
    }

    /** @return [秒数, 1=尾部区间, 0=开头区间]，无法识别返回 null */
    private static int[] parseMinutes(String q) {
        boolean tailWord = q.contains("最后") || q.contains("最近") || q.contains("后程")
                || q.contains("后段") || q.contains("末尾") || q.contains("末段");
        boolean headWord = Pattern.compile("前\\s*\\d").matcher(q).find()
                || Pattern.compile("前\\s*[一二两三四五六七八九十]").matcher(q).find();
        Integer min = null;
        Matcher m = Pattern.compile("(\\d+)\\s*分钟").matcher(q);
        if (m.find()) min = Integer.parseInt(m.group(1));
        else {
            Matcher mc = Pattern.compile("([一二两三四五六七八九十]+)\\s*分钟").matcher(q);
            if (mc.find()) min = cnNum(mc.group(1));
        }
        if (min != null) {
            if (tailWord) return new int[]{min * 60, 1};
            if (headWord) return new int[]{min * 60, 0};
            return null;
        }
        if (q.contains("后程") || q.contains("后段") || q.contains("末段")) {
            return new int[]{600, 1};
        }
        return null;
    }

    private static Integer cnNum(String s) {
        if (s == null || s.length() == 0) return null;
        if (s.equals("十")) return 10;
        int ten = s.indexOf('十');
        if (ten >= 0) {
            int a = ten == 0 ? 1 : cnDigit(s.charAt(0));
            int b = ten == s.length() - 1 ? 0 : cnDigit(s.charAt(ten + 1));
            if (a < 0 || b < 0) return null;
            return a * 10 + b;
        }
        if (s.length() == 1) {
            int v = cnDigit(s.charAt(0));
            return v < 0 ? null : v;
        }
        return null;
    }

    private static int cnDigit(char c) {
        switch (c) {
            case '一': return 1;
            case '二': case '两': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            default: return -1;
        }
    }

    private static boolean containsAny(String q, String[] words) {
        String s = q.toLowerCase(Locale.US);
        for (String w : words) {
            if (s.contains(w.toLowerCase(Locale.US))) return true;
        }
        return false;
    }

    private static String dur(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String pace(int secPerKm) {
        return String.format(Locale.US, "%d'%02d\"", secPerKm / 60, secPerKm % 60);
    }
}
