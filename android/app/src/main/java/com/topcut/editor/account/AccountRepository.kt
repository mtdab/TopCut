package com.topcut.editor.account

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stores local account/workspace profiles. Google profiles may only be added by a
 * future verified OAuth flow; this repository intentionally does not fabricate them.
 */
class AccountRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        "topcut_accounts_v1",
        Context.MODE_PRIVATE
    )

    init {
        ensureDefaultGuest()
    }

    @Synchronized
    fun listAccounts(): List<AccountProfile> {
        ensureDefaultGuest()
        return readAccounts()
    }

    @Synchronized
    fun activeAccount(): AccountProfile {
        ensureDefaultGuest()
        val id = preferences.getString(KEY_ACTIVE_ACCOUNT, AccountWorkspaceIds.LEGACY_GUEST)
        return readAccounts().firstOrNull { it.id == id }
            ?: AccountProfile.legacyGuest()
    }

    @Synchronized
    fun switchAccount(accountId: String): AccountProfile? {
        if (!AccountWorkspaceIds.isValid(accountId)) return null
        val account = listAccounts().firstOrNull { it.id == accountId } ?: return null
        if (!preferences.edit().putString(KEY_ACTIVE_ACCOUNT, account.id).commit()) {
            throw IllegalStateException("Could not save the active workspace")
        }
        return account
    }

    @Synchronized
    fun createGuestWorkspace(name: String): AccountProfile {
        val cleanName = name.trim().take(48)
        require(cleanName.isNotEmpty()) { "Workspace name cannot be empty" }
        val profile = AccountProfile(
            id = AccountWorkspaceIds.newGuestId(),
            provider = AccountProvider.GUEST,
            displayName = cleanName
        )
        val accounts = readAccounts().toMutableList().apply { add(profile) }
        if (!writeAccountsAndActive(accounts, profile.id)) {
            throw IllegalStateException("Could not create the guest workspace")
        }
        return profile
    }

    /** Creates or refreshes a workspace only for a Firebase-authenticated Google UID. */
    @Synchronized
    fun getOrCreateGoogleWorkspace(
        firebaseUid: String,
        displayName: String?,
        email: String?
    ): AccountProfile {
        val accountId = AccountWorkspaceIds.googleWorkspaceId(firebaseUid)
        val accounts = readAccounts().toMutableList()
        val existing = accounts.firstOrNull { it.id == accountId }
        if (existing != null && existing.provider != AccountProvider.GOOGLE) {
            throw IllegalStateException("Account workspace identity conflict")
        }
        val profile = AccountProfile(
            id = accountId,
            provider = AccountProvider.GOOGLE,
            displayName = displayName?.trim().orEmpty()
                .ifBlank { "Google Account" }
                .take(48),
            email = email?.trim()?.takeIf { it.isNotBlank() }?.take(254)
        )
        val updated = accounts.filterNot { it.id == accountId } + profile
        if (!writeAccountsAndActive(updated, accountId)) {
            throw IllegalStateException("Could not save the Google account workspace")
        }
        return profile
    }

    /**
     * Copies the pre-account app data into the original Guest workspace.
     * Source data is never deleted. Missing files/keys are copied so interrupted
     * migrations can safely retry without overwriting data already in the target.
     */
    @Synchronized
    fun migrateLegacyGuestData() {
        ensureDefaultGuest()
        val guestProjects = File(
            appContext.filesDir,
            "accounts/${AccountWorkspaceIds.LEGACY_GUEST}/projects"
        )
        val legacyProjects = File(appContext.filesDir, "projects")
        if (!preferences.getBoolean(KEY_PROJECTS_MIGRATED, false)) {
            if (copyDirectoryMissingFiles(legacyProjects, guestProjects)) {
                preferences.edit().putBoolean(KEY_PROJECTS_MIGRATED, true).commit()
            }
        }

        migratePreferences("topcut_media", "topcut_media_${AccountWorkspaceIds.LEGACY_GUEST}")
        migratePreferences("topcut_effects", "topcut_effects_${AccountWorkspaceIds.LEGACY_GUEST}")
    }

    private fun ensureDefaultGuest() {
        val accounts = readAccounts().toMutableList()
        if (accounts.none { it.id == AccountWorkspaceIds.LEGACY_GUEST }) {
            accounts.add(0, AccountProfile.legacyGuest())
            if (!writeAccountsAndActive(accounts, preferences.getString(KEY_ACTIVE_ACCOUNT, null))) {
                throw IllegalStateException("Could not initialize the guest workspace")
            }
        }
        val activeId = preferences.getString(KEY_ACTIVE_ACCOUNT, null)
        if (accounts.none { it.id == activeId }) {
            if (!preferences.edit()
                    .putString(KEY_ACTIVE_ACCOUNT, AccountWorkspaceIds.LEGACY_GUEST)
                    .commit()) {
                throw IllegalStateException("Could not restore the active guest workspace")
            }
        }
    }

    private fun readAccounts(): List<AccountProfile> {
        val raw = preferences.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val profile = AccountProfile.fromJson(item) ?: continue
                    if (none { it.id == profile.id }) add(profile)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAccountsAndActive(accounts: List<AccountProfile>, activeId: String?): Boolean {
        val array = JSONArray().apply { accounts.forEach { put(it.toJson()) } }
        val editor = preferences.edit().putString(KEY_ACCOUNTS, array.toString())
        if (activeId != null && accounts.any { it.id == activeId }) {
            editor.putString(KEY_ACTIVE_ACCOUNT, activeId)
        } else if (accounts.none { it.id == preferences.getString(KEY_ACTIVE_ACCOUNT, null) }) {
            editor.putString(KEY_ACTIVE_ACCOUNT, AccountWorkspaceIds.LEGACY_GUEST)
        }
        return editor.commit()
    }

    private fun copyDirectoryMissingFiles(source: File, destination: File): Boolean {
        if (!source.exists()) return true
        if (!source.isDirectory) return false
        return try {
            val files = source.walkTopDown().filter { it.isFile }.toList()
            files.forEach { sourceFile ->
                val target = File(destination, sourceFile.relativeTo(source).path)
                if (!target.exists()) {
                    target.parentFile?.let { parent ->
                        if (!parent.exists() && !parent.mkdirs()) {
                            throw IllegalStateException("Cannot create migration directory")
                        }
                    }
                    sourceFile.copyTo(target, overwrite = false)
                }
            }
            files.all { sourceFile ->
                val target = File(destination, sourceFile.relativeTo(source).path)
                target.isFile && target.length() == sourceFile.length()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun migratePreferences(sourceName: String, destinationName: String) {
        val source = appContext.getSharedPreferences(sourceName, Context.MODE_PRIVATE)
        val destination = appContext.getSharedPreferences(destinationName, Context.MODE_PRIVATE)
        if (source.all.isEmpty()) return

        val destinationKeys = destination.all.keys
        val editor = destination.edit()
        var changed = false
        source.all.forEach { (key, value) ->
            if (key in destinationKeys) return@forEach
            changed = true
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> {
                    val strings = value.filterIsInstance<String>().toSet()
                    if (strings.size == value.size) editor.putStringSet(key, strings)
                }
            }
        }
        if (changed) editor.commit()
    }

    companion object {
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_ACTIVE_ACCOUNT = "active_account_id"
        private const val KEY_PROJECTS_MIGRATED = "legacy_projects_migrated"
    }
}
