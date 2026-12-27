package com.hanxing.mifit;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 小米验证页宿主：不透明窗口内的普通 View 树，避免 Compose 互操作白屏。
 * 只负责摆一个 WebView，登录逻辑仍由 LoginActivity 判断。
 */
class WebViewGroup {

    private final Context ctx;
    private final WebView web;
    private FrameLayout holder;

    WebViewGroup(Context ctx, WebView web) {
        this.ctx = ctx;
        this.web = web;
    }

    private int dp(float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }

    View build(String url) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(ctx);
        title.setText("小米账号验证");
        title.setTextSize(15.5f);
        title.setTextColor(Color.parseColor("#1A1A1A"));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(title);

        TextView close = new TextView(ctx);
        close.setText("关闭");
        close.setTextSize(13f);
        close.setTextColor(Color.parseColor("#4E5969"));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Color.parseColor("#F2F3F5"));
        pill.setCornerRadius(dp(14));
        close.setBackground(pill);
        close.setPadding(dp(12), dp(6), dp(12), dp(6));
        close.setOnClickListener(v -> {
            if (ctx instanceof android.app.Activity) {
                android.app.Activity a = (android.app.Activity) ctx;
                android.app.Dialog d = webDialogOf(a);
                if (d != null) d.dismiss();
            }
        });
        header.addView(close);
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        holder = new FrameLayout(ctx);
        GradientDrawable box = new GradientDrawable();
        box.setColor(Color.WHITE);
        box.setCornerRadius(dp(12));
        box.setStroke(dp(1), Color.parseColor("#E6E8EB"));
        holder.setBackground(box);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(430));
        lp.topMargin = dp(10);
        lp.height = Math.max(dp(430),
                (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.62f));
        root.addView(holder, lp);

        attach();
        try {
            web.loadUrl(url);
        } catch (Throwable ignored) {
        }
        return root;
    }

    private android.app.Dialog webDialogOf(android.app.Activity a) {
        if (a instanceof LoginActivity) return ((LoginActivity) a).currentWebDialog();
        return null;
    }

    private void attach() {
        try {
            if (web.getParent() instanceof ViewGroup) {
                ((ViewGroup) web.getParent()).removeView(web);
            }
            if (holder != null && web.getParent() == null) {
                holder.addView(web, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            }
        } catch (Throwable ignored) {
        }
    }

    void release() {
        try {
            if (holder != null) holder.removeAllViews();
            if (web.getParent() instanceof ViewGroup) {
                ((ViewGroup) web.getParent()).removeView(web);
            }
        } catch (Throwable ignored) {
        }
    }
}
