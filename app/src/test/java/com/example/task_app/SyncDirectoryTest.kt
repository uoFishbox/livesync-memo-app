package com.example.task_app

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncDirectoryTest {
    @Test
    fun folderIncludesDescendantsButExcludesSiblingPrefixes() {
        val setup = LiveSyncSetup("https://couch.example.com".toHttpUrl(), "notes", "user", "password")
        val root = VaultConnection(setup, syncDirectory(" "))
        val selected = VaultConnection(setup, syncDirectory("  個人/メモ/  "))

        assertEquals("個人/メモ", selected.directory)
        assertTrue(selected.includes("個人/メモ/README.md"))
        assertTrue(selected.includes("個人/メモ/仕事/README.md"))
        assertFalse(selected.includes("個人/メモ帳/README.md"))
        assertFalse(selected.includes("個人/メモ.md"))
        assertTrue(root.includes("個人/メモ帳/README.md"))
        assertEquals(root.scope, selected.scope)
        assertNotEquals(root.cursorScope, selected.cursorScope)
    }

    @Test
    fun rejectsAbsoluteEmptyAndTraversalSegments() {
        for (directory in listOf("/Personal", "/", "C:/Notes", "a\\b", "a//b", "a/../b", "./a", ".obsidian")) {
            assertThrows(SetupException::class.java) { syncDirectory(directory) }
        }
    }
}
