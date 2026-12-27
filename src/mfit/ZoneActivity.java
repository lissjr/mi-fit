package com.hanxing.mifit;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.compose.ui.platform.ComposeView;

import java.util.List;

/**
 * 丹尼尔斯 E/M/T/I/R 训练区间设置页。
 * UI 全部在 {@link ZoneCompose}（Compose + KyantCard 玻璃材质），本类只负责
 * 数据加载、校验、重算与落盘；存储口径仍是 mfit.xml 的
 * hrManualCsv / paceManualCsv 与 hrMaxManual/hrRhrManual，
 * 导出 FIT 时由 Fit 写 user_profile、hr_zone、speed_zone。
 */
public class ZoneActivity extends ComponentActivity {

    private ZoneFormState form;

    private int vdot;
    private int histMax, histRhr;
    private boolean basisLoaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        form = new ZoneFormState();
        ComposeView cv = ZoneCompose.zoneView(this, form, new ZoneEditActions() {
            @Override public void back() { finish(); }
            @Override public void save() { ZoneActivity.this.save(); }
            @Override public void recompute() { applyRecommendation(true); }
            @Override public void resetHistory() {
                form.setMax("");
                form.setRhr("");
                applyRecommendation(true);
            }
        });
        cv.setBackground(Ui.backdrop(this));
        cv.setFitsSystemWindows(true);
        setContentView(cv);

        fillSaved();
        loadBasis();
    }

    // ---------------- 数据填充 ----------------

    private void fillSaved() {
        int[] pace = HrZones.pace(this);
        if (pace != null) {
            for (int i = 0; i < 5; i++) form.getPace().set(i, HrZones.fmtPace(pace[i]));
        }
        int[] hr = HrZones.manual(this);
        if (hr != null) {
            for (int i = 0; i < 5; i++) form.getHr().set(i, String.valueOf(hr[i]));
        }
        // 仅回显用户手动覆盖；自动值通过 hint 展示，避免被误固化
        int mm = HrZones.manualMax(this);
        int rr = HrZones.manualRhr(this);
        if (mm > 0) form.setMax(String.valueOf(mm));
        if (rr > 0) form.setRhr(String.valueOf(rr));
    }

    private void loadBasis() {
        new Thread(new Runnable() {
            public void run() {
                int v = 0, mx = 0, rh = 0;
                try {
                    List<Run> runs = Cache.readRuns(ZoneActivity.this);
                    Health h = Cache.readHealth(ZoneActivity.this);
                    FitCalc f = FitCalc.compute(runs, h);
                    if (f != null) {
                        v = f.vdot;
                        mx = f.hrMaxUsed;
                        rh = f.rhrUsed;
                    }
                    if (mx > 0 || rh > 0) HrZones.cacheBasis(ZoneActivity.this, mx, rh);
                } catch (Throwable t) {
                    Lg.w("mfit", "zones basis fail: " + t);
                }
                final int fv = v, fm = mx, fr = rh;
                runOnUiThread(new Runnable() {
                    public void run() {
                        basisLoaded = true;
                        vdot = fv;
                        histMax = fm;
                        histRhr = fr;

                        form.setHistMax(fm);
                        form.setHistRhr(fr);

                        if (fv >= 25) {
                            form.setStatus("基于本机近期跑步 VDOT " + fv
                                    + " 给出配速推荐；最大/静息心率可在下方手动修改，"
                                    + "留空则跟随本机历史。");
                        } else {
                            form.setStatus("有效跑步样本不足，暂无法计算丹尼尔斯配速，"
                                    + "可手动填写；心率使用通用参考值。");
                        }

                        if (fm > 0 || fr > 0) {
                            form.setBasisHint("本机历史识别：最大心率 "
                                    + (fm > 0 ? fm : "—") + " · 静息 "
                                    + (fr > 0 ? fr : "—")
                                    + "。手动填写后以填写值为准，清空即恢复自动。");
                        } else {
                            form.setBasisHint("暂无足够心率历史，可直接填写最大/静息；"
                                    + "不填则使用通用参考 190 / 55。");
                        }

                        // 没有已保存区间时，首次自动填入推荐，避免空表单
                        if (HrZones.pace(ZoneActivity.this) == null
                                && HrZones.manual(ZoneActivity.this) == null) {
                            applyRecommendation(false);
                        }
                    }
                });
            }
        }).start();
    }

    /** 读取基础心率输入：0=留空（跟随自动），-1=非法，其余为有效值。 */
    private static int readBasis(String s, int lo, int hi) {
        if (s == null) return 0;
        s = s.trim();
        if (s.isEmpty()) return 0;
        try {
            int v = (int) Math.round(Double.parseDouble(s));
            if (v < lo || v > hi) return -1;
            return v;
        } catch (Exception ex) {
            return -1;
        }
    }

    /** 用 VDOT / 当前最大静息重新计算并覆盖五档。 */
    private void applyRecommendation(boolean manualClick) {
        int mxIn = readBasis(form.getMax(), 120, 230);
        int rhIn = readBasis(form.getRhr(), 35, 100);
        if (mxIn < 0) {
            Toast.makeText(this, "最大心率需在 120~230 之间", Toast.LENGTH_SHORT).show();
            return;
        }
        if (rhIn < 0) {
            Toast.makeText(this, "静息心率需在 35~100 之间", Toast.LENGTH_SHORT).show();
            return;
        }
        if (mxIn > 0 && rhIn > 0 && rhIn > mxIn - 40) {
            Toast.makeText(this, "静息心率应明显低于最大心率", Toast.LENGTH_SHORT).show();
            return;
        }

        int usedMax = mxIn > 0 ? mxIn
                : (histMax > 0 ? histMax : HrZones.effectiveMax(this));
        int usedRhr = rhIn > 0 ? rhIn
                : (histRhr > 0 ? histRhr : HrZones.effectiveRhr(this));

        int[] pace = Daniels.paces(vdot);
        int[] hr = HrZones.karvonen(usedMax, usedRhr);

        if (pace != null) {
            for (int i = 0; i < 5; i++) form.getPace().set(i, HrZones.fmtPace(pace[i]));
        } else if (manualClick) {
            Toast.makeText(this, "跑步样本不足，无法计算丹尼尔斯配速，可只填心率",
                    Toast.LENGTH_SHORT).show();
        }
        for (int i = 0; i < 5; i++) form.getHr().set(i, String.valueOf(hr[i]));

        if (manualClick) {
            String src = (mxIn > 0 || rhIn > 0) ? "当前填写值" : "本机历史";
            Toast.makeText(this, "已按" + src + "重算，保存后生效", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 保存 ----------------

    private void save() {
        int mx = readBasis(form.getMax(), 120, 230);
        int rh = readBasis(form.getRhr(), 35, 100);
        if (mx < 0) {
            Toast.makeText(this, "最大心率需在 120~230 之间，或留空跟随历史",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (rh < 0) {
            Toast.makeText(this, "静息心率需在 35~100 之间，或留空跟随历史",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (mx > 0 && rh > 0 && rh > mx - 40) {
            Toast.makeText(this, "静息心率应明显低于最大心率", Toast.LENGTH_SHORT).show();
            return;
        }

        String paceCsv = collectPace();
        if (paceCsv == INVALID) return;
        String hrCsv = collectHr();
        if (hrCsv == INVALID) return;

        if (paceCsv.length() == 0 && hrCsv.length() == 0) {
            Toast.makeText(this, "请至少填写心率或配速区间", Toast.LENGTH_SHORT).show();
            return;
        }

        SharedPreferences.Editor ed =
                getSharedPreferences("mfit", Context.MODE_PRIVATE).edit();
        if (paceCsv.length() == 0) ed.remove("paceManualCsv");
        else ed.putString("paceManualCsv", paceCsv);
        if (hrCsv.length() == 0) ed.remove("hrManualCsv");
        else ed.putString("hrManualCsv", hrCsv);
        HrZones.putBasis(ed, mx, rh);
        ed.putString("zoneScheme", "daniels");
        if (vdot >= 25) ed.putInt("zoneVdot", vdot);
        ed.putLong("zoneTs", System.currentTimeMillis());
        ed.apply();
        if (basisLoaded && (histMax > 0 || histRhr > 0)) {
            HrZones.cacheBasis(this, histMax, histRhr);
        }

        setResult(RESULT_OK);
        Toast.makeText(this, "区间已保存，新导出/上传的 FIT 会带上", Toast.LENGTH_SHORT).show();
        finish();
    }

    private static final String INVALID = "\u0000invalid";

    /** 全空返回 ""；部分/非法返回 INVALID；合法返回秒 csv。 */
    private String collectPace() {
        boolean any = false, all = true;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            String s = form.getPace().get(i);
            s = s == null ? "" : s.trim();
            if (s.isEmpty()) { all = false; continue; }
            any = true;
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        if (!any) return "";
        if (!all) {
            Toast.makeText(this, "配速需 5 档全部填写，或全部留空", Toast.LENGTH_SHORT).show();
            return INVALID;
        }
        int[] z = HrZones.parsePaceInput(sb.toString());
        if (z == null) {
            Toast.makeText(this, "配速要从慢到快，格式如 6:30,6:00,5:30,5:00,4:40",
                    Toast.LENGTH_SHORT).show();
            return INVALID;
        }
        return HrZones.paceCsv(z);
    }

    private String collectHr() {
        boolean any = false, all = true;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            String s = form.getHr().get(i);
            s = s == null ? "" : s.trim();
            if (s.isEmpty()) { all = false; continue; }
            any = true;
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        if (!any) return "";
        if (!all) {
            Toast.makeText(this, "心率需 5 档全部填写，或全部留空", Toast.LENGTH_SHORT).show();
            return INVALID;
        }
        int[] z = HrZones.parse(sb.toString());
        if (z == null) {
            Toast.makeText(this, "心率需 5 个递增数字（40~230）", Toast.LENGTH_SHORT).show();
            return INVALID;
        }
        return HrZones.csv(z);
    }
}
