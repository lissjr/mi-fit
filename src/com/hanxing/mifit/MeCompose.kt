package com.hanxing.mifit

import android.content.Context
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight

/** “我的”页 Compose 状态；数据仍由 Java 页面和同步链路写入。 */
class MeUiState {
    var deviceName by mutableStateOf("小米运动健康")
    var sourceTag by mutableStateOf("本机数据库")
    var sourceFrom by mutableStateOf("本机数据库 · root 直读")
    var countText by mutableStateOf("")
    var syncText by mutableStateOf("最后同步：—")

    var cacheText by mutableStateOf("本地缓存：还没有")
    var autoWeight by mutableStateOf(false)
    var autoRun by mutableStateOf(true)
    var uploadText by mutableStateOf("")
    var weightText by mutableStateOf("")
    var manualWeightText by mutableStateOf("按称重记录")

    var modeName by mutableStateOf("root 直连")
    var modeHint by mutableStateOf("")

    var miLoggedIn by mutableStateOf(false)
    var miStatusText by mutableStateOf("未登录")
    var miButtonText by mutableStateOf("登录")
    var garminStatusText by mutableStateOf("未登录")
    var garminButtonText by mutableStateOf("登录")

    var versionText by mutableStateOf("—")
    var packageNameText by mutableStateOf("com.hanxing.mifit")

    var assistantStatus by mutableStateOf("未配置")
    var assistantHint by mutableStateOf("问我跑量、配速、训练状态")
}

/** Compose 事件出口，具体业务实现仍留在 Java MePage。 */
interface MeActions {
    fun onModeClick()
    fun onAutoWeightChanged(on: Boolean)
    fun onAutoRunChanged(on: Boolean)
    fun onUploadStatusClick()
    fun onWeightStatusClick()
    fun onManualWeightClick()
    fun onFullSyncClick()
    fun onClearCacheClick()
    fun onMiAccountClick()
    fun onGarminAccountClick()
    fun onAssistantClick()
    fun onCheckUpdate()
}

object MeCompose {
    @JvmStatic
    fun createView(context: Context, state: MeUiState, actions: MeActions): androidx.compose.ui.platform.ComposeView {
        return androidx.compose.ui.platform.ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { MeContent(state, actions) }
        }
    }

    @JvmStatic
    fun createHeaderView(context: Context, title: String, subtitle: String): androidx.compose.ui.platform.ComposeView {
        return androidx.compose.ui.platform.ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent {
                PageHeader(
                    title = title,
                    subtitle = subtitle,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }

    @JvmStatic
    fun createSectionView(context: Context, title: String): androidx.compose.ui.platform.ComposeView {
        return androidx.compose.ui.platform.ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent {
                Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                    SectionTitle(title)
                }
            }
        }
    }

    @JvmStatic
    fun createAccountCardView(
        context: Context,
        state: MeUiState,
        actions: MeActions,
        xiaomi: Boolean
    ): androidx.compose.ui.platform.ComposeView {
        return androidx.compose.ui.platform.ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { AccountCard(state, actions, xiaomi) }
        }
    }
}

private val Txt = Color(0xFF1D2129)
private val Sub = Color(0xFF86909C)
private val Mid = Color(0xFF4E5969)
private val Accent = Color(0xFFFF7A2F)
private val Green = Color(0xFF2AA45C)
private val DividerColor = Color(0x14000000)

@Composable
private fun MeContent(s: MeUiState, a: MeActions) {
    // 外层 Java 页面负责真实环境背景；这里不复制渐变，避免滚动时出现拼接缝。
    // 卡片表面保持半透明，边缘高光/折射仍走 Kyant 节点；整页 Compose 化后再接入真实内容采样。
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .enterMotion(0)
    ) {
            SectionTitle("我的设备")
            DeviceCard(s, backdrop)

            SectionTitle("数据与同步")
            SyncCard(s, a, backdrop)

            SectionTitle("运动助手")
            AssistantCard(s, a, backdrop)

            SectionTitle("工作模式")
            ModeCard(s, a, backdrop)

            SectionTitle("关于")
            AboutCard(s, a, backdrop)

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 0.dp, end = 0.dp, top = 14.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(Accent)
        )
        Spacer(Modifier.width(7.dp))
        MeText(text, 13.sp, Txt, FontWeight.Bold)
    }
}

@Composable
internal fun KyantCard(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    cornerDp: androidx.compose.ui.unit.Dp = 18.dp,
    surfaceColor: Color = Color(0x99F8FCFF),
    contentPadding: androidx.compose.ui.unit.Dp = 14.dp,
    fillWidth: Boolean = true,
    content: @Composable () -> Unit
) {
    // 与底部导航同一组 Kyant 效果和冷白染色；账号叠层为避免下层文字穿透，表面更不透明。
    Column(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(cornerDp) },
                effects = {
                    blur(8.dp.toPx())
                    lens(24.dp.toPx(), 24.dp.toPx())
                },
                highlight = { Highlight.Default },
                onDrawSurface = {
                    drawRect(surfaceColor)
                }
            )
            .padding(contentPadding),
        content = { content() }
    )
}

@Composable
private fun AccountCard(s: MeUiState, a: MeActions, xiaomi: Boolean) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        cornerDp = 16.dp,
        // 账号叠层下还有另一张同尺寸卡，必须完全不透明，避免下层文字透上来。
        surfaceColor = Color(0xFFF7FBFF)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val ctx = LocalContext.current
            var avatarView by remember { mutableStateOf<android.widget.ImageView?>(null) }
            val pickAvatar = rememberLauncherForActivityResult(
                ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null) {
                    val bm = Avatars.saveCustom(ctx, uri)
                    if (bm != null) avatarView?.setImageBitmap(Avatars.circle(bm))
                }
            }
            AndroidView(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { if (xiaomi) pickAvatar.launch("image/*") },
                factory = { ctx ->
                    val color = android.graphics.Color.parseColor(
                        if (xiaomi) "#F07A2F" else "#26A269"
                    )
                    Avatars.roundView(ctx, 40, color).also { iv ->
                        avatarView = iv
                        if (xiaomi) Avatars.loadXiaomi(ctx, iv) else Avatars.loadGarmin(ctx, iv)
                    }
                }
            )
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                MeText(
                    if (xiaomi) "小米账号" else "Garmin Connect（中国区）",
                    13.5.sp,
                    Txt,
                    FontWeight.Bold
                )
                MeText(
                    if (xiaomi) s.miStatusText else s.garminStatusText,
                    11.5.sp,
                    if (xiaomi && s.miLoggedIn) Green else Sub,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            GlassButton(
                text = if (xiaomi) s.miButtonText else s.garminButtonText,
                compact = true,
                onClick = { if (xiaomi) a.onMiAccountClick() else a.onGarminAccountClick() }
            )
        }
    }
}

@Composable
private fun DeviceCard(s: MeUiState, backdrop: Backdrop) {
    KyantCard(backdrop) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AndroidView(
                factory = { ctx -> MePage.WatchArt(ctx, DeviceArt.isBand(s.deviceName)) },
                modifier = Modifier
                    .size(width = 62.dp, height = 82.dp)
                    .padding(end = 0.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                MeText(s.deviceName, 15.sp, Txt, FontWeight.Bold)
                Row(
                    modifier = Modifier.padding(top = 4.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Green)
                    )
                    Spacer(Modifier.width(5.dp))
                    MeText(s.sourceTag, 11.sp, Green)
                }
                MeText(s.syncText, 11.5.sp, Sub)
            }
        }

        Spacer(Modifier.height(9.dp))
        InfoRow("数据来源", s.sourceFrom)
        if (s.countText.isNotBlank()) {
            MeText(
                s.countText,
                11.5.sp,
                Sub,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun SyncCard(s: MeUiState, a: MeActions, backdrop: Backdrop) {
    KyantCard(backdrop) {
        MeText(s.cacheText, 11.5.sp, Sub, modifier = Modifier.padding(bottom = 11.dp))
        HDivider()

        SwitchRow(
            title = "自动同步体重体脂到佳明",
            checked = s.autoWeight,
            topPadding = 11.dp,
            onChange = a::onAutoWeightChanged
        )
        SwitchRow(
            title = "自动上传运动到佳明",
            checked = s.autoRun,
            topPadding = 13.dp,
            onChange = a::onAutoRunChanged
        )

        MeText(
            s.uploadText,
            11.5.sp,
            Sub,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 3.dp)
                .clickable { a.onUploadStatusClick() }
        )
        MeText(
            s.weightText,
            11.5.sp,
            Sub,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 13.dp)
                .clickable { a.onWeightStatusClick() }
        )

        HDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 13.dp)
                .clickable { a.onManualWeightClick() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            MeText("功率体重", 13.sp, Txt, modifier = Modifier.weight(1f))
            MeText(s.manualWeightText, 11.5.sp, Sub)
        }

        HDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GlassButton("同步全量数据", Modifier.weight(1f)) { a.onFullSyncClick() }
            GlassButton("清除缓存", Modifier.weight(1f)) { a.onClearCacheClick() }
        }
    }
}

@Composable
private fun AssistantCard(s: MeUiState, a: MeActions, backdrop: Backdrop) {
    KyantCard(backdrop, modifier = Modifier.enterMotion(2)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clickable { a.onAssistantClick() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x1FF07A2F)),
                contentAlignment = Alignment.Center
            ) {
                MeText("AI", 16.sp, Accent, FontWeight.Bold, maxLines = 1)
            }
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                MeText("运动助手", 15.sp, Txt, FontWeight.Bold, maxLines = 1)
                MeText(
                    s.assistantHint,
                    12.sp,
                    Sub,
                    modifier = Modifier.padding(top = 3.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (s.assistantStatus == "未配置") Color(0x14000000) else Color(0x1F2AA45C))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                MeText(
                    s.assistantStatus,
                    11.5.sp,
                    if (s.assistantStatus == "未配置") Mid else Green,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ModeCard(s: MeUiState, a: MeActions, backdrop: Backdrop) {
    KyantCard(backdrop) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clickable { a.onModeClick() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleLogo("模", Accent)
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                MeText(s.modeName, 13.5.sp, Txt, FontWeight.Bold)
                if (s.modeHint.isNotBlank()) {
                    MeText(
                        s.modeHint,
                        11.5.sp,
                        Sub,
                        modifier = Modifier.padding(top = 2.dp, end = 8.dp)
                    )
                }
            }
            GlassButton("切换", Modifier, compact = true) { a.onModeClick() }
        }
    }
}

@Composable
private fun AboutCard(s: MeUiState, a: MeActions, backdrop: Backdrop) {
    KyantCard(backdrop) {
        InfoRow("当前版本", s.versionText, vertical = 5.dp)
        UpdateCheckRow(a)
        InfoRow("作者", "涵星之辰", vertical = 5.dp)
    }
}

@Composable
private fun UpdateCheckRow(a: MeActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { a.onCheckUpdate() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MeText("检查更新", 12.sp, Sub, modifier = Modifier.weight(1f))
        MeText("下载安装最新版", 12.sp, Mid)
        MeText(" ›", 12.sp, Sub)
    }
}

@Composable
private fun InfoRow(key: String, value: String, vertical: androidx.compose.ui.unit.Dp = 5.dp) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = vertical),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MeText(key, 12.sp, Sub, modifier = Modifier.weight(1f))
        MeText(value, 12.sp, Mid)
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    topPadding: androidx.compose.ui.unit.Dp,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MeText(title, 13.sp, Txt, modifier = Modifier.weight(1f))
        GlassSwitch(checked, onChange)
    }
}

@Composable
private fun GlassSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
        label = "switch"
    )
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 26.dp)
            .clip(CircleShape)
            .background(if (checked) Accent else Color(0xFFD6DCE5))
            .clickable { onChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .padding(start = 3.dp)
                .offset(x = (18 * progress).dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun GlassButton(
    text: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .then(if (compact) Modifier else Modifier.height(44.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xF2F8FCFF))
            .border(1.dp, Color(0xCCE3E8F0), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = if (compact) 18.dp else 0.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 13.5.sp, Txt, FontWeight.Bold)
    }
}

@Composable
private fun CircleLogo(text: String, color: Color) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 15.sp, Color.White, FontWeight.Bold)
    }
}

@Composable
private fun HDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(DividerColor)
    )
}

@Composable
internal fun MeText(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    color: Color,
    fontWeight: FontWeight? = null,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    BasicText(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        overflow = overflow,
        style = TextStyle(
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight
        )
    )
}

@Composable
internal fun PageHeader(
    title: String,
    subtitle: String = "",
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 8.dp)
    ) {
        MeText(title, 20.sp, Txt, FontWeight.Bold, maxLines = 1)
        if (subtitle.isNotBlank()) {
            MeText(
                subtitle,
                11.5.sp,
                Sub,
                modifier = Modifier.padding(top = 2.dp),
                maxLines = 2
            )
        }
    }
}
