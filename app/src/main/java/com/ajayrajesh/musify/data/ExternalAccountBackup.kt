package com.ajayrajesh.musify.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ajayrajesh.musify.model.UserAccount
import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Offline encrypted account & library backup stored outside app-private storage at:
 *   Internal Storage / Documents / Musify / musify_profile.mbak
 *
 * Uses a deterministic app-derived AES-256-GCM key (NOT AndroidKeyStore) so the backup
 * remains 100% decryptable after Android "Clear Data" or even after Uninstall + Reinstall.
 */
class ExternalAccountBackup(private val context: Context) {

    data class ExternalBackupEnvelope(
        val version: Int = 2,
        val updatedAt: Long = System.currentTimeMillis(),
        val accounts: List<UserAccount> = emptyList(),
        val userLibraries: Map<String, String> = emptyMap()
    )

    private val gson = Gson()
    private val secureRandom = SecureRandom()

    fun saveBackup(accounts: List<UserAccount>, userLibraries: Map<String, String>): Boolean {
        if (accounts.isEmpty()) return false
        return runCatching {
            val envelope = ExternalBackupEnvelope(
                version = 2,
                updatedAt = System.currentTimeMillis(),
                accounts = accounts,
                userLibraries = userLibraries
            )
            val cipherBytes = encryptEnvelope(gson.toJson(envelope))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(cipherBytes)
            } else {
                writeViaLegacyFile(cipherBytes)
            }
        }.getOrDefault(false)
    }

    /**
     * Automatically searches Documents/Musify/ for an existing encrypted backup.
     * Succeeds automatically after Clear Data on Android 7-15 and after Uninstall on Android 7-10.
     */

    /**
     * Deletes or clears all external account backups in Documents/Musify/ so a deleted
     * account can never resurrect on the next launch.
     */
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

    fun readAutoBackup(): ExternalBackupEnvelope? {
        val candidates = mutableListOf<ExternalBackupEnvelope>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            readAllViaMediaStore().forEach { candidates.add(it) }
        }
        readViaLegacyFile()?.let { candidates.add(it) }

        if (candidates.isEmpty()) return null
        return mergeEnvelopes(candidates)
    }

    /**
     * Reads and decrypts a backup file selected by the user via Android's document picker
     * (used for 1-tap restore after a full Uninstall + Reinstall on Android 11+).
     */
    fun readFromUri(uri: Uri): ExternalBackupEnvelope? {
        return runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching null
            val json = decryptEnvelope(raw) ?: return@runCatching null
            gson.fromJson(json, ExternalBackupEnvelope::class.java)
        }.getOrNull()
    }

    private fun mergeEnvelopes(list: List<ExternalBackupEnvelope>): ExternalBackupEnvelope {
        val sorted = list.sortedBy { it.updatedAt }
        val accountMap = LinkedHashMap<String, UserAccount>()
        val libMap = LinkedHashMap<String, String>()
        var latestTs = 0L

        for (env in sorted) {
            if (env.updatedAt > latestTs) latestTs = env.updatedAt
            for (acc in env.accounts) {
                accountMap[acc.username.trim().lowercase()] = acc
            }
            for ((user, libJson) in env.userLibraries) {
                if (libJson.isNotBlank()) {
                    libMap[user.trim().lowercase()] = libJson
                }
            }
        }
        return ExternalBackupEnvelope(
            version = 2,
            updatedAt = latestTs,
            accounts = accountMap.values.toList(),
            userLibraries = libMap
        )
    }

    private fun writeViaMediaStore(bytes: ByteArray): Boolean {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")

        // Overwrite existing app-owned backup file in Documents/Musify/ so no duplicates pile up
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
            val publish = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publish, null, null)
            true
        } catch (_: Exception) {
            runCatching { resolver.delete(insertedUri, null, null) }
            false
        }
    }

    private fun findOwnedBackupUri(collection: Uri): Uri? {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf(BACKUP_FILE_NAME, "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_DIR_NAME%")
        return runCatching {
            resolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ContentUris.withAppendedId(collection, id)
                } else null
            }
        }.getOrNull()
    }

    private fun readAllViaMediaStore(): List<ExternalBackupEnvelope> {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("musify_profile%", "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_DIR_NAME%")
        val found = mutableListOf<ExternalBackupEnvelope>()

        runCatching {
            resolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                    readFromUri(uri)?.let { found.add(it) }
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
        file.writeBytes(bytes)
        return true
    }

    @Suppress("DEPRECATION")
    private fun readViaLegacyFile(): ExternalBackupEnvelope? {
        return runCatching {
            val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val file = File(File(docs, BACKUP_DIR_NAME), BACKUP_FILE_NAME)
            if (!file.exists() || file.length() <= HEADER_LEN) return@runCatching null
            val json = decryptEnvelope(file.readBytes()) ?: return@runCatching null
            gson.fromJson(json, ExternalBackupEnvelope::class.java)
        }.getOrNull()
    }

    private fun deriveBackupKey(): SecretKeySpec {
        val md = MessageDigest.getInstance("SHA-256")
        val keyBytes = md.digest("Musify::AjayRajesh::OfflineProfileBackup::v2::Key".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun encryptEnvelope(plainJson: String): ByteArray {
        val iv = ByteArray(IV_LEN).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, deriveBackupKey(), GCMParameterSpec(128, iv))
        }
        val enc = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return ByteArrayOutputStream(MAGIC.size + iv.size + enc.size).apply {
            write(MAGIC)
            write(iv)
            write(enc)
        }.toByteArray()
    }

    private fun decryptEnvelope(raw: ByteArray): String? {
        if (raw.size <= HEADER_LEN) return null
        for (i in MAGIC.indices) {
            if (raw[i] != MAGIC[i]) return null
        }
        val iv = raw.copyOfRange(MAGIC.size, HEADER_LEN)
        val payload = raw.copyOfRange(HEADER_LEN, raw.size)
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, deriveBackupKey(), GCMParameterSpec(128, iv))
            }
            String(cipher.doFinal(payload), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        const val BACKUP_DIR_NAME = "Musify"
        const val BACKUP_FILE_NAME = "musify_profile.mbak"
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '2'.code.toByte())
        private const val IV_LEN = 12
        private const val HEADER_LEN = 4 + IV_LEN
    }
}
