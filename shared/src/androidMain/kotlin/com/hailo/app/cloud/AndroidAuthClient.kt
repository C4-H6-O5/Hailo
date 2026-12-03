package com.hailo.app.cloud

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

@Serializable
private data class EmailPasswordPayload(
    val email: String,
    val password: String,
)

class AndroidAuthClient(context: Context) : AuthClient {

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _signedInEmail = MutableStateFlow(SyncPreferences.getSignedInEmail(appContext))
    override val signedInEmail: StateFlow<String?> = _signedInEmail

    override suspend fun signIn(email: String, password: String): AuthResult {
        val cleanEmail = email.trim()
        if (!cleanEmail.contains("@") || cleanEmail.startsWith("@") || cleanEmail.endsWith("@")) {
            return AuthResult.Error("Enter a valid email address.")
        }
        if (password.isEmpty()) {
            return AuthResult.Error("Enter your password.")
        }
        if (!SupabaseConfig.isConfigured) {
            saveSession(cleanEmail)
            return AuthResult.Success(cleanEmail)
        }
        return postAuth(
            path = "/auth/v1/token?grant_type=password",
            email = cleanEmail,
            password = password,
            isSignUp = false,
        )
    }

    override suspend fun signUp(email: String, password: String): AuthResult {
        val cleanEmail = email.trim()
        if (!cleanEmail.contains("@") || cleanEmail.startsWith("@") || cleanEmail.endsWith("@")) {
            return AuthResult.Error("Enter a valid email address.")
        }
        if (password.length < 6) {
            return AuthResult.Error("Password must be at least 6 characters.")
        }
        if (!SupabaseConfig.isConfigured) {
            saveSession(cleanEmail)
            return AuthResult.Success(cleanEmail)
        }
        return postAuth(
            path = "/auth/v1/signup",
            email = cleanEmail,
            password = password,
            isSignUp = true,
        )
    }

    override fun signOut() {
        SyncPreferences.setSignedInEmail(appContext, null)
        _signedInEmail.value = null
    }

    private fun saveSession(email: String) {
        SyncPreferences.setSignedInEmail(appContext, email)
        _signedInEmail.value = email
    }

    private suspend fun postAuth(
        path: String,
        email: String,
        password: String,
        isSignUp: Boolean,
    ): AuthResult = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = "${SupabaseConfig.URL.trimEnd('/')}$path"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("apikey", SupabaseConfig.ANON_KEY)
                if (!SupabaseConfig.ANON_KEY.startsWith("sb_")) {
                    setRequestProperty("Authorization", "Bearer ${SupabaseConfig.ANON_KEY}")
                }
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val bodyBytes = json.encodeToString(EmailPasswordPayload(email, password)).encodeToByteArray()
                conn.outputStream.use { it.write(bodyBytes) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

                if (code in 200..299) {
                    val returnedEmail = extractEmail(obj) ?: email
                    val hasToken = !obj?.get("access_token")?.jsonPrimitive?.contentOrNull.isNullOrBlank() ||
                        !obj?.get("session")?.let { runCatching { it.jsonObject["access_token"]?.jsonPrimitive?.contentOrNull }.getOrNull() }.isNullOrBlank()
                    if (isSignUp && !hasToken) {
                        AuthResult.Success(returnedEmail, needsEmailConfirmation = true)
                    } else {
                        saveSession(returnedEmail)
                        AuthResult.Success(returnedEmail, needsEmailConfirmation = false)
                    }
                } else {
                    AuthResult.Error(extractError(obj, code))
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            AuthResult.Error("Couldn’t reach server — check your internet or continue offline.")
        }
    }

    private fun extractEmail(obj: JsonObject?): String? {
        if (obj == null) return null
        obj["email"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        return runCatching {
            obj["user"]?.jsonObject?.get("email")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun extractError(obj: JsonObject?, code: Int): String {
        val raw = listOf("error_description", "msg", "message", "error")
            .firstNotNullOfOrNull { key ->
                runCatching { obj?.get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
            }
        return when {
            raw != null -> raw
            code == 400 -> "Invalid email or password."
            code == 422 -> "Account could not be created — check email and password."
            code == 429 -> "Too many attempts — wait a moment and try again."
            else -> "Authentication failed (HTTP $code)."
        }
    }
}
