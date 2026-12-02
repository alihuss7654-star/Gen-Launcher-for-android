package com.genlauncher.moddl.data.download

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadLinkParserTest {

    @Test
    fun preservesAlreadyCanonicalOneDriveDownloadUrl() {
        val input = "https://onedrive.live.com/download?cid=ABC&resid=ABC%21123&authkey=KEY"
        assertEquals(input, DownloadLinkParser.parseDownloadLink(input))
    }

    @Test
    fun convertsLegacyOneDriveIdToResid() {
        val input = "https://onedrive.live.com/?cid=ABC&id=ABC%21123&authkey=KEY"
        val result = DownloadLinkParser.parseDownloadLink(input)

        assertEquals("https://onedrive.live.com/download", result.substringBefore('?'))
        val query = result.substringAfter('?').split('&').associate {
            it.substringBefore('=') to it.substringAfter('=', "")
        }
        assertEquals("ABC", query["cid"])
        assertEquals("ABC%21123", query["resid"])
        assertEquals("KEY", query["authkey"])
    }

    @Test
    fun leavesIncompleteOneDriveLinksUntouched() {
        val input = "https://onedrive.live.com/?cid=ABC&authkey=KEY"
        assertEquals(input, DownloadLinkParser.parseDownloadLink(input))
    }

    @Test
    fun filenameStarKeepsLiteralPlusSign() {
        assertEquals(
            "A+B.zip",
            FileNameSanitizer.parseContentDisposition("attachment; filename*=UTF-8''A+B.zip"),
        )
    }

    @Test
    fun enablesDropboxDirectDownload() {
        val input = "https://www.dropbox.com/s/example/archive.zip?dl=0"
        assertEquals(
            "https://www.dropbox.com/s/example/archive.zip?dl=1",
            DownloadLinkParser.parseDownloadLink(input),
        )
    }
}
