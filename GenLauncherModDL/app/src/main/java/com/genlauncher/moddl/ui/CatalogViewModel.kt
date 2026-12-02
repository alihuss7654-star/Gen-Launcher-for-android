package com.genlauncher.moddl.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.genlauncher.moddl.data.download.DownloadQueueManager
import com.genlauncher.moddl.data.download.DownloadTask
import com.genlauncher.moddl.data.download.TaskState
import com.genlauncher.moddl.data.model.CatalogMod
import com.genlauncher.moddl.data.model.GameEdition
import com.genlauncher.moddl.data.model.ModManifest
import com.genlauncher.moddl.data.remote.CatalogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CatalogUiState(
    val isLoading: Boolean = false,
    val edition: GameEdition = GameEdition.ZERO_HOUR,
    val mods: List<CatalogMod> = emptyList(),
    val query: String = "",
    val error: String? = null,
) {
    val filtered: List<CatalogMod>
        get() = if (query.isBlank()) mods else mods.filter {
            it.displayName.contains(query, ignoreCase = true)
        }
}

class CatalogViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CatalogRepository()

    private var catalogLoadJob: Job? = null

    private val _state = MutableStateFlow(CatalogUiState())
    val state: StateFlow<CatalogUiState> = _state.asStateFlow()

    /** All downloads ever started this session -- queued/running/paused/completed/failed. */
    val downloadTasks: StateFlow<List<TaskState>> = DownloadQueueManager.tasks

    init {
        DownloadQueueManager.init(application)
        load(GameEdition.ZERO_HOUR)
    }

    fun load(edition: GameEdition) {
        _state.value = _state.value.copy(isLoading = true, edition = edition, error = null)
        catalogLoadJob?.cancel()
        catalogLoadJob = viewModelScope.launch {
            try {
                val mods = repository.loadCatalog(edition)
                _state.value = _state.value.copy(isLoading = false, mods = mods)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(isLoading = false, error = e.message ?: "Failed to load catalog")
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.value = _state.value.copy(query = query)
    }

    fun startDownload(
        manifest: ModManifest,
        modDisplayName: String,
        destinationTree: Uri,
        sectionLabel: String,
        imageUrl: String?,
    ) {
        val folderName = buildString {
            append(modDisplayName.filterNot { it == '/' || it == '\\' })
            manifest.version?.let { append('/').append(it.filterNot { c -> c == '/' || c == '\\' }) }
        }
        val task = DownloadTask(
            id = DownloadQueueManager.taskId(modDisplayName, manifest),
            modDisplayName = modDisplayName,
            sectionLabel = sectionLabel,
            imageUrl = imageUrl,
            manifest = manifest,
            destinationTree = destinationTree,
            folderName = folderName,
        )
        DownloadQueueManager.enqueue(task)
    }

    fun pauseDownload(id: String) = DownloadQueueManager.pause(id)
    fun resumeDownload(id: String) = DownloadQueueManager.resume(id)
    fun cancelDownload(id: String) = DownloadQueueManager.cancel(id)
    fun clearFinishedDownloads() = DownloadQueueManager.clearFinished()
    fun taskIdFor(manifest: ModManifest, modDisplayName: String): String =
        DownloadQueueManager.taskId(modDisplayName, manifest)
}
