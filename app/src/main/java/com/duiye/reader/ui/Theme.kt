package com.duiye.reader.ui

import com.duiye.reader.platform.Platform
import com.duiye.reader.platform.systemDark
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duiye.reader.core.Lang
import com.duiye.reader.data.ThemeMode

/**
 * 界面配色。两种语言各有固定的颜色：英文是钢笔墨水蓝，中文是朱砂红。
 * 凡是出现这两种颜色的地方都在表示语言，其余控件只用墨色。
 */
@Immutable
data class Palette(
    val bg: Color,
    val surface: Color,
    val sunken: Color,
    val ink: Color,
    val soft: Color,
    val faint: Color,
    val line: Color,
    val en: Color,
    val zh: Color,
    val onAccent: Color,
    val warn: Color,
    val dark: Boolean,
) {
    fun lang(l: Lang) = if (l == Lang.EN) en else zh
}

val LightPalette = Palette(
    bg = Color(0xFFF3F4F1), surface = Color(0xFFFFFFFF), sunken = Color(0xFFE8EAE5), ink = Color(0xFF1D2125), soft = Color(0xFF5D646B),
    faint = Color(0xFF8D949A), line = Color(0xFFDDE0DB), en = Color(0xFF2B4C7E), zh = Color(0xFFB23A2A), onAccent = Color.White, warn = Color(0xFF9A6A12), dark = false,
)
val DarkPalette = Palette(
    bg = Color(0xFF131517), surface = Color(0xFF1D2023), sunken = Color(0xFF282C30), ink = Color(0xFFE2E1DC), soft = Color(0xFFA3A8AC),
    faint = Color(0xFF747A80), line = Color(0xFF30353A), en = Color(0xFF8DB1EA), zh = Color(0xFFE98B79), onAccent = Color(0xFF131517), warn = Color(0xFFE0B257), dark = true,
)

/** 阅读页的纸张。 */
@Immutable
data class Paper(val id: String, val name: String, val bg: Color, val ink: Color, val dim: Color, val dark: Boolean) {
    val palette: Palette
        get() = (if (dark) DarkPalette else LightPalette).copy(
            bg = bg, ink = ink, soft = dim,
            surface = if (dark) blend(bg, Color.White, 0.06f) else blend(bg, Color.White, 0.72f),
            sunken = if (dark) blend(bg, Color.White, 0.12f) else blend(bg, Color.Black, 0.055f),
            faint = blend(dim, bg, 0.3f),
            line = blend(bg, ink, 0.13f),
        )
}

fun blend(a: Color, b: Color, t: Float) =
    Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t)

val Papers = listOf(
    Paper("paper", "米纸", Color(0xFFF5EFE2), Color(0xFF2B2620), Color(0xFF7F7566), false),
    Paper("white", "素白", Color(0xFFFCFCFA), Color(0xFF1B1E21), Color(0xFF787D82), false),
    Paper("green", "豆绿", Color(0xFFE0E9DA), Color(0xFF232C20), Color(0xFF6A7763), false),
    Paper("grey", "灰岩", Color(0xFFE4E6E8), Color(0xFF1F2327), Color(0xFF6D747B), false),
    Paper("night", "夜读", Color(0xFF191A1C), Color(0xFFB9B5AB), Color(0xFF77756F), true),
    Paper("ink", "墨蓝", Color(0xFF1A212B), Color(0xFFB3BBC6), Color(0xFF6F7986), true),
    Paper("black", "纯黑", Color(0xFF000000), Color(0xFFA3A19B), Color(0xFF65635F), true),
)

fun paperOf(id: String) = Papers.firstOrNull { it.id == id } ?: Papers[0]

val LocalPalette = staticCompositionLocalOf { LightPalette }
val LocalSerif = staticCompositionLocalOf<FontFamily> { FontFamily.Serif }
val LocalLatin = staticCompositionLocalOf<FontFamily> { FontFamily.Serif }

@Composable
fun isDark(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> systemDark()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

private object FontCache {
    var zh: FontFamily? = null
    var en: FontFamily? = null
}

@Composable
fun AppTheme(palette: Palette, content: @Composable () -> Unit) {
    val assets = LocalContext.current.applicationContext.assets
    val zh = FontCache.zh ?: FontFamily(Font("fonts/NotoSerifSC.otf", assets)).also { FontCache.zh = it }
    val en = FontCache.en ?: FontFamily(
        Font("fonts/Literata.ttf", assets), Font("fonts/Literata-Bold.ttf", assets, FontWeight.Bold),
    ).also { FontCache.en = it }
    val scheme = remember(palette) {
        (if (palette.dark) darkColorScheme() else lightColorScheme()).copy(
            primary = palette.ink, onPrimary = palette.bg, primaryContainer = palette.sunken, onPrimaryContainer = palette.ink,
            secondary = palette.soft, onSecondary = palette.bg, secondaryContainer = palette.sunken, onSecondaryContainer = palette.ink,
            background = palette.bg, onBackground = palette.ink, surface = palette.surface, onSurface = palette.ink,
            surfaceVariant = palette.sunken, onSurfaceVariant = palette.soft, outline = palette.faint, outlineVariant = palette.line,
            surfaceContainer = palette.surface, surfaceContainerLow = palette.surface, surfaceContainerHigh = palette.surface,
            surfaceContainerHighest = palette.sunken, surfaceContainerLowest = palette.surface, surfaceTint = Color.Transparent,
            error = palette.zh, onError = palette.onAccent,
        )
    }
    CompositionLocalProvider(LocalPalette provides palette, LocalSerif provides zh, LocalLatin provides en, LocalContentColor provides palette.ink) {
        MaterialTheme(colorScheme = scheme, typography = type, shapes = shapes, content = content)
    }
}

private val shapes = Shapes(
    small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp),
)

private val type = Typography().run {
    fun TextStyle.t(size: Int, line: Int, w: FontWeight = FontWeight.Normal) = copy(fontFamily = Platform.uiFont ?: fontFamily, fontSize = size.sp, lineHeight = line.sp, fontWeight = w, letterSpacing = 0.sp)
    copy(
        headlineMedium = headlineMedium.t(26, 34, FontWeight.SemiBold),
        titleLarge = titleLarge.t(20, 28, FontWeight.SemiBold),
        titleMedium = titleMedium.t(16, 23, FontWeight.Medium),
        titleSmall = titleSmall.t(14, 20, FontWeight.Medium),
        bodyLarge = bodyLarge.t(16, 25),
        bodyMedium = bodyMedium.t(14, 22),
        bodySmall = bodySmall.t(12, 18),
        labelLarge = labelLarge.t(14, 20, FontWeight.Medium),
        labelMedium = labelMedium.t(12, 16, FontWeight.Medium),
        labelSmall = labelSmall.t(11, 15),
    )
}
