package com.hailo.app.cloud

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class IosAuthClient : AuthClient {
    private val _signedInEmail = MutableStateFlow<String?>(null)
    override val signedInEmail: StateFlow<String?> = _signedInEmail

    override suspend fun signIn(email: String, password: String): AuthResult {
        val clean = email.trim()
        _signedInEmail.value = clean
        return AuthResult.Success(clean)
    }

    override suspend fun signUp(email: String, password: String): AuthResult {
        val clean = email.trim()
        _signedInEmail.value = clean
        return AuthResult.Success(clean)
    }

    override fun signOut() {
        _signedInEmail.value = null
    }
}
