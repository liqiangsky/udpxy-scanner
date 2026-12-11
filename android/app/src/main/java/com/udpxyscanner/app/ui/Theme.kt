package com.udpxyscanner.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * iOS 风格语义色。
 * 全部从当前 MaterialTheme 读取，保证同一帧内所有控件配色一致（主题切换时不会局部错色）。
 */
object Ios {
    val orange = Color(0xFFFF9500)
    val blue = Color(0xFF007AFF)
    val green = Color(0xFF34C759)
    val purple = Color(0xFFAF52DE)
    val teal = Color(0xFF5AC8FA)
    val red = Color(0xFFFF3B30)

    @Composable
    fun background(): Color = MaterialTheme.colorScheme.background

    @Composable
    fun card(): Color = MaterialTheme.colorScheme.surface

    @Composable
    fun fill(): Color = MaterialTheme.colorScheme.surfaceVariant

    @Composable
    fun separator(): Color = MaterialTheme.colorScheme.outline

    @Composable
    fun label(): Color = MaterialTheme.colorScheme.onSurface

    @Composable
    fun secondaryLabel(): Color = MaterialTheme.colorScheme.onSurfaceVariant

    @Composable
    fun tertiaryLabel(): Color = MaterialTheme.colorScheme.outline

    @Composable
    fun accent(): Color = MaterialTheme.colorScheme.primary

    @Composable
    fun success(): Color = MaterialTheme.colorScheme.secondary

    @Composable
    fun danger(): Color = MaterialTheme.colorScheme.error

    /** 等待中 / 需要注意的橙黄色。 */
    fun warn(): Color = Color(0xFFFF9500)

    @Composable
    fun tint(): Color = MaterialTheme.colorScheme.primaryContainer
}

private val Light = lightColorScheme(
    primary = Color(0xFF007AFF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8F1FF),
    onPrimaryContainer = Color(0xFF0A3D80),
    secondary = Color(0xFF34C759),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4F7EA),
    onSecondaryContainer = Color(0xFF0B3D1C),
    background = Color(0xFFF2F2F7),
    onBackground = Color.Black,
    surface = Color.White,
    onSurface = Color.Black,
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF8A8A8E),
    outline = Color(0xFFC6C6C8),
    error = Color(0xFFFF3B30),
    onError = Color.White,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF0A84FF),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0A2540),
    onPrimaryContainer = Color(0xFFBBD8FF),
    secondary = Color(0xFF30D158),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF123222),
    onSecondaryContainer = Color(0xFFCFF5DC),
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF1C1C1E),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFF8E8E93),
    outline = Color(0xFF38383A),
    error = Color(0xFFFF453A),
    onError = Color.Black,
)

/**
 * 字号与行高按 iOS 文字样式设定：
 * largeTitle 34/41、title1 28/34、title2 22/28、title3 20/25、headline 17/22(半粗)、body 17/22、
 * subheadline 15/20、footnote 13/18、caption1 12/16、caption2 11/13。
 */
private val UdpxyTypography = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = 0.37.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = 0.36.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.26).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.45).sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.41).sp),
    titleSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.24).sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.41).sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.24).sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.08).sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.41).sp),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.08).sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 11.sp, lineHeight = 13.sp, letterSpacing = 0.06.sp),
)

private val UdpxyShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

@Composable
fun UdpxyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = UdpxyTypography,
        shapes = UdpxyShapes,
        content = content,
    )
}
