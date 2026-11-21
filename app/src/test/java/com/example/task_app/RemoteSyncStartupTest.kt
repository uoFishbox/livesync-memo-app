package com.example.task_app

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSyncStartupTest {
    @Test
    fun resumesFromTheSavedCursorWithoutAProbeOrListing() = runBlocking {
        val states = mutableListOf<RemoteSyncStatus>()
        val cursor = startRemoteSync(
            localCursor = "10-saved",
            probe = { error("A checkpoint goes straight to the changes feed") },
            reconcile = { error("A checkpoint skips the listing") },
            status = states::add,
        )

        assertEquals("10-saved", cursor)
        assertTrue(states.isEmpty())
    }

    @Test
    fun takesTheInitialCursorBeforeListing() = runBlocking {
        val states = mutableListOf<RemoteSyncStatus>()
        val cursor = startRemoteSync(
            localCursor = null,
            probe = {
                assertTrue(states.isEmpty())
                "10-new"
            },
            reconcile = {
                assertEquals("10-new", it)
                assertEquals(listOf(RemoteSyncStatus.Listing), states)
            },
            status = states::add,
        )

        assertEquals("10-new", cursor)
        assertEquals(listOf(RemoteSyncStatus.Listing), states)
    }

    @Test
    fun doesNotReturnACursorWhenReconciliationFails() = runBlocking {
        val states = mutableListOf<RemoteSyncStatus>()
        val result = runCatching {
            startRemoteSync(
                localCursor = null,
                probe = { "11-new" },
                reconcile = { throw IOException("Reconciliation interrupted") },
                status = states::add,
            )
        }

        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(listOf(RemoteSyncStatus.Listing), states)
    }

    @Test
    fun doesNotListWhenTheProbeFails() = runBlocking {
        val states = mutableListOf<RemoteSyncStatus>()
        val result = runCatching {
            startRemoteSync(
                localCursor = null,
                probe = { throw IOException("Offline") },
                reconcile = { error("There is no connection") },
                status = states::add,
            )
        }

        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(states.isEmpty())
    }

    @Test
    fun parsesLiveAndDeletedDocumentsWithAnOpaqueCheckpoint() {
        val result = parseRemoteChanges(JSONObject("""
            {
              "results": [
                {"id": "f:note", "changes": [{"rev": "2-current"}]},
                {"id": "f:old", "changes": [{"rev": "3-tombstone"}], "deleted": true}
              ],
              "last_seq": "7-opaque",
              "pending": 2
            }
        """.trimIndent()))

        assertEquals("7-opaque", result.lastSeq)
        assertEquals(2L, result.pending)
        assertEquals(listOf(
            RemoteChange("f:note", "2-current", false),
            RemoteChange("f:old", "3-tombstone", true),
        ), result.entries)
    }

    @Test
    fun parsesAnIdleFeedWithANumericCheckpoint() {
        val result = parseRemoteChanges(JSONObject("""{"results":[],"last_seq":7,"pending":0}"""))
        assertEquals(RemoteChanges(emptyList(), "7", 0), result)
    }
}
