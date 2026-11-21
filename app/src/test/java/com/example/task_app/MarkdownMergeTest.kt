package com.example.task_app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarkdownMergeTest {
    @Test
    fun mergesDisjointEditsAndPreservesLineEndings() {
        assertEquals(
            "A\r\nb\r\nC\r\n",
            mergeMarkdown("a\r\nb\r\nc\r\n", "A\r\nb\r\nc\r\n", "a\r\nb\r\nC\r\n"),
        )
    }

    @Test
    fun keepsAnIdenticalChangeOnceAlongsideIndependentEdits() {
        assertEquals(
            "A\nb\nC\n",
            mergeMarkdown("a\nb\nc\n", "A\nb\nc\n", "A\nb\nC\n"),
        )
    }

    @Test
    fun mergesInsertionWithAnUnrelatedDeletion() {
        assertEquals(
            "intro\na\nb\nd\n",
            mergeMarkdown("a\nb\nc\nd\n", "intro\na\nb\nc\nd\n", "a\nb\nd\n"),
        )
    }

    @Test
    fun leavesOverlappingEditsForReview() {
        assertNull(mergeMarkdown("a\nb\n", "a\nAndroid\n", "a\nObsidian\n"))
        assertNull(mergeMarkdown("a\nb", "a\nlocal\nb", "a\nremote\nb"))
    }
}
