package com.a2d.app.data.repository

import com.a2d.app.data.local.dao.UserDao
import com.a2d.app.data.local.entity.UserEntity
import com.a2d.app.domain.model.User
import com.a2d.app.domain.model.UserGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local offline user store backed by the Room `users` table.
 *
 * Passwords are stored as a salted SHA-256 hash and the 6-digit PIN is stored as a separate
 * salted SHA-256 hash. Both hashes embed a per-hash random salt so identical inputs do not
 * produce identical hashes, and neither the plaintext password nor the plaintext PIN is ever
 * persisted to disk.
 *
 * This repository is the source of truth for offline authentication. It never talks to the
 * cloud; the cloud login path lives in [com.a2d.app.ui.login.LoginViewModel].
 */
@Singleton
class UserRepositoryImpl @Inject constructor(
    private val userDao: UserDao
) {

    // ---------- hashing helpers ----------

    private fun sha256Base64(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(bytes)
    }

    /** Hashes a password with a per-call random salt, producing `salt$hash`. */
    private fun hashPassword(password: String): String {
        val salt = randomSalt()
        return "$salt$${sha256Base64(salt + password)}"
    }

    /** Hashes a 6-digit PIN with a per-call random salt, producing `salt$hash`. */
    private fun hashPin(pin: String): String {
        val salt = randomSalt()
        return "$salt$${sha256Base64(salt + pin)}"
    }

    private fun randomSalt(): String = java.util.UUID.randomUUID().toString().replace("-", "")

    /** Constant-time-ish comparison of a candidate value against a stored `salt$hash`. */
    private fun verify(candidate: String, stored: String): Boolean {
        if (stored.isBlank()) return false
        val parts = stored.split("$", limit = 2)
        if (parts.size != 2) return false
        val (salt, hash) = parts
        val candidateHash = sha256Base64(salt + candidate)
        return MessageDigest.isEqual(
            candidateHash.toByteArray(Charsets.UTF_8),
            hash.toByteArray(Charsets.UTF_8)
        )
    }

    // ---------- mapping ----------

    private fun UserEntity.toDomain(): User = User(
        userId = this.userId,
        email = this.email,
        passwordHash = this.passwordHash,
        pinHash = this.pinHash,
        group = runCatching { UserGroup.valueOf(this.group) }.getOrDefault(UserGroup.USER)
    )

    // ---------- queries ----------

    suspend fun getUser(userId: String): User? =
        userDao.getUserById(userId)?.toDomain()

    suspend fun getUserByEmail(email: String): User? =
        userDao.getUserByEmail(email.trim().lowercase())?.toDomain()

    // ---------- verification ----------

    fun verifyPassword(user: User, password: String): Boolean =
        verify(password, user.passwordHash)

    fun verifyPin(user: User, pin: String): Boolean =
        verify(pin, user.pinHash)

    // ---------- writes ----------

    /**
     * Creates or updates the local record for a user. The password is re-hashed on every call
     * unless [password] is blank, in which case the existing hash is preserved. When [pin] is
     * non-blank it replaces the stored PIN hash; when blank the existing PIN is preserved.
     */
    suspend fun upsertLocalUser(
        userId: String,
        email: String,
        password: String = "",
        pin: String = ""
    ) {
        val existing = userDao.getUserById(userId)?.toDomain()
        val passwordHash = if (password.isNotBlank()) hashPassword(password)
        else existing?.passwordHash ?: ""
        val pinHash = if (pin.isNotBlank()) hashPin(pin)
        else existing?.pinHash ?: ""
        userDao.upsertUser(
            UserEntity(
                userId = userId,
                email = email.trim().lowercase(),
                passwordHash = passwordHash,
                pinHash = pinHash,
                group = existing?.group?.value ?: UserGroup.USER.value
            )
        )
    }

    /** Sets or replaces the 6-digit PIN for [userId]. */
    suspend fun setPin(userId: String, pin: String) {
        if (!pin.matches(Regex("\\d{6}"))) return
        userDao.updatePinHash(userId, hashPin(pin))
    }

    suspend fun deleteUser(userId: String) = userDao.deleteUser(userId)
}