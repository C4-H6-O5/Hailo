package com.hailo.app.cloud

/**
 * Optional Supabase REST configuration for online event verification and opt-in connection sync.
 *
 * Setup:
 * 1. Create a Supabase project and run `supabase/schema.sql` in the SQL Editor.
 * 2. Paste your Project URL (https://<project-ref>.supabase.co) and Publishable/Anon key below.
 * 3. Leave blank to run 100% offline with local HKDF event keys and encrypted SQLCipher storage.
 */
object SupabaseConfig {
    const val URL: String = "https://whftzszrghdlbjqzyyqw.supabase.co"
    const val ANON_KEY: String = "sb_publishable_ugSs9MckUsGaq1WlYWY4zQ_BvrygjdT"

    val isConfigured: Boolean
        get() = URL.isNotBlank() && ANON_KEY.isNotBlank()
}
