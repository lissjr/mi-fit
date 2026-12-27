package com.hanxing.mifit;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 液态玻璃材质（参考 iOS 26 Liquid Glass 的观感，用纯 Canvas 画出来）：
 * 半透明渐变底 + 顶部镜面高光带 + 底部内阴影 + 渐变描边，
 * 边缘上亮下暗，形成"有厚度、会反光"的玻璃片。
 */
public class Glass extends Drawable {

    public static final int TONE_NORMAL = 0;
    public static final int TONE_ORANGE = 1;
    public static final int TONE_STACK = 2;
    public static final int TONE_DIALOG = 3;
    public static final int TONE_BAR = 4;
    public static final int TONE_CIRCLE = 5;

    private final float radius;
    private final int tone;
    private final int topColor, bottomColor;
    private final int edgeTop, edgeBottom;

    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGloss = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pAmbientCool = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pAmbientWarm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path edgePath = new Path();
    private final RectF rect = new RectF();
    private int w, h;

    private Glass(float radiusPx, int topColor, int bottomColor, int edgeTop, int edgeBottom) {
        this(radiusPx, TONE_NORMAL, topColor, bottomColor, edgeTop, edgeBottom);
    }

    private Glass(float radiusPx, int tone, int topColor, int bottomColor, int edgeTop, int edgeBottom) {
        this.radius = radiusPx;
        this.tone = tone;
        this.topColor = topColor;
        this.bottomColor = bottomColor;
        this.edgeTop = edgeTop;
        this.edgeBottom = edgeBottom;
        pFill.setStyle(Paint.Style.FILL);
        pGloss.setStyle(Paint.Style.FILL);
        pEdge.setStyle(Paint.Style.STROKE);
        pEdge.setStrokeWidth(1.8f);
    }

    public float getRadiusPx() {
        return radius;
    }

    public int getTone() {
        return tone;
    }

    /** 玻璃卡片（圆角） */
    public static Glass card(float radiusPx, boolean highlight) {
        return new Glass(radiusPx, highlight ? TONE_ORANGE : TONE_NORMAL,
                highlight ? 0xCCFFF2DE : GlassTokens.SURFACE_TOP,
                highlight ? 0xB8FFE1C4 : GlassTokens.SURFACE_BOTTOM,
                highlight ? 0xFFFFD29A : GlassTokens.EDGE_TOP,
                highlight ? 0x73FF6A1A : GlassTokens.EDGE_BOTTOM);
    }

    /** 账号堆叠卡：叠层时需要更高底色压住下层文字，同时保留玻璃高光和描边。 */
    public static Glass stacked(float radiusPx) {
        return new Glass(radiusPx, TONE_STACK, 0xFFF7FBFF, 0xFFEDF4F8, GlassTokens.EDGE_TOP, 0x3326384A);
    }

    /** 顶栏 / 底栏面板（方角） */
    public static Glass bar(boolean top) {
        return top ? new Glass(0f, TONE_BAR, 0xA6EDF8FF, 0x8FD2E5F1, 0xF2FFFFFF, 0x2E26384A)
                : new Glass(0f, TONE_BAR, 0x99E6F4FF, 0xB3EAF6FF, 0x99FFFFFF, 0xE6FFFFFF);
    }

    /** 圆形玻璃钮 */
    public static Glass circle(boolean on) {
        return on
                ? new Glass(9999f, TONE_CIRCLE, 0xFFFFB066, 0xFFF05A18, 0xCCFFFFFF, 0x40FF7A1F)
                : new Glass(9999f, TONE_CIRCLE, 0xCCF8FCFF, 0x9FE4EFF7, 0xD9FFFFFF, 0x2626384A);
    }

    /** 悬浮胶囊（底栏）：圆角、更透，四周一圈冷色反光边，配合投影浮在内容之上 */
    public static Glass pill(float radiusPx) {
        return new Glass(radiusPx, TONE_BAR, 0x99F7FBFF, 0x80DCEAF4, 0xD9FFFFFF, 0x2E26384A);
    }

    /** 弹窗面板：配合系统 blur-behind，比普通卡片更透，保留足够文字对比度。 */
    public static Glass dialog(float radiusPx) {
        return new Glass(radiusPx, TONE_DIALOG, 0xD9F8FDFF, 0xCCE0EDF6, 0xF2FFFFFF, 0x3326384A);
    }

    @Override
    protected void onBoundsChange(android.graphics.Rect b) {
        w = b.width();
        h = b.height();
        rect.set(1, 1, w - 1, h - 1);
        path.reset();
        float r = Math.min(radius, Math.min(w, h) / 2f);
        path.addRoundRect(rect, r, r, Path.Direction.CW);

        // 描边路径内缩半个线宽：线条整条落在圆角里，外边不会被切出一道灰边
        RectF er = new RectF(rect);
        er.inset(0.8f, 0.8f);
        edgePath.reset();
        if (er.width() > 0 && er.height() > 0) {
            float er2 = Math.max(0, r - 0.8f);
            edgePath.addRoundRect(er, er2, er2, Path.Direction.CW);
        }

        pFill.setShader(new LinearGradient(0, 0, w * 0.35f, h,
                new int[]{topColor, mix(topColor, bottomColor), bottomColor},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));

        // 顶部反光：从顶边往下快速淡出，像光打在玻璃上
        pGloss.setShader(new LinearGradient(0, 0, 0, h * 0.46f,
                new int[]{0x5CFFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));

        float coolR = Math.max(w, h) * 0.95f;
        pAmbientCool.setShader(new RadialGradient(w * 0.08f, -h * 0.18f, coolR,
                new int[]{0x4DE4F1FF, 0x22DDEBFF, 0x00DDEBFF},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        float warmR = Math.max(w, h) * 0.85f;
        pAmbientWarm.setShader(new RadialGradient(w * 0.96f, h * 1.12f, warmR,
                new int[]{0x40FFD2AE, 0x1AFFD2AE, 0x00FFD2AE},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));

        pEdge.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{edgeTop, edgeBottom}, null, Shader.TileMode.CLAMP));
    }

    /** 两个色值按通道取中，避免直接相加溢出成怪色 */
    private static int mix(int a, int b) {
        int aa = (((a >>> 24) & 0xFF) + ((b >>> 24) & 0xFF)) / 2;
        int rr = (((a >> 16) & 0xFF) + ((b >> 16) & 0xFF)) / 2;
        int gg = (((a >> 8) & 0xFF) + ((b >> 8) & 0xFF)) / 2;
        int bb = ((a & 0xFF) + (b & 0xFF)) / 2;
        return (aa << 24) | (rr << 16) | (gg << 8) | bb;
    }

    @Override
    public void draw(Canvas c) {
        c.save();
        c.clipPath(path);
        c.drawPath(path, pFill);
        c.drawRect(rect, pAmbientCool);          // 冷色环境反光
        c.drawRect(rect, pAmbientWarm);          // 暖色环境反光
        c.drawRect(rect, pGloss);                // 顶部柔光
        c.restore();
        c.drawPath(edgePath, pEdge);              // 渐变描边
    }

    @Override
    public void getOutline(Outline o) {
        if (w <= 0 || h <= 0) return;
        float r = Math.min(radius, Math.min(w, h) / 2f);
        if (r > 0) o.setRoundRect(0, 0, w, h, r);
        else o.setRect(0, 0, w, h);
        o.setAlpha(0.72f);
    }

    @Override
    public void setAlpha(int alpha) { }

    @Override
    public void setColorFilter(ColorFilter cf) { }

    @Override
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
