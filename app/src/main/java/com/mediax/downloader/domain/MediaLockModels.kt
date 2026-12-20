package com.mediax.downloader.domain

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

enum class LockType(val label: String) {
    NONE("Off"),
    PIN("PIN Lock"),
    PATTERN("Pattern Lock")
}

enum class LockLayer(val label: String) {
    PRIMARY("Locked Media (Layer 1)"),
    HIDDEN_VAULT("Hidden Vault (Layer 2)")
}

data class MediaLockState(
    val primaryLockType: LockType = LockType.NONE,
    val hiddenLockType: LockType = LockType.NONE,
    val isPrimaryUnlocked: Boolean = false,
    val isHiddenUnlocked: Boolean = false,
    val failedAttempts: Int = 0,
    val lockoutUntilMs: Long = 0L
) {
    val isPrimaryEnabled: Boolean get() = primaryLockType != LockType.NONE
    val hasSeparateHiddenLock: Boolean get() = hiddenLockType != LockType.NONE

    /** Effective lock type when opening Layer 2 (Hidden Vault). */
    val effectiveHiddenLockType: LockType
        get() = if (hiddenLockType != LockType.NONE) hiddenLockType else primaryLockType
}

object SecurityHashHelper {
    private const val SALT_BYTES = 16
    private const val HASH_ITERATIONS = 10_000

    fun generateSaltBase64(): String {
        val bytes = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun hashSecret(secret: String, saltBase64: String): String {
        val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
        val digest = MessageDigest.getInstance("SHA-256")
        var current = salt + secret.toByteArray(Charsets.UTF_8)
        repeat(HASH_ITERATIONS) {
            digest.reset()
            current = digest.digest(current + salt)
        }
        return Base64.encodeToString(current, Base64.NO_WRAP)
    }

    fun verifySecret(secret: String, saltBase64: String, expectedHashBase64: String): Boolean {
        if (saltBase64.isBlank() || expectedHashBase64.isBlank()) return false
        return try {
            val actual = Base64.decode(hashSecret(secret, saltBase64), Base64.NO_WRAP)
            val expected = Base64.decode(expectedHashBase64, Base64.NO_WRAP)
            MessageDigest.isEqual(actual, expected)
        } catch (_: Exception) {
            false
        }
    }

    fun isValidPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it.isDigit() }

    fun isValidPattern(nodes: List<Int>): Boolean =
        nodes.size >= 4 && nodes.distinct().size == nodes.size && nodes.all { it in 0..8 }

    fun encodePattern(nodes: List<Int>): String = nodes.joinToString("-")
}
