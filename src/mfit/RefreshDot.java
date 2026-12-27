package com.hanxing.mifit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 下拉刷新指示器：玻璃圆底 + 克制的橙色进度弧，不使用硬阴影和箭头。 */
public class RefreshDot extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint active = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private float angle;
    private float progress;
    private boolean spinning;

    public RefreshDot(Context c) {
        super(c);
        setBackground(Glass.circle(false));
        float stroke = Ui.dp(c, 2.7f);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(stroke);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(0x1F26384A);

        active.setStyle(Paint.Style.STROKE);
        active.setStrokeWidth(stroke);
        active.setStrokeCap(Paint.Cap.ROUND);
        active.setColor(GlassTokens.ACCENT);
    }

    public void setAngle(float a) {
        angle = a;
        invalidate();
    }

    public void setProgress(float p) {
        progress = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    public void setSpinning(boolean value) {
        spinning = value;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float stroke = active.getStrokeWidth();
        float inset = Ui.dp(getContext(), 8f) + stroke / 2f;
        arcRect.set(cx - getWidth() / 2f + inset,
                cy - getHeight() / 2f + inset,
                cx + getWidth() / 2f - inset,
                cy + getHeight() / 2f - inset);

        c.drawArc(arcRect, 0f, 360f, false, track);
        if (spinning) {
            c.save();
            c.rotate(angle, cx, cy);
            c.drawArc(arcRect, -90f, 258f, false, active);
            c.restore();
        } else {
            float sweep = 24f + 312f * progress;
            c.drawArc(arcRect, -90f, sweep, false, active);
        }
    }
}
