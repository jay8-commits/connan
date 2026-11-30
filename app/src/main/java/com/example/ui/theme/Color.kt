package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Obsidian & Brushed Gold Pro Studio Palette
val StudioObsidian = Color(0xFF07080B)
val StudioSurface = Color(0xFF11141C)
val StudioSurfaceElevated = Color(0xFF171B26)
val StudioSurfaceHighlight = Color(0xFF202636)
val StudioOutline = Color(0xFF181C26)
val StudioOutlineSpecular = Color(0xFF2A3042)

// Brushed Champagne Gold Accents
val ForgeGold = Color(0xFFE6B14A)
val ForgeGoldLight = Color(0xFFF3CE7A)
val ForgeGoldDeep = Color(0xFFC58D27)

// Semantic & Secondary Studio Accents
val ForgeAmber = Color(0xFFE6B14A)
val ForgeCoral = Color(0xFFE6B14A)
val ForgeCoralDark = Color(0xFFC58D27)
val ForgeCyan = Color(0xFF38BDF8)
val ForgeMint = Color(0xFF2DD4BF)
val ForgeCrimson = Color(0xFFEF4444)

// Typography Palette
val TextPrimary = Color(0xFFF4F6FA)
val TextSecondary = Color(0xFF94A3B8)
val TextMuted = Color(0xFF64748B)

// Reusable Obsidian & Brushed Gold Brushes
val ObsidianSpecularBorderBrush: Brush
    get() = Brush.verticalGradient(
        colors = listOf(StudioOutlineSpecular, StudioOutline)
    )

val BrushedGoldGradientBrush: Brush
    get() = Brush.horizontalGradient(
        colors = listOf(ForgeGoldLight, ForgeGold, ForgeGoldDeep)
    )
