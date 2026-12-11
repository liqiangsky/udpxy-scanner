package com.udpxyscanner.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 表单里字段获得焦点时，把它滚到可见区域（键盘弹出后仍能看到输入框）。 */
val LocalEnsureVisible = compositionLocalOf<((topPx: Float, heightPx: Float) -> Unit)?> { null }

/** iOS 风格点击：无水波纹（Material 涟漪在 iOS 风格界面里很跳）。
 *  点击按钮 / 行 / 开关等控件前先清空输入框焦点、收起软键盘，避免点完按钮键盘还挂着。 */
@Composable
fun Modifier.iosClickable(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return clickable(
        interactionSource = interaction,
        indication = null,
        enabled = enabled,
        onClick = {
            focusManager.clearFocus()
            keyboard?.hide()
            onClick()
        },
    )
}

/** 点按 + 长按（无涟漪，与 iosClickable 一致）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.iosPress(enabled: Boolean = true, onClick: () -> Unit, onLongClick: () -> Unit = {}): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return combinedClickable(
        interactionSource = interaction,
        indication = null,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/** iOS 大标题页头。 */
@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    actions: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.headlineLarge,
                color = Ios.label(),
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                actions()
            }
        }
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = Ios.secondaryLabel(),
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** iOS 分组卡片。 */
@Composable
fun IosCard(
    modifier: Modifier = Modifier,
    background: Color = Ios.card(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(background),
        content = content,
    )
}

/** iOS 设置分组：大写灰色小标题 + 卡片。 */
@Composable
fun IosGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.bodySmall,
            color = Ios.secondaryLabel(),
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
        )
        IosCard(content = content)
    }
}

@Composable
fun IosDivider(inset: Int = 16) {
    HorizontalDivider(
        modifier = Modifier.padding(start = inset.dp, end = inset.dp),
        thickness = 0.5.dp,
        color = Ios.separator(),
    )
}

/** 通用列表行。 */
@Composable
fun IosRow(
    title: String,
    subtitle: String? = null,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .let { if (onClick != null) it.iosClickable { onClick() } else it }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Ios.label())
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Ios.secondaryLabel(),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = Ios.secondaryLabel(),
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        trailing?.invoke()
    }
}

/**
 * iOS 风格表单弹窗。
 * 顶部锚定：键盘弹出时卡片位置不变（不再随窗口重排整体上移），
 * 标题栏里的取消/保存始终可见，内容区自适应高度并内部滚动。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IosFormDialog(
    title: String,
    confirmText: String = "保存",
    confirmEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // iOS 底部表单：上沿圆角、左右“取消 / 保存”、内容自适应并内部滚动
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sheetMax = maxHeight * 0.92f
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .iosClickable { onDismiss() },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = sheetMax)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(Ios.card())
                    // 表单空白处也要吃掉触摸，否则会穿透到遮罩把弹窗关掉
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 5.dp)
                            .clip(CircleShape)
                            .background(Ios.fill()),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.width(72.dp).fillMaxHeight().iosClickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", style = MaterialTheme.typography.bodyLarge, color = Ios.accent())
                    }
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ios.label(),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.width(72.dp).fillMaxHeight().iosClickable(enabled = confirmEnabled) { onConfirm() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            confirmText,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (confirmEnabled) Ios.accent() else Ios.tertiaryLabel(),
                        )
                    }
                }
                IosDivider()
                val scrollState = rememberScrollState()
                val scope = rememberCoroutineScope()
                var vpTop by remember { mutableStateOf(0f) }
                var vpHeight by remember { mutableStateOf(0f) }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            vpTop = coords.positionInRoot().y
                            vpHeight = coords.size.height.toFloat()
                        }
                        .verticalScroll(scrollState)
                        .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CompositionLocalProvider(
                        LocalEnsureVisible provides { top, height ->
                            scope.launch {
                                // 等键盘动画/窗口尺寸变化完成后，再滚到输入框
                                delay(280)
                                val viewport = vpHeight
                                if (viewport <= 0f) return@launch
                                val topInViewport = top - vpTop + scrollState.value
                                val bottomInViewport = topInViewport + height
                                val margin = 24f
                                when {
                                    bottomInViewport > viewport - margin ->
                                        scrollState.animateScrollTo(
                                            (bottomInViewport - viewport + margin).toInt()
                                                .coerceIn(0, scrollState.maxValue),
                                        )
                                    topInViewport < margin ->
                                        scrollState.animateScrollTo(
                                            (topInViewport - margin).toInt().coerceIn(0, scrollState.maxValue),
                                        )
                                }
                            }
                        },
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/** iOS 风格图标按钮（无水波纹，44dp 点击区）。 */
@Composable
fun IosIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color = Ios.secondaryLabel(),
    enabled: Boolean = true,
    iconSize: Int = 21,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .iosClickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) tint else Ios.tertiaryLabel(),
            modifier = Modifier.size(iconSize.dp),
        )
    }
}

/** iOS 风格输入框：标签在上，灰底圆角。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IosTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    placeholder: String = "",
) {
    val ensureVisible = LocalEnsureVisible.current
    var fieldTop by remember { mutableStateOf(0f) }
    var fieldHeight by remember { mutableStateOf(0f) }
    Column(
        modifier.onGloballyPositioned { coords ->
            fieldTop = coords.positionInRoot().y
            fieldHeight = coords.size.height.toFloat()
        },
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Ios.secondaryLabel(),
            modifier = Modifier.padding(start = 2.dp, bottom = 5.dp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Ios.fill())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Ios.tertiaryLabel())
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ios.label()),
                cursorBrush = SolidColor(Ios.accent()),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        if (state.isFocused) ensureVisible?.invoke(fieldTop, fieldHeight)
                    },
            )
        }
    }
}

/** iOS 风格选择行（只读，右侧箭头）。 */
@Composable
fun IosPickerField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Ios.secondaryLabel(),
            modifier = Modifier.padding(start = 2.dp, bottom = 5.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Ios.fill())
                .iosClickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = Ios.label(),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("⌄", style = MaterialTheme.typography.bodyLarge, color = Ios.secondaryLabel())
        }
    }
}

/** iOS 滑杆（白色拇指 + 细轨道）。 */
@Composable
fun IosSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
) {
    val accent = Ios.accent()
    val track = Ios.fill()
    val border = Ios.separator()
    val span = range.endInclusive - range.start
    val step = if (steps > 0) span / steps else 0f
    val fraction = if (span > 0f) ((value - range.start) / span).coerceIn(0f, 1f) else 0f

    fun snap(raw: Float): Float {
        val clamped = raw.coerceIn(range.start, range.endInclusive)
        if (step <= 0f) return clamped
        return (Math.round((clamped - range.start) / step) * step + range.start)
            .coerceIn(range.start, range.endInclusive)
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(range, steps) {
                detectTapGestures { offset ->
                    val f = (offset.x / size.width).coerceIn(0f, 1f)
                    onValueChange(snap(range.start + f * span))
                }
            }
            .pointerInput(range, steps) {
                detectHorizontalDragGestures { change, _ ->
                    val f = (change.position.x / size.width).coerceIn(0f, 1f)
                    onValueChange(snap(range.start + f * span))
                }
            },
    ) {
        val trackHeight = 4.dp.toPx()
        val centerY = size.height / 2f
        val thumbRadius = 12.dp.toPx()
        val inset = thumbRadius
        val usable = size.width - inset * 2
        val thumbX = inset + usable * fraction

        drawRoundRect(
            color = track,
            topLeft = Offset(inset, centerY - trackHeight / 2f),
            size = Size(usable, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawRoundRect(
            color = accent,
            topLeft = Offset(inset, centerY - trackHeight / 2f),
            size = Size(usable * fraction, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        drawCircle(color = Color.White, radius = thumbRadius, center = Offset(thumbX, centerY))
        drawCircle(
            color = border,
            radius = thumbRadius,
            center = Offset(thumbX, centerY),
            style = Stroke(width = 0.5.dp.toPx()),
        )
    }
}

/** iOS 开关。 */
@Composable
fun IosSwitch(checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    Box(
        Modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(RoundedCornerShape(50))
            .background(if (checked) Ios.success() else Ios.fill())
            .iosClickable(enabled = enabled) { onCheckedChange(!checked) },
    ) {
        Box(
            Modifier
                .padding(2.dp)
                .offset(x = if (checked) 20.dp else 0.dp)
                .size(27.dp)
                .shadow(1.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

/** iOS 分段控件。 */
@Composable
fun IosSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Ios.fill())
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, option ->
            val active = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) Ios.card() else Color.Transparent)
                    .iosClickable { onSelect(index) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Ios.label() else Ios.secondaryLabel(),
                )
            }
        }
    }
}

@Composable
fun IosPrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    background: Color = Ios.accent(),
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) background else Ios.fill())
            .iosClickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (enabled) Color.White else Ios.secondaryLabel(),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) Color.White else Ios.secondaryLabel(),
            )
        }
    }
}

@Composable
fun IosSecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    tint: Color = Ios.accent(),
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Ios.fill())
            .iosClickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (enabled) tint else Ios.secondaryLabel(),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) tint else Ios.secondaryLabel(),
            )
        }
    }
}

/** iOS 风格彩色图标块：半透明系统色底 + 同色轮廓图标。 */
@Composable
fun IosIconBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 36.dp,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

/** iOS 风格统计卡：独立白卡，左侧彩色图标块，右侧数字与标签。 */
@Composable
fun StatCard(
    label: String,
    value: String,
    hint: String = "",
    tint: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Ios.card())
            .then(if (onClick != null) Modifier.iosClickable { onClick() } else Modifier)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IosIconBadge(icon, tint, size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    value,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Ios.label(),
                )
                Text(label, style = MaterialTheme.typography.bodySmall, color = Ios.secondaryLabel())
            }
        }
        if (hint.isNotEmpty()) {
            Text(hint, style = MaterialTheme.typography.labelSmall, color = Ios.tertiaryLabel())
        }
    }
}

@Composable
fun Pill(text: String, color: Color? = null, textColor: Color? = null) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(color ?: Ios.fill())
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = textColor ?: if (color != null) Color.White else Ios.secondaryLabel(),
        )
    }
}

/** 操作弹层详情行：左标签、右取值。 */
@Composable
fun SheetDetailRow(label: String, value: String, mono: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Ios.secondaryLabel(),
            modifier = Modifier.width(76.dp),
        )
        Text(
            value.ifBlank { "—" },
            style = if (mono) MonoStyle else MaterialTheme.typography.bodyMedium,
            color = Ios.label(),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
    }
}

// 卡片信息图标统一用灰色，只有状态色（蓝/橙/绿/红）带含义
val InfoIconChannel: Color
    @Composable get() = Ios.secondaryLabel()
val InfoIconLink: Color
    @Composable get() = Ios.secondaryLabel()
val InfoIconRegion: Color
    @Composable get() = Ios.secondaryLabel()
val InfoIconOperator: Color
    @Composable get() = Ios.secondaryLabel()
val InfoIconSource: Color
    @Composable get() = Ios.secondaryLabel()
val InfoIconTime: Color
    @Composable get() = Ios.secondaryLabel()

/** 卡片信息行：小图标 + 文本。 */
@Composable
fun InfoLine(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Ios.secondaryLabel(),
    iconColor: Color = Ios.secondaryLabel(),
    mono: Boolean = false,
    bold: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon,
            contentDescription = null,
                            tint = iconColor,
                modifier = Modifier.size(13.dp),
        )
        Text(
            text,
            style = if (mono) MonoStyle else MaterialTheme.typography.bodySmall,
            color = color,
            fontWeight = if (bold) FontWeight.Medium else null,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp).weight(1f, fill = false),
        )
    }
}

/** 长按弹出的操作项。 */
data class SheetAction(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/** 弹层宿主：直接铺在窗口内容上，不用额外窗口，底部才不会被系统栏切出缝。 */
class SheetHost {
    internal var slot: (@Composable () -> Unit)? by mutableStateOf(null)
    internal var visible by mutableStateOf(false)
}

val LocalSheetHost = compositionLocalOf<SheetHost?> { null }

private data class ActionSpec(
    val title: String,
    val actions: List<SheetAction>,
    val dismiss: () -> Unit,
    val detail: (@Composable () -> Unit)? = null,
)

/** iOS 风格操作弹层：标题 + 图标操作行。 */
@Composable
fun IosActionSheet(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    detail: (@Composable () -> Unit)? = null,
) {
    val host = LocalSheetHost.current ?: return
    val latest = rememberUpdatedState(ActionSpec(title, actions, onDismiss, detail))
    DisposableEffect(Unit) {
        val slot: @Composable () -> Unit = {
            val spec = latest.value
            ActionSheetLayer(spec.title, spec.actions, spec.dismiss, spec.detail)
        }
        host.slot = slot
        host.visible = true
        onDispose { host.visible = false }
    }
}

/** 弹层宿主容器：带淡入淡出过渡，退出动画期间保留旧内容。 */
@Composable
fun SheetHostLayer(host: SheetHost) {
    AnimatedVisibility(
        visible = host.visible,
        enter = fadeIn(tween(200, easing = FastOutSlowInEasing)),
        exit = fadeOut(tween(170, easing = FastOutSlowInEasing)),
        modifier = Modifier.fillMaxSize(),
    ) {
        host.slot?.invoke()
    }
}

@Composable
private fun ActionSheetLayer(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    detail: (@Composable () -> Unit)?,
) {
    androidx.activity.compose.BackHandler { onDismiss() }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val sheetOffset by animateDpAsState(
        targetValue = if (entered) 0.dp else 260.dp,
        animationSpec = tween(300, easing = FastOutSlowInEasing), label = "actionSheetOffset",
    )
    val scrimAlpha by animateFloatAsState(
        targetValue = if (entered) 0.4f else 0f,
        animationSpec = tween(300, easing = FastOutSlowInEasing), label = "actionSheetScrim",
    )
    Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .iosClickable { onDismiss() },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = sheetOffset)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(Ios.card())
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 5.dp)
                            .clip(CircleShape)
                            .background(Ios.fill()),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(72.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ios.label(),
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.width(72.dp).fillMaxHeight().iosClickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "取消",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Ios.accent(),
                        )
                    }
                }
                IosDivider(inset = 0)
                if (detail != null) {
                    detail()
                    IosDivider()
                }
                actions.forEachIndexed { index, action ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .iosClickable {
                                onDismiss()
                                action.onClick()
                            }
                            .padding(horizontal = 20.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            action.icon,
                            contentDescription = null,
                            tint = if (action.destructive) Ios.danger() else Ios.accent(),
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            action.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (action.destructive) Ios.danger() else Ios.label(),
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    if (index != actions.lastIndex) IosDivider()
                }
                // 白色卡片铺到屏幕最底，内容避开系统导航条
                Spacer(Modifier.height(10.dp).navigationBarsPadding())
            }
        }
}

@Composable
fun SectionTitle(text: String, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = Ios.label(),
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
fun EmptyHint(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 60.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = Ios.secondaryLabel(),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun IosLoading(text: String = "加载中…") {
    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Ios.tertiaryLabel())
            Spacer(Modifier.height(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = Ios.secondaryLabel())
        }
    }
}

/** iOS 风格确认弹窗。 */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String = "确定",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 不用平台默认宽度的弹窗：默认宽度会把卡片挤窄、按钮行被裁掉
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val dialogScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.92f,
        animationSpec = tween(220, easing = FastOutSlowInEasing), label = "dialogScale",
    )
    val dialogAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing), label = "dialogAlpha",
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 40.dp)
                .graphicsLayer {
                    scaleX = dialogScale
                    scaleY = dialogScale
                    alpha = dialogAlpha
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Ios.card()),
            ) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 19.dp, bottom = 17.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ios.label(),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        color = Ios.secondaryLabel(),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = Ios.separator())
                Row(Modifier.fillMaxWidth().height(44.dp)) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight().iosClickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", style = MaterialTheme.typography.bodyLarge, color = Ios.accent())
                    }
                    Box(Modifier.width(0.5.dp).fillMaxHeight().background(Ios.separator()))
                    Box(
                        Modifier.weight(1f).fillMaxHeight().iosClickable { onConfirm(); onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            confirmText,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (destructive) Ios.danger() else Ios.accent(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * iOS 风格选项底部弹层。单选用（点一下即选）multi=false；多选用（勾选不离，点“完成”关闭）。
 */
@Composable
fun IosSelectSheet(
    title: String,
    options: List<String>,
    selected: Set<String> = emptySet(),
    multi: Boolean = false,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val host = LocalSheetHost.current ?: return
    val latest = rememberUpdatedState(SelectSpec(title, options, selected, multi, onSelect, onDismiss))
    DisposableEffect(Unit) {
        val slot: @Composable () -> Unit = {
            val s = latest.value
            SelectSheetLayer(s.title, s.options, s.selected, s.multi, s.select, s.dismiss)
        }
        host.slot = slot
        host.visible = true
        onDispose { host.visible = false }
    }
}

private data class SelectSpec(
    val title: String,
    val options: List<String>,
    val selected: Set<String>,
    val multi: Boolean,
    val select: (String) -> Unit,
    val dismiss: () -> Unit,
)

@Composable
private fun SelectSheetLayer(
    title: String,
    options: List<String>,
    selected: Set<String>,
    multi: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.activity.compose.BackHandler { onDismiss() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
            val sheetMax = maxHeight * 0.9f
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .iosClickable { onDismiss() },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = sheetMax)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(Ios.card())
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 5.dp)
                            .clip(CircleShape)
                            .background(Ios.fill()),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(72.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ios.label(),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.width(72.dp).fillMaxHeight().iosClickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (multi) "完成" else "取消",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Ios.accent(),
                        )
                    }
                }
                IosDivider()
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    options.forEachIndexed { index, option ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .iosClickable { onSelect(option) }
                                .padding(horizontal = 20.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                option,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Ios.label(),
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            if (option in selected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = Ios.accent(),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        if (index != options.lastIndex) IosDivider()
                    }
                    // 白色卡片铺到屏幕最底，内容避开系统导航条
                    Spacer(Modifier.height(10.dp).navigationBarsPadding())
                }
            }
        }
}

/** 全屏表单页的标题栏：取消 / 标题 / 保存。 */
@Composable
fun FormPageHeader(
    title: String,
    confirmText: String = "保存",
    confirmEnabled: Boolean = true,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.fillMaxHeight().width(80.dp).iosClickable { onCancel() },
            contentAlignment = Alignment.Center,
        ) {
            Text("取消", style = MaterialTheme.typography.bodyLarge, color = Ios.accent())
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = Ios.label(),
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .fillMaxHeight()
                .width(80.dp)
                .iosClickable(enabled = confirmEnabled) { if (confirmEnabled) onConfirm() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                confirmText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (confirmEnabled) Ios.accent() else Ios.tertiaryLabel(),
            )
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = Ios.separator())
}

/**
 * 表单内容区：字段聚焦后自动滚到键盘上方。
 */
@Composable
fun FormContentScroll(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var vpTop by remember { mutableStateOf(0f) }
    var vpHeight by remember { mutableStateOf(0f) }
    Column(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                vpTop = coords.positionInRoot().y
                vpHeight = coords.size.height.toFloat()
            }
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CompositionLocalProvider(
            LocalEnsureVisible provides { top, height ->
                scope.launch {
                    // 键盘动画结束后可能要再对一次，所以做两轮
                    repeat(2) { attempt ->
                        delay(if (attempt == 0) 240L else 320L)
                        val viewport = vpHeight
                        if (viewport <= 0f) return@repeat
                        val topInViewport = top - vpTop + scrollState.value
                        val bottomInViewport = topInViewport + height
                        val margin = 72f
                        val target = when {
                            bottomInViewport > viewport - margin ->
                                (bottomInViewport - viewport + margin).toInt()
                            topInViewport < margin -> (topInViewport - margin).toInt()
                            else -> return@repeat
                        }
                        scrollState.animateScrollTo(target.coerceIn(0, scrollState.maxValue))
                    }
                }
            },
        ) {
            content()
        }
    }
}

/** iOS 风格搜索框（灰色圆角底 + 放大镜，有内容时显示清除按钮）。 */
@Composable
fun IosSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "搜索",
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Ios.fill())
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Search,
            contentDescription = null,
            tint = Ios.accent(),
            modifier = Modifier.size(16.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = Ios.label()),
            cursorBrush = SolidColor(Ios.accent()),
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Ios.secondaryLabel(),
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .iosClickable { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "清除",
                    tint = Ios.accent(),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

private val DATE_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

fun formatTime(seconds: Long?): String {
    if (seconds == null || seconds <= 0) return "从未"
    return DATE_FORMAT.format(Date(seconds * 1000))
}

fun formatDuration(ms: Int): String = if (ms < 0) "失效" else "${ms}ms"

val MonoStyle: androidx.compose.ui.text.TextStyle
    get() = androidx.compose.ui.text.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        fontSize = 12.sp,
    )

