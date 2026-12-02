package com.genlauncher.moddl.data.remote

import com.genlauncher.moddl.data.model.ModFileInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * S3 ListObjectsV2 client compatible with MinIO and AWS Signature Version 4.
 * The endpoint may be supplied either as "host:port" or as a complete URL.
 */
object GenLauncherDefaultS3Credentials {
    const val ACCESS_KEY = "S58TYR9ISEZV8PBP8QG1"
    const val SECRET_KEY = "b2RU1oqVU5toJRnb4gODrXX8sBSgoLcHRX6qPWxj"
}

class MinioListObjectsClient(
    private val client: OkHttpClient = OkHttpClient(),
) {
    /**
     * The original desktop client constructs its Minio client as
     * `new MinioClient(S3HostLink, accessKey, secretKey)` with no `.WithSSL()` call -- and the
     * Minio .NET SDK (every version a project this age would use) defaults to a *plain HTTP*
     * connection unless SSL is explicitly opted into. So the literal `host:port` from a
     * manifest's S3HostLink (e.g. "gen.insave.ovh:9000") is a raw MinIO API port the upstream
     * client talks to over HTTP -- it is NOT the public, TLS-terminated vhost (that's a
     * *different*, port-less host the per-file GETs use; see `downloadHost` in
     * DownloadManager.kt). Defaulting [useHttps] to true, as a previous version of this function
     * did, sends a TLS ClientHello to a port that only speaks plain HTTP, which fails exactly as
     * "Unable to parse TLS packet header" -- the bug report that led to this fix.
     *
     * [useHttps] now defaults to `false` to match that real-world behavior, but since a modder
     * could in principle have their own bucket genuinely behind TLS on that port, this still
     * falls back to the opposite scheme once if the first attempt fails in a way that looks like
     * a scheme mismatch (TLS handshake error against a plain port, or a connection refusal
     * against a TLS-only one), rather than hard-failing on a wrong guess.
     */
    suspend fun listObjects(
        hostAndPort: String,
        bucket: String,
        prefix: String,
        accessKey: String,
        secretKey: String,
        useHttps: Boolean = false,
    ): List<ModFileInfo> {
        return try {
            listObjectsOnce(hostAndPort, bucket, prefix, accessKey, secretKey, useHttps)
        } catch (e: IOException) {
            if (!looksLikeSchemeMismatch(e)) throw e
            try {
                listObjectsOnce(hostAndPort, bucket, prefix, accessKey, secretKey, !useHttps)
            } catch (@Suppress("UNUSED_PARAMETER") fallbackError: IOException) {
                // Neither scheme worked -- surface the *original* attempt's error, since that's
                // the one matching the manifest's/caller's intended scheme.
                throw e
            }
        }
    }

    private fun looksLikeSchemeMismatch(e: IOException): Boolean {
        val text = (e.message ?: "") + (e.cause?.message ?: "") + e.javaClass.name
        return text.contains("SSL", ignoreCase = true) ||
            text.contains("TLS", ignoreCase = true) ||
            text.contains("Connection refused", ignoreCase = true) ||
            text.contains("unexpected end of stream", ignoreCase = true)
    }

    private suspend fun listObjectsOnce(
        hostAndPort: String,
        bucket: String,
        prefix: String,
        accessKey: String,
        secretKey: String,
        useHttps: Boolean,
    ): List<ModFileInfo> = withContext(Dispatchers.IO) {
        val endpoint = parseEndpoint(hostAndPort, useHttps)
        val normalizedPrefix = prefix.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val region = "us-east-1"
        val allFiles = mutableListOf<ModFileInfo>()
        val seenTokens = mutableSetOf<String>()
        var continuationToken: String? = null

        do {
            val amzDate = amzDateNow()
            val dateStamp = amzDate.substring(0, 8)
            val payloadHash = sha256Hex(ByteArray(0))
            val queryParameters = mutableListOf("list-type" to "2", "prefix" to normalizedPrefix)
            continuationToken?.let { queryParameters += "continuation-token" to it }

            // SigV4 requires RFC 3986 encoding and lexicographically sorted encoded query pairs.
            val canonicalQuery = queryParameters
                .map { percentEncode(it.first) to percentEncode(it.second) }
                .sortedWith(compareBy<Pair<String, String>>({ it.first }, { it.second }))
                .joinToString("&") { "${it.first}=${it.second}" }

            val canonicalUri = "/${percentEncode(bucket)}"
            val hostHeader = canonicalHostHeader(endpoint)
            val canonicalHeaders =
                "host:$hostHeader\nx-amz-content-sha256:$payloadHash\nx-amz-date:$amzDate\n"
            val signedHeaders = "host;x-amz-content-sha256;x-amz-date"
            val canonicalRequest = listOf(
                "GET", canonicalUri, canonicalQuery, canonicalHeaders, signedHeaders, payloadHash,
            ).joinToString("\n")

            val credentialScope = "$dateStamp/$region/s3/aws4_request"
            val stringToSign = listOf(
                "AWS4-HMAC-SHA256",
                amzDate,
                credentialScope,
                sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)),
            ).joinToString("\n")

            val signingKey = deriveSigningKey(secretKey, dateStamp, region, "s3")
            val signature = hmacHex(signingKey, stringToSign)
            val authorization = "AWS4-HMAC-SHA256 Credential=$accessKey/$credentialScope, " +
                "SignedHeaders=$signedHeaders, Signature=$signature"

            val url = endpoint.newBuilder()
                .encodedPath(canonicalUri)
                .encodedQuery(canonicalQuery)
                .build()

            val request = Request.Builder()
                .url(url)
                .header("x-amz-date", amzDate)
                .header("x-amz-content-sha256", payloadHash)
                .header("Authorization", authorization)
                .get()
                .build()

            val xml = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val detail = response.body?.string().orEmpty().take(1500)
                    throw IOException("ListObjectsV2 failed: HTTP ${response.code} for $url${if (detail.isBlank()) "" else "\n$detail"}")
                }
                response.body?.string() ?: throw IOException("Empty ListObjectsV2 response")
            }

            val page = parseListObjectsV2(xml, normalizedPrefix)
            allFiles += page.files
            continuationToken = if (page.isTruncated) page.nextContinuationToken else null
            if (page.isTruncated && continuationToken.isNullOrBlank()) {
                throw IOException("S3 returned IsTruncated=true without NextContinuationToken")
            }
            if (continuationToken != null && !seenTokens.add(continuationToken)) {
                throw IOException("S3 returned a repeated continuation token")
            }
        } while (continuationToken != null)

        allFiles
    }

    private data class ListPage(
        val files: List<ModFileInfo>,
        val isTruncated: Boolean,
        val nextContinuationToken: String?,
    )

    /**
     * Parses the ListObjectsV2 XML response with Android's own `XmlPullParser`
     * (`android.util.Xml.newPullParser()`) instead of `javax.xml.parsers.DocumentBuilderFactory`.
     *
     * The previous DOM-based version failed on-device with
     * `This parser does not support specification "Unknown" version "0.0"`: on Android,
     * `DocumentBuilderFactory.newInstance()` resolves its implementation via the JAXP
     * `META-INF/services` provider-discovery mechanism, which is unreliable on Android's
     * classpath (it can pick up or be confused by an unrelated provider entry on a dependency's
     * classpath and resolve to something that isn't Android's built-in parser at all). Android's
     * own `XmlPullParser` is the platform-native, documented way to parse XML and bypasses that
     * provider-discovery path entirely, so it isn't subject to this class of failure.
     *
     * DOCTYPE/external-entity handling: `XmlPullParser`'s pull model never resolves external
     * entities or DTDs in the first place (there is no `setFeature` for
     * `disallow-doctype-decl` / `external-general-entities` because the parser has no such
     * capability to disable), so the equivalent protection the DOM version asked for is
     * preserved implicitly rather than needing to be configured.
     */
    private fun parseListObjectsV2(xml: String, stripPrefix: String): ListPage {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        val result = mutableListOf<ModFileInfo>()
        var isTruncated = false
        var nextContinuationToken: String? = null

        var currentTag: String? = null
        var inContents = false
        var key: String? = null
        var size = 0L
        var etag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name
                    if (currentTag == "Contents") {
                        inContents = true
                        key = null
                        size = 0L
                        etag = ""
                    }
                }

                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        when (currentTag) {
                            "Key" -> if (inContents) key = text
                            "Size" -> if (inContents) size = text.toLongOrNull() ?: 0L
                            "ETag" -> if (inContents) etag = text.trim('"')
                            "IsTruncated" -> isTruncated = text.equals("true", ignoreCase = true)
                            "NextContinuationToken" -> nextContinuationToken = text.takeIf { it.isNotBlank() }
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == "Contents") {
                        inContents = false
                        val finishedKey = key
                        if (finishedKey != null) {
                            val relativeName = if (finishedKey.startsWith(stripPrefix)) {
                                finishedKey.removePrefix(stripPrefix)
                            } else {
                                finishedKey
                            }
                            // S3 folder-marker objects end in '/'; they are not downloadable files.
                            if (relativeName.isNotBlank() && !relativeName.endsWith("/")) {
                                result += ModFileInfo(fileName = relativeName, eTag = etag, size = size)
                            }
                        }
                    }
                    currentTag = null
                }
            }
            eventType = parser.next()
        }

        return ListPage(
            files = result,
            isTruncated = isTruncated,
            nextContinuationToken = nextContinuationToken,
        )
    }

    private fun parseEndpoint(hostAndPort: String, useHttps: Boolean): HttpUrl {
        val raw = hostAndPort.trim().trimEnd('/')
        val candidate = if ("://" in raw) raw else "${if (useHttps) "https" else "http"}://$raw"
        val parsed = candidate.toHttpUrlOrNull()
            ?: throw IOException("Invalid S3HostLink: $hostAndPort")
        return parsed.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .build()
    }

    private fun canonicalHostHeader(url: HttpUrl): String {
        val host = if (url.host.contains(':')) "[${url.host}]" else url.host
        val defaultPort = if (url.isHttps) 443 else 80
        return if (url.port == defaultPort) host else "$host:${url.port}"
    }

    /** AWS SigV4 uses RFC 3986 unreserved characters only: ALPHA / DIGIT / "-" / "." / "_" / "~". */
    private fun percentEncode(value: String): String {
        val hex = "0123456789ABCDEF"
        return buildString {
            value.toByteArray(Charsets.UTF_8).forEach { byte ->
                val b = byte.toInt() and 0xff
                val unreserved = (b in 0x41..0x5a) || (b in 0x61..0x7a) ||
                    (b in 0x30..0x39) || b == 0x2d || b == 0x2e || b == 0x5f || b == 0x7e
                if (unreserved) append(b.toChar()) else {
                    append('%')
                    append(hex[b ushr 4])
                    append(hex[b and 0x0f])
                }
            }
        }
    }

    private fun amzDateNow(): String {
        val fmt = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun hmacSha256(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    private fun hmacHex(key: ByteArray, data: String): String = hmacSha256(key, data).toHex()

    private fun deriveSigningKey(secretKey: String, dateStamp: String, region: String, service: String): ByteArray {
        val kDate = hmacSha256("AWS4$secretKey".toByteArray(Charsets.UTF_8), dateStamp)
        val kRegion = hmacSha256(kDate, region)
        val kService = hmacSha256(kRegion, service)
        return hmacSha256(kService, "aws4_request")
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
