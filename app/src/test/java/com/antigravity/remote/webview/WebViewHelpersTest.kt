package com.antigravity.remote.webview

import com.antigravity.remote.data.PreferencesManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class WebViewHelpersTest {

    @Test
    fun mobileUserAgent_stripsWebViewMarkers() {
        val rawUa =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8 Build/AP3A.241005.015; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/142.0.7444.50 Mobile Safari/537.36"
        val cleaned = UserAgentHelper.buildMobileUserAgent(rawUa)
        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0"))
        assertTrue(cleaned.contains("Chrome/142.0.7444.50"))
    }

    @Test
    fun desktopUserAgent_usesExtractedChromeVersion() {
        val rawUa =
            "Mozilla/5.0 (Linux; Android 15; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/144.0.7559.12 Mobile Safari/537.36"
        val desktop = UserAgentHelper.buildDesktopUserAgent(rawUa)
        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.7559.12 Safari/537.36",
            desktop
        )
        assertEquals("144", UserAgentHelper.extractChromeMajor("144.0.7559.12"))
    }

    @Test
    fun userAgent_fallsBackWhenChromeVersionMissing() {
        assertEquals("143.0.0.0", UserAgentHelper.extractChromeVersion("CustomAgent/1.0"))
        assertEquals("143", UserAgentHelper.extractChromeMajor("invalid"))
        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36",
            UserAgentHelper.buildDesktopUserAgent("CustomAgent/1.0")
        )
    }

    @Test
    fun decodeDataUrl_decodesBase64Payload() {
        val decoded = DownloadHelper.decodeDataUrl("data:application/json;base64,eyJvayI6dHJ1ZX0=")
        assertNotNull(decoded)
        assertEquals("application/json", decoded!!.mimeType)
        assertEquals("""{"ok":true}""", String(decoded.bytes, StandardCharsets.UTF_8))
    }

    @Test
    fun decodeDataUrl_decodesUrlEncodedPayloadAndPreservesPlus() {
        val decoded = DownloadHelper.decodeDataUrl("data:text/plain;charset=utf-8,1+2=%203%0AOK")
        assertNotNull(decoded)
        assertEquals("text/plain", decoded!!.mimeType)
        assertEquals("1+2= 3\nOK", String(decoded.bytes, StandardCharsets.UTF_8))
    }

    @Test
    fun decodeDataUrl_returnsNullForInvalidInput() {
        assertNull(DownloadHelper.decodeDataUrl("https://antigravity.google.com/file.txt"))
        assertNull(DownloadHelper.decodeDataUrl("data:text/plain"))
    }

    @Test
    fun sanitizeFileName_prioritizesRawNameAndInfersExtension() {
        assertEquals(
            "report.html",
            DownloadHelper.sanitizeFileName("dir/report", null, null, "text/html")
        )
        assertEquals(
            "SKILL.md",
            DownloadHelper.sanitizeFileName("SKILL.bin", null, null, "text/markdown")
        )
        assertEquals(
            "diagram.svg",
            DownloadHelper.sanitizeFileName(null, null, """attachment; filename="diagram.svg"""", "image/svg+xml")
        )
        assertEquals(
            "bundle.zip",
            DownloadHelper.sanitizeFileName(null, "https://example.com/files/bundle.zip?token=1", null, "application/zip")
        )
    }

    @Test
    fun fileChooser_allowsExtensionsViaWildcard() {
        val (primary, extras) = FileChooserHelper.resolveMimeTypes(arrayOf(".md", ".kt", ".zip"))
        assertEquals("*/*", primary)
        assertNull(extras)
    }

    @Test
    fun fileChooser_preservesPureMimeTypes() {
        val (singlePrimary, singleExtras) = FileChooserHelper.resolveMimeTypes(arrayOf("application/pdf"))
        assertEquals("application/pdf", singlePrimary)
        assertNull(singleExtras)

        val (multiPrimary, multiExtras) = FileChooserHelper.resolveMimeTypes(arrayOf("image/png", "image/jpeg"))
        assertEquals("*/*", multiPrimary)
        assertArrayEquals(arrayOf("image/png", "image/jpeg"), multiExtras)
    }

    @Test
    fun fileChooser_detectsImageAcceptance() {
        assertTrue(FileChooserHelper.acceptsImages(null))
        assertTrue(FileChooserHelper.acceptsImages(arrayOf("image/*")))
        assertTrue(FileChooserHelper.acceptsImages(arrayOf(".png", ".md")))
        assertFalse(FileChooserHelper.acceptsImages(arrayOf("application/pdf")))
    }

    @Test
    fun urlHelper_normalizesLocalAndRemoteAddresses() {
        assertEquals(PreferencesManager.DEFAULT_URL, UrlHelper.normalizeInputUrl("   "))
        assertEquals("http://localhost:3000", UrlHelper.normalizeInputUrl("localhost:3000"))
        assertEquals("http://192.168.1.42:8080/app", UrlHelper.normalizeInputUrl("192.168.1.42:8080/app"))
        assertEquals("http://devbox.local:5173", UrlHelper.normalizeInputUrl("devbox.local:5173"))
        assertEquals("https://antigravity.google.com/remote/", UrlHelper.normalizeInputUrl("antigravity.google.com/remote/"))
        assertEquals("https://example.com/test", UrlHelper.normalizeInputUrl("https://example.com/test"))
    }

    @Test
    fun urlHelper_extractsAndRewritesDeepLinks() {
        assertEquals(
            "https://antigravity.google.com/r/abc-123?p=c%2Fconv-1",
            UrlHelper.extractAntigravityDeepLink("Open https://antigravity.google.com/r/abc-123?p=c%2Fconv-1.")
        )
        assertEquals(
            "https://antigravity.google.com/r/host-9?p=c%2F42",
            UrlHelper.extractAntigravityDeepLink("https://antigravity.google/r/host-9?p=c%2F42)")
        )
        assertEquals(
            "https://antigravity.google.com/remote/",
            UrlHelper.extractAntigravityDeepLink("Check https://antigravity.google/remote/, please")
        )
        assertNull(UrlHelper.extractAntigravityDeepLink("Just a regular prompt with no URL"))
    }
}
