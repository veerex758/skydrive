package com.skydive.agent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CarbonInk = Color(0xFF071321)
private val Graphite = Color(0xFF0D1D30)
private val Slate = Color(0xFF18304A)
private val WarmBone = Color(0xFFF2F0E9)
private val Paper = Color(0xFFFBFAF7)
private val FieldGreen = Color(0xFF246FE5)
private val SoftFieldGreen = Color(0xFF64A4FF)
private val BurnishedCopper = Color(0xFF36C8F4)
private val SoftCopper = Color(0xFF73DFFF)
private val Mist = Color(0xFF9CB0C7)
private val Brick = Color(0xFFD96C79)

private val LightColors = lightColorScheme(
    primary = FieldGreen, onPrimary = WarmBone,
    secondary = BurnishedCopper, onSecondary = CarbonInk,
    background = WarmBone, onBackground = CarbonInk,
    surface = Paper, onSurface = CarbonInk,
    surfaceVariant = Color(0xFFE8E7E0), onSurfaceVariant = Slate,
    outline = Mist, error = Brick, onError = Color.White
)
private val DarkColors = darkColorScheme(
    primary = SoftFieldGreen, onPrimary = CarbonInk,
    secondary = SoftCopper, onSecondary = CarbonInk,
    background = Color(0xFF071321), onBackground = Color(0xFFEAF3FF),
    surface = Color(0xFF0D1D30), onSurface = Color(0xFFEAF3FF),
    surfaceVariant = Color(0xFF18304A), onSurfaceVariant = Color(0xFF9CB0C7),
    outline = Color(0xFF294562), error = Color(0xFFFF9B9B), onError = CarbonInk
)

@Composable
fun SpaceDriveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
