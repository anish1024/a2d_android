package com.a2d.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.a2d.app.data.network.ApiClient
import com.a2d.app.data.network.TokenStore
import com.a2d.app.data.repository.UserRepositoryImpl
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed class LogoutState {
    object Idle : LogoutState()
    object Success : LogoutState()
    data class Error(val message: String) : LogoutState()
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val apiClient: ApiClient,
    private val tokenStore: TokenStore,
    private val userRepository: UserRepositoryImpl
) : ViewModel() {

    private val _logoutState = MutableStateFlow<LogoutState>(LogoutState.Idle)
    val logoutState: StateFlow<LogoutState> = _logoutState.asStateFlow()

    private val _isAuthenticated = MutableStateFlow(isAuthenticatedNow())
    val isAuthenticated: StateFlow<Boolean> = _isAuthenticated.asStateFlow()

    // Cached local email when offline login succeeds but the cloud store hasn't been synced yet.
    private var cachedLocalUserEmail: String = ""

    /** Email of the currently logged-in user, or empty string if none. */
    val userEmail: String get() = tokenStore.getUserEmail()
        .ifBlank { cachedLocalUserEmail }

    init {
        _isAuthenticated.value = isAuthenticatedNow()
    }

    private fun isAuthenticatedNow(): Boolean =
        tokenStore.isAuthenticated() || tokenStore.isLocalAuthenticated()

    /**
     * Authenticates the user against the locally stored credentials (Room `users` table).
     * Used when the device is offline so the app keeps functioning without cloud access.
     *
     * @return null on success, otherwise a human-readable error message.
     */
    suspend fun loginOffline(email: String, password: String): String? {
        val normalizedEmail = email.trim().lowercase()
        val user = userRepository.getUserByEmail(normalizedEmail)
            ?: return "No offline account found for this email. Sign in online first."
        if (!userRepository.verifyPassword(user, password)) {
            return "Incorrect password."
        }
        tokenStore.saveLocalUserId(user.userId)
        tokenStore.setLocalAuthenticated(true)
        cachedLocalUserEmail = user.email
        _isAuthenticated.value = true
        return null
    }

    /**
     * Authenticates the user locally with the 6-digit PIN. The email/user id is resolved from
     * the last locally signed-in account.
     *
     * @return null on success, otherwise a human-readable error message.
     */
    suspend fun loginWithPin(pin: String): String? {
        if (!pin.matches(Regex("\\d{6}"))) return "Enter a 6-digit PIN."
        val userId = tokenStore.getLocalUserId()
            ?: return "No offline account found. Sign in online first."
        val user = userRepository.getUser(userId)
            ?: return "No offline account found. Sign in online first."
        if (user.pinHash.isBlank()) return "No PIN set for this account."
        if (!userRepository.verifyPin(user, pin)) return "Incorrect PIN."
        cachedLocalUserEmail = user.email
        tokenStore.setLocalAuthenticated(true)
        _isAuthenticated.value = true
        return null
    }

    /**
     * Stores the local user record (id + email + password hash) on the device after a successful
     * cloud login so the account can be authenticated offline later.
     */
    suspend fun provisionLocalAccount(
        userId: String,
        email: String,
        password: String,
        pin: String
    ) {
        userRepository.upsertLocalUser(
            userId = userId,
            email = email,
            password = password,
            pin = pin
        )
        tokenStore.saveLocalUserId(userId)
        cachedLocalUserEmail = email
    }

    /**
     * Sets or updates the 6-digit offline login PIN for a user.
     */
    suspend fun setPin(userId: String, pin: String): Boolean {
        if (!pin.matches(Regex("\\d{6}"))) return false
        userRepository.setPin(userId, pin)
        tokenStore.saveLocalUserId(userId)
        return true
    }

    /** Returns whether a PIN has already been configured for the given user. */
    suspend fun hasPin(userId: String): Boolean {
        val user = userRepository.getUser(userId) ?: return false
        return user.pinHash.isNotBlank()
    }

    fun logout() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Best-effort cloud logout; ignore failures when offline.
                runCatching { apiClient.api.logout().execute() }
            } catch (_: Exception) {
                // ignore
            } finally {
                tokenStore.clearTokens()
                tokenStore.clearLocalAuth()
                _isAuthenticated.value = false
                _logoutState.value = LogoutState.Success
            }
        }
    }

    fun resetLogoutState() {
        _logoutState.value = LogoutState.Idle
    }

    fun refreshAuthState() {
        _isAuthenticated.value = isAuthenticatedNow()
    }

    /** Returns the locally stored user id, or null if none. */
    fun getLocalUserId(): String? = tokenStore.getLocalUserId()
}