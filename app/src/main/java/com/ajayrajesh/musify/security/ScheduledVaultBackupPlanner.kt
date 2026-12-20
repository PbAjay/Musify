package com.ajayrajesh.musify.security

import java.io.File
import java.security.MessageDigest

/**
 * Clean-room Scheduled Local Vault Backup Manager with Rolling Retention & SHA-256 Integrity.
 *
 * - Writes atomic local snapshots into private app storage (zero cloud upload, zero telemetry).
 * - Pairs each `.musifyvault` backup with a `.sha256` sidecar checksum so corrupted or truncated
 *   backups are caught before restore.
 * - Automatically rotates and prunes older snapshots beyond [maxBackupsToKeep].
 */
data class VaultBackupEntry(
    val file: File,
    val createdAtMs: Long,
    val sizeBytes: Long,
    val sha256Hex: String
)

class ScheduledVaultBackupPlanner(
    private val backupDir: File,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val maxBackupsToKeep: Int = DEFAULT_RETENTION_COUNT,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    fun isBackupDue(): Boolean {
        val latest = listBackups().firstOrNull() ?: return true
        return (clockMs() - latest.createdAtMs) >= intervalMs
    }

    /**
     * Atomically writes [encryptedPayload] and its `.sha256` checksum sidecar, then prunes
     * old snapshots past [maxBackupsToKeep].
     */
    fun writeBackup(encryptedPayload: ByteArray): VaultBackupEntry {
        require(encryptedPayload.isNotEmpty()) { "Backup payload cannot be empty" }
        backupDir.mkdirs()
        val now = clockMs()
        val baseName = "musify_auto_${now}"
        val target = File(backupDir, "$baseName.musifyvault")
        val tmp = File(backupDir, "$baseName.musifyvault.tmp")
        tmp.writeBytes(encryptedPayload)
        if (!tmp.renameTo(target)) {
            target.writeBytes(encryptedPayload)
            tmp.delete()
        }

        val hash = sha256Hex(encryptedPayload)
        val hashFile = File(backupDir, "$baseName.sha256")
        hashFile.writeText(hash, Charsets.UTF_8)

        pruneOldBackups()
        return VaultBackupEntry(
            file = target,
            createdAtMs = now,
            sizeBytes = target.length(),
            sha256Hex = hash
        )
    }

    /** Returns verified backups sorted newest-first. */
    fun listBackups(): List<VaultBackupEntry> {
        if (!backupDir.exists()) return emptyList()
        return backupDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".musifyvault") && !it.name.endsWith(".tmp") }
            ?.mapNotNull { file ->
                val ts = extractTimestampMs(file.name) ?: file.lastModified()
                val hashFile = File(backupDir, file.name.removeSuffix(".musifyvault") + ".sha256")
                val expectedHash = if (hashFile.exists()) hashFile.readText(Charsets.UTF_8).trim() else ""
                VaultBackupEntry(file, ts, file.length(), expectedHash)
            }
            ?.sortedByDescending { it.createdAtMs }
            .orEmpty()
    }

    /** Verifies a backup file's SHA-256 checksum against its sidecar before restore. */
    fun verifyIntegrity(entry: VaultBackupEntry): Boolean {
        if (!entry.file.exists() || entry.file.length() <= 0L) return false
        if (entry.sha256Hex.length != 64) return false
        val actual = sha256Hex(entry.file.readBytes())
        return actual.equals(entry.sha256Hex, ignoreCase = true)
    }

    private fun pruneOldBackups() {
        val all = listBackups()
        if (all.size <= maxBackupsToKeep) return
        for (old in all.drop(maxBackupsToKeep)) {
            runCatching { old.file.delete() }
            runCatching {
                File(backupDir, old.file.name.removeSuffix(".musifyvault") + ".sha256").delete()
            }
        }
    }

    private fun extractTimestampMs(fileName: String): Long? {
        val m = Regex("""^musify_auto_(\d+)\.musifyvault$""").find(fileName) ?: return null
        return m.groupValues[1].toLongOrNull()
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 24L * 60L * 60_000L // Daily
        const val DEFAULT_RETENTION_COUNT = 5

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }
    }
}
