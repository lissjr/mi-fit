package com.hanxing.mifit

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

/**
 * 卡片入场：淡入 + 轻微上浮。
 * 只让首屏前 [limit] 项错峰播放，长列表其余项直接显示，避免几十个动画同时起跑拖慢帧率。
 */
internal fun Modifier.enterMotion(index: Int = 0, limit: Int = 10): Modifier =
    if (index >= limit) this else composed {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(index * 26L)
            shown = true
        }
        val p by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            label = "enter"
        )
        graphicsLayer {
            alpha = p
            translationY = (1f - p) * 28f
        }
    }

/** 按压回弹：0.97 → 1 的弹簧缩放，给按下一点手感 */
@Composable
internal fun pressScale(interaction: MutableInteractionSource, floor: Float = 0.972f): Float {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed) floor else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow * 4f),
        label = "press"
    )
    return s
}
