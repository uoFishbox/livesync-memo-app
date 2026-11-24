package com.example.task_app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteDraftTest {
    private val initial = Note(scope = "vault", path = "note.md", remoteBody = "original", remoteRevision = "1-a")
    private val version = RemoteRevision("note.md", "2-b")

    @Test
    fun newDraftUsesTheRequestedIssueState() {
        val conflicted = initial.stageDraft("local", initial, null).copy(issue = CONFLICT)

        val preserved = conflicted.stageDraft("updated", conflicted, null, issue = conflicted.issue)
        val cleared = conflicted.stageDraft("updated", conflicted, null, issue = null)

        assertEquals(CONFLICT, preserved.issue)
        assertNull(cleared.issue)
    }

    @Test
    fun multipleAutosavesKeepLatestDraftWhenOlderUploadFinishes() {
        val first = initial.stageDraft("first", initial, null)
        val second = first.stageDraft("second", first, first)
        val latest = second.stageDraft("latest", second, first)

        val result = latest.acceptUpload(first, "first", version)

        assertEquals("latest", result.draft)
        assertEquals(latest.draftId, result.draftId)
        assertEquals("first", result.baseBody)
        assertEquals(version.revision, result.baseRevision)
        assertNull(result.issue)
    }

    @Test
    fun editDuringUploadUsesAcceptedRevisionEvenAfterDraftIsCleared() {
        val first = initial.stageDraft("first", initial, null)
        val accepted = first.acceptUpload(first, "first", version)

        val next = accepted.stageDraft("second", first, null)

        assertEquals("second", next.draft)
        assertEquals("first", next.baseBody)
        assertEquals(version.revision, next.baseRevision)
    }

    @Test
    fun divergentServerVersionPreservesNewerDraftForConflictResolution() {
        val first = initial.stageDraft("first", initial, null)
        val next = first.stageDraft("second", first, first)

        val result = next.acceptUpload(first, "server", version)

        assertEquals(CONFLICT, result.issue)
        assertEquals("first", result.baseBody)
        assertEquals("second", result.draft)
        assertEquals("server", result.remoteBody)
    }

    @Test
    fun serverMergeRetainsNonOverlappingEditsFromNewerDraft() {
        val first = initial.stageDraft("first\nkeep\nlast", initial, null)
        val next = first.stageDraft("second\nkeep\nlast", first, first)

        val result = next.acceptUpload(first, "first\nkeep\nserver", version)

        assertEquals("second\nkeep\nserver", result.draft)
        assertEquals(version.revision, result.baseRevision)
        assertNull(result.issue)
    }
}
