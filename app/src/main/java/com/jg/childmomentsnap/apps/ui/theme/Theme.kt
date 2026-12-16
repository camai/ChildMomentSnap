package com.jg.childmomentsnap.apps.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import com.jg.childmomentsnap.core.ui.theme.MomentsTheme

@Composable
fun ChildMomentSnapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MomentsTheme(darkTheme = darkTheme, dynamicColor = dynamicColor, content = content)
}
