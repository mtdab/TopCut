package com.topcut.editor.account

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountWorkspaceIdsTest {
    @Test
    fun acceptsOnlySafeWorkspaceDirectoryNames() {
        assertTrue(AccountWorkspaceIds.isValid(AccountWorkspaceIds.LEGACY_GUEST))
        assertTrue(AccountWorkspaceIds.isValid("guest_0123456789abcdef"))
        assertFalse(AccountWorkspaceIds.isValid("../projects"))
        assertFalse(AccountWorkspaceIds.isValid("Google/User"))
        assertFalse(AccountWorkspaceIds.isValid(""))
        assertFalse(AccountWorkspaceIds.isValid("x".repeat(73)))
    }

    @Test
    fun generatedGuestIdsAreSafeAndUnique() {
        val first = AccountWorkspaceIds.newGuestId()
        val second = AccountWorkspaceIds.newGuestId()
        assertTrue(AccountWorkspaceIds.isValid(first))
        assertTrue(AccountWorkspaceIds.isValid(second))
        assertTrue(first.startsWith("guest_"))
        assertFalse(first == second)
    }

    @Test
    fun legacyGuestIdentityIsStable() {
        assertTrue(AccountProfile.legacyGuest().id == "guest_local")
        assertTrue(AccountProfile.legacyGuest().provider == AccountProvider.GUEST)
    }
}
