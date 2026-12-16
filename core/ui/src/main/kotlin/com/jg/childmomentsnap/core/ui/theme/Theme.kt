package com.jg.childmomentsnap.core.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
fun MomentsTheme(content: @Composable () -> Unit) {
    MomentsTheme(darkTheme = isSystemInDarkTheme(), content = content)
}

@Composable
fun MomentsTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> MomentsDarkColors
        else -> MomentsLightColors
    }
    MaterialTheme(
        colorScheme = colors,
        typography = MomentsTypography,
        shapes = MomentsShapes,
        content = content
    )
}
