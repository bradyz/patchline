package dev.patchline.recorder.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF3858D8),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDDE2FF),
        onPrimaryContainer = Color(0xFF07144B),
        secondary = Color(0xFF5D5E67),
        background = Color(0xFFF8F7F3),
        surface = Color(0xFFF8F7F3),
        surfaceVariant = Color(0xFFE9E8E3),
        onSurface = Color(0xFF17202B),
        onSurfaceVariant = Color(0xFF5A6069),
        error = Color(0xFFB3261E),
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFFB4C0FF),
        onPrimary = Color(0xFF172663),
        primaryContainer = Color(0xFF2D438F),
        onPrimaryContainer = Color(0xFFE0E5FF),
        secondary = Color(0xFFC5C6D0),
        background = Color(0xFF111317),
        surface = Color(0xFF111317),
        surfaceVariant = Color(0xFF2A2D33),
        onSurface = Color(0xFFE6E2DA),
        onSurfaceVariant = Color(0xFFC4C2BC),
        error = Color(0xFFFFB4AB),
    )

@Composable
fun PatchlineTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
