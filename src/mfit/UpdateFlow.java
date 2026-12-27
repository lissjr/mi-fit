package com.hanxing.mifit;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 应用内更新：拉取 GitHub Release 或自建 version.json -> 比对版本 -> 带进度下载 APK -> 拉起系统安装器。
 * 界面全部走 {@link UpdateUi} 的 Compose 玻璃弹窗，本类只负责数据、下载与安装。
 */
public final class UpdateFlow {

    private static final String PREF = "mfit";
    private static final String KEY_URL = "updateUrl";
    /** 默认走 GitHub Releases：/releases/latest 返回最新正式版及 APK 附件。 */
    private static final String DEFAULT_URL =
            "https://api.github.com/repos/lissjr/mi-fit/releases/latest";
    private static final String SOURCE_HINT =
            "可填 GitHub 最新 Release 接口（…/releases/latest），或自建 version.json 直链。";

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile boolean checking = false;
    private static volatile boolean downloading = false;

    private enum Retry { NONE, CHECK, DOWNLOAD }

    private static volatile Retry retryKind = Retry.NONE;
    private static volatile String lastCheckUrl = null;
    private static volatile Info pending = null;

    private UpdateFlow() {
    }

    public static void start(final Activity a) {
        if (a == null || a.isFinishing()) return;
        if (checking || downloading) return;   // 更新弹窗已在前台，状态会自行刷新
        String url = prefs(a).getString(KEY_URL, DEFAULT_URL).trim();
        if (url.isEmpty()) {
            UpdateUi.source(a, "", SOURCE_HINT, null);
            return;
        }
        check(a, url);
    }

    private static SharedPreferences prefs(Activity a) {
        return a.getSharedPreferences(PREF, Activity.MODE_PRIVATE);
    }

    // ---------------- 更新源 ----------------

    public static void editSource(final Activity a) {
        if (a == null || a.isFinishing()) return;
        UpdateUi.source(a, prefs(a).getString(KEY_URL, DEFAULT_URL), SOURCE_HINT, null);
    }

    public static void saveSource(final Activity a, final String rawUrl) {
        if (a == null || a.isFinishing()) return;
        String u = rawUrl == null ? "" : rawUrl.trim();
        if (u.isEmpty()) {
            UpdateUi.source(a, u, SOURCE_HINT, "地址不能为空");
            return;
        }
        prefs(a).edit().putString(KEY_URL, u).apply();
        check(a, u);
    }

    // ---------------- 检查 ----------------

    private static void check(final Activity a, final String jsonUrl) {
        if (a == null || a.isFinishing()) return;
        checking = true;
        retryKind = Retry.CHECK;
        lastCheckUrl = jsonUrl;
        UpdateUi.checking(a);
        new Thread(() -> {
            Info info = null;
            String err = null;
            try {
                String body = httpGetString(jsonUrl);
                JSONObject jo = new JSONObject(body);
                if (jo.has("message") && !jo.has("tag_name") && !jo.has("versionCode")) {
                    throw new java.io.IOException("更新源返回：" + jo.optString("message"));
                }
                info = Info.parse(jo);
                if (!info.isNewerThan(currentCode(a), currentName(a))) info = null;
            } catch (Exception e) {
                err = human(e);
            }
            final Info found = info;
            final String error = err;
            UI.post(() -> {
                checking = false;
                if (a.isFinishing()) return;
                if (error != null) {
                    UpdateUi.error(a, "检查更新失败：" + error, true, true);
                    return;
                }
                if (found == null) {
                    UpdateUi.latest(a, currentName(a));
                    return;
                }
                pending = found;
                String size = found.size > 0 ? mb(found.size) : "";
                UpdateUi.prompt(a,
                        found.displayName(),
                        size,
                        found.notes,
                        !found.apk.isEmpty(),
                        !found.page.isEmpty());
            });
        }).start();
    }

    // ---------------- 下载 ----------------

    /** 更新弹窗主按钮：有 APK 直链则下载，否则打开发布网页。 */
    public static void primary(final Activity a) {
        if (a == null || a.isFinishing()) return;
        Info info = pending;
        if (info == null) {
            UpdateUi.dismiss();
            return;
        }
        if (!info.apk.isEmpty()) download(a, info);
        else openPage(a, info.page);
    }

    public static void retry(final Activity a) {
        if (a == null || a.isFinishing()) return;
        if (retryKind == Retry.DOWNLOAD && pending != null) {
            download(a, pending);
        } else {
            String u = lastCheckUrl;
            if (u == null || u.isEmpty()) u = prefs(a).getString(KEY_URL, DEFAULT_URL).trim();
            if (u.isEmpty()) UpdateUi.source(a, "", SOURCE_HINT, null);
            else check(a, u);
        }
    }

    private static void download(final Activity a, final Info info) {
        if (downloading) return;
        downloading = true;
        retryKind = Retry.DOWNLOAD;

        final File dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir != null) dir.mkdirs();
        String rawName = "mifit_" + info.fileTag() + ".apk";
        final File apk = new File(dir, rawName.replaceAll("[^\\w.\\-]", "_"));

        // 已下载过完整安装包（比如上次卡在安装权限），直接进安装，不重复耗流量。
        if (apk.exists() && apk.length() > 1024 * 1024 && looksLikeApk(apk)) {
            downloading = false;
            UpdateUi.progress(a, 100, "安装包已就绪，正在打开安装器…", false);
            install(a, apk);
            return;
        }

        UpdateUi.progress(a, 0, "准备中…", true);

        final java.util.List<String> candidates = downloadCandidates(info);
        new Thread(() -> {
            Exception err = null;
            boolean ok = false;
            final int totalLines = candidates.size();
            for (int idx = 0; idx < totalLines && !ok; idx++) {
                final String u = candidates.get(idx);
                final int lineNo = idx + 1;
                apk.delete(); // 每条线路从头写，避免错误页/残片追加到有效包
                try {
                    UI.post(() -> {
                        if (a.isFinishing()) return;
                        UpdateUi.progress(a, 0,
                                totalLines > 1 ? "正在连接下载线路 " + lineNo + "/" + totalLines + "…" : "准备中…",
                                true);
                    });
                    httpDownload(u, apk, (done, total) -> UI.post(() -> {
                        if (a.isFinishing()) return;
                        long t = total > 0 ? total : info.size;
                        if (t > 0) {
                            int pct = (int) Math.min(99, done * 100 / t);
                            UpdateUi.progress(a, pct,
                                    pct + "%　" + kb(done) + " / " + kb(t), false);
                        } else {
                            UpdateUi.progress(a, 0, "已下载 " + kb(done), true);
                        }
                    }));
                    if (!looksLikeApk(apk)) {
                        throw new java.io.IOException("下载内容不是有效的 APK（可能是错误页或需要登录）");
                    }
                    ok = true;
                } catch (Exception e) {
                    err = e;
                    apk.delete();
                    android.util.Log.w("UpdateFlow",
                            "download line " + lineNo + "/" + totalLines + " failed: " + u + " -> " + e);
                }
            }
            final Exception error = ok ? null : err;
            UI.post(() -> {
                downloading = false;
                if (a.isFinishing()) return;
                if (error != null) {
                    UpdateUi.error(a, "下载失败：" + human(error) + "，请重试或稍后换网络再试。", true, false);
                    return;
                }
                UpdateUi.progress(a, 100, "下载完成，正在打开安装器…", false);
                install(a, apk);
            });
        }).start();
    }

    private interface ProgressSink {
        void onProgress(long done, long total);
    }

    // ---------------- 安装 ----------------

    public static void openInstallSettings(final Activity a) {
        if (a == null) return;
        try {
            a.startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
            }
        }
    }

    private static void install(final Activity a, final File apk) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !a.getPackageManager().canRequestPackageInstalls()) {
            UpdateUi.permission(a);
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(
                    a, a.getPackageName() + ".fileprovider", apk);
            Intent in = new Intent(Intent.ACTION_VIEW);
            in.setDataAndType(uri, "application/vnd.android.package-archive");
            in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(in);
            UpdateUi.dismiss();
        } catch (Exception e) {
            UpdateUi.error(a, "打不开系统安装器：" + e.getMessage(), false, false);
        }
    }

    public static void openPageCurrent(final Activity a) {
        Info info = pending;
        openPage(a, info == null ? null : info.page);
    }

    private static void openPage(Activity a, String url) {
        if (a == null || a.isFinishing()) return;
        if (url == null || url.isEmpty()) {
            UpdateUi.error(a, "没有可用的下载地址", false, false);
            return;
        }
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            UpdateUi.dismiss();
        } catch (Exception e) {
            UpdateUi.error(a, "打不开下载页", false, false);
        }
    }

    // ---------------- HTTP ----------------

    private static HttpURLConnection openConn(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "mifit-update");
        return c;
    }

    /** APK 下载用更短的连接/读超时，国内直连被卡住时能尽快切换备用线路；持续有数据时不会误超时。 */
    private static HttpURLConnection openDownloadConn(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "mifit-update");
        return c;
    }

    private static String resolve(String base, String loc) throws Exception {
        return new URL(new URL(base), loc).toString();
    }

    private static String httpGetString(String url) throws Exception {
        String u = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = openConn(u);
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    u = resolve(u, c.getHeaderField("Location"));
                    continue;
                }
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                InputStream is = c.getInputStream();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                long total = 0;
                while ((n = is.read(buf)) > 0) {
                    total += n;
                    if (total > 2 * 1024 * 1024) throw new java.io.IOException("清单过大");
                    bos.write(buf, 0, n);
                }
                is.close();
                return bos.toString("UTF-8");
            } finally {
                c.disconnect();
            }
        }
        throw new java.io.IOException("重定向次数过多");
    }

    private static void httpDownload(String url, File target, ProgressSink sink) throws Exception {
        String u = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = openDownloadConn(u);
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    u = resolve(u, c.getHeaderField("Location"));
                    continue;
                }
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                long total = c.getContentLengthLong();
                InputStream is = c.getInputStream();
                FileOutputStream fo = new FileOutputStream(target);
                byte[] buf = new byte[64 * 1024];
                long done = 0;
                long lastUi = 0;
                int n;
                while ((n = is.read(buf)) > 0) {
                    fo.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastUi > 150) {
                        lastUi = now;
                        if (sink != null) sink.onProgress(done, total);
                    }
                }
                fo.flush();
                fo.getFD().sync();
                fo.close();
                is.close();
                if (sink != null) sink.onProgress(done, total > 0 ? total : done);
                return;
            } finally {
                c.disconnect();
            }
        }
        throw new java.io.IOException("重定向次数过多");
    }

    /**
     * GitHub release 直连在国内蜂窝网络常卡在首字节；以下公共加速前缀仅作兜底线路，
     * 可用性会随时间变化，任一线路拿到合法 APK 即停止，全部失败才报错。
     * 自建清单可用 mirrors / mirrorUrls 显式追加线路。
     */
    private static final String[] GITHUB_MIRROR_PREFIXES = new String[] {
            "https://ghproxy.net/",
            "https://gh-proxy.com/",
            "https://githubproxy.cc/"
    };

    private static java.util.List<String> downloadCandidates(Info info) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        if (info != null) {
            if (info.apk != null && !info.apk.trim().isEmpty()) set.add(info.apk.trim());
            if (info.mirrors != null) {
                for (String m : info.mirrors) {
                    if (m != null && !m.trim().isEmpty()) set.add(m.trim());
                }
            }
            if (isGitHubReleaseApk(info.apk)) {
                for (String prefix : GITHUB_MIRROR_PREFIXES) set.add(prefix + info.apk);
            }
        }
        return new java.util.ArrayList<>(set);
    }

    private static boolean isGitHubReleaseApk(String u) {
        if (u == null) return false;
        try {
            String h = new URL(u).getHost();
            if (h == null) return false;
            h = h.toLowerCase(java.util.Locale.US);
            return (h.equals("github.com") || h.endsWith(".github.com"))
                    && u.contains("/releases/download/");
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------- 小工具 ----------------

    private static boolean looksLikeApk(File f) {
        if (f == null || !f.exists() || f.length() < 1024 * 1024) return false;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            int b1 = in.read();
            int b2 = in.read();
            return b1 == 'P' && b2 == 'K';   // ZIP/APK 魔数
        } catch (Exception e) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {
            }
        }
    }

    private static long currentCode(Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).getLongVersionCode();
            }
            return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String currentName(Activity a) {
        try {
            return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private static String kb(long bytes) {
        if (bytes >= 1048576) {
            return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
        }
        return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
    }

    private static String mb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private static String human(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) return "网络或文件读写异常";
        return m;
    }

    private static final class Info {
        long code;
        String name = "";
        String apk = "";
        String notes = "";
        String page = "";
        long size;
        final java.util.List<String> mirrors = new java.util.ArrayList<>();

        String displayName() {
            return name.isEmpty() ? String.valueOf(code) : name;
        }

        String fileTag() {
            return name.isEmpty() ? String.valueOf(code) : name;
        }

        boolean isNewerThan(long currentCode, String currentName) {
            // 自建 version.json 带数字 versionCode 时优先用它；GitHub 只有版本名，走语义化比较。
            if (code > 0 && currentCode > 0) return code > currentCode;
            return compareVersion(name, currentName) > 0;
        }

        static Info parse(JSONObject j) {
            if (j.has("tag_name")) return parseGitHub(j);
            return parseJson(j);
        }

        private static Info parseJson(JSONObject j) {
            Info i = new Info();
            i.code = j.optLong("versionCode", j.optLong("code", 0));
            i.name = j.optString("versionName", j.optString("name", "")).trim();
            i.apk = j.optString("url",
                    j.optString("apkUrl", j.optString("downloadUrl", ""))).trim();
            i.notes = j.optString("notes",
                    j.optString("changelog", j.optString("desc", ""))).trim();
            i.page = j.optString("pageUrl", j.optString("htmlUrl", "")).trim();
            i.size = j.optLong("size", j.optLong("apkSize", 0));
            JSONArray mirrorArr = j.optJSONArray("mirrors");
            if (mirrorArr != null) {
                for (int k = 0; k < mirrorArr.length(); k++) {
                    String m = mirrorArr.optString(k, "").trim();
                    if (!m.isEmpty()) i.mirrors.add(m);
                }
            }
            String mirrorCsv = j.optString("mirrorUrls", "").trim();
            if (!mirrorCsv.isEmpty()) {
                for (String m : mirrorCsv.split("[,;\\s]+")) {
                    if (m != null && !m.trim().isEmpty()) i.mirrors.add(m.trim());
                }
            }
            if (i.code <= 0 && i.name.isEmpty()) {
                throw new IllegalArgumentException("清单缺少 versionCode/versionName");
            }
            if (i.apk.isEmpty() && i.page.isEmpty()) {
                throw new IllegalArgumentException("清单缺少下载地址 url/pageUrl");
            }
            return i;
        }

        /** GitHub /releases/latest：tag_name=vX.Y.Z，body=说明，assets[].browser_download_url。 */
        private static Info parseGitHub(JSONObject j) {
            Info i = new Info();
            String tag = j.optString("tag_name", "").trim();
            i.name = tag.replaceFirst("^[vV]", "");
            i.notes = j.optString("body", "").trim();
            i.page = j.optString("html_url", "").trim();

            JSONObject preferred = null;   // 本包命名的 APK
            JSONObject anyApk = null;       // 其它 APK 兜底
            long preferredSize = 0, anySize = 0;
            JSONArray assets = j.optJSONArray("assets");
            if (assets != null) {
                for (int k = 0; k < assets.length(); k++) {
                    JSONObject an = assets.optJSONObject(k);
                    if (an == null) continue;
                    String nm = an.optString("name", "")
                            .toLowerCase(java.util.Locale.US);
                    if (!nm.endsWith(".apk") || nm.contains("cloud")) continue;
                    long sz = an.optLong("size", 0);
                    if (nm.contains("com.hanxing.mifit_")) {
                        if (sz >= preferredSize) { preferredSize = sz; preferred = an; }
                    } else if (sz >= anySize) {
                        anySize = sz;
                        anyApk = an;
                    }
                }
            }
            JSONObject pick = preferred != null ? preferred : anyApk;
            if (pick != null) {
                i.apk = pick.optString("browser_download_url", "").trim();
                i.size = pick.optLong("size", 0);
            }
            if (i.name.isEmpty()) throw new IllegalArgumentException("Release 缺少 tag_name");
            if (i.apk.isEmpty() && i.page.isEmpty()) {
                throw new IllegalArgumentException("最新 Release 没有可下载的 APK 附件");
            }
            return i;
        }

        private static int compareVersion(String remote, String current) {
            int[] x = versionParts(remote);
            int[] y = versionParts(current);
            int n = Math.max(x.length, y.length);
            for (int k = 0; k < n; k++) {
                int dx = k < x.length ? x[k] : 0;
                int dy = k < y.length ? y[k] : 0;
                if (dx != dy) return Integer.compare(dx, dy);
            }
            return 0;
        }

        private static int[] versionParts(String s) {
            if (s == null) return new int[0];
            String t = s.trim().replaceFirst("^[vV]", "");
            int dash = t.indexOf('-');
            if (dash >= 0) t = t.substring(0, dash);
            String[] p = t.split("\\.");
            int[] r = new int[p.length];
            for (int k = 0; k < p.length; k++) {
                String digits = p[k].replaceAll("\\D+", "");
                r[k] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
            }
            return r;
        }
    }
}
