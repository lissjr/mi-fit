package com.hanxing.mifit;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 主界面：与网页版一致的两列卡片列表 */
public class MainActivity extends ComponentActivity {
    private final List<Run> all = new ArrayList<Run>();
    private final List<Run> shown = new ArrayList<Run>();
    private final Set<Long> sel = new HashSet<Long>();
    private String filter = "running";
    private int page = 30;
    private boolean selAllOn = false;

    private OverviewHeaderState sub;
    private TextView moreBtn, gEntBtn;
    private volatile String btName = null;
    private LinearLayout grid;
    private ListHeaderState listHeaderState;
    private ScrollView scroll;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 三页结构
    private FrameLayout content;
    private LinearLayout sportWrap, summaryBody;
    private FrameLayout listPage, floatWrap;
    private SelectionBarState floatState;
    private FrameLayout tabWrap;
    private ScrollView summaryScroll;
    private HealthPage healthPage;
    private MePage mePage;
    private String tab = "sport";
    private boolean tabAnimReady = false;
    private final TextView[] tabLabel = new TextView[3];
    private final TabIconView[] tabIcon = new TabIconView[3];
    private final LinearLayout[] tabItem = new LinearLayout[3];
    private ComposeNavState navState;
    private Health health;
    private boolean warnedExpired;
    private long lastSync = 0;
    private boolean loading = false;
    private boolean forceFull = false;
    private boolean forceRevision = false;
    private boolean recentRevisionChecked = false;
    private RootShell rootShell;      // 最近一次起的 root shell，诊断用
    private String rootWhy;           // 读不到时的原因（给用户看的一句话）
    private volatile boolean garmBusy = false;
    private final Handler auto = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        navState = new ComposeNavState();
        navState.setSelectListener(new NavSelectListener() {
            @Override public void onSelect(String key) { switchTab(key); }
        });
        Garm.migrate(this);          // 旧版明文令牌 → Keystore 密文
        if (android.os.Build.VERSION.SDK_INT >= 31
                && checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 7);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackground(Ui.backdrop(this));

        // ---- 一级顶栏（运动概览）----
        LinearLayout sumHead = new LinearLayout(this);
        sumHead.setOrientation(LinearLayout.VERTICAL);
        sub = new OverviewHeaderState("运动", "读取中…");
        sumHead.addView(SportCompose.overviewHeaderView(this, sub),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 二级顶栏（全部记录）----
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        listHeaderState = new ListHeaderState("全部记录", filter,
                new java.util.ArrayList<FilterTab>());
        head.addView(SportCompose.listHeaderView(this, listHeaderState, new ListHeaderActions() {
            @Override public void back() { closeList(); }

            @Override public void select(String key) {
                filter = key;
                page = 30;
                renderTabs();
                renderGrid();
            }
        }));

        // ---- 一级：最新记录 + 统计 + 训练状态 ----
        LinearLayout sumWrap = new LinearLayout(this);
        sumWrap.setOrientation(LinearLayout.VERTICAL);
        sumWrap.addView(sumHead);
        summaryScroll = new ScrollView(this);
        summaryBody = new LinearLayout(this);
        summaryBody.setOrientation(LinearLayout.VERTICAL);
        summaryBody.setPadding(dp(11), dp(6), dp(11), dp(92));
        summaryScroll.addView(summaryBody);
        sumWrap.addView(summaryScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        sportWrap = sumWrap;

        // ---- 二级：全部记录列表 ----
        scroll = new ScrollView(this);
        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(11), dp(7), dp(11), dp(76));       // 只留到操作条上方，其余让内容露到底栏玻璃下面
        scroll.addView(grid);
        scroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                LiquidGlass.freeze(0);        // 滚动时也照常抓背景，玻璃内容跟着动
                if (sy > oy) {                // 往下滑到快见底，接着加载
                    View ch = scroll.getChildAt(0);
                    if (ch != null && ch.getBottom() - (scroll.getHeight() + sy) < dp(200)) {
                        loadMoreIfNeeded();
                    }
                }
            }
        });

        // ---- 选中后悬浮的竖向图标操作条：Compose 玻璃组件，业务回调仍走 Java ----
        floatState = new SelectionBarState();
        SelectionBarActions floatActions = new SelectionBarActions() {
            @Override public void onSelectAll() {
                boolean allOn = selAllOn && !sel.isEmpty();
                sel.clear();
                selAllOn = !allOn;
                if (selAllOn) for (Run r : shown) sel.add(r.start);
                renderGrid();
            }

            @Override public void onUpload() {
                if (Garm.hasToken(MainActivity.this) || Garm.canAutoLogin(MainActivity.this)) {
                    batchUpload();
                } else {
                    GarmUi.menu(MainActivity.this, new Runnable() {
                        public void run() { refreshGarmin(); }
                    });
                }
            }

            @Override public void onExport() {
                batchExport();
            }
        };

        floatWrap = new FrameLayout(this);
        floatWrap.setPadding(dp(12), dp(12), dp(12), dp(12));
        floatWrap.addView(SelectionBarCompose.createView(this, floatState, floatActions),
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        floatWrap.setClipChildren(false);
        floatWrap.setVisibility(View.GONE);
        FrameLayout.LayoutParams fwlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fwlp.gravity = Gravity.RIGHT | Gravity.BOTTOM;
        fwlp.setMargins(0, 0, dp(10), dp(18));
        floatWrap.setLayoutParams(fwlp);

        listPage = new FrameLayout(this);
        listPage.setBackground(Ui.backdrop(this));
        listPage.setVisibility(View.GONE);
        LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.addView(head);
        listCol.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        listPage.addView(listCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        listPage.addView(floatWrap);

        // ---- 三页容器 ----
        content = new PullRoot(this);
        content.addView(sportWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        healthPage = new HealthPage(this);
        healthPage.setVisibility(View.GONE);
        content.addView(healthPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mePage = new MePage(this, new Runnable() {
            public void run() { load(); }
        });
        mePage.setVisibility(View.GONE);
        content.addView(mePage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(listPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ((PullRoot) content).setAction("正在同步最新数据…", new Runnable() {
            public void run() {
                forceRevision = true;
                load();
            }
        });
        ((PullRoot) content).lift();
        // 底栏是浮在内容上的，内容铺满整屏，滚到底时进到玻璃后面
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.BOTTOM;
        tlp.setMargins(0, 0, 0, dp(18));
        root.addView(buildTabs(), tlp);

        GlassNav.install(this, root, navState);
        Edge.setup(this, root, sumHead, tabWrap, head);
        Edge.applyColumnWidth(this, content, tabWrap);

        load();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Edge.applyColumnWidth(this, content, tabWrap);
        if (content != null) content.requestApplyInsets();
    }

    /** 全量同步：忽略缓存，重读整库 + 重扫轨迹 */
    public void syncFull() {
        forceFull = true;
        Cache.clear(this);
        all.clear();
        health = null;
        sub.setText("全量同步中…");
        Toast.makeText(this, "正在全量同步，场次多时要一会儿", Toast.LENGTH_SHORT).show();
        load();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    // ---------------- 三页切换 ----------------
    private View buildTabs() {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(12), dp(6), dp(12), dp(8));
        wrap.setClipChildren(false);
        tabWrap = wrap;

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));

        LiquidGlass barGlass = new LiquidGlass(this);       // 真·液态玻璃胶囊
        barGlass.setRadiusDp(32);
        barGlass.setBlurDp(14);
        barGlass.setElevation(0);
        barGlass.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] names = {"健康", "运动", "我的"};
        String[] keys = {"health", "sport", "me"};
        for (int i = 0; i < names.length; i++) {
            final String k = keys[i];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, dp(7), 0, dp(6));
            item.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            // 图标在文字上方，选中态变橙
            TabIconView icon = new TabIconView(this, i);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(19), dp(19));
            ilp.bottomMargin = dp(3);
            item.addView(icon, ilp);

            TextView label = Ui.tv(this, names[i], 13, Ui.SUB, true);
            label.setGravity(Gravity.CENTER);
            item.addView(label);
            item.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { switchTab(k); }
            });
            bar.addView(item);
            tabItem[i] = item;
            tabIcon[i] = icon;
            tabLabel[i] = label;
        }
        wrap.addView(barGlass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // 真实底栏已交给 Compose + AndroidLiquidGlass；旧 View 仅保留为 insets/宽度锚点。
        barGlass.setVisibility(View.GONE);

        // 让健康/我的两页内容避开状态栏（它们的顶部没有玻璃顶栏）
        content.post(new Runnable() {
            public void run() {
                int top = 0;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.view.WindowInsets wi = content.getRootWindowInsets();
                    if (wi != null) top = wi.getInsets(android.view.WindowInsets.Type.statusBars()).top;
                } else {
                    int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
                    if (id > 0) top = getResources().getDimensionPixelSize(id);
                }
                healthPage.setPadding(0, top, 0, 0);
                mePage.setPadding(0, top, 0, 0);
                mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                tabAnimReady = true;
            }
        });
        switchTab("sport");
        return wrap;
    }

    private void switchTab(String k) {
        if (!"sport".equals(k) && listPage != null
                && listPage.getVisibility() == View.VISIBLE) closeList();   // 离开运动页就收起列表
        tab = k;
        sportWrap.setVisibility("sport".equals(k) ? View.VISIBLE : View.GONE);
        updateFloat();
        healthPage.setVisibility("health".equals(k) ? View.VISIBLE : View.GONE);
        mePage.setVisibility("me".equals(k) ? View.VISIBLE : View.GONE);
        PullRoot pr = (PullRoot) content;
        boolean listShown = listPage != null && listPage.getVisibility() == View.VISIBLE;
        pr.setPage("sport".equals(k) ? (listShown ? scroll : summaryScroll)
                : ("health".equals(k) ? healthPage : mePage));
        View enter;
        if ("sport".equals(k)) enter = listShown ? listPage : sportWrap;
        else if ("health".equals(k)) enter = healthPage;
        else enter = mePage;
        if (tabAnimReady) playPageEnter(enter);
        String[] keys = {"health", "sport", "me"};
        for (int i = 0; i < keys.length; i++) {
            boolean on = keys[i].equals(k);
            tabLabel[i].setTextColor(on ? Ui.ORANGE : Ui.SUB);
            tabLabel[i].setTypeface(Font.heavy(this));
            if (tabIcon[i] != null) tabIcon[i].setActive(on);
            if (tabItem[i] != null) {
                tabItem[i].setBackground(on ? Ui.round(this, 0x2EFF7A2F, 0x5CFFFFFF, 22) : null);
                if (on && tabAnimReady) {
                    final View item = tabItem[i];
                    item.animate().cancel();
                    item.setScaleX(0.9f);
                    item.setScaleY(0.9f);
                    item.animate().scaleX(1f).scaleY(1f)
                            .setDuration(300)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(0.55f))
                            .start();
                }
            }
        }
        if (navState != null) {
            navState.setSelected(k);
            navState.setVisible(!listShown);
        }
        if ("me".equals(k)) {
            mePage.refreshAccount();
            mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
        }
    }

    private void playPageEnter(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setAlpha(0f);
        v.setTranslationY(dp(10));
        v.animate().alpha(1f).translationY(0f)
                .setDuration(270)
                .setInterpolator(new android.view.animation.PathInterpolator(0.22f, 0.61f, 0.36f, 1f))
                .start();
    }

    private String syncLabel() {
        if (all.isEmpty()) return "—";
        return timeText(all.get(0).end > 0 ? all.get(0).end : all.get(0).start);
    }

    /** 开关打开时，把比上次同步更新的一次称重推给佳明（后台线程调用） */
    private void autoSyncWeight(Health h) {
        try {
            if (h == null || !h.hasWeight || h.kg <= 0 || h.weightTs <= 0) return;
            if (!getSharedPreferences("mfit", MODE_PRIVATE).getBoolean("autoWeight", false)) return;
            if (!Garm.hasToken(this) && !Garm.canAutoLogin(this)) return;
            if (!Garm.tokenValid(this) && !Garm.canAutoLogin(this)) {
                if (!warnedExpired) {
                    warnedExpired = true;
                    ui.post(new Runnable() {
                        public void run() {
                            Toast.makeText(MainActivity.this,
                                    "佳明登录已过期，体重没能自动同步 —— 去「我的 → 账号管理」重新登录一次",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
                return;
            }
            long done0 = getSharedPreferences("mfit", MODE_PRIVATE).getLong("weightSyncedTs", 0);
            if (h.weightTs <= done0) return;
            Garm.Result r = Garm.pushWeight(this, h.weightTs, h.kg,
                    h.bodyFat, h.muscle, h.bmr, h.bmiVal);
            Lg.i("mfit", "autoWeight kg=" + h.kg + " bmi=" + h.bmiVal
                    + " code=" + r.code);
            if (r.ok) {
                getSharedPreferences("mfit", MODE_PRIVATE).edit()
                        .putLong("weightSyncedTs", h.weightTs).apply();
            }
        } catch (Exception e) {
            Lg.w("mfit", "autoWeight fail " + e.getMessage());
        }
    }

    /** 打开开关时立刻推一次当前最新称重 */
    void syncWeightNow() {
        final Health h = health;
        if (h == null || !h.hasWeight) {
            Toast.makeText(this, "还没读到体重数据", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Garm.hasToken(this) && !Garm.canAutoLogin(this)) {
            Toast.makeText(this, "先登录佳明账号", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Garm.tokenValid(this) && !Garm.canAutoLogin(this)) {
            Toast.makeText(this, "佳明登录已过期，点「账号管理」重新登录后再试", Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                String tmp;
                boolean ok = false;
                String back = "";
                try {
                    Garm.Result r = Garm.pushWeight(MainActivity.this, h.weightTs, h.kg,
                            h.bodyFat, h.muscle, h.bmr, h.bmiVal);
                    ok = r.ok;
                    if (ok) {
                        getSharedPreferences("mfit", MODE_PRIVATE).edit()
                                .putLong("weightSyncedTs", h.weightTs).apply();
                        back = Garm.latestWeight(MainActivity.this);
                    }
                    tmp = ok ? ("已同步 " + String.format(java.util.Locale.US, "%.1f", h.kg) + " kg"
                            + (back.length() > 0 ? " · 佳明最新 " + back : ""))
                            : (r.code == 401
                                ? "佳明登录已失效，去「我的 → 账号管理」重新登录一次"
                                : ("同步失败 " + r.code));
                } catch (Exception e) {
                    Lg.i("mfit", "garm weight sync fail " + e);
                    tmp = "同步失败：" + Say.human(e, "佳明那边没接住，等会儿再试");
                }
                final String msg = tmp;
                final boolean fok = ok;
                ui.post(new Runnable() {
                    public void run() {
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                        if (fok) mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                    }
                });
            }
        }).start();
    }

    private void refreshGarmin() {
        boolean on = Garm.hasToken(this);
        if (gEntBtn != null) {
            gEntBtn.setTextColor(on ? Color.WHITE : Ui.ORANGE);
            gEntBtn.setBackground(Ui.glassCircle(this, on));
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------------- 小米登录 ----------------
    /** 自动拉数据时只主动弹一次登录页，免得自动同步反复盖页面 */
    private boolean loginAsked = false;

    private void showLoginAuto(final String note) {
        if (loginAsked) return;
        loginAsked = true;
        showLogin(note);
    }

    private void showLogin(final String note) {
        showLogin(note, false);
    }

    private void showLogin(final String note, final boolean freshAccount) {
        startWebLogin(freshAccount, note);
    }

    /** 我的页里「重新授权 / 切换账号」用：不能复用旧网页 SSO Cookie */
    public void relogin() { showLogin(null, true); }

    /** 直接打开账号密码输入页；扫码入口在登录页内 */
    private void startWebLogin(boolean freshAccount, String hint) {
        android.content.Intent it = new android.content.Intent(this, LoginActivity.class);
        it.putExtra(LoginActivity.EXTRA_FRESH_LOGIN, freshAccount);
        if (hint != null && hint.trim().length() > 0) {
            it.putExtra(LoginActivity.EXTRA_LOGIN_HINT, hint);
        }
        startActivityForResult(it, REQ_LOGIN);
    }

    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LOGIN && res == RESULT_OK) {
            toast("登录成功");
            loading = false;
            load();
        } else if (req == REQ_ZONES && res == RESULT_OK) {
            renderSummary();
        }
    }

    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == 7) recreate();
    }

    private static final int REQ_LOGIN = 100;
    private static final int REQ_ZONES = 101;

    private java.util.List<Run> picked() {
        java.util.List<Run> out = new ArrayList<Run>();
        for (Run r : all) if (sel.contains(r.start)) out.add(r);
        return out;
    }

    private void batchExport() {
        final java.util.List<Run> list = picked();
        if (list.isEmpty()) { toast("先在卡片右上角勾选要导出的场次"); return; }
        toast("开始导出 " + list.size() + " 场…");
        new Thread(new Runnable() {
            public void run() {
                RootShell sh = new RootShell();
                int ok = 0, bad = 0, bare = 0;
                try { sh.start(MainActivity.this); } catch (Exception ignored) { }
                Weight wt = Weight.cached(MainActivity.this, sh);
                final int[] hrz = HrZones.bounds(MainActivity.this);
                final int[] paceZ = HrZones.pace(MainActivity.this);
                for (Run r : list) {
                    try {
                        Track t = Tracks.load(MainActivity.this, sh, r);
                        if (t == null) bare++;
                        double[] ki = wt.at(r.start);
                        byte[] fit = Fit.build(r, t, ki != null ? ki[0] : 0, hrz, paceZ,
                                HrZones.fitMaxHr(MainActivity.this, hrz),
                                HrZones.effectiveRhr(MainActivity.this));
                        FitStore.save(MainActivity.this, fit, Fit.fileName(r));
                        ok++;
                    } catch (Exception e) {
                        bad++;
                    }
                }
                final int fok = ok, fbad = bad, fbare = bare;
                runOnUiThread(new Runnable() {
                    public void run() {
                        toast("导出完成：成功 " + fok + " 场"
                                + (fbare > 0 ? "，" + fbare + " 场无逐点（仅汇总，无地图/计圈）" : "")
                                + (fbad > 0 ? "，失败 " + fbad + " 场" : "")
                                + "，文件在 Download/");
                    }
                });
            }
        }).start();
    }

    private void batchUpload() {
        final java.util.List<Run> list = picked();
        if (list.isEmpty()) { toast("先勾选要上传的场次"); return; }
        if (!Garm.hasToken(this) && !Garm.canAutoLogin(this)) { toast("先在任意一场的详情页点「登录佳明」，登录后即可批量上传"); return; }
        toast("开始上传 " + list.size() + " 场…");
        Lg.i("mfit", "batch upload start n=" + list.size());
        new Thread(new Runnable() {
            public void run() {
                RootShell sh = new RootShell();
                int ok = 0, bad = 0, dup = 0, bare = 0;
                try { sh.start(MainActivity.this); } catch (Exception ignored) { }
                Weight wt = Weight.cached(MainActivity.this, sh);
                final int[] hrz = HrZones.bounds(MainActivity.this);
                final int[] paceZ = HrZones.pace(MainActivity.this);
                for (Run r : list) {
                    try {
                        Track t = Tracks.load(MainActivity.this, sh, r);
                        if (t == null) bare++;
                        double[] ki = wt.at(r.start);
                        byte[] fit = Fit.build(r, t, ki != null ? ki[0] : 0, hrz, paceZ,
                                HrZones.fitMaxHr(MainActivity.this, hrz),
                                HrZones.effectiveRhr(MainActivity.this));
                        Garm.Result res = Garm.upload(MainActivity.this, fit, Garm.uploadName(r));
                        Lg.i("mfit", "batch item " + r.start + " code=" + res.code
                                + " ok=" + res.ok + " dup=" + res.duplicate
                                + " track=" + (t != null));
                        if (res.ok) { ok++; if (res.duplicate) dup++; } else bad++;
                    } catch (Exception e) {
                        bad++;
                    }
                }
                final int fok = ok, fbad = bad, fdup = dup, fbare = bare;
                runOnUiThread(new Runnable() {
                    public void run() {
                        toast("上传完成：成功 " + fok + " 场"
                                + (fdup > 0 ? "（其中 " + fdup + " 场早就传过）" : "")
                                + (fbare > 0 ? "，" + fbare + " 场无逐点（佳明无地图/计圈）" : "")
                                + (fbad > 0 ? "，失败 " + fbad + " 场" : ""));
                    }
                });
            }
        }).start();
    }

    /** 有新运动记录时自动传到佳明：只传跑步/骑行/步行，只传上次同步之后的新记录 */
    void autoUploadGarmin(final List<Run> list) {
        if (!getSharedPreferences("mfit", MODE_PRIVATE).getBoolean("garmAuto", true)) return;
        if (!Garm.hasToken(this) && !Garm.canAutoLogin(this)) return;
        if (list == null || list.isEmpty()) return;
        final long lastSid = getSharedPreferences("mfit", MODE_PRIVATE).getLong("garmSid", 0);
        long newest = list.get(0).start;
        if (newest <= 0) return;
        if (lastSid == 0) {
            // 首次启用：以「次新」一场为基线，不把历史几百场一次推上去，
            // 同时留出最新一场，下次启动就会把它补传上去
            long base0 = list.size() >= 2 ? list.get(1).start : newest;
            getSharedPreferences("mfit", MODE_PRIVATE).edit()
                    .putLong("garmSid", base0).apply();
            Lg.i("mfit", "garmAuto baseline=" + base0 + " newest=" + newest);
            return;
        }
        if (newest <= lastSid || garmBusy) return;

        final List<Run> todo = new ArrayList<Run>();
        for (Run r : list) {
            if (r.start <= lastSid) break;                 // list 按时间倒序
            if (r.isRun() || r.isRide() || r.isWalk()) todo.add(r);
        }
        if (todo.isEmpty()) return;
        Collections.reverse(todo);                          // 从旧到新：中途失败不会漏掉更早的
        garmBusy = true;
        Lg.i("mfit", "garmAuto start n=" + todo.size());
        new Thread(new Runnable() {
            public void run() {
                int ok = 0, bad = 0;
                RootShell sh = new RootShell();
                boolean ready = false;
                try { ready = sh.start(MainActivity.this); } catch (Exception ignored) { }
                Weight wt = ready ? Weight.cached(MainActivity.this, sh) : null;
                final int[] hrz = HrZones.bounds(MainActivity.this);
                final int[] paceZ = HrZones.pace(MainActivity.this);
                long progressed = lastSid;
                for (Run r : todo) {
                    try {
                        Track t = Tracks.load(MainActivity.this, sh, r);
                        if (t == null && Tracks.pendingCloud(MainActivity.this, r)) {
                            // 云端逐点还没预取下来：先不传只有汇总的 FIT，佳明水位也不推进，
                            // 触发预取，等轨迹/计圈齐全后下一轮（下次同步或打开 App）补传。
                            Lg.i("mfit", "garmAuto wait track, hold watermark at " + r.start);
                            TrackPrefetch.start(MainActivity.this);
                            break;
                        }
                        double[] ki = wt != null ? wt.at(r.start) : null;
                        byte[] fit = Fit.build(r, t, ki != null ? ki[0] : 0, hrz, paceZ,
                                HrZones.fitMaxHr(MainActivity.this, hrz),
                                HrZones.effectiveRhr(MainActivity.this));
                        Garm.Result res = Garm.upload(MainActivity.this, fit, Garm.uploadName(r));
                        Lg.i("mfit", "garmAuto item " + r.start + " code=" + res.code
                                + " ok=" + res.ok + " dup=" + res.duplicate
                                + " track=" + (t != null));
                        if (res.ok) {
                            ok++;
                            progressed = Math.max(progressed, r.start);
                            getSharedPreferences("mfit", MODE_PRIVATE).edit()
                                    .putLong("garmSid", progressed)
                                    .putLong("garmTs", System.currentTimeMillis()).apply();
                        } else {
                            bad++;
                            if (res.code == 401) break;     // 登录失效就别硬刷
                        }
                    } catch (Exception e) {
                        bad++;
                        Lg.w("mfit", "garmAuto item fail " + e.getMessage());
                    }
                }
                try { sh.stop(); } catch (Exception ignored) { }
                garmBusy = false;
                final int fok = ok, fbad = bad;
                ui.post(new Runnable() {
                    public void run() {
                        if (fok > 0) toast("已自动上传 " + fok + " 场到佳明"
                                + (fbad > 0 ? "，" + fbad + " 场失败" : ""));
                        mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                    }
                });
            }
        }).start();
    }

    /** 打开开关时就地补传一次 */
    void autoUploadNow() {
        autoUploadGarmin(new ArrayList<Run>(all));
    }

    // ---------------- 数据 ----------------
    private void load() {
        if (loading) return;
        loading = true;
        new Thread(new Runnable() {
            public void run() {
                // 1) 本地缓存先垫上：解析放到后台，打开 App 不被它卡住首屏
                List<Run> seed = all;
                if (all.isEmpty()) {
                    final List<Run> cached = Cache.readRuns(MainActivity.this);
                    seed = cached;
                    if (!cached.isEmpty()) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (!all.isEmpty()) return;
                                all.addAll(cached);
                                sub.setText("本地缓存 " + all.size() + " 场 · 后台同步中…");
                                renderTabs();
                                if ("sport".equals(tab)) renderSummary();
                                if (listPage.getVisibility() == View.VISIBLE) renderGrid();
                            }
                        });
                    }
                }
                if (health == null) {
                    final Health ch = Cache.readHealth(MainActivity.this);
                    if (ch != null) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (health != null) return;
                                health = ch;
                                healthPage.render(health, "缓存数据，后台更新中");
                                if ("sport".equals(tab)) renderSummary();
                            }
                        });
                    }
                }
                // 数据接入模式：root 直连 / 云端接入 / 混合
                final int mode = Mode.get(MainActivity.this);
                RootShell rsh = new RootShell();
                boolean rootOk = false;
                try {
                    rootOk = rsh.start(MainActivity.this);
                    if (rootOk) rootOk = !Server.dbPrivate(rsh).isEmpty();   // 库路径现场找，找不到别硬读
                } catch (Throwable ignored) { }
                rootShell = rsh;
                rootWhy = rootOk ? null : Server.why(rsh);
                Lg.i("mfit", "mode=" + Mode.name(mode) + " shell=" + rsh.ready()
                        + " dbok=" + rootOk + " why=" + rootWhy + " db=" + Server.dbPrivate(rsh));
                if (mode == Mode.ROOT) {
                    if (!rootOk) { noRoot(); return; }
                    loadLocal(rsh, seed, false);
                    return;
                }
                if (mode == Mode.CLOUD) {
                    loadCloud(seed, false);
                    return;
                }
                if (mode == Mode.MIX) {
                    if (rootOk) { loadLocal(rsh, seed, true); return; }   // 本地为主，云端补历史
                    loadCloud(seed, false);
                    return;
                }
                if (rootOk) {
                    loadLocal(rsh, seed, false);
                    return;
                }
                loadCloud(seed, false);
            }
        }).start();
    }

    /** 选了 root 直连但这台机器读不到：没有 root 授权 / 库还不存在 */
    private void noRoot() {
        finishLoad();
        ui.post(new Runnable() {
            public void run() {
                ((PullRoot) content).stop();
                String why = rootWhy == null ? "读不到小米运动健康的数据" : rootWhy;
                sub.setText(why + "\n切到「云端接入」也能用，不需要 root");
                Toast.makeText(MainActivity.this, why, Toast.LENGTH_LONG).show();
                if (mePage != null) mePage.setSourceMode(Mode.ROOT, true);
            }
        });
    }

    /** 切模式：重读数据，不用重启 App */
    public void switchMode(int m) {
        if (Mode.get(this) == m) return;
        Mode.set(this, m);
        if (m == Mode.CLOUD) loginAsked = false; // 用户主动切到云端：该弹一次登录
        if (mePage != null) mePage.setSourceMode(m, true);
        // 本地缓存不动：云端读到的东西要留给下次打开用，切模式不能把它清掉
        all.clear();
        health = null;
        sub.setText("切到「" + Mode.name(m) + "」，正在重读…");
        if (loading) {
            // 正在读的时候切：这一轮读完后自动再按新模式读一遍
            reloadQueued = true;
        } else {
            load();
        }
    }

    private boolean reloadQueued;

    /** 一轮读取结束：如果这期间用户切了模式，立刻按新模式再读 */
    private void finishLoad() {
        loading = false;
        if (reloadQueued) {
            reloadQueued = false;
            load();
        }
    }

    /** 云端接入：登录态 + 云端数据，读到的都落盘缓存 */
    private void loadCloud(final List<Run> seedIn, final boolean mix) {
        final int mode = Mode.get(this);
        ui.post(new Runnable() {
            public void run() {
                if (mePage != null) mePage.setSourceMode(mix ? Mode.MIX : Mode.CLOUD, false);
            }
        });
        final Cloud cl = CloudStore.has(MainActivity.this)
                ? CloudStore.load(MainActivity.this) : null;
        if (cl == null) {
            finishLoad();
            ui.post(new Runnable() {
                public void run() {
                    ((PullRoot) content).stop();
                    sub.setText("云端接入：还没登录小米账号（到「我的」点登录）");
                    showLoginAuto(null);
                }
            });
            return;
        }
        // 15 分钟内读过的直接用手里的缓存，打开 App 不再等云端
        long fresh = System.currentTimeMillis() - Mode.lastCloud(MainActivity.this);
        boolean cached = !seedIn.isEmpty() && health != null;
        if (!forceFull && cached && fresh < 15L * 60L * 1000L) {
            finishLoad();
            ui.post(new Runnable() {
                public void run() {
                    ((PullRoot) content).stop();
                    sub.setText(all.size() + " 场 · " + String.format("%.2f", totalKm())
                            + " km · 数据到 " + dataClock(health != null ? health.lastTs
                                    : (all.isEmpty() ? 0 : all.get(0).end))
                            + " · 本地缓存");
                    mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                }
            });
            return;
        }
        long t0 = System.currentTimeMillis();
        try {
            final CloudDb cdb = new CloudDb(cl);
            final java.util.List<Run> list = new java.util.ArrayList<Run>();
            for (java.util.Map<String, Object> row : cdb.readTableObjects("sport_report")) {
                Run r = Run.from(row);
                if (r != null) list.add(r);
            }
            Collections.sort(list, new Comparator<Run>() {
                public int compare(Run a, Run c) { return Long.compare(c.start, a.start); }
            });
            long t1 = System.currentTimeMillis();
            final Health h = Health.load(cdb);
            long t2 = System.currentTimeMillis();
            health = h;
            Cache.writeRuns(MainActivity.this, list, t1 - t0);
            Cache.writeHealth(MainActivity.this, h);
            Mode.markCloud(MainActivity.this);
            autoSyncWeight(h);
            TrackPrefetch.start(MainActivity.this);
            Lg.i("mfit", "cloud runs=" + list.size() + " sleep=" + h.hasSleep
                    + " hr=" + h.hr.size() + " steps=" + h.steps + " err=" + h.err
                    + " | runs=" + (t1 - t0) + "ms health=" + (t2 - t1) + "ms");
            ui.post(new Runnable() {
                public void run() {
                    all.clear();
                    all.addAll(list);
                    sub.setText(all.size() + " 场 · " + String.format("%.2f", totalKm())
                            + " km · 数据到 " + dataClock(h.lastTs));
                    ((PullRoot) content).stop();
                    renderTabs();
                    renderGrid();
                    healthPage.render(h, "数据到 " + dataClock(h.lastTs));
                    mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                    if ("sport".equals(tab)) renderSummary();
                }
            });
            autoUploadGarmin(list);
        } catch (final Cloud.AuthException ae) {
            ui.post(new Runnable() {
                public void run() {
                    ((PullRoot) content).stop();
                    sub.setText("登录失效了");
                    showLoginAuto("登录已失效，重新登录就行");
                }
            });
        } catch (final Exception e) {
            Lg.i("mfit", "cloud fail " + e);
            ui.post(new Runnable() {
                public void run() {
                    ((PullRoot) content).stop();
                    sub.setText("读取失败：" + Say.human(e, "云端数据没读下来，等会儿再试"));
                }
            });
        } finally {
            finishLoad();
        }
    }

    private static String sportIdentity(Run r) {
        String sid = r.sid == null ? "" : r.sid;
        String key = r.key == null ? (r.category == null ? "" : r.category) : r.key;
        return sid + "|" + key + "|" + r.start;
    }

    private static boolean sameSport(Run a, Run b) {
        if (a == null || b == null || Math.abs(a.start - b.start) > 5) return false;

        boolean sidEq = a.sid != null && a.sid.length() > 0
                && b.sid != null && b.sid.length() > 0 && a.sid.equals(b.sid);
        boolean keyEq = a.key != null && a.key.length() > 0
                && b.key != null && b.key.length() > 0 && a.key.equals(b.key);
        if (sidEq || keyEq) return true;

        // 云端外层 sid/key 可能和本地库口径不同；开始时间一致时再用运动大类和时长兜底。
        if (!Run.sameFamily(a, b)) return false;
        if (a.timer > 0 && b.timer > 0) {
            int tol = Math.max(180, (int) (0.2 * Math.max(a.timer, b.timer)));
            if (Math.abs(a.timer - b.timer) > tol) return false;
        }
        return true;
    }

    /** 混合模式：同一场运动按更新时间/版本选源，云端补缺失场次，健康按指标时间合并 */
    private void mergeCloud(final List<Run> local) {
        try {
            if (!CloudStore.has(this)) {
                Lg.i("mfit", "merge skip: cloud not logged in");
                return;
            }
            Cloud cl = CloudStore.load(this);
            if (cl == null || cl.serviceToken == null || cl.serviceToken.length() == 0) {
                Lg.i("mfit", "merge skip: cloud token empty");
                return;
            }
            long cm0 = System.currentTimeMillis();
            CloudDb cdb = new CloudDb(cl);
            final java.util.List<Run> cloud = new java.util.ArrayList<Run>();
            for (java.util.Map<String, Object> row : cdb.readTableObjects("sport_report")) {
                Run r = Run.from(row);
                if (r != null) {
                    r.source = "cloud";
                    cloud.add(r);
                }
            }
            for (Run x : local) x.source = "local";
            final List<Run> merged = new ArrayList<Run>(local);
            int cloudNewer = 0, localNewer = 0;
            for (Run r : cloud) {
                int hit = -1;
                for (int i = 0; i < merged.size(); i++) {
                    Run x = merged.get(i);
                    if (sameSport(x, r)) { hit = i; break; }
                }
                if (hit < 0) {
                    merged.add(r);
                    continue;
                }

                Run old = merged.get(hit);
                int cmp = Run.compareFreshness(r, old);
                if (cmp > 0) {
                    // 云端报告更新时替换指标，但本机逐点轨迹路径必须保留，详情页仍优先读本地文件。
                    r.trackTs = old.trackTs;
                    r.trackProto = old.trackProto;
                    r.recPath = old.recPath;
                    r.gpsPath = old.gpsPath;
                    r.source = old.hasTrack() ? "cloud+local-track" : "cloud";
                    merged.set(hit, r);
                    cloudNewer++;
                } else {
                    localNewer++;
                }
            }
            Collections.sort(merged, new Comparator<Run>() {
                public int compare(Run a, Run c) { return Long.compare(c.start, a.start); }
            });
            long ch0 = System.currentTimeMillis();
            final Health ch = Health.load(cdb);
            final Health use = Health.mix(health, ch);
            Cache.writeRuns(this, merged, 0);
            Cache.writeHealth(this, use);
            Mode.markCloud(this);
            TrackPrefetch.start(this);
            Lg.i("mfit", "merge local=" + local.size() + " cloud=" + cloud.size()
                    + " -> " + merged.size() + " cloudNewer=" + cloudNewer
                    + " localKept=" + localNewer + " healthMs=" + (System.currentTimeMillis() - ch0)
                    + " totalMs=" + (System.currentTimeMillis() - cm0)
                    + " cloudErr=" + (ch.err == null ? "" : ch.err));
            ui.post(new Runnable() {
                public void run() {
                    all.clear();
                    all.addAll(merged);
                    health = use;
                    sub.setText(all.size() + " 场 · " + String.format("%.2f", totalKm())
                            + " km · 本地 + 云端 · 数据到 " + dataClock(use.lastTs));
                    renderTabs();
                    renderGrid();
                    healthPage.render(use, "数据到 " + dataClock(use.lastTs));
                    mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                    if ("sport".equals(tab)) renderSummary();
                }
            });
        } catch (Throwable e) {
            Lg.i("mfit", "merge fail " + e);
            ui.post(new Runnable() {
                public void run() {
                    sub.setText(all.size() + " 场 · " + String.format("%.2f", totalKm())
                            + " km · 本地数据（云端这次没连上）");
                }
            });
        }
    }

    /** 有 root：直读手机上的小米运动健康数据库，数据和逐点文件都在本地 */
    private void loadLocal(final RootShell sh, List<Run> seed, final boolean alsoCloud) {
        long t0 = System.currentTimeMillis();
        final List<Run> localOut = new ArrayList<Run>();
        ui.post(new Runnable() {
            public void run() {
                if (mePage != null) mePage.setSourceMode(alsoCloud ? Mode.MIX : Mode.ROOT, false);
            }
        });
        // 手表型号：本地库没有设备型号字段，从系统蓝牙配对表里取（只取一次，结果落盘复用）
        if (btName == null) btName = getSharedPreferences("mfit", MODE_PRIVATE).getString("btName", null);
        if (btName != null && mePage != null) mePage.setDeviceName(btName);
        if (btName == null) {
            try {
                String dump = sh.raw("/system/bin/dumpsys bluetooth_manager | /system/bin/grep -E '0x001F00|Watch|Band'");
                for (String ln : dump.split("\n")) {
                    if (ln.contains("耳机") || ln.contains("Headset") || ln.contains("AirDots")
                            || ln.contains("Redmi Buds")) continue;
                    int p = ln.lastIndexOf("] ");
                    if (p <= 0) continue;
                    String nm = ln.substring(p + 2).trim();
                    if (nm.length() == 0) continue;
                    btName = nm;
                    getSharedPreferences("mfit", MODE_PRIVATE).edit()
                            .putString("btName", nm).apply();
                    ui.post(new Runnable() {
                        public void run() { mePage.setDeviceName(btName); }
                    });
                    break;
                }
            } catch (Exception ignored) { }
        }
        try {
            long tb0 = System.currentTimeMillis();
            String dbPath = Server.dbPrivate(sh);
            if (dbPath.length() == 0 || sh.size(dbPath) <= 0)
                throw new Say.Human(rootWhy != null ? rootWhy : Server.why(sh));
            Db db = new Db(sh, dbPath);
            db.open();
            long tb1 = System.currentTimeMillis();

            // 先看今天有没有新记录：只读表尾几行，很快
            long newest = 0;
            for (Map<String, Object> row : db.readTail("sport_report", 8)) {
                Object del = row.get("isDeleted");
                if (del instanceof Long && ((Long) del).longValue() == 1) continue;
                Object v = row.get("value");
                if (!(v instanceof String)) continue;
                try {
                    long st = new org.json.JSONObject((String) v).optLong("start_time", 0);
                    newest = Math.max(newest, st);
                } catch (Exception ignored) { }
            }
            long cachedNewest = seed.isEmpty() ? 0 : seed.get(0).start;
            final List<Run> base = new ArrayList<Run>(seed);
            final boolean force = forceFull;
            final boolean manualRevision = forceRevision;
            forceFull = false;
            forceRevision = false;
            // 手表校准旧记录时 start_time 不会变；进进程后和手动下拉都复查一次最近报告。
            final boolean revisionPass = manualRevision || !recentRevisionChecked;
            recentRevisionChecked = true;
            final boolean full = force || base.isEmpty() || newest > cachedNewest || revisionPass;
            Lg.i("mfit", "stage db=" + (tb1 - tb0) + "ms tail="
                    + (System.currentTimeMillis() - tb1) + "ms full=" + full
                    + " revision=" + revisionPass);

            if (full) {
                long f0 = System.currentTimeMillis();
                // 有新场次或校准复查时只读表尾几百行，按场次覆盖缓存；全量同步/首次才整表读
                boolean inc = !force && !base.isEmpty();
                List<Map<String, Object>> rows = inc
                        ? db.readTail("sport_report", 300)
                        : db.readTableObjects("sport_report");
                long f1 = System.currentTimeMillis();
                Map<Long, TrackIdx.File2> idx = TrackIdx.scan(sh);
                long f2 = System.currentTimeMillis();
                final java.util.LinkedHashMap<String, Run> merged =
                        new java.util.LinkedHashMap<String, Run>();
                for (Run old : base) merged.put(sportIdentity(old), old);
                long oldestRead = Long.MAX_VALUE;
                for (Map<String, Object> row : rows) {
                    Object del = row.get("isDeleted");
                    if (del instanceof Long && ((Long) del).longValue() == 1) continue;
                    Run r = Run.from(row);
                    if (r == null) continue;
                    oldestRead = Math.min(oldestRead, r.start);
                    TrackIdx.File2 f = TrackIdx.match(idx, r.start);
                    Run old = merged.get(sportIdentity(r));
                    if (f != null) {
                        r.trackTs = f.ts;
                        r.trackProto = f.proto;
                        r.recPath = f.recordPath;
                        r.gpsPath = f.gpsPath;
                    } else if (old != null && !r.hasTrack()) {
                        r.trackTs = old.trackTs;
                        r.trackProto = old.trackProto;
                        r.recPath = old.recPath;
                        r.gpsPath = old.gpsPath;
                    }
                    merged.put(sportIdentity(r), r);
                }
                List<Run> list;
                // 增量读到的还不够老，说明新记录比 300 行更多，回退整表
                if (inc && rows.size() >= 300 && oldestRead > cachedNewest) {
                    merged.clear();
                    for (Map<String, Object> row : db.readTableObjects("sport_report")) {
                        Object del = row.get("isDeleted");
                        if (del instanceof Long && ((Long) del).longValue() == 1) continue;
                        Run r = Run.from(row);
                        if (r == null) continue;
                        TrackIdx.File2 f = TrackIdx.match(idx, r.start);
                        if (f != null) {
                            r.trackTs = f.ts;
                            r.trackProto = f.proto;
                            r.recPath = f.recordPath;
                            r.gpsPath = f.gpsPath;
                        }
                        merged.put(sportIdentity(r), r);
                    }
                }
                list = new ArrayList<Run>(merged.values());
                Collections.sort(list, new Comparator<Run>() {
                    public int compare(Run a, Run c) { return Long.compare(c.start, a.start); }
                });
                long f3 = System.currentTimeMillis();
                Lg.i("mfit", "full rows=" + rows.size() + " read=" + (f1 - f0)
                        + "ms scan=" + (f2 - f1) + "ms build=" + (f3 - f2) + "ms");
                final long ms = System.currentTimeMillis() - t0;
                // 纯 root 模式不动本地缓存，免得把云端缓存的场次覆盖掉
                localOut.clear();
                localOut.addAll(list);
                if (alsoCloud) Cache.writeRuns(MainActivity.this, list, ms);
                ui.post(new Runnable() {
                    public void run() {
                        all.clear();
                        all.addAll(list);
                        sub.setText(all.size() + " 场 · "
                                + String.format("%.2f", totalKm()) + " km · 数据到 "
                                + MainActivity.this.clockText());
                        renderTabs();
                        renderGrid();
                        mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                    }
                });
                autoUploadGarmin(list);
            } else {
                autoUploadGarmin(base);
            }

            // 生理数据（心率/睡眠/血氧/体重/摄氧量/负荷）
            long th0 = System.currentTimeMillis();
            final Health h = Health.load(db);
            long th1 = System.currentTimeMillis();
            health = h;
            if (alsoCloud) Cache.writeHealth(MainActivity.this, h);
            long th2 = System.currentTimeMillis();
            autoSyncWeight(h);
            Lg.i("mfit", "local health hr=" + h.hr.size() + " spo2=" + h.spo2.size()
                    + " steps=" + h.steps + " sleep=" + h.hasSleep + " kg=" + h.kg
                    + " vo2=" + h.vo2max + " load=" + h.loadWeek + " err=" + h.err
                    + " | load=" + (th1 - th0) + "ms cache=" + (th2 - th1) + "ms"
                    + " total=" + (th2 - t0) + "ms dd=" + db.ioCount);
            ui.post(new Runnable() {
                public void run() {
                    String t = MainActivity.this.clockText();
                    ((PullRoot) content).stop();
                    healthPage.render(h, full ? ("数据到 " + dataClock(h.lastTs)) : (t + " · 已是最新"));
                    if (!full) {
                        sub.setText(all.size() + " 场 · " + String.format("%.2f", totalKm())
                                + " km · 数据到 " + dataClock(h.lastTs));
                    }
                    if ("sport".equals(tab)) {
                        renderSummary();
                        if (listPage.getVisibility() == View.VISIBLE) renderGrid();
                    }
                    mePage.refreshStats(all.size(), totalKm(), countDevices(), syncLabel());
                }
            });
        } catch (final Exception e) {
            // 技术细节只进 logcat：库路径、dd 原文、SELinux 上下文一律不上界面
            String dbg;
            try {
                dbg = sh.ready()
                        ? ("db=" + Server.dbPrivate(sh) + " | "
                        + sh.raw("id; cat /proc/self/attr/current")
                        + " | ls " + Server.DB_PRIVATE + " -> "
                        + sh.raw("ls -l " + Server.DB_PRIVATE + "/ 2>&1"))
                        : "(shell 未就绪)";
            } catch (Throwable ignored) {
                dbg = "(诊断也失败了)";
            }
            Lg.i("mfit", "local fail: " + e + " | " + dbg.replace('\n', ' '));
            final String why0 = Say.match(e);
            final String why = why0 != null ? why0 : Server.why(sh);
            if (alsoCloud) {          // 混合模式本地读不到：直接落到云端，别把页面卡死
                loadCloud(new ArrayList<Run>(seed), false);
                return;
            }
            ui.post(new Runnable() {
                public void run() { sub.setText(why + "\n切到「云端接入」也能用，不需要 root"); }
            });
        }
        // 混合模式：本地读完后，再拿云端补本机没有的场次
        if (alsoCloud) {
            // 本地这次没有新记录时 localOut 是空的，但缓存里的场次照样要和云端合
            List<Run> src = !localOut.isEmpty() ? localOut : seed;
            if (src != null && !src.isEmpty()) mergeCloud(new ArrayList<Run>(src));
        }
        finishLoad();
    }

    private String clockText() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return String.format("%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE));
    }

    /** 云端数据本身最新到几点（不是刷新时刻） */
    static String dataClock(long ts) {
        if (ts <= 0) return "—";
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ts * 1000L);
        return String.format("%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE));
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
        scheduleAuto();
    }

    @Override
    protected void onPause() {
        super.onPause();
        auto.removeCallbacksAndMessages(null);
    }

    /** 每 90 秒静默比对一次，有新记录自动刷新，不用手点刷新 */
    private void scheduleAuto() {
        auto.removeCallbacksAndMessages(null);
        auto.postDelayed(new Runnable() {
            public void run() {
                if (!isFinishing()) load();
                scheduleAuto();
            }
        }, 90000);
    }


    // ---------------- 筛选 ----------------
    private boolean pass(Run r, String k) {
        if ("all".equals(k)) return true;
        if ("running".equals(k)) return r.isRun();
        if ("riding".equals(k)) return r.isRide();
        if ("walking".equals(k)) return r.isWalk();
        return r.key != null && r.key.matches(".*(training|fitness|taichi|rope|rowing|climbing).*");
    }

    private int countTracks() {
        int n = 0;
        for (Run r : all) if (r.hasTrack()) n++;
        return n;
    }

    private double totalKm() {
        double s = 0;
        for (Run r : all) s += r.dist;
        return s / 1000.0;
    }

    private int countDevices() {
        HashSet<String> s = new HashSet<String>();
        for (Run r : all) s.add(String.valueOf(r.sid));
        return s.size();
    }

    // ---------------- 渲染 ----------------
    private void renderTabs() {
        if (listHeaderState == null) return;
        String[] keys = {"running", "riding", "walking", "training", "all"};
        String[] names = {"跑步", "骑行", "步行", "健身", "全部"};
        List<FilterTab> tabs = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            int n = 0;
            for (Run r : all) if (pass(r, keys[i])) n++;
            if (n == 0 && !"all".equals(keys[i])) continue;
            tabs.add(new FilterTab(keys[i], names[i], n));
        }
        listHeaderState.setTabs(tabs);
        listHeaderState.setSelectedKey(filter);
    }

    // ---------------- 一级：最新一场 + 入口 ----------------
    private void renderSummary() {
        if (summaryBody == null) return;
        summaryBody.removeAllViews();
        if (all.isEmpty()) {
            summaryBody.addView(SportCompose.emptyView(this, "还没有读到运动记录"));
        } else {
            Run pick = all.get(0);
            for (int i = 0; i < all.size(); i++) {
                Run t = all.get(i);
                if (t.dist > 0 || t.timer >= 180) { pick = t; break; }
            }
            final Run latest = pick;
            RecentState st = new RecentState();
            st.setLatest(latest);
            st.setTotal(all.size());
            View recent = SportCompose.recentView(this, st, new RecentActions() {
                @Override public void openAll() { openList(); }
                @Override public void openLatest() { DetailActivity.show(MainActivity.this, latest); }
            });
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.setMargins(dp(5), dp(4), dp(5), dp(7));
            recent.setLayoutParams(hlp);
            summaryBody.addView(recent);
        }

        View stats = SportCompose.statsView(this, buildStatsState());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(dp(5), dp(5), dp(5), dp(7));
        stats.setLayoutParams(slp);
        summaryBody.addView(stats);

        View zones = SportCompose.zonesView(this, zoneSummary(), new ZoneActions() {
            @Override public void open() {
                startActivityForResult(
                        new android.content.Intent(MainActivity.this, ZoneActivity.class),
                        REQ_ZONES);
            }
        });
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zlp.setMargins(dp(5), dp(5), dp(5), dp(7));
        zones.setLayoutParams(zlp);
        summaryBody.addView(zones);

        if (health != null) {
            View ability = SportCompose.abilityView(this, buildAbilityState());
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.setMargins(dp(5), dp(5), dp(5), dp(7));
            ability.setLayoutParams(alp);
            summaryBody.addView(ability);
        }
    }

    private SportStatsState buildStatsState() {
        long totalSec = 0;
        double totalKm = 0;
        for (Run r : all) { totalSec += r.timer; totalKm += r.dist; }

        java.util.Calendar now = java.util.Calendar.getInstance();
        int my = now.get(java.util.Calendar.YEAR), mm = now.get(java.util.Calendar.MONTH);
        int cnt = 0;
        double kmNow = 0;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (Run r : all) {
            cal.setTimeInMillis(r.start * 1000L);
            if (cal.get(java.util.Calendar.YEAR) == my && cal.get(java.util.Calendar.MONTH) == mm) {
                cnt++;
                kmNow += r.dist;
            }
        }

        java.util.List<String> types = new java.util.ArrayList<>();
        types.add("跑步 " + countType("running"));
        types.add("骑行 " + countType("riding"));
        types.add("步行 " + countType("walking"));
        types.add("健身 " + countType("fitness"));

        return new SportStatsState(
                all.size(),
                String.format(java.util.Locale.US, "%.2f", totalKm / 1000.0),
                String.format(java.util.Locale.US, "%.0f", totalSec / 3600.0),
                "本月 " + cnt + " 场 · " + String.format(java.util.Locale.US, "%.2f", kmNow / 1000.0) + " km",
                types);
    }

    private SportAbilityState buildAbilityState() {
        final FitCalc f = fitCalc();
        String src = (f.hasLoad || f.hasPred)
                ? "小米 VO₂ · 本地跑力模型"
                : "小米运动健康算法";

        java.util.List<SportMetric> metrics = new java.util.ArrayList<>();
        int vo2 = health.vo2max;
        String vo2Sub;
        if (vo2 <= 0) {
            vo2Sub = "无数据";
        } else if (health.vo2Samples > 0) {
            vo2Sub = "近30天 " + health.vo2Samples + " 次最高";
        } else {
            vo2Sub = "最近一次 · 等级 " + health.vo2level;
        }
        metrics.add(new SportMetric("最大摄氧量", vo2 > 0 ? String.valueOf(vo2) : "—",
                "ml/kg/min", vo2Sub));

        if (f.hasLoad) {
            metrics.add(new SportMetric("当前状态", f.status, "",
                    f.acwr > 0 ? String.format(java.util.Locale.US,
                            "静息 %d · 急慢比 %.2f", f.rhrUsed, f.acwr) : "心率负荷"));
            metrics.add(new SportMetric("7 天负荷", String.valueOf(Math.round(f.weekLoad)),
                    "TRIMP", "今天 " + Math.round(f.todayLoad)));
        } else {
            metrics.add(new SportMetric("跑步能力", health.ability > 0 ? String.format("%.1f", health.ability) : "—",
                    "", health.ability > 0 ? "等级 " + health.abilityLevel : "无数据"));
            metrics.add(new SportMetric("7 天负荷", health.loadWeek > 0 ? String.valueOf(health.loadWeek) : "—",
                    "", health.loadLevel > 0 ? "负荷等级 " + health.loadLevel : "无数据"));
        }

        java.util.List<double[]> bars = f.hasLoad ? f.trend : health.loadTrend;
        String todayTxt = null;
        if (bars != null && !bars.isEmpty()) {
            todayTxt = f.hasLoad
                    ? String.valueOf(Math.round(f.todayLoad))
                    : (health.loadToday > 0 ? String.valueOf(health.loadToday) : "—");
        }

        java.util.List<SportPrediction> predictions = null;
        int p5 = f.hasPred ? f.p5k : health.p5k;
        int p10 = f.hasPred ? f.p10k : health.p10k;
        int pH = f.hasPred ? f.pHalf : health.pHalf;
        int pF = f.hasPred ? f.pFull : health.pFull;
        if (p5 > 0) {
            predictions = new java.util.ArrayList<>();
            predictions.add(new SportPrediction("5K", p5 > 0 ? durText(p5) : "—"));
            predictions.add(new SportPrediction("10K", p10 > 0 ? durText(p10) : "—"));
            predictions.add(new SportPrediction("半马", pH > 0 ? durText(pH) : "—"));
            predictions.add(new SportPrediction("全马", pF > 0 ? durText(pF) : "—"));
        }

        return new SportAbilityState(src, metrics,
                bars != null && !bars.isEmpty() ? "每日训练负荷" : null,
                todayTxt, bars, predictions);
    }

    private void openList() {
        if (listPage == null) return;
        listPage.setVisibility(View.VISIBLE);
        listPage.bringToFront();
        ((PullRoot) content).lift();
        if (grid.getChildCount() == 0) renderGrid();
        ((PullRoot) content).setPage(scroll);
        if (tabWrap != null) tabWrap.setVisibility(View.GONE);   // 二级页不摆底栏
        if (navState != null) navState.setVisible(false);
        grid.setPadding(dp(11), dp(7), dp(11), dp(14));
        updateFloat();
    }

    @Override
    public void onBackPressed() {
        if (listPage != null && listPage.getVisibility() == View.VISIBLE) {
            closeList();
            return;
        }
        super.onBackPressed();
    }

    private void closeList() {
        if (listPage == null) return;
        listPage.setVisibility(View.GONE);
        ((PullRoot) content).setPage(summaryScroll);
        if (tabWrap != null) tabWrap.setVisibility(View.VISIBLE);
        if (navState != null) navState.setVisible(true);
        grid.setPadding(dp(11), dp(7), dp(11), dp(76));
        updateFloat();
    }
    // ---------------- 运动页「区间设置」摘要（卡片本体在 SportCompose） ----------------
    private String zoneSummary() {
        String pc = HrZones.hasPace(this) ? "配速 5 档" : "配速未设";
        return "丹尼尔斯 · " + pc + " · 最大 " + HrZones.effectiveMax(this)
                + " / 静息 " + HrZones.effectiveRhr(this);
    }

    // ---------------- 运动页「运动统计」 ----------------
    private View statsCard() {
        GlassCardLayout c = new GlassCardLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.glass(this, Ui.GLASS_HI, 16));
        c.setElevation(0);
        c.setPadding(dp(14), dp(12), dp(14), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(5), dp(5), dp(5), dp(7));
        c.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.dot(this));
        head.addView(Ui.tv(this, "运动统计", 13.5f, Ui.TXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c.addView(head);

        long totalSec = 0;
        double totalKm = 0;
        for (Run r : all) { totalSec += r.timer; totalKm += r.dist; }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);
        row.addView(metric("场次", String.valueOf(all.size()), "", "全部"));
        row.addView(metric("总距离", String.format("%.2f", totalKm / 1000.0), "km",
                all.isEmpty() ? "无记录" : "合计"));
        row.addView(metric("总时长", String.format("%.0f", totalSec / 3600.0), "小时",
                all.isEmpty() ? "无记录" : "合计"));
        c.addView(row);

        // 本月
        java.util.Calendar now = java.util.Calendar.getInstance();
        int my = now.get(java.util.Calendar.YEAR), mm = now.get(java.util.Calendar.MONTH);
        int cnt = 0;
        double kmNow = 0;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (Run r : all) {
            cal.setTimeInMillis(r.start * 1000L);
            if (cal.get(java.util.Calendar.YEAR) == my && cal.get(java.util.Calendar.MONTH) == mm) {
                cnt++;
                kmNow += r.dist;
            }
        }
        TextView month = Ui.tv(this, "本月 " + cnt + " 场 · " + String.format("%.2f", kmNow / 1000.0) + " km",
                12, Ui.MID, false);
        month.setPadding(0, dp(9), 0, dp(2));
        c.addView(month);

        // 分类
        Flow cats = new Flow(this, 5);
        cats.setPadding(0, dp(7), 0, 0);
        cats.addView(Ui.chip(this, "跑步 " + countType("running"), false));
        cats.addView(Ui.chip(this, "骑行 " + countType("riding"), false));
        cats.addView(Ui.chip(this, "步行 " + countType("walking"), false));
        cats.addView(Ui.chip(this, "健身 " + countType("fitness"), false));
        c.addView(cats);
        return c;
    }

    private int countType(String k) {
        int n = 0;
        for (Run r : all) if (pass(r, k)) n++;
        return n;
    }

    // ---------------- 运动页顶部的「能力状态」 ----------------
    private View abilityCard() {
        GlassCardLayout c = new GlassCardLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.glass(this, Ui.GLASS_HI, 16));
        c.setElevation(0);
        c.setPadding(dp(14), dp(12), dp(14), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(5), dp(5), dp(5), dp(7));
        c.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.dot(this));
        final FitCalc f = fitCalc();
        String src = (f.hasLoad || f.hasPred)
                ? "小米 VO₂ · 本地跑力模型"
                : "小米运动健康算法";

        head.addView(Ui.tv(this, "训练状态", 13.5f, Ui.TXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.tv(this, src, 10.5f, Ui.SUB, false));
        c.addView(head);

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setPadding(0, dp(10), 0, dp(2));

        int vo2 = health.vo2max;
        String vo2Sub;
        if (vo2 <= 0) {
            vo2Sub = "无数据";
        } else if (health.vo2Samples > 0) {
            vo2Sub = "近30天 " + health.vo2Samples + " 次最高";
        } else {
            vo2Sub = "最近一次 · 等级 " + health.vo2level;
        }
        metrics.addView(metric("最大摄氧量", vo2 > 0 ? String.valueOf(vo2) : "—",
                "ml/kg/min", vo2Sub));

        if (f.hasLoad) {
            metrics.addView(metric("当前状态", f.status, "",
                    f.acwr > 0 ? String.format(java.util.Locale.US,
                            "静息 %d · 急慢比 %.2f", f.rhrUsed, f.acwr) : "心率负荷"));
            metrics.addView(metric("7 天负荷", String.valueOf(Math.round(f.weekLoad)),
                    "TRIMP", "今天 " + Math.round(f.todayLoad)));
        } else {
            metrics.addView(metric("跑步能力", health.ability > 0 ? String.format("%.1f", health.ability) : "—",
                    "", health.ability > 0 ? "等级 " + health.abilityLevel : "无数据"));
            metrics.addView(metric("7 天负荷", health.loadWeek > 0 ? String.valueOf(health.loadWeek) : "—",
                    "", health.loadLevel > 0 ? "负荷等级 " + health.loadLevel : "无数据"));
        }
        c.addView(metrics);

        // 训练负荷柱状：优先本地 TRIMP，算不出来再用小米的每日负荷
        final List<double[]> bars = f.hasLoad ? f.trend : health.loadTrend;
        if (!bars.isEmpty()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, 0);
            row.addView(Ui.tv(this, "每日训练负荷", 11.5f, Ui.SUB, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            String todayTxt = f.hasLoad
                    ? String.valueOf(Math.round(f.todayLoad))
                    : (health.loadToday > 0 ? String.valueOf(health.loadToday) : "—");
            row.addView(Ui.tv(this, "今天 " + todayTxt, 11.5f, Ui.SUB, false));
            c.addView(row);

            MiniChart mc = new MiniChart(this);
            mc.setBar(true);
            mc.setAxis(true);
            mc.setColor(0xFF2B6BE0);
            double hi = 1;
            for (double[] p : bars) hi = Math.max(hi, p[1]);
            mc.setData(bars, 0, hi * 1.15);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(66));
            mlp.topMargin = dp(6);
            c.addView(mc, mlp);
        }

        // 成绩预测：优先本地 VDOT，数据不足回退小米
        int p5 = f.hasPred ? f.p5k : health.p5k;
        int p10 = f.hasPred ? f.p10k : health.p10k;
        int pH = f.hasPred ? f.pHalf : health.pHalf;
        int pF = f.hasPred ? f.pFull : health.pFull;
        if (p5 > 0) {
            LinearLayout pred = new LinearLayout(this);
            pred.setOrientation(LinearLayout.HORIZONTAL);
            pred.setPadding(0, dp(10), 0, 0);
            pred.addView(predItem("5K", p5));
            pred.addView(predItem("10K", p10));
            pred.addView(predItem("半马", pH));
            pred.addView(predItem("全马", pF));
            c.addView(pred);
        }
        return c;
    }

    private FitCalc fitCache;
    private long fitKey;

    /** 848 场的纯本地计算很快，按「场次 + 最新开始时间」做个缓存即可 */
    private FitCalc fitCalc() {
        long key = (long) all.size() * 1000003L
                + (all.isEmpty() ? 0L : all.get(0).start)
                + (health == null ? 0L : System.identityHashCode(health) * 31L);
        if (fitCache == null || fitKey != key) {
            fitCache = FitCalc.compute(all, health);
            fitKey = key;
        }
        return fitCache;
    }

    private View metric(String title, String big, String unit, String sub) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView titleTv = Ui.tv(this, title, 11, Ui.SUB, false);
        titleTv.setSingleLine(true);
        c.addView(titleTv);

        TextView valueTv = Ui.numberUnit(this, big, unit,
                "km".equals(unit) && big.length() >= 6 ? 20 : 24, 15, false);
        valueTv.setPadding(0, dp(2), 0, 0);
        c.addView(valueTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView subTv = Ui.tv(this, sub, 10.5f, Ui.SUB, false);
        subTv.setSingleLine(true);
        c.addView(subTv);
        return c;
    }

    private View predItem(String name, int sec) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c.addView(Ui.tv(this, name, 11, Ui.SUB, false));
        c.addView(Ui.tv(this, sec > 0 ? durText(sec) : "—", 14, Ui.MID, true));
        return c;
    }

    private void renderGrid() {
        shown.clear();
        for (Run r : all) if (pass(r, filter)) shown.add(r);
        grid.removeAllViews();
        appendTarget = -1;
        if (shown.isEmpty()) {
            TextView e = Ui.tv(this, "这一分类下没有记录", 14, Ui.SUB, false);
            e.setGravity(Gravity.CENTER);
            e.setPadding(0, dp(56), 0, dp(56));
            grid.addView(e);
            updateFloat();
            return;
        }
        // 首屏同样分批挂载：一次组合 30 个 ComposeView 会让进入列表那一下明显掉帧
        appendTarget = Math.min(shown.size(), page);
        updateFloat();
        loadMoreIfNeeded();
    }

    private int appendTarget = -1;

    /** 划到底自动续上后面的记录，不再点按钮；分批挂载避免单帧掉帧 */
    private void loadMoreIfNeeded() {
        if (grid == null || shown == null) return;
        if (appendTarget < 0) {
            int cur = grid.getChildCount();
            if (cur <= 0 || cur >= shown.size()) return;
            appendTarget = Math.min(shown.size(), page + 60);
        }
        // 每帧最多挂 12 张卡，剩下的交回主线程队列，避免一次性组合 60 个 ComposeView 卡住滚动
        int batch = 0;
        while (grid.getChildCount() < appendTarget && batch < 12) {
            int i = grid.getChildCount();
            grid.addView(card(shown.get(i), true, i));
            batch++;
        }
        page = Math.max(page, grid.getChildCount());
        updateFloat();
        if (grid.getChildCount() >= appendTarget) {
            appendTarget = -1;
            HighRefresh.requestTree(grid);
        } else {
            grid.post(this::loadMoreIfNeeded);
        }
    }

    /** 只在有选中且停在列表页时，露出悬浮的三个按钮 */
    private void updateFloat() {
        if (floatWrap == null) return;
        boolean listShown = listPage != null && listPage.getVisibility() == View.VISIBLE;
        boolean show = listShown && "sport".equals(tab) && !sel.isEmpty();
        floatWrap.setVisibility(show ? View.VISIBLE : View.GONE);
        if (grid != null) {
            // 没操作条时内容一直落到底栏玻璃下面；有操作条才让出高度，保证刻度可点
            int pb = show ? dp(76) : dp(12);
            if (grid.getPaddingBottom() != pb) {
                grid.setPadding(grid.getPaddingLeft(), grid.getPaddingTop(),
                        grid.getPaddingRight(), pb);
            }
        }
        if (floatState != null) {
            floatState.setAllSelected(show && selAllOn && !sel.isEmpty());
        }
    }

    private View card(final Run r, boolean selectable, final int index) {
        final boolean on = sel.contains(r.start);
        View v = SportCompose.recordView(this, r, on, selectable, index, new RecordCardActions() {
            @Override public void open() {
                DetailActivity.show(MainActivity.this, r);
            }

            @Override public void toggle(boolean selected) {
                if (selected) sel.add(r.start); else sel.remove(r.start);
                selAllOn = false;
                updateFloat();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(6), dp(4), dp(6), dp(4));
        v.setLayoutParams(lp);
        return v;
    }

    @SuppressWarnings("unused")
    private View cardLegacy(final Run r) {
        FrameLayout holder = new FrameLayout(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(dp(6), dp(4), dp(6), dp(4));
        holder.setLayoutParams(hlp);

        final boolean on = sel.contains(r.start);
        final GlassCardLayout c = new GlassCardLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(on ? Ui.glass(this, Ui.ORANGE_BORDER, 16)
                : Ui.glass(this, Ui.GLASS_HI, 16));
        c.setElevation(0);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // 第一行：时间 + 类型（有轨迹时同一个蓝色标签里标出）
        Flow when = new Flow(this, 6);
        when.setPadding(0, 0, dp(32), 0);
        when.addView(Ui.tv(this, dateText(r.start), 11.5f, Ui.SUB, false));
        when.addView(Ui.tag(this, r.hasTrack() ? r.label() + " · 轨迹" : r.label(), r.hasTrack()));
        c.addView(when);

        // 第二行：距离（大）+ 右侧时长 · 配速
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(3), 0, 0);

        String km = String.format("%.2f", r.dist / 1000.0);
        SpannableString dist = new SpannableString(km + " km");
        dist.setSpan(new AbsoluteSizeSpan(dpS(12)), km.length() + 1, dist.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        dist.setSpan(new ForegroundColorSpan(Ui.SUB), km.length() + 1, dist.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView big = Ui.tv(this, "", 22, Ui.TXT, true);
        big.setText(dist);
        big.setSingleLine(true);
        big.setEllipsize(android.text.TextUtils.TruncateAt.END);
        line.addView(big);

        String mid = durText(r.timer) + " · " + (r.isRide()
                ? (r.timer > 0 ? String.format("%.1f km/h", kmh(r)) : "—")
                : (r.dist > 1000 ? paceText(r.timer / (r.dist / 1000.0)) : "—"));
        TextView midTv = Ui.tv(this, mid, 12, Ui.MID, false);
        midTv.setSingleLine(true);
        midTv.setGravity(Gravity.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        mlp.leftMargin = dp(8);
        midTv.setLayoutParams(mlp);
        line.addView(midTv);
        c.addView(line);

        // 小标签
        Flow chips = new Flow(this, 5);
        chips.setPadding(0, dp(9), 0, 0);
        boolean any = false;
        if (r.avgHr > 0) { chips.addView(Ui.chip(this, "心率 " + (int) r.avgHr, false)); any = true; }
        if (r.isRun() && r.avgCad > 0) { chips.addView(Ui.chip(this, "步频 " + (int) r.avgCad, false)); any = true; }
        if (!r.isRun() && !r.isRide() && r.avgCad > 0) { chips.addView(Ui.chip(this, "步频 " + (int) r.avgCad, false)); any = true; }
        if (r.ascent > 0) { chips.addView(Ui.chip(this, "爬升 " + (int) Math.round(r.ascent) + "m", true)); any = true; }
        if (r.cal > 0) { chips.addView(Ui.chip(this, r.cal + " kcal", false)); any = true; }
        if (!any) chips.addView(Ui.chip(this, "无明细", false));
        c.addView(chips);

        // 勾选圈：点它就选中/取消，不动列表滚动位置
        final TextView tick = Ui.tv(this, on ? "✓" : "", 13, Color.WHITE, true);
        tick.setGravity(Gravity.CENTER);
        tick.setBackground(on ? Ui.round(this, Ui.PRIMARY, 0, 999)
                : Ui.round(this, 0xF2FFFFFF, 0xFFC4CCD8, 999));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(dp(26), dp(26));
        tlp.gravity = Gravity.TOP | Gravity.RIGHT;
        tlp.setMargins(0, dp(9), dp(9), 0);
        tick.setElevation(0);      
        tick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean now = !sel.contains(r.start);
                if (now) sel.add(r.start); else sel.remove(r.start);
                selAllOn = false;
                tick.setText(now ? "✓" : "");
                tick.setBackground(now ? Ui.round(MainActivity.this, Ui.PRIMARY, 0, 999)
                        : Ui.round(MainActivity.this, 0xF2FFFFFF, 0xFFC4CCD8, 999));
                c.setBackground(now ? Ui.glass(MainActivity.this, Ui.ORANGE_BORDER, 16)
                        : Ui.glass(MainActivity.this, Ui.GLASS_HI, 16));
                updateFloat();
            }
        });

        holder.addView(c);
        holder.addView(tick, tlp);
        holder.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { DetailActivity.show(MainActivity.this, r); }
        });
        return holder;
    }

    private int dpS(int sp) { return (int) (sp * getResources().getDisplayMetrics().scaledDensity); }

    static double kmh(Run r) { return r.timer > 0 ? (r.dist / 1000.0) / (r.timer / 3600.0) : 0; }

    static String paceText(double secPerKm) {
        if (secPerKm <= 0) return "—";
        int s = (int) Math.round(secPerKm);
        return (s / 60) + "'" + String.format("%02d", s % 60) + "\"";
    }

    static String durText(int sec) {
        int h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%d:%02d", m, s);
    }

    static String dateText(long ts) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ts * 1000);
        return String.format("%d-%02d-%02d %02d:%02d", c.get(java.util.Calendar.YEAR),
                c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH),
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
    }

    static String timeText(long ts) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ts * 1000);
        return String.format("%02d-%02d %02d:%02d", c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE));
    }
}
