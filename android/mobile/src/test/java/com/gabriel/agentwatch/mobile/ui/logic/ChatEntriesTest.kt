package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.mobile.ui.PendingMessage
import com.gabriel.agentwatch.mobile.ui.formatChatDay
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.PendingPrompt
import com.gabriel.agentwatch.util.MdBlock
import com.gabriel.agentwatch.util.MdSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class ChatEntriesTest {

    private val utc = ZoneOffset.UTC

    private fun turn(
        id: String,
        query: String? = null,
        response: String = "answer",
        completedAt: String,
        askedAt: String? = null,
        host: String = "h1",
        pane: String = "w1:p1",
        source: String = "transcript"
    ) = HistoryItem(
        id = id,
        pane_id = pane,
        agent = "claude",
        label = "Fix the build",
        query = query,
        response = response,
        source = source,
        asked_at = askedAt,
        completed_at = completedAt,
        host = host
    )

    private fun agent(
        status: String = "idle",
        seq: Long = 0,
        updatedAt: String = "2026-10-20T12:00:00Z",
        host: String = "h1",
        pane: String = "w1:p1"
    ) = AgentState(
        pane_id = pane,
        agent = "claude",
        label = "Fix the build",
        status = status,
        state_change_seq = seq,
        updated_at = updatedAt,
        host = host
    )

    @Test
    fun anEmptyConversationHasNothingToShow() {
        assertEquals(emptyList<ChatEntry>(), chatEntries(emptyList(), hasPrompt = false, working = false, zone = utc))
    }

    @Test
    fun turnsReadOldestFirstWithADaySeparatorOnlyWhenTheDayChanges() {
        val twoDays = listOf(
            turn("a", completedAt = "2026-10-22T09:00:00Z"),
            turn("b", completedAt = "2026-10-20T09:00:00Z")
        )
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(twoDays[1]),
                ChatEntry.Day(LocalDate.of(2026, 10, 22)),
                ChatEntry.Turn(twoDays[0])
            ),
            chatEntries(twoDays, hasPrompt = false, working = false, zone = utc)
        )

        val sameDay = listOf(
            turn("a", completedAt = "2026-10-20T11:00:00Z"),
            turn("b", completedAt = "2026-10-20T09:00:00Z")
        )
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(sameDay[1]),
                ChatEntry.Turn(sameDay[0])
            ),
            chatEntries(sameDay, hasPrompt = false, working = false, zone = utc)
        )
    }

    @Test
    fun aTurnTakesTheDayItWasAskedEvenWhenTheAnswerCameTheNextDay() {
        val item = turn(
            "a",
            completedAt = "2026-10-21T00:30:00Z",
            askedAt = "2026-10-20T23:59:00Z"
        )
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(item)
            ),
            chatEntries(listOf(item), hasPrompt = false, working = false, zone = utc)
        )
    }

    @Test
    fun aTurnWithoutAParseableDateStillAppearsWithoutASeparator() {
        val item = turn("a", completedAt = "not a time")
        assertEquals(
            listOf(ChatEntry.Turn(item)),
            chatEntries(listOf(item), hasPrompt = false, working = false, zone = utc)
        )
    }

    @Test
    fun previewLineFallsBackToPrefixedPeerMessageWhenResponseEmpty() {
        val peerTurn = HistoryItem(
            id = "p1",
            pane_id = "t1cx",
            agent = "claude",
            label = "coordinador",
            query = "Build passed on all targets",
            response = "",
            source = "transcript",
            completed_at = "2026-11-26T22:00:00Z",
            host = "mac",
            query_sender = com.gabriel.agentwatch.model.QuerySender(
                kind = "agent",
                pane_id = "t7",
                label = "maria"
            )
        )
        assertEquals("From maria: Build passed on all targets", previewLine(peerTurn))
    }

    @Test
    fun previewLineDoesNotPrefixSystemNotification() {
        val systemTurn = HistoryItem(
            id = "s1",
            pane_id = "t1cx",
            agent = "claude",
            label = "coordinador",
            query = "Background command \"Run tests\" completed (exit code 0)",
            response = "",
            source = "transcript",
            completed_at = "2026-11-26T22:00:00Z",
            host = "mac",
            query_sender = com.gabriel.agentwatch.model.QuerySender(
                kind = "system",
                label = "Claude"
            )
        )
        assertEquals(
            "Background command \"Run tests\" completed (exit code 0)",
            previewLine(systemTurn)
        )
    }

    @Test
    fun resolvePeerAgentMatchesSameHostOrCrossHost() {
        val macPeer = agent(host = "mac", pane = "t7")
        val homePeer = agent(host = "home", pane = "t3")
        val agents = listOf(macPeer, homePeer)

        assertEquals(
            macPeer,
            resolvePeerAgent(
                com.gabriel.agentwatch.model.QuerySender(kind = "agent", pane_id = "t7", label = "maria"),
                fallbackHost = "mac",
                agents = agents
            )
        )
        assertEquals(
            homePeer,
            resolvePeerAgent(
                com.gabriel.agentwatch.model.QuerySender(kind = "agent", pane_id = "t3", host = "home", label = "build"),
                fallbackHost = "mac",
                agents = agents
            )
        )
        assertNull(
            resolvePeerAgent(
                com.gabriel.agentwatch.model.QuerySender(kind = "agent", pane_id = "t99", label = "closed"),
                fallbackHost = "mac",
                agents = agents
            )
        )
    }

    @Test
    fun pendingMessagesFollowTheTurnsAndBlankOnesAreDropped() {
        val item = turn("a", completedAt = "2026-10-20T09:00:00Z")
        val p1 = PendingMessage(id = "p1", text = "run the tests", sentAt = 0L)
        val blank = PendingMessage(id = "p2", text = " ", sentAt = 0L)
        val p3 = PendingMessage(id = "p3", text = "then commit", sentAt = 0L)
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(item),
                ChatEntry.Pending(p1),
                ChatEntry.Pending(p3)
            ),
            chatEntries(
                history = listOf(item),
                hasPrompt = false,
                working = false,
                pending = listOf(p1, blank, p3),
                zone = utc
            )
        )
    }

    @Test
    fun pendingMessageOnANewerDayAddsADaySeparatorBeforeIt() {
        val yesterday = turn("a", completedAt = "2026-10-20T09:00:00Z")
        val todayMsg = PendingMessage(
            id = "p-today",
            text = "good morning",
            sentAt = Instant.parse("2026-10-21T08:00:00Z").toEpochMilli()
        )
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(yesterday),
                ChatEntry.Day(LocalDate.of(2026, 10, 21)),
                ChatEntry.Pending(todayMsg)
            ),
            chatEntries(
                history = listOf(yesterday),
                hasPrompt = false,
                working = false,
                pending = listOf(todayMsg),
                zone = utc
            )
        )
    }

    @Test
    fun aPromptComesAfterEverythingAndWinsOverWorking() {
        val item = turn("a", completedAt = "2026-10-20T09:00:00Z")
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(item),
                ChatEntry.Prompt
            ),
            chatEntries(listOf(item), hasPrompt = true, working = true, zone = utc)
        )
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 20)),
                ChatEntry.Turn(item),
                ChatEntry.Working
            ),
            chatEntries(listOf(item), hasPrompt = false, working = true, zone = utc)
        )
    }

    @Test
    fun aTurnKeepsItsOwnDayAtThePhoneTimeZone() {
        // 23:30 UTC on the 20th is already the 21st in Madrid (UTC+2 in October).
        val item = turn("a", completedAt = "2026-10-20T23:30:00Z")
        assertEquals(
            listOf(
                ChatEntry.Day(LocalDate.of(2026, 10, 21)),
                ChatEntry.Turn(item)
            ),
            chatEntries(listOf(item), hasPrompt = false, working = false, zone = ZoneId.of("Europe/Madrid"))
        )
    }

    @Test
    fun aPendingMessageDisappearsWhenItsTurnArrives() {
        val history = listOf(
            turn("b", query = "run the tests", completedAt = "2026-10-20T09:00:00Z"),
            turn("a", query = "fix it", completedAt = "2026-10-20T10:00:00Z")
        )
        assertEquals(
            listOf("then commit"),
            unmatchedPending(history, listOf("run the tests", "then commit"))
        )
        assertEquals(emptyList<String>(), unmatchedPending(history, emptyList()))
        assertEquals(listOf("new"), unmatchedPending(emptyList(), listOf("new")))
    }

    @Test
    fun theChatListSortsByTheNewestTurnOfEachChat() {
        val mine = agent(updatedAt = "2026-10-20T12:00:00Z")
        val other = agent(pane = "w1:p2", updatedAt = "2026-10-20T13:00:00Z")
        val history = listOf(
            turn("c", completedAt = "2026-10-20T14:00:00Z", pane = "w1:p2"),
            turn("b", completedAt = "2026-10-20T11:00:00Z"),
            turn("a", completedAt = "2026-10-20T10:00:00Z")
        )
        assertEquals(Instant.parse("2026-10-20T11:00:00Z"), mine.lastActivity(history))
        assertEquals(Instant.parse("2026-10-20T14:00:00Z"), other.lastActivity(history))
        assertEquals(Instant.parse("2026-10-20T12:00:00Z"), mine.lastActivity(emptyList()))
        assertEquals(Instant.EPOCH, mine.copy(updated_at = "nope").lastActivity(emptyList()))
    }

    @Test
    fun aChatIsUnreadOnlyAfterASeenSequence() {
        val blocked = agent(status = "blocked", seq = 7)
        assertFalse(isUnread(blocked, seenSeq = null))
        assertFalse(isUnread(blocked, seenSeq = 7))
        assertTrue(isUnread(blocked, seenSeq = 6))
        assertFalse(isUnread(agent(seq = 0), seenSeq = 0))
    }

    @Test
    fun aChatNeedsYouWhenAPromptWaitsOrHerdrSaysBlocked() {
        assertTrue(agent(status = "blocked").needsAnswer())
        assertTrue(agent(status = "working").copy(prompt = PendingPrompt()).needsAnswer())
        assertFalse(agent(status = "done").needsAnswer())
        assertFalse(agent(status = "working").needsAnswer())
    }

    @Test
    fun thePreviewIsTheFirstLineOfTheCleanAnswer() {
        val answer = turn(
            id = "a",
            response = "# Fixed\n\n**The build** passes now.\nSecond line.",
            completedAt = "2026-10-20T09:00:00Z"
        )
        assertEquals("Fixed", previewLine(answer))
        assertNull(previewLine(answer.copy(response = "  \n\n ")))
        assertEquals(
            "Fixed",
            previewLine(answer.copy(response = "\n\n# Fixed")),
        )
    }

    @Test
    fun aLongPreviewIsCutAtTheLimit() {
        val answer = turn(id = "a", response = "x".repeat(400), completedAt = "2026-10-20T09:00:00Z")
        val preview = previewLine(answer, maxChars = 20)!!
        assertEquals(20, preview.length)
        assertTrue(preview.endsWith("…"))
    }

    @Test
    fun aTimestampIsTheHourTodayTheDayThisWeekAndADateAfterThat() {
        val now = Instant.parse("2026-10-20T12:00:00Z")

        assertEquals(
            ChatStamp.Today(LocalTime.of(9, 5)),
            chatStamp("2026-10-20T09:05:00Z", now, utc)
        )
        assertEquals(
            ChatStamp.ThisWeek(DayOfWeek.SUNDAY),
            chatStamp("2026-10-18T09:05:00Z", now, utc)
        )
        assertEquals(
            ChatStamp.Older(LocalDate.of(2026, 10, 1)),
            chatStamp("2026-10-01T09:05:00Z", now, utc)
        )
        assertEquals(null, chatStamp("", now, utc))
        // The host's clock ahead of the phone's: still today, never "in the future".
        assertEquals(
            ChatStamp.Today(LocalTime.of(13, 0)),
            chatStamp("2026-10-20T13:00:00Z", now, utc)
        )
    }

    @Test
    fun aDaySeparatorSaysTodayYesterdayWeekdayOrFullDate() {
        val today = LocalDate.of(2026, 12, 7) // Monday
        assertEquals(ChatDay.Today, chatDay(LocalDate.of(2026, 12, 7), today))
        assertEquals(ChatDay.Yesterday, chatDay(LocalDate.of(2026, 12, 6), today))
        assertEquals(ChatDay.ThisWeek(DayOfWeek.SATURDAY), chatDay(LocalDate.of(2026, 12, 5), today))
        assertEquals(ChatDay.ThisWeek(DayOfWeek.TUESDAY), chatDay(LocalDate.of(2026, 12, 1), today))
        assertEquals(ChatDay.Older(LocalDate.of(2026, 11, 30)), chatDay(LocalDate.of(2026, 11, 30), today))
        assertEquals(ChatDay.Older(LocalDate.of(2026, 11, 29)), chatDay(LocalDate.of(2026, 11, 29), today))

        assertEquals("Today", formatChatDay(chatDay(LocalDate.of(2026, 12, 7), today), "Today", "Yesterday", Locale.US))
        assertEquals("Yesterday", formatChatDay(chatDay(LocalDate.of(2026, 12, 6), today), "Today", "Yesterday", Locale.US))
        assertEquals("Saturday", formatChatDay(chatDay(LocalDate.of(2026, 12, 5), today), "Today", "Yesterday", Locale.US))
        assertEquals("November 29, 2026", formatChatDay(chatDay(LocalDate.of(2026, 11, 29), today), "Today", "Yesterday", Locale.US))
    }

    @Test
    fun stickyDayAtTracksTopmostSectionAndInfoHeaderOffset() {
        val nov29 = LocalDate.of(2026, 11, 29)
        val dec5 = LocalDate.of(2026, 12, 5)
        val entries = listOf(
            ChatEntry.Day(nov29),
            ChatEntry.Turn(turn("t1", completedAt = "2026-11-29T11:07:00Z")),
            ChatEntry.Day(dec5),
            ChatEntry.Turn(turn("t2", completedAt = "2026-12-05T12:11:00Z"))
        )

        // When AgentInfo header is at index 0, no sticky day floats over it.
        assertNull(stickyDayAt(entries, firstVisibleIndex = 0, hasInfoHeader = true))
        // Index 1 with info header == entries[0] (Day nov29).
        assertEquals(
            StickyDayState(nov29, isDaySeparatorAtTop = true),
            stickyDayAt(entries, firstVisibleIndex = 1, hasInfoHeader = true)
        )
        // Index 2 with info header == entries[1] (Turn under nov29).
        assertEquals(
            StickyDayState(nov29, isDaySeparatorAtTop = false),
            stickyDayAt(entries, firstVisibleIndex = 2, hasInfoHeader = true)
        )
        // Index 3 with info header == entries[2] (Day dec5).
        assertEquals(
            StickyDayState(dec5, isDaySeparatorAtTop = true),
            stickyDayAt(entries, firstVisibleIndex = 3, hasInfoHeader = true)
        )
        // Index 4 with info header == entries[3] (Turn under dec5).
        assertEquals(
            StickyDayState(dec5, isDaySeparatorAtTop = false),
            stickyDayAt(entries, firstVisibleIndex = 4, hasInfoHeader = true)
        )
        // Without info header, index 1 == entries[1] (Turn under nov29).
        assertEquals(
            StickyDayState(nov29, isDaySeparatorAtTop = false),
            stickyDayAt(entries, firstVisibleIndex = 1, hasInfoHeader = false)
        )
        assertNull(stickyDayAt(emptyList(), firstVisibleIndex = 0, hasInfoHeader = false))
    }

    @Test
    fun theFiltersKeepTheChatsTheyName() {
        val waiting = agent(status = "blocked")
        val working = agent(status = "working", pane = "w1:p2")
        val done = agent(status = "done", pane = "w1:p3")
        val idle = agent(status = "idle", pane = "w1:p4")

        assertTrue(ChatFilter.ALL.matches(waiting))
        assertTrue(ChatFilter.NEEDS_YOU.matches(waiting))
        assertFalse(ChatFilter.NEEDS_YOU.matches(working))
        assertTrue(ChatFilter.WORKING.matches(working))
        assertTrue(ChatFilter.DONE.matches(done))
        assertFalse(ChatFilter.DONE.matches(idle))
    }

    @Test
    fun theUnreadBadgeCountsTheTurnsAfterTheChatWasRead() {
        val read = Instant.parse("2026-10-20T10:00:00Z").toEpochMilli()
        val history = listOf(
            turn(id = "old", completedAt = "2026-10-20T09:00:00Z"),
            turn(id = "new1", completedAt = "2026-10-20T10:30:00Z"),
            turn(id = "new2", completedAt = "2026-10-20T11:00:00Z")
        )

        assertEquals(2, unreadCount(agent(), history, read))
        // Never read (the list primes it): no badge.
        assertEquals(0, unreadCount(agent(), history, null))
        // Another pane's turn is not this chat's.
        assertEquals(
            0,
            unreadCount(agent(pane = "w1:p9"), history, read)
        )
    }

    @Test
    fun aLongAnswerIsShownAsAPartWithCumulativeReadMore() {
        val blocks = (1..10).map { i ->
            MdBlock.Paragraph(listOf(MdSpan("Paragraph $i " + "word ".repeat(90))))
        }

        // Default limit (~1,200 chars) keeps full blocks up to the threshold.
        val first = truncateBlocks(blocks)
        assertTrue(first.truncated)
        assertTrue(first.blocks.size in 1..4)

        // Cumulative +2,500 chars reveals substantially more blocks.
        val second = truncateBlocks(blocks, limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS)
        assertTrue(second.blocks.size > first.blocks.size)

        // Once the cumulative limit reaches the full length, truncation disappears.
        val whole = truncateBlocks(blocks, limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS * 3)
        assertFalse(whole.truncated)
        assertEquals(blocks, whole.blocks)

        // Short answers under 1,200 chars are never truncated.
        val shortAnswer = listOf(MdBlock.Paragraph(listOf(MdSpan("Hello world. ".repeat(50)))))
        val kept = truncateBlocks(shortAnswer)
        assertFalse(kept.truncated)
        assertEquals(shortAnswer, kept.blocks)
    }

    @Test
    fun anOversizedCodeBlockTruncatesOnLineBoundariesAndExpandsCumulatively() {
        val lines = (1..120).map { i -> "val line$i = \"some code content number $i\"" }
        val code = MdBlock.Code(lines.joinToString("\n"))

        val first = truncateBlocks(listOf(code), limit = INITIAL_READ_MORE_CHARS)
        assertTrue(first.truncated)
        val firstCode = first.blocks.single() as MdBlock.Code
        val firstLines = firstCode.text.split("\n")
        // Every kept line must be an intact original line (never sliced mid-line).
        assertEquals(lines.take(firstLines.size), firstLines)
        assertTrue(firstCode.text.length <= INITIAL_READ_MORE_CHARS)

        val second = truncateBlocks(listOf(code), limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS)
        val secondCode = second.blocks.single() as MdBlock.Code
        assertTrue(secondCode.text.length > firstCode.text.length)
        val secondLines = secondCode.text.split("\n")
        assertEquals(lines.take(secondLines.size), secondLines)

        val full = truncateBlocks(listOf(code), limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS * 3)
        assertFalse(full.truncated)
        assertEquals(listOf(code), full.blocks)
    }

    @Test
    fun anOversizedSingleParagraphTruncatesOnWordBoundaries() {
        val text = (1..400).joinToString(" ") { "token$it" }
        val paragraph = MdBlock.Paragraph(listOf(MdSpan(text)))

        val partial = truncateBlocks(listOf(paragraph), limit = INITIAL_READ_MORE_CHARS)
        assertTrue(partial.truncated)
        val shown = (partial.blocks.single() as MdBlock.Paragraph).spans.joinToString("") { it.text }
        assertTrue(shown.length <= INITIAL_READ_MORE_CHARS + 1)
        assertTrue(text.startsWith(shown.removeSuffix("…")))

        val full = truncateBlocks(listOf(paragraph), limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS)
        assertFalse(full.truncated)
        assertEquals(listOf(paragraph), full.blocks)
    }

    @Test
    fun aHeadingFollowedByALongParagraphExpandsCumulativelyOnEveryReadMoreTap() {
        val heading = MdBlock.Heading(2, listOf(MdSpan("Summary")))
        val longText = (1..900).joinToString(" ") { "word$it" }
        val paragraph = MdBlock.Paragraph(listOf(MdSpan(longText)))
        val blocks = listOf(heading, paragraph)

        val first = truncateBlocks(blocks, limit = INITIAL_READ_MORE_CHARS)
        assertTrue(first.truncated)
        assertEquals(2, first.blocks.size)
        val firstParaLen = (first.blocks[1] as MdBlock.Paragraph).spans.sumOf { it.text.length }
        assertTrue(firstParaLen in 200..INITIAL_READ_MORE_CHARS)

        val second = truncateBlocks(blocks, limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS)
        assertTrue(second.truncated)
        val secondParaLen = (second.blocks[1] as MdBlock.Paragraph).spans.sumOf { it.text.length }
        assertTrue(secondParaLen > firstParaLen + 1500)

        val full = truncateBlocks(blocks, limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS * 4)
        assertFalse(full.truncated)
        assertEquals(blocks, full.blocks)
    }

    @Test
    fun screenCaptureTruncatesOnLineBoundariesAndDisappearsAtFullLength() {
        val lines = (1..100).map { i -> "00:$i INFO build step $i completed ok" }
        val raw = lines.joinToString("\n")

        val first = truncateScreenText(raw, limit = INITIAL_READ_MORE_CHARS)
        assertTrue(first.truncated)
        val shownLines = first.text.split("\n")
        assertEquals(lines.take(shownLines.size), shownLines)
        assertTrue(first.text.length <= INITIAL_READ_MORE_CHARS)

        val second = truncateScreenText(raw, limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS)
        assertTrue(second.text.length > first.text.length)

        val full = truncateScreenText(raw, limit = INITIAL_READ_MORE_CHARS + READ_MORE_STEP_CHARS * 3)
        assertFalse(full.truncated)
        assertEquals(raw, full.text)
    }

    @Test
    fun theSearchMatchesTheNameTheAgentTheMachineAndTheLastMessage() {
        val history = listOf(turn(id = "a", response = "the relay is up", completedAt = "2026-10-20T09:00:00Z"))
        val chat = agent()

        assertTrue(matchesQuery(chat, history, "fix"))
        assertTrue(matchesQuery(chat, history, "claude"))
        assertTrue(matchesQuery(chat, history, "relay"))
        assertTrue(matchesQuery(chat, history, ""))
        assertFalse(matchesQuery(chat, history, "nothing here"))
    }
}
