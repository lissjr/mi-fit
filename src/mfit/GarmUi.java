package com.hanxing.mifit;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.compose.ui.platform.ComposeView;

import java.util.ArrayList;
import java.util.List;

/** 佳明账号入口。账号菜单和登录表单均使用统一 Compose 弹窗，登录与 Vault 逻辑保留 Java。 */
public class GarmUi {

    public static void menu(final Activity a, final Runnable onDone) {
        final boolean hasToken = Garm.hasToken(a);
        final boolean canAuto = Garm.canAutoLogin(a);
        if (!hasToken && !canAuto) {
            login(a, onDone, "登录佳明中国",
                    "填佳明中国的账号密码，登录后即可上传运动记录。");
            return;
        }

        boolean valid = hasToken && Garm.tokenValid(a);
        String body = valid
                ? "已登录佳明中国，可以直接上传运动记录。"
                : "凭证已过期，下次推送会用保存的账号或授权自动续期。";

        List<DialogActionItem> items = new ArrayList<>();
        if (Vault.on(a)) {
            items.add(new DialogActionItem(
                    "vault",
                    "过期自动登录已开启",
                    "点击清除本机记住的佳明账号和密码",
                    false));
        } else {
            items.add(new DialogActionItem(
                    "vault",
                    "开启过期自动登录",
                    "输入一次账号密码，凭证过期后自动重新登录",
                    false));
        }
        items.add(new DialogActionItem(
                "logout",
                "退出登录",
                "清除当前 token 和本机保存的账号密码",
                true));

        AppDialogs.actions(a, "佳明账号", body, items, "关闭", new ActionSelect() {
            @Override public void select(String key) {
                if ("logout".equals(key)) {
                    Garm.saveToken(a, "");
                    Vault.forget(a);
                    Toast.makeText(a, "已退出佳明账号", Toast.LENGTH_SHORT).show();
                    if (onDone != null) onDone.run();
                } else if ("vault".equals(key)) {
                    if (Vault.on(a)) {
                        Vault.forget(a);
                        Toast.makeText(a, "已清除记住的账号", Toast.LENGTH_SHORT).show();
                        menu(a, onDone);
                    } else {
                        login(a, onDone, "记住佳明账号",
                                "输入一次佳明账号密码，以后凭证过期会自动重新登录。");
                    }
                }
            }
        });
    }

    private static void login(final Activity a, final Runnable onDone,
                              String title, String desc) {
        final GarminLoginState state = new GarminLoginState();
        state.setTitle(title);
        state.setDescription(desc);
        state.setShowRemember(true);
        state.setRemember(Vault.on(a));

        final Dialog dialog = new Dialog(a);
        final ComposeView view = DetailCompose.garminLoginView(a, state, new GarminLoginActions() {
            @Override public void cancel() {
                dialog.dismiss();
            }

            @Override public void login() {
                if (state.getBusy()) return;
                final String u = state.getUsername().trim();
                final String p = state.getPassword();
                final boolean remember = state.getRemember();
                if (u.isEmpty() || p.isEmpty()) {
                    state.setError("账号密码都要填");
                    return;
                }

                state.setBusy(true);
                state.setError("");
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            final String token = Garm.login(u, p);
                            if (token == null || token.length() < 20) {
                                throw new Exception("没拿到登录凭证");
                            }
                            Garm.saveToken(a, token);
                            if (remember) Vault.remember(a, u, p);
                            else Vault.forget(a);
                            a.runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    dialog.dismiss();
                                    Toast.makeText(a, "已登录佳明", Toast.LENGTH_SHORT).show();
                                    if (onDone != null) onDone.run();
                                }
                            });
                        } catch (final Exception e) {
                            Lg.i("mfit", "garm login fail " + e);
                            a.runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    state.setBusy(false);
                                    state.setError("失败：" + Say.human(e, "账号密码不对或网络不通"));
                                }
                            });
                        }
                    }
                }).start();
            }
        });

        ComposeOwners.bind(view, a);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }
}
