package com.hanxing.mifit

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val C_ACCENT = Color(0xFFF07A2F)
private val C_INK = Color(0xFF1D2129)
private val C_SUB = Color(0xFF86909C)
private val C_GRID = Color(0x14000000)
private val C_CARD = Color(0xF2FFFFFF)

data class ChartIntent(val metric: String, val n: Int)
data class AnswerSeg(val text: String? = null, val chart: ChartIntent? = null)

private val CHART_METRICS = setOf(
    "weekly_distance", "weekly_duration", "weekly_sessions", "weekly_pace", "weekly_hr",
    "runs_distance", "runs_pace", "runs_hr"
)

// 匹配 ```mifit-chart / ```json / 无语言 代码块里的扁平 JSON
private val CODE_BLOCK = Regex("```[A-Za-z0-9_-]*\\s*(\\{.*?\\})\\s*```", RegexOption.DOT_MATCHES_ALL)

fun parseAnswer(raw: String): List<AnswerSeg> {
    if (raw.isEmpty()) return listOf(AnswerSeg(text = raw))
    val out = ArrayList<AnswerSeg>()
    var last = 0
    for (m in CODE_BLOCK.findAll(raw)) {
        val intent = parseChartJson(m.groupValues[1]) ?: continue
        if (m.range.first > last) {
            out.add(AnswerSeg(text = raw.substring(last, m.range.first)))
        }
        out.add(AnswerSeg(chart = intent))
        last = m.range.last + 1
    }
    if (last < raw.length) out.add(AnswerSeg(text = raw.substring(last)))
    if (out.isEmpty()) out.add(AnswerSeg(text = raw))
    return out
}

private fun parseChartJson(json: String): ChartIntent? {
    return try {
        val o = JSONObject(json)
        val metric = o.optString("metric", "")
        if (metric !in CHART_METRICS) return null
        var n = o.optInt("weeks", 0)
        if (n <= 0) n = o.optInt("count", 0)
        if (n <= 0) n = if (metric.startsWith("weekly")) 8 else 10
        ChartIntent(metric, n)
    } catch (t: Throwable) {
        null
    }
}

@Composable
fun AssistantChart(ctx: Context, intent: ChartIntent) {
    var data by remember(intent) { mutableStateOf<Charts.Data?>(null) }
    var expand by remember(intent) { mutableStateOf(false) }
    LaunchedEffect(intent) {
        Thread {
            val d = try {
                Charts.build(ctx, intent.metric, intent.n)
            } catch (t: Throwable) {
                null
            }
            Handler(Looper.getMainLooper()).post { data = d }
        }.start()
    }

    Column(
        modifier = Modifier
            .padding(top = 9.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C_CARD)
            .border(1.dp, Color(0x12000000), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        val d = data
        BasicText(
            d?.title ?: "正在生成图表…",
            style = TextStyle(fontSize = 12.5.sp, color = C_INK, fontWeight = FontWeight.SemiBold)
        )
        if (d == null) {
            BasicText(
                "读取本机数据中",
                style = TextStyle(fontSize = 11.sp, color = C_SUB),
                modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
            )
            return@Column
        }
        val valid = d.values.any { !it.isNaN() }
        if (!valid || d.labels.isEmpty()) {
            BasicText(
                "这段时间没有足够数据画图",
                style = TextStyle(fontSize = 11.sp, color = C_SUB),
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
            )
            return@Column
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expand = true }
        ) {
            ChartCanvas(d)
        }
        BasicText(
            "点击放大 · 可保存为图片",
            style = TextStyle(fontSize = 10.sp, color = C_SUB, textAlign = androidx.compose.ui.text.style.TextAlign.End),
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
        )
    }

    if (expand && data != null) {
        ChartViewerDialog(ctx, data!!) { expand = false }
    }
}

@Composable
private fun ChartViewerDialog(ctx: Context, d: Charts.Data, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onClose) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .padding(16.dp)
        ) {
            BasicText(
                d.title,
                style = TextStyle(
                    fontSize = 15.sp,
                    color = C_INK,
                    fontWeight = FontWeight.Bold
                )
            )
            ChartCanvas(d, chartHeight = 300.dp)

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (busy) Color(0x66F07A2F) else C_ACCENT)
                        .clickable(enabled = !busy) {
                            busy = true
                            scope.launch {
                                val msg = try {
                                    val bmp = withContext(Dispatchers.IO) { renderChartBitmap(d) }
                                    withContext(Dispatchers.IO) {
                                        MediaSaver.saveBitmap(ctx, bmp, "mifit_chart")
                                    }
                                } catch (t: Throwable) {
                                    "保存失败：" + (t.message ?: "未知错误")
                                }
                                busy = false
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        if (busy) "保存中…" else "保存图片",
                        style = TextStyle(fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFFF2F3F5))
                        .clickable { onClose() }
                        .padding(horizontal = 20.dp, vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    BasicText("关闭", style = TextStyle(fontSize = 14.sp, color = C_INK))
                }
            }
        }
    }
}

/** 用 Android 原生 Canvas 按同一份图表数据绘制高清 PNG（白底），供保存到相册。 */
private fun renderChartBitmap(d: Charts.Data): Bitmap {
    val w = 1080
    val h = 720
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    c.drawColor(AndroidColor.WHITE)

    val accent = AndroidColor.rgb(0xF0, 0x7A, 0x2F)
    val ink = AndroidColor.rgb(0x1D, 0x21, 0x29)
    val sub = AndroidColor.rgb(0x86, 0x90, 0x9C)
    val grid = AndroidColor.argb(0x14, 0, 0, 0)

    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink; textSize = 38f; isFakeBoldText = true
    }
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sub; textSize = 24f }
    val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent; textSize = 24f; textAlign = Paint.Align.CENTER
    }
    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = grid; strokeWidth = 2f
    }

    c.drawText(d.title ?: "", 48f, 66f, titlePaint)

    val left = 120f
    val right = w - 40f
    val top = 120f
    val bottom = h - 90f
    val pw = right - left
    val ph = bottom - top
    val n = d.values.size
    if (n == 0) return bmp

    var hi = Double.NaN
    var lo = 0.0
    for (v in d.values) {
        if (v.isNaN()) continue
        if (hi.isNaN() || v > hi) hi = v
        if (d.adaptiveMin && (lo == 0.0 || v < lo)) lo = v
    }
    if (hi.isNaN()) return bmp
    if (d.adaptiveMin) {
        val pad = maxOf(20.0, (hi - lo) * 0.28)
        lo -= pad; hi += pad
    } else {
        lo = 0.0
        hi = if (hi <= 0) 1.0 else hi * 1.18
    }
    val range = (hi - lo).takeIf { it > 0 } ?: 1.0
    fun y(v: Double) = (top + ph * (1.0 - (v - lo) / range)).toFloat()

    for (g in 0..4) {
        val gy = top + ph * (g / 4.0).toFloat()
        c.drawLine(left, gy, right, gy, linePaint)
        val yv = hi - range * (g / 4.0)
        val yl = formatValue(yv, d.fmt)
        val tw = labelPaint.measureText(yl)
        c.drawText(yl, left - 16f - tw, gy + 8f, labelPaint)
    }

    val slot = pw / n
    fun xAt(i: Int) = left + slot * (i + 0.5f)

    val xStep = kotlin.math.max(1, kotlin.math.ceil(n / 6.0).toInt())
    for (i in d.labels.indices) {
        if (i % xStep != 0 && i != n - 1) continue
        val xl = d.labels[i]
        val tw = labelPaint.measureText(xl)
        c.drawText(xl, xAt(i) - tw / 2f, bottom + 40f, labelPaint)
    }

    if (d.kind == "bar") {
        val barW = slot * 0.52f
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        for (i in 0 until n) {
            val v = d.values[i]
            if (v.isNaN()) continue
            val yTop = y(v)
            val rect = android.graphics.RectF(
                xAt(i) - barW / 2f, yTop,
                xAt(i) + barW / 2f, bottom
            )
            c.drawRoundRect(rect, 10f, 10f, barPaint)
            if (n <= 10) c.drawText(formatValue(v, d.fmt), xAt(i), yTop - 10f, valuePaint)
        }
    } else {
        val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        val path = android.graphics.Path()
        var started = false
        for (i in 0 until n) {
            val v = d.values[i]
            if (v.isNaN()) { started = false; continue }
            val px = xAt(i); val py = y(v)
            if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
        }
        c.drawPath(path, pathPaint)
        for (i in 0 until n) {
            val v = d.values[i]
            if (v.isNaN()) continue
            c.drawCircle(xAt(i), y(v), 7f, dotPaint)
            if (n <= 10) c.drawText(formatValue(v, d.fmt), xAt(i), y(v) - 16f, valuePaint)
        }
    }
    return bmp
}

@Composable
private fun ChartCanvas(d: Charts.Data, chartHeight: androidx.compose.ui.unit.Dp = 188.dp) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 9.sp, color = C_SUB)
    val valueStyle = TextStyle(fontSize = 9.sp, color = C_ACCENT, fontWeight = FontWeight.Medium)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(chartHeight)
            .padding(top = 10.dp, bottom = 4.dp)
    ) {
        val left = 40.dp.toPx()
        val right = 10.dp.toPx()
        val top = 14.dp.toPx()
        val bottom = 22.dp.toPx()
        val pw = size.width - left - right
        val ph = size.height - top - bottom
        val n = d.values.size

        var hi = Double.NaN
        var lo = 0.0
        for (v in d.values) {
            if (v.isNaN()) continue
            if (hi.isNaN() || v > hi) hi = v
            if (d.adaptiveMin && (lo == 0.0 || v < lo)) lo = v
        }
        if (hi.isNaN()) return@Canvas
        if (d.adaptiveMin) {
            val pad = maxOf(20.0, (hi - lo) * 0.28)
            lo -= pad; hi += pad
        } else {
            lo = 0.0
            hi = if (hi <= 0) 1.0 else hi * 1.18
        }
        val range = (hi - lo).takeIf { it > 0 } ?: 1.0

        fun y(v: Double): Float {
            val frac = 1.0 - (v - lo) / range
            return top + ph * frac.toFloat()
        }

        // 横向网格 + Y 标签（4 条）
        for (g in 0..4) {
            val frac = g / 4.0
            val gy = top + ph * frac.toFloat()
            drawLine(C_GRID, Offset(left, gy), Offset(left + pw, gy), strokeWidth = 1f)
            val yv = hi - range * frac
            val yl = measurer.measure(formatAxis(yv, d.fmt), labelStyle)
            drawText(yl, topLeft = Offset(left - 6.dp.toPx() - yl.size.width.toFloat(), gy - yl.size.height / 2f))
        }

        val slot = pw / n
        val xAt = { i: Int -> left + slot * (i + 0.5f) }

        // X 标签稀疏显示，最多约 6 个
        val xStep = kotlin.math.max(1, kotlin.math.ceil(n / 6.0).toInt())
        for (i in d.labels.indices) {
            if (i % xStep != 0 && i != n - 1) continue
            val xl = measurer.measure(d.labels[i], labelStyle)
            drawText(xl, topLeft = Offset(xAt(i) - xl.size.width / 2f, top + ph + 6.dp.toPx()))
        }

        if (d.kind == "bar") {
            val barW = slot * 0.52f
            for (i in 0 until n) {
                val v = d.values[i]
                if (v.isNaN()) continue
                val yTop = y(v)
                drawRoundRect(
                    color = C_ACCENT,
                    topLeft = Offset(xAt(i) - barW / 2f, yTop),
                    size = Size(barW, (top + ph - yTop).coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                if (n <= 10) {
                    val vl = measurer.measure(formatValue(v, d.fmt), valueStyle)
                    drawText(vl, topLeft = Offset(xAt(i) - vl.size.width / 2f, yTop - vl.size.height.toFloat() - 2.dp.toPx()))
                }
            }
        } else {
            // 折线，NaN 处断开
            var path = Path()
            var started = false
            for (i in 0 until n) {
                val v = d.values[i]
                if (v.isNaN()) { started = false; continue }
                val px = xAt(i); val py = y(v)
                if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
            }
            drawPath(
                path = path,
                color = C_ACCENT,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            )
            for (i in 0 until n) {
                val v = d.values[i]
                if (v.isNaN()) continue
                drawCircle(C_ACCENT, radius = 3.2.dp.toPx(), center = Offset(xAt(i), y(v)))
                if (n <= 10) {
                    val vl = measurer.measure(formatValue(v, d.fmt), valueStyle)
                    drawText(vl, topLeft = Offset(xAt(i) - vl.size.width / 2f, y(v) - vl.size.height.toFloat() - 5.dp.toPx()))
                }
            }
        }
    }
}

private fun formatValue(v: Double, fmt: String): String {
    if (v.isNaN()) return ""
    return when (fmt) {
        "pace" -> {
            val s = Math.round(v).toInt()
            "%d'%02d\"".format(s / 60, s % 60)
        }
        "int" -> Math.round(v).toString()
        else -> if (Math.abs(v - Math.round(v)) < 0.05) Math.round(v).toString()
        else String.format("%.1f", v)
    }
}

private fun formatAxis(v: Double, fmt: String): String = formatValue(v, fmt)
