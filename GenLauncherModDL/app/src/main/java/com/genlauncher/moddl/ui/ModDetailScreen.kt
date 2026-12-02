package com.genlauncher.moddl.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.genlauncher.moddl.data.download.TaskStatus
import com.genlauncher.moddl.data.model.CatalogMod
import com.genlauncher.moddl.data.model.ModManifest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModDetailScreen(
    mod: CatalogMod,
    viewModel: CatalogViewModel,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(mod.displayName) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                ),
            )
        },
        containerColor = Color.Transparent,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Pinned above everything else: stays on screen no matter which section (main mod,
            // a patch, an addon) the user is looking at below -- the user's explicit complaint
            // about the previous screen was that the mod's image disappeared entirely.
            AsyncImage(
                model = mod.imageUrl,
                contentDescription = mod.displayName,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                contentScale = ContentScale.Crop,
            )

            LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                item {
                    mod.main?.let { manifest ->
                        InfoSection(viewModel, "Main modification", mod.displayName, mod.imageUrl, manifest)
                    }
                }
                items(mod.patches) { patch ->
                    InfoSection(viewModel, "Patch", mod.displayName, mod.imageUrl, patch)
                }
                items(mod.addons) { addon ->
                    InfoSection(viewModel, "Addon", mod.displayName, mod.imageUrl, addon)
                }
            }
        }
    }
}

@Composable
private fun InfoSection(
    viewModel: CatalogViewModel,
    sectionLabel: String,
    modDisplayName: String,
    imageUrl: String?,
    manifest: ModManifest,
) {
    var pendingDownload by remember { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null && pendingDownload) {
            viewModel.startDownload(manifest, modDisplayName, uri, sectionLabel, imageUrl)
        }
        pendingDownload = false
    }

    val taskId = viewModel.taskIdFor(manifest, modDisplayName)
    val tasks by viewModel.downloadTasks.collectAsState()
    val status = tasks.find { it.task.id == taskId }?.status

    Card(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(sectionLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(manifest.name, style = MaterialTheme.typography.titleMedium)
            manifest.version?.let { Text("Version $it") }
            manifest.networkInfo?.let { Text(it) }
            Text(
                if (manifest.usesS3Backend) "Source: self-hosted S3 bucket (${manifest.s3BucketName})"
                else "Source: direct link",
                style = MaterialTheme.typography.bodySmall,
            )

            when (status) {
                null, is TaskStatus.Failed -> {
                    if (status is TaskStatus.Failed) {
                        Text(
                            "Download failed: ${status.message}",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Button(
                        onClick = {
                            pendingDownload = true
                            folderPicker.launch(null)
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(if (status is TaskStatus.Failed) "Retry" else "Download") }
                }

                is TaskStatus.Queued -> Text("Queued…", Modifier.padding(top = 8.dp))

                is TaskStatus.Running -> Column(Modifier.padding(top = 8.dp)) {
                    val fraction = if (status.total != null && status.total > 0) {
                        (status.bytes.toFloat() / status.total.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    Text("Downloading (${status.filesDone}/${status.filesTotal} files)")
                    LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
                    Text("${status.bytes / 1024 / 1024} MB / ${(status.total ?: 0) / 1024 / 1024} MB")
                    Row {
                        IconButton(onClick = { viewModel.pauseDownload(taskId) }) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause")
                        }
                        IconButton(onClick = { viewModel.cancelDownload(taskId) }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel")
                        }
                    }
                }

                is TaskStatus.Paused -> Column(Modifier.padding(top = 8.dp)) {
                    Text("Paused")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { viewModel.resumeDownload(taskId) }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume")
                        }
                        IconButton(onClick = { viewModel.cancelDownload(taskId) }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel")
                        }
                    }
                }

                is TaskStatus.Completed -> Text(
                    "Done — saved under \"${status.folder}\" in the folder you selected.",
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
