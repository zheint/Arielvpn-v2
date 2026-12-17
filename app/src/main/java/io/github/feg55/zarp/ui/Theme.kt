package io.github.feg55.zarp.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Colors of the desktop Zarp (Theme.cs). Background and panels are half a step darker:
 * phone screens show dark grays brighter than a desktop monitor.
 */
object Zc {
    val Back = Color(0xFF0A1630)
    val Panel = Color(0xFF162A54)
    val PanelHover = Color(0xFF1E3868)
    val Border = Color(0xFF2A4A7A)
    val BorderHover = Color(0xFF3A649C)

    // not pure white: it hurts on a dark background
    val Text = Color(0xFFFFFFFF)
    val TextDim = Color(0xFFAABEDC)
    val TextDisabled = Color(0xFF6E82A6)
    val OnAccent = Color(0xFF04121F)
    val Accent = Color(0xFF00BFFF) // Ariel cyan
    val Busy = Color(0xFF00E6BE)
    val Ok = Color(0xFF00E6BE)
    val Bad = Color(0xFFE85454)
    val Off = Color(0xFF3A4E72)
}

private val Colors = darkColorScheme(
    primary = Zc.Accent,
    onPrimary = Zc.OnAccent,
    secondary = Zc.Busy,
    tertiary = Zc.Ok,
    background = Zc.Back,
    onBackground = Zc.Text,
    surface = Zc.Panel,
    onSurface = Zc.Text,
    surfaceVariant = Zc.Panel,
    onSurfaceVariant = Zc.TextDim,
    surfaceContainer = Zc.Panel,
    surfaceContainerHigh = Zc.Panel,
    surfaceContainerHighest = Zc.PanelHover,
    surfaceContainerLow = Zc.Panel,
    outline = Zc.Border,
    outlineVariant = Zc.Border,
    error = Zc.Bad,
)

/** Zarp is dark only, like the desktop app. */
@Composable
fun ZarpTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
