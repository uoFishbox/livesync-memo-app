package com.example.task_app

import java.time.LocalDate
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyNotesTest {
    @Test
    fun createsPathsInTheConfiguredFolderOrVaultRoot() {
        val setup = LiveSyncSetup("https://couch.example.com".toHttpUrl(), "notes", "user", "password")
        val date = LocalDate.of(2024, 2, 9)

        assertEquals("Personal/Daily/2024-02-09.md", VaultConnection(setup, "Personal/Daily").dailyNotePath(date))
        assertEquals("2024-02-09.md", VaultConnection(setup).dailyNotePath(date))
    }

    @Test
    fun groupsSameDateAcrossFoldersAndKeepsOriginalPaths() {
        val root = NoteSummary("2024-02-29.md")
        val nested = NoteSummary("Personal/Daily/2024-02-29.md", hasDraft = true, isPendingUpload = true)
        val nextDay = NoteSummary("Daily/2024-03-01.md")

        assertEquals(
            mapOf(
                LocalDate.of(2024, 2, 29) to listOf(root, nested),
                LocalDate.of(2024, 3, 1) to listOf(nextDay),
            ),
            listOf(root, nested, nextDay).toVaultOverviewData().dates,
        )
    }

    @Test
    fun excludesInvalidDatesAndOtherFileNames() {
        val notes = listOf(
            "Daily/2023-02-29.md",
            "Daily/2024-04-31.md",
            "Daily/2024-13-01.md",
            "Daily/2024-2-09.md",
            "Daily/2024-02-09-summary.md",
            "2024-02-09.md/README.md",
            "Daily/2024-02-09.txt",
        ).map { NoteSummary(it) }

        assertEquals(emptyMap<LocalDate, List<NoteSummary>>(), notes.toVaultOverviewData().dates)
    }

    @Test
    fun countsSyncStatesEvenForNotesOutsideTheCalendar() {
        val overview = listOf(
            NoteSummary("README.md", hasDraft = true, isPendingUpload = true),
            NoteSummary("conflict.md", issue = CONFLICT),
            NoteSummary("remote-conflict.md", issue = COUCH_CONFLICT),
            NoteSummary("rejected.md", issue = REJECTED),
        ).toVaultOverviewData()

        assertTrue(overview.hasNotes)
        assertTrue(overview.dates.isEmpty())
        assertEquals(1, overview.pending)
        assertEquals(2, overview.conflicts)
        assertEquals(1, overview.rejected)
    }
}
