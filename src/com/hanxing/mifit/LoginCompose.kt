package com.hanxing.mifit

import android.app.Activity
import android.graphics.Bitmap
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

class QrLoginState {
    var visible: Boolean by mutableStateOf(false)
    var busy: Boolean by mutableStateOf(false)
    var status: String by mutableStateOf("正在生成二维码…")
    var error: String by mutableStateOf("")
    var image: Bitmap? by mutableStateOf(null)
}

class LoginPageState {
    val qr = QrLoginState()

    var tip: String by mutableStateOf("密码只用于填充小米官方登录页，App 不保存密码；登录完成后自动返回。")
    var systemAccount: String? by mutableStateOf(null)

    var stage: Int by mutableStateOf(FORM)
    var account: String by mutableStateOf("")
    var password: String by mutableStateOf("")
    var code: String by mutableStateOf("")
    var codeKind: String by mutableStateOf("短信验证码")
    var busy: Boolean by mutableStateOf(false)
    var error: String by mutableStateOf("")
    var challenge: Boolean by mutableStateOf(false)
    var challengeText: String by mutableStateOf("")

    fun showForm() {
        stage = FORM
        challenge = false
        challengeText = ""
        busy = false
    }

    fun showWeb(message: String? = null) {
        stage = WEB
        challenge = false
        challengeText = ""
        if (!message.isNullOrEmpty()) tip = message
    }

    fun showCode(kind: String? = null, message: String? = null) {
        stage = CODE
        challenge = false
        challengeText = ""
        busy = false
        if (!kind.isNullOrEmpty()) codeKind = kind
        if (!message.isNullOrEmpty()) tip = message
    }

    companion object {
        const val FORM = 0
        const val WEB = 1
        const val CODE = 2
    }
}

interface LoginPageActions {
    fun close()
    fun systemLogin()
    fun submitPassword()
    fun submitCode()
    fun resendCode()
    fun startQrLogin()
    fun cancelQrLogin()
    fun manualWebLogin()
    fun backToForm()
}

object LoginCompose {
    @JvmStatic
    fun createView(
        activity: Activity,
        state: LoginPageState,
        actions: LoginPageActions,
        webView: WebView
    ): ComposeView {
        return ComposeView(activity).apply {
            setContent { LoginScreen(state, actions, webView) }
            ComposeOwners.bind(this, activity)
        }
    }
}

private val LoginBg = Color(0xFFF2F6FC)
private val LoginTitle = Color(0xFF1D2129)
private val LoginSub = Color(0xFF86909C)
private val LoginAccent = Color(0xFFF07A2F)
private val LoginLine = Color(0x14202B3C)
private val LoginDanger = Color(0xFFD84B3D)
private val LoginWarnBg = Color(0x1AF07A2F)

@Composable
private fun LoginScreen(
    state: LoginPageState,
    actions: LoginPageActions,
    webView: WebView
) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x26101828)),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            KyantCard(
                backdrop = backdrop,
                cornerDp = 26.dp,
                surfaceColor = Color(0xFBFBFDFF),
                contentPadding = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 15.dp)
                ) {
                    LoginHeader(actions::close)

                    when (state.stage) {
                        LoginPageState.FORM -> PasswordForm(state, actions)
                        LoginPageState.CODE -> CodeForm(state, actions, webView)
                        else -> WebStage(state, actions, webView)
                    }
                }
            }

            if (state.qr.visible) QrDialog(state.qr, actions)
        }
    }
}

@Composable
private fun QrDialog(qr: QrLoginState, actions: LoginPageActions) {
    BackHandler { actions.cancelQrLogin() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(470.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0x66111827))
            .padding(14.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = actions::cancelQrLogin
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
        KyantCard(
            backdrop = backdrop,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            cornerDp = 18.dp,
            surfaceColor = Color.White,
            contentPadding = 16.dp
        ) {
            MeText("扫码登录", 16.sp, LoginTitle, FontWeight.Bold)
            MeText(
                qr.status,
                12.sp,
                if (qr.error.isNotEmpty()) LoginDanger else LoginSub,
                modifier = Modifier.padding(top = 7.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(190.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .border(1.dp, LoginLine, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = qr.image
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "小米登录二维码",
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp)
                        )
                    } else {
                        MeText(
                            if (qr.error.isNotEmpty()) "二维码加载失败" else "正在加载二维码…",
                            13.sp,
                            LoginSub
                        )
                    }
                }
            }

            if (qr.error.isNotEmpty()) {
                MeText(qr.error, 11.5.sp, LoginDanger, modifier = Modifier.padding(top = 9.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x5CFFFFFF))
                        .clickable { actions.cancelQrLogin() },
                    contentAlignment = Alignment.Center
                ) {
                    MeText("关闭", 14.sp, Color(0xFF4E5969), FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .weight(1.35f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(LoginAccent)
                        .clickable(enabled = !qr.busy || qr.error.isNotEmpty()) {
                            if (qr.error.isNotEmpty()) actions.startQrLogin()
                        }
                        .alpha(if (qr.busy && qr.error.isEmpty()) 0.65f else 1f),
                    contentAlignment = Alignment.Center
                ) {
                    MeText(
                        when {
                            qr.error.isNotEmpty() -> "重新生成"
                            qr.busy -> "等待确认…"
                            else -> "等待手机扫码"
                        },
                        14.sp,
                        Color.White,
                        FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginHeader(onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MeText("小米账号", 17.sp, LoginTitle, FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0x66FFFFFF))
                .border(0.5.dp, Color(0x33FFFFFF), CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                ),
            contentAlignment = Alignment.Center
        ) {
            MeText("×", 16.sp, Color(0xFF5A6472), FontWeight.Medium)
        }
    }
}

@Composable
private fun PasswordForm(state: LoginPageState, actions: LoginPageActions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        val account = state.systemAccount
        if (!account.isNullOrEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x5CFFFFFF))
                    .clickable(onClick = actions::systemLogin)
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                MeText(
                    "本机账号一键登录",
                    13.5.sp,
                    Color(0xFF39424F),
                    FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            LoginField(
                value = state.account,
                hint = "小米账号 / 手机号 / 邮箱",
                keyboardType = KeyboardType.Text,
                password = false,
                topGap = 0.dp,
                onValueChange = {
                    state.account = it
                    if (state.error.isNotEmpty()) state.error = ""
                }
            )
            Spacer(Modifier.height(8.dp))
            LoginField(
                value = state.password,
                hint = "密码",
                keyboardType = KeyboardType.Password,
                password = true,
                topGap = 0.dp,
                onValueChange = {
                    state.password = it
                    if (state.error.isNotEmpty()) state.error = ""
                }
            )

            if (state.error.isNotEmpty()) {
                MeText(
                    state.error,
                    11.5.sp,
                    LoginDanger,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x5CFFFFFF))
                        .clickable(enabled = !state.busy) { actions.startQrLogin() },
                    contentAlignment = Alignment.Center
                ) {
                    MeText("扫码登录", 14.sp, Color(0xFF4E5969), FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .weight(1.35f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(LoginAccent)
                        .clickable(enabled = !state.busy) {
                            if (state.account.isBlank() || state.password.isBlank()) {
                                state.error = "请输入账号和密码"
                            } else {
                                actions.submitPassword()
                            }
                        }
                        .alpha(if (state.busy) 0.65f else 1f),
                    contentAlignment = Alignment.Center
                ) {
                    MeText(
                        if (state.busy) "登录中" else "登录",
                        14.sp,
                        Color.White,
                        FontWeight.Bold
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { actions.manualWebLogin() }
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                MeText("网页登录", 12.sp, LoginSub, FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun CodeForm(
    state: LoginPageState,
    actions: LoginPageActions,
    webView: WebView
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            MeText(state.codeKind, 16.sp, LoginTitle, FontWeight.Bold)
            if (state.tip.isNotEmpty()) {
                MeText(
                    state.tip,
                    12.sp,
                    LoginSub,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }

            LoginField(
                value = state.code,
                hint = "请输入验证码",
                keyboardType = KeyboardType.Number,
                password = false,
                topGap = 10.dp,
                onValueChange = {
                    state.code = it.filter { ch -> ch.isLetterOrDigit() }.take(10)
                    if (state.error.isNotEmpty()) state.error = ""
                }
            )

            if (state.error.isNotEmpty()) {
                MeText(
                    state.error,
                    11.5.sp,
                    LoginDanger,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x5CFFFFFF))
                        .clickable(enabled = !state.busy) { actions.resendCode() },
                    contentAlignment = Alignment.Center
                ) {
                    MeText("获取验证码", 14.sp, Color(0xFF4E5969), FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .weight(1.35f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(LoginAccent)
                        .clickable(enabled = !state.busy) {
                            if (state.code.isBlank()) {
                                state.error = "请输入验证码"
                            } else {
                                actions.submitCode()
                            }
                        }
                        .alpha(if (state.busy) 0.65f else 1f),
                    contentAlignment = Alignment.Center
                ) {
                    MeText(
                        if (state.busy) "验证中" else "登录",
                        14.sp,
                        Color.White,
                        FontWeight.Bold
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { actions.backToForm() }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                MeText("返回", 12.sp, LoginSub, FontWeight.Medium)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { actions.manualWebLogin() }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                MeText("网页验证", 12.sp, LoginSub, FontWeight.Medium)
            }
        }
    }

}

@Composable
private fun WebStage(
    state: LoginPageState,
    actions: LoginPageActions,
    webView: WebView
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
        KyantCard(
        backdrop = backdrop,
        modifier = Modifier.fillMaxWidth(),
        cornerDp = 14.dp,
        surfaceColor = if (state.challenge) LoginWarnBg else Color(0xFFF5F7FA),
        contentPadding = 12.dp
    ) {
        MeText(
            when {
                state.challenge && state.challengeText.isNotEmpty() -> state.challengeText
                state.challenge -> "需要完成安全验证"
                state.busy -> "正在处理登录…"
                else -> state.tip
            },
            12.5.sp,
            if (state.challenge) Color(0xFFB85E1F) else Color(0xFF4E5969),
            FontWeight.SemiBold
        )
        if (state.error.isNotEmpty()) {
            MeText(
                state.error,
                11.5.sp,
                LoginDanger,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }

    Spacer(Modifier.height(8.dp))

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .border(1.dp, LoginLine, RoundedCornerShape(14.dp))
            .clickable { actions.manualWebLogin() },
        contentAlignment = Alignment.Center
    ) {
        MeText("打开小米验证窗口", 13.sp, LoginAccent, FontWeight.SemiBold)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable { actions.backToForm() }
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            MeText("返回", 12.sp, LoginSub, FontWeight.Medium)
        }
        if (state.busy) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { actions.manualWebLogin() }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                MeText("直接操作网页", 12.sp, LoginAccent, FontWeight.SemiBold)
            }
        }
    }
    }
}
