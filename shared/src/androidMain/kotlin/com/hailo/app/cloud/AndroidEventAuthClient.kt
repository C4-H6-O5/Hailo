package com.hailo.app.cloud

import android.util.Log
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
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("apikey", SupabaseConfig.ANON_KEY)
                    if (!SupabaseConfig.ANON_KEY.startsWith("sb_")) {
                        setRequestProperty("Authorization", "Bearer ${SupabaseConfig.ANON_KEY}")
                    }
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode !in 200..299) {
                        val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
                        Log.w(TAG, "resolveEvent(${fallback.code}) HTTP ${conn.responseCode}: $err")
                        return@runCatching fallback
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val rows = json.decodeFromString<List<RemoteEventRow>>(body)
                    val row = rows.firstOrNull()
                    if (row == null) {
                        Log.w(TAG, "resolveEvent(${fallback.code}) not found in Supabase")
                        return@runCatching fallback
                    }
                    val cleanCode = row.code.trim().uppercase()
                    val secret = row.secret_key?.trim()?.takeIf { it.isNotEmpty() } ?: cleanCode
                    Log.d(TAG, "resolveEvent($cleanCode) -> ${row.name}")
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
            }.onFailure {
                Log.w(TAG, "resolveEvent(${fallback.code}) failed", it)
            }.getOrDefault(fallback)
        }
    }

    override suspend fun createEvent(rawCode: String, rawName: String): VerifiedEvent {
        val base = offlineVerifiedEvent(rawCode)
        val local = base.copy(name = rawName.trim().ifBlank { base.name })
        if (!SupabaseConfig.isConfigured) return local

        return withContext(Dispatchers.IO) {
            runCatching {
                val endpoint = "${SupabaseConfig.URL.trimEnd('/')}/rest/v1/events?on_conflict=code"
                val payload = json.encodeToString(
                    RemoteEventRow.serializer(),
                    RemoteEventRow(
                        code = local.code,
                        name = local.name,
                        secret_key = local.eventSecret,
                    ),
                )
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("apikey", SupabaseConfig.ANON_KEY)
                    if (!SupabaseConfig.ANON_KEY.startsWith("sb_")) {
                        setRequestProperty("Authorization", "Bearer ${SupabaseConfig.ANON_KEY}")
                    }
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
                }
                try {
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val ok = conn.responseCode in 200..299
                    if (!ok) {
                        val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull()
                        Log.w(TAG, "createEvent(${local.code}) HTTP ${conn.responseCode}: $err")
                    } else {
                        Log.d(TAG, "createEvent(${local.code}) -> ${local.name}")
                    }
                    local.copy(verifiedOnline = ok)
                } finally {
                    conn.disconnect()
                }
            }.onFailure {
                Log.w(TAG, "createEvent(${local.code}) failed", it)
            }.getOrDefault(local)
        }
    }

    private companion object {
        const val TAG = "Hailo"
    }
}
