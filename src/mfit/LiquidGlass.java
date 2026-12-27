package com.hanxing.mifit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

/**
 * 真·液态玻璃容器（仿 iOS 26 Liquid Glass）：
 *
 * 1. 每帧（限 30fps）把 rootView 里位于自己身后的内容抓成半分辨率位图；
 * 2. GPU / 自写 box blur 糊掉，得到真正的"透过玻璃看到背景"而不是半透明白块；
 * 3. 叠饱和度、白色染色、顶部镜面高光、斜向 sheen、Fresnel 边缘亮环、内侧反光；
 * 4. 自己的 children（图标、文字）最后清晰画在玻璃之上。
 *
 * 参考实现思路来自 Android 侧的 Liquid Glass 复刻（backdrop capture + 哈希去抖 + RenderEffect blur）。
 */
public class LiquidGlass extends FrameLayout {

    private static final float CAPTURE_SCALE = 0.20f;   // 抓取分辨率，高模糊半径下不需要清晰背景
    private static final int CAPTURE_MIN_MS = 33;       // 滚动中约 30fps 更新玻璃，避免软件抓背景拖垮高刷
    private static volatile long freezeUntil = 0;       // 列表滚动期间先别抓，避免掉帧

    /** 内容在滚动时暂停抓取，滚动停下后再补一帧 */
    public static void freeze(long ms) {
        freezeUntil = SystemClock.uptimeMillis() + ms;
    }

    private final Paint shotPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint avgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF rf = new RectF();
    private final int[] loc = new int[2];

    private float radiusPx = 0;
    private float blurDp = 16f;
    private int tintTop = 0xA6F2FAFF;
    private int tintBottom = 0x8CD7E8F3;
    private int avgColor = 0xFFEAF2F8;

    private Bitmap shot;
    private Canvas shotCanvas;
    private Bitmap mat;            // 画好的玻璃材质缓存
    private Canvas matCanvas;
    private boolean matDirty = true;
    private long shownHash = -1;
    private long lastCapture = 0;
    private long lastCaptureCostMs = 0;
    private boolean capturing = false;
    private boolean ready = false;
    private boolean hasBg = false;   // 抓到的背景图里是否有内容，空图就当抓取失败
    private boolean resumePosted = false;
    private boolean captureEnabled = true;
    private boolean materialEnabled = true;

    /** 账号叠层使用普通 Drawable 底盘，避免硬件捕获层参与 CardStack 绘制排序。 */
    public void setMaterialEnabled(boolean enabled) {
        materialEnabled = enabled;
        invalidate();
    }

    /** 叠层卡只需要静态玻璃底，不能抓取相邻卡片，否则会把下层文字糊进当前卡。 */
    public void setCaptureEnabled(boolean enabled) {
        captureEnabled = enabled;
        if (!enabled) {
            ready = false;
            hasBg = false;
            shot = null;
            matDirty = true;
            invalidate();
        }
    }

    // ---- API 33+ 边缘折射 ----
    // SDF / circleMap / 梯度算法移植自 Kyant0/AndroidLiquidGlass 的
    // RoundedRectRefractionShaderString（Apache-2.0），Java/View 适配层为本项目实现。
    private static final String AGSL =
            "uniform shader content;\n" +
            "uniform float2 size;\n" +
            "uniform float4 cornerRadii;\n" +
            "uniform float refractionHeight;\n" +
            "uniform float refractionAmount;\n" +
            "float radiusAt(float2 centeredCoord, float4 radii) {\n" +
            "    if (centeredCoord.x >= 0.0) {\n" +
            "        if (centeredCoord.y <= 0.0) return radii.y;\n" +
            "        else return radii.z;\n" +
            "    } else {\n" +
            "        if (centeredCoord.y <= 0.0) return radii.x;\n" +
            "        else return radii.w;\n" +
            "    }\n" +
            "}\n" +
            "float sdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    float outside = length(max(cornerCoord, 0.0)) - radius;\n" +
            "    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);\n" +
            "    return outside + inside;\n" +
            "}\n" +
            "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n" +
            "        return sign(coord) * normalize(max(cornerCoord, 0.0));\n" +
            "    } else {\n" +
            "        float gradX = step(cornerCoord.y, cornerCoord.x);\n" +
            "        return sign(coord) * float2(gradX, 1.0 - gradX);\n" +
            "    }\n" +
            "}\n" +
            "float circleMap(float x) {\n" +
            "    return 1.0 - sqrt(max(0.0, 1.0 - x * x));\n" +
            "}\n" +
            "half4 main(float2 coord) {\n" +
            "    float2 halfSize = size * 0.5;\n" +
            "    float2 centeredCoord = coord - halfSize;\n" +
            "    float radius = radiusAt(centeredCoord, cornerRadii);\n" +
            "    float sd = sdRoundedRect(centeredCoord, halfSize, radius);\n" +
            "    if (-sd >= refractionHeight) {\n" +
            "        return content.eval(coord);\n" +
            "    }\n" +
            "    sd = min(sd, 0.0);\n" +
            "    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;\n" +
            "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n" +
            "    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)\n" +
            "            + float2(1e-5, 1e-5));\n" +
            "    float2 refractedCoord = coord + d * grad;\n" +
            "    return content.eval(refractedCoord);\n" +
            "}\n";

    private android.graphics.RenderNode node;
    private android.graphics.RuntimeShader shader;
    private boolean agslOk = false;

    private final ViewTreeObserver.OnPreDrawListener pre = new ViewTreeObserver.OnPreDrawListener() {
        public boolean onPreDraw() {
            tickCapture();
            return true;
        }
    };

    public LiquidGlass(Context c) {
        super(c);
        setWillNotDraw(false);
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(1.16f);
        shotPaint.setColorFilter(new ColorMatrixColorFilter(cm));
        rimPaint.setStyle(Paint.Style.STROKE);
        innerPaint.setStyle(Paint.Style.STROKE);
        // 阴影轮廓必须是圆角，否则 elevation 会画成方形灰影，圆角外像没裁干净
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            public void getOutline(View v, android.graphics.Outline o) {
                int w = v.getWidth(), h = v.getHeight();
                if (w <= 0 || h <= 0) {
                    o.setEmpty();
                    return;
                }
                float r = radiusPx > 0 ? Math.min(radiusPx, Math.min(w, h) / 2f) : 0;
                if (r > 0) o.setRoundRect(0, 0, w, h, r);
                else o.setRect(0, 0, w, h);
                o.setAlpha(0.92f);
            }
        });
    }

    /** 圆角半径（dp），胶囊传高度一半 */
    public void setRadiusDp(float dp) {
        radiusPx = Ui.dp(getContext(), dp);
        matsReady = false;
        matDirty = true;
        invalidateOutline();
        invalidate();
    }

    /** 模糊强度（dp） */
    public void setBlurDp(float dp) {
        blurDp = dp;
    }

    /**
     * 把已有的顶栏/底栏整体包进实时玻璃容器，保留原 View 的 padding、insets 和布局参数。
     * 调用前栏背景是静态 Drawable；调用后由 LiquidGlass 采样栏后的真实内容。
     */
    public static LiquidGlass wrapBar(View bar, float radiusDp, float blurDp) {
        if (bar == null) return null;
        if (bar.getParent() instanceof LiquidGlass) return (LiquidGlass) bar.getParent();
        android.view.ViewParent parent = bar.getParent();
        if (!(parent instanceof android.view.ViewGroup)) return null;

        android.view.ViewGroup group = (android.view.ViewGroup) parent;
        int index = group.indexOfChild(bar);
        android.view.ViewGroup.LayoutParams layoutParams = bar.getLayoutParams();

        group.removeView(bar);
        bar.setBackground(null);

        LiquidGlass glass = new LiquidGlass(bar.getContext());
        glass.setRadiusDp(radiusDp);
        glass.setBlurDp(blurDp);
        glass.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        if (layoutParams != null) {
            group.addView(glass, index, layoutParams);
        } else {
            group.addView(glass, index);
        }
        return glass;
    }

    /** 玻璃染色：上亮下略透 */
    public void setTint(int top, int bottom) {
        tintTop = top;
        tintBottom = bottom;
        matsReady = false;
        matDirty = true;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                shader = new android.graphics.RuntimeShader(AGSL);
                node = new android.graphics.RenderNode("liquid-glass");
                node.setRenderEffect(android.graphics.RenderEffect
                        .createRuntimeShaderEffect(shader, "content"));
                agslOk = true;
                Lg.i("mfit", "LiquidGlass AGSL ready");
            } catch (Throwable t) {
                Lg.i("mfit", "AGSL fail: " + t);
                agslOk = false;
            }
        }
        getViewTreeObserver().addOnPreDrawListener(pre);
    }

    @Override
    protected void onDetachedFromWindow() {
        try { getViewTreeObserver().removeOnPreDrawListener(pre); } catch (Exception e) { }
        super.onDetachedFromWindow();
    }

    @Override
    public void draw(Canvas canvas) {
        if (capturing) return;          // 抓背景时跳过自己，否则会把自己画进自己的背景
        super.draw(canvas);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (materialEnabled) drawGlass(canvas);
        super.dispatchDraw(canvas);
    }

    // ---------------- 背景抓取 ----------------

    private void tickCapture() {
        if (!captureEnabled) return;
        if (!isShown() || getWidth() <= 0 || getHeight() <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (now < freezeUntil) {
            // 滚动中冻结：只排一次补帧，不要在每帧 preDraw 里重复投递
            if (!resumePosted) {
                resumePosted = true;
                postDelayed(new Runnable() {
                    public void run() {
                        resumePosted = false;
                        invalidate();
                    }
                }, Math.max(120, freezeUntil - now + 40));
            }
            return;
        }
        int minInterval = lastCaptureCostMs > 8 ? 50 : CAPTURE_MIN_MS;
        if (now - lastCapture < minInterval) return;
        lastCapture = now;
        capture();
    }

    private void capture() {
        long started = SystemClock.uptimeMillis();
        View root = getRootView();
        if (root == null) return;
        getLocationInWindow(loc);
        int bw = Math.max(1, (int) (getWidth() * CAPTURE_SCALE));
        int bh = Math.max(1, (int) (getHeight() * CAPTURE_SCALE));
        if (shot == null || shot.getWidth() != bw || shot.getHeight() != bh) {
            shot = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            shotCanvas = new Canvas(shot);
        }
        shot.eraseColor(0);
        shotCanvas.save();
        shotCanvas.scale(CAPTURE_SCALE, CAPTURE_SCALE);
        shotCanvas.translate(-loc[0], -loc[1]);
        // 只光栅化玻璃周围一圈，整页重绘太贵
        float pad = Ui.dp(getContext(), 28);
        shotCanvas.clipRect(loc[0] - pad, loc[1] - pad,
                loc[0] + getWidth() + pad, loc[1] + getHeight() + pad);
        capturing = true;
        try {
            root.draw(shotCanvas);
        } catch (Throwable ignored) {
        } finally {
            capturing = false;
        }
        shotCanvas.restore();

        if (Build.VERSION.SDK_INT >= 31) {
            // shot 已按 CAPTURE_SCALE 缩小，模糊半径也要换算到位图坐标。
            Blur31.blur(shot, blurDp * getResources().getDisplayMetrics().density * CAPTURE_SCALE);
        } else BoxBlur.blur(shot, 3);

        long h = hash(shot);
        if (h != shownHash) {
            shownHash = h;
            ready = true;
            absorb(shot);
            matDirty = true;
            recordNode();
            postInvalidateOnAnimation();
        }
        lastCaptureCostMs = SystemClock.uptimeMillis() - started;
    }

    /** 把模糊后的背景喂给 RenderNode，交给 AGSL 在边缘做折射 */
    private void recordNode() {
        if (!agslOk || node == null || shot == null) return;
        if (shot == null || shot.isRecycled()) return;
        int bw = shot.getWidth(), bh = shot.getHeight();
        if (bw <= 0 || bh <= 0) return;
        // 直接以低分辨率抓取图作为 shader 输入，绘制时由 Canvas 放大到 View 尺寸。
        try {
            node.setPosition(0, 0, bw, bh);
            Canvas rec = node.beginRecording(bw, bh);
            rec.drawBitmap(shot, 0, 0, shotPaint);
            node.endRecording();
        } catch (Throwable ignored) { }
    }

    /** 吸一点背景平均色，玻璃才不像一块死白的板 */
    private void absorb(Bitmap b) {
        int w = b.getWidth(), ht = b.getHeight();
        long r = 0, g = 0, bl = 0;
        int n = 0;
        for (int y = 0; y < ht; y += 14) {
            for (int x = 0; x < w; x += 14) {
                int p = b.getPixel(x, y);
                if ((p >>> 24) == 0) continue;      // clip 之外没抓到的地方跳过
                r += (p >> 16) & 0xFF;
                g += (p >> 8) & 0xFF;
                bl += p & 0xFF;
                n++;
            }
        }
        if (n > 0) avgColor = Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n));
        hasBg = n > 32;      // 采样点太少说明这一帧根本没抓到内容
    }

    /** 6×5 采样哈希：背景没变就不重画 */
    private long hash(Bitmap b) {
        if (b == null) return -1;
        long h = 0x9E3779B97F4A7C15L;
        int w = b.getWidth(), ht = b.getHeight();
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 6; x++) {
                int px = b.getPixel(Math.min(w - 1, (int) ((x + 0.5f) * w / 6f)),
                        Math.min(ht - 1, (int) ((y + 0.5f) * ht / 5f)));
                h = h * 31 + px;
            }
        }
        return h;
    }

    // ---------------- 材质绘制 ----------------

    // 尺寸/圆角不变时，这些路径与渐变都缓存，避免每帧重算
    private final Path ringPath = new Path();
    private final RectF fro = new RectF();     // 内圈 Fresnel
    private final RectF halo = new RectF();    // 外缘 halo
    private Shader shTint, shGloss, shSheen, shThick, shSpot, shInner, shRim;
    private boolean matsReady = false;

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        matsReady = false;
        matDirty = true;
        invalidateOutline();
    }

    private void buildMats(int w, int h, float r) {
        rf.set(0, 0, w, h);
        clip.reset();
        if (r > 0) clip.addRoundRect(rf, r, r, Path.Direction.CW);
        else clip.addRect(rf, Path.Direction.CW);

        shTint = new LinearGradient(0, 0, 0, h, new int[]{tintTop, tintBottom},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        shGloss = new LinearGradient(0, 0, w * 0.55f, h * 0.85f,
                new int[]{0x59FFFFFF, 0x1AFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP);
        shSheen = new LinearGradient(0, h * 0.05f, w, h * 0.55f,
                new int[]{0x00FFFFFF, 0x1AFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        shThick = new LinearGradient(0, h * 0.62f, 0, h,
                new int[]{0x00FFFFFF, 0x0A0B1E3A},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        shSpot = new RadialGradient(w * 0.30f, -h * 0.06f, Math.max(w * 0.55f, h * 0.5f),
                new int[]{0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shInner = new LinearGradient(0, 0, 0, h,
                new int[]{0x80FFFFFF, 0x26FFFFFF, 0x73FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        shRim = new LinearGradient(0, 0, 0, h,
                new int[]{0xFFFFFFFF, 0x99FFFFFF, 0x33FFFFFF},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);

        float inset = Ui.dp(getContext(), 1.6f);
        fro.set(rf);
        fro.inset(inset, inset);
        float hInset = Ui.dp(getContext(), 0.7f);
        halo.set(rf);
        halo.inset(-hInset, -hInset);

        ringPath.reset();
        float ringInset = Ui.dp(getContext(), 6f);
        if (w > ringInset * 2 && h > ringInset * 2) {
            Path outerP = new Path();
            outerP.addRoundRect(rf, r, r, Path.Direction.CW);
            RectF inRf = new RectF(rf);
            inRf.inset(ringInset, ringInset);
            Path inP = new Path();
            inP.addRoundRect(inRf, Math.max(0, r - ringInset), Math.max(0, r - ringInset),
                    Path.Direction.CW);
            outerP.op(inP, Path.Op.DIFFERENCE);
            ringPath.addPath(outerP);
        }
        matsReady = true;
    }

    private void drawGlass(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        // 材质只在背景变化时重画一次，其余帧直接贴缓存图，滚动才不掉帧
        if (mat == null || mat.getWidth() != w || mat.getHeight() != h) {
            mat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            matCanvas = new Canvas(mat);
            matsReady = false;
            matDirty = true;
        }
        if (matDirty) {
            renderMat(matCanvas);
            matDirty = false;
        }
        // API 33+：背景交给 AGSL 做边缘折射，材质（染色/高光/边）再叠在上面
        if (agslOk && hasBg && shader != null && node != null && shot != null && ready) {
            float r = radiusPx > 0 ? Math.min(radiusPx, Math.min(w, h) / 2f) : 0;
            float cs = CAPTURE_SCALE;
            float sr = r * cs;
            float lens = Ui.dp(getContext(), 24) * cs;
            shader.setFloatUniform("size", shot.getWidth(), shot.getHeight());
            shader.setFloatUniform("cornerRadii", sr, sr, sr, sr);
            shader.setFloatUniform("refractionHeight", lens);
            // 与上游一致传负值：边缘采样向玻璃内部弯折，而不是向外拉出背景。
            shader.setFloatUniform("refractionAmount", -lens);
            canvas.save();
            Path cp = new Path();
            if (r > 0) cp.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
            else cp.addRect(0, 0, w, h, Path.Direction.CW);
            canvas.clipPath(cp);
            canvas.scale(w / (float) shot.getWidth(), h / (float) shot.getHeight());
            canvas.drawRenderNode(node);
            canvas.restore();
        }
        canvas.drawBitmap(mat, 0, 0, null);
    }

    private void renderMat(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        mat.eraseColor(0);
        float r = radiusPx > 0 ? Math.min(radiusPx, Math.min(w, h) / 2f) : 0;
        if (!matsReady) buildMats(w, h, r);

        canvas.save();
        canvas.clipPath(clip);

        // 0) 兜底底色：抓不到背景时玻璃会变成全透明，底下的文字就直接透上来了
        if (!hasBg) canvas.drawColor(0xCCEEF5FA);

        // 1) 透过来的模糊背景（AGSL 路径下背景由 shader 提供，这里不再画）
        boolean agsl = agslOk && node != null;
        if (!agsl) {
            if (shot != null && ready) {
                canvas.drawBitmap(shot, null, rf, shotPaint);
            } else {
                canvas.drawColor(0xFFF3F6FA);
            }

            // 1.5) 边缘透镜折射：背景放大一点后只铺在边缘环里，做出边缘扭曲感
            if (shot != null && ready && !ringPath.isEmpty()) {
                Path tmp = ringPath;   // 复用缓存的环，不再每帧 Path.op
                canvas.save();
                canvas.clipPath(tmp);
                Matrix m = new Matrix();
                m.setScale((w / (float) shot.getWidth()) * 1.30f,
                        (h / (float) shot.getHeight()) * 1.30f, w / 2f, h / 2f);
                canvas.drawBitmap(shot, m, shotPaint);
                canvas.restore();
            }
        }

        // 2) 玻璃染色：先吸一层背景平均色，再上白，玻璃才是"有色的透"而不是白板
        avgPaint.setColor(avgColor);
        avgPaint.setAlpha(0x22);
        canvas.drawRect(rf, avgPaint);
        tintPaint.setShader(shTint);
        canvas.drawRect(rf, tintPaint);

        // 3) 斜向镜面高光 + 4) sheen + 4.5) 底缘厚度 + 4.6) 角上那道光
        glossPaint.setShader(shGloss);
        canvas.drawRect(rf, glossPaint);
        glossPaint.setShader(shSheen);
        canvas.drawRect(rf, glossPaint);
        glossPaint.setShader(shThick);
        canvas.drawRect(rf, glossPaint);
        glossPaint.setShader(shSpot);
        canvas.drawRect(rf, glossPaint);

        // 5) 内侧 Fresnel 亮线
        innerPaint.setStrokeWidth(Ui.dp(getContext(), 1.2f));
        innerPaint.setShader(shInner);
        if (r > 0) {
            float ir = Math.max(0, r - Ui.dp(getContext(), 1.6f));
            canvas.drawRoundRect(fro, ir, ir, innerPaint);
        } else {
            canvas.drawRect(fro, innerPaint);
        }

        canvas.restore();

        // 6) 外缘：上亮下暗。描边内缩半个线宽，否则线条有一半落在圆角外侧，
        //    被父容器裁掉后会留下一圈灰边（看起来像没裁干净）
        float sw = Ui.dp(getContext(), 1.3f);
        rimPaint.setStrokeWidth(sw);
        rimPaint.setShader(shRim);
        RectF rr = new RectF(rf);
        rr.inset(sw / 2f, sw / 2f);
        if (r > 0) {
            float ir = Math.max(0, r - sw / 2f);
            canvas.drawRoundRect(rr, ir, ir, rimPaint);
        } else {
            canvas.drawRect(rr, rimPaint);
        }
    }

    // ---------------- 模糊 ----------------

    /** API 31+ 用 RenderEffect 在 GPU 上糊 */
    static class Blur31 {
        static void blur(Bitmap b, float radiusPx) {
            if (radiusPx <= 0) return;
            try {
                android.graphics.RenderNode node = new android.graphics.RenderNode("glass-bg");
                int w = b.getWidth(), h = b.getHeight();
                node.setPosition(0, 0, w, h);
                android.graphics.RecordingCanvas rc = node.beginRecording(w, h);
                rc.drawBitmap(b, 0, 0, null);
                node.endRecording();
                node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        radiusPx, radiusPx, Shader.TileMode.CLAMP));
                android.graphics.Canvas c = new android.graphics.Canvas(b);
                c.drawRenderNode(node);
                node.discardDisplayList();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 低版本自己糊：三趟 box blur，半分辨率图够快 */
    static class BoxBlur {
        static void blur(Bitmap b, int passes) {
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            int[] tmp = new int[w * h];
            for (int p = 0; p < passes; p++) {
                blurRow(px, tmp, w, h);
                blurCol(tmp, px, w, h);
            }
            b.setPixels(px, 0, w, 0, 0, w, h);
        }

        private static void blurRow(int[] in, int[] out, int w, int h) {
            for (int y = 0; y < h; y++) {
                int base = y * w;
                for (int x = 0; x < w; x++) {
                    int r = 0, g = 0, bl = 0, n = 0;
                    for (int k = -2; k <= 2; k++) {
                        int i = x + k;
                        if (i < 0 || i >= w) continue;
                        int c = in[base + i];
                        r += (c >> 16) & 0xFF; g += (c >> 8) & 0xFF; bl += c & 0xFF; n++;
                    }
                    out[base + x] = Color.argb(0xFF, r / n, g / n, bl / n);
                }
            }
        }

        private static void blurCol(int[] in, int[] out, int w, int h) {
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    int r = 0, g = 0, bl = 0, n = 0;
                    for (int k = -2; k <= 2; k++) {
                        int i = y + k;
                        if (i < 0 || i >= h) continue;
                        int c = in[i * w + x];
                        r += (c >> 16) & 0xFF; g += (c >> 8) & 0xFF; bl += c & 0xFF; n++;
                    }
                    out[y * w + x] = Color.argb(0xFF, r / n, g / n, bl / n);
                }
            }
        }
    }
}
