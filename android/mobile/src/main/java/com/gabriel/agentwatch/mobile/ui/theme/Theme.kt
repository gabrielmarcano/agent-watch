package com.gabriel.agentwatch.mobile.ui.theme

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabriel.agentwatch.mobile.R

/*
 * The phone's own look: a messenger's palette, light and dark, with the system palette
 * (dynamic colour) on Android 12+ (docs/phases/7-android-ux.md § 9). The watch keeps its
 * fixed dark palette: on a tiny screen its colours carry status meaning. What the phone
 * copies from the watch is the information, not the colours (ARCHITECTURE.md §4b).
 *
 * The status colours are the one exception to dynamic colour: they carry meaning, so they
 * stay ours, in a light and a dark variant, and the status word always travels with them.
 */

// Fixed Light palette seeded from Agent Watch's sky-blue brand (#0B57D0) using MD3 tonal surface
// containers so Fixed and Dynamic Color themes share identical semantic roles (ADR-0001).
private val LightColors = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF4E6075),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD6E3F7),
    onSecondaryContainer = Color(0xFF0F1D2C),
    tertiary = Color(0xFF68548E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEBDCFF),
    onTertiaryContainer = Color(0xFF230F46),
    background = Color(0xFFF8F9FC),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF8F9FC),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE1E6EE),
    onSurfaceVariant = Color(0xFF44474E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F4F8),
    surfaceContainer = Color(0xFFECEEF4),
    surfaceContainerHigh = Color(0xFFE5E8F0),
    surfaceContainerHighest = Color(0xFFDFE3EB),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

// Fixed Dark palette seeded from Agent Watch's sky-blue brand (#8AB4F8) using MD3 tonal surface
// containers (ADR-0001).
private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF002F65),
    primaryContainer = Color(0xFF133C64),
    onPrimaryContainer = Color(0xFFD2E4FF),
    secondary = Color(0xFFB7C8DB),
    onSecondary = Color(0xFF213243),
    secondaryContainer = Color(0xFF36485B),
    onSecondaryContainer = Color(0xFFD4E4F7),
    tertiary = Color(0xFFD3BCE5),
    onTertiary = Color(0xFF382649),
    tertiaryContainer = Color(0xFF503C60),
    onTertiaryContainer = Color(0xFFEFDBFF),
    background = Color(0xFF111418),
    onBackground = Color(0xFFE1E2E8),
    surface = Color(0xFF111418),
    onSurface = Color(0xFFE1E2E8),
    surfaceVariant = Color(0xFF272B30),
    onSurfaceVariant = Color(0xFFC3C7CF),
    surfaceContainerLowest = Color(0xFF0B0F13),
    surfaceContainerLow = Color(0xFF181C20),
    surfaceContainer = Color(0xFF1C2024),
    surfaceContainerHigh = Color(0xFF272B30),
    surfaceContainerHighest = Color(0xFF32363B),
    outline = Color(0xFF8D9199),
    outlineVariant = Color(0xFF42474E),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC)
)

/** Whether the app is in its dark scheme. The status colours pick their variant with it. */
val LocalIsDarkTheme = staticCompositionLocalOf { true }

/** Whether Android 12+ Material You Dynamic Color is actively supplying the active colorScheme. */
val LocalIsDynamicColor = staticCompositionLocalOf { false }

/** The phone's own theme settings (dynamic colour, light or dark). The Settings screen writes them. */
val LocalThemePrefs = staticCompositionLocalOf<ThemePrefs> {
    error("ThemePrefs not provided; wrap the app in AgentWatchMobileTheme")
}

/** Rounder than the default: a messenger's shapes, with roomy pills and cards. */
private val AgentWatchShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** The default Material 3 type scale, with the body a touch larger: the phone is read at arm's length. */
private val AgentWatchTypography = Typography().let { base ->
    base.copy(
        bodyLarge = base.bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp),
        labelLarge = base.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp)
    )
}

/**
 * The phone's theme: the system palette when the owner wants it (Android 12+), ours otherwise,
 * following the system's light/dark setting.
 *
 * The expressive motion scheme of Material 3 is still internal in Material 3 1.4.0; it arrives with
 * the AGP 9 / Compose 1.12 change (docs/phases/7-android-ux.md § 1).
 */
@Composable
fun AgentWatchMobileTheme(
    themePrefs: ThemePrefs = rememberThemePrefs(),
    content: @Composable () -> Unit
) {
    val dark = when (themePrefs.themeMode) {
        ThemePrefs.MODE_LIGHT -> false
        ThemePrefs.MODE_DARK -> true
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val dynamicActive = themePrefs.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme: ColorScheme = when {
        dynamicActive ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(
        LocalIsDarkTheme provides dark,
        LocalIsDynamicColor provides dynamicActive,
        LocalThemePrefs provides themePrefs
    ) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = AgentWatchShapes,
            typography = AgentWatchTypography,
            content = content
        )
    }
}

/** MD3 conversation canvas role: lowest container in dark, mid container in light (ADR-0001). */
@Composable
fun chatCanvasColor(): Color = if (LocalIsDarkTheme.current) {
    MaterialTheme.colorScheme.surfaceContainerLowest
} else {
    MaterialTheme.colorScheme.surfaceContainer
}

/** MD3 incoming agent bubble role: contrasts cleanly against [chatCanvasColor] in any palette. */
@Composable
fun agentBubbleColor(): Color = if (LocalIsDarkTheme.current) {
    MaterialTheme.colorScheme.surfaceContainerHigh
} else {
    MaterialTheme.colorScheme.surfaceContainerLowest
}

/**
 * Incoming peer-agent bubble role: tints [agentBubbleColor] with the active scheme's `tertiary`
 * hue so peer messages stand out from both the chat's own agent and the owner's `primaryContainer`
 * while keeping dark/light luminance anchored for `onSurface` and `tertiary` readability (avoids
 * bright pastel `tertiaryContainer` blowouts on warm Material You dynamic dark wallpapers).
 */
@Composable
fun peerBubbleColor(): Color {
    val fraction = if (LocalIsDarkTheme.current) 0.18f else 0.12f
    return lerp(agentBubbleColor(), MaterialTheme.colorScheme.tertiary, fraction)
}

/**
 * MD3 nested card role inside an agent bubble (table rows, code blocks): steps down to
 * `surfaceContainerLow` (darker inset in dark mode, soft tinted inset in light mode) so nested
 * blocks stay clearly distinct from [agentBubbleColor] in both Dynamic Color and Fixed palettes.
 */
@Composable
fun bubbleNestedCardColor(): Color = MaterialTheme.colorScheme.surfaceContainerLow

/**
 * How a herdr status looks everywhere: word and colours. The colour is never the only signal, and
 * the word doubles as the colour's content description.
 */
@Immutable
data class StatusStyle(
    @param:StringRes val label: Int,
    /** The accent for the status dot. */
    val accent: Color,
    /** The row container; only `blocked` stands out. */
    val container: Color
)

@Composable
fun statusStyle(status: String): StatusStyle {
    val dark = LocalIsDarkTheme.current
    return when (status) {
        "blocked" -> StatusStyle(
            R.string.status_blocked,
            accent = if (dark) Color(0xFFFFC857) else Color(0xFF8A5000),
            container = if (dark) Color(0xFF4A3800) else Color(0xFFFFE8B0)
        )
        "done" -> StatusStyle(
            R.string.status_done,
            accent = if (dark) Color(0xFF86DBA5) else Color(0xFF146C2E),
            container = Color.Transparent
        )
        "working" -> StatusStyle(
            R.string.status_working,
            accent = if (dark) Color(0xFF9ECAFF) else Color(0xFF0B57D0),
            container = Color.Transparent
        )
        "idle" -> StatusStyle(
            R.string.status_idle,
            accent = if (dark) Color(0xFFA5ACB4) else Color(0xFF5F6B72),
            container = Color.Transparent
        )
        else -> StatusStyle(
            R.string.status_unknown,
            accent = if (dark) Color(0xFFA5ACB4) else Color(0xFF5F6B72),
            container = Color.Transparent
        )
    }
}

/** The warning accent (the blocked status colour): for the states that need attention. */
@Composable
fun warningAccent(): Color = statusStyle("blocked").accent
