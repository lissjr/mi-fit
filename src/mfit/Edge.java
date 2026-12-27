package com.hanxing.mifit;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 沉浸式窗口与宽屏布局：
 * 内容铺到系统栏下面，顶栏/底栏自己吸收 insets；横屏时把主内容收成分栏宽度。
 */
public class Edge {

    private static final int COLUMN_MAX_DP = 720;

    public static void setup(final Activity a, final View root, final View header, final View bottomBar) {
        setup(a, root, header, bottomBar, null);
    }

    /** header2 是二级页的顶栏（比如「全部记录」列表页），同样吸收状态栏高度 */
    public static void setup(final Activity a, final View root, final View header,
                             final View bottomBar, final View header2) {
        final Window w = a.getWindow();
        edgeToEdge(w);

        final int hL = header.getPaddingLeft(), hT = header.getPaddingTop();
        final int hR = header.getPaddingRight(), hB = header.getPaddingBottom();
        final int bL = bottomBar.getPaddingLeft(), bT = bottomBar.getPaddingTop();
        final int bR = bottomBar.getPaddingRight(), bB = bottomBar.getPaddingBottom();
        final int sT = header2 == null ? 0 : header2.getPaddingTop();
        final int sB = header2 == null ? 0 : header2.getPaddingBottom();

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    top = insets.getInsets(WindowInsets.Type.statusBars()
                            | WindowInsets.Type.displayCutout()).top;
                    // 手势导航下 navigationBars bottom 可能为 0，内容自然铺到底；三键导航才留高度。
                    bottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                if (top < 0) top = 0;
                if (bottom < 0) bottom = 0;
                header.setPadding(hL, hT + top, hR, hB);
                bottomBar.setPadding(bL, bT, bR, bB + bottom);
                if (header2 != null) header2.setPadding(header2.getPaddingLeft(), sT + top,
                        header2.getPaddingRight(), sB);
                return insets;
            }
        });
        root.requestApplyInsets();
        root.post(new Runnable() {
            public void run() { root.requestApplyInsets(); }
        });
    }

    /** 只有顶部标题、没有悬浮底栏的页面，如登录页。 */
    public static void setupSimple(final Activity a, final View root, final View header) {
        final Window w = a.getWindow();
        edgeToEdge(w);
        final int hL = header.getPaddingLeft(), hT = header.getPaddingTop();
        final int hR = header.getPaddingRight(), hB = header.getPaddingBottom();
        final int rL = root.getPaddingLeft(), rT = root.getPaddingTop();
        final int rR = root.getPaddingRight(), rB = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    top = insets.getInsets(WindowInsets.Type.statusBars()
                            | WindowInsets.Type.displayCutout()).top;
                    bottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                header.setPadding(hL, hT + Math.max(0, top), hR, hB);
                root.setPadding(rL, rT, rR, rB + Math.max(0, bottom));
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    /** Dialog 独立窗口也要 edge-to-edge，否则弹窗前 Activity 的沉浸状态会被系统窗背景打断。 */
    public static void styleDialog(final Dialog dialog, final View host) {
        if (dialog == null || dialog.getWindow() == null) return;
        final Window w = dialog.getWindow();
        edgeToEdge(w);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            } catch (Throwable ignored) {
            }
        }

        if (host != null) {
            final int padL = host.getPaddingLeft();
            final int padR = host.getPaddingRight();
            final int padBase = Ui.dp(host.getContext(), 12);
            host.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    int top = 0, bottom = 0;
                    if (Build.VERSION.SDK_INT >= 30) {
                        top = insets.getInsets(WindowInsets.Type.statusBars()
                                | WindowInsets.Type.displayCutout()).top;
                        bottom = Math.max(
                                insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                                insets.getInsets(WindowInsets.Type.ime()).bottom);
                    } else {
                        top = insets.getSystemWindowInsetTop();
                        bottom = insets.getSystemWindowInsetBottom();
                    }
                    host.setPadding(padL, Math.max(padBase, top + padBase),
                            padR, Math.max(padBase, bottom + padBase));
                    return insets;
                }
            });
            host.requestApplyInsets();
        }
    }

    /** 只有一个根容器的页面使用。 */
    public static void applyColumnWidth(Activity a, View content) {
        applyColumnWidth(a, content, null);
    }

    /** 横屏/宽屏时把主内容和悬浮底栏收成同一居中列，避免卡片和导航被拉成超长横条。 */
    public static void applyColumnWidth(Activity a, View content, View bottomBar) {
        int maxWidth = Ui.dp(a, COLUMN_MAX_DP);
        int width = Math.min(a.getResources().getDisplayMetrics().widthPixels, maxWidth);
        applyWidth(content, width, Gravity.CENTER_HORIZONTAL);
        applyWidth(bottomBar, width, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    }

    private static void applyWidth(View v, int width, int gravity) {
        if (v == null) return;
        ViewGroup.LayoutParams raw = v.getLayoutParams();
        if (raw == null) return;
        FrameLayout.LayoutParams fp;
        if (raw instanceof FrameLayout.LayoutParams) {
            fp = (FrameLayout.LayoutParams) raw;
        } else {
            fp = new FrameLayout.LayoutParams(raw);
        }
        if (fp.width != width) fp.width = width;
        fp.gravity = gravity;
        v.setLayoutParams(fp);
    }

    private static void edgeToEdge(Window w) {
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(mask, mask);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            w.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        }

        if (Build.VERSION.SDK_INT >= 30) {
            w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        }
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
    }
}
