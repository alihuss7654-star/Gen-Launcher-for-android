package com.genlauncher.moddl.data.download

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Rewrites common share-page URLs into the direct-download forms used by GenLauncher.
 * Unknown or incomplete OneDrive URL shapes are left untouched rather than being rebuilt
 * into a URL containing missing query parameters.
 */
object DownloadLinkParser {

    fun parseDownloadLink(link: String): String {
        val parsed = link.toHttpUrlOrNull() ?: return link
        return when {
            parsed.host.equals("www.dropbox.com", ignoreCase = true) ||
                parsed.host.equals("dropbox.com", ignoreCase = true) -> {
                if (parsed.queryParameter("dl") == "0") {
                    parsed.newBuilder().setQueryParameter("dl", "1").build().toString()
                } else link
            }
            parsed.host.equals("onedrive.live.com", ignoreCase = true) -> handleOneDriveLink(parsed)
            else -> link
        }
    }

    private fun handleOneDriveLink(url: okhttp3.HttpUrl): String {
        val path = url.encodedPath
        // These are already direct-download URLs; don't discard parameters or rebuild them.
        if (path.equals("/download", ignoreCase = true)) return url.toString()

        val downloadPath = path.replace("embed", "download", ignoreCase = true)
        if (downloadPath != path) {
            return url.newBuilder().encodedPath(downloadPath).build().toString()
        }

        // Older share links use id=; newer canonical download links use resid=.
        val cid = url.queryParameter("cid") ?: return url.toString()
        val resid = url.queryParameter("resid")
            ?: url.queryParameter("id")
            ?: return url.toString()

        return url.newBuilder()
            .encodedPath("/download")
            .query(null)
            .addQueryParameter("cid", cid)
            .addQueryParameter("resid", resid)
            .apply {
                url.queryParameter("authkey")?.let { addQueryParameter("authkey", it) }
            }
            .build()
            .toString()
    }
}
