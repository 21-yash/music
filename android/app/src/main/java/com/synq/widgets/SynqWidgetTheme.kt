package com.synq.widgets

import androidx.compose.ui.graphics.Color
import androidx.glance.unit.ColorProvider
import com.synq.ui.theme.DarkBackground
import com.synq.ui.theme.DarkOnSurface
import com.synq.ui.theme.DarkOnSurfaceVariant
import com.synq.ui.theme.DarkOutlineVariant
import com.synq.ui.theme.DarkSurface
import com.synq.ui.theme.DarkSurfaceContainerHigh
import com.synq.ui.theme.DarkSurfaceContainerHighest
import com.synq.ui.theme.LightBackground
import com.synq.ui.theme.LightOnSurface
import com.synq.ui.theme.LightOnSurfaceVariant
import com.synq.ui.theme.LightOutlineVariant
import com.synq.ui.theme.LightSurface
import com.synq.ui.theme.LightSurfaceContainerHigh
import com.synq.ui.theme.LightSurfaceContainerHighest
import com.synq.ui.theme.PinkPrimary
import com.synq.ui.theme.SemanticLive
import com.synq.ui.theme.SemanticSuccess
import com.synq.ui.theme.SemanticWarning
import com.synq.ui.theme.SportsAccentDark
import com.synq.ui.theme.SportsAccentLight

/**
 * Palette values for Synq home screen widgets, aligned with [com.synq.ui.theme.Color].
 */
data class WidgetPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceChip: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val border: Color,
    val musicAccent: Color,
    val onMusicAccent: Color,
    val sportsAccent: Color,
    val liveBadge: Color,
    val successBadge: Color,
    val warningText: Color,
) {
    val backgroundProvider: ColorProvider get() = ColorProvider(background)
    val surfaceProvider: ColorProvider get() = ColorProvider(surface)
    val surfaceElevatedProvider: ColorProvider get() = ColorProvider(surfaceElevated)
    val surfaceChipProvider: ColorProvider get() = ColorProvider(surfaceChip)
    val onSurfaceProvider: ColorProvider get() = ColorProvider(onSurface)
    val onSurfaceVariantProvider: ColorProvider get() = ColorProvider(onSurfaceVariant)
    val borderProvider: ColorProvider get() = ColorProvider(border)
    val musicAccentProvider: ColorProvider get() = ColorProvider(musicAccent)
    val onMusicAccentProvider: ColorProvider get() = ColorProvider(onMusicAccent)
    val sportsAccentProvider: ColorProvider get() = ColorProvider(sportsAccent)
    val liveBadgeProvider: ColorProvider get() = ColorProvider(liveBadge)
    val successBadgeProvider: ColorProvider get() = ColorProvider(successBadge)
    val warningTextProvider: ColorProvider get() = ColorProvider(warningText)
}

object SynqWidgetTheme {
    private val darkPalette = WidgetPalette(
        background = DarkBackground,
        surface = DarkSurface,
        surfaceElevated = DarkSurfaceContainerHigh,
        surfaceChip = DarkSurfaceContainerHighest,
        onSurface = DarkOnSurface,
        onSurfaceVariant = DarkOnSurfaceVariant,
        border = DarkOutlineVariant,
        musicAccent = PinkPrimary,
        onMusicAccent = Color.White,
        sportsAccent = SportsAccentDark,
        liveBadge = SemanticLive,
        successBadge = SemanticSuccess,
        warningText = SemanticWarning,
    )

    private val lightPalette = WidgetPalette(
        background = LightBackground,
        surface = LightSurface,
        surfaceElevated = LightSurfaceContainerHigh,
        surfaceChip = LightSurfaceContainerHighest,
        onSurface = LightOnSurface,
        onSurfaceVariant = LightOnSurfaceVariant,
        border = LightOutlineVariant,
        musicAccent = PinkPrimary,
        onMusicAccent = Color.White,
        sportsAccent = SportsAccentLight,
        liveBadge = SemanticLive,
        successBadge = SemanticSuccess,
        warningText = Color(0xFFB45309),
    )

    fun palette(isDarkTheme: Boolean): WidgetPalette =
        if (isDarkTheme) darkPalette else lightPalette
}
