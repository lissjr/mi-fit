package com.hanxing.mifit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.ClickableText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val MD_INK = Color(0xFF1D2129)
private val MD_SUB = Color(0xFF4E5969)
private val MD_ACCENT = Color(0xFFE85D16)
private val MD_LINE = Color(0x1F000000)
private val MD_CODE_BG = Color(0x14000000)
private val MD_HEAD_BG = Color(0x14F07A2F)
private val MD_QUOTE_BG = Color(0x0D000000)
private const val TAG_URL = "url"

private enum class K { H, CODE, TABLE, QUOTE, BULLET, HR, P, IMAGE }
private class B(
    val k: K,
    val level: Int = 0,
    val text: String = "",
    val table: List<List<String>>? = null,
    val marker: String = "",
    val url: String = "",
    val alt: String = ""
)

private val DELIM = Regex("^[\\s|:-]+$")
private val TOKEN = Regex(
    "(`[^`\\n]+`)|(\\*\\*[^*\\n]+\\*\\*)|(\\[[^]\\n]+]\\([^)\\s]+\\))|(\\*[^*\\n]+\\*)|(https?://[^\\s\\])>]+)"
)

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MD_INK,
    fontSize: androidx.compose.ui.unit.TextUnit = 14.sp,
    headingColor: Color = color
) {
    val blocks = remember(text) { parseBlocks(text) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        blocks.forEach { b ->
            when (b.k) {
                K.H -> InlineText(
                    b.text,
                    TextStyle(
                        color = headingColor,
                        fontSize = if (b.level <= 1) 17.sp else if (b.level == 2) 15.5.sp else 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 22.sp
                    )
                )
                K.P -> InlineText(
                    b.text,
                    TextStyle(color = color, fontSize = fontSize, lineHeight = 21.sp)
                )
                K.QUOTE -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MD_QUOTE_BG)) {
                    Box(
                        Modifier
                            .padding(start = 0.dp)
                            .width(3.dp)
                            .heightIn(min = 20.dp)
                            .background(MD_ACCENT)
                    )
                    InlineText(
                        b.text,
                        TextStyle(color = MD_SUB, fontSize = fontSize, lineHeight = 21.sp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
                K.BULLET -> Row(Modifier.fillMaxWidth()) {
                    BasicText(
                        "    ".repeat(b.level) + b.marker,
                        style = TextStyle(color = MD_ACCENT, fontSize = fontSize, lineHeight = 21.sp),
                        modifier = Modifier.widthIn(min = 18.dp).padding(end = 5.dp)
                    )
                    InlineText(
                        b.text,
                        TextStyle(color = color, fontSize = fontSize, lineHeight = 21.sp),
                        modifier = Modifier.weight(1f)
                    )
                }
                K.HR -> Box(Modifier.fillMaxWidth().height(1.dp).background(MD_LINE))
                K.CODE -> Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(MD_CODE_BG)
                        .horizontalScroll(rememberScrollState())
                ) {
                    BasicText(
                        b.text,
                        style = TextStyle(
                            color = MD_INK,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        ),
                        modifier = Modifier.padding(10.dp)
                    )
                }
                K.TABLE -> TableBlock(b.table ?: emptyList())
                K.IMAGE -> RemoteImage(b.url, b.alt)
            }
        }
    }
}

@Composable
private fun InlineText(src: String, style: TextStyle, modifier: Modifier = Modifier) {
    val annotated = renderInline(src, style.color, style.fontSize)
    val ctx = LocalContext.current
    ClickableText(
        text = annotated,
        style = style,
        modifier = modifier,
        onClick = { offset ->
            val start = (offset - 1).coerceAtLeast(0)
            annotated.getStringAnnotations(TAG_URL, start, offset + 1)
                .firstOrNull()?.item?.let { url ->
                    runCatching {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(url)
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(intent)
                    }
                }
        }
    )
}

@Composable
private fun TableBlock(rows: List<List<String>>) {
    if (rows.isEmpty()) return
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, MD_LINE, RoundedCornerShape(10.dp))
            .horizontalScroll(rememberScrollState())
    ) {
        Column(Modifier.background(Color(0x66FFFFFF))) {
            rows.forEachIndexed { r, row ->
                Row(
                    Modifier.then(if (r == 0) Modifier.background(MD_HEAD_BG) else Modifier)
                ) {
                    row.forEach { cell ->
                        Box(
                            Modifier
                                .widthIn(min = 72.dp)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            InlineText(
                                cell,
                                TextStyle(
                                    color = MD_INK,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal
                                )
                            )
                        }
                    }
                }
                if (r < rows.lastIndex) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MD_LINE))
                }
            }
        }
    }
}

private fun renderInline(src: String, base: Color, size: androidx.compose.ui.unit.TextUnit): AnnotatedString {
    return buildAnnotatedString {
        var last = 0
        for (m in TOKEN.findAll(src)) {
            if (m.range.first > last) append(src.substring(last, m.range.first))
            val g = m.value
            when {
                g.startsWith("`") -> withStyle(
                    SpanStyle(
                        background = MD_CODE_BG,
                        fontFamily = FontFamily.Monospace,
                        fontSize = size * 0.92f
                    )
                ) { append(g.trim('`')) }
                g.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(g.removePrefix("**").removeSuffix("**"))
                }
                g.startsWith("[") -> {
                    val lm = Regex("\\[([^]]+)]\\(([^)]+)\\)").find(g)
                    val label = lm?.groupValues?.get(1) ?: g
                    val url = lm?.groupValues?.get(2) ?: ""
                    if (url.isNotBlank()) pushStringAnnotation(TAG_URL, url)
                    withStyle(SpanStyle(color = MD_ACCENT)) { append(label) }
                    if (url.isNotBlank()) pop()
                }
                g.startsWith("*") -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(g.trim('*'))
                }
                g.startsWith("http://") || g.startsWith("https://") -> {
                    val url = g.trimEnd('.', '。', ',', '，', ';', '；', ':', '：', '!', '！', '?', '？', '）', ')')
                    pushStringAnnotation(TAG_URL, url)
                    withStyle(SpanStyle(color = MD_ACCENT)) { append(url) }
                    pop()
                    val tail = g.substring(url.length)
                    if (tail.isNotEmpty()) append(tail)
                }
                else -> append(g)
            }
            last = m.range.last + 1
        }
        if (last < src.length) append(src.substring(last))
        if (length == 0) append("")
    }
}

private fun parseBlocks(src: String): List<B> {
    val lines = src.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    val out = ArrayList<B>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val t = raw.trim()
        if (t.isEmpty()) { i++; continue }

        if (t.startsWith("```")) {
            val buf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                buf.append(lines[i]).append('\n'); i++
            }
            i++ // 跳过结束围栏（或越界）
            out.add(B(K.CODE, text = buf.toString().trimEnd('\n')))
            continue
        }

        if (t.contains('|') && i + 1 < lines.size && isDelim(lines[i + 1].trim())) {
            val rows = ArrayList<List<String>>()
            while (i < lines.size) {
                val r = lines[i].trim()
                if (r.isEmpty() || !r.contains('|')) break
                if (!(rows.isEmpty() && isDelim(r))) rows.add(parseRow(r))
                i++
            }
            if (rows.isNotEmpty()) out.add(B(K.TABLE, table = rows))
            continue
        }

        val imgMd = Regex("""^!\[([^\]]*)]\(([^)\s]+)\)$""").find(t)
        if (imgMd != null) {
            out.add(B(K.IMAGE, url = imgMd.groupValues[2], alt = imgMd.groupValues[1]))
            i++; continue
        }
        if (Regex("""^https?://\S+\.(?:png|jpe?g|webp|gif|bmp)(?:\?\S*)?$""", RegexOption.IGNORE_CASE).matches(t)) {
            out.add(B(K.IMAGE, url = t, alt = ""))
            i++; continue
        }

        val h = Regex("^(#{1,4})\\s+(.*)$").find(t)
        if (h != null) {
            out.add(B(K.H, level = h.groupValues[1].length, text = h.groupValues[2].trim()))
            i++; continue
        }

        if (Regex("^(-{3,}|\\*{3,})$").matches(t)) {
            out.add(B(K.HR)); i++; continue
        }

        if (t.startsWith(">")) {
            out.add(B(K.QUOTE, text = t.removePrefix(">").trim()))
            i++; continue
        }

        val ul = Regex("^(\\s*)[-*•]\\s+(.*)$").find(raw)
        val ol = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$").find(raw)
        if (ul != null) {
            val indent = (ul.groupValues[1].length / 2).coerceAtMost(3)
            out.add(B(K.BULLET, level = indent, text = ul.groupValues[2].trim(), marker = "•"))
            i++; continue
        }
        if (ol != null) {
            val indent = (ol.groupValues[1].length / 2).coerceAtMost(3)
            out.add(
                B(
                    K.BULLET, level = indent, text = ol.groupValues[3].trim(),
                    marker = ol.groupValues[2] + "."
                )
            )
            i++; continue
        }

        // 普通段落：合并到空行或下一个块起始
        val buf = StringBuilder(t)
        i++
        while (i < lines.size) {
            val nxt = lines[i].trim()
            if (nxt.isEmpty() || isBlockStart(nxt)) break
            buf.append('\n').append(nxt)
            i++
        }
        out.add(B(K.P, text = buf.toString()))
    }
    return out
}

private fun isDelim(s: String): Boolean =
    s.contains('-') && s.all { it == '-' || it == ':' || it == '|' || it == ' ' }

private fun isBlockStart(t: String): Boolean {
    if (t.startsWith("```") || t.startsWith("#") || t.startsWith(">")) return true
    if (t.startsWith("![")) return true
    if (Regex("""^https?://\S+\.(?:png|jpe?g|webp|gif|bmp)(?:\?\S*)?$""", RegexOption.IGNORE_CASE).matches(t)) return true
    if (Regex("^(-{3,}|\\*{3,})$").matches(t)) return true
    if (Regex("^[-*•]\\s+").matches(t)) return true
    if (Regex("^\\d+[.)]\\s+").matches(t)) return true
    return false
}

private fun parseRow(s: String): List<String> {
    var x = s
    if (x.startsWith("|")) x = x.substring(1)
    if (x.endsWith("|")) x = x.substring(0, x.length - 1)
    return x.split("|").map { it.trim() }
}
