package com.example.task_app

import java.time.LocalDate
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private const val POST_TIMESTAMP = "2026-11-23T20:53:53.582+09:00"
private const val POST_INFO = "wr $POST_TIMESTAMP"
private val postTime = OffsetDateTime.parse(POST_TIMESTAMP)

class SnsPostsTest {
    @Test
    fun createsPostsAtTheEndOfAnExistingNote() {
        val original = "# 日記\r\n\r\n~~~\r\n従来のコードブロック\r\n~~~"
        val body = checkNotNull(appendSnsPost(original, "新しい投稿\n続き", postTime))

        assertEquals(original + "\r\n\r\n## Posts\r\n\r\n```$POST_INFO\r\n新しい投稿\r\n続き\r\n```\r\n", body)
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()
        assertEquals("新しい投稿\n続き\n", post.markdown)
        assertEquals("新しい投稿\n続き", post.editableMarkdown)
        assertEquals(postTime, post.publishedAt)
    }

    @Test
    fun appendsInsidePostsBeforeTheNextSection() {
        val before = "# 日記\n\n## Posts\n\n```$POST_INFO\n既存の投稿\n```\n\n"
        val after = "  ## メモ\n\n本文\n"
        val body = checkNotNull(appendSnsPost(before + after, "新しい投稿", postTime))

        assertEquals(before + "```$POST_INFO\n新しい投稿\n```\n\n" + after, body)
        val posts = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body)))
        assertEquals(listOf("新しい投稿\n", "既存の投稿\n"), posts.map { it.markdown })
    }

    @Test
    fun keepsSubheadingsInsidePostsAndIgnoresHeadingsInCode() {
        val before = "~~~\n## Posts\n~~~\n\n## Posts\n\n### 小見出し\n\n本文\n\n"
        val after = "# 次の日記"
        val body = checkNotNull(appendSnsPost(before + after, "投稿", postTime))

        assertEquals(before + "```$POST_INFO\n投稿\n```\n\n" + after, body)
    }

    @Test
    fun reusesPostsAtTheEndOfTheNote() {
        val body = checkNotNull(appendSnsPost("## Posts", "投稿", postTime))

        assertEquals("## Posts\n\n```$POST_INFO\n投稿\n```\n", body)
    }

    @Test
    fun keepsMarkdownCodeFencesInsideASinglePost() {
        val markdown = "```kotlin\nval number = 1\n```\n\n~~~~\n別のブロック\n~~~~"
        val body = checkNotNull(appendSnsPost("", markdown, postTime))

        assertEquals("## Posts\n\n````$POST_INFO\n$markdown\n````\n", body)
        val posts = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body)))
        assertEquals(listOf("$markdown\n"), posts.map { it.markdown })
    }

    @Test
    fun editsOnlyTheSelectedPostEvenWhenPostsShareATimestampAndBody() {
        val original = "# 日記\r\n\r\n```$POST_INFO\r\n同じ投稿\r\n```\r\n\r\n" +
            "```$POST_INFO metadata\r\n同じ投稿\r\n```\r\n\r\n- [ ] ノートのタスク\r\n"
        val posts = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", original)))
        val selected = posts.first()
        val content = "更新\n```kotlin\nval number = 1\n```"

        assertFalse(selected.actionId == posts.last().actionId)
        assertEquals(original, selected.applyEdit(original, selected.editableMarkdown))
        assertEquals(
            original.replace("```$POST_INFO metadata\r\n同じ投稿\r\n```",
                "````$POST_INFO metadata\r\n更新\r\n```kotlin\r\nval number = 1\r\n```\r\n````"),
            selected.applyEdit(original, content),
        )
        assertNull(selected.applyEdit("$original\r\n同期された変更", content))
    }

    @Test
    fun preservesTrailingBlankLinesWhenSavingAnEdit() {
        val original = "~~~$POST_INFO\r\n投稿\r\n\r\n~~~\r\n"
        val note = DailyNoteBody("2026-11-23.md", original)
        val post = dailyNotePosts(listOf(note)).single()

        assertEquals("投稿\n", post.editableMarkdown)
        assertEquals(original, post.applyEdit(original, post.editableMarkdown))
        assertEquals(original.replace("投稿", "更新"), post.applyEdit(original, "更新\n"))
    }

    @Test
    fun deletesOnlyTheSelectedPostAndRejectsStaleNotes() {
        for (lineBreak in listOf("\n", "\r\n", "\r")) {
            val block = listOf("~~~$POST_INFO", "投稿", "~~~").joinToString(lineBreak)
            val before = listOf("# 日記", "", block, "").joinToString(lineBreak) + lineBreak
            val after = "## メモ" + lineBreak + "本文"
            val original = before + block + lineBreak + after
            val selected = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", original))).first()

            assertEquals(before + after, selected.applyDeletion(original))
            assertNull(selected.applyDeletion(before + after))
            assertNull(selected.applyDeletion(original + lineBreak + "同期された変更"))

            val standalone = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", block))).single()
            assertEquals("", standalone.applyDeletion(block))
        }
    }

    @Test
    fun keepsLaterContentInTheListItemWhenDeletingItsFirstPost() {
        val body = "- ~~~$POST_INFO\n  投稿\n  ~~~\n  残す本文\n- 次の項目"
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()

        assertEquals("- \n  残す本文\n- 次の項目", post.applyDeletion(body))
    }

    @Test
    fun deletesRepliesIndividuallyAndKeepsRepliesWhenDeletingTheirParent() {
        val original = checkNotNull(appendSnsPost("", "親投稿", postTime))
        val note = DailyNoteBody("2026-11-23.md", original)
        val parent = dailyNotePosts(listOf(note)).single()
        val body = checkNotNull(parent.appendReply(original, "返信", postTime.plusMinutes(1)))
        val thread = snsThreads(dailyNotePosts(listOf(note.copy(body = body)))).single()
        val reply = thread.replies.single()

        val withoutReply = checkNotNull(reply.applyDeletion(body))
        assertEquals(listOf("親投稿\n"), dailyNotePosts(listOf(note.copy(body = withoutReply))).map { it.markdown })
        val withoutParent = checkNotNull(thread.post.applyDeletion(body))
        assertEquals(listOf("返信\n"), dailyNotePosts(listOf(note.copy(body = withoutParent))).map { it.markdown })
    }

    @Test
    fun appendsRepliesToTheParentNoteAndShowsThemInChronologicalOrder() {
        val parentTimestamp = "2026-11-05T21:02:33.160+09:00"
        val parentBlock = "```wr $parentTimestamp\ntopic\n```"
        val note = DailyNoteBody("daily/2026-11-05.md", "## Posts\n\n$parentBlock\n")
        val parent = dailyNotePosts(listOf(note)).single()
        val firstTime = OffsetDateTime.parse("2026-11-23T22:24:37.589+09:00")
        val secondTime = OffsetDateTime.parse("2026-11-23T22:29:16.020+09:00")
        val first = checkNotNull(parent.appendReply(note.body, "reply1", firstTime))
        val updated = checkNotNull(parent.appendReply(first, "reply2", secondTime))

        assertEquals(
            note.body + "\n```wr 2026-11-23T22:24:37.589+09:00\n" +
                "replied: [[2026-11-23]]\nto: $parentTimestamp\nreply1\n```\n" +
                "\n```wr 2026-11-23T22:29:16.02+09:00\n" +
                "replied: [[2026-11-23]]\nto: $parentTimestamp\nreply2\n```\n",
            updated,
        )
        val cache = SnsPostCache()
        val sameTimestampInAnotherNote = DailyNoteBody("daily/2026-11-06.md", parentBlock)
        val threads = snsThreads(cache.posts(listOf(note.copy(body = updated), sameTimestampInAnotherNote)))
        val thread = threads.single { it.post.source.note.path == note.path }
        assertTrue(threads.single { it.post.source.note.path != note.path }.replies.isEmpty())
        val parentHtml = cache.render(thread.post).html
        val replyLink = """href="$SnsReplyScheme:${thread.post.actionId}" aria-label="返信"><svg"""
        assertTrue(parentHtml.contains(replyLink))
        assertTrue(parentHtml.contains("""href="$SnsCopyScheme:${thread.post.actionId}">コピー</a>"""))
        assertTrue(parentHtml.contains("""href="$SnsDeleteScheme:${thread.post.actionId}">削除</a>"""))
        assertEquals(listOf("reply1\n", "reply2\n"), thread.replies.map { it.markdown })
        for (reply in thread.replies) {
            val html = cache.render(reply).html
            assertTrue(html.contains("<p>${reply.markdown.trim()}</p>"))
            assertFalse(html.contains("replied:"))
            assertFalse(html.contains(parentTimestamp))
            assertFalse(html.contains(SnsReplyScheme))
            assertTrue(html.contains("""href="$SnsCopyScheme:${reply.actionId}">コピー</a>"""))
            assertTrue(html.contains("""href="$SnsDeleteScheme:${reply.actionId}">削除</a>"""))
            val time = """<time datetime="${reply.publishedAt}" data-epoch-second="${reply.publishedAt.toEpochSecond()}"></time>"""
            assertTrue(html.contains(time))
        }
    }

    @Test
    fun sortsThreadsByTheLatestActivityAcrossNotesAndOffsets() {
        val parentTime = OffsetDateTime.parse("2026-11-05T21:02:33.160+09:00")
        val original = checkNotNull(appendSnsPost("", "topic", parentTime))
        val note = DailyNoteBody("2026-11-05.md", original)
        val parent = dailyNotePosts(listOf(note)).single()
        val firstReplyAt = OffsetDateTime.parse("2026-11-23T22:24:00Z")
        val latestReplyAt = OffsetDateTime.parse("2026-11-23T23:30:00Z")
        val anotherPostAt = OffsetDateTime.parse("2026-11-24T08:00:00+09:00")
        val another = DailyNoteBody(
            "2026-11-24.md",
            checkNotNull(appendSnsPost("", "another post", anotherPostAt)),
        )
        val first = checkNotNull(parent.appendReply(original, "first reply", firstReplyAt))
        assertEquals(
            listOf("another post", "topic"),
            snsThreads(dailyNotePosts(listOf(note.copy(body = first), another))).map { it.post.markdown.trim() },
        )

        val updated = checkNotNull(parent.appendReply(first, "latest reply", latestReplyAt))
        val threads = snsThreads(dailyNotePosts(listOf(note.copy(body = updated), another)))
        assertEquals(listOf("topic", "another post"), threads.map { it.post.markdown.trim() })
        assertEquals(listOf(latestReplyAt, anotherPostAt), threads.map { it.latestActivityAt })
        assertEquals(parentTime, threads.first().post.publishedAt)
        assertEquals(parentTime.toEpochSecond(), note.latestSnsActivity())
        assertEquals(latestReplyAt.toEpochSecond(), note.copy(body = updated).latestSnsActivity())
    }

    @Test
    fun excludesNonPostsFromTheActivityIndex() {
        val body = "~~~\n```$POST_INFO\n例\n```\n~~~\n\n" +
            "~~~$POST_INFO\nreplied: [[2026-11-23]]\nto: $POST_TIMESTAMP\n~~~\n\n" +
            "```$POST_INFO\n閉じていない投稿"
        assertNull(DailyNoteBody("2026-11-23.md", body).latestSnsActivity())
    }

    @Test
    fun prioritizesOnlyOpenTasksAndSchedulesForTheSelectedNoteDate() {
        val selectedDate = LocalDate.of(2026, 11, 25)
        val otherDate = selectedDate.minusDays(1)
        val selectedNote = DailyNoteBody(
            "daily/$selectedDate.md",
            """
                ~~~wr 2026-11-20T08:00:00Z
                - [ ] 提出する
                ~~~

                ~~~wr 2026-11-21T08:00:00Z
                - [x] 完了したタスク
                12:00〜13:00 昼休み
                ~~~

                ~~~wr 2026-11-22T08:00:00Z
                - [x] 完了済み
                ~~~
            """.trimIndent(),
        )
        val otherNote = DailyNoteBody("daily/$otherDate.md", "~~~$POST_INFO\n- [ ] 別の日のタスク\n~~~")
        val cache = SnsPostCache()
        val threads = snsThreads(cache.posts(listOf(selectedNote, otherNote)))

        val (priority, other) = cache.partitionThreads(threads, selectedDate)
        assertEquals(listOf(threads[2], threads[3]), priority)
        assertEquals(listOf(threads[0], threads[1]), other)
        assertEquals(listOf(threads[0]), cache.partitionThreads(threads, otherDate).first)
        assertEquals(emptyList<SnsThread>() to threads, cache.partitionThreads(threads, otherDate.minusDays(1)))

        val updated = selectedNote.copy(body = selectedNote.body.replace("- [ ] 提出する", "- [x] 提出する"))
        val updatedThreads = snsThreads(cache.posts(listOf(updated, otherNote)))
        val (updatedPriority, updatedOther) = cache.partitionThreads(updatedThreads, selectedDate)
        assertEquals(listOf(updatedThreads[2]), updatedPriority)
        assertEquals(listOf(updatedThreads[0], updatedThreads[1], updatedThreads[3]), updatedOther)
    }

    @Test
    fun prioritizesAnEntireThreadWhenItsReplyContainsAnOpenTask() {
        val date = LocalDate.of(2026, 11, 25)
        val body = checkNotNull(appendSnsPost("", "親投稿", postTime))
        val note = DailyNoteBody("daily/$date.md", body)
        val parent = dailyNotePosts(listOf(note)).single()
        val withReply = checkNotNull(parent.appendReply(body, "- [ ] 返信のタスク", postTime.plusMinutes(1)))
        val cache = SnsPostCache()
        val threads = snsThreads(cache.posts(listOf(note.copy(body = withReply))))

        val (priority, other) = cache.partitionThreads(threads, date)

        assertEquals(threads, priority)
        assertEquals("親投稿", priority.single().post.editableMarkdown)
        assertEquals("- [ ] 返信のタスク", priority.single().replies.single().editableMarkdown)
        assertTrue(other.isEmpty())
    }

    @Test
    fun keepsTheParentTimestampWhenItsReplyPredatesIt() {
        val original = checkNotNull(appendSnsPost("", "topic", postTime))
        val note = DailyNoteBody("2026-11-23.md", original)
        val parent = dailyNotePosts(listOf(note)).single()
        val updated = checkNotNull(parent.appendReply(original, "reply", postTime.minusMinutes(1)))

        val thread = snsThreads(dailyNotePosts(listOf(note.copy(body = updated)))).single()
        assertEquals(postTime, thread.latestActivityAt)
    }

    @Test
    fun editsReplyBodiesAndMapsCheckboxesWithoutChangingTheirHeaders() {
        val parentTimestamp = "2026-11-05T21:02:33.160+09:00"
        val header = "replied: [[2026-11-23]]\r\nto: $parentTimestamp\r\n"
        val body = "~~~wr $parentTimestamp\r\ntopic\r\n~~~\r\n\r\n" +
            "~~~$POST_INFO\r\n$header- [ ] reply\r\n~~~\r\n"
        val note = DailyNoteBody("2026-11-05.md", body)
        val reply = snsThreads(dailyNotePosts(listOf(note))).single().replies.single()
        val task = renderSnsPost(reply).tasks.values.single()

        assertEquals(body.replace("- [ ] reply", "- [x] reply"), task.applyTo(body))
        assertEquals("- [ ] reply", reply.editableMarkdown)
        assertEquals(body, reply.applyEdit(body, reply.editableMarkdown))
        val edited = checkNotNull(reply.applyEdit(body, "new reply\n~~~"))
        assertTrue(edited.contains("~~~~$POST_INFO\r\n${header}new reply\r\n~~~\r\n~~~~"))
        val updated = snsThreads(dailyNotePosts(listOf(note.copy(body = edited)))).single().replies.single()
        assertEquals("new reply\n~~~\n", updated.markdown)
    }

    @Test
    fun insertsAReplyInTheCurrentPostsSectionBeforeTheNextHeading() {
        val parentBlock = "~~~$POST_INFO\n元の投稿\n~~~"
        val note = DailyNoteBody("2026-11-23.md", parentBlock)
        val parent = dailyNotePosts(listOf(note)).single()
        val current = "## Posts\n\n$parentBlock\n\n## 日記\n\n同期で追加された本文\n"

        val updated = checkNotNull(parent.appendReply(current, "返信", postTime.plusMinutes(1)))

        val thread = snsThreads(dailyNotePosts(listOf(note.copy(body = updated)))).single()
        assertEquals("返信\n", thread.replies.single().markdown)
        assertTrue(thread.replies.single().openingIndex < updated.indexOf("## 日記"))
        assertTrue(updated.endsWith("## 日記\n\n同期で追加された本文\n"))
    }

    @Test
    fun rejectsRepliesWhenTheParentIsMissingOrAmbiguousInTheCurrentNote() {
        val block = "~~~$POST_INFO\ntopic\n~~~\n"
        val note = DailyNoteBody("2026-11-23.md", block)
        val parent = dailyNotePosts(listOf(note)).single()

        assertNull(parent.appendReply("removed", "reply", postTime.plusMinutes(1)))
        assertNull(parent.appendReply("$block\n$block", "reply", postTime.plusMinutes(1)))
    }

    @Test
    fun preservesTheMarkdownContainerAroundAnEditedPost() {
        val cases = listOf(
            "> ~~~$POST_INFO\r> 元の投稿\r> ~~~" to "> ~~~~$POST_INFO\r> 更新\r> ~~~\r> ~~~~",
            "- ~~~$POST_INFO\n  元の投稿\n  ~~~" to "- ~~~~$POST_INFO\n  更新\n  ~~~\n  ~~~~",
            "  ~~~$POST_INFO\n  元の投稿\n~~~" to "  ~~~~$POST_INFO\n  更新\n  ~~~\n~~~~",
        )
        for ((original, expected) in cases) {
            val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", original))).single()
            assertEquals(original, expected, post.applyEdit(original, "更新\n~~~"))
        }
    }

    @Test
    fun closesAnUnfinishedTopLevelFenceBeforeAppending() {
        val body = checkNotNull(appendSnsPost("~~~~\n既存のブロック", "投稿", postTime))

        assertEquals("~~~~\n既存のブロック\n~~~~\n\n## Posts\n\n```$POST_INFO\n投稿\n```\n", body)
        assertNull(appendSnsPost("<!-- 未完了のコメント", "投稿", postTime))
    }

    @Test
    fun jumpsToTheFirstPostOnTheSelectedDate() {
        val today = LocalDate.of(2026, 11, 23)
        val yesterday = today.minusDays(1)

        assertEquals(1, snsJumpIndex(listOf(today, yesterday, yesterday), yesterday, hasMore = true))
    }

    @Test
    fun jumpsToTheNextOlderDateWhenTheSelectedDateHasNoPosts() {
        val today = LocalDate.of(2026, 11, 23)
        val older = today.minusDays(2)

        assertEquals(1, snsJumpIndex(listOf(today, older), today.minusDays(1), hasMore = true))
        assertEquals(0, snsJumpIndex(listOf(today, older), today.plusDays(1), hasMore = true))
    }

    @Test
    fun waitsForOlderPagesBeforeFallingBackToTheLastPost() {
        val today = LocalDate.of(2026, 11, 23)
        val oldest = today.minusDays(1)
        val target = oldest.minusDays(1)
        val dates = listOf(today, oldest)

        assertNull(snsJumpIndex(dates, target, hasMore = true))
        assertEquals(1, snsJumpIndex(dates, target, hasMore = false))
        assertNull(snsJumpIndex(emptyList(), target, hasMore = false))
    }

    @Test
    fun usesTimestampOrderAcrossDailyNotesAndRendersThePostingTime() {
        val olderNote = DailyNoteBody("daily/2026-11-22.md", """
            ~~~$POST_INFO text
            **最新の投稿**

            ```kotlin
            val hour = 20
            ```
            ~~~
        """.trimIndent())
        val newerNote = DailyNoteBody("daily/2026-11-23.md", """
            ```wr 2026-11-23T10:00:00Z
            朝の投稿
            ```

            ```wr 2026-11-23T23:30:00+14:00
            最も古い投稿
            ```
        """.trimIndent())
        val ordinary = DailyNoteBody("daily/ideas.md", olderNote.body)
        val invalidDate = DailyNoteBody("daily/2026-11-31.md", olderNote.body)
        val cache = SnsPostCache()

        val posts = cache.posts(listOf(olderNote, ordinary, invalidDate, newerNote))

        assertEquals(
            listOf("**最新の投稿**\n\n```kotlin\nval hour = 20\n```", "朝の投稿", "最も古い投稿"),
            posts.map { it.markdown.trimEnd() },
        )
        val first = posts.first()
        assertEquals(postTime, first.publishedAt)
        val card = cache.render(first).html
        assertTrue(card.contains("""<article data-edit-url="$SnsEditScheme:${first.actionId}">"""))
        assertTrue(card.contains("""<a class="post-note" href="$SnsNoteScheme:${first.actionId}"><time """))
        assertTrue(card.contains(
            """<time datetime="$POST_TIMESTAMP" data-epoch-second="${postTime.toEpochSecond()}"></time>""",
        ))
    }

    @Test
    fun showsTheDailyNoteDateOnTaskAndSchedulePosts() {
        val noteDate = "2026-11-25"
        val markdownBodies = listOf(
            "- [ ] 書類を提出",
            "- [x] 書類を提出",
            "12:00〜13:00 昼休み",
            "- [ ] 書類を提出\n- 12:00 昼休み",
        )
        val cache = SnsPostCache()

        for (markdown in markdownBodies) {
            val note = DailyNoteBody("daily/$noteDate.md", "~~~$POST_INFO\n$markdown\n~~~")
            val post = cache.posts(listOf(note)).single()
            val header = cache.render(post).html.substringBefore("</header>")
            val dueLabel = """<time class="post-due" datetime="$noteDate">$noteDate</time>"""

            assertTrue(markdown, header.endsWith(dueLabel))
            assertEquals(markdown, header.indexOf(dueLabel), header.lastIndexOf(dueLabel))
        }
    }

    @Test
    fun omitsTheDueDateForPlainPostsAndCodeExamples() {
        val body = "~~~$POST_INFO\n普通の投稿\n~~~\n\n" +
            "~~~$POST_INFO\n```\n- [ ] 書類を提出\n12:00 昼休み\n```\n~~~\n\n" +
            "~~~$POST_INFO\n- 12:00 昼休み\n~~~"
        val cache = SnsPostCache()
        val posts = cache.posts(listOf(DailyNoteBody("daily/2026-11-25.md", body)))

        assertEquals(3, posts.size)
        assertEquals(1, posts.count { cache.render(it).html.contains("class=\"post-due\"") })
        for (post in posts.filter { it.markdown != "- 12:00 昼休み\n" }) {
            assertFalse(cache.render(post).html.contains("class=\"post-due\""))
        }
    }

    @Test
    fun findsPostsWithAnEscapedFenceInfoStringAmongNotesWithoutFences() {
        val plain = DailyNoteBody("2026-11-22.md", "# 日記\n\n本文に `$POST_INFO` を含むだけ")
        val quoted = DailyNoteBody("2026-11-23.md", "> ~~~w&#114; $POST_TIMESTAMP\n> 投稿\n> ~~~")

        val post = dailyNotePosts(listOf(plain, quoted)).single()

        assertEquals(quoted.path, post.source.note.path)
        assertEquals("投稿\n", post.markdown)
    }

    @Test
    fun requiresWrAndAValidOffsetTimestampInAClosedFence() {
        val note = DailyNoteBody("2026-11-23.md", """
            本文の `code` を含む行

                インデントしたコード

            ```
            情報なし
            ```

            ```kotlin $POST_TIMESTAMP
            別の言語
            ```

            ```wr
            時刻なし
            ```

            ```wr 2026-02-30T20:53:53+09:00
            無効な日付
            ```

            ```wr 2026-11-23T20:53:53
            オフセットなし
            ```

            ```$POST_INFO

            ```

            > ```$POST_INFO
            > 引用内の投稿
            > ```

            ```$POST_INFO text
            閉じられていないブロック
        """.trimIndent())

        assertEquals("引用内の投稿", dailyNotePosts(listOf(note)).single().markdown.trim())
    }

    @Test
    fun reusesParsedPostsAndRenderedCardsWhenTheWindowGrows() {
        val newer = DailyNoteBody("2026-11-23.md", "~~~wr 2026-11-23T09:00:00Z\nfirst\n~~~\n\n~~~$POST_INFO\nlatest\n~~~")
        val older = DailyNoteBody("2026-11-22.md", "~~~wr 2026-11-22T09:00:00Z\nolder\n~~~")
        val cache = SnsPostCache()
        val posts = cache.posts(listOf(newer)).take(1)
        val latest = cache.render(posts.single())

        val expanded = cache.posts(listOf(older, newer.copy()))

        assertEquals(listOf("latest", "first", "older"), expanded.map { it.markdown.trim() })
        assertSame(posts.single(), expanded.first())
        assertSame(latest, cache.render(expanded.first()))
    }

    @Test
    fun reusesUnchangedPostsBeyondTheFirstPage() {
        val notes = List(40) { index ->
            val date = LocalDate.of(2026, 11, 23).minusDays(index.toLong())
            DailyNoteBody("$date.md", "~~~$POST_INFO\n投稿 $index\n~~~")
        }
        val cache = SnsPostCache()
        val original = cache.posts(notes)
        val updated = cache.posts(notes.dropLast(1) + notes.last().copy(body = "見出し\n\n" + notes.last().body))

        for ((before, after) in original.dropLast(1).zip(updated.dropLast(1))) {
            assertSame(before, after)
        }
        assertNotSame(original.last(), updated.last())
    }

    @Test
    fun refreshesTaskOffsetsAndLinksWhenTheNoteChanges() {
        val note = DailyNoteBody("2026-11-23.md", "~~~$POST_INFO\n- [ ] task\n~~~", "draft", "rev")
        val sibling = DailyNoteBody("2026-11-22.md", "~~~wr 2026-11-22T09:00:00Z\nolder\n~~~")
        val cache = SnsPostCache()
        val original = cache.posts(listOf(note, sibling)).map(cache::render)
        val moved = note.copy(body = "heading\n\n" + note.body)
        val changed = cache.posts(listOf(moved, sibling)).map(cache::render)
        val movedEdit = changed.first().tasks.values.single()

        assertNotSame(original.first(), changed.first())
        assertSame(original.last(), changed.last())
        assertEquals(moved.body.replace("[ ]", "[x]"), movedEdit.applyTo(moved.body))

        val newDraft = moved.copy(draftId = "new draft")
        val newRevision = newDraft.copy(remoteRevision = "new rev")
        var previous = changed.first()
        for (updated in listOf(newDraft, newRevision)) {
            val revised = cache.render(cache.posts(listOf(updated)).single())
            val revisedEdit = revised.tasks.values.single()
            assertTrue(revised.tasks.keys.intersect(previous.tasks.keys).isEmpty())
            assertEquals(updated.draftId, revisedEdit.draftId)
            assertEquals(updated.remoteRevision, revisedEdit.remoteRevision)
            previous = revised
        }
    }

    @Test
    fun changesOnlyTheSelectedCheckboxInTheOriginalNote() {
        val note = DailyNoteBody(
            path = "daily/2026-11-23.md",
            body = "- [ ] 同じタスク\r\n\r\n~~~wr 2026-11-23T09:00:00Z\r\n- [ ] 同じタスク\r\n~~~\r\n" +
                "\r\n~~~$POST_INFO\r\n\r\n- [ ] 同じタスク\r\n  - [X] 完了\r\n\r\n" +
                "```\r\n- [ ] コード例\r\n```\r\n~~~\r\n",
            draftId = "draft",
            remoteRevision = "revision",
        )
        val posts = dailyNotePosts(listOf(note))
        val latest = renderSnsPost(posts[0])
        val earlier = renderSnsPost(posts[1])
        val (unchecked, checked) = latest.tasks.values.toList()

        assertEquals(2, latest.tasks.size)
        assertTrue(latest.html.contains("role=\"checkbox\""))
        assertTrue(latest.html.contains("aria-checked=\"false\""))
        assertTrue(latest.html.contains("aria-checked=\"true\""))
        assertTrue(latest.tasks.keys.intersect(earlier.tasks.keys).isEmpty())
        assertEquals(note.path, unchecked.path)
        assertEquals(note.draftId, unchecked.draftId)
        assertEquals(note.remoteRevision, unchecked.remoteRevision)
        assertEquals(
            note.body.replace("~~~$POST_INFO\r\n\r\n- [ ]", "~~~$POST_INFO\r\n\r\n- [x]"),
            unchecked.applyTo(note.body),
        )
        assertEquals(note.body.replace("[X]", "[ ]"), checked.applyTo(note.body))
        assertNull(unchecked.applyTo(note.body.replace("~~~$POST_INFO\r\n\r\n- [ ]", "~~~$POST_INFO\r\n\r\n- [x]")))
        assertTrue(renderSnsPost(dailyNotePosts(listOf(note.copy(draftId = "new draft"))).first())
            .tasks.keys.intersect(latest.tasks.keys).isEmpty())
    }

    @Test
    fun mapsCheckboxesInQuotedFencesWithMetadata() {
        val body = "> ~~~$POST_INFO text\r>\r> - [ ] 引用\r> ~~~\r"
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()

        assertEquals(body.replace("> - [ ]", "> - [x]"), renderSnsPost(post).tasks.values.single().applyTo(body))
    }

    @Test
    fun markdownLinksCannotCreateSnsActions() {
        val body = "~~~$POST_INFO\n[タスク](<taskapp-task:forged/10>)\n[編集](<taskapp-post:forged/10>)\n[ノート](<taskapp-note:forged/10>)\n\n" +
            "<a class=\"task-checkbox\" href=\"taskapp-task:forged/10\">偽のチェック欄</a>\n~~~"
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()
        val preview = renderSnsPost(post)

        assertTrue(preview.tasks.isEmpty())
        assertFalse(preview.html.contains("<a href=\"taskapp-task:"))
        assertFalse(preview.html.contains("<a href=\"taskapp-post:"))
        assertFalse(preview.html.contains("<a href=\"taskapp-note:"))
        assertFalse(preview.html.contains("<a class=\"task-checkbox\""))
    }

    @Test
    fun rendersBareWebUrlsAsLinksInPostText() {
        val markdown = """
            参照 (https://example.com/path?a=1&b=2), http://example.org と www.example.net

            [https://example.net/label](https://example.net/target)
            `https://example.net/code`
            contact@example.net
        """.trimIndent()
        val body = checkNotNull(appendSnsPost("", markdown, postTime))
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()
        val html = renderSnsPost(post).html

        val escapedUrl = "https://example.com/path?a=1&amp;b=2"
        assertTrue(html, html.contains("""href="$escapedUrl">$escapedUrl</a>),"""))
        assertTrue(html, html.contains("""href="http://example.org">http://example.org</a>"""))
        assertTrue(html, html.contains("""href="http://www.example.net">www.example.net</a>"""))
        assertTrue(html, html.contains("""href="https://example.net/target">https://example.net/label</a>"""))
        assertTrue(html.contains("<code>https://example.net/code</code>"))
        assertEquals(4, Regex("<a ").findAll(html).count())
    }

    @Test
    fun preservesPreviewOrderAndSkipsDuplicateAndNonLinkUrls() {
        val markdown = """
            (https://example.com/a?a=1&b=2)
            [記事](https://example.org/b#heading)
            https://example.com/a?a=1&b=2
            参照（https://example.net/ja）。
            [https://example.net/keep。](https://example.net/keep。)
            [内部](http://router.local/status)
            ![画像](https://example.com/image.png)
            `https://example.com/code`
        """.trimIndent()
        val body = checkNotNull(appendSnsPost("", markdown, postTime))
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()
        val card = SnsPostCache().render(post)

        assertEquals(
            listOf(
                "https://example.com/a?a=1&b=2", "https://example.org/b#heading",
                "https://example.net/ja", "https://example.net/keep%E3%80%82",
            ),
            card.links.map { it.toString() },
        )
        assertEquals(4, Regex("class=\"post-link-slot\"").findAll(card.html).count())
        assertTrue(card.html.contains("href=\"https://example.net/ja\">https://example.net/ja</a>）。"))
        assertTrue(card.html.contains("data-preview-url=\"https://example.com/a?a=1&amp;b=2\""))
        assertTrue(card.html.contains("href=\"https://example.org/b#heading\">記事</a>"))
    }

    @Test
    fun embedsImagesWithoutExpandingImageOnlyLinks() {
        val markdown = """
            ![](https://example.org/image)
            ![https://example.org/alt](https://example.org/other-image)
            [![](https://example.org/photo)](https://example.org/gallery)
            [**![](https://example.org/formatted)** ![写真][photo]](https://example.org/album)
            [記事を読む ![写真][photo]](https://example.org/article)

            [photo]: https://example.org/reference-image
        """.trimIndent()
        val body = checkNotNull(appendSnsPost("", markdown, postTime))
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()
        val card = SnsPostCache().render(post)

        assertEquals(listOf("https://example.org/article"), card.links.map { it.toString() })
        assertEquals(1, Regex("class=\"post-link-slot\"").findAll(card.html).count())
        assertTrue(card.html.contains("<img src=\"https://example.org/image\""))
        assertTrue(card.html.contains("href=\"https://example.org/gallery\"><img src=\"https://example.org/photo\""))
    }

    @Test
    fun rendersMarkdownAndEscapesActiveContent() {
        val markdown = """
            ## 見出し

            **強調**
            改行

            - [x] 完了

            | 項目 |
            | --- |
            | ~~過去~~ |

            [リンク](javascript:alert%281%29)

            <script>alert(1)</script>
        """.trimIndent()
        val body = checkNotNull(appendSnsPost("", markdown, postTime))
        val post = dailyNotePosts(listOf(DailyNoteBody("2026-11-23.md", body))).single()
        val html = renderSnsPost(post).html

        assertTrue(html.contains("<h2>見出し</h2>"))
        assertTrue(html.contains("<strong>強調</strong><br>\n改行"))
        assertTrue(html.contains("role=\"checkbox\""))
        assertTrue(html.contains("aria-checked=\"true\""))
        assertTrue(html.contains("<table>"))
        assertTrue(html.contains("<del>過去</del>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertFalse(html.contains("href=\"javascript:"))
    }
}
