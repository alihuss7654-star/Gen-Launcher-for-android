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
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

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

    private fun parseListObjectsV2(xml: String, stripPrefix: String): ListPage {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isXIncludeAware = false
            setExpandEntityReferences(false)
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val contents = doc.getElementsByTagName("Contents")
        val result = mutableListOf<ModFileInfo>()
        for (i in 0 until contents.length) {
            val el = contents.item(i) as Element
            val key = el.textOf("Key") ?: continue
            val size = el.textOf("Size")?.toLongOrNull() ?: 0L
            val etag = el.textOf("ETag")?.trim('"') ?: ""
            val relativeName = if (key.startsWith(stripPrefix)) key.removePrefix(stripPrefix) else key
            // S3 folder-marker objects end in '/'; they are not downloadable files.
            if (relativeName.isNotBlank() && !relativeName.endsWith("/")) {
                result += ModFileInfo(fileName = relativeName, eTag = etag, size = size)
            }
        }
        return ListPage(
            files = result,
            isTruncated = doc.getElementsByTagName("IsTruncated").item(0)?.textContent
                ?.trim()?.equals("true", ignoreCase = true) == true,
            nextContinuationToken = doc.getElementsByTagName("NextContinuationToken")
                .item(0)?.textContent?.takeIf { it.isNotBlank() },
        )
    }

    private fun Element.textOf(tag: String): String? =
        getElementsByTagName(tag).item(0)?.textContent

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
