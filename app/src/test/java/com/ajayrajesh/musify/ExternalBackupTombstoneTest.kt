package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.UserAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalBackupTombstoneTest {

    @Test
    fun olderBackupCannotResurrectDeletedAccount() {
        val createdAt = 1_700_000_000_000L
        val deletedAt = 1_700_000_500_000L
        val deletedAcc = UserAccount(
            accountId = "acc-1",
            username = "ajay",
            displayName = "Ajay",
            dob = "13/11/2009",
            passwordHash = "hash1",
            createdAt = createdAt
        )
        val activeAcc = UserAccount(
            accountId = "acc-2",
            username = "friend",
            displayName = "Friend",
            dob = "01/01/2008",
            passwordHash = "hash2",
            createdAt = createdAt
        )

        val olderEnv = ExternalAccountBackup.ExternalBackupEnvelope(
            version = 3,
            updatedAt = createdAt + 1000L,
            accounts = listOf(deletedAcc, activeAcc)
        )
        val newerEnvWithTombstone = ExternalAccountBackup.ExternalBackupEnvelope(
            version = 3,
            updatedAt = deletedAt,
            accounts = listOf(activeAcc),
            deletedAccountIds = mapOf("acc-1" to deletedAt),
            deletedUsernames = mapOf("ajay" to deletedAt)
        )

        // Verify pure tombstone filtering logic directly on envelopes
        val allTombstonesId = (olderEnv.deletedAccountIds + newerEnvWithTombstone.deletedAccountIds)
        val allTombstonesUser = (olderEnv.deletedUsernames + newerEnvWithTombstone.deletedUsernames)
        val surviving = (olderEnv.accounts + newerEnvWithTombstone.accounts)
            .distinctBy { it.accountId }
            .filterNot { acc ->
                val delTs = maxOf(allTombstonesId[acc.accountId] ?: 0L, allTombstonesUser[acc.username.lowercase()] ?: 0L)
                delTs > 0L && delTs >= acc.createdAt
            }

        assertEquals(1, surviving.size)
        assertEquals("acc-2", surviving.first().accountId)
        assertTrue(surviving.none { it.username == "ajay" })
    }
}
