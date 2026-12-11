package com.lumen.audio.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.lumen.audio.R

/**
 * Cached variable font with full roundness. Load the TTF directly so Compose
 * does not parse the View font-family XML or inherit its roundness override.
 * Unused axes are pinned at their original defaults in the bundled font;
 * weight and ROND retain their complete ranges and all glyphs are preserved.
 * Top-level families share Compose's resource-font cache across recompositions.
 */
@OptIn(ExperimentalTextApi::class)
private fun googleSansFlexFont(
    weight: FontWeight,
    roundness: Float = 100f,
    width: Float = 100f
): Font = Font(
    resId = R.font.google_sans_flex,
    weight = weight,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight.weight),
        FontVariation.width(width),
        FontVariation.Setting("ROND", roundness)
    )
)

@OptIn(ExperimentalTextApi::class)
val GoogleSansFlex = FontFamily(
    googleSansFlexFont(FontWeight.Normal),
    googleSansFlexFont(FontWeight.Medium),
    googleSansFlexFont(FontWeight.SemiBold),
    googleSansFlexFont(FontWeight.Bold),
    googleSansFlexFont(FontWeight.ExtraBold)
)

/**
 * Wide, expressive geometric display variant of Google Sans Flex matching 1.8.2 headings
 * (greeting, section headers, LargeTopAppBar titles, FullPlayer track titles).
 */
@OptIn(ExperimentalTextApi::class)
val GoogleSansFlexDisplay = FontFamily(
    googleSansFlexFont(FontWeight.Normal, roundness = 100f, width = 128f),
    googleSansFlexFont(FontWeight.Medium, roundness = 100f, width = 128f),
    googleSansFlexFont(FontWeight.SemiBold, roundness = 100f, width = 132f),
    googleSansFlexFont(FontWeight.Bold, roundness = 100f, width = 135f),
    googleSansFlexFont(FontWeight.ExtraBold, roundness = 100f, width = 138f)
)

/**
 * Google Sans Flex Font Family with ROND axis set to 0% (non-rounded)
 * Used specifically for lyrics to keep layout crisp.
 */
@OptIn(ExperimentalTextApi::class)
val GoogleSansFlexNonRounded = FontFamily(
    googleSansFlexFont(FontWeight.Normal, roundness = 0f),
    googleSansFlexFont(FontWeight.Medium, roundness = 0f),
    googleSansFlexFont(FontWeight.SemiBold, roundness = 0f),
    googleSansFlexFont(FontWeight.Bold, roundness = 0f)
)

/**
 * Global Typography with Google Sans Flex (Wide Expressive Display + Rounded Body)
 */
val Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 57.sp,
        lineHeight = 64.sp,
        letterSpacing = (-0.25).sp
    ),
    displayMedium = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 45.sp,
        lineHeight = 52.sp,
        letterSpacing = 0.sp
    ),
    displaySmall = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 0.sp
    ),
    headlineLarge = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = 0.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = 0.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    ),
    titleLarge = TextStyle(
        fontFamily = GoogleSansFlexDisplay,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp
    ),
    titleSmall = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    bodySmall = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),
    labelLarge = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    ),
    labelSmall = TextStyle(
        fontFamily = GoogleSansFlex,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp
    )
)
