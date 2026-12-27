package com.hanxing.mifit

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

private val ATxt = Color(0xFF1D2129)
private val ASub = Color(0xFF86909C)
private val AMid = Color(0xFF4E5969)
private val AAccent = Color(0xFFF07A2F)
private val AAccentDeep = Color(0xFFE85D16)

private val QUICK = arrayOf(
    "这周跑了多少",
    "近8周跑量趋势",
    "配速最近有变快吗",
    "我的训练状态怎么样",
    "睡眠怎么样",
    "体重有变化吗",
    "最大摄氧量多少"
)

private var askSeq = 0L

/** 已发送消息里保留的附件展示信息（不含大体积 base64）。 */
class ChatAttach(val name: String, val kind: String, val thumb: android.graphics.Bitmap?)

/** 联网回答的一条引用来源。 */
class MsgSource(val title: String, val url: String)

/** 输入框待发送附件及其解析状态。 */
class PendingAttach(val uri: android.net.Uri, val name: String, val size: Long) {
    var thumb by mutableStateOf<android.graphics.Bitmap?>(null)
    var busy by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var parsed by mutableStateOf<Attachments.Parsed?>(null)
}

class AskMsg(
    val role: String,
    text: String,
    val error: Boolean = false,
    val files: List<ChatAttach> = emptyList(),
    sources: List<MsgSource> = emptyList(),
    searches: Int = 0
) {
    val id: String = "m${askSeq++}"
    var text by mutableStateOf(text)
    var sources by mutableStateOf(sources)
    var searches by mutableStateOf(searches)
}

class AssistantState {
    var messages by mutableStateOf<List<AskMsg>>(emptyList())
    var busy by mutableStateOf(false)
    var input by mutableStateOf("")
    var configOpen by mutableStateOf(false)
    var pending by mutableStateOf<List<PendingAttach>>(emptyList())
    var pickOpen by mutableStateOf(false)
}

object AssistantCompose {

    @JvmStatic
    fun createView(context: Context, state: AssistantState): android.view.View {
        val view = androidx.compose.ui.platform.ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        ChatStore.restore(context, state)
        view.setContent { AskScreen(context, state) }
        return view
    }

    /** 界面点击发送：交给在线模型 */
    internal fun send(ctx: Context, st: AssistantState) {
        val q = st.input.trim()
        if (st.busy) return
        val pending = st.pending
        if (q.isEmpty() && pending.isEmpty()) return
        if (pending.any { it.busy }) {
            android.widget.Toast.makeText(ctx, "附件还在读取，稍等一下", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (pending.any { it.error != null || it.parsed?.kind == "unsupported" }) {
            android.widget.Toast.makeText(ctx, "有附件无法解析，请移除后再发送", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (!Assistant.configured(ctx)) {
            st.messages = st.messages + AskMsg("user", q.ifEmpty { "（附件）" })
            st.input = ""
            st.messages = st.messages + AskMsg(
                "assistant",
                "还没配置模型密钥，点右上角「设置」填写后就能直接问。",
                true
            )
            return
        }

        val netAttaches = ArrayList<Assistant.Attach>()
        val shown = ArrayList<ChatAttach>()
        for (p in pending) {
            val parsed = p.parsed ?: continue
            shown.add(ChatAttach(p.name, parsed.kind, p.thumb))
            when (parsed.kind) {
                "doc" -> netAttaches.add(Assistant.Attach(p.name, parsed.text ?: "", null))
                "image" -> netAttaches.add(
                    Assistant.Attach(p.name, null, parsed.imageUrls)
                )
            }
        }

        val hist = st.messages
            .filter { !it.error }
            .takeLast(8)
            .map { arrayOf(it.role, it.text) }
        st.messages = st.messages + AskMsg("user", q, files = shown)
        st.input = ""
        st.pending = emptyList()
        st.busy = true
        ChatStore.save(ctx, st.messages)
        val ai = AskMsg("assistant", "")
        st.messages = st.messages + ai
        Assistant.ask(ctx, hist, q, netAttaches, object : Assistant.Callback {
            override fun onDelta(full: String) {
                ai.text = full
            }

            override fun onStatus(text: String) {
                // 模型加载/预处理提示先占位，首个流式字到来后会被正文覆盖；空串清除。
                ai.text = text
            }

            override fun onSources(
                srcs: MutableList<Assistant.Source>?,
                searches: Int
            ) {
                ai.sources = (srcs ?: emptyList()).map {
                    val url = it.url.orEmpty()
                    val title = it.title.orEmpty().ifBlank { url }
                    MsgSource(title, url)
                }.filter { it.url.isNotBlank() }
                ai.searches = searches
            }

            override fun onOk(text: String) {
                st.busy = false
                ai.text = text.trim()
                ChatStore.save(ctx, st.messages)
            }

            override fun onError(msg: String) {
                st.busy = false
                st.messages = st.messages.filter { it.id != ai.id } +
                    AskMsg("assistant", msg, true)
                ChatStore.save(ctx, st.messages)
            }
        })
    }

}

/** Compose 里拿到承载页面的 Activity，顶栏返回要能真正 finish 掉。 */
private fun findActivity(ctx: Context): android.app.Activity? {
    var c: Context? = ctx
    while (c is android.content.ContextWrapper && c !is android.app.Activity) {
        c = c.baseContext
    }
    return c as? android.app.Activity
}

@Composable
private fun AskScreen(ctx: Context, st: AssistantState) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    var preset by remember { mutableStateOf(0) }
    val statLine = remember { Assistant.statLine(ctx) }

    // 页面退到后台/关闭时兜底落盘（流式中途退出会保留已生成的半截回复）。
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                ChatStore.save(ctx, st.messages)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
    ) {
        TopBar(
            title = if (st.configOpen) "助手设置" else "运动助手",
            subtitle = if (st.configOpen) "填自己的密钥，数据只走你的账号" else statLine,
            onBack = {
                // 设置面板打开时先关面板；在聊天主页点返回直接退出，不能只重复置 false。
                if (st.configOpen) st.configOpen = false else findActivity(ctx)?.finish()
            },
            gear = !st.configOpen,
            onGear = { st.configOpen = true }
        )

        if (st.configOpen) {
            ConfigPanel(ctx, backdrop) { st.configOpen = false }
        } else {
            val list = rememberLazyListState()
            val lastLen = st.messages.lastOrNull()?.text?.length ?: 0
            LaunchedEffect(st.messages.size, st.busy, lastLen, st.pending.size) {
                val idx = st.messages.lastIndex
                if (idx >= 0) {
                    // 超大 offset 会被夹到可滚动下限，使正在增长的气泡始终贴底。
                    list.scrollToItem(idx, Int.MAX_VALUE)
                }
            }

            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.PickMultipleVisualMedia(6)
            ) { uris -> if (uris.isNotEmpty()) ingestAttachments(ctx, st, uris) }
            val filePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenMultipleDocuments()
            ) { uris -> if (uris.isNotEmpty()) ingestAttachments(ctx, st, uris) }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (st.messages.isEmpty()) {
                    EmptyHint(backdrop)
                } else {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)
                    ) {
                        items(st.messages, key = { it.id }) { m -> Bubble(ctx, backdrop, m) }
                        val waitingFirst = st.busy &&
                            (st.messages.lastOrNull()?.text?.isBlank() ?: true)
                        if (waitingFirst) item(key = "thinking") { Thinking(backdrop) }
                    }
                }
            }

            AttachmentTray(st)

            QuickRow { q ->
                st.input = q
                AssistantCompose.send(ctx, st)
            }

            InputBar(
                st, backdrop,
                onAdd = { st.pickOpen = true },
                onSend = { AssistantCompose.send(ctx, st) }
            )
            Spacer(Modifier.height(10.dp))

            if (st.pickOpen) {
                AttachPickDialog(
                    onDismiss = { st.pickOpen = false },
                    onPhotos = {
                        st.pickOpen = false
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onFiles = {
                        st.pickOpen = false
                        filePicker.launch(arrayOf("*/*"))
                    }
                )
            }
        }
    }
}

private fun ingestAttachments(
    ctx: Context,
    st: AssistantState,
    uris: List<android.net.Uri>
) {
    val items = uris.map {
        PendingAttach(it, Attachments.displayName(ctx, it), Attachments.displaySize(ctx, it))
    }
    st.pending = st.pending + items
    items.forEach { p ->
        Thread {
            try {
                p.thumb = Attachments.thumbnail(ctx, p.uri)
                val parsed = Attachments.parse(ctx, p.uri, p.name)
                p.parsed = parsed
                if (parsed.kind == "unsupported") p.error = parsed.message
            } catch (t: Throwable) {
                p.error = "读取失败：" + (t.message ?: "未知错误")
            } finally {
                p.busy = false
            }
        }.start()
    }
}

@Composable
private fun AttachPickDialog(onDismiss: () -> Unit, onPhotos: () -> Unit, onFiles: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(vertical = 8.dp)
        ) {
            PickOption("从相册选择图片", "可多选，自动压缩") { onPhotos() }
            PickOption("选择文档或 PDF", "PDF / Word / Excel / TXT / MD / JSON / CSV") { onFiles() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDismiss() }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                MeText("取消", 14.sp, ASub)
            }
        }
    }
}

@Composable
private fun PickOption(title: String, sub: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 13.dp)
    ) {
        MeText(title, 15.sp, ATxt, FontWeight.SemiBold)
        MeText(sub, 11.5.sp, ASub, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun AttachmentTray(st: AssistantState) {
    if (st.pending.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        st.pending.forEach { p ->
            val err = p.error
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .widthIn(max = 210.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xF2FFFFFF))
                    .border(
                        1.dp,
                        if (err != null) Color(0x66D4380D) else Color(0xFFE3E8F0),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(6.dp)
            ) {
                if (p.thumb != null) {
                    Image(
                        bitmap = p.thumb!!.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x14F07A2F)),
                        contentAlignment = Alignment.Center
                    ) {
                        MeText(
                            p.name.substringAfterLast('.', "?").take(3).uppercase(),
                            10.sp, AAccentDeep, FontWeight.Bold
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 7.dp)) {
                    MeText(p.name, 11.5.sp, ATxt, maxLines = 1)
                    val status = when {
                        p.busy -> "解析中…"
                        err != null -> err
                        p.parsed?.kind == "image" -> p.parsed?.message ?: "图片就绪"
                        else -> "文档就绪"
                    }
                    MeText(
                        status ?: "",
                        10.sp,
                        if (err != null) Color(0xFFD4380D) else ASub,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable {
                            st.pending = st.pending.filter { it.uri != p.uri }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    MeText("×", 16.sp, AMid)
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    gear: Boolean,
    onGear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable { onBack() },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(width = 9.dp, height = 15.dp)) {
                val p = androidx.compose.ui.graphics.Path()
                p.moveTo(size.width, size.height * 0.06f)
                p.lineTo(0f, size.height / 2f)
                p.lineTo(size.width, size.height * 0.94f)
                drawPath(
                    p, color = AAccentDeep,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2.dp.toPx(), cap = StrokeCap.Round
                    )
                )
            }
        }
        Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
            MeText(title, 20.sp, ATxt, FontWeight.Bold, maxLines = 1)
            MeText(subtitle, 11.5.sp, ASub, modifier = Modifier.padding(top = 2.dp), maxLines = 1)
        }
        if (gear) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE8FFFFFF))
                    .clickable { onGear() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                MeText("设置", 12.5.sp, AMid, FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EmptyHint(backdrop: com.kyant.backdrop.Backdrop) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                MeText("问我你的运动健康数据", 15.sp, AMid, FontWeight.SemiBold)
                MeText(
                    "跑步、骑行、步行、健身，配速心率步频，睡眠血氧压力，体重体脂，训练状态和成绩预测都能问",
                    12.sp, ASub, modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun GlassBox(
    backdrop: com.kyant.backdrop.Backdrop,
    corner: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(corner) },
                effects = {
                    blur(8.dp.toPx())
                    lens(24.dp.toPx(), 24.dp.toPx())
                },
                highlight = { Highlight.Default },
                onDrawSurface = { drawRect(Color(0x99F8FCFF)) }
            )
    ) { content() }
}

@Composable
private fun Bubble(ctx: Context, backdrop: com.kyant.backdrop.Backdrop, m: AskMsg) {
    val me = m.role == "user"
    if (!me && !m.error && m.text.isBlank() && m.sources.isEmpty()) return
    val hasChart = !me && !m.error && m.text.contains("\"metric\"")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (me) Arrangement.End else Arrangement.Start
    ) {
        Box(modifier = Modifier.widthIn(max = if (hasChart) 342.dp else 312.dp)) {
            if (me) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(AAccent)
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    m.files.forEach { f ->
                        if (f.thumb != null) {
                            Image(
                                bitmap = f.thumb.asImageBitmap(),
                                contentDescription = f.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .widthIn(max = 200.dp)
                                    .heightIn(max = 220.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x33FFFFFF))
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                MeText(
                                    f.name.substringAfterLast('.', "?").take(4).uppercase(),
                                    10.sp, Color.White, FontWeight.Bold
                                )
                                MeText(
                                    "  " + f.name,
                                    12.sp, Color.White, maxLines = 1,
                                    modifier = Modifier.widthIn(max = 150.dp)
                                )
                            }
                        }
                    }
                    if (m.text.isNotBlank()) {
                        SelectionContainer { MeText(m.text, 14.sp, Color.White) }
                    }
                }
            } else {
                GlassBox(backdrop, 18.dp) {
                    Column(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (m.error) {
                            MeText(m.text, 14.sp, Color(0xFFD4380D))
                        } else {
                            parseAnswer(m.text).forEach { seg ->
                                seg.text?.takeIf { it.isNotBlank() }?.let {
                                    SelectionContainer { MarkdownText(it) }
                                }
                                seg.chart?.let { AssistantChart(ctx, it) }
                            }
                            if (m.sources.isNotEmpty()) {
                                SourcesBlock(ctx, m)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcesBlock(ctx: Context, m: AskMsg) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0x14000000))
        )
        val head = if (m.searches > 0) "联网搜索 ${m.searches} 次 · 参考来源" else "参考来源"
        MeText(
            head, 11.sp, ASub, FontWeight.SemiBold,
            modifier = Modifier.padding(top = 7.dp, bottom = 2.dp)
        )
        m.sources.take(8).forEachIndexed { i, s ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { openSourceUrl(ctx, s.url) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                MeText("${i + 1}. ", 11.5.sp, AAccent, FontWeight.SemiBold)
                MeText(
                    s.title.ifBlank { s.url },
                    11.5.sp,
                    Color(0xFF2F6BFF),
                    maxLines = 2,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private fun openSourceUrl(ctx: Context, url: String) {
    if (url.isBlank()) return
    runCatching {
        ctx.startActivity(
            android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url)
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

@Composable
private fun Thinking(backdrop: com.kyant.backdrop.Backdrop) {
    val t = rememberInfiniteTransition(label = "dots")
    val p1 by t.animateFloat(0f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "d1")
    val p2 by t.animateFloat(0f, 1f, infiniteRepeatable(
        tween(700, delayMillis = 140), RepeatMode.Reverse
    ), label = "d2")
    val p3 by t.animateFloat(0f, 1f, infiniteRepeatable(
        tween(700, delayMillis = 280), RepeatMode.Reverse
    ), label = "d3")

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        GlassBox(backdrop, 18.dp, modifier = Modifier.widthIn(max = 120.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(p1, p2, p3).forEach { p ->
                    Box(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(6.dp)
                            .graphicsLayer {
                                alpha = 0.35f + 0.65f * p
                                translationY = -3f * p
                            }
                            .clip(CircleShape)
                            .background(AAccent)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickRow(onPick: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        run {
            for (q in QUICK) {
                val ia = remember { MutableInteractionSource() }
                val s = pressScale(ia)
                Box(
                    modifier = Modifier
                        .graphicsLayer { scaleX = s; scaleY = s }
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xF8FFFFFF))
                        .border(1.dp, Color(0xFFE3E8F0), RoundedCornerShape(999.dp))
                        .clickable(interactionSource = ia, indication = null) { onPick(q) }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    MeText(q, 12.5.sp, AMid, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun InputBar(
    st: AssistantState,
    backdrop: com.kyant.backdrop.Backdrop,
    onAdd: () -> Unit,
    onSend: () -> Unit
) {
    val ia = remember { MutableInteractionSource() }
    val s = pressScale(ia, 0.94f)
    val addIa = remember { MutableInteractionSource() }
    val addScale = pressScale(addIa, 0.9f)
    val canSend = (st.input.trim().isNotEmpty() || st.pending.isNotEmpty()) && !st.busy
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { scaleX = addScale; scaleY = addScale }
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0xF8FFFFFF))
                .border(1.dp, Color(0xFFE3E8F0), CircleShape)
                .clickable(interactionSource = addIa, indication = null) { onAdd() },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(18.dp)) {
                drawLine(
                    AAccentDeep,
                    Offset(size.width / 2f, size.height * 0.18f),
                    Offset(size.width / 2f, size.height * 0.82f),
                    strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round
                )
                drawLine(
                    AAccentDeep,
                    Offset(size.width * 0.18f, size.height / 2f),
                    Offset(size.width * 0.82f, size.height / 2f),
                    strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            GlassBox(backdrop, 22.dp) {
                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    BasicTextField(
                        value = st.input,
                        onValueChange = { st.input = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp, max = 110.dp),
                        textStyle = TextStyle(fontSize = 14.sp, color = ATxt),
                        cursorBrush = SolidColor(AAccent),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = ImeAction.Send
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onSend = { if (canSend) onSend() }
                        ),
                        decorationBox = { inner ->
                            if (st.input.length == 0) {
                                MeText("问问你的运动数据…", 14.sp, Color(0xFFA9B2C0))
                            }
                            inner()
                        }
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .graphicsLayer { scaleX = s; scaleY = s }
                .size(44.dp)
                .clip(CircleShape)
                .background(if (canSend) AAccent else Color(0x66F07A2F))
                .clickable(interactionSource = ia, indication = null) { if (canSend) onSend() },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(18.dp)) {
                val p = androidx.compose.ui.graphics.Path()
                p.moveTo(size.width * 0.12f, size.height * 0.5f)
                p.lineTo(size.width * 0.9f, size.height * 0.5f)
                p.moveTo(size.width * 0.62f, size.height * 0.18f)
                p.lineTo(size.width * 0.92f, size.height * 0.5f)
                p.lineTo(size.width * 0.62f, size.height * 0.82f)
                drawPath(
                    p, color = Color.White,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2.2.dp.toPx(), cap = StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round
                    )
                )
            }
        }
    }
}

@Composable
private fun ConfigPanel(
    ctx: Context,
    backdrop: com.kyant.backdrop.Backdrop,
    onDone: () -> Unit
) {
    var base by remember { mutableStateOf(Assistant.base(ctx)) }
    var model by remember { mutableStateOf(Assistant.model(ctx)) }
    var key by remember { mutableStateOf(Assistant.key(ctx)) }
    var web by remember { mutableStateOf(Assistant.webEnabled(ctx)) }
    var hint by remember { mutableStateOf("") }
    var pick by remember {
        mutableStateOf(
            Assistant.PRESETS.indexOfFirst { it[1] == Assistant.base(ctx) }.coerceAtLeast(0)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        MeText(
            "想在 App 内直接问答就填自己的模型密钥；运动与健康数据由系统助手在本机读取，不上传。",
            12.5.sp, AMid, modifier = Modifier.padding(bottom = 10.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Assistant.PRESETS.forEachIndexed { i, p ->
                val on = i == pick
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (on) Color(0xFFFFF2E8) else Color(0xF8FFFFFF))
                        .border(
                            1.dp,
                            if (on) Color(0xFFFF9A4D) else Color(0xFFE3E8F0),
                            RoundedCornerShape(999.dp)
                        )
                        .clickable {
                            pick = i
                            base = p[1]
                            model = p[2]
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    MeText(p[0], 12.5.sp, if (on) AAccent else AMid, maxLines = 1)
                }
            }
        }

        Field("接口地址", base) { base = it }
        Spacer(Modifier.height(10.dp))
        Field("模型", model) { model = it }
        Spacer(Modifier.height(10.dp))
        Field("API Key", key) { key = it }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xF2FFFFFF))
                .border(1.dp, Color(0xFFE3E8F0), RoundedCornerShape(14.dp))
                .clickable {
                    web = !web
                    Assistant.setWebEnabled(ctx, web)
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                MeText("联网搜索", 13.sp, ATxt, FontWeight.SemiBold)
                MeText(
                    "仅火山方舟生效，用于新闻、天气等实时信息；账号不支持时会自动降级为普通回答",
                    10.5.sp, ASub, modifier = Modifier.padding(top = 3.dp)
                )
            }
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (web) AAccent else Color(0xFFD6DCE5)),
                contentAlignment = if (web) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }


        MeText(
            "在 " + Assistant.PRESETS[pick][3] + " 申请密钥后复制到这里。",
            11.5.sp, ASub, modifier = Modifier.padding(top = 8.dp)
        )

        if (hint.length > 0) {
            MeText(hint, 12.sp, Color(0xFFD4380D), modifier = Modifier.padding(top = 8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val ia = remember { MutableInteractionSource() }
            val s = pressScale(ia, 0.96f)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { scaleX = s; scaleY = s }
                    .clip(RoundedCornerShape(999.dp))
                    .background(AAccent)
                    .clickable(interactionSource = ia, indication = null) {
                        if (key.trim().length < 8) {
                            hint = "密钥看起来不完整，再检查一下"
                        } else {
                            Assistant.save(ctx, base, model, key)
                            hint = ""
                            onDone()
                        }
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                MeText("启用在线模型", 14.sp, Color.White, FontWeight.Bold, maxLines = 1)
            }
        }
        if (Assistant.configured(ctx)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x66FFFFFF))
                    .clickable {
                        Assistant.clear(ctx)
                        key = ""
                        hint = "已清除本机密钥"
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                MeText("清除密钥", 13.sp, AMid, maxLines = 1)
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Field(label: String, value: String, hint: String = "必填", onChange: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        MeText(label, 11.5.sp, ASub, modifier = Modifier.padding(start = 4.dp, bottom = 5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xF2FFFFFF))
                .border(1.dp, Color(0xFFE3E8F0), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 13.sp, color = ATxt),
                cursorBrush = SolidColor(AAccent),
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = ImeAction.Next
                ),
                decorationBox = { inner ->
                    if (value.length == 0) {
                        MeText(hint, 13.sp, Color(0xFFA9B2C0))
                    }
                    inner()
                }
            )
        }
    }
}
