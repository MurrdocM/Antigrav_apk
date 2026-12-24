package com.antigravity.remote.webview

import com.antigravity.remote.data.PreferencesManager
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

object UserAgentHelper {
    private const val FALLBACK_CHROME_VERSION = "143.0.0.0"
    private const val FALLBACK_CHROME_MAJOR = "143"
    private val CHROME_VERSION_REGEX = Regex("""Chrome/(\d+\.\d+\.\d+\.\d+)""")
    private val WV_PAREN_REGEX = Regex(""";\s*wv(?=\))""")
    private val WEBVIEW_VERSION_REGEX = Regex("""Version/\d+\.\d+\s+""")

    fun extractChromeVersion(defaultUa: String): String {
        return CHROME_VERSION_REGEX.find(defaultUa)?.groupValues?.get(1) ?: FALLBACK_CHROME_VERSION
    }

    fun extractChromeMajor(fullVersion: String): String {
        val major = fullVersion.substringBefore('.')
        return if (major.isNotEmpty() && major.all { it.isDigit() }) major else FALLBACK_CHROME_MAJOR
    }

    fun buildMobileUserAgent(defaultUa: String): String {
        return defaultUa
            .replace(WV_PAREN_REGEX, "")
            .replace("; wv", "")
            .replace(WEBVIEW_VERSION_REGEX, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    fun buildDesktopUserAgent(defaultUa: String): String {
        val chromeVersion = extractChromeVersion(defaultUa)
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
    }
}

object DownloadHelper {
    data class DecodedDataUrl(
        val mimeType: String,
        val bytes: ByteArray
    )

    private val MIME_TO_EXTENSION = mapOf(
        "text/html" to ".html",
        "text/markdown" to ".md",
        "application/json" to ".json",
        "application/pdf" to ".pdf",
        "application/zip" to ".zip",
        "image/png" to ".png",
        "image/jpeg" to ".jpg",
        "image/svg+xml" to ".svg",
        "text/plain" to ".txt"
    )

    private val CONTENT_DISPOSITION_UTF8_REGEX = Regex("""filename\*\s*=\s*UTF-8''([^;\r\n]+)""", RegexOption.IGNORE_CASE)
    private val CONTENT_DISPOSITION_REGEX = Regex("""filename\s*=\s*"?([^";\r\n]+)"?""", RegexOption.IGNORE_CASE)
    private val CONTROL_AND_SEP_REGEX = Regex("""[\\/\u0000-\u001F\u007F]+""")

    fun decodeDataUrl(dataUrl: String): DecodedDataUrl? {
        if (!dataUrl.startsWith("data:", ignoreCase = true)) return null
        val commaIndex = dataUrl.indexOf(',')
        if (commaIndex == -1) return null

        val header = dataUrl.substring(5, commaIndex).trim()
        val payload = dataUrl.substring(commaIndex + 1)

        val parts = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val isBase64 = parts.any { it.equals("base64", ignoreCase = true) }
        val rawMime = parts.firstOrNull { !it.equals("base64", ignoreCase = true) && it.contains('/') }
        val mimeType = rawMime?.lowercase(Locale.ROOT) ?: "text/plain"

        val bytes = try {
            if (isBase64) {
                Base64.getMimeDecoder().decode(payload)
            } else {
                // RFC 2397 data: URLs treat '+' as a literal plus sign rather than a space.
                val safePayload = payload.replace("+", "%2B")
                URLDecoder.decode(safePayload, StandardCharsets.UTF_8.name())
                    .toByteArray(StandardCharsets.UTF_8)
            }
        } catch (_: Exception) {
            return null
        }

        return DecodedDataUrl(mimeType = mimeType, bytes = bytes)
    }

    fun sanitizeFileName(
        rawName: String?,
        fallbackUrl: String?,
        contentDisposition: String?,
        mimeType: String?
    ): String {
        val candidate = listOfNotNull(
            rawName?.takeIf { it.isNotBlank() },
            extractNameFromContentDisposition(contentDisposition),
            extractNameFromUrl(fallbackUrl)
        ).firstOrNull() ?: "artifact_${System.currentTimeMillis()}"

        val cleaned = candidate
            .trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(CONTROL_AND_SEP_REGEX, "_")
            .trim('.', ' ')
            .ifEmpty { "artifact_${System.currentTimeMillis()}" }

        val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        val desiredExt = normalizedMime?.let { MIME_TO_EXTENSION[it] }

        return if (desiredExt != null) {
            when {
                cleaned.endsWith(".bin", ignoreCase = true) -> {
                    cleaned.dropLast(4) + desiredExt
                }
                !hasFileExtension(cleaned) -> {
                    cleaned + desiredExt
                }
                else -> cleaned
            }
        } else {
            cleaned
        }
    }

    private fun extractNameFromContentDisposition(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        CONTENT_DISPOSITION_UTF8_REGEX.find(contentDisposition)?.groupValues?.get(1)?.let { encoded ->
            return runCatching {
                URLDecoder.decode(encoded.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            }.getOrDefault(encoded)
        }
        return CONTENT_DISPOSITION_REGEX.find(contentDisposition)?.groupValues?.get(1)?.trim()
    }

    private fun extractNameFromUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        if (url.startsWith("data:", ignoreCase = true) || url.startsWith("blob:", ignoreCase = true)) {
            return null
        }
        val withoutQuery = url.substringBefore('#').substringBefore('?')
        val lastSegment = withoutQuery.substringAfterLast('/', "")
        if (lastSegment.isBlank()) return null
        return runCatching {
            URLDecoder.decode(lastSegment.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(lastSegment)
    }

    private fun hasFileExtension(name: String): Boolean {
        val lastDot = name.lastIndexOf('.')
        return lastDot > 0 && lastDot < name.length - 1
    }
}

object FileChooserHelper {
    private val MIME_REGEX = Regex("""^[a-zA-Z0-9!#$&^_.+-]+/[a-zA-Z0-9!#$&^_.+-]+$""")
    private val IMAGE_EXTENSIONS = setOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp")

    fun resolveMimeTypes(acceptTypes: Array<String>?): Pair<String, Array<String>?> {
        val entries = acceptTypes
            ?.flatMap { it.split(',') }
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        if (entries.isEmpty()) return "*/*" to null
        if (entries.any { it == "*/*" || it.startsWith(".") }) return "*/*" to null
        if (entries.any { !MIME_REGEX.matches(it) }) return "*/*" to null

        val distinct = entries.distinct()
        return if (distinct.size == 1) {
            distinct.first() to null
        } else {
            "*/*" to distinct.toTypedArray()
        }
    }

    fun acceptsImages(acceptTypes: Array<String>?): Boolean {
        val entries = acceptTypes
            ?.flatMap { it.split(',') }
            ?.map { it.trim().lowercase(Locale.ROOT) }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        if (entries.isEmpty()) return true
        return entries.any { entry ->
            entry == "*/*" ||
                entry.startsWith("image/") ||
                entry in IMAGE_EXTENSIONS
        }
    }
}

object UrlHelper {
    private val LOCAL_HOST_REGEX = Regex(
        """^(localhost|127\.\d{1,3}\.\d{1,3}\.\d{1,3}|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|172\.(1[6-9]|2\d|3[0-1])\.\d{1,3}\.\d{1,3}|[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)*\.(local|lan|internal|home\.arpa))(:\d+)?(/.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val ANTIGRAVITY_URL_REGEX = Regex(
        """https://antigravity\.google(?:\.com)?(?:/[^\s"'<>]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_PUNCTUATION = setOf('.', ',', ';', ')', ']', '}', '>', '"', '\'')

    fun normalizeInputUrl(
        input: String,
        defaultUrl: String = PreferencesManager.DEFAULT_URL
    ): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return defaultUrl
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return if (LOCAL_HOST_REGEX.matches(trimmed)) {
            "http://$trimmed"
        } else {
            "https://$trimmed"
        }
    }

    fun extractAntigravityDeepLink(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = ANTIGRAVITY_URL_REGEX.find(text)?.value ?: return null
        val cleaned = match.trimEnd { it in TRAILING_PUNCTUATION }
        val lower = cleaned.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("https://antigravity.google/r/") ||
                lower.startsWith("https://antigravity.google/remote") -> {
                "https://antigravity.google.com" + cleaned.substring("https://antigravity.google".length)
            }
            else -> cleaned
        }
    }
}
