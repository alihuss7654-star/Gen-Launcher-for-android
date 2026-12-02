package com.genlauncher.moddl.data.download

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.genlauncher.moddl.data.model.ModFileInfo
import com.genlauncher.moddl.data.model.ModManifest
import com.genlauncher.moddl.data.remote.GenLauncherDefaultS3Credentials
import com.genlauncher.moddl.data.remote.MinioListObjectsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class DownloadEvent {
    data class Progress(
        val currentFile: String,
        val bytesRead: Long,
        val totalBytes: Long?,
        val filesDone: Int,
        val filesTotal: Int,
    ) : DownloadEvent()

    data class ChecksumRetry(val fileName: String) : DownloadEvent()
    data class Done(val destinationFolderName: String) : DownloadEvent()
    data class Failed(val message: String) : DownloadEvent()
}

/**
 * Faithful re-implementation of GenLauncherNet/Updaters/{HttpSingleFileUpdater,S3Updater}.cs,
 * adapted for Android scoped storage: files land under a user-chosen SAF tree instead of a fixed
 * game-install folder, and there is no archive auto-extraction (out of scope for a mod *browser*;
 * see the reverse-engineering report).
 *
 * Both paths:
 *  - resume with an open-ended `Range: bytes=<alreadyWritten>-` request against a partial file,
 *    but append only when a 206 response has the exact requested `Content-Range` start. A 200 is
 *    written from byte zero; a mismatched 206 is discarded and retried without Range;
 *  - report progress via a cold [Flow] so the caller (a ViewModel / foreground Service) can drive
 *    a notification and a progress bar from the same stream;
 *  - are cancelled the normal coroutine way (cancel the collecting job) -- no cancellation flag
 *    needed since OkHttp calls are interrupted on coroutine cancellation when run with
 *    Dispatchers.IO via `use { }` blocks.
 */
class DownloadManager(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        // A number of hosts these downloads actually hit in practice (OneDrive, and some
        // self-hosted MinIO instances fronted by nginx with anti-scraping rules) reject
        // requests whose User-Agent isn't a recognizable browser -- OkHttp's default
        // ("okhttp/4.x") gets blocked outright, often with a plain 403 that never even reaches
        // the real backend (a generic nginx error page rather than a MinIO/S3 XML error, for
        // instance, is a strong sign the block happened at the proxy, not the application).
        // This has nothing to do with request *signing* (User-Agent isn't part of the SigV4
        // signed headers, so adding it doesn't invalidate the S3 listing signature) -- it's
        // purely about not looking like a bot to the server.
        .addInterceptor { chain ->
            val withUa = chain.request().newBuilder()
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36",
                )
                .build()
            chain.proceed(withUa)
        }
        .build(),
    private val minio: MinioListObjectsClient = MinioListObjectsClient(client),
) {
    /**
     * @param destinationTree a SAF tree Uri the user picked via ACTION_OPEN_DOCUMENT_TREE
     *   (Android Compatibility requirement: never the game install directory).
     * @param modFolderName subfolder name under [destinationTree] this version's files go into,
     *   e.g. "Rise Of The Reds/1.87".
     */
    fun download(
        manifest: ModManifest,
        destinationTree: Uri,
        modFolderName: String,
    ): Flow<DownloadEvent> = flow {
        val root = DocumentFile.fromTreeUri(context, destinationTree)
            ?: throw IOException("Selected folder is not accessible")

        if (manifest.usesS3Backend) {
            // Resolve and validate the bucket listing *before* touching the filesystem. A
            // previous version created the mod's destination folder first and only then listed
            // the bucket -- so any failure while listing/parsing the S3 response (a bad host, the
            // XML-parser bug fixed in MinioListObjectsClient, a network error, etc.) left behind
            // an empty, mod-named folder at the chosen destination with nothing in it. Now the
            // folder is only created once we actually have a non-empty, parsed file list destined
            // for it, and if something still goes wrong after that, a folder this call created
            // fresh (not one that already existed, e.g. from a previous partial download) is
            // removed again as long as it ended up empty.
            val files = listS3Files(manifest)
            val alreadyExisted = findExistingDir(root, modFolderName) != null
            val destDir = getOrCreateDir(root, modFolderName)
            try {
                downloadFromS3(manifest, destDir, files)
            } catch (e: Throwable) {
                if (!alreadyExisted) deleteIfEmpty(destDir)
                throw e
            }
        } else {
            val destDir = getOrCreateDir(root, modFolderName)
            downloadSingleFile(manifest, destDir)
        }

        emit(DownloadEvent.Done(modFolderName))
    }.flowOn(Dispatchers.IO)

    // ---------------------------------------------------------------- Path A: direct file ----

    private suspend fun kotlinx.coroutines.flow.FlowCollector<DownloadEvent>.downloadSingleFile(
        manifest: ModManifest,
        destDir: DocumentFile,
    ) {
        val link = manifest.simpleDownloadLink
            ?: throw IOException("No SimpleDownloadLink and no S3 backend on this manifest")
        val url = DownloadLinkParser.parseDownloadLink(link)

        // Mirror HttpSingleFileUpdater.GetFileInfo(), but probe with HEAD first so we don't open a
        // response body at all just to read headers; most direct-download hosts (Dropbox, OneDrive,
        // a plain static file) support it. Falls back to a bodiless GET for the rare host that
        // rejects HEAD (405/501/etc. or a transport error).
        val headResp = runCatching {
            client.newCall(Request.Builder().url(url).head().build()).execute()
        }.getOrNull()

        val probeResp = if (headResp != null && headResp.isSuccessful) {
            headResp
        } else {
            headResp?.close()
            client.newCall(Request.Builder().url(url).build()).execute()
        }

        probeResp.use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} fetching $url")
            val contentType = resp.header("Content-Type")
            val disposition = resp.header("Content-Disposition")
            if (disposition == null && contentType != null &&
                contentType != "application/zip" && contentType != "application/octet-stream"
            ) {
                throw IOException(
                    "Download link is incorrect, please contact the modification creator and try again later.",
                )
            }

            val fileName = FileNameSanitizer.resolveFileName(disposition, url)
            val totalFromProbe = resp.header("Content-Length")?.toLongOrNull()

            var existing = destDir.findFile(fileName)
            var alreadyWritten = existing?.length() ?: 0L

            if (totalFromProbe != null && totalFromProbe > 0 && alreadyWritten == totalFromProbe) {
                return // already fully downloaded
            }
            if (totalFromProbe != null && alreadyWritten > totalFromProbe) {
                existing?.delete()
                existing = null
                alreadyWritten = 0L
            }

            val target = existing ?: destDir.createFile("application/octet-stream", fileName)
                ?: throw IOException("Could not create $fileName in the selected folder")

            val opened = openDownloadResponse(url, alreadyWritten)
            opened.response.use { rangedResp ->
                val effectiveStart = opened.effectiveStart
                val overwrite = opened.overwrite
                val total = parseContentRangeTotal(rangedResp.header("Content-Range"))
                    ?: rangedResp.header("Content-Length")?.toLongOrNull()?.let { it + effectiveStart }
                    ?: totalFromProbe

                val appendMode = if (effectiveStart > 0 && !overwrite) "wa" else "w"
                val out = context.contentResolver.openOutputStream(target.uri, appendMode)
                    ?: throw IOException("Could not open $fileName for writing")

                var written = effectiveStart
                out.use { sink ->
                    rangedResp.body?.byteStream()?.use { source ->
                        val buffer = ByteArray(8 * 1024)
                        var sinceLastEmit = 0
                        while (true) {
                            val read = source.read(buffer)
                            if (read <= 0) break
                            sink.write(buffer, 0, read)
                            written += read
                            sinceLastEmit++
                            if (sinceLastEmit >= 10) {
                                sinceLastEmit = 0
                                emit(DownloadEvent.Progress(fileName, written, total, 0, 1))
                            }
                        }
                    }
                }
                if (total != null && written != total) {
                    throw IOException("Incomplete download for $fileName: received $written of $total bytes")
                }
                emit(DownloadEvent.Progress(fileName, written, total, 1, 1))
            }
        }
    }

    // --------------------------------------------------------------------- Path B: S3/MinIO ---

    /**
     * Performs ListObjectsV2 (with its SigV4 request + XML-response parsing) and returns the
     * validated file list, without touching the local filesystem at all. Split out of
     * [downloadFromS3] so [download] can run this -- and let it fail -- before creating the
     * mod's destination folder.
     */
    private suspend fun listS3Files(manifest: ModManifest): List<ModFileInfo> {
        val host = manifest.s3HostLink ?: throw IOException("Manifest has no S3HostLink")
        val bucket = manifest.s3BucketName ?: throw IOException("Manifest has no S3BucketName")
        val folder = manifest.s3FolderName ?: throw IOException("Manifest has no S3FolderName")

        val accessKey = manifest.s3HostPublicKey?.ifBlank { null } ?: GenLauncherDefaultS3Credentials.ACCESS_KEY
        val secretKey = manifest.s3HostSecretKey?.ifBlank { null } ?: GenLauncherDefaultS3Credentials.SECRET_KEY

        val files: List<ModFileInfo> = minio.listObjects(
            hostAndPort = host,
            bucket = bucket,
            prefix = folder,
            accessKey = accessKey,
            secretKey = secretKey,
        )
        if (files.isEmpty()) throw IOException("S3 listing returned no files for $bucket/$folder")
        return files
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<DownloadEvent>.downloadFromS3(
        manifest: ModManifest,
        destDir: DocumentFile,
        files: List<ModFileInfo>,
    ) {
        val host = manifest.s3HostLink ?: throw IOException("Manifest has no S3HostLink")
        val bucket = manifest.s3BucketName ?: throw IOException("Manifest has no S3BucketName")
        val folder = manifest.s3FolderName ?: throw IOException("Manifest has no S3FolderName")

        val totalSize = files.sumOf { it.size }
        var totalWritten = 0L
        var filesDone = 0

        // S3Updater.cs builds the per-file GET host from S3HostLink.Split(':')[0] -- i.e. it
        // always drops the port and always uses https, even though the *listing* call uses the
        // full host:port endpoint. This is a quirk of the original client, reproduced here.
        val downloadHost = host // buildS3DownloadUrl normalizes this and preserves the upstream host-only download behavior.

        for (fileInfo in files) {
            var attemptsLeft = 3
            var verified = false
            while (!verified && attemptsLeft > 0) {
                attemptsLeft--
                try {
                    val target = getOrCreateNestedFile(destDir, fileInfo.fileName)
                    val alreadyWritten = target.length()

                    if (alreadyWritten == fileInfo.size && fileInfo.size > 0) {
                        val canVerify = Md5.shouldChecksum(fileInfo.fileName) &&
                            Md5.isComparableToMd5(fileInfo.eTag)
                        if (!canVerify || Md5.hex(context.contentResolver, target.uri)
                                .equals(fileInfo.eTag.trim('"'), ignoreCase = true)
                        ) {
                            verified = true
                            continue
                        }
                        // Same-size files can still be corrupt. Remove a checksum mismatch and
                        // retry from byte zero instead of silently accepting the damaged file.
                        target.delete()
                        emit(DownloadEvent.ChecksumRetry(fileInfo.fileName))
                        continue
                    }
                    if (alreadyWritten > fileInfo.size) {
                        target.delete()
                        continue
                    }

                    val url = buildS3DownloadUrl(downloadHost, bucket, folder, fileInfo.fileName)
                    val opened = openDownloadResponse(url, alreadyWritten)
                    opened.response.use { resp ->
                        val effectiveStart = opened.effectiveStart
                        val overwrite = opened.overwrite
                        val appendMode = if (effectiveStart > 0 && !overwrite) "wa" else "w"
                        val out = context.contentResolver.openOutputStream(target.uri, appendMode)
                            ?: throw IOException("Could not open ${fileInfo.fileName} for writing")

                        var written = effectiveStart
                        out.use { sink ->
                            resp.body?.byteStream()?.use { source ->
                                val buffer = ByteArray(8 * 1024)
                                var sinceLastEmit = 0
                                while (true) {
                                    val read = source.read(buffer)
                                    if (read <= 0) break
                                    sink.write(buffer, 0, read)
                                    written += read
                                    sinceLastEmit++
                                    if (sinceLastEmit >= 10) {
                                        sinceLastEmit = 0
                                        emit(
                                            DownloadEvent.Progress(
                                                fileInfo.fileName,
                                                totalWritten + written,
                                                totalSize,
                                                filesDone,
                                                files.size,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val actualSize = target.length()
                    if (actualSize != fileInfo.size) {
                        throw IOException(
                            "Incomplete download for ${fileInfo.fileName}: received $actualSize of ${fileInfo.size} bytes",
                        )
                    }

                    // Mirrors S3Updater.CheckFileSuccessDownload(): only a fixed extension set is
                    // checksummed, and only against a *plain* (non-multipart) ETag -- see
                    // Md5.isComparableToMd5 for why a multipart ETag can't be compared this way.
                    if (Md5.shouldChecksum(fileInfo.fileName) && Md5.isComparableToMd5(fileInfo.eTag)) {
                        val actual = Md5.hex(context.contentResolver, target.uri)
                        if (actual.equals(fileInfo.eTag.trim('"'), ignoreCase = true)) {
                            verified = true
                        } else {
                            emit(DownloadEvent.ChecksumRetry(fileInfo.fileName))
                            target.delete() // corrupt -- don't let the next attempt "resume" onto bad bytes
                        }
                    } else {
                        verified = true
                    }
                } catch (e: IOException) {
                    // A transient network failure mid-stream: whatever was flushed to `target`
                    // before the exception stays on disk, so the next attempt resumes from there
                    // instead of restarting the whole file. Only give up once attempts run out.
                    if (attemptsLeft <= 0) throw e
                }
            }

            if (!verified) throw IOException("Download kept failing for ${fileInfo.fileName}")

            totalWritten += fileInfo.size
            filesDone++
            emit(DownloadEvent.Progress(fileInfo.fileName, totalWritten, totalSize, filesDone, files.size))
        }
    }

    private data class OpenedDownload(
        val response: Response,
        val effectiveStart: Long,
        val overwrite: Boolean,
    )

    /**
     * Opens a download and validates a resume response before allowing append mode.
     * A mismatched/missing Content-Range on a 206 response is not safe to write at offset zero:
     * the body may itself begin at an arbitrary offset. In that case, close it and retry once
     * without Range so the replacement body is guaranteed to start at byte zero.
     */
    private fun openDownloadResponse(url: String, alreadyWritten: Long): OpenedDownload {
        val requestedRange = alreadyWritten > 0L
        fun makeRequest(withRange: Boolean): Request = Request.Builder()
            .url(url)
            .apply { if (withRange) header("Range", "bytes=$alreadyWritten-") }
            .get()
            .build()

        var response = client.newCall(makeRequest(requestedRange)).execute()
        if (response.code != 200 && response.code != 206) {
            val code = response.code
            response.close()
            throw IOException("HTTP $code downloading $url")
        }

        if (!requestedRange) {
            if (response.code == 206) {
                response.close()
                throw IOException("Server returned partial content without a Range request for $url")
            }
            return OpenedDownload(response, 0L, false)
        }

        if (response.code == 206) {
            val actualStart = parseContentRangeStart(response.header("Content-Range"))
            if (actualStart == alreadyWritten) {
                return OpenedDownload(response, alreadyWritten, false)
            }

            // A 206 with an unexpected/missing start cannot be treated as a full file.
            response.close()
            response = client.newCall(makeRequest(withRange = false)).execute()
            if (response.code != 200) {
                val code = response.code
                response.close()
                throw IOException("Could not restart download from byte zero: HTTP $code for $url")
            }
            return OpenedDownload(response, 0L, true)
        }

        // HTTP 200 means the server ignored Range and returned the complete object.
        return OpenedDownload(response, 0L, true)
    }

    private fun parseContentRangeStart(header: String?): Long? =
        header?.let { Regex("""(?i)bytes\s+(\d+)-\d+/(?:\d+|\*)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }

    private fun parseContentRangeTotal(header: String?): Long? =
        header?.let { Regex("""(?i)bytes\s+\d+-\d+/(\d+)""").find(it)?.groupValues?.get(1)?.toLongOrNull() }

    /**
     * The upstream S3 updater downloads from the hostname on HTTPS (without the listing port).
     * Preserve that behavior, but construct the path with encoded path segments so spaces,
     * '#', '?', and non-ASCII characters in object keys cannot corrupt the URL.
     */
    private fun buildS3DownloadUrl(
        hostAndPort: String,
        bucket: String,
        folder: String,
        relativeFileName: String,
    ): String {
        val rawHost = hostAndPort.trim().let {
            if ("://" in it) it else "https://$it"
        }
        val parsed = rawHost.toHttpUrlOrNull()
            ?: throw IOException("Invalid S3HostLink: $hostAndPort")
        val segments = buildList {
            add(bucket)
            addAll(folder.trim('/').split('/').filter { it.isNotBlank() })
            addAll(relativeFileName.split('/').filter { it.isNotBlank() })
        }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." || '\\' in it }) {
            throw IOException("Unsafe S3 object path: $relativeFileName")
        }
        val builder = HttpUrl.Builder()
            .scheme("https")
            .host(parsed.host)
        segments.forEach { builder.addPathSegment(it) }
        return builder.build().toString()
    }

    // ------------------------------------------------------------------------------- helpers ---

    /** Looks up [path] under [parent] without creating anything; `null` if any segment is missing. */
    private fun findExistingDir(parent: DocumentFile, path: String): DocumentFile? {
        var dir = parent
        for (rawSegment in path.split('/').filter { it.isNotBlank() }) {
            val segment = FileNameSanitizer.sanitize(rawSegment, fallback = "download")
            dir = dir.findFile(segment)?.takeIf { it.isDirectory } ?: return null
        }
        return dir
    }

    /** Removes [dir] if it has nothing in it. Never removes a non-empty folder. */
    private fun deleteIfEmpty(dir: DocumentFile) {
        runCatching {
            if (dir.listFiles().isEmpty()) dir.delete()
        }
    }

    private fun getOrCreateDir(parent: DocumentFile, path: String): DocumentFile {
        var dir = parent
        for (rawSegment in path.split('/').filter { it.isNotBlank() }) {
            if (rawSegment == "." || rawSegment == ".." || '\\' in rawSegment) {
                throw IOException("Unsafe destination folder path")
            }
            val segment = FileNameSanitizer.sanitize(rawSegment, fallback = "download")
            dir = dir.findFile(segment)?.takeIf { it.isDirectory }
                ?: dir.createDirectory(segment)
                ?: throw IOException("Could not create folder '$segment'")
        }
        return dir
    }

    /** `fileInfo.fileName` from S3 listing may itself contain '/' (nested folders in the bucket). */
    private fun getOrCreateNestedFile(destDir: DocumentFile, relativePath: String): DocumentFile {
        if (relativePath.startsWith('/') || '\\' in relativePath) {
            throw IOException("Unsafe S3 object path: $relativePath")
        }
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
            throw IOException("Unsafe S3 object path: $relativePath")
        }
        val safeDirectories = segments.dropLast(1).map {
            FileNameSanitizer.sanitize(it, fallback = "folder")
        }
        val dir = if (safeDirectories.isNotEmpty()) {
            getOrCreateDir(destDir, safeDirectories.joinToString("/"))
        } else destDir
        val name = FileNameSanitizer.sanitize(segments.last())
        return dir.findFile(name) ?: dir.createFile("application/octet-stream", name)
            ?: throw IOException("Could not create file '$name'")
    }
}
