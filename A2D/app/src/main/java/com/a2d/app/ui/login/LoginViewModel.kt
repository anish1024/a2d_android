package com.a2d.app.ui.login

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.a2d.app.data.network.ApiClient
import com.a2d.app.data.network.TokenStore
import com.a2d.app.data.network.HealthResponse
import com.a2d.app.data.network.SyncResult
import com.a2d.app.data.repository.UserRepositoryImpl
import com.a2d.app.data.sync.SyncEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import retrofit2.Response
import javax.inject.Inject

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val rememberMe: Boolean = false,
    val isContinueEnabled: Boolean = false,
    val emailError: String? = null,
    val passwordError: String? = null,
    val isLoading: Boolean = false,
    val loginError: String? = null,
    val loginSucceeded: Boolean = false,
    val usePin: Boolean = false,
    val pin: String = ""
)

data class PinLoginUiState(
    val pin: String = "",
    val error: String? = null,
    val isLoading: Boolean = false,
    val loginSucceeded: Boolean = false
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val apiClient: ApiClient,
    private val tokenStore: TokenStore,
    private val syncEngine: SyncEngine,
    private val userRepository: UserRepositoryImpl
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState = _uiState.asStateFlow()

    // Server health status
    private val _serverHealthy = MutableStateFlow(true)
    val serverHealthy: StateFlow<Boolean> = _serverHealthy.asStateFlow()

    private val _pinState = MutableStateFlow(PinLoginUiState())
    val pinState = _pinState.asStateFlow()

    init {
        // Check server health on initialization
        viewModelScope.launch(Dispatchers.IO) {
            checkServerHealth()
        }

        // Check for remembered credentials on initialization
        val rememberedEmail = tokenStore.getRememberedEmail()
        val rememberedPassword = tokenStore.getRememberedPassword()
        if (rememberedEmail.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(
                email = rememberedEmail,
                password = rememberedPassword
            )
        }
    }

    private fun checkServerHealth() {
        try {
            val response: Response<HealthResponse> = apiClient.api.healthCheck().execute()
            _serverHealthy.value = response.isSuccessful && response.body()?.status == "ok"
        } catch (e: Exception) {
            _serverHealthy.value = false
        }
    }

    private val emailRegex = """^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$""".toRegex()

    fun onEmailChanged(email: String) {
        val valid = email.isNotEmpty() && email.matches(emailRegex)
        _uiState.value = _uiState.value.copy(
            email = email,
            emailError = if (email.isNotEmpty() && !valid) "Invalid email address" else null,
            isContinueEnabled = valid && _uiState.value.password.isNotBlank()
        )
    }

    fun onRememberMeChanged(remember: Boolean) {
        _uiState.value = _uiState.value.copy(rememberMe = remember)
    }

    fun onPasswordChanged(password: String) {
        _uiState.value = _uiState.value.copy(
            password = password,
            passwordError = null,
            isContinueEnabled = password.isNotBlank() && _uiState.value.email.matches(emailRegex)
        )
    }

    fun onUsePinChanged(usePin: Boolean) {
        _uiState.value = _uiState.value.copy(usePin = usePin)
    }

    fun onPinChanged(pin: String) {
        _uiState.value = _uiState.value.copy(
            pin = pin,
            isContinueEnabled = pin.length == 6
        )
    }

    fun onContinueClicked() {
        if (!_uiState.value.isContinueEnabled || _uiState.value.isLoading) return

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            loginError = null
        )

        viewModelScope.launch(Dispatchers.IO) {
            // PIN mode is inherently offline — go straight to local PIN verification.
            if (_uiState.value.usePin) {
                val offlineError = attemptOfflineLogin()
                if (offlineError == null) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loginSucceeded = true
                    )
                } else {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loginError = offlineError
                    )
                }
                return@launch
            }

            try {
                val response: Response<com.a2d.app.data.network.AuthResponse> =
                    apiClient.api.login(
                        email = _uiState.value.email,
                        password = _uiState.value.password
                    ).execute()

                if (response.isSuccessful) {
                    val body = response.body()
                    if (body != null) {
                        tokenStore.saveTokens(
                            accessToken = body.accessToken,
                            refreshToken = body.refreshToken,
                            expiresIn = body.expiresIn,
                            userId = body.userId,
                            email = _uiState.value.email
                        )
                        // Save or clear remembered credentials based on "remember me" setting
                        if (_uiState.value.rememberMe) {
                            tokenStore.saveRememberedCredentials(_uiState.value.email, _uiState.value.password)
                        } else {
                            tokenStore.clearRememberedCredentials()
                        }
                        // Provision the local account so offline login works after this
                        // first successful cloud login (email + password verification).
                        userRepository.upsertLocalUser(
                            userId = body.userId,
                            email = _uiState.value.email,
                            password = _uiState.value.password
                        )
                        tokenStore.saveLocalUserId(body.userId)
                        // Auto-sync after login to converge with cloud (downloads web-imported data)
                        val syncResult = syncEngine.sync()
                        Log.d("LoginViewModel", "Post-login sync: $syncResult")
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            loginSucceeded = true
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            loginError = "Empty response from server."
                        )
                    }
                } else {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loginError = "Login failed: ${response.code()} ${response.message()}"
                    )
                }
            } catch (e: Exception) {
                Log.e("LoginViewModel", "Login request failed", e)
                // Offline: fall back to local account verification (email+password or PIN)
                val offlineError = attemptOfflineLogin()
                if (offlineError == null) {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loginSucceeded = true
                    )
                } else {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        loginError = offlineError
                    )
                }
            }
        }
    }

    private suspend fun attemptOfflineLogin(): String? {
        return if (_uiState.value.email.isNotBlank()) {
            // Offline email + password verification against the local users table
            val user = userRepository.getUserByEmail(_uiState.value.email)
                ?: return "No offline account found for this email."
            if (!userRepository.verifyPassword(user, _uiState.value.password)) {
                return "Incorrect password."
            }
            tokenStore.saveLocalUserId(user.userId)
            tokenStore.setLocalAuthenticated(true)
            null
        } else {
            // Offline PIN login
            val state = _pinState.value
            if (state.pin.length != 6) return "Enter a 6-digit PIN."
            val userId = tokenStore.getLocalUserId()
            val user = userId?.let { userRepository.getUser(it) }
            if (user == null) return "No offline account found."
            if (user.pinHash.isBlank()) return "No PIN set for this account."
            if (!userRepository.verifyPin(user, state.pin)) return "Incorrect PIN."
            tokenStore.setLocalAuthenticated(true)
            null
        }
    }
}