package com.genlauncher.moddl.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale

@Composable
fun ThemePickerDialog(current: AppFaction, onSelect: (AppFaction) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Appearance") },
        text = {
            Column {
                AppFaction.entries.forEach { faction ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = faction == current,
                                onClick = { onSelect(faction) },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = faction == current, onClick = { onSelect(faction) })
                        Spacer(Modifier.size(8.dp))
                        Image(
                            painter = painterResource(faction.backgroundRes),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape),
                        )
                        Spacer(Modifier.size(12.dp))
                        Column {
                            Text(faction.shortLabel, style = MaterialTheme.typography.titleMedium)
                            Text(
                                when (faction) {
                                    AppFaction.USA -> "Technical, military, clean"
                                    AppFaction.CNA -> "Industrial, aggressive, strong"
                                    AppFaction.GLA -> "Desert, rugged, field-ready"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}
