package com.hanxing.mifit;

/**
 * Java View 与 Compose 底栏共用的玻璃视觉令牌。
 * 真实模糊/折射只用于悬浮层；普通卡片受列表性能限制使用同色板、描边和高光模拟。
 */
public final class GlassTokens {
    public static final int SURFACE_TOP = 0xB8F8FCFF;
    public static final int SURFACE_BOTTOM = 0x9EDCE9F3;
    public static final int EDGE_TOP = 0xD9FFFFFF;
    public static final int EDGE_BOTTOM = 0x2E26384A;

    public static final int NAV_SURFACE = 0x73F7FBFF;
    public static final int ACCENT = 0xFFF07A2F;

    private GlassTokens() {
    }
}
