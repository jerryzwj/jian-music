package com.jerryzwj.jianmusic

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * 两套主题：默认黑夜（深色底 + 绿色强调色），可以切白天（浅色底）。
 * 所有颜色都走 Palette.current 的 getter，切换时整个界面跟着重组。
 */
object Palette {

    data class Spec(
        val brand: Color,
        val bg: Color,
        val surface1: Color,
        val surface2: Color,
        val textMain: Color,
        val textDim: Color,
        val line: Color,
        val onBrand: Color,
    )

    val Dark = Spec(
        brand = Color(0xFF21C55D),
        bg = Color(0xFF0B0E13),
        surface1 = Color(0xFF11161F),
        surface2 = Color(0xFF161C26),
        textMain = Color(0xFFE8EDF5),
        textDim = Color(0xFF8B97AA),
        line = Color(0xFF232B38),
        onBrand = Color(0xFF05130A),
    )

    val Light = Spec(
        brand = Color(0xFF16A34A),
        bg = Color(0xFFFFFFFF),
        surface1 = Color(0xFFFFFFFF),
        surface2 = Color(0xFFF1F4F8),
        textMain = Color(0xFF11161C),
        textDim = Color(0xFF667085),
        line = Color(0xFFE3E8EF),
        onBrand = Color(0xFFFFFFFF),
    )

    var dark by mutableStateOf(true)

    val current: Spec get() = if (dark) Dark else Light
}

val Brand: Color get() = Palette.current.brand
val Bg: Color get() = Palette.current.bg
val Surface1: Color get() = Palette.current.surface1
val Surface2: Color get() = Palette.current.surface2
val TextMain: Color get() = Palette.current.textMain
val TextDim: Color get() = Palette.current.textDim
val LineColor: Color get() = Palette.current.line
val OnBrand: Color get() = Palette.current.onBrand

@Composable
fun JianMusicTheme(content: @Composable () -> Unit) {
    val spec = Palette.current
    val dark = Palette.dark
    val scheme = if (dark) {
        darkColorScheme(
            primary = spec.brand,
            onPrimary = spec.onBrand,
            background = spec.bg,
            onBackground = spec.textMain,
            surface = spec.surface1,
            onSurface = spec.textMain,
            surfaceVariant = spec.surface2,
            onSurfaceVariant = spec.textDim,
            outline = spec.line,
        )
    } else {
        lightColorScheme(
            primary = spec.brand,
            onPrimary = spec.onBrand,
            background = spec.bg,
            onBackground = spec.textMain,
            surface = spec.surface1,
            onSurface = spec.textMain,
            surfaceVariant = spec.surface2,
            onSurfaceVariant = spec.textDim,
            outline = spec.line,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}