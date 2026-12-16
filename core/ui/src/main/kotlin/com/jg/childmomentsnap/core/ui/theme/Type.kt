package com.jg.childmomentsnap.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun koreanStyle(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal
) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = 0.sp
)

val MomentsTypography = Typography(
    // 화면 제목에는 headlineSmall을 쓰고, 영문 로고에만 세리프체를 쓴다.
    displayLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontStyle = FontStyle.Italic,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.sp
    ),
    headlineSmall = koreanStyle(24, 32, FontWeight.Bold),
    titleLarge = koreanStyle(20, 28, FontWeight.SemiBold),
    bodyLarge = koreanStyle(16, 25),
    bodyMedium = koreanStyle(14, 20),
    bodySmall = koreanStyle(13, 20),
    labelLarge = koreanStyle(16, 25, FontWeight.SemiBold),
    labelMedium = koreanStyle(13, 20, FontWeight.Medium),
    labelSmall = koreanStyle(13, 20, FontWeight.Medium)
)
