package com.genlauncher.moddl.data.download

import android.content.Context
import android.net.Uri
import com.genlauncher.moddl.data.model.ModManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a single download in the queue is for -- enough to start/restart it and to show it in the UI. */
data class DownloadTask(
    val id: String,
    val modDisplayName: String,
    val sectionLabel: String,
    val imageUrl: String?,
    val manifest: ModManifest,
    val destinationTree: Uri,
    val folderName: String,
)

sealed class TaskStatus {
    object Queued : TaskStatus()
    data class Running(
        val fileName: String,
        val bytes: Long,
        val total: Long?,
        val filesDone: Int,
        val filesTotal: Int,
        val bytesPerSecond: Double,
    ) : TaskStatus()

    /** A deliberate stop, not a failure -- the partial file on disk is left exactly as-is. */
    data class Paused(val bytes: Long, val total: Long?) : TaskStatus()
    data class Completed(val folder: String) : TaskStatus()
    data class Failed(val message: String) : TaskStatus()
}

data class TaskState(val task: DownloadTask, val status: TaskStatus)

/**
 * Tracks every download the user has started, so more than one can run at a time and a
 * dedicated "Download Manager" screen can show them all (active/completed/failed), independent
 * of whichever screen the user is currently looking at.
 *
 * This does not change how a single download actually happens -- it still calls the same
 * [DownloadManager.download], unmodified. "Pause" is real, not cosmetic: it cancels the
 * in-flight coroutine but leaves whatever was already flushed to disk in place; "Resume" simply
 * calls [DownloadManager.download] again with the same parameters, and the existing
 * `Range`/`Content-Range` resume logic in `DownloadManager` (unchanged by this file) picks up
 * from those bytes exactly like it already does when the app is killed and relaunched mid-download.
 * There is no separate "pause" concept inside the download engine, because none was needed --
 * stop-and-restart-from-partial already is pause-and-resume.
 *
 * A process-lifetime singleton (rather than something scoped to a ViewModel) so a download
 * keeps running, and keeps being visible in the Download Manager screen, across navigation and
 * configuration changes -- the same fire-and-forget behavior single-download mode already had.
 */
object DownloadQueueManager {
    private lateinit var downloadManager: DownloadManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableMapOf<String, Job>()

    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    val tasks: StateFlow<List<TaskState>> = _tasks.asStateFlow()

    fun init(context: Context) {
        if (!::downloadManager.isInitialized) {
            downloadManager = DownloadManager(context.applicationContext)
        }
    }

    fun taskId(modDisplayName: String, manifest: ModManifest): String =
        "$modDisplayName|${manifest.sourceUrl}"

    /** Starts a new download, or resumes one that was paused/failed with the same id. */
    fun enqueue(task: DownloadTask) {
        setStatus(task, TaskStatus.Queued)
        start(task)
    }

    fun pause(id: String) {
        jobs[id]?.cancel()
        jobs.remove(id)
        val current = _tasks.value.find { it.task.id == id } ?: return
        val running = current.status as? TaskStatus.Running ?: return
        updateStatus(id, TaskStatus.Paused(running.bytes, running.total))
    }

    fun resume(id: String) {
        val current = _tasks.value.find { it.task.id == id } ?: return
        start(current.task)
    }

    fun cancel(id: String) {
        jobs[id]?.cancel()
        jobs.remove(id)
        _tasks.value = _tasks.value.filterNot { it.task.id == id }
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filterNot {
            it.status is TaskStatus.Completed || it.status is TaskStatus.Failed
        }
    }

    private fun start(task: DownloadTask) {
        jobs[task.id]?.cancel()
        setStatus(task, TaskStatus.Running("", 0, null, 0, 0, 0.0))

        var lastBytes = 0L
        var lastTimestamp = System.currentTimeMillis()

        jobs[task.id] = scope.launch {
            try {
                downloadManager.download(task.manifest, task.destinationTree, task.folderName).collect { event ->
                    when (event) {
                        is DownloadEvent.Progress -> {
                            val now = System.currentTimeMillis()
                            val elapsedSeconds = (now - lastTimestamp) / 1000.0
                            val speed = if (elapsedSeconds > 0.2) {
                                ((event.bytesRead - lastBytes) / elapsedSeconds).coerceAtLeast(0.0)
                            } else {
                                (currentStatus(task.id) as? TaskStatus.Running)?.bytesPerSecond ?: 0.0
                            }
                            if (elapsedSeconds > 0.2) {
                                lastBytes = event.bytesRead
                                lastTimestamp = now
                            }
                            updateStatus(
                                task.id,
                                TaskStatus.Running(
                                    fileName = event.currentFile,
                                    bytes = event.bytesRead,
                                    total = event.totalBytes,
                                    filesDone = event.filesDone,
                                    filesTotal = event.filesTotal,
                                    bytesPerSecond = speed,
                                ),
                            )
                        }

                        is DownloadEvent.ChecksumRetry -> Unit // keep showing last known progress
                        is DownloadEvent.Done -> updateStatus(task.id, TaskStatus.Completed(event.destinationFolderName))
                        is DownloadEvent.Failed -> updateStatus(task.id, TaskStatus.Failed(event.message))
                    }
                }
            } catch (e: CancellationException) {
                // Expected for pause()/cancel(); those callers already set the status they want.
                throw e
            } catch (e: Exception) {
                updateStatus(task.id, TaskStatus.Failed(e.message ?: "Download failed"))
            } finally {
                jobs.remove(task.id)
            }
        }
    }

    private fun currentStatus(id: String): TaskStatus? = _tasks.value.find { it.task.id == id }?.status

    private fun setStatus(task: DownloadTask, status: TaskStatus) {
        val existing = _tasks.value
        _tasks.value = if (existing.any { it.task.id == task.id }) {
            existing.map { if (it.task.id == task.id) TaskState(task, status) else it }
        } else {
            existing + TaskState(task, status)
        }
    }

    private fun updateStatus(id: String, status: TaskStatus) {
        _tasks.value = _tasks.value.map { if (it.task.id == id) it.copy(status = status) else it }
    }
}
