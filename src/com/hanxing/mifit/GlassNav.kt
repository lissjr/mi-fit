package com.hanxing.mifit

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight

/** Java 页面与 Compose 液态底栏之间的可变状态。 */
class ComposeNavState {
    var selected: String by mutableStateOf("sport")
    var visible: Boolean by mutableStateOf(true)
    var selectListener: NavSelectListener? = null
}

fun interface NavSelectListener {
    fun onSelect(key: String)
}

object GlassNav {
    @JvmStatic
    fun install(activity: ComponentActivity, host: View, state: ComposeNavState) {
        activity.setContent {
            GlassRoot(host = host, state = state)
        }
    }
}

@Composable
private fun GlassRoot(host: View, state: ComposeNavState) {
    val backdrop = rememberLayerBackdrop()

    Box(modifier = Modifier.fillMaxSize()) {
        // 现有 Java 整棵视图树作为液态材质的采样源。
        AndroidView(
            factory = { host },
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
        )

        AnimatedVisibility(
            visible = state.visible,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            enter = slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ) + fadeIn(),
            exit = slideOutVertically(
                targetOffsetY = { it / 2 },
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ) + fadeOut()
        ) {
            GlassNavBar(backdrop = backdrop, state = state)
        }
    }
}

@Composable
private fun GlassNavBar(backdrop: Backdrop, state: ComposeNavState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, bottom = 18.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .height(64.dp)
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { RoundedCornerShape(32.dp) },
                    effects = {
                        blur(8.dp.toPx())
                        lens(24.dp.toPx(), 24.dp.toPx())
                    },
                    highlight = { Highlight.Default },
                    onDrawSurface = {
                        drawRect(Color(GlassTokens.NAV_SURFACE))
                    }
                )
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val keys = arrayOf("health", "sport", "me")
            val names = arrayOf("健康", "运动", "我的")
            val icons = intArrayOf(TabIconView.HEALTH, TabIconView.SPORT, TabIconView.ME)

            for (i in keys.indices) {
                val key = keys[i]
                val selected = state.selected == key
                val scale by animateFloatAsState(
                    targetValue = if (selected) 1f else 0.96f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "navScale"
                )
                val pillColor by androidx.compose.animation.animateColorAsState(
                    targetValue = if (selected) Color(0x33FF7A2F) else Color.Transparent,
                    animationSpec = androidx.compose.animation.core.tween(220),
                    label = "navPill"
                )
                val textColor by androidx.compose.animation.animateColorAsState(
                    targetValue = if (selected) Color(0xFFE85D16) else Color(0xFF7C8798),
                    animationSpec = androidx.compose.animation.core.tween(220),
                    label = "navText"
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin.Center
                        }
                        .clip(RoundedCornerShape(22.dp))
                        .background(pillColor)
                        .clickable {
                            state.selected = key
                            state.selectListener?.onSelect(key)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    AndroidView(
                        factory = { context -> TabIconView(context, icons[i]) },
                        update = { it.setActive(selected) },
                        modifier = Modifier.size(20.dp)
                    )
                    BasicText(
                        text = names[i],
                        style = TextStyle(
                            color = textColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
        }
    }
}
