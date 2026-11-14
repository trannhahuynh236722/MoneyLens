package com.moneylens.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val MoneyLensFont = FontFamily(
    androidx.compose.ui.text.font.Font(com.moneylens.app.R.font.manrope, FontWeight.Normal, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(400))),
    androidx.compose.ui.text.font.Font(com.moneylens.app.R.font.manrope, FontWeight.Medium, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(500))),
    androidx.compose.ui.text.font.Font(com.moneylens.app.R.font.manrope, FontWeight.SemiBold, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(600))),
    androidx.compose.ui.text.font.Font(com.moneylens.app.R.font.manrope, FontWeight.Bold, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(700))),
    androidx.compose.ui.text.font.Font(com.moneylens.app.R.font.manrope, FontWeight.ExtraBold, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(800)))
)

val MoneyLensTypography = Typography(
    displayLarge = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp),
    displayMedium = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp),
    headlineLarge = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp),
    headlineSmall = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.Bold, fontSize = 22.sp),
    titleSmall = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = MoneyLensFont, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 14.sp),

    displaySmall = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp
    ),

    headlineMedium = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),

    titleLarge = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),

    titleMedium = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),

    bodyLarge = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),

    bodyMedium = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),

    labelLarge = TextStyle(
        fontFamily = MoneyLensFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    )
)