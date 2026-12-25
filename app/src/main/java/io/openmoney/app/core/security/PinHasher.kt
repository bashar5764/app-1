package io.openmoney.app.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PinHasher {
    private const val ITERATIONS = 65_536
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    data class PinRecord(val hashBase64: String, val saltBase64: String)

    fun hashPin(pin: String): PinRecord {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val derived = pbkdf2(pin, salt)
        return try {
            PinRecord(
                hashBase64 = Base64.getEncoder().encodeToString(derived),
                saltBase64 = Base64.getEncoder().encodeToString(salt)
            )
        } finally {
            derived.fill(0)
            salt.fill(0)
        }
    }

    fun verifyPin(pin: String, storedHashBase64: String, storedSaltBase64: String): Boolean {
        if (storedHashBase64.isEmpty() || storedSaltBase64.isEmpty()) return false
        return runCatching {
            val salt = Base64.getDecoder().decode(storedSaltBase64)
            val expected = Base64.getDecoder().decode(storedHashBase64)
            val actual = pbkdf2(pin, salt)
            try {
                MessageDigest.isEqual(expected, actual)
            } finally {
                actual.fill(0)
                expected.fill(0)
                salt.fill(0)
            }
        }.getOrDefault(false)
    }

    private fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
