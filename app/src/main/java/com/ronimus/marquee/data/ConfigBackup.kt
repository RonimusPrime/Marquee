package com.ronimus.marquee.data

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Everything needed to set Marquee up on another device (or after a reinstall). */
@Serializable
data class ConfigSnapshot(
    val settings: AppSettings,
    /** SecretBox entries: NAS passwords, GitHub token. */
    val secrets: Map<String, String>,
    val overrides: Map<String, MatchOverride>,
    val createdMs: Long,
    val fromDevice: String,
)

/** On-disk envelope. [data] is the snapshot JSON, or AES-GCM ciphertext when [encrypted]. */
@Serializable
data class BackupFile(
    val format: Int = 1,
    val encrypted: Boolean,
    val salt: String? = null,
    val iv: String? = null,
    val data: String,
)

class WrongPassphraseException : Exception("Wrong passphrase, or the backup is damaged")

/**
 * Serialises and (optionally) encrypts a [ConfigSnapshot]. Passphrase → key with
 * PBKDF2-HMAC-SHA256 (150k iterations, random salt), then AES-256-GCM, which also detects a
 * wrong passphrase or tampering. Pure JVM crypto; no Android Keystore (the backup must open on
 * another device).
 */
object ConfigBackup {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val ITERATIONS = 150_000
    const val REMOTE_PATH = ".marquee/marquee-backup.json"

    fun encode(snapshot: ConfigSnapshot, passphrase: String?): ByteArray {
        val plain = json.encodeToString(ConfigSnapshot.serializer(), snapshot)
        val file = if (passphrase.isNullOrEmpty()) {
            BackupFile(encrypted = false, data = plain)
        } else {
            val rnd = SecureRandom()
            val salt = ByteArray(16).also(rnd::nextBytes)
            val iv = ByteArray(12).also(rnd::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt), GCMParameterSpec(128, iv))
            BackupFile(encrypted = true, salt = b64(salt), iv = b64(iv), data = b64(cipher.doFinal(plain.toByteArray(Charsets.UTF_8))))
        }
        return json.encodeToString(BackupFile.serializer(), file).toByteArray(Charsets.UTF_8)
    }

    fun isEncrypted(bytes: ByteArray): Boolean = parse(bytes).encrypted

    fun decode(bytes: ByteArray, passphrase: String?): ConfigSnapshot {
        val file = parse(bytes)
        val plain = if (!file.encrypted) file.data else {
            if (passphrase.isNullOrEmpty()) throw WrongPassphraseException()
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(passphrase, unb64(file.salt!!)), GCMParameterSpec(128, unb64(file.iv!!)))
                String(cipher.doFinal(unb64(file.data)), Charsets.UTF_8)
            } catch (e: Exception) {
                throw WrongPassphraseException()
            }
        }
        return json.decodeFromString(ConfigSnapshot.serializer(), plain)
    }

    private fun parse(bytes: ByteArray) = json.decodeFromString(BackupFile.serializer(), bytes.toString(Charsets.UTF_8))

    private fun key(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String) = Base64.decode(s, Base64.NO_WRAP)
}
