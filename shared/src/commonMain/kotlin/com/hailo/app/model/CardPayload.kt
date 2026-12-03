package com.hailo.app.model

import com.hailo.app.crypto.EventCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val CARD_BLACK: Long = 0xFF06040AL
const val CARD_WHITE: Long = 0xFFFFFFFFL
const val CARD_PURPLE: Long = 0xFFD500FFL

@Serializable
data class CardPayload(
    val userId: Long,
    val fullName: String,
    val courseOrRole: String,
    val skills: List<String>,
    val bio: String,
    val socialLink: String,
    val timestamp: Long,
    val sessionToken: String,
    val accentColor: Long = CARD_BLACK,
)

private val cardJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun CardPayload.toJson(): String = cardJson.encodeToString(CardPayload.serializer(), this)

fun cardFromJson(s: String): CardPayload =
    cardJson.decodeFromString(CardPayload.serializer(), EventCrypto.decryptAtRest(s))

/**
 * Strict https://-only link sanitizer.
 * Returns "" for blank input, normalized "https://..." for valid HTTPS URLs, or null for unsafe/invalid URLs.
 */
fun sanitizeHttpsLink(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
    val normalized = when {
        trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
        "://" in trimmed -> return null // rejects http://, file://, intent://, etc.
        ":" in trimmed.substringBefore("/") -> return null // rejects javascript:, data:, tel:, etc.
        else -> "https://$trimmed"
    }
    val host = normalized.removePrefix("https://").substringBefore("/").substringBefore("?").substringBefore("#")
    if (host.isEmpty() || "." !in host || host.startsWith(".") || host.endsWith(".") || ".." in host) {
        return null
    }
    return normalized
}
