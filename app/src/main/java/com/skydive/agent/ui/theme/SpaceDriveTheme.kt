package com.skydive.agent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CarbonInk = Color(0xFF171A1C)
private val Graphite = Color(0xFF272F32)
private val Slate = Color(0xFF3C484C)
private val WarmBone = Color(0xFFF2F0E9)
private val Paper = Color(0xFFFBFAF7)
private val FieldGreen = Color(0xFF315B4A)
private val SoftFieldGreen = Color(0xFF9ABBA8)
private val BurnishedCopper = Color(0xFFB5794C)
private val SoftCopper = Color(0xFFD2A17C)
private val Mist = Color(0xFFDDE2DE)
private val Brick = Color(0xFFA94D46)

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
    background = CarbonInk, onBackground = WarmBone,
    surface = Graphite, onSurface = WarmBone,
    surfaceVariant = Slate, onSurfaceVariant = Mist,
    outline = Color(0xFF566367), error = Color(0xFFE49A91), onError = CarbonInk
)

@Composable
fun SpaceDriveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
