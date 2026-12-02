package com.genlauncher.moddl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * Card colors with an EXPLICIT content color.
 *
 * `surface.copy(alpha = ..)` doesn't match any scheme color, so Material can't derive the matching
 * "on" color and text silently falls back to the default (black) -- which is what made titles and
 * versions nearly unreadable on the dark cards. Always set contentColor explicitly.
 */
@Composable
fun modCardColors(alpha: Float = 0.94f): CardColors = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = alpha),
    contentColor = MaterialTheme.colorScheme.onSurface,
)

/** Secondary text color (version, source...) that still keeps >= 4.5:1 contrast on the cards. */
@Composable
fun secondaryTextColor(): Color = MaterialTheme.colorScheme.onSurfaceVariant

/**
 * Mod banner shown in full: [ContentScale.Fit] inside a fixed-ratio dark frame, so the logo is
 * never cut off at the sides (Crop was chopping "GENERALS" into "NERA"). The letterbox color is
 * opaque so the busy faction background never bleeds through.
 */
@Composable
fun ModBanner(
    imageUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 16f / 9f,
) {
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .background(Color(0xFF0A0A0A)),
        contentAlignment = Alignment.Center,
    ) {
        if (imageUrl.isNullOrBlank()) {
            Text(
                contentDescription.orEmpty(),
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 3,
            )
        } else {
            AsyncImage(
                model = imageUrl,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio),
                contentScale = ContentScale.Fit,
            )
        }
    }
}
