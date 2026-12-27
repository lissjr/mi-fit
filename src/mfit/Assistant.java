package com.hanxing.mifit;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 运动数据 AI 助手。
 *
 * 只把本机缓存的运动摘要 + 用户问题发给你自己配置的模型服务；
 * 不中转、不上传原始轨迹，密钥只存在本机。
 */
public final class Assistant {

    private static final String PREF = "assistant";
    private static final String K_BASE = "base";
    private static final String K_MODEL = "model";
    private static final String K_KEY = "key";
    private static final String K_WEB = "web_search";

    /** 预设：名称 / base / 模型 / 申请地址 */
    public static final String[][] PRESETS = {
            {"豆包（火山方舟）", "https://ark.cn-beijing.volces.com/api/v3", "doubao-seed-2-1-lite-260915",
                    "console.volcengine.com/ark"},
            {"DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat",
                    "platform.deepseek.com"},
            {"Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k",
                    "platform.moonshot.cn"},
            {"通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus",
                    "bailian.console.aliyun.com"},
            {"智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash",
                    "open.bigmodel.cn"}
    };

    /** 联网回答引用的一条来源。 */
    public static final class Source {
        public final String title;
        public final String url;
        Source(String title, String url) {
            this.title = title;
            this.url = url;
        }
    }

    public interface Callback {
        void onOk(String text);
        void onError(String msg);
        /** 流式增量，full 为截至当前的完整文本，已在主线程回调。 */
        default void onDelta(String full) {}
        /** 非正文的过程状态（如本地模型加载中），空串表示清除，主线程回调。 */
        default void onStatus(String text) {}
        /** 联网搜索的引用来源与实际搜索次数，在 onOk 之前于主线程回调。 */
        default void onSources(java.util.List<Source> sources, int searches) {}
    }

    /** 一次提问携带的附件：文本文档内容或图片 data URL（二选一或并存）。 */
    public static final class Attach {
        public final String name;
        public final String text;
        public final List<String> imageUrls;

        public Attach(String name, String text, List<String> imageUrls) {
            this.name = name;
            this.text = text;
            this.imageUrls = imageUrls;
        }

        public boolean hasImage() {
            return imageUrls != null && !imageUrls.isEmpty();
        }
    }

    private Assistant() {}

    // ---------------- 配置 ----------------

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static String base(Context c) {
        String v = p(c).getString(K_BASE, "");
        return v != null && v.length() > 0 ? v : PRESETS[0][1];
    }

    public static String model(Context c) {
        String v = p(c).getString(K_MODEL, "");
        if (v == null) v = "";
        v = v.trim();
        // 1.6 系列已下线，旧版本保存过该 ID 时自动迁移到当前默认模型
        if (v.length() == 0 || v.startsWith("doubao-seed-1-6")) return PRESETS[0][2];
        return v;
    }

    public static String key(Context c) {
        String v = p(c).getString(K_KEY, "");
        return v == null ? "" : v;
    }

    public static boolean configured(Context c) {
        return key(c).length() > 8;
    }

    /** 是否启用火山方舟内置联网（仅火山 base 生效；失败会自动降级为普通请求）。 */
    public static boolean webEnabled(Context c) {
        return p(c).getBoolean(K_WEB, true);
    }

    public static void setWebEnabled(Context c, boolean on) {
        p(c).edit().putBoolean(K_WEB, on).apply();
    }

    private static boolean isVolcBase(String base) {
        return base != null && (base.contains("volces.com") || base.contains("volcengine.com"));
    }

    public static void save(Context c, String base, String model, String key) {
        p(c).edit()
                .putString(K_BASE, trim(base))
                .putString(K_MODEL, trim(model))
                .putString(K_KEY, trim(key))
                .apply();
    }

    public static void clear(Context c) {
        p(c).edit().remove(K_KEY).apply();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    // ---------------- 数据摘要 ----------------

    /** 把本机缓存的运动/生理数据压成一段中文摘要，作为对话上下文 */
    public static String snapshot(Context c) {
        List<Run> runs;
        Health h;
        try {
            runs = Cache.readRuns(c);
        } catch (Throwable t) {
            runs = new ArrayList<Run>();
        }
        try {
            h = Cache.readHealth(c);
        } catch (Throwable t) {
            h = null;
        }
        if (runs == null) runs = new ArrayList<Run>();
        Collections.sort(runs, new Comparator<Run>() {
            public int compare(Run a, Run b) { return Long.compare(b.start, a.start); }
        });

        long now = System.currentTimeMillis() / 1000L;
        StringBuilder sb = new StringBuilder(2048);

        if (h != null) {
            sb.append("【身体】");
            if (h.hasWeight) sb.append("体重 ").append(fmt(h.kg, 1)).append("kg");
            if (h.hasWeight && h.bodyFat > 0) sb.append(" 体脂 ").append(fmt(h.bodyFat, 1)).append("%");
            if (h.bmiVal > 0) sb.append(" BMI ").append(fmt(h.bmiVal, 1));
            if (h.muscle > 0) sb.append(" 肌肉 ").append(fmt(h.muscle, 1)).append("kg");
            if (h.bmr > 0) sb.append(" 基础代谢 ").append(h.bmr).append("kcal");
            if (h.rhr > 0) sb.append(" 静息心率 ").append(h.rhr).append("bpm");
            if (h.vo2max > 0) sb.append(" 最大摄氧量 ").append(h.vo2max).append("ml/kg/min")
                    .append(h.vo2Samples > 1 ? "（近30天" + h.vo2Samples + "次最高）" : "");
            sb.append('\n');

            // 睡眠单独一块：大模型最容易给错建议的就是睡眠
            if (h.hasSleep && h.sleepTotal > 0) {
                sb.append("【睡眠】").append(h.sleepTotal / 60).append("h").append(h.sleepTotal % 60).append("m");
                if (h.deepMin > 0) sb.append("，深睡 ").append(h.deepMin).append("m");
                if (h.lightMin > 0) sb.append("，浅睡 ").append(h.lightMin).append("m");
                if (h.remMin > 0) sb.append("，REM ").append(h.remMin).append("m");
                if (h.awakeMin > 0) sb.append("，清醒 ").append(h.awakeMin).append("m");
                if (h.sleepEff > 0) sb.append("，效率 ").append(h.sleepEff).append("%");
                if (h.sleepHr > 0) sb.append("，睡中心率 ").append(h.sleepHr);
                if (h.sleepHrv > 0) sb.append("，HRV ").append(h.sleepHrv).append("ms");
                if (h.sleepWakeCount > 0) sb.append("，夜醒 ").append(h.sleepWakeCount).append(" 次");
                sb.append('\n');
            }

            // 当天实时指标
            StringBuilder today = new StringBuilder();
            if (h.steps > 0) today.append("步数 ").append(h.steps);
            if (h.spo2Now > 0) {
                if (today.length() > 0) today.append("，");
                today.append("血氧 ").append(h.spo2Now).append("%");
                if (h.spo2Min > 0) today.append("（最低 ").append(h.spo2Min).append("%）");
            }
            if (h.stressNow > 0) {
                if (today.length() > 0) today.append("，");
                today.append("压力 ").append(h.stressNow);
                if (h.stressAvg > 0) today.append("（均值 ").append(h.stressAvg).append("）");
            }
            if (h.standHours > 0) {
                if (today.length() > 0) today.append("，");
                today.append("站立 ").append(h.standHours).append(" 小时");
            }
            if (today.length() > 0) sb.append("【今日】").append(today).append('\n');
        }

        // 累计 / 近 7 天 / 近 30 天
        sb.append("【总量】").append(runs.size()).append(" 场");
        double allKm = 0; long allSec = 0;
        for (Run r : runs) { allKm += r.dist / 1000.0; allSec += r.timer; }
        sb.append("，").append(fmt(allKm, 1)).append("km，").append(allSec / 3600).append(" 小时\n");

        append($span(runs, now - 7L * 86400, "近7天"), sb);
        append($span(runs, now - 30L * 86400, "近30天"), sb);

        // 近 30 天分类
        StringBuilder cat = new StringBuilder();
        String[] keys = {"running", "riding", "walking", "other"};
        for (String k : keys) {
            int n = 0; double km = 0;
            for (Run r : runs) {
                if (r.start < now - 30L * 86400) continue;
                String f = family(r);
                if (!f.equals(k)) continue;
                n++; km += r.dist / 1000.0;
            }
            if (n == 0) continue;
            if (cat.length() > 0) cat.append("，");
            cat.append(k.equals("running") ? "跑步" : k.equals("riding") ? "骑行"
                    : k.equals("walking") ? "步行" : "其他").append(' ').append(n).append(" 场 ")
                    .append(fmt(km, 1)).append("km");
        }
        if (cat.length() > 0) sb.append("【近30天分类】").append(cat).append('\n');

        // 最近 12 场明细
        sb.append("【最近记录】\n");
        int n = 0;
        for (Run r : runs) {
            if (n++ >= 12) break;
            sb.append(fmtDate(r.start)).append(' ').append(r.label());
            if (r.dist > 0) sb.append(' ').append(fmt(r.dist / 1000.0, 2)).append("km");
            if (r.timer > 0) sb.append(' ').append(clock(r.timer));
            if (r.pace > 0 && r.dist > 300) sb.append(" 配速").append(pace(r.pace));
            if (r.avgHr > 0) sb.append(" 心率").append(Math.round(r.avgHr)).append('/').append(Math.round(r.maxHr));
            if (r.avgCad > 0) sb.append(" 步频").append(Math.round(r.avgCad));
            if (r.ascent > 1) sb.append(" 爬升").append(Math.round(r.ascent)).append('m');
            sb.append('\n');
        }

        // 最好成绩
        if (h != null && (h.p5k > 0 || h.p10k > 0 || h.pHalf > 0 || h.pFull > 0)) {
            sb.append("【成绩水平（小米模型预测）】");
            if (h.p5k > 0) sb.append("5K ").append(clock(h.p5k)).append(' ');
            if (h.p10k > 0) sb.append("10K ").append(clock(h.p10k)).append(' ');
            if (h.pHalf > 0) sb.append("半马 ").append(clock(h.pHalf)).append(' ');
            if (h.pFull > 0) sb.append("全马 ").append(clock(h.pFull));
            sb.append('\n');
        }
        if (h != null && h.loadWeek > 0) {
            sb.append("【训练负荷】7天 ").append(h.loadWeek).append(" TRIMP");
            if (h.loadToday > 0) sb.append("，今天 ").append(h.loadToday);
            sb.append('\n');
        }
        return sb.toString();
    }

    private static void append(String block, StringBuilder sb) {
        if (block == null) return;
        sb.append(block).append('\n');
    }

    private static String $span(List<Run> runs, long since, String label) {
        int n = 0; double km = 0; long sec = 0; double paceSum = 0; int paceN = 0;
        double hrSum = 0; int hrN = 0;
        for (Run r : runs) {
            if (r.start < since) continue;
            if (!family(r).equals("running") && !family(r).equals("walking")) {
                // 距离/时长统计含骑行，但配速只算跑走
            }
            n++; km += r.dist / 1000.0; sec += r.timer;
            if (r.pace > 0 && r.dist > 500) { paceSum += r.pace; paceN++; }
            if (r.avgHr > 0) { hrSum += r.avgHr; hrN++; }
        }
        if (n == 0) return "【" + label + "】没有运动";
        StringBuilder sb = new StringBuilder();
        sb.append("【").append(label).append("】").append(n).append(" 场 ")
                .append(fmt(km, 1)).append("km ").append(clock((int) sec));
        if (paceN > 0) sb.append(" 平均配速 ").append(pace((int) Math.round(paceSum / paceN)));
        if (hrN > 0) sb.append(" 平均心率 ").append(Math.round(hrSum / hrN));
        return sb.toString();
    }

    private static String family(Run r) {
        String k = r.key != null ? r.key : (r.category != null ? r.category : "");
        k = k.toLowerCase(Locale.US);
        if (k.contains("running") || k.contains("treadmill")) return "running";
        if (k.contains("riding") || k.contains("cycling") || k.contains("spinning")) return "riding";
        if (k.contains("walking") || k.contains("hiking") || k.contains("mountaineering")) return "walking";
        return "other";
    }

    private static String fmtDate(long ts) {
        return new SimpleDateFormat("MM-dd", Locale.CHINA).format(new Date(ts * 1000L));
    }

    private static String clock(int sec) {
        if (sec <= 0) return "—";
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String pace(double secPerKm) {
        int s = (int) Math.round(secPerKm);
        return String.format(Locale.US, "%d'%02d\"", s / 60, s % 60);
    }

    private static String fmt(double v, int d) {
        return String.format(Locale.US, "%." + d + "f", v);
    }

    // ---------------- 请求 ----------------

    public static void ask(final Context app, final List<String[]> history,
                           final String question, final Callback cb) {
        ask(app, history, question, null, cb);
    }

    /**
     * OpenAI 兼容 /chat/completions 调用。
     * history 每项 {role, content}，role 仅 user / assistant。
     * attaches 为本次提问附带的文档文本/图片，仅作用于当前这一轮。
     */
    public static void ask(final Context app, final List<String[]> history,
                           final String question, final List<Attach> attaches,
                           final Callback cb) {
        final String baseUrl = base(app);
        final String mdl = model(app);
        final String key = key(app);
        if (key.length() < 8) {
            cb.onError("还没有填 API Key，点右上角齿轮设置。");
            return;
        }

        new Thread(new Runnable() {
            public void run() {
                String ok = null, err = null;
                HttpURLConnection conn = null;
                final java.util.LinkedHashMap<String, String> srcMap =
                        new java.util.LinkedHashMap<String, String>();
                int webSearches = 0;
                try {
                    String data;
                    try {
                        data = LocalData.json(app).toString();
                    } catch (Throwable t) {
                        data = snapshot(app);
                    }
                    String detail = TrackDetail.maybe(app, question);
                    if (detail != null && detail.length() > 0) data = data + "\n" + detail;
                    try {
                        String queried = RunQuery.augment(app, question);
                        if (queried != null && queried.length() > 0) data = data + "\n" + queried;
                    } catch (Throwable ignored) {
                    }
                    try {
                        String health = HealthHistory.augment(app, question);
                        if (health != null && health.length() > 0) data = data + "\n" + health;
                    } catch (Throwable ignored) {
                    }

                    JSONArray msgs = new JSONArray();
                    JSONObject sys = new JSONObject();
                    sys.put("role", "system");
                    sys.put("content", SYSTEM + "\n\n以下是这位用户本机的真实运动与健康数据（每次提问实时读取，未经过任何中转服务器）。"
                            + "JSON 中距离单位为米、时长为秒、配速为秒/公里、时间戳为 Unix 秒；runs 按时间倒序。"
                            + "若附带【单场逐点】则是该场逐公里/采样数据，没有该段时不要编造分段：\n" + data);
                    msgs.put(sys);
                    if (history != null) {
                        int from = Math.max(0, history.size() - 8);
                        for (int i = from; i < history.size(); i++) {
                            String[] m = history.get(i);
                            if (m == null || m.length < 2 || m[1] == null || m[1].length() == 0) continue;
                            JSONObject o = new JSONObject();
                            o.put("role", "assistant".equals(m[0]) ? "assistant" : "user");
                            o.put("content", m[1]);
                            msgs.put(o);
                        }
                    }
                    StringBuilder userText = new StringBuilder(question == null ? "" : question);
                    List<String> imageUrls = new ArrayList<String>();
                    if (attaches != null) {
                        int docBudget = 60000;
                        int used = 0;
                        for (Attach a : attaches) {
                            if (a == null) continue;
                            if (a.text != null && a.text.trim().length() > 0 && used < docBudget) {
                                int room = docBudget - used;
                                String t = a.text;
                                if (t.length() > room) {
                                    t = t.substring(0, room) + "\n……（附件总内容过长，已截断）";
                                }
                                userText.append("\n\n【附件：").append(a.name).append("】\n").append(t);
                                used += t.length();
                            }
                            if (a.imageUrls != null) imageUrls.addAll(a.imageUrls);
                        }
                    }
                    String qText = userText.toString().trim();
                    if (qText.length() == 0 && !imageUrls.isEmpty()) {
                        qText = "请分析这" + (imageUrls.size() > 1 ? "些图片" : "张图片") + "。";
                    }

                    JSONObject u = new JSONObject();
                    u.put("role", "user");
                    if (imageUrls.isEmpty()) {
                        u.put("content", qText);
                    } else {
                        // 多模态消息：文本 + 图片 data URL（OpenAI 视觉协议）。
                        JSONArray parts = new JSONArray();
                        JSONObject tp = new JSONObject();
                        tp.put("type", "text");
                        tp.put("text", qText);
                        parts.put(tp);
                        int maxImg = Math.min(imageUrls.size(), 6);
                        for (int i = 0; i < maxImg; i++) {
                            JSONObject ip = new JSONObject();
                            ip.put("type", "image_url");
                            JSONObject iu = new JSONObject();
                            iu.put("url", imageUrls.get(i));
                            ip.put("image_url", iu);
                            parts.put(ip);
                        }
                        if (imageUrls.size() > maxImg) {
                            JSONObject more = new JSONObject();
                            more.put("type", "text");
                            more.put("text", "（附件图片较多，仅发送前 " + maxImg + " 张）");
                            parts.put(more);
                        }
                        u.put("content", parts);
                    }
                    msgs.put(u);

                    JSONObject body = new JSONObject();
                    body.put("model", mdl);
                    body.put("messages", msgs);
                    body.put("temperature", 0.6);
                    body.put("stream", true);

                    String b = baseUrl;
                    String url;
                    if (b.endsWith("/chat/completions")) {
                        url = b;
                    } else {
                        if (b.endsWith("/")) b = b.substring(0, b.length() - 1);
                        url = b + "/chat/completions";
                    }

                    boolean webWanted = webEnabled(app) && isVolcBase(b);
                    if (webWanted) {
                        body.put("web_search_options", new JSONObject());
                        // 让最后一个流式包携带 usage.tool_usage.web_search 搜索次数。
                        body.put("stream_options",
                                new JSONObject().put("include_usage", true));
                    }
                    Handler ui = new Handler(Looper.getMainLooper());
                    int maxAttempts = webWanted ? 2 : 1;

                    for (int attempt = 0; attempt < maxAttempts; attempt++) {
                        boolean canFallback = webWanted && attempt == 0;
                        if (conn != null) {
                            conn.disconnect();
                            conn = null;
                        }
                        conn = (HttpURLConnection) new URL(url).openConnection();
                        conn.setRequestMethod("POST");
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(90000);
                        conn.setDoOutput(true);
                        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setRequestProperty("Accept-Encoding", "identity");
                        conn.setRequestProperty("Cache-Control", "no-cache");
                        conn.setRequestProperty("Authorization", "Bearer " + key);
                        byte[] out = body.toString().getBytes("UTF-8");
                        conn.setFixedLengthStreamingMode(out.length);
                        OutputStream os = conn.getOutputStream();
                        os.write(out);
                        os.flush();
                        os.close();

                        int code = conn.getResponseCode();
                        if (code >= 200 && code < 300) {
                            BufferedReader br = new BufferedReader(
                                    new InputStreamReader(conn.getInputStream(), "UTF-8"));
                            StringBuilder full = new StringBuilder();
                            long lastPost = 0;
                            String line;
                            while ((line = br.readLine()) != null) {
                                if (!line.startsWith("data:")) continue;
                                String payload = line.substring(5).trim();
                                if (payload.length() == 0 || "[DONE]".equals(payload)) continue;
                                try {
                                    JSONObject o = new JSONObject(payload);
                                    JSONObject usage = o.optJSONObject("usage");
                                    if (usage != null) {
                                        JSONObject tu = usage.optJSONObject("tool_usage");
                                        if (tu != null) {
                                            webSearches = Math.max(webSearches,
                                                    tu.optInt("web_search", 0));
                                        }
                                    }
                                    JSONArray choices = o.optJSONArray("choices");
                                    if (choices == null || choices.length() == 0) continue;
                                    JSONObject ch0 = choices.optJSONObject(0);
                                    if (ch0 == null) continue;
                                    JSONObject delta = ch0.optJSONObject("delta");
                                    // 引用可能随流式 delta 或末包 message 返回，两种都收集。
                                    collectAnnotations(delta, srcMap);
                                    collectAnnotations(ch0.optJSONObject("message"), srcMap);
                                    if (delta == null) continue;
                                    String piece = delta.optString("content", "");
                                    if (piece.length() == 0) continue;
                                    full.append(piece);
                                    long nowMs = System.currentTimeMillis();
                                    if (nowMs - lastPost > 16) {
                                        lastPost = nowMs;
                                        final String snap = full.toString();
                                        ui.post(new Runnable() {
                                            public void run() { cb.onDelta(snap); }
                                        });
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                            br.close();
                            ok = full.toString();
                            if (ok.trim().length() == 0) err = "服务返回空内容";
                            break;
                        } else {
                            String errBody = read(conn.getErrorStream());
                            if (canFallback && isWebUnsupported(code, errBody)) {
                                // 账号/模型未开通联网或该参数不被接受：去掉联网相关参数静默重试一次。
                                body.remove("web_search_options");
                                body.remove("stream_options");
                                continue;
                            }
                            err = explain(code, errBody);
                            break;
                        }
                    }
                } catch (Throwable t) {
                    err = friendly(t);
                } finally {
                    if (conn != null) conn.disconnect();
                }
                final String fOk = ok, fErr = err;
                final int fSearches = webSearches;
                final java.util.List<Source> fSources;
                if (fOk != null && (!srcMap.isEmpty() || fSearches > 0)) {
                    java.util.List<Source> list = new java.util.ArrayList<Source>();
                    for (java.util.Map.Entry<String, String> e : srcMap.entrySet()) {
                        list.add(new Source(e.getValue(), e.getKey()));
                    }
                    fSources = list;
                } else {
                    fSources = null;
                }
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        if (fOk != null) {
                            if (fSources != null) cb.onSources(fSources, fSearches);
                            cb.onOk(fOk);
                        } else {
                            cb.onError(fErr == null ? "请求失败" : fErr);
                        }
                    }
                });
            }
        }, "assistant-ask").start();
    }

    private static final String SYSTEM =
            "你是这位用户手机里的运动数据助手，语气自然、简短、直给，像一个懂训练的跑友。\n"
            + "规则：\n"
            + "1. 只依据给出的数据和常识回答，数据里没有的东西不要编；缺数据就直接说没有记录。\n"
            + "2. 用中文，口语化、结构清晰；可以使用短标题、加粗、有序/无序列表和 Markdown 表格，但不要堆砌符号，表格只在确有多列对比时使用。\n"
            + "3. 问训练建议时给具体数字（配速区间、周跑量、强度比例），不要空话。\n"
            + "4. 涉及伤病或身体异常，提醒对方找专业医生，不要装医生。\n"
            + "5. 简单问题控制在 120 字以内；需要表格、分段或详细方案时可以展开。\n"
            + "6. 只能依据给出的 JSON 和单场数据；问某场逐公里/心率曲线但没有对应数据时，直接说这场没读到逐点记录，不要编。\n"
            + "7. 当用户想看跑量、时长、次数、配速、心率的趋势、变化或对比时，在简短文字后追加一个图表代码块，由 App 用本机真实数据绘图；代码块里只写指标和范围，不要自己填数字，一次最多一个，格式严格如下：\n"
            + "```mifit-chart\n"
            + "{\"metric\":\"weekly_distance\",\"weeks\":8}\n"
            + "```\n"
            + "metric 只能取 weekly_distance、weekly_duration、weekly_sessions、weekly_pace、weekly_hr（按周），"
            + "或 runs_distance、runs_pace、runs_hr（按最近场次）。周类用 weeks（4-12，默认8），"
            + "场次类用 count（5-20，默认10）。不适合画图或数据不足时不要输出代码块，也不要输出任何其他 JSON。\n"
            + "8. 【时间窗统计】【指定场次】【单场逐点】是 App 按问题在全部本机记录上检索和计算的结果；"
            + "涉及具体日期、历史时间段、趋势对比、某一次运动或逐公里数据时以这些块为准，块里没有的日期、场次和数值不要编造。\n"
            + "9. 【健康历史】是按问题时间窗从小米云拉取并聚合的睡眠、心率、静息心率、步数、血氧、压力、站立、"
            + "训练负荷、体重、摄氧量等记录；回答跨天健康趋势时以该块为准。块里标注“仅回溯最近 N 天”或"
            + "“没有返回记录”时，如实说明接口范围或缺失，不要用常识补数字，也不要把分钟级采样说成逐秒数据。\n"
            + "10. 当问题涉及实时外部信息（最新新闻、天气、赛事、产品或模型资料等）时可联网检索，"
            + "并在正文相关表述后用 Markdown 链接（[来源名](URL)）标注；用户本人的运动与健康数值只能来自上面的数据块，"
            + "联网结果不得替代或编造个人记录。回答末尾不要再单独罗列整段参考链接，App 会统一展示来源卡片。";

    private static void collectAnnotations(JSONObject container,
                                          java.util.Map<String, String> out) {
        if (container == null) return;
        JSONArray anns = container.optJSONArray("annotations");
        if (anns == null) return;
        for (int i = 0; i < anns.length(); i++) {
            try {
                JSONObject a = anns.optJSONObject(i);
                if (a == null) continue;
                String url = "", title = "";
                // Chat API：{type:url_citation, url_citation:{title,url}}
                JSONObject uc = a.optJSONObject("url_citation");
                if (uc != null) {
                    url = uc.optString("url", "");
                    title = uc.optString("title", "");
                }
                // 兼容扁平结构：{title,url}
                if (url.length() == 0) {
                    url = a.optString("url", "");
                    if (title.length() == 0) title = a.optString("title", "");
                }
                url = url == null ? "" : url.trim();
                if (url.length() == 0 || out.containsKey(url)) continue;
                if (title == null || title.trim().length() == 0) title = url;
                out.put(url, title.trim());
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isWebUnsupported(int code, String body) {
        if (code != 400 && code != 403 && code != 404) return false;
        if (body == null) return false;
        String s = body.toLowerCase(Locale.ROOT);
        return s.contains("web_search") || s.contains("search_options")
                || s.contains("stream_options") || s.contains("include_usage")
                || s.contains("联网") || s.contains("插件") || s.contains("plugin")
                || s.contains("web search");
    }

    private static String explain(int code, String body) {
        String msg = "", ecode = "";
        try {
            JSONObject o = new JSONObject(body);
            JSONObject e = o.optJSONObject("error");
            if (e != null) {
                msg = e.optString("message", "");
                ecode = e.optString("code", "");
            }
            if (msg.length() == 0) msg = o.optString("message", "");
        } catch (Throwable ignored) { }
        if (msg.length() > 220) msg = msg.substring(0, 220);
        if (code == 401 || code == 403) {
            return "密钥无效或没有权限（" + code + "）。检查 API Key 是否复制完整，以及是否属于该模型所在的账号。";
        }
        if (code == 400) {
            String low = (msg + " " + ecode).toLowerCase(Locale.ROOT);
            if (low.contains("image") || low.contains("vision") || low.contains("multimodal")
                    || low.contains("图片") || low.contains("视觉") || low.contains("content")
                    || low.contains("unsupported") || low.contains("modal")) {
                return "当前模型可能不支持图片/PDF 多模态输入（400）。文本文档可正常分析；"
                        + "图片请在设置里换成支持视觉的模型或视觉接入点。原始错误：" + msg;
            }
        }
        if (code == 404) {
            if (ecode.contains("ModelNotOpen") || msg.contains("activate the model")
                    || msg.contains("尚未开通") || msg.contains("未开通")) {
                return "这个模型还没开通。到火山方舟控制台「开通管理」开通对应模型后再试（新账号通常有免费额度）；"
                        + "也可以在设置里换成已开通的模型，或填 ep- 开头的接入点 ID。";
            }
            if (ecode.contains("NotFound") || msg.contains("does not exist")
                    || msg.contains("do not have access")) {
                return "模型名或接入点不存在、或当前 Key 无权访问。到控制台复制准确的模型 ID，"
                        + "或改用 ep- 开头的接入点 ID；旧模型可能已下线。";
            }
            return "接口地址不对（404）。Base URL 填到 /api/v3（或 /v1）即可，不要把 /chat/completions 也填进去。";
        }
        if (code == 429) return "请求太频繁、触发限流或额度不足（429）。稍后再试，或检查账户余额与免费额度。";
        return "服务返回 " + code + (msg.length() > 0 ? "：" + msg : "");
    }

    private static String friendly(Throwable t) {
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        if (m.contains("Unable to resolve host") || m.contains("UnknownHost")) {
            return "连不上服务器，检查网络或 Base URL。";
        }
        if (m.contains("timeout") || m.contains("Timeout")) return "等太久了，模型没响应，稍后重试。";
        if (m.contains("SSL") || m.contains("Certificate")) return "证书校验失败，换一个接口地址试试。";
        return "请求出错：" + (m.length() > 120 ? m.substring(0, 120) : m);
    }

    private static String read(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    /** 供界面展示：当前数据摘要有多少场、什么时间 */
    public static String statLine(Context c) {
        int n = 0;
        try {
            List<Run> runs = Cache.readRuns(c);
            if (runs != null) n = runs.size();
        } catch (Throwable ignored) { }
        Calendar cal = Calendar.getInstance();
        String t = String.format(Locale.US, "%02d-%02d %02d:%02d",
                cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
        return "已读取本机 " + n + " 场运动 · " + t;
    }
}
