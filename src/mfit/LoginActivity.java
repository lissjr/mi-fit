package com.hanxing.mifit;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.compose.ui.platform.ComposeView;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * App 内小米账号登录。
 * 密码只在下面这个小米官方页面里输入，App 只取登录完成后的 passToken，
 * 然后换成健康云的服务 token，密码不经过本 App。
 */
public class LoginActivity extends ComponentActivity {

    public static final String EXTRA_FRESH_LOGIN = "fresh_login";
    public static final String EXTRA_LOGIN_HINT = "login_hint";
    private static final String LOGIN_URL =
            "https://account.xiaomi.com/pass/serviceLogin?sid=miothealth&_json=false&_locale=zh_CN";

    private WebView web;
    private LoginPageState uiState;
    private final Handler h = new Handler();
    private long startAt;
    private boolean busy;
    private int attempt;
    private String pendingUser;
    private String pendingPass;
    private boolean fillAttempted;
    private boolean tabClicked;
    private boolean assisted;
    private boolean pageReady;
    private boolean freshLogin;
    private boolean webLoadStarted;
    private long passwordSubmitAt;
    private int qrGeneration;
    private int loginGeneration;
    private boolean tokenExchanging;
    private String loginDeviceId;
    private String pendingVerifyUrl;
    private android.app.Dialog webDialog;
    private android.app.Dialog hiddenHost;
    private boolean smsAutoSent;
    private String smsPhone = "";
    private Runnable passwordFallback;
    private Runnable tokenTimeout;

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        freshLogin = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_FRESH_LOGIN, false);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        WindowInsetsControllerCompat insetsController =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        insetsController.setAppearanceLightStatusBars(true);
        insetsController.setAppearanceLightNavigationBars(true);

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int dialogW = Math.min((int) (dm.widthPixels * 0.94f), dp(560));
        getWindow().setLayout(dialogW, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        getWindow().setGravity(android.view.Gravity.CENTER);
        setFinishOnTouchOutside(true);

        web = new WebView(this);
        web.setBackgroundColor(0xFFFFFFFF);
        uiState = new LoginPageState();

        // 小米手机上可直接用系统里已登录的小米账号试一把
        final android.accounts.Account[] sys = xiaomiAccounts();
        try {
            android.accounts.AccountManager am = android.accounts.AccountManager.get(this);
            android.accounts.Account[] all = am.getAccounts();
            Lg.i("SysLogin", "xiaomi=" + sys.length + " all=" + all.length);
            for (android.accounts.Account a : all) {
                Lg.i("SysLogin", "  type=" + a.type + " name=" + a.name);
            }
        } catch (Throwable t) {
            Lg.i("SysLogin", "list ERR " + t);
        }
        if (sys.length > 0) {
            uiState.setSystemAccount(mask(sys[0].name));
        }

        ComposeView compose = LoginCompose.createView(this, uiState, new LoginPageActions() {
            @Override public void close() { finish(); }
            @Override public void systemLogin() { LoginActivity.this.systemLogin(); }
            @Override public void submitPassword() { LoginActivity.this.submitPassword(); }
            @Override public void submitCode() { LoginActivity.this.submitCode(); }
            @Override public void resendCode() { LoginActivity.this.resendCode(); }
            @Override public void startQrLogin() { LoginActivity.this.startQrLogin(); }
            @Override public void cancelQrLogin() { LoginActivity.this.cancelQrLogin(); }
            @Override public void manualWebLogin() { LoginActivity.this.manualWebLogin(); }
            @Override public void backToForm() { LoginActivity.this.backToForm(); }
        }, web);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        root.setPadding(0, 0, 0, 0);
        root.addView(compose, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        Edge.applyColumnWidth(this, root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportZoom(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setUserAgentString(Cloud.WEB_UA);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            public boolean shouldOverrideUrlLoading(WebView v, String url) { return false; }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(v, url, favicon);
                Lg.i("MifitLogin", "web start " + url);
            }

            @Override
            public void onReceivedError(WebView v, int errorCode, String description, String failingUrl) {
                super.onReceivedError(v, errorCode, description, failingUrl);
                Lg.w("MifitLogin", "web error " + errorCode + " " + description + " " + failingUrl);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                super.onPageFinished(v, url);
                Lg.i("MifitLogin", "web finish " + url);
                pageReady = true;
                h.postDelayed(() -> autoDismissCookie(v), 900);
                h.postDelayed(() -> autoDismissCookie(v), 2200);
                h.postDelayed(() -> autoDismissCookie(v), 4000);
                if (url != null && (url.contains("/identity/") || url.contains("authStart"))) {
                    h.postDelayed(LoginActivity.this::onVerifyPageReady, 1200);
                    h.postDelayed(LoginActivity.this::onVerifyPageReady, 2800);
                }
                h.postDelayed(new Runnable() {
                    public void run() { maybeFillCredentials(); }
                }, 450);
                h.postDelayed(new Runnable() {
                    public void run() { inspectLoginPage(); }
                }, 900);
            }
        });

        startAt = System.currentTimeMillis();
        if (freshLogin) {
            uiState.setTip("请登录小米账号");
            clearWebSessionAndLoad();
        } else {
            web.loadUrl(LOGIN_URL);
        }
        String hint = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_LOGIN_HINT);
        if (hint != null && hint.trim().length() > 0) uiState.setTip(hint.trim());
        h.postDelayed(watch, 900);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        View root = findViewById(android.R.id.content);
        if (root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0) {
            Edge.applyColumnWidth(this, ((ViewGroup) root).getChildAt(0));
        }
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void loadLoginUrl() {
        if (webLoadStarted || isFinishing()) return;
        webLoadStarted = true;
        pageReady = false;
        web.loadUrl(LOGIN_URL);
    }

    /** 显式重新授权时不能让上一个账号的 SSO Cookie 自动换 token。 */
    private void clearWebSessionAndLoad() {
        try {
            web.stopLoading();
            web.clearCache(true);
            web.clearHistory();
            WebStorage.getInstance().deleteAllData();
        } catch (Throwable ignored) {
        }
        CookieManager cm = CookieManager.getInstance();
        cm.removeAllCookies(new android.webkit.ValueCallback<Boolean>() {
            @Override public void onReceiveValue(Boolean value) {
                cm.flush();
                runOnUiThread(new Runnable() {
                    public void run() { loadLoginUrl(); }
                });
            }
        });
        h.postDelayed(new Runnable() {
            public void run() { loadLoginUrl(); }
        }, 1500);
    }

    /** 登录完成后 passToken 会落在这个域的 cookie 里 */
    private final Runnable watch = new Runnable() {
        public void run() {
            if (busy) return;
            int stage = uiState.getStage();
            if (stage != LoginPageState.WEB && stage != LoginPageState.CODE) {
                h.postDelayed(this, 900);
                return;
            }
            maybeFillCredentials();
            String ck = CookieManager.getInstance().getCookie("https://account.xiaomi.com");
            if (ck != null && !inIdentityFlow()) {
                String pt = cookieValue(ck, "passToken");
                if (pt != null && pt.length() > 0 && !tokenExchanging) {
                    cancelPasswordFallback();
                    busy = true;
                    dismissWebWindow();
                    dismissHiddenHost();
                    finishLogin(ck, pt);
                    return;
                }
            }
            inspectLoginPage();
            if (uiState.getStage() == LoginPageState.WEB && uiState.getBusy()
                    && passwordSubmitAt > 0
                    && System.currentTimeMillis() - passwordSubmitAt > 20000) {
                passwordSubmitAt = 0;
                uiState.setBusy(false);
                uiState.setChallenge(true);
                uiState.setChallengeText("请在网页中完成登录");
                Toast.makeText(LoginActivity.this, "已切换为网页内手动完成", Toast.LENGTH_SHORT).show();
            }
            if (System.currentTimeMillis() - startAt > 600000) {
                busy = true;
                Toast.makeText(LoginActivity.this, "登录超时，回 App 再试一次", Toast.LENGTH_SHORT).show();
                setResult(RESULT_CANCELED);
                finish();
                return;
            }
            h.postDelayed(this, 900);
        }
    };

    private void cancelPasswordFallback() {
        if (passwordFallback != null) {
            h.removeCallbacks(passwordFallback);
            passwordFallback = null;
        }
    }

    private void cancelTokenTimeout() {
        if (tokenTimeout != null) {
            h.removeCallbacks(tokenTimeout);
            tokenTimeout = null;
        }
    }

    private void finishLogin(final String ck, final String pt) {
        finishLogin(cookieValue(ck, "userId"), cookieValue(ck, "cUserId"), pt);
    }

    private void finishLogin(final String uid, final String cid, final String pt) {
        final int gen = ++loginGeneration;
        tokenExchanging = true;
        uiState.setBusy(true);
        uiState.setChallenge(false);
        uiState.setError("");
        uiState.setTip("正在接入小米健康云…");
        Lg.i("MifitLogin", "passToken found, exchanging cloud token");

        cancelTokenTimeout();
        tokenTimeout = new Runnable() {
            @Override public void run() {
                if (gen != loginGeneration || !tokenExchanging || isFinishing()) return;
                tokenExchanging = false;
                busy = false;
                uiState.setBusy(false);
                uiState.setChallenge(true);
                uiState.setChallengeText("云端接入超时，请重试或改用扫码登录");
                uiState.setError("网络较慢，登录确认超时");
                Lg.i("MifitLogin", "cloud token exchange timeout");
            }
        };
        h.postDelayed(tokenTimeout, 45000);

        new Thread(new Runnable() {
            public void run() {
                String err = null;
                try {
                    Cloud cl = new Cloud();
                    String did = loginDeviceId != null ? loginDeviceId : Cloud.newDeviceId();
                    cl.loginByPassToken(pt, uid == null ? "" : uid, cid == null ? "" : cid, did);
                    CloudStore.save(LoginActivity.this, cl);
                } catch (Exception e) {
                    Lg.i("MifitLogin", "pass login fail " + e);
                    err = Say.human(e, "登录没换成健康云凭据");
                }
                final String ferr = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (gen != loginGeneration) return;
                        cancelTokenTimeout();
                        tokenExchanging = false;
                        if (ferr != null && (inIdentityFlow() || uiState.getStage() == LoginPageState.WEB)) {
                            busy = false;
                            uiState.setBusy(false);
                            uiState.setChallenge(true);
                            uiState.setChallengeText("请先在网页完成验证码或安全确认");
                            Lg.i("MifitLogin", "ignore temporary token before verification finished");
                            h.postDelayed(watch, 900);
                            return;
                        }
                        if (ferr == null) {
                            Lg.i("MifitLogin", "cloud login success");
                            Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                            setResult(RESULT_OK);
                            finish();
                            return;
                        }
                        attempt++;
                        if (attempt >= 2) {
                            uiState.setTip("没成功：" + ferr + "，可换扫码登录");
                            busy = true;
                            uiState.setBusy(false);
                            return;
                        }
                        CookieManager.getInstance().removeAllCookies(null);
                        CookieManager.getInstance().flush();
                        webLoadStarted = false;
                        loadLoginUrl();
                        startAt = System.currentTimeMillis();
                        busy = false;
                        fillAttempted = true;
                        pendingUser = null;
                        pendingPass = null;
                        uiState.setBusy(false);
                        uiState.setError("没成功：" + ferr);
                        uiState.showForm();
                        h.postDelayed(watch, 900);
                    }
                });
            }
        }).start();
    }

    private static String cookieValue(String all, String name) {
        if (all == null) return null;
        for (String kv : all.split(";")) {
            String t = kv.trim();
            if (t.startsWith(name + "=")) {
                return Uri.decode(t.substring(name.length() + 1));
            }
        }
        return null;
    }

    private void submitPassword() {
        final String u = uiState.getAccount() == null ? "" : uiState.getAccount().trim();
        final String p = uiState.getPassword() == null ? "" : uiState.getPassword();
        if (u.length() == 0 || p.length() == 0) {
            uiState.setError("请输入账号和密码");
            return;
        }

        cancelPasswordFallback();
        final int gen = ++loginGeneration;
        final String deviceId = Cloud.newDeviceId();
        loginDeviceId = deviceId;
        passwordSubmitAt = System.currentTimeMillis();
        uiState.setError("");
        uiState.setChallenge(false);
        uiState.setChallengeText("");
        uiState.setBusy(true);
        uiState.setTip("正在登录小米账号…");
        Lg.i("MifitLogin", "direct password submit");

        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject r = null;
                Exception err = null;
                try {
                    r = Cloud.passwordLogin(u, p, deviceId);
                } catch (Exception e) {
                    err = e;
                }
                final JSONObject resp = r;
                final Exception ferr = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (gen != loginGeneration || isFinishing()) return;
                        uiState.setBusy(false);
                        passwordSubmitAt = 0;

                        if (ferr != null) {
                            Lg.i("MifitLogin", "direct password error", ferr);
                            uiState.setError("网络异常，可改用网页登录");
                            fallbackToWeb("网络较慢，可直接在网页中登录");
                            return;
                        }

                        int code = resp.optInt("code", -1);
                        String pt = resp.optString("passToken", "");
                        String uid = resp.optString("userId", "");
                        String cid = resp.optString("cUserId", "");
                        int securityStatus = resp.optInt("securityStatus", 0);
                        String captcha = resp.optString("captchaUrl", "");
                        String notice = resp.optString("notificationUrl", "");
                        Lg.i("MifitLogin", "direct password code=" + code
                                + " security=" + securityStatus
                                + " captcha=" + (captcha.length() > 0)
                                + " notice=" + (notice.length() > 0)
                                + " hasPassToken=" + (pt.length() > 0));

                        if (code == 0 && pt.length() > 0) {
                            busy = true;
                            finishLogin(uid, cid, pt);
                            return;
                        }

                        boolean invalidCredentials = code == 70016;
                        boolean needVerify = !invalidCredentials && (
                                captcha.length() > 0
                                || notice.length() > 0
                                || code == 87001
                                || securityStatus != 0);
                        String desc = resp.optString("description",
                                resp.optString("desc", "登录失败"));
                        if (needVerify) {
                            String verifyUrl = notice.length() > 0 ? notice : captcha;
                            fallbackToVerify(verifyUrl);
                        } else {
                            uiState.showForm();
                            uiState.setChallenge(false);
                            uiState.setChallengeText("");
                            uiState.setError(invalidCredentials
                                    ? "账号或密码不正确，或小米要求网页验证；可点下方网页登录"
                                    : desc + "，也可点下方网页登录");
                        }
                    }
                });
            }
        }).start();
    }

    private void fallbackToVerify(String url) {
        pendingUser = null;
        pendingPass = null;
        fillAttempted = true;
        tabClicked = true;
        assisted = false;
        passwordSubmitAt = 0;
        busy = false;
        tokenExchanging = false;
        smsAutoSent = false;
        smsPhone = "";
        pendingVerifyUrl = url == null || url.trim().length() == 0 ? LOGIN_URL : url;
        uiState.setBusy(false);
        uiState.setError("");
        uiState.showCode("短信验证码", "正在打开小米安全验证…");
        ensureHiddenHost(pendingVerifyUrl);
        h.removeCallbacks(watch);
        h.postDelayed(watch, 700);
    }

    /** 验证页出现后读安全手机号并自动发一次短信。 */
    private void checkVerifyError() {
        if (web == null || isFinishing()) return;
        if (tokenExchanging || uiState.getStage() != LoginPageState.CODE) return;
        web.evaluateJavascript(
                "(function(){try{return (document.body&&document.body.innerText||'').slice(0,600);}catch(e){return '';}})()",
                value -> {
                    String txt = jsString(value);
                    if (txt == null) return;
                    if (txt.matches("(?s).*(验证码错误|验证码不正确|校验码错误|已过期|验证失败|请求过于频繁).*")) {
                        uiState.setBusy(false);
                        uiState.setError("验证码不正确或已过期，可点获取验证码重发");
                    } else {
                        uiState.setBusy(false);
                        if (uiState.getError().length() == 0) {
                            uiState.setTip("验证中，请稍候…");
                        }
                    }
                });
    }

    private void onVerifyPageReady() {
        if (web == null) return;
        web.evaluateJavascript(
                "(function(){try{var t=(document.body&&document.body.innerText||'');"
                        + "var m=t.match(/\\+?86?[\\s-]?1\\d{2}[\\s*-]*\\**\\d{0,4}\\**\\d{0,4}/);"
                        + "return m?m[0]:'';}catch(e){return '';}})()",
                value -> {
                    String phone = jsString(value);
                    if (phone != null && phone.length() > 0) {
                        smsPhone = phone.trim();
                        uiState.setTip("验证码发送到 " + smsPhone);
                    } else {
                        uiState.setTip("请输入短信验证码");
                    }
                    if (!smsAutoSent) {
                        smsAutoSent = true;
                        h.postDelayed(() -> {
                            if (web != null) sendSmsCode();
                            uiState.setTip((smsPhone.length() > 0
                                    ? "验证码已发送到 " + smsPhone
                                    : "验证码已发送") + "，未收到可点获取验证码");
                        }, 400);
                    }
                });
    }

    private void fallbackToWeb(String message) {
        fallbackToWeb(message, LOGIN_URL);
    }

    private void fallbackToWeb(String message, String url) {
        pendingUser = null;
        pendingPass = null;
        pendingVerifyUrl = url == null || url.trim().length() == 0 ? LOGIN_URL : url;
        fillAttempted = true;
        tabClicked = true;
        assisted = false;
        passwordSubmitAt = 0;
        busy = false;
        uiState.setBusy(false);
        uiState.setChallenge(true);
        uiState.setChallengeText(message);
        uiState.showWeb(message);
        h.removeCallbacks(watch);
        h.postDelayed(watch, 600);
        h.postDelayed(this::loadVerifyPage, 250);
    }

    private void autoDismissCookie(WebView v) {
        if (isFinishing() || v == null) return;
        tapByText(v, "同意并关闭提示");
    }

    /**
     * 按文字找元素并派发真实触摸事件。网页里的 .click() 会被当成不可信事件，
     * 部分按钮（获取验证码）必须走真实触摸才会发请求。
     */
    private void tapByText(WebView v, String label) {
        if (isFinishing() || v == null) return;
        String js = "(function(){try{var want='" + label + "';var best=null,ba=1e9;"
                + "var n=document.querySelectorAll('button,a,div,span,p,li');"
                + "for(var i=0;i<n.length;i++){var t=(n[i].innerText||'').replace(/\\s+/g,'');"
                + "if(t===want||(t.indexOf(want)===0&&t.length<=want.length+14)){"
                + "var r=n[i].getBoundingClientRect();"
                + "if(r.width>8&&r.height>6){var a=r.width*r.height;if(a<ba){ba=a;best=n[i];}}}}"
                + "if(!best)return '';"
                + "var r=best.getBoundingClientRect();"
                + "return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2,"
                + "cw:document.documentElement.clientWidth||window.innerWidth});"
                + "}catch(e){return '';}})()";
        v.evaluateJavascript(js, value -> {
            String raw = jsString(value);
            if (raw == null || raw.length() == 0 || "null".equals(raw)) {
                Lg.i("MifitLogin", "tap miss " + label);
                return;
            }
            try {
                JSONObject o = new JSONObject(raw);
                int cw = o.optInt("cw", 0);
                float scale = cw > 0 ? (float) web.getWidth() / (float) cw : 1f;
                float x = (float) o.optDouble("x", 0) * scale;
                float y = (float) o.optDouble("y", 0) * scale;
                Lg.i("MifitLogin", "tap " + label + " at " + x + "," + y);
                dispatchTap(x, y);
            } catch (Throwable t) {
                Lg.w("MifitLogin", "tap parse fail " + raw, t);
            }
        });
    }

    private void dispatchTap(float x, float y) {
        try {
            long now = android.os.SystemClock.uptimeMillis();
            final android.view.MotionEvent down = android.view.MotionEvent.obtain(
                    now, now, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
            down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            web.dispatchTouchEvent(down);
            down.recycle();
            h.postDelayed(() -> {
                try {
                    long up = android.os.SystemClock.uptimeMillis();
                    android.view.MotionEvent e = android.view.MotionEvent.obtain(
                            up, up, android.view.MotionEvent.ACTION_UP, x, y, 0);
                    e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                    web.dispatchTouchEvent(e);
                    e.recycle();
                } catch (Throwable ignored) {}
            }, 70);
        } catch (Throwable t) {
            Lg.w("MifitLogin", "dispatchTap fail", t);
        }
    }

    private boolean inIdentityFlow() {
        try {
            String url = web == null ? null : web.getUrl();
            if (url == null || url.length() == 0) url = pendingVerifyUrl;
            return url != null && (url.contains("/identity/") || url.contains("authStart"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void loadVerifyPage() {
        if (isFinishing()) return;
        dismissHiddenHost();
        showWebWindow(pendingVerifyUrl == null ? LOGIN_URL : pendingVerifyUrl);
    }

    /** 验证页用独立不透明窗口承载，避免嵌在 Compose 浮层里白屏。 */
    private void showWebWindow(String url) {
        if (isFinishing() || web == null) return;
        if (webDialog != null && webDialog.isShowing()) {
            try {
                web.loadUrl(url);
            } catch (Throwable ignored) {}
            return;
        }
        try {
            WebViewGroup parent = new WebViewGroup(this, web);
            webDialog = new android.app.Dialog(this,
                    android.R.style.Theme_Material_Light_Dialog_NoActionBar);
            android.view.Window w = webDialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawableResource(android.R.color.white);
                w.setDimAmount(0.42f);
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            }
            webDialog.setCanceledOnTouchOutside(false);
            webDialog.setContentView(parent.build(url));
            webDialog.setOnDismissListener(d -> parent.release());
            webDialog.show();
            int widthPx = (int) (getResources().getDisplayMetrics().widthPixels * 0.94f);
            if (w != null) w.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT);
            Lg.i("MifitLogin", "load verify url=" + url);
        } catch (Throwable t) {
            Lg.w("MifitLogin", "show web window failed", t);
            pendingVerifyUrl = LOGIN_URL;
        }
    }

    android.app.Dialog currentWebDialog() {
        return webDialog;
    }

    /** 把小米验证页放进屏幕外的独立窗口跑 JS，界面全部用原生控件。 */
    private void ensureHiddenHost(String url) {
        if (isFinishing() || web == null) return;
        try {
            if (hiddenHost != null && hiddenHost.isShowing()) {
                web.loadUrl(url);
                return;
            }
            dismissWebWindow();
            FrameLayout holder = new FrameLayout(this);
            if (web.getParent() instanceof ViewGroup) {
                ((ViewGroup) web.getParent()).removeView(web);
            }
            holder.addView(web, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            hiddenHost = new android.app.Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
            android.view.Window w = hiddenHost.getWindow();
            if (w != null) {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
                w.setDimAmount(0f);
                w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            }
            hiddenHost.setContentView(holder);
            hiddenHost.show();
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sh = getResources().getDisplayMetrics().heightPixels;
            if (w != null) {
                android.view.WindowManager.LayoutParams lp = w.getAttributes();
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                lp.x = -(sw + 400);
                lp.y = 0;
                lp.width = sw;
                lp.height = sh;
                w.setAttributes(lp);
            }
            Lg.i("MifitLogin", "hidden verify host ready " + url);
            web.loadUrl(url);
        } catch (Throwable t) {
            Lg.w("MifitLogin", "hidden host failed", t);
        }
    }

    private void dismissHiddenHost() {
        try {
            if (hiddenHost != null && hiddenHost.isShowing()) hiddenHost.dismiss();
        } catch (Throwable ignored) {}
        hiddenHost = null;
    }

    private void dismissWebWindow() {
        try {
            if (webDialog != null && webDialog.isShowing()) webDialog.dismiss();
        } catch (Throwable ignored) {}
        webDialog = null;
    }

    private void manualWebLogin() {
        cancelPasswordFallback();
        cancelTokenTimeout();
        loginGeneration++;
        tokenExchanging = false;
        busy = false;
        pendingUser = null;
        pendingPass = null;
        fillAttempted = true;
        tabClicked = true;
        assisted = false;
        passwordSubmitAt = 0;
        uiState.setError("");
        uiState.setBusy(false);
        String keep = pendingVerifyUrl;
        if (keep == null || !(keep.contains("/identity/") || keep.contains("authStart"))) {
            keep = LOGIN_URL;
        }
        pendingVerifyUrl = keep;
        uiState.showWeb("请在弹出的窗口完成登录");
        h.removeCallbacks(watch);
        h.postDelayed(watch, 600);
        h.postDelayed(this::loadVerifyPage, 200);
    }

    private void backToForm() {
        dismissWebWindow();
        dismissHiddenHost();
        cancelPasswordFallback();
        cancelTokenTimeout();
        loginGeneration++;
        tokenExchanging = false;
        busy = false;
        pendingUser = null;
        pendingPass = null;
        fillAttempted = true;
        tabClicked = true;
        assisted = false;
        passwordSubmitAt = 0;
        uiState.showForm();
        h.removeCallbacks(watch);
        h.postDelayed(watch, 600);
    }

    private void submitCode() {
        String code = uiState.getCode() == null ? "" : uiState.getCode().trim();
        if (code.length() == 0) {
            uiState.setError("请输入验证码");
            return;
        }
        if (web == null) return;
        uiState.setError("");
        uiState.setBusy(true);
        final String js = String.format(FILL_ONLY_JS, JSONObject.quote(code));
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                String result = jsString(value);
                if ("missing".equals(result) || (result != null && result.startsWith("error"))) {
                    uiState.setBusy(false);
                    uiState.setError("请在网页验证里输入验证码");
                    return;
                }
                uiState.setTip("验证中");
                h.postDelayed(() -> tapByText(web, "确定"), 260);
                h.postDelayed(() -> tapByText(web, "确认"), 900);
                h.postDelayed(new Runnable() {
                    public void run() { inspectLoginPage(); }
                }, 1600);
                h.postDelayed(LoginActivity.this::checkVerifyError, 3200);
            }
        });
    }

    private void resendCode() {
        if (web == null) return;
        uiState.setTip("正在重发");
        sendSmsCode();
        h.postDelayed(new Runnable() {
            public void run() { inspectLoginPage(); }
        }, 1000);
    }

    /** 用真实触摸点“获取验证码/重新发送”。 */
    private void sendSmsCode() {
        tapByText(web, "获取验证码");
        h.postDelayed(() -> tapByText(web, "重新发送"), 900);
        h.postDelayed(() -> tapByText(web, "发送验证码"), 1800);
        h.postDelayed(this::probeSmsResult, 2600);
    }

    /** 读回页面状态，判断短信是否真的发出了。 */
    private void probeSmsResult() {
        if (web == null) return;
        web.evaluateJavascript(
                "(function(){var t=(document.body.innerText||'').replace(/\\s+/g,' ');"
                        + "return t.slice(0,400);})()",
                value -> {
                    String txt = jsString(value);
                    if (txt == null) return;
                    Lg.i("MifitLogin", "sms probe " + txt);
                    if (txt.contains("秒后") || txt.contains("重新发送") || txt.contains("已发送")) {
                        uiState.setTip("验证码已发出，请查收短信");
                    } else if (txt.contains("过于频繁") || txt.contains("频繁")) {
                        uiState.setError("请求过于频繁，请稍后再试");
                    } else if (txt.contains("不支持") || txt.contains("无法接收")) {
                        uiState.setError("该安全手机暂不支持短信验证，请用网页验证");
                    }
                });
    }

    private void cancelQrLogin() {
        qrGeneration++;
        QrLoginState qr = uiState.getQr();
        qr.setVisible(false);
        qr.setBusy(false);
    }

    private void startQrLogin() {
        final int gen = ++qrGeneration;
        final QrLoginState qr = uiState.getQr();
        qr.setVisible(true);
        qr.setBusy(true);
        qr.setError("");
        qr.setImage(null);
        qr.setStatus("加载中");

        final String dev = Cloud.newDeviceId();
        new Thread(new Runnable() {
            public void run() {
                try {
                    final org.json.JSONObject ch = Cloud.startQr(dev);
                    final Bitmap bmp = downloadBitmap(ch.optString("qr", ""));
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (gen != qrGeneration || isFinishing()) return;
                            qr.setImage(bmp);
                            qr.setStatus("扫码确认登录");
                        }
                    });

                    final org.json.JSONObject res = Cloud.pollQr(ch.optString("lp", ""), dev);
                    if (gen != qrGeneration || isFinishing()) return;

                    Cloud cl = new Cloud();
                    cl.exchangeSts(res, dev);
                    CloudStore.save(LoginActivity.this, cl);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (gen != qrGeneration) return;
                            qr.setBusy(false);
                            qr.setVisible(false);
                            Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                            setResult(RESULT_OK);
                            finish();
                        }
                    });
                } catch (final Exception e) {
                    Lg.i("mfit", "qr login fail " + e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (gen != qrGeneration || isFinishing()) return;
                            qr.setBusy(false);
                            qr.setError(Say.human(e, "扫码没确认成功"));
                            qr.setStatus("");
                        }
                    });
                }
            }
        }).start();
    }

    private static Bitmap downloadBitmap(String url) throws Exception {
        if (url == null || url.length() == 0) throw new Exception("二维码地址为空");
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) Mi 14 Ultra");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("二维码图片 HTTP " + code);
            java.io.InputStream is = c.getInputStream();
            try {
                Bitmap bmp = BitmapFactory.decodeStream(is);
                if (bmp == null) throw new Exception("二维码图片解码失败");
                return bmp;
            } finally {
                is.close();
            }
        } finally {
            c.disconnect();
        }
    }

    private void maybeFillCredentials() {
        if (busy || fillAttempted || pendingUser == null || pendingPass == null) return;
        if (uiState.getStage() != LoginPageState.WEB || web == null) return;
        if (!pageReady) return;

        if (!tabClicked) {
            tabClicked = true;
            web.evaluateJavascript(CLICK_PASSWORD_TAB_JS, null);
            h.postDelayed(new Runnable() {
                public void run() { maybeFillCredentials(); }
            }, 650);
            return;
        }

        fillAttempted = true;
        final String js = String.format(FILL_PASSWORD_JS,
                JSONObject.quote(pendingUser), JSONObject.quote(pendingPass));
        pendingUser = null;
        pendingPass = null;
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                String result = jsString(value);
                Lg.i("MifitLogin", "fill credential result=" + result);
                if ("missing".equals(result) || (result != null && result.startsWith("error"))) {
                    cancelPasswordFallback();
                    passwordSubmitAt = 0;
                    uiState.setBusy(false);
                    uiState.setChallenge(true);
                    uiState.setChallengeText("页面结构已变化，请直接在网页中输入");
                    uiState.setTip("请在网页中完成登录");
                } else {
                    uiState.setTip("正在提交登录…");
                    h.postDelayed(new Runnable() {
                        public void run() { inspectLoginPage(); }
                    }, 1300);
                }
            }
        });
    }

    private void inspectLoginPage() {
        if (busy || web == null) return;
        int stage = uiState.getStage();
        if (stage != LoginPageState.WEB && stage != LoginPageState.CODE) return;
        String url = web.getUrl();
        if (url == null || !url.contains("xiaomi.com")) return;
        web.evaluateJavascript(DETECT_LOGIN_JS, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                try {
                    String json = jsString(value);
                    if (json.length() == 0) return;
                    JSONObject o = new JSONObject(json);
                    String mode = o.optString("mode", "none");
                    String kind = o.optString("kind", "需要完成安全验证");
                    String error = o.optString("error", "");

                    if ("slider".equals(mode)) {
                        assisted = false;
                        if (uiState.getStage() != LoginPageState.WEB) {
                            uiState.showWeb("请完成网页验证");
                        }
                        uiState.setChallenge(true);
                        uiState.setChallengeText(kind);
                        uiState.setBusy(false);
                        return;
                    }

                    if ("otp".equals(mode) && assisted) {
                        if (uiState.getStage() != LoginPageState.CODE) {
                            uiState.setCode("");
                            uiState.showCode(kind, "验证码已发送，输入后会自动填入小米官方页面。");
                        } else {
                            uiState.setCodeKind(kind);
                        }
                        uiState.setChallenge(false);
                        uiState.setChallengeText("");
                        uiState.setBusy(false);
                    }

                    if (error.length() > 0) {
                        uiState.setError(error);
                        uiState.setBusy(false);
                        if (uiState.getStage() == LoginPageState.CODE
                                && (error.contains("密码") || error.contains("账号"))) {
                            assisted = false;
                            uiState.showForm();
                            uiState.setError(error);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static String jsString(String value) {
        if (value == null) return "";
        try {
            Object o = new JSONTokener(value).nextValue();
            return o == null ? "" : o.toString();
        } catch (Throwable t) {
            return value;
        }
    }

    private static final String CLICK_PASSWORD_TAB_JS =
            "(function(){" +
            "function vis(e){if(!e)return false;var r=e.getBoundingClientRect();" +
            "var s=getComputedStyle(e);return r.width>10&&r.height>10&&s.display!=='none'&&s.visibility!=='hidden';}" +
            "var nodes=Array.prototype.slice.call(document.querySelectorAll('a,button,div,span,li'));" +
            "for(var i=0;i<nodes.length;i++){var e=nodes[i];if(!vis(e))continue;" +
            "var t=(e.innerText||'').replace(/\\s+/g,'');" +
            "if(t==='账号密码登录'||t==='密码登录'||t==='账号登录'){e.click();return 'clicked';}}" +
            "return 'none';})();";

    private static final String FILL_PASSWORD_JS =
            "(function(u,p){" +
            "function vis(e){if(!e)return false;var r=e.getBoundingClientRect();" +
            "var s=getComputedStyle(e);return r.width>20&&r.height>10&&s.display!=='none'&&s.visibility!=='hidden';}" +
            "function setVal(el,v){el.focus();" +
            "var proto=el.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;" +
            "var d=Object.getOwnPropertyDescriptor(proto,'value');" +
            "if(d&&d.set){d.set.call(el,v);}else{el.value=v;}" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));}" +
            "var all=Array.prototype.slice.call(document.querySelectorAll('input')).filter(vis);" +
            "var user=document.querySelector('#username,#account,#userId,input[name=\"account\"],input[name=\"username\"],input[name=\"user\"],input[type=\"tel\"],input[type=\"email\"]');" +
            "if(!vis(user)){user=all.filter(function(i){return i.type!=='password'&&i.type!=='hidden'&&i.type!=='checkbox'&&i.type!=='radio';})[0];}" +
            "var pass=document.querySelector('#pwd,#password,input[name=\"password\"],input[type=\"password\"]');" +
            "if(!vis(user)||!vis(pass))return 'missing';" +
            "setVal(user,u);setVal(pass,p);" +
            "var btn=document.querySelector('#login-button,#btn-login,.login-btn,.btn-login,button[type=\"submit\"],input[type=\"submit\"]');" +
            "if(!vis(btn)){var bs=Array.prototype.slice.call(document.querySelectorAll('button,a,div[role=\"button\"],input[type=\"button\"]')).filter(vis);" +
            "btn=bs.filter(function(b){return /登\\s*录|登\\s*入/.test((b.innerText||b.value||'').trim());})[0];}" +
            "setTimeout(function(){try{if(btn){btn.click();}else{var f=pass.form||user.form;" +
            "if(f&&f.requestSubmit){f.requestSubmit();}else if(f){f.submit();}}}catch(e){}},150);" +
            "return 'submitted';})(%s,%s);";

    private static final String FILL_ONLY_JS =
            "(function(code){" +
            "function vis(e){if(!e)return false;var r=e.getBoundingClientRect();" +
            "var s=getComputedStyle(e);return r.width>20&&r.height>10&&s.display!=='none'&&s.visibility!=='hidden';}" +
            "function setVal(el,v){el.focus();" +
            "var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');" +
            "if(d&&d.set){d.set.call(el,v);}else{el.value=v;}" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));}" +
            "var box=document.querySelector('input[autocomplete=\"one-time-code\"],#code,#captcha,input[name=\"code\"],input[name=\"captcha\"],input[name*=\"verifyCode\"],input[placeholder*=\"验证码\"],input[placeholder*=\"校验码\"],input[placeholder*=\"动态码\"]');" +
            "if(!box){var ins=Array.prototype.slice.call(document.querySelectorAll('input')).filter(function(i){return vis(i)&&i.type!=='hidden'&&i.type!=='checkbox'&&i.type!=='radio'&&i.type!=='password';});" +
            "box=ins[0];}" +
            "if(!box)return 'missing';" +
            "setVal(box,code);" +
            "return 'filled';})(%s);";

    private static final String FILL_CODE_JS =
            "(function(code){" +
            "function vis(e){if(!e)return false;var r=e.getBoundingClientRect();" +
            "var s=getComputedStyle(e);return r.width>20&&r.height>10&&s.display!=='none'&&s.visibility!=='hidden';}" +
            "function setVal(el,v){el.focus();" +
            "var d=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');" +
            "if(d&&d.set){d.set.call(el,v);}else{el.value=v;}" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));}" +
            "var inputs=Array.prototype.slice.call(document.querySelectorAll('input')).filter(vis);" +
            "var box=document.querySelector('input[autocomplete=\"one-time-code\"],#code,#captcha,input[name=\"code\"],input[name=\"captcha\"],input[name*=\"verifyCode\"],input[placeholder*=\"验证码\"],input[placeholder*=\"校验码\"],input[placeholder*=\"动态码\"]');" +
            "if(!vis(box)){box=inputs.filter(function(i){return i.type!=='password'&&i.type!=='hidden'&&i.type!=='checkbox'&&i.type!=='radio'&&/code|captcha|otp|verify/i.test((i.name||'')+(i.id||''));})[0];}" +
            "if(!vis(box))return 'missing';" +
            "setVal(box,code);" +
            "var btn=null;var bs=Array.prototype.slice.call(document.querySelectorAll('button,a,div[role=\"button\"],input[type=\"submit\"]')).filter(vis);" +
            "for(var i=0;i<bs.length;i++){var t=(bs[i].innerText||bs[i].value||'').replace(/\\s+/g,'');" +
            "if(/重新发送|再次发送|获取验证码|发送验证码|语音/.test(t))continue;" +
            "if(/确定|确认|验证|提交|登录|下一步/.test(t)){btn=bs[i];break;}}" +
            "setTimeout(function(){try{if(btn){btn.click();}else if(box.form&&box.form.requestSubmit){box.form.requestSubmit();}else if(box.form){box.form.submit();}}catch(e){}},120);" +
            "return 'submitted';})(%s);";

    private static final String RESEND_CODE_JS =
            "(function(){" +
            "function vis(e){if(!e)return false;var r=e.getBoundingClientRect();" +
            "var s=getComputedStyle(e);return r.width>20&&r.height>10&&s.display!=='none'&&s.visibility!=='hidden';}" +
            "var nodes=Array.prototype.slice.call(document.querySelectorAll('button,a,div,span')).filter(vis);" +
            "for(var i=0;i<nodes.length;i++){var t=(nodes[i].innerText||'').replace(/\\s+/g,'');" +
            "if(/重新发送|再次发送|获取验证码|发送验证码/.test(t)){nodes[i].click();return 'resent';}}" +
            "return 'missing';})();";

    private static final String DETECT_LOGIN_JS =
            "(function(){" +
            "function vis(e){if(!e)return false;var r=e.getBoundingClientRect();" +
            "var s=getComputedStyle(e);return r.width>16&&r.height>10&&s.display!=='none'&&s.visibility!=='hidden'&&s.opacity!=='0';}" +
            "var text=(document.body&&document.body.innerText||'').replace(/\\s+/g,' ');" +
            "var url=location.href;" +
            "var slider=false;var kind='需要完成安全验证';" +
            "var sliderSels=['#nc_1_wrapper','.nc-container','#geetest_panel','.geetest_panel','iframe[src*=\"captcha\"]','iframe[src*=\"verify\"]','img[src*=\"captcha\"]','[class*=\"slider\"]','[class*=\"captcha-image\"]'];" +
            "for(var i=0;i<sliderSels.length;i++){var es=document.querySelectorAll(sliderSels[i]);" +
            "for(var j=0;j<es.length;j++){if(vis(es[j])){slider=true;break;}}if(slider)break;}" +
            "if(!slider&&/拖动滑块|向右拖动|滑动验证|请完成安全验证|图形验证码|点选|按顺序点击|拼图验证/.test(text)){slider=true;}" +
            "if(!slider&&/captcha|geetest|nc\\/check|secondauth|two[-_]?factor|mfa/i.test(url)&&!/短信|邮箱|动态口令/.test(text)){slider=true;}" +
            "var otpInput=false;var codeEls=document.querySelectorAll('input[autocomplete=\"one-time-code\"],#code,#captcha,input[name=\"code\"],input[name=\"captcha\"],input[name*=\"verifyCode\"],input[placeholder*=\"验证码\"],input[placeholder*=\"校验码\"],input[placeholder*=\"动态码\"]');" +
            "for(var c=0;c<codeEls.length;c++){if(vis(codeEls[c])&&codeEls[c].type!=='password'){otpInput=true;break;}}" +
            "var otpText=/验证码已发送|已向.{0,20}发送|输入短信验证码|短信验证码|邮箱验证码|邮件验证码|输入.{0,8}验证码|六位验证码|动态口令|身份验证器/.test(text);" +
            "var otp=!slider&&(otpInput||otpText);" +
            "if(/邮箱|邮件/.test(text)){kind='邮箱验证码';}else if(/动态口令|验证器|令牌/.test(text)){kind='动态口令';}else{kind='短信验证码';}" +
            "var mode='none';if(slider){mode='slider';kind='需要完成滑块或图形验证';}else if(otp){mode='otp';}" +
            "var err='';var nodes=document.querySelectorAll('.error,.error-tip,.tip-error,#errorMsg,.login-error,.form-error,[class*=\"error\"]');" +
            "for(var k=0;k<nodes.length;k++){var n=nodes[k];if(!vis(n))continue;var t=(n.innerText||'').replace(/\\s+/g,' ').trim();" +
            "if(t.length>=2&&t.length<=90&&/(密码|账号|验证码|登录失败|错误|锁定|尝试|过期)/.test(t)){err=t;break;}}" +
            "if(!err){var m=text.match(/(账号或密码错误|密码不正确|用户名或密码[^。]{0,30}|验证码错误[^。]{0,20}|验证码已过期[^。]{0,20}|登录失败[^。]{0,40}|尝试次数过多[^。]{0,40}|账号已被锁定[^。]{0,40})/);if(m)err=m[0];}" +
            "return JSON.stringify({mode:mode,kind:kind,error:err});})();";

    private android.accounts.Account[] xiaomiAccounts() {
        try {
            android.accounts.AccountManager am = android.accounts.AccountManager.get(this);
            android.accounts.Account[] a = am.getAccountsByType("com.xiaomi");
            return a == null ? new android.accounts.Account[0] : a;
        } catch (Throwable t) {
            return new android.accounts.Account[0];
        }
    }

    private static String mask(String n) {
        if (n == null) return "";
        if (n.length() <= 6) return n;
        return n.substring(0, 3) + "****" + n.substring(n.length() - 4);
    }

    /** 试一下系统账号能不能直接给出可用凭据；拿不到就提示用下面的账号密码 */
    private void systemLogin() {
        final android.accounts.Account[] accs = xiaomiAccounts();
        if (accs.length == 0) {
            uiState.setTip("本机没有小米账号，用下面的账号密码登录");
            return;
        }
        busy = true;
        uiState.setTip("正在向系统账号要凭据…");
        new Thread(new Runnable() {
            public void run() {
                String tok = null;
                String hitType = null;
                try {
                    android.accounts.AccountManager am = android.accounts.AccountManager.get(LoginActivity.this);
                    String[] types = {"miothealth", "passToken", "serviceToken"};
                    for (String t : types) {
                        String v = am.peekAuthToken(accs[0], t);
                        Lg.i("SysLogin", "peek " + t + " -> " + (v == null ? "null" : v.length()));
                        if (v != null && v.length() > 0) { tok = v; hitType = t; break; }
                    }
                    if (tok == null) {
                        // 缓存里没有就正式请求一次，authenticator 可能弹授权框
                        for (final String t : types) {
                            final android.accounts.AccountManager mgr = am;
                            final String[] holder = new String[1];
                            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                            mgr.getAuthToken(accs[0], t, null, LoginActivity.this,
                                    new android.accounts.AccountManagerCallback<Bundle>() {
                                        public void run(android.accounts.AccountManagerFuture<Bundle> f) {
                                            try {
                                                Bundle b = f.getResult();
                                                holder[0] = b.getString(android.accounts.AccountManager.KEY_AUTHTOKEN);
                                                android.content.Intent it = (android.content.Intent)
                                                        b.getParcelable(android.accounts.AccountManager.KEY_INTENT);
                                                Lg.i("SysLogin", "getAuthToken " + t
                                                        + " -> " + (holder[0] == null ? "null" : holder[0].length())
                                                        + " intent=" + (it != null));
                                                if (it != null) {
                                                    try { startActivity(it); } catch (Throwable ignored) { }
                                                }
                                            } catch (Throwable e) {
                                                Lg.i("SysLogin", "getAuthToken " + t + " ERR " + e);
                                            }
                                            latch.countDown();
                                        }
                                    }, null);
                            latch.await(15, java.util.concurrent.TimeUnit.SECONDS);
                            if (holder[0] != null && holder[0].length() > 0) { tok = holder[0]; hitType = t; break; }
                        }
                    }
                } catch (Throwable e) {
                    Lg.i("SysLogin", "ERR " + e);
                }
                final String f = tok;
                final String ft = hitType;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (f == null) {
                            busy = false;
                            uiState.setTip("系统账号没给出健康云凭据（普通 App 拿不到），用下面的账号密码登录");
                            return;
                        }
                        uiState.setTip("从系统账号拿到 " + ft + "，正在换健康云 token…");
                        doPassToken(f, accs[0].name, null);
                    }
                });
            }
        }).start();
    }

    private void doPassToken(final String pt, final String uid, final String cid) {
        uiState.setTip("已拿到系统账号凭据，正在换健康云 token…");
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                try {
                    Cloud cl = new Cloud();
                    String did = loginDeviceId != null ? loginDeviceId : Cloud.newDeviceId();
                    cl.loginByPassToken(pt, uid == null ? "" : uid, cid == null ? "" : cid, did);
                    CloudStore.save(LoginActivity.this, cl);
                } catch (Exception e) {
                    Lg.i("mfit", "system account login fail " + e);
                    err = Say.human(e, "系统账号凭据换不出登录态");
                }
                final String fe = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (fe == null) {
                            setResult(RESULT_OK);
                            Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                            finish();
                        } else {
                            busy = false;
                            uiState.setTip("系统凭据换不了登录态：" + fe + "，用下面的账号密码登录");
                        }
                    }
                });
            }
        }).start();
    }

    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        dismissWebWindow();
        dismissHiddenHost();
        try { web.destroy(); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
