package com.genlauncher.moddl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.genlauncher.moddl.data.download.TaskState
import com.genlauncher.moddl.data.download.TaskStatus

/**
 * Shows every download the user has started this session, grouped into Active / Completed /
 * Failed, each driven directly by [DownloadQueueManager][com.genlauncher.moddl.data.download.DownloadQueueManager]
 * -- not a mock of what downloading looks like.
 */
@Composable
fun DownloadManagerScreen(viewModel: CatalogViewModel) {
    val tasks by viewModel.downloadTasks.collectAsState()

    val active = tasks.filter {
        it.status is TaskStatus.Running || it.status is TaskStatus.Paused || it.status is TaskStatus.Queued
    }
    val completed = tasks.filter { it.status is TaskStatus.Completed }
    val failed = tasks.filter { it.status is TaskStatus.Failed }

    if (tasks.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "No downloads yet.\nStart one from a mod's page.",
                color = Color.White.copy(alpha = 0.8f),
            )
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
        if (active.isNotEmpty()) {
            item { SectionHeader("Active Downloads (${active.size})") }
            items(active, key = { it.task.id }) { DownloadTaskCard(it, viewModel) }
        }
        if (completed.isNotEmpty()) {
            item { SectionHeader("Completed") }
            items(completed, key = { it.task.id }) { DownloadTaskCard(it, viewModel) }
        }
        if (failed.isNotEmpty()) {
            item { SectionHeader("Failed") }
            items(failed, key = { it.task.id }) { DownloadTaskCard(it, viewModel) }
        }
        if (completed.isNotEmpty() || failed.isNotEmpty()) {
            item {
                TextButton(onClick = { viewModel.clearFinishedDownloads() }) {
                    Text("Clear completed & failed")
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun DownloadTaskCard(state: TaskState, viewModel: CatalogViewModel) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            AsyncImage(
                model = state.task.imageUrl,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
            )
            Column(Modifier.padding(start = 12.dp).fillMaxWidth()) {
                Text(
                    state.task.modDisplayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    state.task.sectionLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                )

                when (val status = state.status) {
                    is TaskStatus.Queued -> Text("Queued…", color = Color.White.copy(alpha = 0.8f))

                    is TaskStatus.Running -> {
                        val fraction = if (status.total != null && status.total > 0) {
                            (status.bytes.toFloat() / status.total.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = fraction,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "${mb(status.bytes)} / ${if (status.total != null) mb(status.total) else "?"} MB" +
                                    " (${status.filesDone}/${status.filesTotal} files)",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                            Text(
                                "${"%.1f".format(status.bytesPerSecond / 1024 / 1024)} MB/s",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                        Row(Modifier.padding(top = 4.dp)) {
                            IconButton(onClick = { viewModel.pauseDownload(state.task.id) }) {
                                Icon(Icons.Default.Pause, contentDescription = "Pause", tint = Color.White)
                            }
                            IconButton(onClick = { viewModel.cancelDownload(state.task.id) }) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel", tint = Color.White)
                            }
                        }
                    }

                    is TaskStatus.Paused -> {
                        val fraction = if (status.total != null && status.total > 0) {
                            (status.bytes.toFloat() / status.total.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = fraction,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            color = Color.Gray,
                        )
                        Text(
                            "Paused — ${mb(status.bytes)} / ${if (status.total != null) mb(status.total) else "?"} MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.8f),
                        )
                        Row(Modifier.padding(top = 4.dp)) {
                            IconButton(onClick = { viewModel.resumeDownload(state.task.id) }) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Resume", tint = Color.White)
                            }
                            IconButton(onClick = { viewModel.cancelDownload(state.task.id) }) {
                                Icon(Icons.Default.Close, contentDescription = "Cancel", tint = Color.White)
                            }
                        }
                    }

                    is TaskStatus.Completed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            " Saved to \"${status.folder}\"",
                            color = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }

                    is TaskStatus.Failed -> Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                " ${status.message}",
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                        TextButton(onClick = { viewModel.resumeDownload(state.task.id) }) {
                            Text("Retry")
                        }
                    }
                }
            }
        }
    }
}

private fun mb(bytes: Long): Long = bytes / 1024 / 1024
