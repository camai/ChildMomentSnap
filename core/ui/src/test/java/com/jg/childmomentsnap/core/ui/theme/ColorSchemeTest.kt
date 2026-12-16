package com.jg.childmomentsnap.core.ui.theme

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorSchemeTest {
    @Test
    fun smallTextMeetsContrastOnBothThemes() {
        listOf(MomentsLightColors, MomentsDarkColors).forEach { colors ->
            with(colors) {
                listOf(
                    surface to onSurface,
                    surfaceContainerLow to onSurfaceVariant,
                    surfaceContainerLow to onSecondaryContainer,
                    primary to onPrimary,
                    primaryContainer to onPrimaryContainer,
                    secondaryContainer to onSecondaryContainer,
                    tertiaryContainer to onTertiaryContainer,
                    errorContainer to onErrorContainer
                ).forEach { (background, text) ->
                    val a = background.luminance()
                    val b = text.luminance()
                    val contrast = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                    assertTrue("Contrast $contrast for $text on $background", contrast >= 4.5f)
                }
            }
        }
    }
}
