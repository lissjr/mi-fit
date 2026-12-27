package com.hanxing.mifit

import android.app.Activity
import android.app.Dialog
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import java.lang.ref.WeakReference

/**
 * 应用内更新的 Compose 玻璃弹窗。网络/下载/安装逻辑仍在 [UpdateFlow]，
 * 这里只持有可观察的界面状态并渲染，避免再使用系统 AlertDialog/ProgressDialog。
 */
object UpdateUi {

    enum class Phase { IDLE, CHECKING, PROMPT, DOWNLOADING, ERROR, LATEST, SOURCE, PERMISSION }

    class State {
        var phase by mutableStateOf(Phase.IDLE)
        var name by mutableStateOf("")
        var sizeText by mutableStateOf("")
        var notes by mutableStateOf("")
        var hasApk by mutableStateOf(true)
        var hasPage by mutableStateOf(false)
        var percent by mutableStateOf(0)
        var indeterminate by mutableStateOf(true)
        var progressText by mutableStateOf("")
        var title by mutableStateOf("")
        var message by mutableStateOf("")
        var source by mutableStateOf("")
        var sourceHint by mutableStateOf("")
        var formError by mutableStateOf("")
        var showRetry by mutableStateOf(false)
        var showSourceEdit by mutableStateOf(false)
    }

    val state = State()

    private var dialog: Dialog? = null
    private var activityRef = WeakReference<Activity?>(null)
    private var dialogOwner = WeakReference<Activity?>(null)

    /** 只关闭并释放旧窗口，不重置界面状态；状态由各业务回调或 [dismiss] 管理。 */
    private fun closeWindow() {
        val d = dialog
        if (d != null) {
            try {
                if (d.isShowing) d.dismiss()
            } catch (_: Exception) {
            }
        }
        dialog = null
    }

    private fun bind(activity: Activity) {
        activityRef = WeakReference(activity)
        if (activity.isFinishing) return
        // IDLE 表示没有可展示内容，绝不能弹出只剩背景的空卡片。
        if (state.phase == Phase.IDLE) return
        // 注意：Dialog.context 会被 ContextThemeWrapper 包装，不能拿它和 Activity 直接比引用；
        // 否则下载进度每次刷新都会误判为“换了页面”而反复重建窗口，造成闪烁和多层残影。
        val d = dialog
        if (d != null && d.isShowing && dialogOwner.get() === activity) return
        closeWindow()
        dialogOwner = WeakReference(activity)
        val nd = Dialog(activity)
        val view = ComposeView(activity).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent { UpdateDialogContent() }
        }
        ComposeOwners.bind(view, activity)
        nd.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        nd.setContentView(view)
        // 允许返回键关闭，避免检查慢/下载异常时用户被困在无按钮的弹窗里；
        // 点弹窗外的暗色区域不关闭，防止误触中断下载确认。
        nd.setCancelable(true)
        nd.setCanceledOnTouchOutside(false)
        nd.setOnDismissListener {
            if (dialog === nd) dialog = null
        }
        nd.window?.apply {
            setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        try {
            nd.show()
            dialog = nd
        } catch (_: Exception) {
            dialog = null
        }
    }

    fun activityOrNull(): Activity? = activityRef.get()

    @JvmStatic
    fun dismiss() {
        closeWindow()
        state.phase = Phase.IDLE
    }

    @JvmStatic
    fun checking(a: Activity) {
        state.phase = Phase.CHECKING
        state.message = "正在连接更新源…"
        state.indeterminate = true
        bind(a)
    }

    @JvmStatic
    fun prompt(
        a: Activity,
        name: String,
        sizeText: String,
        notes: String,
        hasApk: Boolean,
        hasPage: Boolean
    ) {
        state.name = name
        state.sizeText = sizeText
        state.notes = notes
        state.hasApk = hasApk
        state.hasPage = hasPage
        state.formError = ""
        state.phase = Phase.PROMPT
        bind(a)
    }

    @JvmStatic
    fun progress(a: Activity, percent: Int, text: String, indeterminate: Boolean) {
        state.percent = percent
        state.progressText = text
        state.indeterminate = indeterminate
        state.phase = Phase.DOWNLOADING
        bind(a)
    }

    @JvmStatic
    fun error(a: Activity, message: String, showRetry: Boolean, showSourceEdit: Boolean) {
        state.message = message
        state.showRetry = showRetry
        state.showSourceEdit = showSourceEdit
        state.phase = Phase.ERROR
        bind(a)
    }

    @JvmStatic
    fun latest(a: Activity, version: String) {
        state.message = if (version.isEmpty()) "当前已是最新版本。" else "当前版本 $version，没有发现更新的版本。"
        state.phase = Phase.LATEST
        bind(a)
    }

    @JvmStatic
    fun source(a: Activity, url: String, hint: String, formError: String?) {
        state.source = url
        state.sourceHint = hint
        state.formError = formError ?: ""
        state.phase = Phase.SOURCE
        bind(a)
    }

    @JvmStatic
    fun permission(a: Activity) {
        state.phase = Phase.PERMISSION
        bind(a)
    }

    @JvmStatic
    fun sourceValue(): String = state.source
}

private val UTitle = Color(0xFF1D2129)
private val UBody = Color(0xFF6B7280)
private val UMuted = Color(0xFF86909C)
private val UAccent = Color(0xFFF07A2F)
private val ULine = Color(0xFFE3E8F0)
private val UField = Color(0xFFF4F7FB)
private val UDanger = Color(0xFFD84B3D)

@Composable
private fun UpdateDialogContent() {
    if (UpdateUi.state.phase == UpdateUi.Phase.IDLE) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.widthIn(max = 460.dp)) {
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
                cornerDp = 22.dp,
                surfaceColor = Color(0xFFF7FBFF),
                contentPadding = 20.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    when (UpdateUi.state.phase) {
                        UpdateUi.Phase.CHECKING -> CheckingBody()
                        UpdateUi.Phase.PROMPT -> PromptBody()
                        UpdateUi.Phase.DOWNLOADING -> DownloadBody()
                        UpdateUi.Phase.ERROR -> ErrorBody()
                        UpdateUi.Phase.LATEST -> LatestBody()
                        UpdateUi.Phase.SOURCE -> SourceBody()
                        UpdateUi.Phase.PERMISSION -> PermissionBody()
                        UpdateUi.Phase.IDLE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun Title(text: String) {
    MeText(text, 18.sp, UTitle, FontWeight.Bold)
}

@Composable
private fun Body(text: String, top: Dp = 8.dp, color: Color = UBody) {
    if (text.isNotEmpty()) {
        MeText(text, 12.5.sp, color, modifier = Modifier.padding(top = top))
    }
}

@Composable
private fun ProgressBar(fraction: Float, indeterminate: Boolean) {
    val target = when {
        indeterminate -> 0.42f
        fraction <= 0f -> 0.02f
        else -> fraction.coerceIn(0.02f, 1f)
    }
    val f by animateFloatAsState(
        targetValue = target,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 260f),
        label = "updateProgress"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .height(8.dp)
            .clip(RoundedCornerShape(99.dp))
            .background(Color(0xFFE8EEF5))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(f)
                .height(8.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(UAccent)
        )
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    UpdateButton(text, Color.White, UAccent, onClick, Modifier.fillMaxWidth())
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    UpdateButton(text, Color(0xFF4E5969), Color(0xFFF2F5F9), onClick, modifier)
}

@Composable
private fun UpdateButton(
    text: String,
    textColor: Color,
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 14.sp, textColor, FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CheckingBody() {
    Title("检查更新")
    Body(UpdateUi.state.message)
    ProgressBar(0f, true)
}

@Composable
private fun DownloadBody() {
    val s = UpdateUi.state
    Title(if (s.name.isEmpty()) "正在下载" else "正在下载 ${s.name}")
    Body(s.progressText.ifEmpty { "准备中…" })
    ProgressBar(s.percent / 100f, s.indeterminate)
}

@Composable
private fun LatestBody() {
    Title("已是最新版")
    Body(UpdateUi.state.message)
    Spacer(Modifier.height(16.dp))
    PrimaryButton("好的") { UpdateUi.dismiss() }
}

@Composable
private fun ErrorBody() {
    val s = UpdateUi.state
    Title("更新失败")
    Body(s.message, color = Color(0xFFB85A52))
    Spacer(Modifier.height(16.dp))
    if (s.showRetry) {
        PrimaryButton("重试") {
            val a = UpdateUi.activityOrNull()
            if (a != null) UpdateFlow.retry(a)
        }
        Spacer(Modifier.height(9.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        if (s.showSourceEdit) {
            SecondaryButton("更新源", {
                val a = UpdateUi.activityOrNull()
                if (a != null) UpdateFlow.editSource(a)
            }, Modifier.weight(1f))
        }
        SecondaryButton("取消", { UpdateUi.dismiss() }, Modifier.weight(1f))
    }
}

@Composable
private fun PromptBody() {
    val s = UpdateUi.state
    Title("发现新版本")
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (s.name.isNotEmpty()) {
            MeText("v${s.name}", 15.sp, UTitle, FontWeight.Bold)
        }
        if (s.sizeText.isNotEmpty()) {
            MeText(
                "　约 ${s.sizeText}",
                12.sp,
                UMuted,
                modifier = Modifier.weight(1f)
            )
        }
    }
    if (s.notes.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        MarkdownText(
            text = normalizeReleaseNotes(s.notes, s.name),
            fontSize = 12.5.sp,
            color = UBody,
            headingColor = UTitle
        )
    }
    Spacer(Modifier.height(16.dp))
    PrimaryButton(if (s.hasApk) "下载并安装" else "打开下载页") {
        val a = UpdateUi.activityOrNull()
        if (a != null) UpdateFlow.primary(a)
    }
    if (s.hasApk && s.hasPage) {
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            SecondaryButton("网页下载", {
                val a = UpdateUi.activityOrNull()
                if (a != null) UpdateFlow.openPageCurrent(a)
            }, Modifier.weight(1f))
            SecondaryButton("以后再说", { UpdateUi.dismiss() }, Modifier.weight(1f))
        }
    } else {
        Spacer(Modifier.height(9.dp))
        SecondaryButton("以后再说", { UpdateUi.dismiss() }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun PermissionBody() {
    Title("需要安装权限")
    Body("系统要求允许本应用安装未知应用。点“去设置”打开开关，返回后再次点更新即可安装；安装包已下载好，不会重复下载。")
    Spacer(Modifier.height(16.dp))
    PrimaryButton("去设置") {
        val a = UpdateUi.activityOrNull()
        if (a != null) UpdateFlow.openInstallSettings(a)
    }
    Spacer(Modifier.height(9.dp))
    SecondaryButton("取消", { UpdateUi.dismiss() }, Modifier.fillMaxWidth())
}

@Composable
private fun SourceBody() {
    val s = UpdateUi.state
    Title("更新源地址")
    Body(s.sourceHint)
    Spacer(Modifier.height(13.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(UField)
            .border(1.dp, ULine, RoundedCornerShape(13.dp))
            .padding(horizontal = 13.dp, vertical = 12.dp)
    ) {
        if (s.source.isEmpty()) {
            MeText("https://…/releases/latest 或 version.json", 13.5.sp, UMuted)
        }
        BasicTextField(
            value = s.source,
            onValueChange = {
                s.source = it
                s.formError = ""
            },
            singleLine = true,
            textStyle = TextStyle(
                color = UTitle,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            ),
            cursorBrush = SolidColor(UAccent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
    }
    if (s.formError.isNotEmpty()) {
        Body(s.formError, top = 8.dp, color = UDanger)
    }
    Spacer(Modifier.height(16.dp))
    PrimaryButton("保存并检查") {
        val a = UpdateUi.activityOrNull()
        if (a != null) UpdateFlow.saveSource(a, UpdateUi.sourceValue())
    }
    Spacer(Modifier.height(9.dp))
    SecondaryButton("取消", { UpdateUi.dismiss() }, Modifier.fillMaxWidth())
}

/**
 * 更新日志归一化：
 * - 已经使用 Markdown（# 标题、-/•/数字 列表、引用、表格、代码块）时原样保留；
 * - 对“分组标题独占短行 + 每条一行”的纯文本，自动补成 ### 标题和 - 列表，
 *   避免所有内容被合并成一个普通段落。版本总标题（如“V2.1.0 更新日志”）降为二级标题。
 */
private fun normalizeReleaseNotes(raw: String, currentVersion: String = ""): String {
    var text = raw.trim()
    if (text.isEmpty()) return ""

    // 弹窗顶部已显示“发现新版本 vX”，若正文首行又是同一版本的“Vx 更新日志”，去掉以免重复。
    val curVer = Regex("\\d+(?:\\.\\d+)*").find(currentVersion)?.value
    if (curVer != null) {
        val ls = text.replace("\r\n", "\n").split("\n").toMutableList()
        val firstIdx = ls.indexOfFirst { it.isNotBlank() }
        if (firstIdx >= 0) {
            val first = ls[firstIdx].trim().replace(Regex("^#+\\s*"), "")
            val fv = Regex("\\d+(?:\\.\\d+)*").find(first)?.value
            if (fv == curVer && Regex("^[Vv]?\\d+(?:\\.\\d+)*\\s*更新日志$").matches(first)) {
                ls.removeAt(firstIdx)
                text = ls.joinToString("\n").trim()
            }
        }
    }
    if (text.isEmpty()) return ""

    val alreadyMarkdown = text.lineSequence().any { line ->
        val t = line.trim()
        t.startsWith("#") || t.startsWith(">") || t.startsWith("```") ||
            Regex("^[-*•]\\s+").containsMatchIn(t) ||
            Regex("^\\d+[.)]\\s+").matches(t)
    }
    if (alreadyMarkdown) return text

    val lines = text.replace("\r\n", "\n").split("\n")
    fun hasMoreContentAfter(index: Int): Boolean {
        for (j in index + 1 until lines.size) if (lines[j].trim().isNotEmpty()) return true
        return false
    }

    val out = StringBuilder()
    for ((idx, rawLine) in lines.withIndex()) {
        val t = rawLine.trim()
        if (t.isEmpty()) {
            if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
            continue
        }
        val versionTitle = Regex("^[Vv]?\\d+(?:\\.\\d+)*\\s*更新日志$").matches(t)
        val looksLikeHeading = !versionTitle &&
            hasMoreContentAfter(idx) &&
            t.length <= 16 &&
            t.none { it in "。！？!?；;，,、：:" }

        when {
            versionTitle -> {
                if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
                out.append("## ").append(t).append('\n')
            }
            looksLikeHeading -> {
                if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
                out.append("### ").append(t).append('\n')
            }
            else -> out.append("- ").append(t).append('\n')
        }
    }
    return out.toString().trim()
}
