package com.hanxing.mifit

import android.app.Activity
import android.app.Dialog
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

data class DialogOption(
    val key: String,
    val title: String,
    val description: String = ""
)

data class DialogActionItem(
    val key: String,
    val title: String,
    val description: String = "",
    val danger: Boolean = false
)

class LoginChoiceState {
    var status: String by mutableStateOf("")
    var busy: Boolean by mutableStateOf(false)
}

interface LoginChoiceActions {
    fun onPasswordLogin()
    fun onQrLogin()
}

interface DialogAction {
    fun run()
}

interface TextDialogAction {
    fun onConfirm(text: String)
}

interface OptionSelect {
    fun select(key: String)
}

interface ActionSelect {
    fun select(key: String)
}

object AppDialogs {
    @JvmStatic
    fun confirm(
        activity: Activity,
        title: String,
        body: String,
        cancelText: String,
        confirmText: String?,
        danger: Boolean,
        onCancel: Runnable?,
        onConfirm: Runnable?
    ): Dialog {
        val actions = TwoActions(
            cancelText,
            confirmText,
            danger,
            onCancel,
            onConfirm
        )
        return show(activity) { dismiss ->
            ConfirmContent(title, body, actions) { dismiss() }
        }
    }

    @JvmStatic
    fun options(
        activity: Activity,
        title: String,
        options: List<DialogOption>,
        selectedKey: String,
        onSelect: OptionSelect
    ): Dialog {
        return show(activity) { dismiss ->
            OptionsContent(title, options, selectedKey) { key ->
                dismiss()
                onSelect.select(key)
            }
        }
    }

    @JvmStatic
    fun actions(
        activity: Activity,
        title: String,
        body: String,
        actions: List<DialogActionItem>,
        cancelText: String,
        onSelect: ActionSelect
    ): Dialog {
        return show(activity) { dismiss ->
            ActionsContent(title, body, actions, cancelText) { key ->
                dismiss()
                onSelect.select(key)
            }
        }
    }

    @JvmStatic
    fun loginChoices(
        activity: Activity,
        state: LoginChoiceState,
        actions: LoginChoiceActions
    ): Dialog {
        return show(activity) { dismiss ->
            LoginChoiceContent(
                state = state,
                onPassword = {
                    dismiss()
                    actions.onPasswordLogin()
                },
                onQr = actions::onQrLogin,
                onCancel = dismiss
            )
        }
    }

    @JvmStatic
    fun text(
        activity: Activity,
        title: String,
        body: String,
        initialValue: String,
        hint: String,
        numeric: Boolean,
        cancelText: String,
        confirmText: String,
        onConfirm: TextDialogAction
    ): Dialog {
        return show(activity) { dismiss ->
            TextContent(
                title = title,
                body = body,
                initialValue = initialValue,
                hint = hint,
                numeric = numeric,
                cancelText = cancelText,
                confirmText = confirmText,
                onCancel = { dismiss() },
                onConfirm = { value ->
                    dismiss()
                    onConfirm.onConfirm(value)
                }
            )
        }
    }

    private fun show(
        activity: Activity,
        content: @Composable (dismiss: () -> Unit) -> Unit
    ): Dialog {
        val dialog = Dialog(activity)
        val view = ComposeView(activity).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setContent {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { dialog.dismiss() }
                ) {
                    content { dialog.dismiss() }
                }
            }
        }
        ComposeOwners.bind(view, activity)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(view)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
        return dialog
    }
}

private data class TwoActions(
    val cancelText: String,
    val confirmText: String?,
    val danger: Boolean,
    val onCancel: Runnable?,
    val onConfirm: Runnable?
)

private val DTitle = Color(0xFF1D2129)
private val DBody = Color(0xFF6B7280)
private val DMuted = Color(0xFF86909C)
private val DAccent = Color(0xFFF07A2F)
private val DLine = Color(0xFFE3E8F0)
private val DField = Color(0xFFF4F7FB)
private val DDanger = Color(0xFFD84B3D)

@Composable
private fun DialogCard(content: @Composable () -> Unit) {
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
        contentPadding = 20.dp,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                content()
            }
        }
    )
}

@Composable
private fun ConfirmContent(
    title: String,
    body: String,
    actions: TwoActions,
    dismiss: () -> Unit
) {
    DialogShell {
        DialogCard {
            MeText(title, 18.sp, DTitle, FontWeight.Bold)
            MeText(body, 12.5.sp, DBody, modifier = Modifier.padding(top = 8.dp))
            DialogButtons(
                cancelText = actions.cancelText,
                confirmText = actions.confirmText,
                danger = actions.danger,
                onCancel = {
                    actions.onCancel?.run()
                    dismiss()
                },
                onConfirm = if (actions.onConfirm == null) null else {
                    {
                        actions.onConfirm.run()
                        dismiss()
                    }
                }
            )
        }
    }
}

@Composable
private fun OptionsContent(
    title: String,
    options: List<DialogOption>,
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    DialogShell {
        DialogCard {
            MeText(title, 18.sp, DTitle, FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            options.forEach { option ->
                val selected = option.key == selectedKey
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (selected) Color(0x14F07A2F) else Color(0x66F2F5F9))
                        .border(
                            1.dp,
                            if (selected) Color(0x66F07A2F) else Color(0x14E3E8F0),
                            RoundedCornerShape(15.dp)
                        )
                        .clickable { onSelect(option.key) }
                        .padding(horizontal = 13.dp, vertical = 11.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .border(
                                    1.5.dp,
                                    if (selected) DAccent else Color(0xFFC4CCD8),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(DAccent)
                                )
                            }
                        }
                        MeText(
                            option.title,
                            14.sp,
                            DTitle,
                            FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 9.dp)
                        )
                        if (selected) {
                            MeText("正在用", 11.sp, DAccent, FontWeight.SemiBold)
                        }
                    }
                    if (option.description.isNotEmpty()) {
                        MeText(
                            option.description,
                            11.5.sp,
                            DBody,
                            modifier = Modifier.padding(start = 27.dp, top = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginChoiceContent(
    state: LoginChoiceState,
    onPassword: () -> Unit,
    onQr: () -> Unit,
    onCancel: () -> Unit
) {
    DialogShell {
        DialogCard {
            MeText("登录小米账号", 18.sp, DTitle, FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            MeText(
                "只读数据，不改账号里的任何东西。手机没装小米运动健康也能读，只是云端不是实时更新。",
                13.sp,
                DBody
            )
            Spacer(Modifier.height(16.dp))
            DialogButton(
                text = "账号密码登录",
                modifier = Modifier.fillMaxWidth(),
                background = DAccent,
                textColor = Color.White,
                onClick = onPassword
            )
            Spacer(Modifier.height(9.dp))
            DialogButton(
                text = if (state.busy) "等待手机确认…" else "扫码登录",
                modifier = Modifier.fillMaxWidth(),
                background = Color(0xFFF2F5F9),
                textColor = Color(0xFF4E5969),
                onClick = { if (!state.busy) onQr() }
            )
            if (state.status.isNotEmpty()) {
                MeText(
                    state.status,
                    11.5.sp,
                    DMuted,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            Spacer(Modifier.height(13.dp))
            DialogButton(
                text = "稍后",
                modifier = Modifier.fillMaxWidth(),
                background = Color(0x00000000),
                textColor = DMuted,
                onClick = onCancel
            )
        }
    }
}

@Composable
private fun ActionsContent(
    title: String,
    body: String,
    actions: List<DialogActionItem>,
    cancelText: String,
    onSelect: (String) -> Unit
) {
    DialogShell {
        DialogCard {
            MeText(title, 18.sp, DTitle, FontWeight.Bold)
            if (body.isNotEmpty()) {
                MeText(body, 12.5.sp, DBody, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(10.dp))
            actions.forEach { item ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(
                            if (item.danger) Color(0x14F04438) else Color(0x66F2F5F9)
                        )
                        .clickable { onSelect(item.key) }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    MeText(
                        item.title,
                        14.sp,
                        if (item.danger) DDanger else DTitle,
                        FontWeight.Bold
                    )
                    if (item.description.isNotEmpty()) {
                        MeText(
                            item.description,
                            11.5.sp,
                            if (item.danger) Color(0xFFB85A52) else DBody,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
            DialogButtons(
                cancelText = cancelText,
                confirmText = null,
                danger = false,
                onCancel = null,
                onConfirm = null
            )
        }
    }
}

@Composable
private fun TextContent(
    title: String,
    body: String,
    initialValue: String,
    hint: String,
    numeric: Boolean,
    cancelText: String,
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initialValue) }
    DialogShell {
        DialogCard {
            MeText(title, 18.sp, DTitle, FontWeight.Bold)
            MeText(body, 12.5.sp, DBody, modifier = Modifier.padding(top = 8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 13.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(DField)
                    .border(1.dp, DLine, RoundedCornerShape(13.dp))
                    .padding(horizontal = 13.dp, vertical = 12.dp)
            ) {
                if (value.isEmpty()) MeText(hint, 13.5.sp, DMuted)
                BasicTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = DTitle,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(DAccent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            DialogButtons(
                cancelText = cancelText,
                confirmText = confirmText,
                danger = false,
                onCancel = onCancel,
                onConfirm = { onConfirm(value.trim()) }
            )
        }
    }
}

@Composable
private fun DialogShell(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.widthIn(max = 460.dp)) {
            content()
        }
    }
}

@Composable
private fun DialogButtons(
    cancelText: String,
    confirmText: String?,
    danger: Boolean,
    onCancel: (() -> Unit)?,
    onConfirm: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        DialogButton(
            text = cancelText,
            modifier = Modifier.weight(1f),
            background = Color(0xFFF2F5F9),
            textColor = Color(0xFF4E5969),
            onClick = { onCancel?.invoke() }
        )
        if (!confirmText.isNullOrEmpty()) {
            DialogButton(
                text = confirmText,
                modifier = Modifier.weight(1.25f),
                background = if (danger) Color(0x1AF04438) else DAccent,
                textColor = if (danger) DDanger else Color.White,
                onClick = { onConfirm?.invoke() }
            )
        }
    }
}

@Composable
private fun DialogButton(
    text: String,
    modifier: Modifier = Modifier,
    background: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        MeText(text, 14.sp, textColor, FontWeight.Bold, maxLines = 1)
    }
}
