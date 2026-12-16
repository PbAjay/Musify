package com.ajayrajesh.musify.data

import android.content.Context
import android.net.Uri
import com.ajayrajesh.musify.model.UserAccount
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class UserAccountStore(context: Context) {

    data class SignUpOutcome(
        val account: UserAccount,
        val recoveryCode: String
    )

    private val prefs = context.applicationContext.getSharedPreferences("musify_accounts_vault", Context.MODE_PRIVATE)
    private val externalBackup = ExternalAccountBackup(context.applicationContext)
    private val gson = Gson()
    private val secureRandom = SecureRandom()

    private val cachedUserLibraries = LinkedHashMap<String, String>()

    init {
        restoreFromExternalBackupIfNeeded(forceMerge = false)
    }

    private fun readEncryptedPref(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        if (raw.isBlank()) return null
        return if (MusifyVaultCrypto.isEncryptedPayload(raw)) {
            MusifyVaultCrypto.decryptString(raw).takeIf { it.isNotBlank() }
        } else {
            raw
        }
    }

    private fun writeEncryptedPref(key: String, plainValue: String) {
        val enc = MusifyVaultCrypto.encryptString(plainValue)
        prefs.edit().putString(key, enc).apply()
    }

    fun getAllAccounts(): List<UserAccount> {
        val json = readEncryptedPref(KEY_ACCOUNTS) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<UserAccount>>() {}.type
            gson.fromJson<List<UserAccount>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun saveAllAccounts(list: List<UserAccount>, syncExternal: Boolean = true) {
        writeEncryptedPref(KEY_ACCOUNTS, gson.toJson(list))
        if (syncExternal) {
            externalBackup.saveBackup(list, cachedUserLibraries)
        }
    }

    fun getCurrentUser(): UserAccount? {
        val activeUsername = readEncryptedPref(KEY_ACTIVE_USER)?.trim().orEmpty()
        if (activeUsername.isBlank()) return null
        return getAllAccounts().firstOrNull { it.username.equals(activeUsername, ignoreCase = true) }
    }

    fun restoreFromExternalBackupIfNeeded(forceMerge: Boolean = false): Int {
        val local = getAllAccounts()
        if (!forceMerge && local.isNotEmpty()) return local.size
        val envelope = externalBackup.readAutoBackup() ?: return local.size
        return mergeEnvelopeIntoLocal(envelope)
    }

    fun restoreFromBackupUri(uri: Uri): Int {
        val envelope = externalBackup.readFromUri(uri) ?: return 0
        val count = mergeEnvelopeIntoLocal(envelope)
        if (count > 0) {
            externalBackup.saveBackup(getAllAccounts(), cachedUserLibraries)
        }
        return count
    }

    private fun mergeEnvelopeIntoLocal(envelope: ExternalAccountBackup.ExternalBackupEnvelope): Int {
        if (envelope.accounts.isEmpty()) return 0
        val mergedMap = LinkedHashMap<String, UserAccount>()
        for (acc in envelope.accounts) {
            mergedMap[acc.username.trim().lowercase()] = acc
        }
        for (acc in getAllAccounts()) {
            mergedMap[acc.username.trim().lowercase()] = acc
        }
        for ((user, libJson) in envelope.userLibraries) {
            if (libJson.isNotBlank()) {
                cachedUserLibraries[user.trim().lowercase()] = libJson
            }
        }
        val mergedList = mergedMap.values.toList()
        saveAllAccounts(mergedList, syncExternal = false)
        return envelope.accounts.size
    }

    fun syncUserLibraryBackup(username: String, libraryJson: String) {
        val clean = username.trim().lowercase()
        if (clean.isBlank() || libraryJson.isBlank()) return
        cachedUserLibraries[clean] = libraryJson
        val accounts = getAllAccounts()
        if (accounts.isNotEmpty()) {
            externalBackup.saveBackup(accounts, cachedUserLibraries)
        }
    }

    fun getBackedUpLibraryJson(username: String): String? {
        val clean = username.trim().lowercase()
        cachedUserLibraries[clean]?.let { if (it.isNotBlank()) return it }
        val envelope = externalBackup.readAutoBackup() ?: return null
        envelope.userLibraries.forEach { (u, json) ->
            if (json.isNotBlank()) cachedUserLibraries[u.trim().lowercase()] = json
        }
        return cachedUserLibraries[clean]
    }

    fun signUp(
        username: String,
        password: String,
        dob: String,
        displayName: String
    ): Result<UserAccount> {
        return signUpWithRecoveryCode(username, password, dob, displayName).map { it.account }
    }

    fun signUpWithRecoveryCode(
        username: String,
        password: String,
        dob: String,
        displayName: String
    ): Result<SignUpOutcome> {
        val cleanUser = username.trim().lowercase()
        val cleanDob = dob.trim()
        val cleanName = displayName.trim().ifBlank { username.trim() }

        if (cleanUser.length < 3) return Result.failure(IllegalArgumentException("Username must be at least 3 characters"))
        if (password.length < 4) return Result.failure(IllegalArgumentException("Password must be at least 4 characters"))
        if (cleanDob.length < 6) return Result.failure(IllegalArgumentException("Enter your Date of Birth (DD/MM/YYYY)"))

        restoreFromExternalBackupIfNeeded(forceMerge = true)

        val existing = getAllAccounts()
        if (existing.any { it.username.equals(cleanUser, ignoreCase = true) }) {
            return Result.failure(IllegalArgumentException("Username '$cleanUser' already exists. Please log in."))
        }

        val recoveryCode = generateRecoveryCode()
        val account = UserAccount(
            username = cleanUser,
            displayName = cleanName,
            dob = cleanDob,
            passwordHash = hashSecretPbkdf2(password),
            recoveryCodeHash = hashSecretPbkdf2(normalizeRecoveryInput(recoveryCode))
        )
        saveAllAccounts(existing + account, syncExternal = true)
        writeEncryptedPref(KEY_ACTIVE_USER, cleanUser)
        return Result.success(SignUpOutcome(account, recoveryCode))
    }

    fun login(username: String, password: String): Result<UserAccount> {
        val cleanUser = username.trim().lowercase()
        var accounts = getAllAccounts()
        var account = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        if (account == null) {
            restoreFromExternalBackupIfNeeded(forceMerge = true)
            accounts = getAllAccounts()
            account = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        }
        if (account == null) {
            return Result.failure(IllegalArgumentException("Invalid username or password."))
        }

        val verified = verifyPassword(cleanUser, password, account.passwordHash)
        if (!verified) {
            return Result.failure(IllegalArgumentException("Invalid username or password."))
        }

        // Transparent security migration: upgrade legacy unsalted SHA-256 hash -> salted PBKDF2-HMAC-SHA256
        var finalAccount = account
        if (!account.passwordHash.startsWith(PBKDF2_PREFIX)) {
            finalAccount = account.copy(passwordHash = hashSecretPbkdf2(password))
            val updatedList = accounts.map { if (it.username.equals(cleanUser, ignoreCase = true)) finalAccount else it }
            saveAllAccounts(updatedList, syncExternal = true)
        }

        writeEncryptedPref(KEY_ACTIVE_USER, finalAccount.username)
        return Result.success(finalAccount)
    }

    /**
     * Recovers password via Recovery Code (preferred) or Date of Birth (backward-compatible).
     * Uses uniform non-enumerating errors so attackers cannot probe valid usernames.
     */
    fun resetPasswordWithDob(username: String, dobOrRecoveryCode: String, newPassword: String): Result<UserAccount> {
        val cleanUser = username.trim().lowercase()
        val input = dobOrRecoveryCode.trim()
        if (newPassword.length < 4) {
            return Result.failure(IllegalArgumentException("New password must be at least 4 characters"))
        }
        var accounts = getAllAccounts()
        var target = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        if (target == null) {
            restoreFromExternalBackupIfNeeded(forceMerge = true)
            accounts = getAllAccounts()
            target = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        }
        if (target == null) {
            return Result.failure(IllegalArgumentException("Verification failed. Check your username and DOB or Recovery Code."))
        }

        val dobMatched = normalizeDob(target.dob) == normalizeDob(input)
        val codeMatched = target.recoveryCodeHash.isNotBlank() &&
            verifyPbkdf2(normalizeRecoveryInput(input), target.recoveryCodeHash)

        if (!dobMatched && !codeMatched) {
            return Result.failure(IllegalArgumentException("Verification failed. Check your username and DOB or Recovery Code."))
        }

        val updatedAccount = target.copy(passwordHash = hashSecretPbkdf2(newPassword))
        val updatedList = accounts.map { if (it.username.equals(cleanUser, ignoreCase = true)) updatedAccount else it }
        saveAllAccounts(updatedList, syncExternal = true)
        writeEncryptedPref(KEY_ACTIVE_USER, updatedAccount.username)
        return Result.success(updatedAccount)
    }

    fun updateActiveProfile(
        displayName: String? = null,
        dob: String? = null,
        avatarUri: String? = null,
        languages: List<String>? = null,
        favoriteArtists: List<String>? = null
    ): UserAccount? {
        val current = getCurrentUser() ?: return null
        val updated = current.copy(
            displayName = displayName?.trim()?.ifBlank { current.displayName } ?: current.displayName,
            dob = dob?.trim()?.ifBlank { current.dob } ?: current.dob,
            avatarUri = avatarUri ?: current.avatarUri,
            languages = languages ?: current.languages,
            favoriteArtists = favoriteArtists ?: current.favoriteArtists
        )
        val all = getAllAccounts().map { if (it.username.equals(current.username, ignoreCase = true)) updated else it }
        saveAllAccounts(all, syncExternal = true)
        return updated
    }

    fun deleteActiveAccount(): Boolean {
        val current = getCurrentUser() ?: return false
        val clean = current.username.trim().lowercase()
        val remaining = getAllAccounts().filterNot { it.username.equals(clean, ignoreCase = true) }
        cachedUserLibraries.remove(clean)
        prefs.edit().remove(KEY_ACTIVE_USER).apply()
        if (remaining.isEmpty()) {
            saveAllAccounts(emptyList(), syncExternal = false)
            externalBackup.clearBackup()
        } else {
            saveAllAccounts(remaining, syncExternal = true)
        }
        return true
    }

    fun logout() {
        prefs.edit().remove(KEY_ACTIVE_USER).apply()
    }

    private fun generateRecoveryCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val chars = CharArray(12) { alphabet[secureRandom.nextInt(alphabet.length)] }
        val raw = String(chars)
        return "${raw.substring(0, 4)}-${raw.substring(4, 8)}-${raw.substring(8, 12)}"
    }

    private fun normalizeRecoveryInput(raw: String): String =
        raw.trim().uppercase().replace("-", "").replace(" ", "")

    private fun normalizeDob(raw: String): String =
        raw.trim().replace("-", "/").replace(".", "/").replace(" ", "")

    private fun hashSecretPbkdf2(secret: String, iterations: Int = PBKDF2_ITERATIONS): String {
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val derived = derivePbkdf2Bytes(secret, salt, iterations)
        return "$PBKDF2_PREFIX$iterations$${salt.toHex()}$${derived.toHex()}"
    }

    private fun verifyPassword(username: String, password: String, storedHash: String): Boolean {
        if (storedHash.startsWith(PBKDF2_PREFIX)) {
            return verifyPbkdf2(password, storedHash)
        }
        // Backward compatibility with legacy v1.4.5-v1.4.7 SHA-256 accounts
        val legacy = legacySha256(username, password)
        return MessageDigest.isEqual(legacy.toByteArray(Charsets.UTF_8), storedHash.toByteArray(Charsets.UTF_8))
    }

    private fun verifyPbkdf2(secret: String, encoded: String): Boolean {
        val parts = encoded.split("$")
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iterations = parts[1].toIntOrNull()?.coerceIn(10_000, 600_000) ?: return false
        val salt = hexToBytes(parts[2]) ?: return false
        val expected = hexToBytes(parts[3]) ?: return false
        val actual = derivePbkdf2Bytes(secret, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun derivePbkdf2Bytes(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return factory.generateSecret(spec).encoded
    }

    private fun legacySha256(username: String, password: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("musify_auth_v145:$username:$password".toByteArray(Charsets.UTF_8))
        return bytes.toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    private companion object {
        const val KEY_ACCOUNTS = "accounts_json"
        const val KEY_ACTIVE_USER = "active_username"
        const val PBKDF2_PREFIX = "pbkdf2_sha256$"
        const val PBKDF2_ITERATIONS = 120_000
    }
}
