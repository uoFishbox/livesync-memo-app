package com.example.task_app

import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnsLinkPreviewsTest {
    private val page = "https://example.com/articles/story".toHttpUrl()

    @Test
    fun parsesOgpAndResolvesThumbnailsAgainstTheFetchedPage() {
        val preview = checkNotNull(parse(
            """
            <title>Fallback</title>
            <meta content='読み方 &amp; 例' property=og:title>
            <meta name=OG:DESCRIPTION content="説明">
            <meta property=og:site_name content="サイト">
            <meta property=og:image content="../thumbnail.png">
            </head><body><meta property=og:title content="Ignore"></body>
            """,
        ))

        assertEquals("読み方 & 例", preview.title)
        assertEquals("説明", preview.description)
        assertEquals("サイト", preview.siteName)
        assertEquals("https://example.com/thumbnail.png", preview.image.toString())
    }

    @Test
    fun fallsBackToHtmlMetadataAndDropsUnsafeThumbnails() {
        val preview = checkNotNull(parse(
            """
            <title>  Page title  </title>
            <meta name=description content="Page description">
            <meta property=og:image content="https://localhost/secret.png">
            """,
        ))

        assertEquals("Page title", preview.title)
        assertEquals("Page description", preview.description)
        assertEquals("example.com", preview.siteName)
        assertNull(preview.image)
        assertNull(parse("""<meta property=og:image content="/thumbnail.png">"""))
    }

    @Test
    fun decodesHtmlDeclaredCharsetAndReadsTwitterMetadata() {
        val html = """
            <meta charset=Shift_JIS>
            <meta name=twitter:title content="投稿">
            <meta name=twitter:image content="//cdn.example.org/image.png">
        """.trimIndent()
        val preview = checkNotNull(parseSnsLinkPreview(html.toByteArray(charset("Shift_JIS")), null, page))

        assertEquals("投稿", preview.title)
        assertEquals("https://cdn.example.org/image.png", preview.image.toString())
    }

    @Test
    fun acceptsOnlyExternalWebLinksForAutomaticPreviewing() {
        for (url in listOf(
            "file:///tmp/notes.md",
            "obsidian://open?vault=notes",
            "https://user:pass@example.com/",
            "https://127.0.0.1/",
            "https://[::1]/",
            "https://printer.local./",
            "https://vault.internal/",
            "https://router.home.arpa/",
        )) {
            assertNull(url, snsPreviewLink(url))
        }
        assertEquals("http://example.org/path#heading", snsPreviewLink("http://example.org/path#heading").toString())
    }

    @Test
    fun rejectsNonPublicDnsResults() {
        for (address in listOf(
            "0.0.0.0", "10.0.0.1", "127.0.0.1", "169.254.169.254", "172.16.0.1", "192.168.0.1",
            "100.64.0.1", "192.0.2.1", "198.18.0.1", "224.0.0.1",
            "::1", "::ffff:127.0.0.1", "fc00::1", "fe80::1", "2001:db8::1", "2002::1",
        )) {
            assertFalse(address, InetAddress.getByName(address).isPublicPreviewAddress())
        }
        assertTrue(InetAddress.getByName("1.1.1.1").isPublicPreviewAddress())
        assertTrue(InetAddress.getByName("2606:4700::1111").isPublicPreviewAddress())
    }

    private fun parse(head: String) =
        parseSnsLinkPreview("<!doctype html><head>$head".toByteArray(), "UTF-8", page)
}
