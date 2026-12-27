package com.hanxing.mifit

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

data class DetailMetric(
    val title: String,
    val value: String,
    val unit: String = "",
    /** 同一组紧挨着排，组与组之间留白，避免把步频、爬升这类指标拆散。 */
    val group: Int = 0
)

class DetailBarState(
    garminText: String,
    exportText: String
) {
    var garminText by mutableStateOf(garminText)
    var exportText by mutableStateOf(exportText)
    var garminEnabled by mutableStateOf(true)
    var exportEnabled by mutableStateOf(true)
}

interface DetailCloseAction {
    fun close()
}

interface DetailBarActions {
    fun garmin()
    fun export()
}

class GarminLoginState {
    var title by mutableStateOf("登录佳明中国")
    var description by mutableStateOf("填佳明中国的账号密码，登录后即可直接上传这一场。")
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf("")
    var showRemember by mutableStateOf(false)
    var remember by mutableStateOf(true)
}

interface GarminLoginActions {
    fun cancel()
    fun login()
}

class TrackStatusState @JvmOverloads constructor(text: String, visible: Boolean = true) {
    var text by mutableStateOf(text)
    var visible by mutableStateOf(visible)
}

interface MapControlActions {
    fun zoomIn()
    fun zoomOut()
    fun reset()
}

object DetailCompose {
    @JvmStatic
    fun metricGrid(context: Context, metrics: List<DetailMetric>): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { MetricGrid(metrics) }
        }
    }

    @JvmStatic
    fun headerView(
        context: Context,
        title: String,
        subtitle: String,
        actions: DetailCloseAction
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { DetailHeader(title, subtitle, actions) }
        }
    }

    @JvmStatic
    fun bottomBarView(
        context: Context,
        state: DetailBarState,
        actions: DetailBarActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { DetailBottomBar(state, actions) }
        }
    }

    @JvmStatic
    fun sectionView(context: Context, title: String, unit: String): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { DetailSectionTitle(title, unit) }
        }
    }

    @JvmStatic
    fun trackStatusView(context: Context, state: TrackStatusState): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { TrackStatusText(state) }
        }
    }

    @JvmStatic
    fun hintView(context: Context, text: String): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { DetailHintText(text) }
        }
    }

    @JvmStatic
    fun noteView(context: Context, text: String): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { DetailNoteText(text) }
        }
    }

    @JvmStatic
    fun chartCardView(
        context: Context,
        title: String,
        unit: String,
        chartView: android.view.View
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { ChartCard(title, unit, chartView) }
        }
    }

    @JvmStatic
    fun mapCardView(
        context: Context,
        mapView: android.view.View,
        actions: MapControlActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { MapCard(mapView, actions) }
        }
    }

    @JvmStatic
    fun mapControlsView(context: Context, actions: MapControlActions): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setContent { MapControls(actions) }
        }
    }

    @JvmStatic
    fun garminLoginView(
        context: Context,
        state: GarminLoginState,
        actions: GarminLoginActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent { GarminLoginDialog(state, actions) }
        }
    }
}

private val DTxt = Color(0xFF1D2129)
private val DSub = Color(0xFF86909C)
private val DMid = Color(0xFF4E5969)
private val DAccent = Color(0xFFF07A2F)

@Composable
private fun DetailSectionTitle(title: String, unit: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(DAccent)
        )
        Spacer(Modifier.width(8.dp))
        MeText(title, 15.sp, DTxt, FontWeight.Bold, modifier = Modifier.weight(1f))
        if (unit.isNotEmpty()) MeText(unit, 11.5.sp, DSub)
    }
}

@Composable
private fun TrackStatusText(state: TrackStatusState) {
    if (state.visible) {
        MeText(state.text, 12.5.sp, DSub)
    }
}

@Composable
private fun DetailHintText(text: String) {
    MeText(text, 12.sp, DSub)
}

@Composable
private fun DetailNoteText(text: String) {
    MeText(
        text,
        11.5.sp,
        Color(0xFFA8AFBB),
        modifier = Modifier.padding(top = 16.dp)
    )
}

@Composable
private fun ChartCard(title: String, unit: String, chartView: android.view.View) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = Modifier.enterMotion(1),
        cornerDp = 16.dp,
        surfaceColor = Color(0x99F8FCFF),
        contentPadding = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp, end = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MeText(
                title,
                12.5.sp,
                DMid,
                FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (unit.isNotEmpty()) MeText(unit, 10.5.sp, DSub)
        }
        AndroidView(
            factory = { chartView },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun MapCard(mapView: android.view.View, actions: MapControlActions) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = Modifier.fillMaxWidth().enterMotion(0),
        cornerDp = 18.dp,
        surfaceColor = Color(0x99F8FCFF),
        contentPadding = 8.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(14.dp))
        ) {
            AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                MapControlButton("+", actions::zoomIn)
                MapControlButton("–", actions::zoomOut)
                MapControlButton("⦿", actions::reset)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, start = 2.dp, end = 2.dp)
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF6B3FD4), Color(0xFF2B6BE0), Color(0xFF149FC7),
                            Color(0xFF2AA45C), Color(0xFFC9B62A), Color(0xFFDE7526),
                            Color(0xFFC22A22)
                        )
                    )
                )
        )
    }
}

@Composable
private fun MapControls(actions: MapControlActions) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MapControlButton("+", actions::zoomIn)
        MapControlButton("–", actions::zoomOut)
        MapControlButton("⦿", actions::reset)
    }
}

@Composable
private fun MapControlButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xD9F8FCFF))
            .border(1.dp, Color(0xAAFFFFFF), RoundedCornerShape(14.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 17.sp, DTxt, FontWeight.Bold)
    }
}

@Composable
private fun MetricGrid(metrics: List<DetailMetric>) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = Modifier.fillMaxWidth().enterMotion(0),
        cornerDp = 18.dp,
        surfaceColor = Color(0x99F8FCFF),
        contentPadding = 14.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val blocks = LinkedHashMap<Int, MutableList<DetailMetric>>()
            metrics.forEach { m ->
                blocks.getOrPut(m.group) { mutableListOf() }.add(m)
            }
            var first = true
            blocks.values.forEach { block ->
                if (!first) Spacer(Modifier.height(18.dp))
                first = false
                block.chunked(3).forEachIndexed { index, rowItems ->
                    if (index > 0) Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        rowItems.forEachIndexed { i, metric ->
                            // 三列均匀铺满：左列贴左、中列居中、右列贴右
                            val a = when (i) {
                                0 -> Alignment.Start
                                1 -> Alignment.CenterHorizontally
                                else -> Alignment.End
                            }
                            MetricCell(metric, Modifier.weight(1f), a)
                        }
                        repeat(3 - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCell(metric: DetailMetric, modifier: Modifier = Modifier, align: Alignment.Horizontal = Alignment.Start) {
    Column(modifier = modifier, horizontalAlignment = align) {
        MeText(metric.title, 12.sp, DSub, maxLines = 1)
        Row(
            modifier = Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            MeText(
                metric.value,
                21.sp,
                DTxt,
                FontWeight.Bold,
                maxLines = 1
            )
            if (metric.unit.isNotEmpty()) {
                MeText(
                    " ${metric.unit}",
                    12.sp,
                    DSub,
                    modifier = Modifier.padding(bottom = 3.dp),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun DetailHeader(title: String, subtitle: String, actions: DetailCloseAction) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f)) {
            MeText(title, 20.sp, DTxt, FontWeight.Bold, maxLines = 1)
            MeText(
                subtitle,
                12.sp,
                DSub,
                modifier = Modifier.padding(top = 4.dp),
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .padding(start = 10.dp, top = 2.dp)
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0x99F8FCFF))
                .border(1.dp, Color(0x77FFFFFF), CircleShape)
                .clickable { actions.close() },
            contentAlignment = Alignment.Center
        ) {
            MeText("✕", 14.sp, DMid)
        }
    }
}

@Composable
private fun DetailBottomBar(state: DetailBarState, actions: DetailBarActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .height(46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xF2F8FCFF))
                .border(1.dp, Color(0x88FFFFFF), RoundedCornerShape(16.dp))
                .clickable(enabled = state.garminEnabled) { actions.garmin() }
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            MeText(
                state.garminText,
                14.sp,
                DTxt,
                FontWeight.SemiBold,
                modifier = Modifier.alpha(if (state.garminEnabled) 1f else 0.55f)
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(DAccent)
                .clickable(enabled = state.exportEnabled) { actions.export() },
            contentAlignment = Alignment.Center
        ) {
            MeText(
                state.exportText,
                15.sp,
                Color.White,
                FontWeight.Bold,
                modifier = Modifier.alpha(if (state.exportEnabled) 1f else 0.55f)
            )
        }
    }
}

@Composable
private fun GarminLoginDialog(state: GarminLoginState, actions: GarminLoginActions) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                enabled = !state.busy,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { actions.cancel() }
            .padding(28.dp),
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
            cornerDp = 22.dp,
            surfaceColor = Color(0xFFF7FBFF),
            contentPadding = 20.dp
        ) {
            MeText(state.title, 18.sp, DTxt, FontWeight.Bold)
            MeText(
                state.description,
                12.sp,
                DSub,
                modifier = Modifier.padding(top = 7.dp)
            )
            LoginField(
                value = state.username,
                hint = "佳明账号（邮箱）",
                keyboardType = KeyboardType.Email,
                password = false,
                onValueChange = {
                    state.username = it
                    if (state.error.isNotEmpty()) state.error = ""
                }
            )
            Spacer(Modifier.height(9.dp))
            LoginField(
                value = state.password,
                hint = "密码",
                keyboardType = KeyboardType.Password,
                password = true,
                onValueChange = {
                    state.password = it
                    if (state.error.isNotEmpty()) state.error = ""
                }
            )
            if (state.showRemember) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clickable { state.remember = !state.remember },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MeText(
                        "记住账号（过期自动重新登录）",
                        12.5.sp,
                        DMid,
                        modifier = Modifier.weight(1f)
                    )
                    MeText(
                        if (state.remember) "开" else "关",
                        12.5.sp,
                        if (state.remember) DAccent else DSub,
                        FontWeight.Bold
                    )
                }
            }
            if (state.error.isNotEmpty()) {
                MeText(
                    state.error,
                    11.5.sp,
                    Color(0xFFD84B3D),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color(0xFFF2F5F9))
                        .clickable(enabled = !state.busy) { actions.cancel() },
                    contentAlignment = Alignment.Center
                ) {
                    MeText("取消", 14.sp, DMid, FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .weight(1.35f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(DAccent)
                        .clickable(enabled = !state.busy) { actions.login() }
                        .alpha(if (state.busy) 0.65f else 1f),
                    contentAlignment = Alignment.Center
                ) {
                    MeText(
                        if (state.busy) "登录中…" else "登录",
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
internal fun LoginField(
    value: String,
    hint: String,
    keyboardType: KeyboardType,
    password: Boolean,
    topGap: androidx.compose.ui.unit.Dp = 13.dp,
    onValueChange: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topGap)
            .clip(RoundedCornerShape(13.dp))
            .background(Color(0x5CFFFFFF))
            .border(0.7.dp, Color(0x40FFFFFF), RoundedCornerShape(13.dp))
            .padding(horizontal = 13.dp, vertical = 12.dp)
    ) {
        if (value.isEmpty()) {
            MeText(hint, 13.5.sp, DSub)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                color = DTxt,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            ),
            cursorBrush = SolidColor(DAccent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
