package com.hailo.app.cloud

import com.hailo.app.crypto.EventCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

@Serializable
private data class RemoteEventRow(
    val code: String,
    val name: String,
    val secret_key: String? = null,
)

class AndroidEventAuthClient : EventAuthClient {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun resolveEvent(rawCode: String): VerifiedEvent {
        val fallback = offlineVerifiedEvent(rawCode)
        if (!SupabaseConfig.isConfigured) return fallback

        return withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(fallback.code, "UTF-8")
                val endpoint = "${SupabaseConfig.URL.trimEnd('/')}/rest/v1/events" +
                    "?code=eq.$encoded&select=code,name,secret_key&limit=1"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4_000
                    readTimeout = 4_000
                    setRequestProperty("apikey", SupabaseConfig.ANON_KEY)
                    if (!SupabaseConfig.ANON_KEY.startsWith("sb_")) {
                        setRequestProperty("Authorization", "Bearer ${SupabaseConfig.ANON_KEY}")
                    }
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching fallback
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val rows = json.decodeFromString<List<RemoteEventRow>>(body)
                    val row = rows.firstOrNull() ?: return@runCatching fallback
                    val cleanCode = row.code.trim().uppercase()
                    val secret = row.secret_key?.trim()?.takeIf { it.isNotEmpty() } ?: cleanCode
                    VerifiedEvent(
                        code = cleanCode,
                        eventHash = EventCrypto.eventHash(secret),
                        name = row.name.ifBlank { fallback.name },
                        eventSecret = secret,
                        verifiedOnline = true,
                    )
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(fallback)
        }
    }
}
