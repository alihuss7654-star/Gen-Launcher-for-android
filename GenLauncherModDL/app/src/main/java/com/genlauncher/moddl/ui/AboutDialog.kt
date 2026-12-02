package com.genlauncher.moddl.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The exact copy the user supplied for "What is this?". */
@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("What is GenLauncher Mods?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "GenLauncher Mods (Unofficial) is an AI-assisted Android adaptation of the " +
                        "GenLauncher mod browsing and downloading experience.\n\n" +
                        "Its purpose is to make Command & Conquer: Generals and Zero Hour " +
                        "modifications available directly on Android, especially mods distributed " +
                        "through GenLauncher that are often unavailable on platforms such as ModDB.",
                )
                Text(
                    "\nWhat can you do?",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    "• Browse Generals and Zero Hour modifications.\n" +
                        "• Explore mod versions, patches, and add-ons.\n" +
                        "• Download mod files directly to your device.\n" +
                        "• Discover modifications from the GenLauncher ecosystem.",
                )
                Text(
                    "\nImportant Notice",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    "This is an unofficial, community-oriented project. It is not affiliated with " +
                        "or endorsed by the original GenLauncher developers or Electronic Arts.\n\n" +
                        "Command & Conquer and its associated trademarks belong to their respective " +
                        "owners.\n\n" +
                        "Built with AI-assisted development, for the C&C modding community.",
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
