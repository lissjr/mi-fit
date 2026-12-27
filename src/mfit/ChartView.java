package com.hanxing.mifit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** 单条曲线：点一下选中、长按拖动连续扫点，和网页版一样联动所有图 */
public class ChartView extends View {

    /** 区间色带 + 各档停留时长分布。lo/hi 与曲线同单位，sec 为 5 档秒数。 */
    public static class Zones {
        public final double[] lo, hi;
        public final long[] sec;
        public final String[] labels;
        public final int[] colors;

        public Zones(double[] lo, double[] hi, long[] sec, String[] labels, int[] colors) {
            this.lo = lo;
            this.hi = hi;
            this.sec = sec;
            this.labels = labels;
            this.colors = colors;
        }
    }

    public interface OnCursor {
        void onCursor(int idx);
    }

    private double[] vals;
    private double[] mt;          // 横轴：运动计时（秒）
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCur = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBubble = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBand = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String unit = "";
    private int color = 0xFF2F7CF6;
    private int cursor = -1;
    private OnCursor listener;
    private boolean paceMode;     // 配速：越小越快，画的时候翻转
    private Zones zones;

    private final int padL, padR, padT, padB;

    public ChartView(Context c, double[] vals, double[] mt, String unit, int color) {
        super(c);
        this.vals = vals;
        this.mt = mt;
        this.unit = unit;
        this.color = color;
        pLine.setColor(color);
        pLine.setStrokeWidth(dp(2));
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeJoin(Paint.Join.ROUND);
        pDot.setColor(color);
        pDot.setStyle(Paint.Style.FILL);
        pCur.setColor(0xFF1D2129);
        pCur.setStrokeWidth(dp(1));
        pTxt.setColor(0xFF86909C);
        pTxt.setTextSize(dp(11.2f));
        pTxt.setTypeface(Font.normal(c));
        pGrid.setColor(0xFFEDEFF3);
        pGrid.setStrokeWidth(dp(1));
        pBubble.setColor(0xF21D2129);
        padL = dp(34);
        padR = dp(10);
        padT = dp(15);
        padB = dp(20);
    }

    public void setPaceMode(boolean b) { paceMode = b; }

    public void setZones(Zones z) {
        zones = z;
        requestLayout();
        invalidate();
    }

    public void setCursor(int idx) {
        if (idx == cursor) return;
        cursor = idx;
        invalidate();
    }

    public void setOnCursor(OnCursor l) { listener = l; }

    private int dp(float v) { return Ui.dp(getContext(), v); }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, dp(zones != null ? 214 : 150));
    }

    private double vmin = 0, vmax = 0;

    private void ranges() {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        int n = 0;
        for (double v : vals) if (v > 0) { lo = Math.min(lo, v); hi = Math.max(hi, v); n++; }
        if (n == 0) { lo = 0; hi = 1; }
        if (hi - lo < 1e-6) { hi = lo + 1; }
        // 留一点上下空间
        double pad = (hi - lo) * 0.08;
        vmin = lo - pad;
        vmax = hi + pad;
    }

    private float yOf(double v, float padT, float plotH) {
        return padT + plotH * (float) ((vmax - v) / (vmax - vmin));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (vals == null || vals.length < 2) {
            pTxt.setTextSize(dp(12.3f));
            pTxt.setColor(0xFFA8AFBB);
            c.drawText("这一场没有可绘制的逐点数据", padL, h / 2f, pTxt);
            return;
        }
        ranges();
        int n = vals.length;
        double tmax = mt[n - 1] > 0 ? mt[n - 1] : n;
        float plotW = w - padL - padR;
        int bottomPad = zones != null ? dp(78) : padB;
        float plotH = h - padT - bottomPad;
        float plotBottom = padT + plotH;

        // 区间色带（在网格和折线之下，裁剪到绘图区）
        if (zones != null) drawBands(c, padL, padT, plotW, plotH);

        // 网格 + 纵轴标签
        pTxt.setTextSize(dp(11.2f));
        pTxt.setColor(0xFF86909C);
        for (int i = 0; i <= 3; i++) {
            float y = padT + plotH * i / 3f;
            c.drawLine(padL, y, w - padR, y, pGrid);
            double v = vmax - (vmax - vmin) * i / 3.0;
            String lab = fmt(v);
            c.drawText(lab, dp(2), y + dp(4), pTxt);
        }

        // 横轴：分钟
        pTxt.setColor(0xFFA8AFBB);
        int mins = (int) (tmax / 60);
        for (int m = 0; m <= 3; m++) {
            float x = padL + plotW * m / 3f;
            int mm = (int) Math.round(mins * m / 3.0);
            String lab = mm + (m == 3 ? "分" : "");
            float tw = pTxt.measureText(lab);
            c.drawText(lab, Math.min(x, w - padR - tw), plotBottom + dp(13), pTxt);
        }

        // 折线（每段独立，遇到 0 断开）
        Path path = new Path();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            double v = vals[i];
            if (v <= 0) { started = false; continue; }
            float x = padL + plotW * (float) (mt[i] / tmax);
            float y = yOf(v, padT, plotH);
            if (!started) { path.moveTo(x, y); started = true; }
            else path.lineTo(x, y);
        }
        c.drawPath(path, pLine);

        // 游标
        if (cursor >= 0 && cursor < n) {
            double v = vals[cursor];
            float x = padL + plotW * (float) (mt[cursor] / tmax);
            c.drawLine(x, padT, x, plotBottom, pCur);
            String label;
            if (v > 0) {
                label = fmt(v) + (unit.length() > 0 ? " " + unit : "");
                float y = yOf(v, padT, plotH);
                pDot.setStyle(Paint.Style.FILL);
                c.drawCircle(x, y, dp(3.5f), pDot);
            } else {
                label = "—";
            }
            pTxt.setTextSize(dp(11.8f));
            float tw = pTxt.measureText(label);
            float bx = Math.min(Math.max(x, padL + tw / 2 + dp(6)), w - padR - tw / 2 - dp(6));
            float by = padT + dp(4);
            c.drawRoundRect(bx - tw / 2 - dp(6), by, bx + tw / 2 + dp(6), by + dp(17), dp(5), dp(5), pBubble);
            pTxt.setColor(Color.WHITE);
            c.drawText(label, bx - tw / 2, by + dp(12), pTxt);
            pTxt.setColor(0xFF86909C);
        }

        if (zones != null) drawDistribution(c, padL, plotBottom + dp(22), plotW);
    }

    private void drawBands(Canvas c, float left, float top, float plotW, float plotH) {
        c.save();
        c.clipRect(left, top, left + plotW, top + plotH);
        for (int k = 0; k < 5; k++) {
            float yHi = yOf(zones.hi[k], top, plotH);
            float yLo = yOf(zones.lo[k], top, plotH);
            float t = Math.min(yHi, yLo);
            float b = Math.max(yHi, yLo);
            int base = zones.colors[k] & 0x00FFFFFF;
            pBand.setColor(0x20000000 | base);
            c.drawRect(left, t, left + plotW, b, pBand);
        }
        c.restore();
    }

    /** 堆叠时长条 + 五列图例（档位、占比、时长）。 */
    private void drawDistribution(Canvas c, float x0, float barTop, float plotW) {
        long total = ZoneStats.sum(zones.sec);
        if (total <= 0) return;

        float barH = dp(9);
        RectF barRect = new RectF(x0, barTop, x0 + plotW, barTop + barH);
        c.save();
        Path clip = new Path();
        clip.addRoundRect(barRect, dp(5), dp(5), Path.Direction.CW);
        c.clipPath(clip);
        float x = x0;
        for (int k = 0; k < 5; k++) {
            float seg = plotW * (zones.sec[k] / (float) total);
            if (seg <= 0) continue;
            pBar.setColor(zones.colors[k]);
            c.drawRect(x, barTop, x + seg, barTop + barH, pBar);
            x += seg;
        }
        c.restore();

        float colW = plotW / 5f;
        float row1 = barTop + barH + dp(13);
        float row2 = row1 + dp(14);
        for (int k = 0; k < 5; k++) {
            float cx = x0 + k * colW;
            int color = zones.colors[k];

            pDot.setColor(color);
            c.drawCircle(cx + dp(3.5f), row1 - dp(3.5f), dp(3.5f), pDot);

            long pct = Math.round(zones.sec[k] * 100f / total);
            pTxt.setColor(0xFF4E5969);
            pTxt.setTextSize(dp(10.5f));
            pTxt.setTypeface(TypefaceBold());
            c.drawText(zones.labels[k] + " " + pct + "%", cx + dp(11), row1, pTxt);

            pTxt.setColor(0xFF86909C);
            pTxt.setTextSize(dp(9.5f));
            pTxt.setTypeface(Font.normal(getContext()));
            c.drawText(ZoneStats.dur(zones.sec[k]), cx + dp(2), row2, pTxt);
        }
    }

    private android.graphics.Typeface TypefaceBold() {
        return android.graphics.Typeface.DEFAULT_BOLD;
    }

    private String fmt(double v) {
        if (unit.equals("bpm") || unit.equals("步/分") || unit.equals("W") || unit.equals("ms")
                || unit.equals("cm") || unit.equals("m") || unit.equals("%"))
            return String.format("%.0f", v);
        if (unit.equals("km/h")) return String.format("%.1f", v);
        if (unit.equals("/km")) {
            int s = (int) Math.round(v);
            return (s / 60) + "'" + String.format("%02d", s % 60);
        }
        return String.format("%.0f", v);
    }

    private void pick(float x) {
        int n = vals.length;
        double tmax = mt[n - 1] > 0 ? mt[n - 1] : n;
        float plotW = getWidth() - padL - padR;
        double t = (x - padL) / plotW * tmax;
        int best = 0;
        for (int i = 1; i < n; i++) if (Math.abs(mt[i] - t) < Math.abs(mt[best] - t)) best = i;
        if (listener != null) listener.onCursor(best);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // 从按下这一刻起就不许父容器（ScrollView）抢事件，
                // 否则手指稍微上下偏一点就被判成翻页，曲线拖动直接断掉
                getParent().requestDisallowInterceptTouchEvent(true);
                pick(e.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                pick(e.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return true;
        }
    }
}
