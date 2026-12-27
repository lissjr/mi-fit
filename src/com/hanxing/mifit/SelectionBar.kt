package com.hanxing.mifit

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.ComposeView
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

private val BarAccent = Color(0xFFF07A2F)

class SelectionBarState {
    var allSelected by mutableStateOf(false)
}

interface SelectionBarActions {
    fun onSelectAll()
    fun onUpload()
    fun onExport()
}

object SelectionBarCompose {
    @JvmStatic
    fun createView(
        activity: Activity,
        state: SelectionBarState,
        actions: SelectionBarActions
    ): ComposeView {
        return ComposeView(activity).apply {
            setContent { SelectionBar(state, actions) }
            ComposeOwners.bind(this, activity)
        }
    }
}

private enum class SelectionGlyph { SELECT, UPLOAD, EXPORT }

@Composable
private fun SelectionBar(state: SelectionBarState, actions: SelectionBarActions) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = Modifier,
        cornerDp = 28.dp,
        surfaceColor = Color(0xCCF7FBFF),
        contentPadding = 6.dp,
        fillWidth = false
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            BarItem(
                label = "全选",
                glyph = SelectionGlyph.SELECT,
                active = state.allSelected,
                onClick = actions::onSelectAll
            )
            BarItem(
                label = "上传",
                glyph = SelectionGlyph.UPLOAD,
                active = false,
                onClick = actions::onUpload
            )
            BarItem(
                label = "下载",
                glyph = SelectionGlyph.EXPORT,
                active = false,
                onClick = actions::onExport
            )
        }
    }
}

@Composable
private fun BarItem(
    label: String,
    glyph: SelectionGlyph,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(54.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(top = 5.dp, bottom = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .then(
                    if (active) {
                        Modifier.background(BarAccent)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            SelectionIcon(glyph = glyph, active = active)
        }
        MeText(
            text = label,
            fontSize = 10.5.sp,
            color = if (active) BarAccent else Color(0xFF8A94A6),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 1.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun SelectionIcon(glyph: SelectionGlyph, active: Boolean) {
    val ink = if (active) Color.White else Color(0xFF39424F)
    val accent = if (active) Color.White else BarAccent
    Canvas(Modifier.size(23.dp)) {
        val u = 1.dp.toPx()
        val strokeWidth = 1.7.dp.toPx()
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        when (glyph) {
            SelectionGlyph.SELECT -> {
                drawRoundRect(
                    color = ink,
                    topLeft = Offset(5f * u, 5f * u),
                    size = Size(14f * u, 14f * u),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.5f * u, 2.5f * u),
                    style = stroke
                )
                val check = Path().apply {
                    moveTo(7.4f * u, 12.1f * u)
                    lineTo(10.1f * u, 14.6f * u)
                    lineTo(16.6f * u, 8.7f * u)
                }
                drawPath(check, accent, style = Stroke(width = strokeWidth * 1.15f, cap = StrokeCap.Round))
            }

            SelectionGlyph.UPLOAD -> {
                drawLine(ink, Offset(12f * u, 15f * u), Offset(12f * u, 6f * u), strokeWidth, StrokeCap.Round)
                drawLine(ink, Offset(7.6f * u, 10.4f * u), Offset(12f * u, 6f * u), strokeWidth, StrokeCap.Round)
                drawLine(ink, Offset(16.4f * u, 10.4f * u), Offset(12f * u, 6f * u), strokeWidth, StrokeCap.Round)
                drawLine(ink, Offset(7.2f * u, 19f * u), Offset(16.8f * u, 19f * u), strokeWidth, StrokeCap.Round)
            }

            SelectionGlyph.EXPORT -> {
                drawLine(ink, Offset(12f * u, 6f * u), Offset(12f * u, 15f * u), strokeWidth, StrokeCap.Round)
                drawLine(ink, Offset(7.6f * u, 10.6f * u), Offset(12f * u, 15f * u), strokeWidth, StrokeCap.Round)
                drawLine(ink, Offset(16.4f * u, 10.6f * u), Offset(12f * u, 15f * u), strokeWidth, StrokeCap.Round)
                drawLine(ink, Offset(7.2f * u, 19f * u), Offset(16.8f * u, 19f * u), strokeWidth, StrokeCap.Round)
            }
        }
    }
}
