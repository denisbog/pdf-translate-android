package com.denisbog.pdftranslate.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkScheme = darkColorScheme(
    primary = Palette.AccentDark,
    onPrimary = Palette.SurfaceLight,
    background = Palette.PasteboardDark,
    onBackground = Palette.TextDark,
    surface = Palette.SurfaceDark,
    onSurface = Palette.TextDark,
    surfaceVariant = Palette.CardDark,
    onSurfaceVariant = Palette.TextMutedDark,
    surfaceContainer = Palette.SurfaceDark,
    surfaceContainerHigh = Palette.CardDark,
    outline = Palette.BorderDark,
    outlineVariant = Palette.BorderDark,
    error = Palette.Error,
    secondaryContainer = Palette.AccentSoftDark,
    onSecondaryContainer = Palette.AccentDark,
)

private val LightScheme = lightColorScheme(
    primary = Palette.AccentLight,
    onPrimary = Palette.SurfaceLight,
    background = Palette.PasteboardLight,
    onBackground = Palette.TextLight,
    surface = Palette.SurfaceLight,
    onSurface = Palette.TextLight,
    surfaceVariant = Palette.AccentSoftLight,
    onSurfaceVariant = Palette.TextMutedLight,
    surfaceContainer = Palette.SurfaceLight,
    surfaceContainerHigh = Palette.PasteboardLight,
    outline = Palette.BorderLight,
    outlineVariant = Palette.BorderLight,
    error = Palette.Error,
    secondaryContainer = Palette.AccentSoftLight,
    onSecondaryContainer = Palette.AccentLight,
)

@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = AppTypography,
        content = content,
    )
}
