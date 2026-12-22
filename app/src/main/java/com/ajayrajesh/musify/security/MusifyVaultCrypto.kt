package com.ajayrajesh.musify.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class VaultEncryptionException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/**
 * Hardware-backed Android Keystore encryption engine for Musify v1.5.0.
 *
 * - Preferences, Playlists, History, API Keys & Lyrics Cache: AES-256-GCM using AndroidKeyStore.
 *   Never falls back to plaintext when encryption fails.
 * - Offline Audio Vault (.msfy files): AES-256-CTR (seekable) authenticated with HMAC-SHA256
 *   using separate HKDF-style derived encryption and MAC keys (MSF2 format).
 * - Portable Library Backup (.musifyvault): PBKDF2-HMAC-SHA256 (100k iterations) + AES-256-GCM.
 */
object MusifyVaultCrypto {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val MASTER_KEY_ALIAS = "musify_vault_master_aes256_v1"
    private const val ENC_PREFIX = "ENC1:"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    private const val VAULT_PREFS = "musify_vault_keystore_v1"
    private const val KEY_WRAPPED_AUDIO_KEY = "wrapped_audio_vault_key"

    val AUDIO_MAGIC = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'F'.code.toByte(), 'Y'.code.toByte())
    val AUDIO_MAGIC_V2 = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'F'.code.toByte(), '2'.code.toByte())
    const val AUDIO_HEADER_SIZE = 4 + 16 + 32 // Magic(4) + IV(16) + HMAC-SHA256(32)

    private val secureRandom = SecureRandom()

    @Volatile
    private var cachedAudioKeyBytes: ByteArray? = null

    fun isHardwareKeystoreAvailable(): Boolean {
        return runCatching {
            getOrCreateMasterKey()
            true
        }.getOrDefault(false)
    }

    @Synchronized
    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    /**
     * Typed strict encryption: never silently returns plaintext on Keystore failure.
     */
    fun encryptStringStrict(plainText: String): Result<String> {
        if (plainText.isEmpty()) return Result.success("")
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(VaultEncryptionException("Hardware Keystore encryption failed", it)) }
        )
    }

    /**
     * Encrypts [plainText] via AndroidKeyStore AES-256-GCM.
     * Throws [VaultEncryptionException] if encryption fails — NEVER falls back to plaintext.
     */
    fun encryptString(plainText: String): String {
        return encryptStringStrict(plainText).getOrThrow()
    }

    /**
     * Decrypts ENC1: payloads via AndroidKeyStore AES-256-GCM.
     * Transparently passes through legacy v1.3.x plaintext strings for zero-data-loss migration.
     */
    /** Strict authenticated decryption. Authentication/key failures remain failures, never empty data. */
    fun decryptStringStrict(stored: String): Result<String> {
        if (!stored.startsWith(ENC_PREFIX)) return Result.success(stored)
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            require(raw.size > GCM_IV_LEN + 16) { "Encrypted value is truncated" }
            val iv = raw.copyOfRange(0, GCM_IV_LEN)
            val cipherBytes = raw.copyOfRange(GCM_IV_LEN, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(VaultEncryptionException("Encrypted value could not be authenticated or decrypted", it)) }
        )
    }

    /** Compatibility API for legacy callers. Security-sensitive reads should use decryptStringStrict. */
    fun decryptString(stored: String): String = decryptStringStrict(stored).getOrDefault("")

    fun isEncryptedPayload(stored: String?): Boolean = stored?.startsWith(ENC_PREFIX) == true

    fun getOrCreateAudioVaultKey(context: Context): ByteArray {
        cachedAudioKeyBytes?.let { return it.copyOf() }
        synchronized(this) {
            cachedAudioKeyBytes?.let { return it.copyOf() }
            val prefs = context.applicationContext.getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_WRAPPED_AUDIO_KEY, null)
            if (existing != null) {
                // Never silently replace an unreadable wrapped key: doing so would permanently
                // orphan every existing .msfy file encrypted with the original key.
                if (existing.isBlank()) throw VaultEncryptionException("Stored audio vault key is empty")
                val plain = decryptStringStrict(existing).getOrElse { throw it }
                val decoded = runCatching { Base64.decode(plain, Base64.NO_WRAP) }
                    .getOrElse { throw VaultEncryptionException("Stored audio vault key is malformed", it) }
                if (decoded.size != 32) {
                    decoded.fill(0)
                    throw VaultEncryptionException("Stored audio vault key has an invalid length")
                }
                cachedAudioKeyBytes = decoded
                return decoded.copyOf()
            }
            val fresh = ByteArray(32).also { secureRandom.nextBytes(it) }
            try {
                val wrapped = encryptString(Base64.encodeToString(fresh, Base64.NO_WRAP))
                if (!prefs.edit().putString(KEY_WRAPPED_AUDIO_KEY, wrapped).commit()) {
                    throw VaultEncryptionException("Could not persist the audio vault key")
                }
                cachedAudioKeyBytes = fresh.copyOf()
                return fresh.copyOf()
            } catch (e: Exception) {
                fresh.fill(0)
                throw if (e is VaultEncryptionException) e else VaultEncryptionException("Could not initialize audio vault key", e)
            }
        }
    }

    /**
     * Encrypts an incoming audio byte stream into a seekable AES-256-CTR .msfy vault file
     * with v2 domain-separated keys: [4B "MSF2"][16B random IV][32B HMAC-SHA256][ciphertext].
     */
    fun encryptAudioStreamToVault(
        context: Context,
        input: InputStream,
        output: OutputStream,
        knownTotalBytes: Long,
        onProgress: (Float) -> Unit
    ): Pair<Long, ByteArray> {
        val masterKey = getOrCreateAudioVaultKey(context)
        val encKey = deriveVaultEncKey(masterKey)
        val macKey = deriveVaultMacKey(masterKey)
        val iv = ByteArray(16).also { secureRandom.nextBytes(it) }

        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
        }
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(macKey, "HmacSHA256"))
            update(AUDIO_MAGIC_V2)
            update(iv)
        }

        // Write header with placeholder HMAC (patched at end of stream)
        output.write(AUDIO_MAGIC_V2)
        output.write(iv)
        output.write(ByteArray(32))

        val buffer = ByteArray(16 * 1024)
        var totalWritten = 0L
        var read: Int
        while (input.read(buffer).also { read = it } != -1) {
            val encrypted = cipher.update(buffer, 0, read)
            if (encrypted != null && encrypted.isNotEmpty()) {
                mac.update(encrypted)
                output.write(encrypted)
                totalWritten += encrypted.size
                if (knownTotalBytes > 0L) {
                    onProgress((totalWritten.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 0.99f))
                }
            }
        }
        val finalBlock = cipher.doFinal()
        if (finalBlock != null && finalBlock.isNotEmpty()) {
            mac.update(finalBlock)
            output.write(finalBlock)
            totalWritten += finalBlock.size
        }
        output.flush()
        return totalWritten to mac.doFinal()
    }

    /**
     * Full read-back integrity check of a completed .msfy encrypted audio file:
     * validates magic header, non-empty ciphertext, HMAC-SHA256 tag, AND decrypts the
     * first 16 bytes to verify audio container signature (MP4/M4A, WebM/EBML, FLAC, OGG, ID3/MP3).
     */
    fun verifyVaultAudioFileIntegrity(context: Context, file: File): Boolean {
        if (!file.exists() || file.length() <= AUDIO_HEADER_SIZE + 64L) return false
        return runCatching {
            val masterKey = getOrCreateAudioVaultKey(context)
            RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                val iv = ByteArray(16)
                val storedTag = ByteArray(32)
                raf.readFully(magic)
                raf.readFully(iv)
                raf.readFully(storedTag)

                val isV2 = magic.contentEquals(AUDIO_MAGIC_V2)
                val isV1 = magic.contentEquals(AUDIO_MAGIC)
                if (!isV1 && !isV2) return@use false

                val macKey = if (isV2) deriveVaultMacKey(masterKey) else masterKey
                val mac = Mac.getInstance("HmacSHA256").apply {
                    init(SecretKeySpec(macKey, "HmacSHA256"))
                    update(magic)
                    update(iv)
                }

                val buf = ByteArray(64 * 1024)
                var firstCipherSample: ByteArray? = null
                while (true) {
                    val n = raf.read(buf)
                    if (n <= 0) break
                    if (firstCipherSample == null && n >= 16) {
                        firstCipherSample = buf.copyOfRange(0, 16)
                    }
                    mac.update(buf, 0, n)
                }
                val computedTag = mac.doFinal()
                if (!MessageDigest.isEqual(computedTag, storedTag)) return@use false

                val sample = firstCipherSample ?: return@use false
                val cipher = createSeekableAudioCipher(context, iv, 0L, useV2Keys = isV2)
                val plainHead = cipher.update(sample) ?: return@use false
                hasValidAudioContainerSignature(plainHead)
            }
        }.getOrDefault(false)
    }

    fun hasValidAudioContainerSignature(head: ByteArray): Boolean {
        if (head.size < 12) return false
        // MP4 / M4A: bytes 4..7 == "ftyp"
        val isMp4 = head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
        // WebM / Matroska EBML header: 0x1A 0x45 0xDF 0xA3
        val isWebm = (head[0].toInt() and 0xFF) == 0x1A && (head[1].toInt() and 0xFF) == 0x45 &&
            (head[2].toInt() and 0xFF) == 0xDF && (head[3].toInt() and 0xFF) == 0xA3
        // FLAC: "fLaC"
        val isFlac = head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() &&
            head[2] == 'a'.code.toByte() && head[3] == 'C'.code.toByte()
        // Ogg: "OggS"
        val isOgg = head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() &&
            head[2] == 'g'.code.toByte() && head[3] == 'S'.code.toByte()
        // MP3 ID3 or ADTS/MPEG frame sync (0xFF 0xE0+)
        val isMp3 = (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) ||
            ((head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0)
        // RIFF / WAV
        val isWav = head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte()
        return isMp4 || isWebm || isFlac || isOgg || isMp3 || isWav
    }

    fun deriveVaultEncKey(masterKey: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(masterKey, "HmacSHA256"))
            update("musify:vault:enc:v2".toByteArray(Charsets.UTF_8))
        }
        return mac.doFinal()
    }

    fun deriveVaultMacKey(masterKey: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(masterKey, "HmacSHA256"))
            update("musify:vault:mac:v2".toByteArray(Charsets.UTF_8))
        }
        return mac.doFinal()
    }

    fun createSeekableAudioCipher(context: Context, iv: ByteArray, byteOffset: Long, useV2Keys: Boolean = false): Cipher {
        val masterKey = getOrCreateAudioVaultKey(context)
        val keyBytes = if (useV2Keys) deriveVaultEncKey(masterKey) else masterKey
        val blockDelta = byteOffset / 16L
        val intraBlockSkip = (byteOffset % 16L).toInt()
        val adjustedIv = addCounterToIv(iv, blockDelta)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(adjustedIv))
        }
        if (intraBlockSkip > 0) {
            cipher.update(ByteArray(intraBlockSkip))
        }
        return cipher
    }

    private fun addCounterToIv(baseIv: ByteArray, blockDelta: Long): ByteArray {
        if (blockDelta == 0L) return baseIv.copyOf()
        val baseInt = BigInteger(1, baseIv)
        val updated = baseInt.add(BigInteger.valueOf(blockDelta))
        val raw = updated.toByteArray()
        val out = ByteArray(16)
        val srcStart = (raw.size - 16).coerceAtLeast(0)
        val copyLen = minOf(raw.size, 16)
        System.arraycopy(raw, srcStart, out, 16 - copyLen, copyLen)
        return out
    }

    fun encryptBackupWithPassphrase(plainJson: String, passphrase: String): ByteArray {
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_LEN).also { secureRandom.nextBytes(it) }
        val key = derivePassphraseKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        val cipherBytes = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val magic = "MVBK".toByteArray(Charsets.US_ASCII)
        return ByteBuffer.allocate(4 + 16 + GCM_IV_LEN + cipherBytes.size)
            .put(magic).put(salt).put(iv).put(cipherBytes).array()
    }

    fun decryptBackupWithPassphrase(blob: ByteArray, passphrase: String): String {
        if (blob.size <= 4 + 16 + GCM_IV_LEN) throw IllegalArgumentException("Invalid backup file")
        val magic = String(blob, 0, 4, Charsets.US_ASCII)
        if (magic != "MVBK") throw IllegalArgumentException("Not a valid Musify Vault backup")
        val salt = blob.copyOfRange(4, 20)
        val iv = blob.copyOfRange(20, 20 + GCM_IV_LEN)
        val cipherBytes = blob.copyOfRange(20 + GCM_IV_LEN, blob.size)
        val key = derivePassphraseKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    private fun derivePassphraseKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, 100_000, 256)
        return try {
            val encoded = factory.generateSecret(spec).encoded
            try {
                SecretKeySpec(encoded, "AES")
            } finally {
                encoded.fill(0)
            }
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /** Store a PIN using a per-PIN random salt and PBKDF2; never use a fixed salt. */
    fun hashPin(pin: String): String {
        require(pin.length == 4 && pin.all(Char::isDigit)) { "PIN must contain exactly four digits" }
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val iterations = 210_000
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        val derived = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return listOf("pbkdf2_pin_v1", iterations.toString(), salt.toHex(), derived.toHex()).joinToString("\$")
    }

    /** Supports legacy fixed-salt SHA-256 PINs and upgrades them on the next save. */
    fun verifyPin(pin: String, encoded: String): Boolean {
        if (pin.length != 4 || !pin.all(Char::isDigit)) return false
        if (!encoded.startsWith("pbkdf2_pin_v1\$")) {
            val legacy = MessageDigest.getInstance("SHA-256")
                .digest("musify_pin_salt_v1:$pin".toByteArray(Charsets.UTF_8))
            val expected = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull() ?: return false
            return MessageDigest.isEqual(legacy, expected)
        }
        val parts = encoded.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_pin_v1") return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it in 100_000..600_000 } ?: return false
        val salt = parts[2].hexToBytesOrNull() ?: return false
        val expected = parts[3].hexToBytesOrNull() ?: return false
        if (salt.size != 16 || expected.size != 32) return false
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        val actual = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return MessageDigest.isEqual(actual, expected)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytesOrNull(): ByteArray? {
        if (length % 2 != 0 || any { it.digitToIntOrNull(16) == null }) return null
        return runCatching { chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
    }
}
