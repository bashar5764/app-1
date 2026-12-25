package io.openmoney.app.core.security

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authenticated AES-256-GCM encryption for password-protected OpenMoney backups (.omenc).
 *
 * Binary layout:
 *   [0..3]   Magic bytes "OMBK"
 *   [4]      Format version (0x01)
 *   [5..20]  16-byte random PBKDF2 salt
 *   [21..32] 12-byte random GCM IV
 *   [33..]   AES-256-GCM ciphertext + 128-bit auth tag
 */
object CryptoBackup {
    private val MAGIC = byteArrayOf('O'.code.toByte(), 'M'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
    private const val VERSION: Byte = 0x01
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256

    const val ENVELOPE_OVERHEAD_BYTES = 4 + 1 + SALT_LEN + IV_LEN + (GCM_TAG_BITS / 8)

    fun encrypt(plaintext: ByteArray, password: String): ByteArray {
        require(password.isNotEmpty()) { "Backup password must not be empty" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val header = ByteArrayOutputStream().apply {
            write(MAGIC)
            write(VERSION.toInt())
            write(salt)
            write(iv)
        }.toByteArray()
        cipher.updateAAD(header)
        val ciphertext = cipher.doFinal(plaintext)

        return ByteArrayOutputStream(header.size + ciphertext.size).apply {
            write(header)
            write(ciphertext)
        }.toByteArray()
    }

    fun decrypt(payload: ByteArray, password: String): ByteArray {
        require(password.isNotEmpty()) { "Backup password must not be empty" }
        val headerLen = MAGIC.size + 1 + SALT_LEN + IV_LEN
        require(payload.size >= ENVELOPE_OVERHEAD_BYTES) { "Invalid or corrupted encrypted backup" }

        for (i in MAGIC.indices) {
            require(payload[i] == MAGIC[i]) { "Not an OpenMoney encrypted backup file" }
        }
        require(payload[MAGIC.size] == VERSION) { "Unsupported encrypted backup version" }

        val salt = payload.copyOfRange(5, 5 + SALT_LEN)
        val iv = payload.copyOfRange(5 + SALT_LEN, headerLen)
        val header = payload.copyOfRange(0, headerLen)
        val ciphertext = payload.copyOfRange(headerLen, payload.size)

        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(header)
        return cipher.doFinal(ciphertext)
    }

    fun hasEncryptedMagic(bytes: ByteArray): Boolean {
        if (bytes.size < ENVELOPE_OVERHEAD_BYTES) return false
        return MAGIC.indices.all { bytes[it] == MAGIC[it] }
    }

    fun isEncryptedBackup(bytes: ByteArray): Boolean {
        if (!hasEncryptedMagic(bytes)) return false
        return bytes[MAGIC.size] == VERSION
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, KEY_BITS)
        val encoded = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        return try {
            SecretKeySpec(encoded, "AES")
        } finally {
            encoded.fill(0)
        }
    }
}
