package com.hanxing.mifit;

/**
 * 统一日志出口。发布版整体静默，避免把用户账号、同步码、接口细节写进 logcat。
 * 需要排查问题时把 ON 改成 true 重新打包即可。
 */
public final class Lg {

    public static final boolean ON = false;

    private Lg() {
    }

    public static void d(String tag, String msg) {
        if (ON) android.util.Log.d(tag, msg);
    }

    public static void d(String tag, String msg, Throwable tr) {
        if (ON) android.util.Log.d(tag, msg, tr);
    }

    public static void i(String tag, String msg) {
        if (ON) android.util.Log.i(tag, msg);
    }

    public static void i(String tag, String msg, Throwable tr) {
        if (ON) android.util.Log.i(tag, msg, tr);
    }

    public static void w(String tag, String msg) {
        if (ON) android.util.Log.w(tag, msg);
    }

    public static void w(String tag, String msg, Throwable tr) {
        if (ON) android.util.Log.w(tag, msg, tr);
    }

    public static void w(String tag, Throwable tr) {
        if (ON) android.util.Log.w(tag, tr);
    }

    public static void e(String tag, String msg) {
        if (ON) android.util.Log.e(tag, msg);
    }

    public static void e(String tag, String msg, Throwable tr) {
        if (ON) android.util.Log.e(tag, msg, tr);
    }

    public static void v(String tag, String msg) {
        if (ON) android.util.Log.v(tag, msg);
    }

    public static void v(String tag, String msg, Throwable tr) {
        if (ON) android.util.Log.v(tag, msg, tr);
    }
}
