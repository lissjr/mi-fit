package com.hanxing.mifit

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

object HealthCompose {
    @JvmStatic
    fun createView(context: Context, health: Health?, sync: String): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { HealthContent(health, sync) }
        }
    }
}

private val HTxt = Color(0xFF1D2129)
private val HSub = Color(0xFF86909C)
private val HMid = Color(0xFF4E5969)
private val HHr = Color(0xFFE8463C)
private val HSpo2 = Color(0xFF14A0C0)
private val HSleep = Color(0xFF6B5BD2)
private val HStep = Color(0xFF2AA45C)
private val HStress = Color(0xFF2B6BE0)
private val HWeight = Color(0xFFFF7A2F)
private val HFat = Color(0xFF9254DE)

@Composable
private fun HealthContent(h: Health?, sync: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .enterMotion(0)
    ) {
        PageHeader("健康", sync)

        if (h == null) {
            MeText(
                "还没有读到数据，下拉刷新或检查 root 授权",
                13.sp,
                HSub,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 70.dp)
            )
            return@Column
        }

        HealthSection("今日体征", "小米运动健康 · 官方字段")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KpiCard(
                "心率",
                if (h.hrNow > 0) h.hrNow.toString() else "—",
                "bpm",
                if (h.hrMin > 0) "最低 ${h.hrMin} · 最高 ${h.hrMax}" else "今日还没有采样",
                HHr,
                Modifier.weight(1f)
            )
            KpiCard(
                "血氧",
                if (h.spo2Now > 0) h.spo2Now.toString() else "—",
                "%",
                if (h.spo2Min > 0) "最低 ${h.spo2Min} · 均 ${h.spo2Avg}" else "今日还没有采样",
                HSpo2,
                Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KpiCard(
                "步数",
                HealthPage.fmt(h.steps),
                "步",
                String.format("%.2f km · %d kcal", h.stepDistM / 1000.0, h.stepCal),
                HStep,
                Modifier.weight(1f)
            )
            KpiCard(
                "压力",
                if (h.stressNow > 0) h.stressNow.toString() else "—",
                "",
                if (h.stressAvg > 0) "均 ${h.stressAvg} · 有效站立 ${h.standHours}h" else "今日还没有采样",
                HStress,
                Modifier.weight(1f)
            )
        }

        if (h.hasWeight) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val muscle = if (h.muscle > 0) String.format("肌肉 %.1fkg", h.muscle) else ""
                val weightSub = buildString {
                    append(muscle)
                    if (h.bmr > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("基础代谢 ").append(h.bmr)
                    }
                    if (isEmpty()) append("只有体重，没有体成分")
                }
                KpiCard(
                    "体重",
                    String.format("%.2f", h.kg),
                    "kg",
                    weightSub,
                    HWeight,
                    Modifier.weight(1f)
                )
                if (h.bodyFat > 0) {
                    val date = if (h.fatTs > 0) {
                        java.text.SimpleDateFormat("MM-dd", java.util.Locale.US)
                            .format(java.util.Date(h.fatTs * 1000L)) + " 体脂秤"
                    } else ""
                    KpiCard(
                        "体脂率",
                        String.format("%.1f", h.bodyFat),
                        "%",
                        date,
                        HFat,
                        Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
        }

        if (h.hr.isNotEmpty()) {
            val series = HealthPage.down(h.hr, 120)
            val lo = if (h.hrMin > 0) h.hrMin.toDouble() else 40.0
            val hi = if (h.hrMax > 0) h.hrMax.toDouble() else 160.0
            Spacer(Modifier.height(8.dp))
            ChartCard(
                "今日心率",
                series,
                lo - 5,
                hi + 5,
                HHr,
                "${spanText(h.hr)} · 共 ${h.hr.size} 条，每格约 ${Math.max(1, h.hr.size / 120)} 分钟"
            )
        }

        HealthSection("最近一晚睡眠", if (h.hasSleep) HealthPage.endTimeText(h.sleepEnd) else "")
        if (h.hasSleep) {
            SleepCard(h)
        } else {
            PlainCard("库里没有可用的睡眠记录")
        }

        if (h.hrvTrend.size > 1) {
            Spacer(Modifier.height(8.dp))
            HrvCard(h)
        }

        if (h.spo2.isNotEmpty()) {
            val series = HealthPage.down(h.spo2, 100)
            Spacer(Modifier.height(8.dp))
            ChartCard(
                "今日血氧",
                series,
                88.0,
                100.0,
                HSpo2,
                "${spanText(h.spo2)} · 共 ${h.spo2.size} 条"
            )
        }

        if (h.hasWeight && h.weightTrend.size > 1) {
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (p in h.weightTrend) {
                lo = minOf(lo, p[1])
                hi = maxOf(hi, p[1])
            }
            Spacer(Modifier.height(8.dp))
            ChartCard(
                "体重趋势",
                ArrayList(h.weightTrend),
                lo - 1,
                hi + 1,
                HWeight,
                "最近 ${h.weightTrend.size} 次称重"
            )
        }

        MeText(
            "以上数值全部来自小米运动健康本地库的原始字段，未做任何推算；库里没有的指标不显示。",
            11.sp,
            HSub,
            modifier = Modifier.padding(start = 4.dp, top = 14.dp)
        )
    }
}

@Composable
private fun HealthSection(title: String, right: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(HWeight)
        )
        Spacer(Modifier.width(7.dp))
        MeText(title, 13.sp, HTxt, androidx.compose.ui.text.font.FontWeight.Bold, Modifier.weight(1f))
        if (right.isNotEmpty()) MeText(right, 11.sp, HSub)
    }
}

@Composable
private fun HCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = modifier,
        cornerDp = 16.dp,
        surfaceColor = Color(0x99F8FCFF),
        content = content
    )
}

@Composable
private fun KpiCard(
    title: String,
    big: String,
    unit: String,
    sub: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    HCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(6.dp))
            MeText(title, 12.sp, HSub)
        }
        Row(
            modifier = Modifier.padding(top = 4.dp, bottom = 1.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            MeText(big, 25.sp, HTxt, androidx.compose.ui.text.font.FontWeight.Bold)
            if (unit.isNotEmpty()) {
                MeText(
                    " $unit",
                    12.sp,
                    HSub,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
        MeText(sub, 10.5.sp, HSub)
    }
}

@Composable
private fun ChartCard(
    title: String,
    series: List<DoubleArray>,
    lo: Double,
    hi: Double,
    color: Color,
    sub: String
) {
    HCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MeText(
                title,
                12.5.sp,
                HMid,
                androidx.compose.ui.text.font.FontWeight.Bold,
                Modifier.weight(1f)
            )
            MeText(sub, 10.5.sp, HSub)
        }
        AndroidView(
            factory = { ctx ->
                MiniChart(ctx).apply {
                    setColor(color.toArgb())
                    setAxis(true)
                }
            },
            update = { it.setData(series, lo, hi) },
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .padding(top = 8.dp)
        )
    }
}

@Composable
private fun SleepCard(h: Health) {
    HCard {
        Row(verticalAlignment = Alignment.Bottom) {
            MeText(
                HealthPage.sleepText(h.sleepTotal),
                25.sp,
                HTxt,
                androidx.compose.ui.text.font.FontWeight.Bold
            )
            MeText(
                if (h.sleepEff > 0) "  效率 ${h.sleepEff}%" else "  睡眠",
                11.sp,
                HSub,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        val segments = sleepSegments(h)
        val total = segments.sumOf { it.min }.coerceAtLeast(1)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 11.dp, bottom = 9.dp)
                .height(15.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0x11000000))
        ) {
            for (s in segments) {
                Box(
                    modifier = Modifier
                        .weight(s.min.coerceAtLeast(1).toFloat())
                        .height(15.dp)
                        .background(stageColor(s.state))
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            SleepLegend("深睡", h.deepMin, Color(0xFF3E5C99))
            SleepLegend("浅睡", h.lightMin, Color(0xFF7FA6D9))
            SleepLegend("REM", h.remMin, Color(0xFF9B7FCB))
            SleepLegend("清醒", h.awakeMin, HWeight)
        }

        val foot = buildString {
            if (h.sleepHr > 0) append("睡眠心率 ").append(h.sleepHr).append(" bpm")
            if (h.sleepHrv > 0) appendSep().append("HRV ").append(h.sleepHrv).append(" ms")
            if (h.sleepSpo2 > 0) appendSep().append("血氧 ").append(h.sleepSpo2).append("%")
            if (h.sleepBreath > 0) appendSep().append("呼吸 ").append(h.sleepBreath).append(" 次/分")
            if (h.sleepWakeCount > 0) appendSep().append("醒来 ").append(h.sleepWakeCount).append(" 次")
        }
        if (foot.isNotEmpty()) {
            MeText(foot, 11.sp, HSub, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

private fun StringBuilder.appendSep(): StringBuilder {
    if (isNotEmpty()) append("  ·  ")
    return this
}

private data class SleepSegment(val state: Int, val min: Int)

private fun sleepSegments(h: Health): List<SleepSegment> {
    if (h.stages.isEmpty()) {
        return listOf(
            SleepSegment(2, maxOf(1, h.deepMin)),
            SleepSegment(3, maxOf(1, h.lightMin)),
            SleepSegment(4, maxOf(1, h.remMin)),
            SleepSegment(5, maxOf(1, h.awakeMin))
        )
    }
    val out = ArrayList<SleepSegment>()
    var state = h.stages[0][0]
    var min = 0
    for (s in h.stages) {
        if (s[0] == state) {
            min += s[1]
        } else {
            out.add(SleepSegment(state, min))
            state = s[0]
            min = s[1]
        }
    }
    out.add(SleepSegment(state, min))
    return out
}

@Composable
private fun SleepLegend(name: String, minutes: Int, color: Color) {
    Row(
        modifier = Modifier.padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(4.dp))
        MeText("$name ${HealthPage.minutes(minutes)}", 10.5.sp, HMid)
    }
}

@Composable
private fun HrvCard(h: Health) {
    val series = h.hrvTrend.sortedBy { it[0] }.takeLast(14)
    var sum = 0.0
    var mn = Double.MAX_VALUE
    var mx = -Double.MAX_VALUE
    for (p in series) {
        sum += p[1]
        mn = minOf(mn, p[1])
        mx = maxOf(mx, p[1])
    }
    val base = Math.round(sum / series.size).toInt()
    val last = Math.round(series.last()[1]).toInt()
    val diff = last - base
    val tail = when {
        kotlin.math.abs(diff) < 3 -> "与基线持平"
        diff > 0 -> "比基线高 $diff ms"
        else -> "比基线低 ${-diff} ms"
    }

    HCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(HSleep)
            )
            Spacer(Modifier.width(6.dp))
            MeText(
                "睡眠 HRV",
                12.5.sp,
                HMid,
                androidx.compose.ui.text.font.FontWeight.Bold,
                Modifier.weight(1f)
            )
            MeText("基线 $base ms", 10.5.sp, HSub)
        }
        Row(
            modifier = Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            MeText(last.toString(), 25.sp, HTxt, androidx.compose.ui.text.font.FontWeight.Bold)
            MeText(" ms", 12.sp, HSub, modifier = Modifier.padding(bottom = 4.dp))
            MeText("  昨夜 · $tail", 11.sp, HSub, modifier = Modifier.padding(bottom = 5.dp))
        }
        AndroidView(
            factory = { ctx ->
                MiniChart(ctx).apply {
                    setColor(HSleep.toArgb())
                    setAxis(true)
                }
            },
            update = { it.setData(series, mn - 3, mx + 3) },
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .padding(top = 6.dp)
        )
        MeText(
            "近 ${series.size} 晚 · 最低 ${mn.toInt()} · 最高 ${mx.toInt()} ms",
            10.5.sp,
            HSub,
            modifier = Modifier.padding(top = 7.dp)
        )
    }
}

@Composable
private fun PlainCard(text: String) {
    HCard {
        MeText(text, 12.5.sp, HSub)
    }
}

private fun spanText(series: List<DoubleArray>): String {
    if (series.size < 2) return "今日"
    val minutes = Math.max(1, ((series.last()[0] - series.first()[0]) / 60).toInt())
    return if (minutes >= 60) "近 ${minutes / 60} 小时 ${minutes % 60} 分" else "近 $minutes 分钟"
}

private fun stageColor(state: Int): Color {
    return when (state) {
        2 -> Color(0xFF3E5C99)
        3 -> Color(0xFF7FA6D9)
        4 -> Color(0xFF9B7FCB)
        5 -> HWeight
        else -> Color(0xFFC8CFDA)
    }
}

private fun Color.toArgb(): Int {
    return android.graphics.Color.argb(
        (alpha * 255).toInt(),
        (red * 255).toInt(),
        (green * 255).toInt(),
        (blue * 255).toInt()
    )
}
