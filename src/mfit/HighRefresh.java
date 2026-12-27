package com.hanxing.mifit;

import android.app.Activity;
import android.app.Dialog;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import java.lang.reflect.Method;

/**
 * 高刷适配。
 *
 * Android 15+ 引入 ARR：即使屏幕当前是 120Hz，普通 View 默认也只投 NORMAL/60。
 * 旧的 preferredDisplayModeId 只选择显示模式，不能替代 View 的帧率投票。
 * 这里通过反射调用 API 35+ 的 setRequestedFrameRate，避免使用高版本 SDK 编译。
 */
final class HighRefresh {

    private static Method sSetViewFrameRate;
    private static Method sSetPowerBalanced;
    private static Method sSetTouchBoost;
    private static boolean sReflectionChecked;
    private static boolean sAvailable;
    private static boolean sLoggedRequest;

    private HighRefresh() {}

    static void apply(Activity activity) {
        if (activity == null) return;
        Window window = activity.getWindow();
        if (window == null) return;

        applyDisplayMode(window);
        applyWindowPolicy(window);

        final View decor = window.getDecorView();
        if (decor != null) {
            decor.post(new Runnable() {
                @Override public void run() {
                    requestTree(decor);
                }
            });
        }
    }

    static void applyDialog(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        final Window window = dialog.getWindow();
        applyWindowPolicy(window);
        final View decor = window.getDecorView();
        if (decor != null) {
            decor.post(new Runnable() {
                @Override public void run() { requestTree(decor); }
            });
        }
    }

    static void requestTree(View view) {
        if (view == null) return;
        request(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                requestTree(group.getChildAt(i));
            }
        }
    }

    static void request(View view) {
        if (view == null || !frameRateApiAvailable()) return;
        try {
            sSetViewFrameRate.invoke(view, 120f);
            if (!sLoggedRequest) {
                sLoggedRequest = true;
                Lg.i("HighRefresh", "requested 120fps on " + view.getClass().getName());
            }
        } catch (Throwable t) {
            if (!sLoggedRequest) {
                sLoggedRequest = true;
                Lg.w("HighRefresh", "request frame rate failed", t);
            }
        }
    }

    private static void applyDisplayMode(Window window) {
        try {
            Display display = window.getWindowManager().getDefaultDisplay();
            if (display == null) return;

            Display.Mode current = display.getMode();
            Display.Mode best = current;
            Display.Mode[] modes = display.getSupportedModes();
            if (modes != null) {
                for (Display.Mode mode : modes) {
                    if (mode.getPhysicalWidth() != current.getPhysicalWidth()
                            || mode.getPhysicalHeight() != current.getPhysicalHeight()) {
                        continue;
                    }
                    if (mode.getRefreshRate() > best.getRefreshRate() + 0.5f) {
                        best = mode;
                    }
                }
            }

            WindowManager.LayoutParams lp = window.getAttributes();
            if (best != null) {
                if (best.getModeId() > 0) {
                    lp.preferredDisplayModeId = best.getModeId();
                }
                lp.preferredRefreshRate = best.getRefreshRate();
                window.setAttributes(lp);
                Lg.i("HighRefresh", "display mode=" + best.getModeId()
                        + " fps=" + best.getRefreshRate());
            }
        } catch (Throwable t) {
            Lg.w("HighRefresh", "display mode failed", t);
        }
    }

    private static void applyWindowPolicy(Window window) {
        try {
            if (!sReflectionChecked) {
                sReflectionChecked = true;
                try {
                    sSetViewFrameRate = View.class.getMethod("setRequestedFrameRate", float.class);
                    sSetPowerBalanced = Window.class.getMethod(
                            "setFrameRatePowerSavingsBalanced", boolean.class);
                    sSetTouchBoost = Window.class.getMethod(
                            "setFrameRateBoostOnTouchEnabled", boolean.class);
                    sAvailable = true;
                    Lg.i("HighRefresh", "frame rate APIs available");
                } catch (Throwable t) {
                    sAvailable = false;
                    Lg.w("HighRefresh", "frame rate APIs unavailable", t);
                }
            }

            if (sSetPowerBalanced != null) {
                sSetPowerBalanced.invoke(window, false);
            }
            if (sSetTouchBoost != null) {
                sSetTouchBoost.invoke(window, true);
            }
        } catch (Throwable t) {
            Lg.w("HighRefresh", "window policy failed", t);
        }
    }

    private static boolean frameRateApiAvailable() {
        if (!sReflectionChecked) {
            // 触发一次 Window 策略初始化，完成反射探测。
            sReflectionChecked = true;
            try {
                sSetViewFrameRate = View.class.getMethod("setRequestedFrameRate", float.class);
                sSetPowerBalanced = Window.class.getMethod(
                        "setFrameRatePowerSavingsBalanced", boolean.class);
                sSetTouchBoost = Window.class.getMethod(
                        "setFrameRateBoostOnTouchEnabled", boolean.class);
                sAvailable = true;
            } catch (Throwable t) {
                sAvailable = false;
            }
        }
        return sAvailable && sSetViewFrameRate != null;
    }
}
