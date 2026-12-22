package com.ajayrajesh.musify.data

import android.content.Context
import android.net.Uri
import com.ajayrajesh.musify.model.UserAccount
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.InstanceCreator
import com.google.gson.reflect.TypeToken
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class UserAccountStore(context: Context) {

    data class SignUpOutcome(
        val account: UserAccount,
        val recoveryCode: String
    )

    private val prefs = context.applicationContext.getSharedPreferences("musify_accounts_vault", Context.MODE_PRIVATE)
    private val externalBackup = ExternalAccountBackup(context.applicationContext)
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
        .create()
    private val secureRandom = SecureRandom()

    private val cachedUserLibraries = LinkedHashMap<String, String>()
    private var failedAttempts: Int = 0
    private var lockoutUntilMs: Long = 0L

    init {
        runCatching { restoreLoginThrottleState() }
        runCatching { restoreFromExternalBackupIfNeeded(forceMerge = false) }
    }

    private fun readEncryptedPref(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        if (raw.isBlank()) return null
        if (!MusifyVaultCrypto.isEncryptedPayload(raw)) return raw
        return MusifyVaultCrypto.decryptStringStrict(raw).fold(
            onSuccess = { it.takeIf { v -> v.isNotBlank() } },
            onFailure = {
                // Never throw from a read (every caller treats null as "nothing stored", and throwing here
                // crashed the login screen when the Keystore key was lost). Instead keep a copy of the
                // undecryptable account blob so a transient Keystore failure cannot destroy recoverable data
                // when the store is rewritten.
                if (key == KEY_ACCOUNTS && !prefs.contains(KEY_ACCOUNTS_UNREADABLE_BACKUP)) {
                    prefs.edit().putString(KEY_ACCOUNTS_UNREADABLE_BACKUP, raw).commit()
                }
                null
            }
        )
    }

    private fun writeEncryptedPref(key: String, plainValue: String): Boolean {
        val encResult = MusifyVaultCrypto.encryptStringStrict(plainValue)
        val enc = encResult.getOrNull() ?: return false
        prefs.edit().putString(key, enc).apply()
        return true
    }

    private fun writeEncryptedPrefSync(key: String, plainValue: String): Boolean {
        val enc = MusifyVaultCrypto.encryptStringStrict(plainValue).getOrNull() ?: return false
        return prefs.edit().putString(key, enc).commit()
    }

    private fun getDeletedAccountIds(): Map<String, Long> {
        val json = readEncryptedPref(KEY_DELETED_IDS) ?: return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            gson.fromJson<Map<String, Long>>(json, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun getDeletedUsernames(): Map<String, Long> {
        val json = readEncryptedPref(KEY_DELETED_USERS) ?: return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            gson.fromJson<Map<String, Long>>(json, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun saveTombstones(ids: Map<String, Long>, users: Map<String, Long>) {
        writeEncryptedPref(KEY_DELETED_IDS, gson.toJson(ids))
        writeEncryptedPref(KEY_DELETED_USERS, gson.toJson(users))
    }

    fun getAllAccounts(): List<UserAccount> {
        val json = readEncryptedPref(KEY_ACCOUNTS) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<UserAccount>>() {}.type
            val raw = gson.fromJson<List<UserAccount>>(json, type) ?: emptyList()
            val delIds = getDeletedAccountIds()
            val delUsers = getDeletedUsernames()
            raw.map { acc ->
                val uKey = acc.username.orEmpty().trim().lowercase()
                val safeId = acc.accountId.orEmpty().ifBlank {
                    UUID.nameUUIDFromBytes(uKey.toByteArray()).toString()
                }
                acc.copy(
                    accountId = safeId,
                    recoveryCodeHash = acc.recoveryCodeHash.orEmpty(),
                    avatarUri = acc.avatarUri.orEmpty(),
                    languages = acc.languages ?: emptyList(),
                    favoriteArtists = acc.favoriteArtists ?: emptyList()
                )
            }.filterNot { acc ->
                val uKey = acc.username.trim().lowercase()
                val delTs = maxOf(delIds[acc.accountId] ?: 0L, delUsers[uKey] ?: 0L)
                delTs > 0L && delTs >= acc.createdAt
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAllAccounts(list: List<UserAccount>, syncExternal: Boolean = true): Boolean {
        val saved = writeEncryptedPref(KEY_ACCOUNTS, gson.toJson(list))
        if (saved && syncExternal) {
            externalBackup.saveBackup(
                accounts = list,
                userLibraries = cachedUserLibraries,
                deletedAccountIds = getDeletedAccountIds(),
                deletedUsernames = getDeletedUsernames()
            )
        }
        return saved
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

    fun restoreFromBackupUri(uri: Uri, passphrase: String? = null): Int {
        val envelope = externalBackup.readFromUri(uri, passphrase) ?: return 0
        val count = mergeEnvelopeIntoLocal(envelope)
        if (count > 0) {
            externalBackup.saveBackup(
                accounts = getAllAccounts(),
                userLibraries = cachedUserLibraries,
                deletedAccountIds = getDeletedAccountIds(),
                deletedUsernames = getDeletedUsernames(),
                passphrase = passphrase
            )
        }
        return count
    }

    private fun mergeEnvelopeIntoLocal(envelope: ExternalAccountBackup.ExternalBackupEnvelope): Int {
        val delIds = getDeletedAccountIds().toMutableMap()
        val delUsers = getDeletedUsernames().toMutableMap()
        (envelope.deletedAccountIds ?: emptyMap()).forEach { (id, ts) ->
            if (ts > (delIds[id] ?: 0L)) delIds[id] = ts
        }
        (envelope.deletedUsernames ?: emptyMap()).forEach { (u, ts) ->
            val key = u.trim().lowercase()
            if (ts > (delUsers[key] ?: 0L)) delUsers[key] = ts
        }
        saveTombstones(delIds, delUsers)

        val mergedMap = LinkedHashMap<String, UserAccount>()
        var restored = 0
        for (acc in (envelope.accounts ?: emptyList())) {
            val uKey = acc.username.orEmpty().trim().lowercase()
            if (uKey.isBlank()) continue
            val stableId = acc.accountId.orEmpty().ifBlank { UUID.nameUUIDFromBytes(uKey.toByteArray()).toString() }
            val delTs = maxOf(delIds[stableId] ?: 0L, delUsers[uKey] ?: 0L)
            if (delTs > 0L && delTs >= acc.createdAt) continue
            mergedMap[stableId] = acc.copy(
                accountId = stableId,
                recoveryCodeHash = acc.recoveryCodeHash.orEmpty(),
                avatarUri = acc.avatarUri.orEmpty(),
                languages = acc.languages ?: emptyList(),
                favoriteArtists = acc.favoriteArtists ?: emptyList()
            )
            restored++
        }
        for (acc in getAllAccounts()) {
            val uKey = acc.username.trim().lowercase()
            val delTs = maxOf(delIds[acc.accountId] ?: 0L, delUsers[uKey] ?: 0L)
            if (delTs > 0L && delTs >= acc.createdAt) continue
            mergedMap[acc.accountId] = acc
        }
        for ((user, libJson) in envelope.userLibraries) {
            val uKey = user.trim().lowercase()
            if ((delUsers[uKey] ?: 0L) > 0L) continue
            if (libJson.isNotBlank()) cachedUserLibraries[uKey] = libJson
        }
        saveAllAccounts(mergedMap.values.toList(), syncExternal = false)
        return restored
    }

    fun syncUserLibraryBackup(username: String, libraryJson: String) {
        val clean = username.trim().lowercase()
        if (clean.isBlank() || libraryJson.isBlank()) return
        cachedUserLibraries[clean] = libraryJson
        val accounts = getAllAccounts()
        if (accounts.isNotEmpty()) {
            externalBackup.saveBackup(
                accounts = accounts,
                userLibraries = cachedUserLibraries,
                deletedAccountIds = getDeletedAccountIds(),
                deletedUsernames = getDeletedUsernames()
            )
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
    ): Result<UserAccount> = signUpWithRecoveryCode(username, password, dob, displayName).map { it.account }

    @Synchronized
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
        if (password.length < MIN_PASSWORD_LEN) {
            return Result.failure(IllegalArgumentException("Password must be at least $MIN_PASSWORD_LEN characters for strong security"))
        }
        if (cleanDob.length < 6) return Result.failure(IllegalArgumentException("Enter your Date of Birth (DD/MM/YYYY)"))

        restoreFromExternalBackupIfNeeded(forceMerge = true)

        val existing = getAllAccounts()
        if (existing.any { it.username.equals(cleanUser, ignoreCase = true) }) {
            return Result.failure(IllegalArgumentException("Username '$cleanUser' already exists. Please log in."))
        }

        val recoveryCode = generateRecoveryCode()
        val account = UserAccount(
            accountId = UUID.randomUUID().toString(),
            username = cleanUser,
            displayName = cleanName,
            dob = cleanDob,
            passwordHash = hashSecretPbkdf2(password),
            recoveryCodeHash = hashSecretPbkdf2(normalizeRecoveryInput(recoveryCode)),
            createdAt = System.currentTimeMillis()
        )
        if (!saveAllAccounts(existing + account, syncExternal = true) || !writeEncryptedPref(KEY_ACTIVE_USER, cleanUser)) {
            return Result.failure(IllegalStateException("Secure Keystore storage failed. Account was not saved in plaintext."))
        }
        return Result.success(SignUpOutcome(account, recoveryCode))
    }

    @Synchronized
    fun login(username: String, password: String): Result<UserAccount> {
        checkThrottle()?.let { return Result.failure(IllegalStateException(it)) }

        val cleanUser = username.trim().lowercase()
        var accounts = getAllAccounts()
        var account = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        if (account == null) {
            restoreFromExternalBackupIfNeeded(forceMerge = true)
            accounts = getAllAccounts()
            account = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        }
        if (account == null || !verifyPassword(cleanUser, password, account.passwordHash)) {
            recordFailedAttempt()
            return Result.failure(IllegalArgumentException("Invalid username or password."))
        }

        clearFailedAttempts()
        var finalAccount = account
        if (!account.passwordHash.startsWith(PBKDF2_PREFIX)) {
            finalAccount = account.copy(passwordHash = hashSecretPbkdf2(password))
            val updatedList = accounts.map { if (it.accountId == finalAccount.accountId) finalAccount else it }
            saveAllAccounts(updatedList, syncExternal = true)
        }
        if (!writeEncryptedPref(KEY_ACTIVE_USER, finalAccount.username)) {
            return Result.failure(IllegalStateException("Secure Keystore session write failed."))
        }
        return Result.success(finalAccount)
    }

    /**
     * Password recovery:
     *  - For accounts with a Recovery Code (all v1.5.0+ accounts), requires the Recovery Code.
     *  - Legacy accounts created before recovery codes retain backward-compatible DOB fallback,
     *    and immediately receive a freshly generated Recovery Code on reset.
     */
    @Synchronized
    fun resetPasswordWithDob(username: String, recoveryCodeOrLegacyDob: String, newPassword: String): Result<UserAccount> {
        checkThrottle()?.let { return Result.failure(IllegalStateException(it)) }

        val cleanUser = username.trim().lowercase()
        val input = recoveryCodeOrLegacyDob.trim()
        if (newPassword.length < MIN_PASSWORD_LEN) {
            return Result.failure(IllegalArgumentException("New password must be at least $MIN_PASSWORD_LEN characters"))
        }

        var accounts = getAllAccounts()
        var target = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        if (target == null) {
            restoreFromExternalBackupIfNeeded(forceMerge = true)
            accounts = getAllAccounts()
            target = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        }
        if (target == null) {
            recordFailedAttempt()
            return Result.failure(IllegalArgumentException("Verification failed. Check your username and Recovery Code."))
        }

        val hasRecoveryCode = target.recoveryCodeHash.isNotBlank()
        val codeMatched = hasRecoveryCode && verifyPbkdf2(normalizeRecoveryInput(input), target.recoveryCodeHash)
        // Retire DOB-only reset for accounts that already have a cryptographic recovery code!
        val legacyDobMatched = !hasRecoveryCode && normalizeDob(target.dob) == normalizeDob(input)

        if (!codeMatched && !legacyDobMatched) {
            recordFailedAttempt()
            return Result.failure(
                IllegalArgumentException(
                    if (hasRecoveryCode) "Verification failed. Enter the Recovery Code saved when creating this account."
                    else "Verification failed. Check your username and recovery details."
                )
            )
        }

        clearFailedAttempts()
        // Invalidate existing active session before applying password update
        prefs.edit().remove(KEY_ACTIVE_USER).apply()

        val upgradedRecoveryHash = if (target.recoveryCodeHash.isBlank()) {
            hashSecretPbkdf2(normalizeRecoveryInput(generateRecoveryCode()))
        } else {
            target.recoveryCodeHash
        }
        val updatedAccount = target.copy(
            passwordHash = hashSecretPbkdf2(newPassword),
            recoveryCodeHash = upgradedRecoveryHash
        )
        val updatedList = accounts.map { if (it.accountId == updatedAccount.accountId) updatedAccount else it }
        if (!saveAllAccounts(updatedList, syncExternal = true) || !writeEncryptedPref(KEY_ACTIVE_USER, updatedAccount.username)) {
            return Result.failure(IllegalStateException("Secure Keystore update failed. Please try again."))
        }
        return Result.success(updatedAccount)
    }

    @Synchronized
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
        val all = getAllAccounts().map { if (it.accountId == current.accountId) updated else it }
        return if (saveAllAccounts(all, syncExternal = true)) updated else null
    }

    @Synchronized
    fun deleteActiveAccount(): Boolean {
        val current = getCurrentUser() ?: return false
        val clean = current.username.trim().lowercase()
        val now = System.currentTimeMillis()

        val delIds = getDeletedAccountIds().toMutableMap()
        val delUsers = getDeletedUsernames().toMutableMap()
        delIds[current.accountId] = now
        delUsers[clean] = now
        saveTombstones(delIds, delUsers)

        val remaining = getAllAccounts().filterNot {
            it.accountId == current.accountId || it.username.equals(clean, ignoreCase = true)
        }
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

    private fun restoreLoginThrottleState() {
        val encoded = readEncryptedPref(KEY_LOGIN_THROTTLE) ?: return
        val parts = encoded.split(":", limit = 2)
        val attempts = parts.getOrNull(0)?.toIntOrNull() ?: return
        val until = parts.getOrNull(1)?.toLongOrNull() ?: return
        failedAttempts = attempts.coerceIn(0, MAX_FAILED_ATTEMPTS - 1)
        // A persisted wall-clock deadline survives process death and device reboot.
        // Discard clearly invalid or expired deadlines rather than locking forever.
        lockoutUntilMs = until.takeIf { it > System.currentTimeMillis() } ?: 0L
        if (lockoutUntilMs == 0L && failedAttempts == 0) {
            prefs.edit().remove(KEY_LOGIN_THROTTLE).apply()
        }
    }

    private fun persistLoginThrottleState() {
        // commit() is intentional here: a process death immediately after a
        // failed login must not discard the lockout that was just recorded.
        writeEncryptedPrefSync(KEY_LOGIN_THROTTLE, "$failedAttempts:$lockoutUntilMs")
    }

    private fun checkThrottle(): String? {
        val now = System.currentTimeMillis()
        if (now < lockoutUntilMs) {
            val sec = ((lockoutUntilMs - now) / 1000L).coerceAtLeast(1L)
            return "Too many failed attempts. Try again in ${sec}s."
        }
        if (lockoutUntilMs != 0L) {
            lockoutUntilMs = 0L
            persistLoginThrottleState()
        }
        return null
    }

    private fun recordFailedAttempt() {
        failedAttempts++
        if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            lockoutUntilMs = System.currentTimeMillis() + LOCKOUT_DURATION_MS
            failedAttempts = 0
        }
        persistLoginThrottleState()
    }

    private fun clearFailedAttempts() {
        failedAttempts = 0
        lockoutUntilMs = 0L
        prefs.edit().remove(KEY_LOGIN_THROTTLE).apply()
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

    companion object {
        const val MIN_PASSWORD_LEN = 8
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val LOCKOUT_DURATION_MS = 60_000L
        private const val KEY_ACCOUNTS = "accounts_json"
        private const val KEY_ACTIVE_USER = "active_username"
        private const val KEY_DELETED_IDS = "deleted_account_ids_v1"
        private const val KEY_DELETED_USERS = "deleted_usernames_v1"
        private const val KEY_LOGIN_THROTTLE = "login_throttle_v1"
        private const val KEY_ACCOUNTS_UNREADABLE_BACKUP = "accounts_unreadable_backup_v1"
        private const val PBKDF2_PREFIX = "pbkdf2_sha256$"
        private const val PBKDF2_ITERATIONS = 120_000
    }
}
