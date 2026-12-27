package com.hanxing.mifit

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

private val ZTxt = Color(0xFF1D2129)
private val ZSub = Color(0xFF86909C)
private val ZMid = Color(0xFF4E5969)
private val ZAccent = Color(0xFFF07A2F)
private val ZFieldBorder = Color(0x99B9C8E0)
private val ZBadge = longArrayOf(
    0xFF3B82F6, 0xFF10B981, 0xFFF59E0B, 0xFFF97316, 0xFF8B5CF6
)

/** 区间设置页全部可编辑/异步状态；由 ZoneActivity 读写，Compose 自动刷新。 */
class ZoneFormState {
    val pace = mutableStateListOf("", "", "", "", "")
    val hr = mutableStateListOf("", "", "", "", "")
    var max by mutableStateOf("")
    var rhr by mutableStateOf("")
    var status by mutableStateOf("正在读取本机跑步与心率数据…")
    var basisHint by mutableStateOf("正在识别本机心率基线…")
    var histMax by mutableStateOf(0)
    var histRhr by mutableStateOf(0)
}

interface ZoneEditActions {
    fun back()
    fun save()
    fun recompute()
    fun resetHistory()
}

object ZoneCompose {
    @JvmStatic
    fun zoneView(
        context: Context,
        state: ZoneFormState,
        actions: ZoneEditActions
    ): ComposeView {
        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent { ZoneScreen(state, actions) }
        }
    }
}

@Composable
private fun ZoneScreen(state: ZoneFormState, actions: ZoneEditActions) {
    Column(modifier = Modifier.fillMaxSize()) {
        ZoneTopBar(actions)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 13.dp, end = 13.dp, top = 2.dp, bottom = 36.dp)
        ) {
            BasisCard(state, actions)
            ZoneHeader()
            for (i in 0 until 5) {
                ZoneRow(i, state)
                Spacer(Modifier.height(9.dp))
            }
        }
    }
}

@Composable
private fun ZoneTopBar(actions: ZoneEditActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 13.dp, end = 13.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0x99F8FCFF))
                .border(1.dp, Color(0x77FFFFFF), CircleShape)
                .clickable { actions.back() },
            contentAlignment = Alignment.Center
        ) {
            MeText("‹", 26.sp, ZTxt, FontWeight.Bold)
        }
        Spacer(Modifier.width(11.dp))
        MeText("训练区间", 18.sp, ZTxt, FontWeight.Bold, modifier = Modifier.weight(1f))
        PrimaryButton(
            text = "保存",
            modifier = Modifier.height(38.dp),
            horizontalPadding = 20.dp,
            onClick = actions::save
        )
    }
}

@Composable
private fun BasisCard(state: ZoneFormState, actions: ZoneEditActions) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = Modifier
            .fillMaxWidth()
            .enterMotion(0)
            .padding(bottom = 11.dp),
        cornerDp = 18.dp
    ) {
        MeText("丹尼尔斯训练法 · E/M/T/I/R", 15.sp, ZTxt, FontWeight.Bold)
        MeText(
            state.status,
            11.5.sp,
            ZSub,
            modifier = Modifier.padding(top = 6.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 13.dp)
        ) {
            BasisColumn(
                label = "最大心率 bpm",
                value = state.max,
                hint = if (state.histMax > 0) "自动 ${state.histMax}" else "自动",
                keyboard = KeyboardType.Number,
                onChange = { state.max = it },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(11.dp))
            BasisColumn(
                label = "静息心率 bpm",
                value = state.rhr,
                hint = if (state.histRhr > 0) "自动 ${state.histRhr}" else "自动",
                keyboard = KeyboardType.Number,
                onChange = { state.rhr = it },
                modifier = Modifier.weight(1f)
            )
        }

        MeText(
            state.basisHint,
            10.5.sp,
            ZSub,
            modifier = Modifier.padding(top = 8.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PrimaryButton(
                text = "按当前数值重算",
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                onClick = actions::recompute
            )
            Spacer(Modifier.width(9.dp))
            SecondaryButton(
                text = "恢复历史",
                modifier = Modifier.height(42.dp),
                horizontalPadding = 16.dp,
                onClick = actions::resetHistory
            )
        }
    }
}

@Composable
private fun BasisColumn(
    label: String,
    value: String,
    hint: String,
    keyboard: KeyboardType,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        MeText(label, 10.5.sp, ZSub, FontWeight.Bold)
        ZoneField(
            value = value,
            hint = hint,
            keyboard = keyboard,
            onChange = onChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .height(46.dp)
        )
    }
}

@Composable
private fun ZoneHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MeText("强度 / 用途", 11.sp, ZSub, FontWeight.Bold, modifier = Modifier.weight(1f))
        MeText(
            "配速 /km", 11.sp, ZSub, FontWeight.Bold,
            modifier = Modifier.width(82.dp),
            maxLines = 1
        )
        MeText(
            "心率", 11.sp, ZSub, FontWeight.Bold,
            modifier = Modifier.width(58.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun ZoneRow(index: Int, state: ZoneFormState) {
    val backdrop = rememberCanvasBackdrop { drawRect(Color.Transparent) }
    KyantCard(
        backdrop = backdrop,
        modifier = Modifier
            .fillMaxWidth()
            .enterMotion(index + 1),
        cornerDp = 17.dp,
        contentPadding = 13.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color(ZBadge[index]))
                    .border(2.dp, Color(0x59FFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                MeText(Daniels.CODE[index], 15.sp, Color.White, FontWeight.Bold)
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                MeText(Daniels.TITLE[index], 13.5.sp, ZTxt, FontWeight.Bold, maxLines = 1)
                MeText(
                    Daniels.DESC[index],
                    10.5.sp,
                    ZSub,
                    modifier = Modifier.padding(top = 3.dp, end = 6.dp),
                    maxLines = 1
                )
            }
            ZoneField(
                value = state.pace[index],
                hint = "5:30",
                keyboard = KeyboardType.Text,
                onChange = { state.pace[index] = it },
                modifier = Modifier
                    .width(82.dp)
                    .height(46.dp)
                    .padding(end = 8.dp)
            )
            ZoneField(
                value = state.hr[index],
                hint = "190",
                keyboard = KeyboardType.Number,
                onChange = { state.hr[index] = it },
                modifier = Modifier
                    .width(58.dp)
                    .height(46.dp)
            )
        }
    }
}

@Composable
private fun ZoneField(
    value: String,
    hint: String,
    keyboard: KeyboardType,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .background(Color(0xF2FFFFFF))
            .border(0.8.dp, ZFieldBorder, RoundedCornerShape(13.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        if (value.isEmpty()) {
            MeText(hint, 13.sp, Color(0xFFA8B0BD))
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                color = ZTxt,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            ),
            cursorBrush = SolidColor(ZAccent),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .background(ZAccent)
            .clickable { onClick() }
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 14.sp, Color.White, FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .background(Color(0xF2FFFFFF))
            .border(0.8.dp, ZFieldBorder, RoundedCornerShape(13.dp))
            .clickable { onClick() }
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 14.sp, ZMid, FontWeight.SemiBold, maxLines = 1)
    }
}
