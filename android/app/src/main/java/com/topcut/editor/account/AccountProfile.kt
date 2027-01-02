package com.topcut.editor.account

import java.util.UUID
import java.security.MessageDigest

enum class AccountProvider {
    GUEST,
    GOOGLE
}

data class AccountProfile(
    val id: String,
    val provider: AccountProvider,
    val displayName: String,
    val email: String? = null
) {
    fun toJson() = org.json.JSONObject().apply {
        put("id", id)
        put("provider", provider.name.lowercase())
        put("displayName", displayName)
        put("email", email ?: org.json.JSONObject.NULL)
    }

    companion object {
        fun fromJson(json: org.json.JSONObject): AccountProfile? {
            val id = json.optString("id", "")
            if (!AccountWorkspaceIds.isValid(id)) return null
            val provider = when (json.optString("provider", "guest").lowercase()) {
                "google" -> AccountProvider.GOOGLE
                "guest" -> AccountProvider.GUEST
                else -> return null
            }
            val displayName = json.optString("displayName", "").trim()
                .ifBlank { if (provider == AccountProvider.GUEST) "Guest Workspace" else "Google Account" }
                .take(48)
            val email = json.optString("email", "").takeIf { it.isNotBlank() }
            return AccountProfile(id, provider, displayName, email)
        }

        fun legacyGuest() = AccountProfile(
            id = AccountWorkspaceIds.LEGACY_GUEST,
            provider = AccountProvider.GUEST,
            displayName = "Guest Workspace"
        )
    }
}

object AccountWorkspaceIds {
    const val LEGACY_GUEST = "guest_local"
    private val validPattern = Regex("[a-z0-9_]{1,72}")

    fun isValid(value: String): Boolean = validPattern.matches(value)

    fun newGuestId(): String = "guest_" + UUID.randomUUID().toString().replace("-", "")

    fun googleWorkspaceId(firebaseUid: String): String {
        require(firebaseUid.isNotBlank()) { "Firebase UID cannot be blank" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(firebaseUid.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { byte -> "%02x".format(byte) }
        return "google_$hex"
    }
}
