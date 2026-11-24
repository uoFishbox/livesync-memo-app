package com.example.task_app

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup

internal const val SNS_THUMBNAIL_HOST = "sns-preview.invalid"
private const val MAX_URL_LENGTH = 4096
private const val MAX_HTML_BYTES = 256L * 1024
private const val MAX_THUMBNAIL_BYTES = 2L * 1024 * 1024
private const val MAX_REDIRECTS = 3
private const val MAX_CACHED_PREVIEWS = 256
private val redirectCodes = setOf(301, 302, 303, 307, 308)
private val imageTypes = setOf("image/avif", "image/gif", "image/jpeg", "image/png", "image/webp")
private val localSuffixes = listOf(".localhost", ".local", ".internal", ".invalid", ".home.arpa")

// The post retains its own link destination. Automatic requests use a separate HTTPS URL.
internal fun snsPreviewLink(destination: String): HttpUrl? {
    if (destination.length > MAX_URL_LENGTH) return null
    return destination.toHttpUrlOrNull()?.takeIf { url ->
        val host = url.host.trimEnd('.')
        val suffix = host.substringAfterLast('.')
        url.username.isEmpty() && url.password.isEmpty() &&
            '.' in host && suffix.firstOrNull()?.isLetter() == true &&
            localSuffixes.none(host::endsWith)
    }
}

private fun HttpUrl.previewRequestUrl(): HttpUrl =
    newBuilder().scheme("https").fragment(null).build()

internal fun InetAddress.isPublicPreviewAddress(): Boolean {
    if (isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress) {
        return false
    }
    val bytes = address
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    val third = bytes[2].toInt() and 0xff
    return if (bytes.size == 4) {
        // Exclude shared, reserved, benchmark and documentation ranges.
        first in 1..223 &&
            !(first == 100 && second in 64..127) &&
            !(first == 192 && (second == 0 && third in listOf(0, 2) || second == 88 && third == 99)) &&
            !(first == 198 && (second in 18..19 || second == 51 && third == 100)) &&
            !(first == 203 && second == 0 && third == 113)
    } else {
        // Limit IPv6 to global unicast and exclude transition and special-use ranges.
        first in 0x20..0x3f &&
            !(first == 0x20 && (second == 2 || second == 1 &&
                (third < 2 || third == 0x0d && bytes[3].toInt() and 0xff == 0xb8))) &&
            !(first == 0x3f && second == 0xff)
    }
}

internal data class SnsLinkPreview(
    val title: String?,
    val description: String?,
    val siteName: String,
    val image: HttpUrl?,
)

internal fun parseSnsLinkPreview(html: ByteArray, charset: String?, page: HttpUrl): SnsLinkPreview? {
    val document = Jsoup.parse(html.inputStream(), charset, page.toString())
    val head = document.head()
    val metadata = mutableMapOf<String, String>()
    for (tag in head.select("meta[content]")) {
        val content = tag.attr("content").trim()
        if (content.isEmpty()) continue
        for (attribute in listOf("property", "name")) {
            val name = tag.attr(attribute).trim().lowercase()
            if (name.isNotEmpty()) metadata.putIfAbsent(name, content)
        }
    }
    val title = metadata["og:title"] ?: metadata["twitter:title"] ?: document.title().takeIf { it.isNotBlank() }
    val description = metadata["og:description"] ?: metadata["twitter:description"] ?: metadata["description"]
    if (title == null && description == null) return null
    val image = sequenceOf("og:image:secure_url", "og:image", "og:image:url", "twitter:image")
        .mapNotNull { key -> metadata[key]?.let(page::resolve) }
        .mapNotNull { snsPreviewLink(it.toString()) }
        .firstOrNull()
    return SnsLinkPreview(
        title = title?.take(300),
        description = description?.take(500),
        siteName = (metadata["og:site_name"] ?: page.host).take(150),
        image = image,
    )
}

internal class SnsLinkThumbnail(val mimeType: String, val bytes: ByteArray)

internal object SnsLinkPreviews {
    private data class Cached(val preview: SnsLinkPreview?, val expiresAt: Long)

    private val lock = Any()
    private val cache = LinkedHashMap<HttpUrl, Cached>(16, 0.75f, true)
    private val pending = mutableMapOf<HttpUrl, Deferred<SnsLinkPreview?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(4)
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                Dns.SYSTEM.lookup(hostname).filter(InetAddress::isPublicPreviewAddress)
                    .ifEmpty { throw UnknownHostException(hostname) }
        })
        .followRedirects(false)
        .callTimeout(6, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    fun cached(links: Set<HttpUrl>): Map<HttpUrl, SnsLinkPreview?> = synchronized(lock) {
        buildMap {
            for (link in links) {
                findCached(link.previewRequestUrl())?.let { put(link, it.preview) }
            }
        }
    }

    suspend fun get(link: HttpUrl): SnsLinkPreview? {
        val url = link.previewRequestUrl()
        val request = synchronized(lock) {
            findCached(url)?.let { return it.preview }
            pending.getOrPut(url) {
                scope.async {
                    try {
                        val preview = permits.withPermit { fetchPreview(url) }
                        val ttl = TimeUnit.MINUTES.toNanos(if (preview == null) 10 else 60)
                        synchronized(lock) {
                            cache[url] = Cached(preview, System.nanoTime() + ttl)
                            if (cache.size > MAX_CACHED_PREVIEWS) cache.remove(cache.keys.first())
                            Unit
                        }
                        preview
                    } finally {
                        synchronized(lock) {
                            pending.remove(url)
                        }
                    }
                }
            }
        }
        return request.await()
    }

    private fun findCached(url: HttpUrl): Cached? =
        cache[url]?.takeIf { it.expiresAt - System.nanoTime() > 0 }

    fun thumbnail(image: HttpUrl): SnsLinkThumbnail? =
        fetch(image.previewRequestUrl(), "image/*") { response ->
            val body = response.body ?: return@fetch null
            val type = body.contentType() ?: return@fetch null
            val mime = type.type + "/" + type.subtype
            if (mime !in imageTypes || body.contentLength() > MAX_THUMBNAIL_BYTES) return@fetch null
            val source = body.source()
            if (source.request(MAX_THUMBNAIL_BYTES + 1)) return@fetch null
            SnsLinkThumbnail(mime, source.readByteArray())
        }

    private fun fetchPreview(url: HttpUrl): SnsLinkPreview? =
        fetch(url, "text/html, application/xhtml+xml") { response ->
            val body = response.body ?: return@fetch null
            val type = body.contentType()
            if (type != null &&
                !(type.type == "text" && type.subtype == "html" ||
                    type.type == "application" && type.subtype == "xhtml+xml")
            ) return@fetch null
            val source = body.source()
            source.request(MAX_HTML_BYTES)
            val html = source.readByteArray(minOf(source.buffer.size, MAX_HTML_BYTES))
            parseSnsLinkPreview(html, type?.charset()?.name(), response.request.url)
        }

    private fun <T> fetch(start: HttpUrl, accept: String, parse: (Response) -> T?): T? {
        var url = start
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
        return try {
            repeat(MAX_REDIRECTS + 1) {
                if (!url.isHttps || snsPreviewLink(url.toString()) == null) return null
                val request = Request.Builder().url(url).header("Accept", accept).build()
                val call = client.newCall(request)
                call.timeout().deadlineNanoTime(deadline)
                call.execute().use { response ->
                    if (response.isSuccessful) return parse(response)
                    if (response.code !in redirectCodes) return null
                    url = response.header("Location")?.let(url::resolve)?.newBuilder()?.fragment(null)?.build()
                        ?: return null
                }
            }
            null
        } catch (_: IOException) {
            null
        }
    }
}
