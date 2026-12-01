package com.genlauncher.moddl.data.remote

import com.genlauncher.moddl.data.model.CatalogEndpoints
import com.genlauncher.moddl.data.model.CatalogMod
import com.genlauncher.moddl.data.model.GameEdition
import com.genlauncher.moddl.data.model.ModIndexEntry
import com.genlauncher.moddl.data.model.ModManifest
import com.genlauncher.moddl.data.yaml.CatalogYaml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Re-implements GenLauncherNet.HttpHandlers.GitHubMainDataReader against the same public URLs:
 * fetch the master index, then fetch every mod's manifest (+ its patches/addons), all over plain
 * HTTPS GET with no auth -- exactly what the original desktop client does.
 */
class CatalogRepository(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val requestSemaphore = Semaphore(permits = 8)

    private suspend fun fetchText(url: String): String = requestSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                // The real client identifies itself the same way (HttpHandlers/GitHubMainDataReader.cs);
                // GitHub raw doesn't require it, but we keep parity with the original protocol.
                .header("User-Agent", "GenLauncherModDL/0.1 (Android; unofficial mod-browser prototype)")
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
                resp.body?.string() ?: throw IOException("Empty body for $url")
            }
        }
    }

    suspend fun fetchIndex(edition: GameEdition): List<ModIndexEntry> {
        val url = when (edition) {
            GameEdition.ZERO_HOUR -> CatalogEndpoints.ZERO_HOUR_INDEX
            GameEdition.GENERALS -> CatalogEndpoints.GENERALS_INDEX
        }
        val text = fetchText(url)
        return CatalogYaml.parseIndex(text, edition)
    }

    suspend fun fetchManifest(url: String): ModManifest? = try {
        CatalogYaml.parseManifest(fetchText(url), sourceUrl = url)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // A deleted repository, transient HTTP error, or malformed community YAML must not
        // make the entire catalog unavailable. The index row remains visible as a fallback.
        null
    }

    /**
     * Resolves one index row's main manifest plus every patch/addon manifest, concurrently.
     * Mirrors DownloadModData() + ReadAddonsForMod() in GitHubMainDataReader.cs.
     */
    suspend fun resolveMod(entry: ModIndexEntry): CatalogMod = coroutineScope {
        val mainDeferred = async { fetchManifest(entry.modLink) }
        val patchesDeferred = entry.modPatches.map { url -> async { fetchManifest(url) } }
        val addonsDeferred = entry.modAddons.map { url -> async { fetchManifest(url) } }

        CatalogMod(
            index = entry,
            main = mainDeferred.await(),
            patches = patchesDeferred.mapNotNull { it.await() },
            addons = addonsDeferred.mapNotNull { it.await() },
        )
    }

    /** Full catalog for one game edition: index + every mod's resolved manifest, in parallel. */
    suspend fun loadCatalog(edition: GameEdition): List<CatalogMod> = coroutineScope {
        val index = fetchIndex(edition)
        index.map { entry -> async { resolveMod(entry) } }.map { it.await() }
    }
}
