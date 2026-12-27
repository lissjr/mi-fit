package com.hanxing.mifit;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.activity.ComponentActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * 运动助手：把本机运动数据交给用户自己配置的模型来回答。
 * 独立页面，方便键盘弹起与消息滚动，不挤在主界面滚动流里。
 */
public class AssistantActivity extends ComponentActivity {

    private AssistantState state;

    public static void show(Activity from) {
        if (from == null) return;
        from.startActivity(new Intent(from, AssistantActivity.class));
        from.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat ic = WindowCompat.getInsetsController(
                getWindow(), getWindow().getDecorView());
        if (ic != null) ic.setAppearanceLightStatusBars(true);

        FrameLayout root = new FrameLayout(this);
        root.setBackground(Ui.backdrop(this));
        state = new AssistantState();
        root.addView(AssistantCompose.createView(this, state),
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
