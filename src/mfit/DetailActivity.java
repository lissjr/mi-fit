package com.hanxing.mifit;

import android.content.Intent;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.compose.ui.platform.ComposeView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** 单场详情：汇总卡片 + 曲线（联动游标）+ 地图 + 导出 FIT */
public class DetailActivity extends ComponentActivity {
    public static Run pending;
    private Run r;
    private Context ctx;
    private LinearLayout chartsHost, mapHost;
    private TrackStatusState trackStatus;
    private Track track;
    private View kpiView;
    private double kgUsed;           // 这场用的体重 kg（0 = 没取到）
    private double pwAvg, pwMax;     // 这场估算功率的平均值与最大值
    private double[] kgInfo;          // {kg, 称重秒}，秒=0 表示手动
    private final List<ChartView> charts = new ArrayList<ChartView>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private DetailBarState barState;

    public static void show(Context c, Run run) {
        pending = run;
        c.startActivity(new Intent(c, DetailActivity.class));
    }

    private int dp(float v) { return Ui.dp(ctx, v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ctx = this;
        Garm.setRegion(getSharedPreferences("mfit", MODE_PRIVATE).getBoolean("gcn", true));
        r = pending;
        if (r == null) { finish(); return; }
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.backdrop(this));

        // ---- 顶栏 ----
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        head.addView(DetailCompose.headerView(this,
                String.format(java.util.Locale.US, "%.2f", r.dist / 1000.0) + " km · " + r.label(),
                MainActivity.timeText(r.start) + " 起 · " + MainActivity.durText(r.timer),
                new DetailCloseAction() {
                    @Override public void close() { finish(); }
                }));
        root.addView(head);

        // ---- 内容 ----
        ScrollView sc = new ScrollView(ctx);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(12), dp(16), dp(24));
        body.addView(kpiView = kpiGrid());
        if (r.stride > 0 || r.ct > 0 || r.vamp > 0 || r.vsr > 0) {
            body.addView(sectionTitle("跑步动态", ""));
            body.addView(dynamicGrid());
        }

        trackStatus = new TrackStatusState("正在取逐点轨迹…");
        body.addView(sectionTitle("曲线", ""));
        body.addView(DetailCompose.trackStatusView(this, trackStatus));
        chartsHost = new LinearLayout(ctx);
        chartsHost.setOrientation(LinearLayout.VERTICAL);
        body.addView(chartsHost);

        body.addView(sectionTitle("地图", ""));
        mapHost = new LinearLayout(ctx);
        mapHost.setOrientation(LinearLayout.VERTICAL);
        body.addView(mapHost);

        body.addView(note());
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ---- 底栏 ----
        LinearLayout barWrap = new LinearLayout(ctx);
        barWrap.setOrientation(LinearLayout.VERTICAL);
        barWrap.setBackground(Ui.glassBar(this, false));
        barState = new DetailBarState(
                Garm.hasToken(ctx) ? "上传 Garmin" : "登录佳明",
                "导出这一场");
        barWrap.addView(DetailCompose.bottomBarView(this, barState, new DetailBarActions() {
            @Override public void garmin() {
                Lg.i("mfit", "garmin click token=" + Garm.hasToken(ctx));
                if (Garm.hasToken(ctx)) doUpload();
                else askLogin();
            }

            @Override public void export() { DetailActivity.this.export(); }
        }));
        root.addView(barWrap);

        setContentView(root);
        Edge.setup(this, root, head, barWrap);
        Edge.applyColumnWidth(this, root);
        LiquidGlass.wrapBar(barWrap, 0, 18);

        if (r.hasTrack()) loadTrack(); else loadCloudTrack();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        View root = findViewById(android.R.id.content);
        if (root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0) {
            Edge.applyColumnWidth(this, ((ViewGroup) root).getChildAt(0));
        }
    }

    private void toast(String s) { Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show(); }

    // ---------- 轨迹 ----------
    // ---------- 云端轨迹 ----------
    private void loadCloudTrack() {
        new Thread(new Runnable() {
            public void run() {
                Track t = null;
                String err = null;
                double kg = 0;
                long kgTs = 0;
                try {
                    if (r.sid == null || r.sid.length() == 0) throw new Exception("这场没有云端编号");
                    final String cacheKey = TrkCache.activityKey(r);
                    JSONObject rep = r.rep;
                    int proto = rep == null ? 0 : rep.optInt("proto_type", 0);
                    int tz = rep == null ? 0 : rep.optInt("timezone", 0);
                    long ts = rep == null ? r.start : rep.optLong("time", r.start);
                    // 先看本机缓存：同一场第二次打开不用再联网
                    byte[] rec = TrkCache.get(ctx, cacheKey, Fds.RECORD);
                    byte[] gps = TrkCache.get(ctx, cacheKey, Fds.GPS);
                    // 有的场次本来就没有 GPS 文件（室内 / 力量 / 球类），云端会 404；
                    // 两个文件分开取，缺一个不算整场失败
                    if (rec == null || gps == null) {
                        Cloud cl = CloudStore.load(ctx);
                        if (cl == null || !cl.logged()) throw new Exception("先在「我的」里登录小米账号");
                        String recSuf = Fds.suffix(r.sid, ts, tz, proto, Fds.RECORD);
                        String gpsSuf = Fds.suffix(r.sid, ts, tz, proto, Fds.GPS);
                        org.json.JSONArray items = new org.json.JSONArray();
                        items.put(new JSONObject().put("timestamp", ts).put("suffix", recSuf));
                        items.put(new JSONObject().put("timestamp", ts).put("suffix", gpsSuf));
                        JSONObject resp = cl.genDownload(r.sid, items);
                        JSONObject map = resp.optJSONObject("result");
                        if (map == null) throw new Exception("云端没返回文件列表");
                        if (rec == null) {
                            rec = tryFds(map.optJSONObject(Fds.serverKey(recSuf, ts)));
                            if (rec != null) TrkCache.put(ctx, cacheKey, Fds.RECORD, rec);
                        }
                        if (gps == null) {
                            gps = tryFds(map.optJSONObject(Fds.serverKey(gpsSuf, ts)));
                            if (gps != null) TrkCache.put(ctx, cacheKey, Fds.GPS, gps);
                        }
                        if (rec == null && gps == null) throw new Exception("云端这一场没有逐点文件");
                    }
                    t = Track.analyze(rec, gps, r.dist, r.timer);
                    Lg.i("mfit", "cloud track key=" + cacheKey.substring(0, 12)
                            + " start=" + r.start + " rec=" + (rec == null ? 0 : rec.length)
                            + " gps=" + (gps == null ? 0 : gps.length)
                            + " pts=" + (t == null ? 0 : t.track.size())
                            + " frames=" + (t == null ? 0 : t.spd.length)
                            + " ver=r" + (t == null ? "?" : t.recVer + "p" + t.recProto)
                            + "/g" + (t == null ? "?" : t.gpsVer));
                    // 文件拿到了但解不出点：是新的记录/GPS 格式版本，如实说明，别报“没有文件”
                    if (t != null && t.spd.length == 0 && (rec != null || gps != null)) {
                        err = "这一场的逐点文件是新格式（记录 v" + t.recVer + " p" + t.recProto
                                + " / GPS v" + t.gpsVer + "），解析器还不支持";
                    }
                    try {
                        Cloud kgCl = CloudStore.load(ctx);
                        if (kgCl != null && kgCl.logged()) {
                            CloudDb db = new CloudDb(kgCl);
                            java.util.List<java.util.Map<String, Object>> ws =
                                    db.weightRows(r.start - 60L * 86400L, r.start + 86400L);
                            for (java.util.Map<String, Object> w : ws) {
                                Object wv = w.get("weight"), wt = w.get("time");
                                if (!(wv instanceof Number) || !(wt instanceof Number)) continue;
                                double v = ((Number) wv).doubleValue();
                                long ts2 = ((Number) wt).longValue();
                                if (v > 0 && ts2 <= r.start + 3600 && ts2 >= kgTs) { kg = v; kgTs = ts2; }
                            }
                        }
                    } catch (Throwable ignored) { }
                    Lg.i("mfit", "cloud kg=" + kg);
                } catch (Exception e) {
                    Lg.i("mfit", "cloud track fail " + e);
                    err = Say.human(e, "云端这一场的轨迹没取下来");
                }
                final Track ft = t;
                final String ferr = err;
                final double fkg = kg;
                final long fkt = kgTs;
                ui.post(new Runnable() {
                    public void run() {
                        if (ft == null || (!ft.selfTest && ft.spd.length == 0)) {
                            trackStatus.setText("轨迹取不到：" + (ferr == null ? "云端这一场没有逐点文件" : ferr));
                            return;
                        }
                        track = ft;
                        kgUsed = fkg;
                        kgInfo = fkg > 0 ? new double[]{fkg, fkt} : null;
                        if ((r.isRun() || r.isWalk()) && kgUsed > 0) {
                            double[] pw = Power.series(ft.spd, ft.alt, ft.t, kgUsed, r.isWalk());
                            double sum = 0;
                            int n = 0;
                            pwMax = 0;
                            for (double p : pw) {
                                if (p > 0) { sum += p; n++; if (p > pwMax) pwMax = p; }
                            }
                            pwAvg = n > 0 ? sum / n : 0;
                        }
                        if (kpiView != null && kpiView.getParent() instanceof LinearLayout) {
                            LinearLayout p = (LinearLayout) kpiView.getParent();
                            int at = p.indexOfChild(kpiView);
                            p.removeView(kpiView);
                            kpiView = kpiGrid();
                            p.addView(kpiView, at);
                        }
                        if (ft.track.isEmpty()) {
                            trackStatus.setText("这一场没有 GPS 轨迹（室内运动），下面是手表记的曲线");
                            trackStatus.setVisible(true);
                        } else {
                            trackStatus.setVisible(false);
                        }
                        buildCharts(ft);
                        buildMap(ft);
                    }
                });
            }
        }).start();
    }

    private byte[] readFds(JSONObject e) throws Exception {
        if (e == null) return null;
        String url = e.optString("url", null);
        String key = e.optString("obj_key", null);
        if (url == null || url.length() == 0) return null;
        byte[] body = Fds.fetch(url);
        if (key == null || key.length() == 0) return body;
        return Fds.decrypt(body, key);
    }

    /** 允许缺失：云端没这个文件（室内运动没有 GPS）就当没有，不抛异常 */
    private byte[] tryFds(JSONObject e) {
        if (e == null) return null;
        try {
            return readFds(e);
        } catch (Exception ex) {
            Lg.i("mfit", "file skip " + e.optString("url", "") + " -> " + ex);
            return null;
        }
    }

    private void loadTrack() {
        new Thread(new Runnable() {
            public void run() {
                RootShell sh = new RootShell();
                Track t = null;
                String err = null;
                double[] kinfo = null;
                boolean rootOk = false;
                try {
                    rootOk = sh.start(ctx);
                    if (rootOk) kinfo = Weight.cached(ctx, sh).at(r.start);
                    // 统一加载：已解密的 trk2 缓存优先（免 root、断网可用），再 root 直读并回填。
                    // 不能只 root 直读小米源文件——那里可能是加密包裹，解不出时会漏掉已落地的明文缓存。
                    t = Tracks.load(ctx, rootOk ? sh : null, r);
                    if (t == null && !rootOk && (r.sid == null || r.sid.length() == 0)) {
                        err = "本机这次记录要读手机里的轨迹，先到 root 管理器给本 App 授权";
                    }
                } catch (Exception e) {
                    Lg.i("mfit", "local track fail " + e);
                    err = Say.human(e, "本机的轨迹文件没读出来");
                }
                final Track ft = t;
                final String ferr = err;
                final double[] fk = kinfo;
                ui.post(new Runnable() {
                    public void run() {
                        if (ft == null || !ft.selfTest) {
                            // 本地缓存/root 都没解出来：有云端编号时回退云端下载（其内部仍会先查缓存），
                            // 不要直接显示“读不到”，避免云端已解密的场次在本地分支被卡死。
                            if (r.sid != null && r.sid.length() > 0) {
                                Lg.i("mfit", "local track unavailable, fallback cloud start=" + r.start);
                                loadCloudTrack();
                                return;
                            }
                            trackStatus.setText("轨迹没画出来：" + (ferr == null ? "这一场的轨迹文件读不到内容" : ferr));
                            return;
                        }
                        track = ft;
                        kgInfo = fk;
                        kgUsed = fk != null ? fk[0] : 0;
                        Lg.i("mfit", "detail kg=" + kgUsed
                                + " info=" + (fk == null ? "null" : (fk[0] + "@" + (long) fk[1])
                                + " run=" + r.start));
                        if ((r.isRun() || r.isWalk()) && kgUsed > 0) {
                            double[] pw = Power.series(ft.spd, ft.alt, ft.t, kgUsed, r.isWalk());
                            double sum = 0;
                            int n = 0;
                            pwMax = 0;
                            for (double p : pw) {
                                if (p > 0) { sum += p; n++; if (p > pwMax) pwMax = p; }
                            }
                            pwAvg = n > 0 ? sum / n : 0;
                        }
                        if (kpiView != null && kpiView.getParent() instanceof LinearLayout) {
                            LinearLayout p = (LinearLayout) kpiView.getParent();
                            int at = p.indexOfChild(kpiView);
                            p.removeView(kpiView);
                            kpiView = kpiGrid();
                            p.addView(kpiView, at);
                        }
                        if (ft.track.isEmpty()) {
                            trackStatus.setText("这一场没有 GPS 轨迹（室内运动），下面是手表记的曲线");
                            trackStatus.setVisible(true);
                        } else {
                            trackStatus.setVisible(false);
                        }
                        buildCharts(ft);
                        buildMap(ft);
                    }
                });
            }
        }).start();
    }

    private void buildCharts(Track t) {
        charts.clear();
        chartsHost.removeAllViews();

        // 区间覆盖只读取已保存/已缓存的设置，不在图表线程触发历史重算
        int[] hrEdges = HrZones.manual(this);
        if (hrEdges == null) hrEdges = HrZones.cachedAuto(this);
        ChartView.Zones hrZone = ZoneStats.hr(t.hr, t.mtArr, hrEdges);
        addChart("心率", "bpm", t.hr, 0xFFEB2F96, false, t.mtArr, hrZone);
        if (r.isRide()) {
            addChart("速度", "km/h", t.spd, 0xFF2F7CF6, false, t.mtArr);
        } else {
            ChartView.Zones paceZone = ZoneStats.pace(t.pace, t.mtArr, HrZones.pace(this));
            addChart("配速", "/km", t.pace, 0xFF2F7CF6, true, t.mtArr, paceZone);
            addChart("步频", "步/分", t.cad, 0xFF00A870, false, t.mtArr);
        }
        addChart("海拔", "m", t.alt, 0xFF8A53D6, false, t.mtArr);
        if (r.isRun()) {
            addChart("步幅", "cm", t.stride, 0xFF8A53D6, false, t.mtArr);
            addChart("触地时间", "ms", t.ct, 0xFFF77234, false, t.mtArr);
            addChart("垂直振幅", "cm", t.vamp, 0xFF13C2C2, false, t.mtArr);
            addChart("垂直步幅比", "%", t.vsr, 0xFFEB2F96, false, t.mtArr);
        }
        if ((r.isRun() || r.isWalk()) && kgUsed > 0) {
            double[] pw = Power.series(t.spd, t.alt, t.t, kgUsed, r.isWalk());
            if (pw.length > 0)
                addChart("功率 · " + Weight.label(kgInfo), "W", pw, 0xFFF5A623, false, t.mtArr);
        }
    }

    private void addChart(String name, String unit, double[] vals, int color, boolean paceMode,
                          double[] mt) {
        addChart(name, unit, vals, color, paceMode, mt, null);
    }

    private void addChart(String name, String unit, double[] vals, int color, boolean paceMode,
                          double[] mt, ChartView.Zones zones) {
        if (vals == null || vals.length == 0) return;
        boolean any = false;
        for (double v : vals) if (v > 0) { any = true; break; }
        if (!any) return;

        final ChartView cv = new ChartView(ctx, vals, mt, unit, color);
        cv.setPaceMode(paceMode);
        if (zones != null) cv.setZones(zones);
        cv.setOnCursor(new ChartView.OnCursor() {
            public void onCursor(int idx) {
                for (ChartView c : charts) c.setCursor(idx);
            }
        });

        View wrap = DetailCompose.chartCardView(this, name, unit, cv);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = dp(8);
        wrap.setLayoutParams(wlp);
        charts.add(cv);
        chartsHost.addView(wrap);
    }

    private void buildMap(Track t) {
        mapHost.removeAllViews();
        if (t.track.size() < 2) {
            mapHost.addView(DetailCompose.hintView(this, "（这一场的 GPS 点无效）"));
            return;
        }
        final MapView mv = new MapView(ctx);
        mv.setTrack(t.track, r.isRide());

        mapHost.addView(DetailCompose.mapCardView(this, mv, new MapControlActions() {
            @Override public void zoomIn() { mv.zoomBy(1); }
            @Override public void zoomOut() { mv.zoomBy(-1); }
            @Override public void reset() { mv.reset(); }
        }));
    }

    // ---------- 佳明 ----------
    private void askLogin() {
        final GarminLoginState loginState = new GarminLoginState();
        final android.app.Dialog dialog = new android.app.Dialog(this);
        final GarminLoginActions actions = new GarminLoginActions() {
            @Override public void cancel() { dialog.dismiss(); }

            @Override public void login() {
                final String u = loginState.getUsername().trim();
                final String p = loginState.getPassword();
                if (u.length() == 0 || p.length() == 0) {
                    loginState.setError("账号和密码都要填写");
                    return;
                }
                loginState.setBusy(true);
                new Thread(new Runnable() {
                    public void run() {
                        try {
                            String tok = Garm.login(u, p);
                            Garm.saveToken(ctx, tok);
                            ui.post(new Runnable() {
                                public void run() {
                                    dialog.dismiss();
                                    barState.setGarminEnabled(true);
                                    barState.setGarminText("上传 Garmin");
                                    toast("已登录佳明，开始上传");
                                    doUpload();
                                }
                            });
                        } catch (final Exception e) {
                            ui.post(new Runnable() {
                                public void run() {
                                    loginState.setBusy(false);
                                    loginState.setError(Say.human(e, "佳明账号密码不对或网络不通"));
                                    barState.setGarminEnabled(true);
                                    barState.setGarminText("登录佳明");
                                }
                            });
                        }
                    }
                }).start();
            }
        };

        ComposeView content = DetailCompose.garminLoginView(this, loginState, actions);
        androidx.lifecycle.ViewTreeLifecycleOwner.set(content, this);
        androidx.lifecycle.ViewTreeViewModelStoreOwner.set(content, this);
        androidx.savedstate.ViewTreeSavedStateRegistryOwner.set(content, this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        android.view.Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    private void doUpload() {
        if (trackEmpty()) {
            confirmSummaryOnly("上传", new Runnable() {
                public void run() { uploadRun(); }
            });
            return;
        }
        uploadRun();
    }

    private void uploadRun() {
        Lg.i("mfit", "upload start, token=" + (Garm.token(ctx).length()) + " api=" + Garm.api);
        barState.setGarminEnabled(false);
        barState.setGarminText("上传中…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    int[] hrz = HrZones.bounds(ctx);
                    int[] paceZ = HrZones.pace(ctx);
                    byte[] fit = Fit.build(r, track, kgUsed, hrz, paceZ,
                            HrZones.fitMaxHr(ctx, hrz), HrZones.effectiveRhr(ctx));
                    final Garm.Result res = Garm.upload(ctx, fit, Garm.uploadName(r));
                    Lg.i("mfit", "upload done code=" + res.code + " ok=" + res.ok
                            + " dup=" + res.duplicate + " body=" + res.msg);
                    ui.post(new Runnable() {
                        public void run() {
                            barState.setGarminEnabled(true);
                            barState.setGarminText("上传 Garmin");
                            if (!res.ok) toast("上传失败" + (res.code == 401
                                    ? "：佳明登录失效，重新登录一次"
                                    : "：佳明那边没接住，等会儿再试"));
                            else if (res.duplicate) toast("这场之前就传过，佳明里已有同一条记录");
                            else toast("已送到 Garmin，刷新 App 就能看到");
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        public void run() {
                            barState.setGarminEnabled(true);
                            barState.setGarminText("上传 Garmin");
                            toast("上传失败：" + Say.human(e, "佳明那边没接住，等会儿再试"));
                        }
                    });
                }
            }
        }).start();
    }

    // ---------- 导出 ----------
    private boolean trackEmpty() {
        return track == null || track.harness == null || track.harness.isEmpty();
    }

    /** 逐点缺失（未加载/新格式/室内无文件）时，明确告知只能出汇总，由用户决定是否继续 */
    private void confirmSummaryOnly(final String action, final Runnable go) {
        new android.app.AlertDialog.Builder(this)
                .setTitle("这场没有逐点曲线")
                .setMessage("逐点数据还没加载，或属于暂不支持的新格式。此时" + action
                        + "的 FIT 只包含距离、时长、心率、步频等汇总，没有轨迹和每公里计圈。仍要继续吗？")
                .setPositiveButton("仍要" + action, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        go.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void export() {
        if (trackEmpty()) {
            confirmSummaryOnly("导出", new Runnable() {
                public void run() { exportRun(); }
            });
            return;
        }
        exportRun();
    }

    private void exportRun() {
        Lg.i("mfit", "export click, track=" + (track != null));
        barState.setExportEnabled(false);
        barState.setExportText("正在生成…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    int[] hrz = HrZones.bounds(ctx);
                    int[] paceZ = HrZones.pace(ctx);
                    byte[] fit = Fit.build(r, track, kgUsed, hrz, paceZ,
                            HrZones.fitMaxHr(ctx, hrz), HrZones.effectiveRhr(ctx));
                    String name = Fit.fileName(r);
                    String where = FitStore.save(ctx, fit, name);
                    final String msg = where;
                    ui.post(new Runnable() {
                        public void run() {
                            barState.setExportEnabled(true);
                            barState.setExportText("导出这一场");
                            toast("已保存：" + msg);
                        }
                    });
                } catch (final Exception e) {
                    Lg.e("mfit", "export fail", e);
                    ui.post(new Runnable() {
                        public void run() {
                            barState.setExportEnabled(true);
                            barState.setExportText("导出这一场");
                            toast("导出失败：" + Say.human(e, "文件没写出来，检查存储空间"));
                        }
                    });
                }
            }
        }).start();
    }

    private String save(byte[] data, String name) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("无法写入 Download");
            OutputStream os = ctx.getContentResolver().openOutputStream(uri);
            os.write(data);
            os.close();
            return "Download/" + name;
        }
        File dir = ctx.getExternalFilesDir(null);
        File f = new File(dir, name);
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(data);
        fo.close();
        return f.getAbsolutePath();
    }

    // ---------- 汇总卡片 ----------
    private View sectionTitle(String name, String unit) {
        return DetailCompose.sectionView(this, name, unit);
    }

    private View note() {
        boolean local = r.recPath != null && r.recPath.length() > 0;
        return DetailCompose.noteView(this, "除功率外，汇总数值来自小米运动健康的官方字段，未做任何推算；"
                + (local ? "曲线与地图由本机逐点文件直接解码。" : "曲线与地图由云端逐点文件直接解码。"));
    }

    private View kpiGrid() {
        List<String[]> kv = new ArrayList<String[]>();
        kv.add(new String[]{"距离", String.format("%.2f", r.dist / 1000.0), "km", "0"});
        kv.add(new String[]{"计时", MainActivity.durText(r.timer), "", "0"});
        if (r.isRide()) {
            kv.add(new String[]{"平均速度", r.timer > 0 ? String.format("%.1f", MainActivity.kmh(r)) : "—", "km/h", "0"});
            kv.add(new String[]{"最高速度", String.format("%.1f", r.rep.optDouble("max_speed", 0)), "km/h", "1"});
            kv.add(new String[]{"平均心率", r.avgHr > 0 ? String.valueOf((int) r.avgHr) : "—", "bpm", "1"});
            kv.add(new String[]{"最大心率", r.maxHr > 0 ? String.valueOf((int) r.maxHr) : "—", "bpm", "1"});
            kv.add(new String[]{"累计上升", String.format("%.1f", r.ascent), "m", "2"});
            kv.add(new String[]{"累计下降", String.format("%.1f", r.descent), "m", "2"});
            kv.add(new String[]{"最高海拔", String.format("%.0f", r.maxAlt), "m", "2"});
        } else {
            kv.add(new String[]{"平均配速", r.dist > 1000 ? MainActivity.paceText(r.timer / (r.dist / 1000.0)) : "—", "", "0"});
            // 一行三列，竖着看每列同类：心率 / 步频 / 爬升
            kv.add(new String[]{"平均心率", r.avgHr > 0 ? String.valueOf((int) r.avgHr) : "—", "bpm", "1"});
            kv.add(new String[]{"平均步频", r.avgCad > 0 ? String.valueOf((int) r.avgCad) : "—", "步/分", "1"});
            kv.add(new String[]{"累计上升", String.format("%.1f", r.ascent), "m", "1"});
            kv.add(new String[]{"最大心率", r.maxHr > 0 ? String.valueOf((int) r.maxHr) : "—", "bpm", "1"});
            kv.add(new String[]{"最大步频", r.maxCad > 0 ? String.valueOf((int) r.maxCad) : "—", "步/分", "1"});
            kv.add(new String[]{"累计下降", String.format("%.1f", r.descent), "m", "1"});
        }
        if (pwAvg > 0) {
            kv.add(new String[]{"平均功率", String.valueOf((int) Math.round(pwAvg)), "W", "3"});
            kv.add(new String[]{"最大功率", String.valueOf((int) Math.round(pwMax)), "W", "3"});
            // 功率体重比 = 平均功率 / 体重（W/kg），不是体重本身
            if (kgUsed > 0 && (r.isRun() || r.isWalk()))
                kv.add(new String[]{"功率体重", String.format(java.util.Locale.US, "%.1f", pwAvg / kgUsed), "W/kg", "3"});
            else if (r.isRide())
                kv.add(new String[]{"平均踏频", r.avgCad > 0 ? String.valueOf((int) r.avgCad) : "—", "rpm", "3"});
            else
                kv.add(new String[]{"平均海拔", String.format("%.0f", r.avgAlt), "m", "3"});
        }
        kv.add(new String[]{"步数", String.valueOf(r.steps), "", "4"});
        kv.add(new String[]{"活动卡路里", String.valueOf(r.cal), "kcal", "4"});
        kv.add(new String[]{"总卡路里", String.valueOf((int) r.rep.optDouble("total_cal", 0)), "kcal", "4"});
        return gridOf(kv);
    }

    private View dynamicGrid() {
        // 三列整行排布：第一行均值，第二行极值，保证每行都是 3 格、右侧不留空格
        List<String[]> da = new ArrayList<String[]>();   // 第一行：均值
        List<String[]> db = new ArrayList<String[]>();   // 第二行：极值 / 比例
        if (r.stride > 0) da.add(new String[]{"平均步幅", String.format("%.0f", r.stride), "cm"});
        if (r.ct > 0) da.add(new String[]{"平均触地", String.format("%.0f", r.ct), "ms"});
        if (r.vamp > 0) da.add(new String[]{"垂直振幅", String.format("%.1f", r.vamp), "cm"});
        double minCt = r.rep.optDouble("min_touchdown_duration", 0);
        double maxCt = r.rep.optDouble("max_contact_time", 0);
        if (minCt > 0 && maxCt > 0)
            db.add(new String[]{"触地浮动", String.format("%.0f", maxCt - minCt), "ms"});
        double maxVa = r.rep.optDouble("max_vertical_amplitude", 0);
        if (r.vsr > 0) db.add(new String[]{"垂直步幅比", String.format("%.1f", r.vsr), "%"});
        if (maxVa > 0) db.add(new String[]{"最大振幅", String.format("%.1f", maxVa), "cm"});
        double minVa = r.rep.optDouble("min_vertical_amplitude", 0);
        if (minVa > 0) db.add(new String[]{"最小振幅", String.format("%.1f", minVa), "cm"});
        double maxVsr = r.rep.optDouble("max_vertical_stride_ratio", 0);
        if (maxVsr > 0) db.add(new String[]{"最大步幅比", String.format("%.1f", maxVsr), "%"});

        List<String[]> kv = new ArrayList<String[]>();
        for (String[] v : da) kv.add(new String[]{v[0], v[1], v[2], "0"});
        // 第二行只取前 3 格，保证正好填满一行、最右不留空格
        for (int i = 0; i < db.size() && i < 3; i++) {
            String[] v = db.get(i);
            kv.add(new String[]{v[0], v[1], v[2], "1"});
        }
        return gridOf(kv);
    }

    private View gridOf(List<String[]> kv) {
        List<DetailMetric> metrics = new ArrayList<DetailMetric>();
        for (String[] v : kv) {
            metrics.add(new DetailMetric(v[0], v[1], v[2], Integer.parseInt(v[3])));
        }
        return DetailCompose.metricGrid(this, metrics);
    }
}
