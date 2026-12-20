package com.streamy.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamy.app.R

/*
 * JokoUI (jokoui.web.id, MIT) design language, ported to Compose for Streamy.
 *
 * Source patterns (from the library's application components):
 *  - Buttons: Primary `px-6 py-3 bg-lime-600 text-white font-semibold rounded-lg shadow-md`,
 *    Secondary `bg-gray-100 text-gray-800`, Outline `border-2 border-lime-600 text-lime-600`.
 *  - Cards: `rounded-xl border border-border bg-card` (white card on a slate page).
 *  - Preview page: slate-50 `#f8fafc` canvas; badges `px-3 py-1 rounded-full bg-primary/10`.
 *  - Type: Poppins (font-sans); platform SansSerif is the fallback (no bundled font yet).
 *
 * Streamy mapping: lime is the primary action hue; slate is the neutral scale; the
 * broadcast states keep semantic hues (on-air red-600, live green-600, amber) matching
 * JokoUI's error/success/warning alerts. The app is LIGHT-first: the page background is
 * slate-50 (`LightPaper`), never pure white — white is reserved for cards (bg-card).
 *
 * Contrast (WCAG AA, 4.5:1 for our ≤14sp text): JokoUI's lime-600 fails with white text
 * (3.1:1) and as text on white, so the primary is one step darker (lime-700, ~5:1); lime
 * text on lime tints uses lime-800 (~6:1); amber hints are amber-700 (~5:1); placeholders
 * and tertiary copy are slate-500 (~4.8:1). The look is unchanged, just a shade deeper.
 */

object StreamyColors {
    // Dark scheme (Settings → Display → Theme; see StreamyTheme)
    val DarkPaper = Color(0xFF14161A)
    val DarkPaper2 = Color(0xFF1B1E24)     // raised surface (cards)
    val DarkPaper3 = Color(0xFF242830)     // raised surface (buttons)
    val DarkInk = Color(0xFFEDEFF3)
    val DarkInk2 = Color(0xFFA8AEB9)
    val DarkInk3 = Color(0xFF6B7280)        // tertiary / disabled
    val DarkRule = Color(0xFF2A2E36)

    val OnAir = Color(0xFFDC2626)           // broadcast tally red (JokoUI red-600 / error)
    val OnAirDim = Color(0xFF7A1A14)        // idle / outline state of red (dark theme)
    val Live = Color(0xFF16A34A)            // live signal green (JokoUI green-600 / success)
    val LiveDim = Color(0xFF0F5C36)
    val Warn = Color(0xFFB45309)            // amber-700 — hint text (amber-600 was 3.2:1 on white)

    // JokoUI light scale (slate neutrals + lime primary)
    val JokoPrimary = Color(0xFF4D7C0F)     // lime-700 — primary fills (white text 5:1), links
    val JokoPrimaryDark = Color(0xFF3F6212) // lime-800 — pressed / strong tint text
    val JokoPrimarySoft = Color(0xFFECFCCB) // lime-100 — soft badge / active toggle fill
    val JokoPrimaryInk = Color(0xFF3F6212)  // lime-800 — text on soft / tinted lime fills (≥6:1)

    // Dark-scheme lime (same hue as light, shifted for contrast on dark surfaces)
    val JokoPrimaryOnDark = Color(0xFFA3E635)   // lime-400
    val JokoPrimaryDeep = Color(0xFF1A2E05)     // lime-950 — text on lime-400
    val JokoPrimaryDim = Color(0xFF365314)      // lime-900 — dark soft fill
    val JokoPrimaryPale = Color(0xFFD9F99D)     // lime-200 — text on dark soft fill

    // Light (JokoUI daylight — slate page, white cards; background is never shiny white)
    val LightPaper = Color(0xFFF8FAFC)      // slate-50 — app background (bg-[#f8fafc])
    val LightPaper2 = Color(0xFFFFFFFF)     // white — cards (bg-card) pop off the slate page
    val LightPaper3 = Color(0xFFF1F5F9)     // slate-100 — muted fills (bg-gray-100 / bg-muted)
    val LightInk = Color(0xFF0F172A)        // slate-900 — headings / body (text-foreground)
    val LightInk2 = Color(0xFF475569)       // slate-600 — secondary copy (text-muted)
    val LightInk3 = Color(0xFF64748B)       // slate-500 — placeholders / tertiary (slate-400 was 2.6:1)
    val LightRule = Color(0xFFE2E8F0)       // slate-200 — card borders (border-border)
}

// Primary is lime like the light scheme (red would turn every Start/Save into a destructive-
// looking action); red stays reserved for on-air / error.
private val StreamyDarkColors = darkColorScheme(
    primary = StreamyColors.JokoPrimaryOnDark,
    onPrimary = StreamyColors.JokoPrimaryDeep,
    primaryContainer = StreamyColors.JokoPrimaryDim,
    onPrimaryContainer = StreamyColors.JokoPrimaryPale,
    secondary = StreamyColors.Live,
    onSecondary = Color.Black,
    secondaryContainer = StreamyColors.LiveDim,
    onSecondaryContainer = StreamyColors.Live,
    tertiary = Color(0xFFFBBF24),                   // amber-400 — readable on dark
    onTertiary = Color(0xFF451A03),                 // amber-950
    tertiaryContainer = Color(0xFF78350F),          // amber-900 — warning soft fills
    onTertiaryContainer = Color(0xFFFDE68A),        // amber-200
    background = StreamyColors.DarkPaper,
    onBackground = StreamyColors.DarkInk,
    surface = StreamyColors.DarkPaper2,
    onSurface = StreamyColors.DarkInk,
    surfaceVariant = StreamyColors.DarkPaper3,
    onSurfaceVariant = StreamyColors.DarkInk2,
    // Set explicitly like the light scheme: M3's defaults for these roles are the baseline
    // purple-tinted greys, which would show up on cards, menus and the nav bar.
    surfaceContainerLowest = StreamyColors.DarkPaper,
    surfaceContainerLow = StreamyColors.DarkPaper2,
    surfaceContainer = StreamyColors.DarkPaper2,
    surfaceContainerHigh = StreamyColors.DarkPaper3,
    surfaceContainerHighest = StreamyColors.DarkRule,
    surfaceDim = StreamyColors.DarkPaper,
    surfaceBright = StreamyColors.DarkPaper3,
    outline = StreamyColors.DarkRule,
    outlineVariant = StreamyColors.DarkInk3,
    inverseSurface = StreamyColors.DarkInk,
    inverseOnSurface = StreamyColors.DarkPaper,
    inversePrimary = StreamyColors.JokoPrimary,
    scrim = Color.Black,
    error = StreamyColors.OnAir,
    onError = Color.White,
    errorContainer = StreamyColors.OnAirDim,
    onErrorContainer = Color(0xFFFECACA),           // red-200
)

private val StreamyLightColors = lightColorScheme(
    primary = StreamyColors.JokoPrimary,            // lime-700 — primary actions
    onPrimary = Color.White,
    primaryContainer = StreamyColors.JokoPrimarySoft, // lime-100 — soft fills
    onPrimaryContainer = StreamyColors.JokoPrimaryInk, // lime-800 — text on soft fills
    secondary = StreamyColors.Live,                 // green-600 — live state
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCFCE7),         // green-100 — selected-tab pill
    onSecondaryContainer = Color(0xFF166534),       // green-800
    tertiary = StreamyColors.Warn,                  // amber-700 — hints
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),          // amber-100 — warning soft fills
    onTertiaryContainer = Color(0xFF92400E),        // amber-800
    error = StreamyColors.OnAir,                    // red-600 — stop / destructive / errors
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),             // red-100
    onErrorContainer = Color(0xFF991B1B),           // red-800
    background = StreamyColors.LightPaper,          // slate-50 — page, never white
    onBackground = StreamyColors.LightInk,
    surface = StreamyColors.LightPaper2,            // white — cards (bg-card)
    onSurface = StreamyColors.LightInk,
    surfaceVariant = StreamyColors.LightPaper3,     // slate-100 — muted fills
    onSurfaceVariant = StreamyColors.LightInk2,
    surfaceContainerLowest = StreamyColors.LightPaper2,
    surfaceContainerLow = StreamyColors.LightPaper,
    surfaceContainer = StreamyColors.LightPaper3,
    surfaceContainerHigh = StreamyColors.LightPaper2,
    surfaceContainerHighest = StreamyColors.LightRule,
    surfaceDim = StreamyColors.LightPaper,
    surfaceBright = StreamyColors.LightPaper2,
    outline = StreamyColors.LightRule,              // slate-200 — card borders
    outlineVariant = StreamyColors.LightInk3,       // slate-500 — placeholders / disabled text
    inverseSurface = Color(0xFF0F172A),              // slate-900 — snackbars/toasts
    inverseOnSurface = Color(0xFFF8FAFC),
    inversePrimary = Color(0xFFA3E635),              // lime-400 — readable on dark
    scrim = Color(0xFF0F172A),
)

// ---- Typography ----
// JokoUI ships Poppins (font-sans); the app has no bundled font yet, so the platform
// sans is the stand-in for headings/body and monospace keeps the technical readout voice
// (dB labels, bitrates, state pills). Labels stay tracked-out — that is the console voice.

object StreamyType {
    val Mono = FontFamily.Monospace
    val Sans = FontFamily.SansSerif
    // Unique rounded geometric broadcast display font (Righteous, SIL OFL 1.1) for the wordmark.
    val Brand = FontFamily(Font(R.font.righteous, FontWeight.Normal))
}

private val StreamyTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Black,
        fontSize = 57.sp,
        lineHeight = 64.sp,
        letterSpacing = (-1).sp,
    ),
    displayMedium = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Black,
        fontSize = 42.sp,
        lineHeight = 48.sp,
        letterSpacing = (-0.5).sp,
    ),
    displaySmall = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = StreamyType.Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = StreamyType.Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = StreamyType.Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.4.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.8.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = StreamyType.Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = StreamyType.Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.2.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = StreamyType.Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.2.sp,   // tracking-heavy mono labels = the "console" voice
    ),
    labelMedium = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.0.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = StreamyType.Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 0.8.sp,
    ),
)

// ---- Shapes ----
// JokoUI card language: `rounded-xl` (12dp) cards, `rounded-lg` (8dp) controls,
// `rounded-full` pills. M3 mapped: large cards, medium/small controls, extraSmall chips.
// extraSmall = 6dp (NOT 50): M3 DropdownMenu/side sheets pick extraSmall, and a 50% pill
// ovals the menu panel and clips item text at the corners. Pills stay explicit at call sites.

private val StreamyShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
)

@Composable
fun StreamyTheme(
    darkTheme: Boolean = false,   // daylight-first default; the caller resolves the user's ThemeMode
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) StreamyDarkColors else StreamyLightColors
    MaterialTheme(
        colorScheme = colors,
        typography = StreamyTypography,
        shapes = StreamyShapes,
        content = content,
    )
}
