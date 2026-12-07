package com.jerryzwj.jianmusic

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Brand = Color(0xFF21C55D)
val Bg = Color(0xFF0B0E13)
val Surface1 = Color(0xFF11161F)
val Surface2 = Color(0xFF161C26)
val TextMain = Color(0xFFE8EDF5)
val TextDim = Color(0xFF8B97AA)
val LineColor = Color(0xFF232B38)
val OnBrand = Color(0xFF05130A)

private val scheme = darkColorScheme(
    primary = Brand,
    onPrimary = OnBrand,
    background = Bg,
    onBackground = TextMain,
    surface = Surface1,
    onSurface = TextMain,
    surfaceVariant = Surface2,
    onSurfaceVariant = TextDim,
    outline = LineColor,
)

@Composable
fun JianMusicTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}