package dev.bluehouse.bada.hypershare.share

import android.net.Uri
import dev.bluehouse.bada.BuildConfig
import java.security.SecureRandom

object ShareLinkGenerator {
    private const val ID_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private const val RANDOM_PART_LEN = 14
    private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{4,128}$")
    private val random = SecureRandom()

    fun newShareId(): String {
        val sb = StringBuilder(RANDOM_PART_LEN + 3).append("hs_")
        repeat(RANDOM_PART_LEN) {
            sb.append(ID_ALPHABET[random.nextInt(ID_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun buildWebUrl(shareId: String): String {
        val base = BuildConfig.HYPERSHARE_WEB_BASE_URL.trim().trimEnd('/')
        return "$base/$shareId"
    }

    fun buildAppDeepLink(shareId: String): String = "hypershare://s/$shareId"

    fun extractShareId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null

        if (VALID_ID_REGEX.matches(trimmed)) {
            return trimmed
        }

        val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val segments = parsed.pathSegments.filter { it.isNotBlank() }
        val candidate =
            when {
                parsed.scheme == "hypershare" && parsed.host == "s" && segments.isNotEmpty() -> segments.first()
                segments.size >= 2 && segments[segments.size - 2] == "s" -> segments.last()
                segments.isNotEmpty() -> segments.last()
                else -> null
            }
        return candidate?.takeIf { VALID_ID_REGEX.matches(it) }
    }
}
