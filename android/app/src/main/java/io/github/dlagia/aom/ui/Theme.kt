package io.github.dlagia.aom.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7DD3FC),
    onPrimary = Color(0xFF003547),
    secondary = Color(0xFFA7F3D0),
    tertiary = Color(0xFFFDE68A),
    error = Color(0xFFFCA5A5),
    surface = Color(0xFF0F172A),
    background = Color(0xFF0B1120)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0369A1),
    onPrimary = Color.White,
    secondary = Color(0xFF047857),
    tertiary = Color(0xFFB45309),
    error = Color(0xFFB91C1C)
)

@Composable
fun AomTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) DarkColors else LightColors
    MaterialTheme(colorScheme = scheme, content = content)
}
