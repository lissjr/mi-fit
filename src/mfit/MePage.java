package com.hanxing.mifit;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.animation.ValueAnimator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 我的：账号 / 设备 / 同步 / 关于。数据与业务仍在 Java，普通卡片 UI 已迁到 Compose。 */
public class MePage extends ScrollView implements MeActions {
    private final Activity a;
    private final LinearLayout body;
    private final MeUiState uiState = new MeUiState();
    private Runnable onChanged;

    private TextView garminState, garminBtn;
    private TextView syncText, cacheText, countText, garmUpState;
    private TextView srcTag, srcFrom, srcName, srcHint, srcSwitch;
    private TextView miState, miBtn;
    private LinearLayout accountDots;
    private int accountIndex;
    private LinearLayout srcBtns;
    private int srcMode = Mode.ROOT;      // 实际在用的数据源
    private WatchArt art;
    private String deviceName = "小米运动健康";

    public MePage(Activity act, Runnable onChanged) {
        super(act);
        this.a = act;
        this.onChanged = onChanged;
        this.accountIndex = act.getSharedPreferences("mfit", Activity.MODE_PRIVATE)
                .getInt("accountIndex", 0);
        String bn = bondedName();
        if (bn != null && bn.length() > 0) this.deviceName = bn;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(6), dp(12), dp(124));
        addView(body, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        build();
    }

    private int dp(float v) { return Ui.dp(a, v); }

    private void syncAccountState() {
        boolean cloud = CloudStore.has(a);
        uiState.setMiLoggedIn(cloud);
        uiState.setMiStatusText(cloud ? "已登录 · 云端只读" : "未登录");
        uiState.setMiButtonText(cloud ? "管理" : "登录");

        boolean signed = Garm.hasToken(a) || Garm.canAutoLogin(a);
        boolean live = Garm.hasToken(a) && Garm.tokenValid(a);
        uiState.setGarminStatusText(!signed ? "未登录"
                : (live ? "已登录 · 可直接上传" : "已登录 · 过期自动续期"));
        uiState.setGarminButtonText(signed ? "账号管理" : "登录");
    }

    private void syncActionState() {
        uiState.setDeviceName(deviceName);
        syncAccountState();
        android.content.SharedPreferences sp =
                a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE);
        uiState.setAutoWeight(sp.getBoolean("autoWeight", false));
        uiState.setAutoRun(sp.getBoolean("garmAuto", true));
        uiState.setUploadText(garmUploadText());
        uiState.setWeightText(weightStateText());
        float manualKg = sp.getFloat("manualKg", 0f);
        uiState.setManualWeightText(manualKg > 0
                ? String.format(java.util.Locale.US, "手动 %.1f kg", manualKg)
                : "按称重记录");
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            uiState.setVersionText(pi.versionName + " (" + pi.versionCode + ")");
        } catch (Exception ignored) { }
        uiState.setPackageNameText(a.getPackageName());

        boolean aiOn = Assistant.configured(a);
        uiState.setAssistantStatus(aiOn ? "在线" : "同步到豆包");
        String host = Assistant.base(a);
        try {
            java.net.URL u = new java.net.URL(host);
            host = u.getHost() == null ? host : u.getHost();
        } catch (Exception ignored) { }
        uiState.setAssistantHint(aiOn
                ? Assistant.model(a) + " · " + host
                : "运动 + 健康 + 睡眠全量同步，豆包里直接问");
    }

    @Override public void onModeClick() { showModePicker(); }

    @Override public void onMiAccountClick() {
        if (!CloudStore.has(a)) {
            if (a instanceof MainActivity) ((MainActivity) a).relogin();
            return;
        }
        AppDialogs.confirm(a, "小米账号",
                "云端只读，不会改账号里的任何数据。重新授权会再走一次登录；退出后云端历史要从头读。",
                "重新授权", "退出登录", true,
                new Runnable() {
                    @Override public void run() {
                        if (a instanceof MainActivity) ((MainActivity) a).relogin();
                    }
                },
                new Runnable() {
                    @Override public void run() {
                        CloudStore.clear(a);
                        Cache.clear(a);
                        TrkCache.clear(a);
                        build();
                        if (a instanceof MainActivity) ((MainActivity) a).relogin();
                    }
                });
    }

    @Override public void onAssistantClick() {
        AssistantActivity.show(a);
    }

    @Override public void onCheckUpdate() {
        UpdateFlow.start(a);
    }

    @Override public void onGarminAccountClick() {
        GarmUi.menu(a, new Runnable() {
            public void run() {
                syncAccountState();
                if (onChanged != null) onChanged.run();
                if (a instanceof MainActivity && Garm.tokenValid(a)) {
                    ((MainActivity) a).syncWeightNow();
                }
            }
        });
    }

    @Override public void onAutoWeightChanged(boolean on) {
        uiState.setAutoWeight(on);
        a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("autoWeight", on).apply();
        if (on && a instanceof MainActivity) ((MainActivity) a).syncWeightNow();
    }

    @Override public void onAutoRunChanged(boolean on) {
        uiState.setAutoRun(on);
        a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("garmAuto", on).apply();
        if (on && a instanceof MainActivity) ((MainActivity) a).autoUploadNow();
    }

    @Override public void onUploadStatusClick() {
        if (a instanceof MainActivity) ((MainActivity) a).autoUploadNow();
    }

    @Override public void onWeightStatusClick() {
        if (a instanceof MainActivity) ((MainActivity) a).syncWeightNow();
    }

    @Override public void onManualWeightClick() { showManualWeightDialog(); }

    @Override public void onFullSyncClick() {
        AppDialogs.confirm(a, "同步全量数据",
                "会重新向云端拉全部历史与汇总，场次多时需要一会儿，期间可以继续用。",
                "取消", "继续", false, null,
                new Runnable() {
                    @Override public void run() {
                        if (a instanceof MainActivity) ((MainActivity) a).syncFull();
                    }
                });
    }

    @Override public void onClearCacheClick() {
        Cache.clear(a);
        TrkCache.clear(a);
        refreshStats(0, 0, 0, "");
        Toast.makeText(a, "缓存已清除，下次启动会重新读库", Toast.LENGTH_SHORT).show();
    }

    private void showManualWeightDialog() {
        float cur = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                .getFloat("manualKg", 0f);
        String initial = cur > 0 ? String.format(java.util.Locale.US, "%.1f", cur) : "";
        AppDialogs.text(a, "手动体重",
                "有称重记录时按运动时间取最近一次，这里的值只在库里一条称重都没有时用。留空或超出合理范围即清除。",
                initial, "kg，例如 58.3", true, "取消", "保存",
                new TextDialogAction() {
                    @Override public void onConfirm(String text) {
                        double kg = 0;
                        try { kg = Double.parseDouble(text.trim()); }
                        catch (Exception ignored) { }
                        if (kg < 20 || kg > 300) kg = 0;
                        a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE).edit()
                                .putFloat("manualKg", (float) kg).apply();
                        Weight.reset();
                        uiState.setManualWeightText(kg > 0
                                ? String.format(java.util.Locale.US, "手动 %.1f kg", kg)
                                : "按称重记录");
                    }
                });
    }

    /** 本机蓝牙已配对的手表/手环型号（云端接口不返回设备型号，只能问系统） */
    private String bondedName() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31
                    && a.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return null;
            }
            android.bluetooth.BluetoothAdapter ba = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (ba == null) return null;
            java.util.Set<android.bluetooth.BluetoothDevice> set = ba.getBondedDevices();
            if (set == null || set.isEmpty()) return null;
            String[] wear = {"WATCH", "BAND", "AMAZFIT", "手表", "手环"};
            String[] other = {"MI", "REDMI", "XIAOMI"};
            String[] deny = {"耳机", "降噪", "音箱", "音响", "HEADPHONE", "HEADSET", "EARBUD",
                    "SPEAKER", "SOUNDBAR", "MOUSE", "KEYBOARD", "键盘", "鼠标", "手柄",
                    "GAMEPAD", "ROUTER", "路由器", "门锁", "电视", "TV"};
            java.util.List<String> hits = new java.util.ArrayList<String>();
            java.util.List<String> rest = new java.util.ArrayList<String>();
            for (android.bluetooth.BluetoothDevice d : set) {
                String n = d.getName();
                if (n == null || n.length() == 0) continue;
                String u = n.toUpperCase(java.util.Locale.US);
                boolean bad = false;
                for (String k : deny) if (u.contains(k)) { bad = true; break; }
                if (bad) continue;
                boolean isWear = false;
                for (String k : wear) if (u.contains(k)) { isWear = true; break; }
                java.util.List<String> target = null;
                if (isWear) target = hits;
                else {
                    for (String k : other) if (u.contains(k)) { target = rest; break; }
                }
                if (target == null) continue;
                if (!target.contains(n)) target.add(n);
            }
            java.util.List<String> names = new java.util.ArrayList<String>();
            names.addAll(hits);
            names.addAll(rest);
            if (names.isEmpty()) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < names.size() && i < 2; i++) {
                if (i > 0) sb.append(" · ");
                sb.append(names.get(i));
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private void build() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            a.runOnUiThread(new Runnable() {
                public void run() { build(); }
            });
            return;
        }
        body.removeAllViews();

        body.addView(MeCompose.createHeaderView(a, "我的", ""),
                new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---------- 账号管理（标题与其他 Compose 分区统一，堆叠手势暂留 View） ----------
        body.addView(MeCompose.createSectionView(a, "账号管理"),
                new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(accountStack());

        // ---------- 其余卡片：Compose + Kyant 玻璃 ----------
        syncActionState();
        body.addView(MeCompose.createView(a, uiState, this),
                new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        applySource();
    }

    /** 工作模式卡片 */
    private View modeCard() {
        LinearLayout c = card();
        c.addView(sourceRow());
        return c;
    }

    /** 工作模式：只显示当前模式，点开再切换 */
    private View sourceRow() {
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(2), 0, dp(2));

        TextView logo = Ui.tv(a, "模", 15, Color.WHITE, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(Ui.glassCircle(a, true));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.rightMargin = dp(11);
        head.addView(logo, lp);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        srcName = Ui.tv(a, "", 13.5f, Ui.TXT, true);
        col.addView(srcName);
        srcHint = Ui.tv(a, "", 11.5f, Ui.SUB, false);
        srcHint.setPadding(0, dp(2), dp(8), 0);
        srcHint.setLineSpacing(dp(1), 1f);
        col.addView(srcHint);
        head.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        srcSwitch = Ui.btn(a, "切换", false);
        head.addView(srcSwitch);
        head.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showModePicker(); }
        });
        return head;
    }

    /** 模式选择：点当前模式弹出来，选中即切 */
    private void showModePicker() {
        final int cur = Mode.get(a);
        java.util.List<DialogOption> options = new java.util.ArrayList<>();
        options.add(new DialogOption(String.valueOf(Mode.ROOT), "root 直连",
                "直读手机上的小米运动健康库，速度快、数据最全，轨迹逐点文件也在本机；要 root 授权"));
        options.add(new DialogOption(String.valueOf(Mode.CLOUD), "云端接入",
                "不用 root，登录小米账号就能读；手机没装小米运动健康也能用，但云端不是实时更新"));
        options.add(new DialogOption(String.valueOf(Mode.MIX), "root + 云端混合",
                "同一场数据自动选更新的来源，云端补本机没有的场次，本地轨迹文件优先保留"));
        AppDialogs.options(a, "切换工作模式", options, String.valueOf(cur),
                new OptionSelect() {
                    @Override public void select(String key) {
                        if (!(a instanceof MainActivity)) return;
                        try {
                            ((MainActivity) a).switchMode(Integer.parseInt(key));
                        } catch (NumberFormatException ignored) { }
                    }
                });
    }

    private View optRow(final int m, String title, String desc, int cur,
                        final android.app.Dialog[] holder) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(10), 0, dp(8));

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = Ui.tv(a, "●", 12, m == cur ? 0xFFFF7A2F : 0xFFC9CED8, false);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(17), ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.rightMargin = dp(2);
        head.addView(dot, dlp);
        head.addView(Ui.tv(a, title, 13.5f, Ui.TXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (m == cur) head.addView(Ui.tv(a, "正在用", 11.5f, 0xFFFF7A2F, false));
        r.addView(head);

        TextView t = Ui.tv(a, desc, 10.5f, Ui.SUB, false);
        t.setPadding(dp(19), dp(4), dp(2), 0);
        t.setLineSpacing(dp(2), 1f);
        r.addView(t);

        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
                if (a instanceof MainActivity) ((MainActivity) a).switchMode(m);
            }
        });
        return r;
    }

    private View gap(int h) {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }

    private LinearLayout card() {
        GlassCardLayout c = new GlassCardLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.glass(a, Ui.GLASS_HI, 16));
        c.setElevation(0);
        c.setPadding(dp(14), dp(13), dp(14), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, dp(4), 0);
        c.setLayoutParams(lp);
        return c;
    }

    private View row(String k, String v) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(5), 0, dp(5));
        r.addView(Ui.tv(a, k, 12, Ui.SUB, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(Ui.tv(a, v, 12, Ui.MID, false));
        return r;
    }

    private View row(String k, TextView v) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(5), 0, dp(5));
        r.addView(Ui.tv(a, k, 12, Ui.SUB, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(v);
        return r;
    }

    private View accountStack() {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(4), 0, dp(4), 0);

        CardStack stack = new CardStack(a);
        if (accountIndex < 0 || accountIndex > 1) accountIndex = 0;
        stack.index = accountIndex;
        stack.addView(MeCompose.createAccountCardView(a, uiState, this, true));
        stack.addView(MeCompose.createAccountCardView(a, uiState, this, false));
        stack.applyRest();
        wrap.addView(stack);

        accountDots = new LinearLayout(a);
        accountDots.setOrientation(LinearLayout.HORIZONTAL);
        accountDots.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp.topMargin = dp(2);
        accountDots.setLayoutParams(dp);
        for (int i = 0; i < 2; i++) {
            View dot = new View(a);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(6), dp(6));
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            dot.setLayoutParams(lp);
            accountDots.addView(dot);
        }
        updateAccountDots(accountIndex);
        wrap.addView(accountDots);
        return wrap;
    }

    private void updateAccountDots(int index) {
        if (accountDots == null) return;
        for (int i = 0; i < accountDots.getChildCount(); i++) {
            View d = accountDots.getChildAt(i);
            boolean on = i == index;
            d.setBackground(Ui.round(a, on ? Ui.PRIMARY : 0xFFD3D9E2, 0, 999));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) d.getLayoutParams();
            lp.width = dp(on ? 16 : 6);
            lp.height = dp(6);
            d.setLayoutParams(lp);
        }
    }

    private LinearLayout stackCard() {
        LinearLayout c = card();
        c.setBackground(Glass.stacked(dp(16)));
        return c;
    }

    private LinearLayout xiaomiCard() {
        LinearLayout c = stackCard();
        LinearLayout mi = new LinearLayout(a);
        mi.setOrientation(LinearLayout.HORIZONTAL);
        mi.setGravity(Gravity.CENTER_VERTICAL);
        mi.setPadding(0, dp(2), 0, dp(2));

        ImageView miLogo = Avatars.roundView(a, 40, 0xFFF07A2F);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(40), dp(40));
        mlp.rightMargin = dp(11);
        mi.addView(miLogo, mlp);
        Avatars.loadXiaomi(a, miLogo);

        LinearLayout miCol = new LinearLayout(a);
        miCol.setOrientation(LinearLayout.VERTICAL);
        miCol.addView(Ui.tv(a, "小米账号", 13.5f, Ui.TXT, true));
        miState = Ui.tv(a, CloudStore.has(a) ? "已登录 · 云端只读" : "未登录", 11.5f, Ui.SUB, false);
        miState.setPadding(0, dp(2), 0, 0);
        miCol.addView(miState);
        mi.addView(miCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        miBtn = Ui.btn(a, CloudStore.has(a) ? "管理" : "登录", false);
        miBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!CloudStore.has(a)) {
                    if (a instanceof MainActivity) ((MainActivity) a).relogin();
                    return;
                }
                LinearLayout body = new LinearLayout(a);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(Ui.dlgTitle(a, "小米账号"));
                body.addView(Ui.dlgBody(a, "云端只读，不会改账号里的任何数据。重新授权会再走一次登录；退出后云端历史要从头读。"));
                final android.app.Dialog[] holder = new android.app.Dialog[1];
                body.addView(Ui.btnRow(a, "重新授权", "退出登录",
                        new Runnable() { public void run() { holder[0].dismiss();
                            if (a instanceof MainActivity) ((MainActivity) a).relogin(); } },
                        new Runnable() { public void run() { holder[0].dismiss();
                            CloudStore.clear(a); Cache.clear(a); TrkCache.clear(a);
                            build();
                            if (a instanceof MainActivity) ((MainActivity) a).relogin(); } }));
                holder[0] = Ui.panel(a, body);
                holder[0].show();
            }
        });
        mi.addView(miBtn);
        c.addView(mi);
        return c;
    }

    private LinearLayout garminCard() {
        LinearLayout c = stackCard();
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(2), 0, dp(2));

        ImageView logo = Avatars.roundView(a, 40, 0xFF26A269);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(40), dp(40));
        llp.rightMargin = dp(11);
        head.addView(logo, llp);
        Avatars.loadGarmin(a, logo);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.tv(a, "Garmin Connect（中国区）", 13.5f, Ui.TXT, true));
        boolean signed = Garm.hasToken(a) || Garm.canAutoLogin(a);
        boolean live = Garm.hasToken(a) && Garm.tokenValid(a);
        garminState = Ui.tv(a, !signed ? "未登录"
                : (live ? "已登录 · 可直接上传" : "已登录 · 过期自动续期"),
                11.5f, Ui.SUB, false);
        garminState.setPadding(0, dp(2), 0, 0);
        col.addView(garminState);
        head.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        garminBtn = Ui.btn(a, signed ? "账号管理" : "登录", false);
        garminBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                GarmUi.menu(a, new Runnable() {
                    public void run() {
                        refreshAccount();
                        if (MePage.this.onChanged != null) MePage.this.onChanged.run();
                        if (a instanceof MainActivity && Garm.tokenValid(a)) ((MainActivity) a).syncWeightNow();
                    }
                });
            }
        });
        head.addView(garminBtn);
        c.addView(head);
        return c;
    }

    private View divider() {
        View v = new View(a);
        v.setBackgroundColor(0x14000000);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    private View deviceCard() {
        LinearLayout c = card();
        LinearLayout rowWrap = new LinearLayout(a);
        rowWrap.setOrientation(LinearLayout.HORIZONTAL);

        WatchArt deviceGlyph = new WatchArt(a, DeviceArt.isBand(deviceName));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(62), dp(82));
        alp.rightMargin = dp(14);
        deviceGlyph.setLayoutParams(alp);
        rowWrap.addView(deviceGlyph);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.tv(a, deviceName, 15, Ui.TXT, true);
        col.addView(name);
        LinearLayout live = new LinearLayout(a);
        live.setOrientation(LinearLayout.HORIZONTAL);
        live.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(a);
        dot.setBackground(Ui.round(a, 0xFF2AA45C, 0, 999));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dlp.rightMargin = dp(5);
        live.addView(dot, dlp);
        srcTag = Ui.tv(a, sourceTag(), 11, 0xFF2AA45C, false);
        live.addView(srcTag);
        live.setPadding(0, dp(4), 0, dp(3));
        col.addView(live);
        syncText = Ui.tv(a, "最后同步：—", 11.5f, Ui.SUB, false);
        col.addView(syncText);
        rowWrap.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c.addView(rowWrap);

        c.addView(sp());
        srcFrom = Ui.tv(a, sourceFrom(), 12, Ui.MID, false);
        c.addView(row("数据来源", srcFrom));
        countText = Ui.tv(a, "", 11.5f, Ui.SUB, false);
        countText.setPadding(0, dp(8), 0, 0);
        c.addView(countText);
        return c;
    }

    /** 「最近称重 X kg · 已推送/未推送」；点一下可立即再推 */
    private String weightStateText() {
        Health h = Cache.readHealth(a);
        if (h == null || !h.hasWeight || h.kg <= 0 || h.weightTs <= 0) return "还没读到称重记录";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm");
        String when = f.format(new java.util.Date(h.weightTs * 1000L));
        long done = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                .getLong("weightSyncedTs", 0);
        String tag = h.weightTs <= done ? "已推送" : "未推送";
        String kg = String.format(java.util.Locale.US, "%.1f", h.kg);
        return "最近称重 " + when + " · " + kg + " kg · " + tag + "（点这里立即再推一次）";
    }

    /** 自动上传运动记录的状态行 */
    private String garmUploadText() {
        if (!Garm.hasToken(a) && !Garm.canAutoLogin(a)) {
            return "未登录佳明，登录后新运动会自动上传";
        }
        long ts = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                .getLong("garmTs", 0);
        if (ts <= 0) return "还没上传过 · 下一场新运动自动上传（点这里立即补传）";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm");
        return "已自动上传至 " + f.format(new java.util.Date(ts)) + "（点这里立即补传）";
    }

    private View syncCard() {
        LinearLayout c = card();
        cacheText = Ui.tv(a, "", 11.5f, Ui.SUB, false);
        cacheText.setPadding(0, 0, 0, dp(11));
        c.addView(cacheText);
        c.addView(divider());

        // 自动同步到佳明（佳明只接受体重类数据的第三方写入）
        LinearLayout autoRow = new LinearLayout(a);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.setPadding(0, dp(11), 0, 0);
        autoRow.addView(Ui.tv(a, "自动同步体重体脂到佳明", 13, Ui.TXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean autoOn = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                .getBoolean("autoWeight", false);
        Ui.Toggle tg = Ui.toggle(a, autoOn, new Ui.ToggleListener() {
            public void onToggle(boolean on) {
                a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE).edit()
                        .putBoolean("autoWeight", on).apply();
                if (on && a instanceof MainActivity) ((MainActivity) a).syncWeightNow();
            }
        });
        autoRow.addView(tg, new LinearLayout.LayoutParams(dp(44), dp(26)));
        c.addView(autoRow);

        // 自动上传运动记录到佳明
        LinearLayout autoRunRow = new LinearLayout(a);
        autoRunRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRunRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRunRow.setPadding(0, dp(13), 0, 0);
        autoRunRow.addView(Ui.tv(a, "自动上传运动到佳明", 13, Ui.TXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean arOn = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                .getBoolean("garmAuto", true);
        Ui.Toggle tg2 = Ui.toggle(a, arOn, new Ui.ToggleListener() {
            public void onToggle(boolean on) {
                a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE).edit()
                        .putBoolean("garmAuto", on).apply();
                if (on && a instanceof MainActivity) ((MainActivity) a).autoUploadNow();
            }
        });
        autoRunRow.addView(tg2, new LinearLayout.LayoutParams(dp(44), dp(26)));
        c.addView(autoRunRow);

        garmUpState = Ui.tv(a, garmUploadText(), 11.5f, Ui.SUB, false);
        garmUpState.setPadding(0, dp(6), 0, dp(3));
        garmUpState.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (a instanceof MainActivity) ((MainActivity) a).autoUploadNow();
            }
        });
        c.addView(garmUpState);

        // 最近一次称重与推送状态；点一下立即再推一次
        final TextView wState = Ui.tv(a, weightStateText(), 11.5f, Ui.SUB, false);
        wState.setPadding(0, dp(2), 0, dp(13));
        wState.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (a instanceof MainActivity) ((MainActivity) a).syncWeightNow();
            }
        });
        c.addView(wState);
        c.addView(divider());

        // 功率用的体重：库里按运动时间就近取，没有称重记录时用这里手填的值
        LinearLayout kgRow = new LinearLayout(a);
        kgRow.setOrientation(LinearLayout.HORIZONTAL);
        kgRow.setGravity(Gravity.CENTER_VERTICAL);
        kgRow.setPadding(0, dp(12), 0, dp(13));
        kgRow.addView(Ui.tv(a, "功率体重", 13, Ui.TXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final float mk0 = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                .getFloat("manualKg", 0f);
        final TextView kgVal = Ui.tv(a, mk0 > 0
                ? String.format(java.util.Locale.US, "手动 %.1f kg", mk0) : "按称重记录", 11.5f, Ui.SUB, false);
        kgRow.addView(kgVal);
        kgRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                LinearLayout body = new LinearLayout(a);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(Ui.dlgTitle(a, "手动体重"));
                body.addView(Ui.dlgBody(a, "有称重记录时按运动时间取最近一次，这里的值只在库里一条称重都没有时用。留空即清除。"));
                final android.widget.EditText et = Ui.field(a, "kg，例如 58.3");
                float cur = a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE)
                        .getFloat("manualKg", 0f);
                if (cur > 0) et.setText(String.format(java.util.Locale.US, "%.1f", cur));
                android.widget.LinearLayout.LayoutParams flp = new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                flp.topMargin = dp(10);
                body.addView(et, flp);
                final android.app.Dialog[] holder = new android.app.Dialog[1];
                body.addView(Ui.btnRow(a, "取消", "保存",
                        new Runnable() { public void run() { holder[0].dismiss(); } },
                        new Runnable() {
                            public void run() {
                                holder[0].dismiss();
                                double kg = 0;
                                try { kg = Double.parseDouble(et.getText().toString().trim()); }
                                catch (Exception ignored) { }
                                if (kg < 20 || kg > 300) kg = 0;
                                a.getSharedPreferences("mfit", android.content.Context.MODE_PRIVATE).edit()
                                        .putFloat("manualKg", (float) kg).apply();
                                Weight.reset();
                                kgVal.setText(kg > 0
                                        ? String.format(java.util.Locale.US, "手动 %.1f kg", kg) : "按称重记录");
                            }
                        }));
                holder[0] = Ui.panel(a, body);
                holder[0].show();
            }
        });
        c.addView(kgRow);

        c.addView(divider());

        LinearLayout btns = new LinearLayout(a);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(13), 0, 0);
        TextView full = Ui.btn(a, "同步全量数据", false);
        TextView clear = Ui.btn(a, "清除缓存", false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        blp.rightMargin = dp(8);
        full.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                LinearLayout body = new LinearLayout(a);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(Ui.dlgTitle(a, "同步全量数据"));
                body.addView(Ui.dlgBody(a, "会重新向云端拉全部历史与汇总，场次多时需要一会儿，期间可以继续用。"));
                final android.app.Dialog[] holder = new android.app.Dialog[1];
                body.addView(Ui.btnRow(a, "取消", "继续",
                        new Runnable() { public void run() { holder[0].dismiss(); } },
                        new Runnable() {
                            public void run() {
                                holder[0].dismiss();
                                if (a instanceof MainActivity) ((MainActivity) a).syncFull();
                            }
                        }));
                holder[0] = Ui.panel(a, body);
                holder[0].show();
            }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Cache.clear(a);
                TrkCache.clear(a);
                refreshStats(0, 0, 0, "");
                Toast.makeText(a, "缓存已清除，下次启动会重新读库", Toast.LENGTH_SHORT).show();
            }
        });
        btns.addView(full, blp);
        btns.addView(clear, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c.addView(btns);
        return c;
    }

    private View aboutCard() {
        LinearLayout c = card();
        String ver = "—";
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            ver = pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception ignored) { }
        c.addView(row("版本", ver));
        c.addView(row("包名", a.getPackageName()));
        c.addView(row("作者", "涵星之辰"));
        return c;
    }

    private View sp() {
        View v = new View(a);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(9)));
        return v;
    }

    /** 列表/健康数据刷新后回填 */
    public void refreshStats(final int runs, final double km, final int devices, final String lastSync) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            a.runOnUiThread(new Runnable() {
                public void run() { refreshStats(runs, km, devices, lastSync); }
            });
            return;
        }
        uiState.setCountText("已读到 " + runs + " 场运动 · " + String.format("%.2f", km)
                + " km · " + devices + " 台设备");
        uiState.setSyncText("最后同步：" + (lastSync == null || lastSync.length() == 0 ? "—" : lastSync));
        uiState.setUploadText(garmUploadText());
        uiState.setWeightText(weightStateText());
        long stamp = Cache.healthStamp(a);
        if (stamp <= 0) {
            uiState.setCacheText("本地缓存：还没有");
        } else {
            uiState.setCacheText("本地缓存：" + stampText(stamp)
                    + (TrkCache.count(a) > 0 ? " · 轨迹文件 " + TrkCache.count(a) / 2 + " 场在本机" : "")
                    + " · 已启用自动同步");
        }
    }

    private static String stampText(long ts) {
        long d = System.currentTimeMillis() / 1000L - ts;
        if (d < 60) return "刚刚";
        if (d < 3600) return d / 60 + " 分钟前";
        if (d < 86400) return d / 3600 + " 小时前";
        return d / 86400 + " 天前";
    }

    /** MainActivity 读到数据后回填：实际用的是哪个源 */
    public void setSourceMode(int mode, boolean unused) {
        srcMode = mode;
        applySource();
    }

    private String sourceTag() {
        if (srcMode == Mode.CLOUD) return "云端数据源";
        if (srcMode == Mode.MIX) return "本机 + 云端";
        return "本机数据库";
    }

    private String sourceFrom() {
        if (srcMode == Mode.CLOUD) return "小米健康云 · 只读";
        if (srcMode == Mode.MIX) return "本机数据库 + 小米健康云";
        return "本机数据库 · root 直读";
    }

    /** 按当前数据源刷新文案（重建页面后也要调一次） */
    private void applySource() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            a.runOnUiThread(new Runnable() {
                public void run() { applySource(); }
            });
            return;
        }
        int pick = Mode.get(a);
        int show = pick == Mode.AUTO ? srcMode : pick;
        boolean cloudOn = CloudStore.has(a);
        uiState.setModeName(Mode.name(show));
        if (show == Mode.ROOT) {
            uiState.setModeHint("直读本机数据库，速度快、轨迹全");
        } else if (show == Mode.CLOUD) {
            uiState.setModeHint(cloudOn
                    ? "小米健康云只读，不需要 root"
                    : "还没登录，点「切换」后登录");
        } else {
            uiState.setModeHint("本地为主，云端补齐");
        }
        uiState.setSourceTag(sourceTag());
        uiState.setSourceFrom(sourceFrom());
        syncAccountState();
        if (srcBtns != null) srcBtns.setVisibility(View.GONE);
        if (miState != null) {
            miState.setText(cloudOn ? "已登录 · 云端只读" : "未登录");
            miState.setTextColor(cloudOn ? 0xFF2E9E5B : Ui.SUB);
        }
        if (miBtn != null) miBtn.setText(cloudOn ? "管理" : "登录");
        if (srcTag != null) srcTag.setText(sourceTag());
        if (srcFrom != null) srcFrom.setText(sourceFrom());
    }

    public void refreshAccount() {
        syncAccountState();
    }

    public void setDeviceName(String n) {
        if (n != null && n.length() > 0 && !n.equals(deviceName)) {
            deviceName = n;
            build();
        }
    }

    /** 账号堆叠卡片：上下跟手滑动，相邻卡片在底部露出一层 */
    private class CardStack extends FrameLayout {
        private final int peek;
        private final int slop;
        private int index;
        private float downX, downY, dragY;
        private ValueAnimator animator;

        CardStack(Activity context) {
            super(context);
            peek = dp(10);
            slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
            setClipChildren(false);
            setClipToPadding(false);
            setChildrenDrawingOrderEnabled(true);
            setClickable(true);
            setPadding(0, 0, 0, dp(13));
        }

        void applyRest() {
            if (animator != null) animator.cancel();
            int n = getChildCount();
            for (int i = 0; i < n; i++) {
                View v = getChildAt(i);
                v.animate().cancel();
                v.setScaleX(1f);
                v.setScaleY(1f);
                if (i == index) {
                    v.setAlpha(1f);
                    v.setTranslationY(0f);
                    v.setElevation(0f);
                    v.setTranslationZ(0f);
                } else if (i == index + 1) {
                    v.setAlpha(0.62f);
                    v.setTranslationY(peek);
                    v.setScaleX(0.955f);
                    v.setScaleY(0.955f);
                    v.setElevation(0f);
                    v.setTranslationZ(0f);
                } else {
                    v.setAlpha(0f);
                    v.setTranslationY(0f);
                    v.setScaleX(0.955f);
                    v.setScaleY(0.955f);
                    v.setElevation(0f);
                    v.setTranslationZ(0f);
                }
            }
            // 切换 index 后必须强制父容器重建硬件显示列表，否则子 View 位移更新了，绘制顺序仍可能停留在上一张卡。
            invalidate();
        }

        private int cardHeight() {
            return Math.max(1, getHeight() - getPaddingBottom());
        }

        @Override
        protected int getChildDrawingOrder(int childCount, int i) {
            if (childCount != 2) return i;
            int top = index == 1 ? 1 : 0;
            if (i == childCount - 1) return top;
            return top == 0 ? 1 : 0;
        }

        private PullRoot pullRoot() {
            android.view.ViewParent p = getParent();
            while (p != null) {
                if (p instanceof PullRoot) return (PullRoot) p;
                p = p.getParent();
            }
            return null;
        }

        private void applyDrag() {
            int n = getChildCount();
            float h = cardHeight();
            float p = Math.max(0f, Math.min(1f, Math.abs(dragY) / h));
            for (int i = 0; i < n; i++) {
                View v = getChildAt(i);
                if (i == index) {
                    v.setTranslationY(dragY);
                    float s = 1f - 0.035f * p;
                    v.setScaleX(s);
                    v.setScaleY(s);
                    v.setAlpha(1f - 0.12f * p);
                    v.setElevation(0f);
                    v.setTranslationZ(0f);
                } else if (dragY < 0 && i == index + 1) {
                    v.setTranslationY(peek * (1f - p));
                    float s = 0.955f + 0.045f * p;
                    v.setScaleX(s);
                    v.setScaleY(s);
                    v.setAlpha(0.62f + 0.38f * p);
                    v.setElevation(0f);
                    v.setTranslationZ(0f);
                } else if (dragY > 0 && i == index - 1) {
                    float s = 0.955f + 0.045f * p;
                    v.setTranslationY(0f);
                    v.setScaleX(s);
                    v.setScaleY(s);
                    v.setAlpha(0.62f + 0.38f * p);
                    v.setElevation(0f);
                    v.setTranslationZ(0f);
                } else if (i != index) {
                    v.setAlpha(0f);
                }
            }
        }

        private void settle() {
            int n = getChildCount();
            float h = cardHeight();
            int target = index;
            float end = 0f;
            if (dragY < -h * 0.16f && index < n - 1) {
                target = index + 1;
                end = -h;
            } else if (dragY > h * 0.16f && index > 0) {
                target = index - 1;
                end = h;
            }

            if (animator != null) animator.cancel();
            final int next = target;
            animator = ValueAnimator.ofFloat(dragY, end);
            animator.setDuration(280);
            animator.setInterpolator(new android.view.animation.PathInterpolator(0.22f, 0.72f, 0.24f, 1f));
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(ValueAnimator animation) {
                    dragY = (Float) animation.getAnimatedValue();
                    applyDrag();
                }
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    if (next != index) {
                        index = next;
                        accountIndex = next;
                        a.getSharedPreferences("mfit", Activity.MODE_PRIVATE).edit()
                                .putInt("accountIndex", next).apply();
                        updateAccountDots(next);
                    }
                    dragY = 0f;
                    applyRest();
                }
            });
            animator.start();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    if (animator != null) animator.cancel();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    PullRoot root = pullRoot();
                    if (root != null) root.setGestureExcluded(true);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    boolean vertical = Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx);
                    if (vertical) getParent().requestDisallowInterceptTouchEvent(true);
                    return vertical;
                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    dragY = event.getY() - downY;
                    if ((index == 0 && dragY > 0)
                            || (index == getChildCount() - 1 && dragY < 0)) {
                        dragY *= 0.28f;
                    }
                    applyDrag();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    PullRoot root = pullRoot();
                    if (root != null) root.setGestureExcluded(false);
                    settle();
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }
    }

    /** 设备简略矢量图：手环是长胶囊，手表是圆角方盘，不使用商品照片。 */
    static class WatchArt extends View {
        private final boolean band;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);

        WatchArt(android.content.Context a, boolean isBand) {
            super(a);
            band = isBand;
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            accent.setStyle(Paint.Style.STROKE);
            accent.setStrokeCap(Paint.Cap.ROUND);
            accent.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f;
            float line = Math.max(2f, w * 0.045f);
            stroke.setStrokeWidth(line);
            accent.setStrokeWidth(line * 0.82f);

            fill.setColor(0x1426384A);
            stroke.setColor(0x73465468);

            if (band) {
                float strapW = w * 0.34f;
                cv.drawRoundRect(new RectF(cx - strapW / 2, 0, cx + strapW / 2, h * 0.34f),
                        w * 0.12f, w * 0.12f, fill);
                cv.drawRoundRect(new RectF(cx - strapW / 2, h * 0.66f, cx + strapW / 2, h),
                        w * 0.12f, w * 0.12f, fill);

                RectF body = new RectF(w * 0.18f, h * 0.25f, w * 0.82f, h * 0.75f);
                cv.drawRoundRect(body, w * 0.24f, w * 0.24f, fill);
                cv.drawRoundRect(body, w * 0.24f, w * 0.24f, stroke);

                accent.setColor(0xFFFF7A2F);
                float y = body.centerY();
                cv.drawLine(body.left + w * 0.14f, y, body.right - w * 0.14f, y, accent);
                accent.setColor(0x80465468);
                cv.drawLine(body.centerX() - w * 0.10f, body.top + h * 0.10f,
                        body.centerX() + w * 0.10f, body.top + h * 0.10f, accent);
            } else {
                float strapW = w * 0.38f;
                cv.drawRoundRect(new RectF(cx - strapW / 2, 0, cx + strapW / 2, h * 0.31f),
                        w * 0.10f, w * 0.10f, fill);
                cv.drawRoundRect(new RectF(cx - strapW / 2, h * 0.69f, cx + strapW / 2, h),
                        w * 0.10f, w * 0.10f, fill);

                RectF body = new RectF(w * 0.12f, h * 0.22f, w * 0.88f, h * 0.78f);
                cv.drawRoundRect(body, w * 0.20f, w * 0.20f, fill);
                cv.drawRoundRect(body, w * 0.20f, w * 0.20f, stroke);

                fill.setColor(0x22FF7A2F);
                RectF screen = new RectF(body.left + w * 0.10f, body.top + h * 0.10f,
                        body.right - w * 0.10f, body.bottom - h * 0.10f);
                cv.drawRoundRect(screen, w * 0.13f, w * 0.13f, fill);

                accent.setColor(0xFFFF7A2F);
                android.graphics.Path path = new android.graphics.Path();
                float y0 = screen.centerY();
                path.moveTo(screen.left + w * 0.08f, y0);
                path.lineTo(screen.left + w * 0.20f, y0);
                path.lineTo(screen.left + w * 0.27f, y0 - h * 0.025f);
                path.lineTo(screen.left + w * 0.34f, y0 + h * 0.035f);
                path.lineTo(screen.left + w * 0.41f, y0 - h * 0.045f);
                path.lineTo(screen.left + w * 0.48f, y0);
                path.lineTo(screen.right - w * 0.08f, y0);
                cv.drawPath(path, accent);

                fill.setColor(0x73465468);
                cv.drawRoundRect(new RectF(body.right - line * 0.2f, h * 0.42f,
                        body.right + w * 0.055f, h * 0.58f), w * 0.03f, w * 0.03f, fill);
            }
        }
    }
}
