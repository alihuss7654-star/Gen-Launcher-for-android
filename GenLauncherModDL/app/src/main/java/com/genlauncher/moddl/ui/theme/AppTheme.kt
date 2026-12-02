package com.genlauncher.moddl.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.genlauncher.moddl.R

/**
 * The three selectable faction themes (user requirement: "Themes and Appearance"). Each one
 * pairs an accent color with a 16:9 background image the user supplied; everything else about
 * the app (data, download logic) is identical across themes.
 */
enum class AppFaction(
    val label: String,
    val shortLabel: String,
    val accent: Color,
    val accentVariant: Color,
    val backgroundRes: Int,
) {
    USA(
        label = "USA",
        shortLabel = "USA 🟦",
        accent = Color(0xFF2979FF),
        accentVariant = Color(0xFF5393FF),
        backgroundRes = R.drawable.bg_usa,
    ),
    CNA(
        label = "CNA",
        shortLabel = "CNA 🟥",
        accent = Color(0xFFE53935),
        accentVariant = Color(0xFFFF6F60),
        backgroundRes = R.drawable.bg_cna,
    ),
    GLA(
        label = "GLA",
        shortLabel = "GLA 🟩",
        accent = Color(0xFF43A047),
        accentVariant = Color(0xFF76D275),
        backgroundRes = R.drawable.bg_gla,
    ),
}

/**
 * All three themes share one dark base (the faction backgrounds are photographic and read best
 * under a dark, slightly translucent UI — see `AppBackground.kt`), differing only in their accent
 * color, so cards, buttons, progress bars, and the bottom nav all pick up the selected faction's
 * color without three separate light/dark palettes to maintain.
 */
@Composable
fun GenLauncherTheme(faction: AppFaction, content: @Composable () -> Unit) {
    val colorScheme = darkColorScheme(
        primary = faction.accent,
        onPrimary = Color.White,
        secondary = faction.accentVariant,
        onSecondary = Color.White,
        tertiary = faction.accentVariant,
        background = Color(0xFF0D0D0D),
        onBackground = Color.White,
        surface = Color(0xFF161616),
        onSurface = Color.White,
        surfaceVariant = Color(0xFF232323),
        onSurfaceVariant = Color(0xFFD8D8D8),
    )
    MaterialTheme(colorScheme = colorScheme, content = content)
}
