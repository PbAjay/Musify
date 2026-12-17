package com.ajayrajesh.musify.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import android.os.Environment
import android.provider.MediaStore
import com.ajayrajesh.musify.model.UserAccount
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.InstanceCreator
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Offline encrypted account & library backup stored at:
 *   Internal Storage / Documents / Musify / musify_profile.mbak
 *
 * Security v3 (MBK3):
 *  - Generates a fresh random 256-bit Data Encryption Key (DEK) per backup.
 *  - Wraps the DEK via PBKDF2-HMAC-SHA256 (100k iterations, random 16B salt) using a
 *    per-user backup secret (never a static source-code key when user passphrase/secret is set).
 *  - Encrypts the payload with AES-256-GCM and embeds version + header parameters.
 *  - Supports deletion tombstones so deleted accounts cannot be resurrected by older backups.
 *  - Seamlessly reads legacy MBK2 backups for zero-data-loss migration.
 */
class ExternalAccountBackup(private val context: Context) {

    data class ExternalBackupEnvelope(
        val version: Int = 3,
        val updatedAt: Long = System.currentTimeMillis(),
        val accounts: List<UserAccount> = emptyList(),
        val userLibraries: Map<String, String> = emptyMap(),
        val deletedAccountIds: Map<String, Long> = emptyMap(),
        val deletedUsernames: Map<String, Long> = emptyMap()
    )

    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(
            UserAccount::class.java,
            InstanceCreator<UserAccount> {
                UserAccount(
                    accountId = "",
                    username = "",
                    displayName = "",
                    dob = "",
                    passwordHash = ""
                )
            }
        )
        .registerTypeAdapter(
            ExternalBackupEnvelope::class.java,
            InstanceCreator<ExternalBackupEnvelope> { ExternalBackupEnvelope() }
        )
        .create()
    private val secureRandom = SecureRandom()

    fun saveBackup(
        accounts: List<UserAccount>,
        userLibraries: Map<String, String>,
        deletedAccountIds: Map<String, Long> = emptyMap(),
        deletedUsernames: Map<String, Long> = emptyMap(),
        passphrase: String? = null
    ): Boolean {
        if (accounts.isEmpty() && deletedAccountIds.isEmpty() && deletedUsernames.isEmpty()) return false
        return runCatching {
            val envelope = ExternalBackupEnvelope(
                version = 3,
                updatedAt = System.currentTimeMillis(),
                accounts = accounts,
                userLibraries = userLibraries,
                deletedAccountIds = deletedAccountIds,
                deletedUsernames = deletedUsernames
            )
            val json = gson.toJson(envelope)
            val cipherBytes = if (!passphrase.isNullOrBlank()) {
                encryptEnvelopeV3(json, passphrase)
            } else {
                // Auto-sync envelope encrypted with per-backup random DEK wrapped by per-installation secret
                encryptEnvelopeV3(json, getOrCreateInstallBackupSecret())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(cipherBytes)
            } else {
                writeViaLegacyFile(cipherBytes)
            }
        }.getOrDefault(false)
    }

    fun clearBackup(): Boolean {
        var cleared = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(MediaStore.MediaColumns._ID)
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val selectionArgs = arrayOf("musify_profile%", "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_DIR_NAME%")
            runCatching {
                resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    while (cursor.moveToNext()) {
                        val uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                        if (resolver.delete(uri, null, null) > 0) cleared = true
                    }
                }
            }
        }
        runCatching {
            @Suppress("DEPRECATION")
            val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val file = File(File(docs, BACKUP_DIR_NAME), BACKUP_FILE_NAME)
            if (file.exists() && file.delete()) cleared = true
        }
        return cleared
    }

    fun readAutoBackup(passphrase: String? = null): ExternalBackupEnvelope? {
        val candidates = mutableListOf<ExternalBackupEnvelope>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            readAllViaMediaStore(passphrase).forEach { candidates.add(it) }
        }
        readViaLegacyFile(passphrase)?.let { candidates.add(it) }
        if (candidates.isEmpty()) return null
        return mergeEnvelopes(candidates)
    }

    fun readFromUri(uri: Uri, passphrase: String? = null): ExternalBackupEnvelope? {
        return runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching null
            val json = decryptEnvelopeAnyVersion(raw, passphrase) ?: return@runCatching null
            gson.fromJson(json, ExternalBackupEnvelope::class.java)
        }.getOrNull()
    }

    /**
     * Merges multiple backup envelopes while strictly honoring deletion tombstones:
     * any account deleted at timestamp T >= account.createdAt is never resurrected.
     */
    fun mergeEnvelopes(list: List<ExternalBackupEnvelope>): ExternalBackupEnvelope {
        val sorted = list.sortedBy { it.updatedAt }
        val accountById = LinkedHashMap<String, UserAccount>()
        val libMap = LinkedHashMap<String, String>()
        val tombstonesById = LinkedHashMap<String, Long>()
        val tombstonesByUser = LinkedHashMap<String, Long>()
        var latestTs = 0L

        for (env in sorted) {
            if (env.updatedAt > latestTs) latestTs = env.updatedAt
            (env.deletedAccountIds ?: emptyMap()).forEach { (id, ts) ->
                val prev = tombstonesById[id] ?: 0L
                if (ts > prev) tombstonesById[id] = ts
            }
            (env.deletedUsernames ?: emptyMap()).forEach { (user, ts) ->
                val key = user.trim().lowercase()
                val prev = tombstonesByUser[key] ?: 0L
                if (ts > prev) tombstonesByUser[key] = ts
            }
        }

        for (env in sorted) {
            for (acc in (env.accounts ?: emptyList())) {
                val uKey = acc.username.orEmpty().trim().lowercase()
                if (uKey.isBlank()) continue
                val safeId = acc.accountId.orEmpty().ifBlank { uKey }
                val idDelTs = tombstonesById[safeId] ?: 0L
                val userDelTs = tombstonesByUser[uKey] ?: 0L
                val delTs = maxOf(idDelTs, userDelTs)
                if (delTs > 0L && delTs >= acc.createdAt) {
                    accountById.remove(safeId)
                    continue
                }
                accountById[safeId] = acc.copy(
                    accountId = safeId,
                    recoveryCodeHash = acc.recoveryCodeHash.orEmpty(),
                    avatarUri = acc.avatarUri.orEmpty(),
                    languages = acc.languages ?: emptyList(),
                    favoriteArtists = acc.favoriteArtists ?: emptyList()
                )
            }
            for ((user, libJson) in (env.userLibraries ?: emptyMap())) {
                val uKey = user.trim().lowercase()
                if ((tombstonesByUser[uKey] ?: 0L) > 0L) continue
                if (!libJson.isNullOrBlank()) {
                    libMap[uKey] = libJson
                }
            }
        }

        return ExternalBackupEnvelope(
            version = 3,
            updatedAt = latestTs,
            accounts = accountById.values.toList(),
            userLibraries = libMap,
            deletedAccountIds = tombstonesById,
            deletedUsernames = tombstonesByUser
        )
    }

    private fun getOrCreateInstallBackupSecret(): String {
        val prefs = context.applicationContext.getSharedPreferences(BACKUP_KEY_PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_INSTALL_SECRET, null)
        if (!existing.isNullOrBlank()) return existing
        val bytes = ByteArray(32).also { secureRandom.nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_INSTALL_SECRET, secret).apply()
        return secret
    }

    private fun deriveWrappingKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERS, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /**
     * Format MBK3:
     *   [4B "MBK3"][16B salt][12B wrapIv][48B wrappedDek (32B DEK + 16B GCM tag)][12B dataIv][ciphertext+tag]
     */
    internal fun encryptEnvelopeV3(plainJson: String, secret: String): ByteArray {
        val salt = ByteArray(SALT_LEN).also { secureRandom.nextBytes(it) }
        val wrapIv = ByteArray(IV_LEN).also { secureRandom.nextBytes(it) }
        val dataIv = ByteArray(IV_LEN).also { secureRandom.nextBytes(it) }
        val dek = ByteArray(32).also { secureRandom.nextBytes(it) }

        val wrapKey = deriveWrappingKey(secret, salt)
        val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, wrapKey, GCMParameterSpec(128, wrapIv))
        }
        val wrappedDek = wrapCipher.doFinal(dek) // 32 + 16 = 48 bytes

        val dataCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(128, dataIv))
        }
        val encPayload = dataCipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))

        return ByteArrayOutputStream(MAGIC_V3.size + SALT_LEN + IV_LEN + wrappedDek.size + IV_LEN + encPayload.size).apply {
            write(MAGIC_V3)
            write(salt)
            write(wrapIv)
            write(wrappedDek)
            write(dataIv)
            write(encPayload)
        }.toByteArray()
    }

    internal fun decryptEnvelopeV3(raw: ByteArray, secret: String): String? {
        val minHeader = 4 + SALT_LEN + IV_LEN + WRAPPED_DEK_LEN + IV_LEN
        if (raw.size <= minHeader) return null
        for (i in MAGIC_V3.indices) {
            if (raw[i] != MAGIC_V3[i]) return null
        }
        return runCatching {
            var pos = 4
            val salt = raw.copyOfRange(pos, pos + SALT_LEN); pos += SALT_LEN
            val wrapIv = raw.copyOfRange(pos, pos + IV_LEN); pos += IV_LEN
            val wrappedDek = raw.copyOfRange(pos, pos + WRAPPED_DEK_LEN); pos += WRAPPED_DEK_LEN
            val dataIv = raw.copyOfRange(pos, pos + IV_LEN); pos += IV_LEN
            val payload = raw.copyOfRange(pos, raw.size)

            val wrapKey = deriveWrappingKey(secret, salt)
            val dek = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(128, wrapIv))
            }.doFinal(wrappedDek)

            val plain = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(128, dataIv))
            }.doFinal(payload)
            String(plain, Charsets.UTF_8)
        }.getOrNull()
    }

    private fun decryptEnvelopeAnyVersion(raw: ByteArray, passphrase: String?): String? {
        if (raw.size < 4) return null
        val isV3 = MAGIC_V3.indices.all { raw[it] == MAGIC_V3[it] }
        if (isV3) {
            if (!passphrase.isNullOrBlank()) {
                decryptEnvelopeV3(raw, passphrase)?.let { return it }
            }
            return decryptEnvelopeV3(raw, getOrCreateInstallBackupSecret())
        }
        // Backward-compatible legacy MBK2 migration path (read-only; re-saved as MBK3 on next sync)
        return decryptLegacyV2(raw)
    }

    private fun decryptLegacyV2(raw: ByteArray): String? {
        if (raw.size <= HEADER_LEN_V2) return null
        for (i in MAGIC_V2.indices) {
            if (raw[i] != MAGIC_V2[i]) return null
        }
        val iv = raw.copyOfRange(MAGIC_V2.size, HEADER_LEN_V2)
        val payload = raw.copyOfRange(HEADER_LEN_V2, raw.size)
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            val legacyKey = SecretKeySpec(
                md.digest("Musify::AjayRajesh::OfflineProfileBackup::v2::Key".toByteArray(Charsets.UTF_8)),
                "AES"
            )
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, legacyKey, GCMParameterSpec(128, iv))
            }
            String(cipher.doFinal(payload), Charsets.UTF_8)
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeViaMediaStore(bytes: ByteArray): Boolean {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")

        val existingUri = findOwnedBackupUri(collection)
        if (existingUri != null) {
            val wrote = runCatching {
                resolver.openOutputStream(existingUri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } != null
            }.getOrDefault(false)
            if (wrote) return true
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_DIR_NAME")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val insertedUri = resolver.insert(collection, values) ?: return false
        return try {
            resolver.openOutputStream(insertedUri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return false
            val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(insertedUri, publish, null, null)
            true
        } catch (_: Exception) {
            runCatching { resolver.delete(insertedUri, null, null) }
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun findOwnedBackupUri(collection: Uri): Uri? {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf(BACKUP_FILE_NAME, "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_DIR_NAME%")
        return runCatching {
            resolver.query(
                collection, projection, selection, selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ContentUris.withAppendedId(collection, id)
                } else null
            }
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun readAllViaMediaStore(passphrase: String?): List<ExternalBackupEnvelope> {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("musify_profile%", "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_DIR_NAME%")
        val found = mutableListOf<ExternalBackupEnvelope>()

        runCatching {
            resolver.query(
                collection, projection, selection, selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                    readFromUri(uri, passphrase)?.let { found.add(it) }
                }
            }
        }
        return found
    }

    @Suppress("DEPRECATION")
    private fun writeViaLegacyFile(bytes: ByteArray): Boolean {
        val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(docs, BACKUP_DIR_NAME).apply { mkdirs() }
        val file = File(dir, BACKUP_FILE_NAME)
        val tmp = File(dir, "$BACKUP_FILE_NAME.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.writeBytes(bytes)
            tmp.delete()
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun readViaLegacyFile(passphrase: String?): ExternalBackupEnvelope? {
        return runCatching {
            val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val file = File(File(docs, BACKUP_DIR_NAME), BACKUP_FILE_NAME)
            if (!file.exists() || file.length() <= HEADER_LEN_V2) return@runCatching null
            val json = decryptEnvelopeAnyVersion(file.readBytes(), passphrase) ?: return@runCatching null
            gson.fromJson(json, ExternalBackupEnvelope::class.java)
        }.getOrNull()
    }

    companion object {
        const val BACKUP_DIR_NAME = "Musify"
        const val BACKUP_FILE_NAME = "musify_profile.mbak"
        private const val BACKUP_KEY_PREFS = "musify_backup_wrap_v3"
        private const val KEY_INSTALL_SECRET = "install_wrap_secret"
        private val MAGIC_V2 = byteArrayOf('M'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '2'.code.toByte())
        private val MAGIC_V3 = byteArrayOf('M'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '3'.code.toByte())
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val WRAPPED_DEK_LEN = 48
        private const val HEADER_LEN_V2 = 4 + IV_LEN
        private const val PBKDF2_ITERS = 100_000
    }
}
