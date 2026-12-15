package com.ajayrajesh.musify.data

import android.content.Context
import com.ajayrajesh.musify.model.UserAccount
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.security.MessageDigest

class UserAccountStore(context: Context) {

    private val prefs = MusifyVaultCrypto.openEncryptedPreferences(context, "musify_accounts_vault")
    private val gson = Gson()

    fun getAllAccounts(): List<UserAccount> {
        val json = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<UserAccount>>() {}.type
            gson.fromJson<List<UserAccount>>(json, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun saveAllAccounts(list: List<UserAccount>) {
        prefs.edit().putString(KEY_ACCOUNTS, gson.toJson(list)).apply()
    }

    fun getCurrentUser(): UserAccount? {
        val activeUsername = prefs.getString(KEY_ACTIVE_USER, null)?.trim().orEmpty()
        if (activeUsername.isBlank()) return null
        return getAllAccounts().firstOrNull { it.username.equals(activeUsername, ignoreCase = true) }
    }

    fun signUp(
        username: String,
        password: String,
        dob: String,
        displayName: String
    ): Result<UserAccount> {
        val cleanUser = username.trim().lowercase()
        val cleanDob = dob.trim()
        val cleanName = displayName.trim().ifBlank { username.trim() }

        if (cleanUser.length < 3) return Result.failure(IllegalArgumentException("Username must be at least 3 characters"))
        if (password.length < 4) return Result.failure(IllegalArgumentException("Password must be at least 4 characters"))
        if (cleanDob.length < 6) return Result.failure(IllegalArgumentException("Enter your Date of Birth (DD/MM/YYYY)"))

        val existing = getAllAccounts()
        if (existing.any { it.username.equals(cleanUser, ignoreCase = true) }) {
            return Result.failure(IllegalArgumentException("Username '$cleanUser' already exists. Please log in."))
        }

        val account = UserAccount(
            username = cleanUser,
            displayName = cleanName,
            dob = cleanDob,
            passwordHash = hashPassword(cleanUser, password)
        )
        saveAllAccounts(existing + account)
        prefs.edit().putString(KEY_ACTIVE_USER, cleanUser).apply()
        return Result.success(account)
    }

    fun login(username: String, password: String): Result<UserAccount> {
        val cleanUser = username.trim().lowercase()
        val account = getAllAccounts().firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
            ?: return Result.failure(IllegalArgumentException("Account '$cleanUser' not found"))

        if (account.passwordHash != hashPassword(cleanUser, password)) {
            return Result.failure(IllegalArgumentException("Incorrect password"))
        }

        prefs.edit().putString(KEY_ACTIVE_USER, account.username).apply()
        return Result.success(account)
    }

    fun resetPasswordWithDob(username: String, dob: String, newPassword: String): Result<UserAccount> {
        val cleanUser = username.trim().lowercase()
        val cleanDob = normalizeDob(dob)
        if (newPassword.length < 4) {
            return Result.failure(IllegalArgumentException("New password must be at least 4 characters"))
        }
        val accounts = getAllAccounts()
        val target = accounts.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
            ?: return Result.failure(IllegalArgumentException("Account '$cleanUser' not found"))

        if (normalizeDob(target.dob) != cleanDob) {
            return Result.failure(IllegalArgumentException("Date of Birth does not match our records"))
        }

        val updatedAccount = target.copy(passwordHash = hashPassword(cleanUser, newPassword))
        val updatedList = accounts.map { if (it.username.equals(cleanUser, ignoreCase = true)) updatedAccount else it }
        saveAllAccounts(updatedList)
        prefs.edit().putString(KEY_ACTIVE_USER, updatedAccount.username).apply()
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
        saveAllAccounts(all)
        return updated
    }

    fun logout() {
        prefs.edit().remove(KEY_ACTIVE_USER).apply()
    }

    private fun normalizeDob(raw: String): String =
        raw.trim().replace("-", "/").replace(".", "/").replace(" ", "")

    private fun hashPassword(username: String, password: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("musify_auth_v145:$username:$password".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val KEY_ACCOUNTS = "accounts_json"
        const val KEY_ACTIVE_USER = "active_username"
    }
}
