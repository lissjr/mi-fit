package com.hanxing.mifit

import android.content.Context
import android.view.ViewGroup
import androidx.compose.animation.core.Spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

data class SportMetric(
    val title: String,
    val value: String,
    val unit: String = "",
    val sub: String = ""
)

data class SportPrediction(
    val name: String,
    val value: String
)

data class SportStatsState(
    val count: Int,
    val totalKm: String,
    val totalHours: String,
    val monthText: String,
    val types: List<String>
)

data class SportAbilityState(
    val source: String,
    val metrics: List<SportMetric>,
    val chartTitle: String?,
    val todayText: String?,
    val bars: List<DoubleArray>?,
    val predictions: List<SportPrediction>?
)

object SportCompose {
    @JvmStatic
    fun statsView(context: Context, state: SportStatsState): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { StatsCard(state, Modifier.enterMotion(2)) }
        }
    }

    @JvmStatic
    fun abilityView(context: Context, state: SportAbilityState): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { AbilityCard(state, Modifier.enterMotion(4)) }
        }
    }

    @JvmStatic
    fun zonesView(context: Context, summary: String, actions: ZoneActions): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { ZoneCard(summary, actions, Modifier.enterMotion(3)) }
        }
    }

    @JvmStatic
    fun allButtonView(context: Context, text: String, onClick: Runnable): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent {
                SportCard(
                    modifier = Modifier.clickable { onClick.run() }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        MeText(
                            text,
                            15.sp,
                            Color(0xFF1D2129),
                            FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    @JvmStatic
    fun overviewHeaderView(context: Context, state: OverviewHeaderState): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { OverviewHeader(state) }
        }
    }

    @JvmStatic
    fun sectionLabelView(context: Context, text: String): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { SectionLabel(text) }
        }
    }

    @JvmStatic
    fun emptyView(context: Context, text: String): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { EmptyHint(text) }
        }
    }

    @JvmStatic
    fun listHeaderView(
        context: Context,
        state: ListHeaderState,
        actions: ListHeaderActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { ListHeader(state, actions) }
        }
    }

    @JvmStatic
    fun recordView(
        context: Context,
        run: Run,
        selected: Boolean,
        selectable: Boolean,
        index: Int,
        actions: RecordCardActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent {
                RecordCard(run, selected, selectable, index, actions)
            }
        }
    }

    @JvmStatic
    fun recentView(
        context: Context,
        state: RecentState,
        actions: RecentActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { RecentCard(state, actions, Modifier.enterMotion(1)) }
        }
    }
}

interface RecordCardActions {
    fun open()
    fun toggle(selected: Boolean)
}

data class FilterTab(
    val key: String,
    val label: String,
    val count: Int
)

class ListHeaderState(
    title: String,
    selectedKey: String,
    tabs: List<FilterTab>
) {
    var title by mutableStateOf(title)
    var selectedKey by mutableStateOf(selectedKey)
    var tabs by mutableStateOf(tabs)
}

interface ListHeaderActions {
    fun back()
    fun select(key: String)
}

class OverviewHeaderState(title: String, subtitle: String) {
    var title by mutableStateOf(title)
    var subtitle by mutableStateOf(subtitle)

    fun setText(value: String?) {
        subtitle = value.orEmpty()
    }
}

private val STxt = Color(0xFF1D2129)
private val SSub = Color(0xFF86909C)
private val SMid = Color(0xFF4E5969)
private val SAccent = Color(0xFFF07A2F)
private val SBlue = Color(0xFF2B6BE0)

@Composable
private fun SportCard(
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
private fun CardTitle(title: String, right: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(SAccent)
        )
        Spacer(Modifier.width(7.dp))
        MeText(
            title,
            13.5.sp,
            STxt,
            FontWeight.Bold,
            Modifier.weight(1f)
        )
        if (!right.isNullOrEmpty()) MeText(right, 10.5.sp, SSub)
    }
}

@Composable
private fun OverviewHeader(state: OverviewHeaderState) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp)
        ) {
            MeText(state.title, 20.sp, STxt, FontWeight.Bold)
            if (state.subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                MeText(state.subtitle, 11.5.sp, SSub, maxLines = 2)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    MeText(
        text,
        12.sp,
        SSub,
        modifier = Modifier.padding(start = 5.dp, top = 2.dp, end = 5.dp, bottom = 2.dp)
    )
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 52.dp),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 13.sp, SSub)
    }
}

@Composable
private fun ListHeader(state: ListHeaderState, actions: ListHeaderActions) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { actions.back() },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(width = 9.dp, height = 15.dp)) {
                    val p = Path()
                    p.moveTo(size.width, size.height * 0.05f)
                    p.lineTo(0f, size.height / 2f)
                    p.lineTo(size.width, size.height * 0.95f)
                    drawPath(
                        p,
                        color = SAccent,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            MeText(
                state.title,
                20.sp,
                STxt,
                FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            state.tabs.forEach { tab ->
                val selected = tab.key == state.selectedKey
                val bg by animateColorAsState(
                    targetValue = if (selected) Color(0xFFFFF2E8) else Color(0xF8FFFFFF),
                    animationSpec = tween(220),
                    label = "tabBg"
                )
                val bd by animateColorAsState(
                    targetValue = if (selected) Color(0xFFFF9A4D) else Color(0xFFE3E8F0),
                    animationSpec = tween(220),
                    label = "tabBd"
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) SAccent else SMid,
                    animationSpec = tween(220),
                    label = "tabFg"
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(bg)
                        .border(
                            width = 1.dp,
                            color = bd,
                            shape = RoundedCornerShape(999.dp)
                        )
                        .clickable { actions.select(tab.key) }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    MeText(
                        "${tab.label} ${tab.count}",
                        12.5.sp,
                        fg,
                        if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricColumn(metric: SportMetric, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        MeText(metric.title, 11.sp, SSub, maxLines = 1)
        Row(
            modifier = Modifier.padding(top = 2.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            val size = if (metric.unit == "km" && metric.value.length >= 6) 20.sp else 24.sp
            MeText(metric.value, size, STxt, FontWeight.Bold, maxLines = 1)
            if (metric.unit.isNotEmpty()) {
                MeText(
                    " ${metric.unit}",
                    13.sp,
                    SSub,
                    modifier = Modifier.padding(bottom = 3.dp),
                    maxLines = 1
                )
            }
        }
        if (metric.sub.isNotEmpty()) {
            MeText(metric.sub, 10.5.sp, SSub, maxLines = 1)
        }
    }
}

@Composable
private fun StatsCard(state: SportStatsState, modifier: Modifier = Modifier) {
    SportCard(modifier = modifier) {
        CardTitle("运动统计")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
        ) {
            MetricColumn(
                SportMetric("场次", state.count.toString(), sub = "全部"),
                Modifier.weight(1f)
            )
            MetricColumn(
                SportMetric("总距离", state.totalKm, "km", if (state.count > 0) "合计" else "无记录"),
                Modifier.weight(1f)
            )
            MetricColumn(
                SportMetric("总时长", state.totalHours, "小时", if (state.count > 0) "合计" else "无记录"),
                Modifier.weight(1f)
            )
        }
        MeText(
            state.monthText,
            12.sp,
            SMid,
            modifier = Modifier.padding(top = 9.dp, bottom = 2.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.types.forEach { label ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x121D2129))
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    MeText(label, 11.5.sp, SMid)
                }
            }
        }
    }
}

@Composable
private fun ZoneCard(summary: String, actions: ZoneActions, modifier: Modifier = Modifier) {
    SportCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { actions.open() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                MeText("区间设置", 14.5.sp, STxt, FontWeight.Bold)
                MeText(
                    summary,
                    11.5.sp,
                    SSub,
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x141D2129))
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MeText("设置", 12.sp, SMid, FontWeight.Medium)
                    MeText(" ›", 12.sp, SSub)
                }
            }
        }
    }
}

interface ZoneActions {
    fun open()
}

@Composable
private fun AbilityCard(state: SportAbilityState, modifier: Modifier = Modifier) {
    SportCard(modifier = modifier) {
        CardTitle("训练状态", state.source)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 2.dp)
        ) {
            state.metrics.forEachIndexed { index, metric ->
                MetricColumn(metric, Modifier.weight(1f))
                if (index < state.metrics.size - 1) Spacer(Modifier.width(8.dp))
            }
        }

        val bars = state.bars
        if (!bars.isNullOrEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MeText(
                    state.chartTitle ?: "每日训练负荷",
                    11.5.sp,
                    SSub,
                    modifier = Modifier.weight(1f)
                )
                if (!state.todayText.isNullOrEmpty()) {
                    MeText(state.todayText, 11.5.sp, SSub)
                }
            }
            AndroidView(
                factory = { ctx ->
                    MiniChart(ctx).apply {
                        setBar(true)
                        setAxis(true)
                        setColor(SBlue.toArgb())
                    }
                },
                update = { chart ->
                    var hi = 1.0
                    for (p in bars) hi = maxOf(hi, p[1])
                    chart.setData(bars, 0.0, hi * 1.15)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(66.dp)
                    .padding(top = 6.dp)
            )
        }

        val predictions = state.predictions
        if (!predictions.isNullOrEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                predictions.forEach { item ->
                    Column(modifier = Modifier.weight(1f)) {
                        MeText(item.name, 11.sp, SSub)
                        MeText(
                            item.value,
                            14.sp,
                            SMid,
                            FontWeight.Bold,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordCard(
    r: Run,
    selected: Boolean,
    selectable: Boolean,
    index: Int,
    actions: RecordCardActions
) {
    var checked by remember(r.start) { mutableStateOf(selected) }
    val title = remember(r.start) { recordTitle(r) }
    val subtitle = remember(r.start) { recordSubtitle(r) }
    val ia = remember { MutableInteractionSource() }
    val press = pressScale(ia)
    val checkScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow * 5f),
        label = "check"
    )
    val ringColor by animateColorAsState(
        targetValue = if (checked) Color(0xFFFF7A2F) else Color(0x00FF7A2F),
        animationSpec = tween(160),
        label = "ring"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = press
                scaleY = press
            }
            .enterMotion(index)
    ) {
        SportCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = ia,
                    indication = null
                ) { actions.open() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = if (selectable) 26.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SportTypeIcon(r)
                Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                    MeText(
                        title,
                        15.sp,
                        STxt,
                        FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    MeText(
                        subtitle,
                        12.sp,
                        SSub,
                        modifier = Modifier.padding(top = 3.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (checked) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(1.5.dp, ringColor, RoundedCornerShape(16.dp))
            )
        }

        if (selectable) {
            val fill by animateColorAsState(
                targetValue = if (checked) Color(0xFFF07A2F) else Color(0xF2FFFFFF),
                animationSpec = tween(160),
                label = "fill"
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 9.dp, end = 9.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .then(
                        if (checked) Modifier
                        else Modifier.border(1.dp, Color(0xFFC4CCD8), CircleShape)
                    )
                    .clickable {
                        checked = !checked
                        actions.toggle(checked)
                    },
                contentAlignment = Alignment.Center
            ) {
                if (checkScale > 0.01f) {
                    Box(
                        modifier = Modifier.graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                            alpha = checkScale.coerceAtMost(1f)
                        }
                    ) {
                        MeText("✓", 13.sp, Color.White, FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** 小米运动健康那套：左圆形项目图标 + “项目 距离” + 时长/卡路里/日期 */
internal fun recordTitle(r: Run): String {
    // 力量训练等无距离项目不显示「0.00公里」，与小米运动健康一致
    if (r.dist < 5) return r.label()
    val d = String.format(java.util.Locale.US, "%.2f", r.dist / 1000.0)
    return r.label() + " " + d + "公里"
}

internal fun recordSubtitle(r: Run): String {
    val sb = StringBuilder()
    sb.append(cnDuration(r.timer))
    if (r.cal > 0) sb.append(" · ").append(r.cal).append("千卡")
    sb.append(" · ").append(monthDay(r.start))
    return sb.toString()
}

/** 小米口径：2时0分46秒 / 46分12秒 / 12秒 */
private fun cnDuration(timer: Int): String {
    val s = Math.max(0, timer).toLong()
    val h = s / 3600
    val m = (s % 3600) / 60
    val ss = s % 60
    val sb = StringBuilder()
    if (h > 0) sb.append(h.toString()).append("时")
    if (h > 0 || m > 0) sb.append(m.toString()).append("分")
    sb.append(ss.toString()).append("秒")
    return sb.toString()
}

private fun monthDay(sec: Long): String {
    val c = java.util.Calendar.getInstance()
    c.timeInMillis = sec * 1000L
    return (c.get(java.util.Calendar.MONTH) + 1).toString() + "月" +
            c.get(java.util.Calendar.DAY_OF_MONTH) + "日"
}

internal fun runTint(r: Run): Color = when {
    r.isRun() -> Color(0xFFF0A02C)
    r.isRide() -> Color(0xFF3E7BD6)
    r.isWalk() -> Color(0xFF2FA36B)
    else -> Color(0xFF7C6BE2)
}

private fun runGlyph(r: Run): String = when {
    r.isRun() -> "跑"
    r.isRide() -> "骑"
    r.isWalk() -> "走"
    else -> "健"
}

/** 按运动细分类型挑小米运动健康那一套图标（同一形状语言，橙色圆底白剪影） */
internal fun sportIconRes(r: Run): Int {
    val raw = r.key ?: r.category ?: ""
    val k = raw.lowercase()
    return when {
        k.isEmpty() -> R.drawable.sport_ic_free
        k.contains("playground") || k.contains("track_and_field") -> R.drawable.sport_ic_run_track
        k.contains("treadmill") || k.contains("indoor_running") -> R.drawable.sport_ic_run_indoor
        k.contains("trail") || k.contains("cross_country") -> R.drawable.sport_ic_run_trail
        k.contains("running") -> R.drawable.sport_ic_run_outdoor
        k.contains("spinning") || k.contains("indoor_riding") -> R.drawable.sport_ic_ride_indoor
        k.contains("riding") || k.contains("cycling") -> R.drawable.sport_ic_ride_outdoor
        k.contains("indoor_walking") -> R.drawable.sport_ic_walk_indoor
        k.contains("walking") -> R.drawable.sport_ic_walk_outdoor
        k.contains("hiking") || k.contains("mountaineering") || k.contains("climbing") -> R.drawable.sport_ic_climb
        k.contains("swimming") || k.contains("diving") -> R.drawable.sport_ic_swim
        k.contains("rowing") -> R.drawable.sport_ic_rowing
        k.contains("elliptical") -> R.drawable.sport_ic_elliptical
        k.contains("rope_skipping") -> R.drawable.sport_ic_rope
        k.contains("yoga") || k.contains("stretching") -> R.drawable.sport_ic_yoga
        k.contains("dance") -> R.drawable.sport_ic_dance
        k.contains("basketball") -> R.drawable.sport_ic_basketball
        k.contains("football") -> R.drawable.sport_ic_football
        k.contains("badminton") || k.contains("pingpong") || k.contains("tennis") -> R.drawable.sport_ic_badminton
        k.contains("high_interval") || k.contains("hiit") -> R.drawable.sport_ic_hiit
        k.contains("barbell") -> R.drawable.sport_ic_barbell
        k.contains("dumbbell") -> R.drawable.sport_ic_dumbbell
        k.contains("strength") || k.contains("physical") || k.contains("core_training") -> R.drawable.sport_ic_strength
        k.contains("indoor_fitness") -> R.drawable.sport_ic_indoor_fitness
        k.contains("free_training") || k.contains("free_activity") -> R.drawable.sport_ic_free
        else -> R.drawable.sport_ic_free
    }
}

@Composable
private fun SportTypeIcon(r: Run) {
    Image(
        painter = painterResource(sportIconRes(r)),
        contentDescription = null,
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
    )
}

/** 运动页“运动记录”卡：标题 + 全部 + 最新一条（对齐小米运动健康的位置） */
@Composable
private fun RecentCard(state: RecentState, actions: RecentActions, modifier: Modifier = Modifier) {
    SportCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { actions.openAll() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            MeText("运动记录", 15.5.sp, STxt, FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            MeText("全部 " + state.total, 12.5.sp, SSub)
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center
            ) {
                MeText("›", 18.sp, Color(0xFFB4BCC8), FontWeight.Medium)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp)
                .height(1.dp)
                .background(Color(0x141D2129))
        )

        val latest = state.latest
        if (latest == null) {
            MeText("还没有读到运动记录", 12.5.sp, SSub, modifier = Modifier.padding(vertical = 12.dp))
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { actions.openLatest() }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SportTypeIcon(latest)
                Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                    MeText(
                        recordTitle(latest),
                        15.sp,
                        STxt,
                        FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    MeText(
                        recordSubtitle(latest),
                        12.sp,
                        SSub,
                        modifier = Modifier.padding(top = 3.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

class RecentState {
    var latest: Run? = null
    var total: Int = 0
}

interface RecentActions {
    fun openAll()
    fun openLatest()
}

private fun Color.toArgb(): Int {
    return android.graphics.Color.argb(
        (alpha * 255).toInt(),
        (red * 255).toInt(),
        (green * 255).toInt(),
        (blue * 255).toInt()
    )
}
