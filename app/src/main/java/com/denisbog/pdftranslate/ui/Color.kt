package com.denisbog.pdftranslate.ui

import androidx.compose.ui.graphics.Color

object Palette {
    val AccentLight = Color(0xFF1B63E0)
    val AccentDark = Color(0xFF5B8DF5)
    val Pending = Color(0xFFE08A1B)

    val PasteboardLight = Color(0xFFF1F1F3)
    val SurfaceLight = Color(0xFFFFFFFF)
    val CardLight = Color(0xFFFFFFFF)
    val BorderLight = Color(0xFFDADADE)
    val TextLight = Color(0xFF222226)
    val TextMutedLight = Color(0xFF5E5E66)
    val FaintLight = Color(0xFF6B6B73)

    // Pure black background/surface for OLED-friendly dark mode; cards stay slightly lifted.
    val PasteboardDark = Color(0xFF000000)
    val SurfaceDark = Color(0xFF000000)
    val CardDark = Color(0xFF2E2E33)
    val BorderDark = Color(0xFF3C3C43)
    val TextDark = Color(0xFFE8E8EA)
    val TextMutedDark = Color(0xFFB0B0B8)
    val FaintDark = Color(0xFF8E9094)

    val AccentSoftLight = Color(0xFFE3ECFD)
    val AccentSoftDark = Color(0xFF23344F)
    val Error = Color(0xFFBE463C)
}
