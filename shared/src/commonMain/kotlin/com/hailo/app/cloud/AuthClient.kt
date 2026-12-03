package com.hailo.app.cloud

import kotlinx.coroutines.flow.StateFlow

sealed interface AuthResult {
    data class Success(val email: String, val needsEmailConfirmation: Boolean = false) : AuthResult
    data class Error(val message: String) : AuthResult
}

interface AuthClient {
    val signedInEmail: StateFlow<String?>
    suspend fun signIn(email: String, password: String): AuthResult
    suspend fun signUp(email: String, password: String): AuthResult
    fun signOut()
}
