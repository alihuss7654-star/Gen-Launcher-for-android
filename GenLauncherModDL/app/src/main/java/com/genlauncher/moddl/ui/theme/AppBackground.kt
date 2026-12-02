package com.genlauncher.moddl.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource

/**
 * Paints the selected faction's 16:9 background behind [content], cropped (never stretched) to
 * fill the screen, with a dark scrim so text and controls on top stay readable -- the user's
 * requirement was explicit that decoration must never come at the cost of legibility.
 *
 * [ContentScale.Crop] keeps the image's own aspect ratio and crops the overflow rather than
 * squashing a landscape photo into a portrait screen.
 */
@Composable
fun AppBackground(faction: AppFaction, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(faction.backgroundRes),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f)),
        )
        content()
    }
}
