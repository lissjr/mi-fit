package com.hanxing.mifit;

import android.content.Context;

/** 数据接入模式：root 直读 / 云端接入 / 两者混合（AUTO = 有 root 就直读，没有就走云端） */
public class Mode {

    public static final int AUTO = 0;
    public static final int ROOT = 1;
    public static final int CLOUD = 2;
    public static final int MIX = 3;

    private static android.content.SharedPreferences sp(Context c) {
        return c.getSharedPreferences("mfit", Context.MODE_PRIVATE);
    }

    public static int get(Context c) {
        return sp(c).getInt("mode", AUTO);
    }

    public static void set(Context c, int m) {
        sp(c).edit().putInt("mode", m).apply();
    }

    public static String name(int m) {
        switch (m) {
            case ROOT: return "root 直连";
            case CLOUD: return "云端接入";
            case MIX: return "root + 云端混合";
            default: return "自动";
        }
    }

    /** 云端最近一次成功读取的时间（毫秒） */
    public static long lastCloud(Context c) {
        return sp(c).getLong("cloudAt", 0);
    }

    public static void markCloud(Context c) {
        sp(c).edit().putLong("cloudAt", System.currentTimeMillis()).apply();
    }
}
