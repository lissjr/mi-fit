package com.hanxing.mifit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 与网页版一致的配色，外加一层液态玻璃材质 */
public class Ui {
    public static final int BG = 0xFFEEF1F6;
    public static final int CARD = 0xF7FFFFFF;
    public static final int LINE = 0xFFECEFF3;
    public static final int TXT = 0xFF1D2129;
    public static final int SUB = 0xFF86909C;
    public static final int MID = 0xFF4E5969;
    public static final int ORANGE = 0xFFD4380D;
    public static final int ORANGE_BG = 0xFFFFF2E8;
    public static final int ORANGE_BORDER = 0xFFFF9A4D;
    public static final int PRIMARY = 0xFFFF7A2F;
    public static final int PRIMARY_DARK = 0xFFF05A18;
    public static final int CHIP_BG = 0xFFF2F4F7;
    public static final int GPS_BG = 0xFFE8F3FF;
    public static final int GPS_TXT = 0xFF1668DC;
    public static final int GLASS_HI = 0x40FFFFFF;   // 玻璃高光边
    public static final int GLASS_LO = 0x14000000;   // 玻璃暗边
    /** 全局字号缩放（在 tv()/field() 里统一生效） */
    public static final float FS = 1.12f;

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static GradientDrawable round(Context c, int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radius));
        if (stroke != 0) d.setStroke(dp(c, 1), stroke);
        return d;
    }

    /** 按压时轻微回缩，松手用低回弹曲线恢复，接近系统控件的跟手反馈 */
    public static void pressFeedback(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().cancel();
                        view.animate().scaleX(0.97f).scaleY(0.97f)
                                .setDuration(90).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().cancel();
                        view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(0.55f))
                                .start();
                        break;
                }
                return false;
            }
        });
    }

    /** 液态玻璃卡片：iOS 26 那种有厚度、边缘反光的玻璃片 */
    public static android.graphics.drawable.Drawable glass(Context c, int border, float radius) {
        return Glass.card(dp(c, radius), border == ORANGE_BORDER);
    }

    /** 玻璃面板（顶栏 / 底栏） */
    public static android.graphics.drawable.Drawable glassBar(Context c, boolean top) {
        return Glass.bar(top);
    }

    /** 玻璃圆钮（佳明入口） */
    public static android.graphics.drawable.Drawable glassCircle(Context c, boolean on) {
        return Glass.circle(on);
    }

    /** 页面底纹：冷蓝/紫/暖橙环境光，让半透明玻璃能明显透出颜色和层次。 */
    public static android.graphics.drawable.Drawable backdrop(Context c) {
        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFFE3ECFC, 0xFFD4E0F6, 0xFFF0DCCF});

        GradientDrawable cool = radial(c, 560, new int[]{0x668FBDFF, 0x248FBDFF, 0x008FBDFF});
        GradientDrawable violet = radial(c, 620, new int[]{0x4FD2C2FF, 0x1AD2C2FF, 0x00D2C2FF});
        GradientDrawable warm = radial(c, 720, new int[]{0x5CFFB57E, 0x24FFB57E, 0x00FFB57E});
        GradientDrawable foot = radial(c, 330, new int[]{0x80FFC08A, 0x33FFC08A, 0x00FFC08A});
        GradientDrawable halo = radial(c, 520, new int[]{0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF});

        android.graphics.drawable.LayerDrawable ld =
                new android.graphics.drawable.LayerDrawable(
                        new android.graphics.drawable.Drawable[]{base, cool, violet, warm, foot, halo});
        ld.setLayerInset(1, -dp(c, 210), -dp(c, 190), 0, 0);
        ld.setLayerInset(2, 0, dp(c, 120), -dp(c, 260), 0);
        ld.setLayerInset(3, -dp(c, 180), dp(c, 820), -dp(c, 160), -dp(c, 260));
        ld.setLayerInset(4, 0, dp(c, 650), 0, -dp(c, 310));
        ld.setLayerInset(5, 0, -dp(c, 180), 0, dp(c, 700));
        return ld;
    }

    private static GradientDrawable radial(Context c, float radiusDp, int[] colors) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RADIAL_GRADIENT);
        d.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        d.setColors(colors);
        d.setGradientRadius(dp(c, radiusDp));
        return d;
    }

    public static TextView tv(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * FS);
        t.setTextColor(color);
        t.setTypeface(Font.of(c, bold));
        t.setFontFeatureSettings("tnum");   // 数字等宽，数值对齐更整齐
        return t;
    }

    /**
     * 数值和单位放在同一个 TextView 里，并用自动缩字保证单位不会被挤成竖排。
     * 调用方给的是设计稿 SP，内部统一乘全局字号系数。
     */
    public static TextView numberUnit(Context c, String value, String unit,
                                     float maxSp, float minSp, boolean heavy) {
        String label = value + ((unit == null || unit.length() == 0) ? "" : " " + unit);
        TextView t = tv(c, label, maxSp, TXT, true);
        if (heavy) t.setTypeface(Font.heavy(c));

        if (unit != null && unit.length() > 0) {
            android.text.SpannableString sp = new android.text.SpannableString(label);
            int start = value.length() + 1;
            int end = label.length();
            sp.setSpan(new android.text.style.RelativeSizeSpan(0.42f), start, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new android.text.style.ForegroundColorSpan(SUB), start, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.NORMAL),
                    start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            t.setText(sp);
        }

        t.setSingleLine(true);
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(
                Math.round(minSp * FS), Math.round(maxSp * FS), 1, TypedValue.COMPLEX_UNIT_SP);
        return t;
    }

    public static TextView pill(Context c, String s, boolean on) {
        TextView t = tv(c, s, 13, on ? ORANGE : MID, on);
        t.setBackground(on ? round(c, ORANGE_BG, ORANGE_BORDER, 999) : round(c, 0xF8FFFFFF, 0xFFE3E8F0, 999));
        t.setPadding(dp(c, 13), dp(c, 6), dp(c, 13), dp(c, 6));
        return t;
    }

    public static TextView btn(Context c, String s, boolean primary) {
        TextView t = tv(c, s, 13.5f, primary ? Color.WHITE : TXT, primary);
        android.graphics.drawable.Drawable d;
        int rippleColor;
        if (primary) {
            GradientDrawable primaryBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xFFFF9A55, PRIMARY, PRIMARY_DARK});
            primaryBg.setCornerRadius(dp(c, 13));
            primaryBg.setStroke(dp(c, 1), 0x40FFFFFF);
            d = primaryBg;
            rippleColor = 0x33FFFFFF;
        } else {
            d = Glass.card(dp(c, 13), false);
            rippleColor = 0x1F1D2129;
        }
        android.content.res.ColorStateList rippleStates =
                new android.content.res.ColorStateList(
                        new int[][]{new int[]{}}, new int[]{rippleColor});
        t.setBackground(new android.graphics.drawable.RippleDrawable(rippleStates, d, null));
        pressFeedback(t);
        // 统一尺寸：同高、同最小宽、同字号，避免各处按钮大小不一
        t.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        t.setGravity(android.view.Gravity.CENTER);
        t.setMinHeight(dp(c, 42));
        t.setMinimumWidth(dp(c, 92));
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView chip(Context c, String s, boolean hot) {
        TextView t = tv(c, s, 11, hot ? ORANGE : MID, false);
        t.setBackground(round(c, hot ? ORANGE_BG : CHIP_BG, 0, 6));
        t.setPadding(dp(c, 6), dp(c, 3), dp(c, 6), dp(c, 3));
        return t;
    }

    public static TextView tag(Context c, String s, boolean gps) {
        TextView t = tv(c, s, 10.5f, gps ? GPS_TXT : SUB, false);
        t.setBackground(round(c, gps ? GPS_BG : CHIP_BG, 0, 4));
        t.setPadding(dp(c, 5), dp(c, 1), dp(c, 5), dp(c, 1));
        return t;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.5f))));
        return v;
    }

    public static View space(Context c, float h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, h)));
        return v;
    }

    // ---------------- 统一风格的玻璃对话框 ----------------

    /** 把内容装进一块居中、圆角、带投影的玻璃面板，窗口背景透明 */
    public static android.app.Dialog panel(Context c, View body) {
        final android.app.Dialog d = new android.app.Dialog(c, android.R.style.Theme_Translucent_NoTitleBar);
        android.widget.FrameLayout host = new android.widget.FrameLayout(c);
        host.setPadding(dp(c, 30), 0, dp(c, 30), 0);
        host.setBackgroundColor(0x59000000);          // 自己铺一层遮罩，状态栏也一起压暗，不会突然变黑

        final LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Glass.dialog(dp(c, 24)));
        card.setElevation(0);
        card.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 16));

        android.widget.ScrollView scroll = new android.widget.ScrollView(c) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.82f);
                super.onMeasure(widthMeasureSpec,
                        android.view.View.MeasureSpec.makeMeasureSpec(maxH,
                                android.view.View.MeasureSpec.AT_MOST));
            }
        };
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body);
        card.addView(scroll);

        int cardWidth = Math.min(
                c.getResources().getDisplayMetrics().widthPixels - dp(c, 60),
                dp(c, 460));
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                cardWidth,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = android.view.Gravity.CENTER;
        host.addView(card, lp);
        d.setContentView(host);

        Edge.styleDialog(d, host);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                // 系统跨窗口模糊：弹窗后面的 Activity 由 WindowManager 直接糊掉。
                try {
                    w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                    w.setBackgroundBlurRadius(dp(c, 20));
                    host.setBackgroundColor(0x33000000);
                } catch (Throwable ignored) {
                    host.setBackgroundColor(0x59000000);
                }
            }
        }
        d.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            public void onShow(android.content.DialogInterface dialog) {
                HighRefresh.applyDialog(d);
                card.animate().cancel();
                card.setAlpha(0f);
                card.setScaleX(0.94f);
                card.setScaleY(0.94f);
                card.setTranslationY(dp(c, 10));
                card.animate()
                        .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(300)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(0.42f))
                        .start();
            }
        });
        return d;
    }

    public static TextView dlgTitle(Context c, String s) {
        TextView t = tv(c, s, 16.5f, TXT, true);
        t.setPadding(0, 0, 0, dp(c, 2));
        return t;
    }

    public static TextView dlgBody(Context c, String s) {
        TextView t = tv(c, s, 13, MID, false);
        t.setLineSpacing(dp(c, 2.5f), 1f);
        t.setPadding(0, dp(c, 6), 0, 0);
        return t;
    }

    /** 对话框里的输入框：圆角白底 + 细描边，跟卡片同一套材质 */
    public static android.widget.EditText field(Context c, String hint) {
        android.widget.EditText t = new android.widget.EditText(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 * FS);
        t.setTextColor(TXT);
        t.setTypeface(Font.normal(c));
        t.setHint(hint);
        t.setHintTextColor(SUB);
        t.setSingleLine(true);
        t.setBackground(round(c, 0xF7FFFFFF, 0xFFE1E6EE, 11));
        t.setPadding(dp(c, 12), dp(c, 11), dp(c, 12), dp(c, 11));
        return t;
    }

    /** 右对齐的按钮行：取消（次）+ 确定（主） */
    public static LinearLayout btnRow(Context c, String cancel, String ok,
                                      final Runnable onCancel, final Runnable onOk) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.END);
        row.setPadding(0, dp(c, 14), 0, 0);
        if (cancel != null) {
            TextView b = btn(c, cancel, false);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { if (onCancel != null) onCancel.run(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(c, 10);
            row.addView(b, lp);
        }
        if (ok != null) {
            TextView b = btn(c, ok, true);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { if (onOk != null) onOk.run(); }
            });
            row.addView(b);
        }
        return row;
    }

    public interface ToggleListener { void onToggle(boolean on); }

    /** 分区标题前的橙色小圆点 */
    public static View dot(Context c) {
        View v = new View(c);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(PRIMARY);
        v.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 5), dp(c, 5));
        lp.rightMargin = dp(c, 7);
        v.setLayoutParams(lp);
        return v;
    }

    /** 小胶囊开关：44×26dp，开启时橙色 */
    public static Toggle toggle(Context c, boolean init, ToggleListener l) {
        return new Toggle(c, init, l);
    }

    public static class Toggle extends View {
        private boolean on;
        private float progress;
        private final ToggleListener l;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private android.animation.ValueAnimator animator;
        private static final android.animation.ArgbEvaluator COLOR_EVAL =
                new android.animation.ArgbEvaluator();

        public Toggle(Context c, boolean init, ToggleListener l) {
            super(c);
            this.on = init;
            this.progress = init ? 1f : 0f;
            this.l = l;
            setClickable(true);
        }

        public boolean isOn() { return on; }

        public void setOn(boolean v) {
            if (on == v) return;
            on = v;
            animateTo(v ? 1f : 0f);
        }

        private void animateTo(float target) {
            if (animator != null) animator.cancel();
            animator = android.animation.ValueAnimator.ofFloat(progress, target);
            animator.setDuration(230);
            animator.setInterpolator(new android.view.animation.PathInterpolator(0.22f, 0.61f, 0.36f, 1f));
            animator.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator animation) {
                    progress = (Float) animation.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float rad = h / 2f;
            p.setStyle(Paint.Style.FILL);
            int track = (Integer) COLOR_EVAL.evaluate(progress, 0xFFE3E8F0, PRIMARY);
            p.setColor(track);
            r.set(0, 0, w, h);
            cv.drawRoundRect(r, rad, rad, p);
            float rr = rad - dp(getContext(), 3);
            p.setColor(0xFFFFFFFF);
            float cx = rad + (w - rad * 2f) * progress;
            cv.drawCircle(cx, h / 2f, rr, p);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_UP) {
                performClick();
                on = !on;
                animateTo(on ? 1f : 0f);
                if (l != null) l.onToggle(on);
            }
            return true;
        }

        @Override
        public boolean performClick() { return super.performClick(); }
    }
}
