package com.hailo.app.cloud

/**
 * Optional Supabase REST configuration for online event verification and deferred connection sync.
 * Leave blank to run 100% offline with local SHA-256 event keys and on-device Room storage.
 */
object SupabaseConfig {
    const val URL: String = ""
    const val ANON_KEY: String = ""

    val isConfigured: Boolean
        get() = URL.isNotBlank() && ANON_KEY.isNotBlank()
}
