package com.gabriel.agentwatch.mobile.ui.logic

import com.gabriel.agentwatch.mobile.ui.PendingMessage
import com.gabriel.agentwatch.model.AgentState
import com.gabriel.agentwatch.model.HistoryItem
import com.gabriel.agentwatch.model.key
import com.gabriel.agentwatch.util.MdBlock
import com.gabriel.agentwatch.util.MdSpan
import com.gabriel.agentwatch.util.MarkdownFormatter
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One row of an agent's conversation, oldest first, as the chat screen renders it
 * (`docs/STATUS.md` — the phone shows turns, not one "last reply").
 */
sealed interface ChatEntry {
    /** A calendar day separator before the turns that follow it. */
    data class Day(val date: LocalDate) : ChatEntry

    /** One finished turn: the user's question and the agent's answer ([HistoryItem]). */
    data class Turn(val item: HistoryItem) : ChatEntry

    /** A message the phone sent that the relay has not published as a turn yet. */
    data class Pending(val message: PendingMessage) : ChatEntry {
        val text: String get() = message.text
    }

    /** The prompt waiting for an answer: the last thing in the conversation. */
    data object Prompt : ChatEntry

    /** The agent is working and no prompt is waiting. */
    data object Working : ChatEntry
}

/**
 * Builds the conversation for [history] (newest first, as the store keeps it): oldest first, with a
 * [ChatEntry.Day] separator whenever the calendar day changes, then any optimistic [pending] messages,
 * then the prompt or the working indicator.
 */
fun chatEntries(
    history: List<HistoryItem>,
    hasPrompt: Boolean,
    working: Boolean,
    pending: List<PendingMessage> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault()
): List<ChatEntry> {
    val entries = mutableListOf<ChatEntry>()
    var lastDay: LocalDate? = null
    history.asReversed().forEach { item ->
        val day = turnDay(item, zone)
        if (day != null && day != lastDay) {
            entries += ChatEntry.Day(day)
            lastDay = day
        }
        entries += ChatEntry.Turn(item)
    }
    pending.filter { it.text.isNotBlank() }.forEach { msg ->
        val day = if (msg.sentAt > 0L) Instant.ofEpochMilli(msg.sentAt).atZone(zone).toLocalDate() else null
        if (day != null && day != lastDay) {
            entries += ChatEntry.Day(day)
            lastDay = day
        }
        entries += ChatEntry.Pending(msg)
    }
    when {
        hasPrompt -> entries += ChatEntry.Prompt
        working -> entries += ChatEntry.Working
    }
    return entries
}

/** The calendar day a turn belongs to: when the user asked it, else when it finished; null when
 *  neither time parses (a screen capture from a relay that predates `asked_at`). */
fun turnDay(item: HistoryItem, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
    parseInstant(item.asked_at ?: item.completed_at)?.atZone(zone)?.toLocalDate()

/**
 * When this agent last did anything: its newest turn's `completed_at`, else its own `updated_at`.
 * The chat list sorts by this, newest first, like a messaging app.
 */
fun AgentState.lastActivity(history: List<HistoryItem>): Instant =
    history.firstOrNull { it.key == key }?.let { parseInstant(it.completed_at) }
        ?: parseInstant(updated_at)
        ?: Instant.EPOCH

/** A pending message is no longer pending once its turn arrives with the same query. */
fun unmatchedPending(history: List<HistoryItem>, pending: List<String>): List<String> {
    val seen = history.mapNotNull { it.query }.toSet()
    return pending.filterNot { it in seen }
}

/**
 * The chat needs the user: a prompt is waiting, or herdr reports `blocked` (a prompt the bridge has
 * not published yet). These chats sit under "Needs you", above the rest, whatever their recency.
 */
fun AgentState.needsAnswer(): Boolean = prompt != null || status == "blocked"

/**
 * The one-line preview of an answer for the chat list: its first non-blank line, markdown markers
 * removed, cut at [maxChars]. Falls back to the query (prefixed for peer messages) if no response
 * text exists. Null when there is no text at all.
 */
fun previewLine(item: HistoryItem, maxChars: Int = PREVIEW_CHARS): String? {
    previewText(item.response, maxChars)?.let { return it }
    val query = item.query?.takeIf { it.isNotBlank() } ?: return null
    val senderLabel = item.query_sender
        ?.takeIf { it.kind != "system" }
        ?.let { s ->
            s.label?.takeIf { it.isNotBlank() } ?: s.pane_id?.takeIf { it.isNotBlank() }
        }
    val raw = if (senderLabel != null) "From $senderLabel: $query" else query
    return previewText(raw, maxChars)
}

/**
 * Resolves a [com.gabriel.agentwatch.model.QuerySender] to a live [AgentState] in [agents],
 * defaulting the host to [fallbackHost] when the sender omitted a host prefix.
 */
fun resolvePeerAgent(
    sender: com.gabriel.agentwatch.model.QuerySender?,
    fallbackHost: String,
    agents: List<AgentState>
): AgentState? {
    val paneId = sender?.pane_id?.takeIf { it.isNotBlank() } ?: return null
    val targetHost = sender.host?.takeIf { it.isNotBlank() } ?: fallbackHost
    return agents.firstOrNull { it.host == targetHost && it.pane_id == paneId }
}

/** [previewLine] for a text that has no [HistoryItem] yet (an optimistic message). */
fun previewText(text: String, maxChars: Int = PREVIEW_CHARS): String? =
    MarkdownFormatter.clean(text)
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotBlank() }
        ?.let { if (it.length <= maxChars) it else it.take(maxChars - 1).trimEnd() + "…" }

internal const val PREVIEW_CHARS = 160

/**
 * Whether the chat has something new since the user last opened it. A sequence missing from [seenSeq]
 * (an agent first sighted now) is not unread: it was primed by the list, and a fresh install must not
 * mark every conversation unread.
 */
fun isUnread(agent: AgentState, seenSeq: Long?): Boolean =
    seenSeq != null && agent.state_change_seq > seenSeq

/** The list's filters, as the chips above it: a messaging app's filters, not the watch's sections. */
enum class ChatFilter { ALL, NEEDS_YOU, WORKING, DONE }

/** Whether a chat belongs in this filter. */
fun ChatFilter.matches(agent: AgentState): Boolean = when (this) {
    ChatFilter.ALL -> true
    ChatFilter.NEEDS_YOU -> agent.needsAnswer()
    ChatFilter.WORKING -> agent.status == "working"
    ChatFilter.DONE -> agent.status == "done"
}

/**
 * How many turns arrived in this chat since the user last opened it: the badge on the row.
 *
 * A messaging app counts messages, not states: a chat that is only working shows no badge, and one
 * with three new replies shows three. A chat that was never opened shows none (the list primes it).
 */
fun unreadCount(agent: AgentState, history: List<HistoryItem>, seenAtMillis: Long?): Int {
    if (seenAtMillis == null) return 0
    val since = Instant.ofEpochMilli(seenAtMillis)
    return history.count { item ->
        item.key == agent.key &&
            (parseInstant(item.completed_at) ?: parseInstant(item.asked_at ?: ""))?.isAfter(since) == true
    }
}

/** Initial visible character budget before showing "Read more" (ADR-0001 / Spec #33). */
const val INITIAL_READ_MORE_CHARS = 1200

/** Additional characters revealed per "Read more" tap. */
const val READ_MORE_STEP_CHARS = 2500

/**
 * The first blocks of a long answer, and whether more were left: a messaging app shows a long
 * message as a part with a "Read more" under it.
 */
data class TruncatedBlocks(
    val blocks: List<MdBlock>,
    val truncated: Boolean
)

/** A line-boundary-truncated plain text capture and whether more text remains. */
data class TruncatedText(
    val text: String,
    val truncated: Boolean
)

/**
 * Keeps the blocks that fit in [limit] characters, cutting oversized code blocks on line boundaries
 * and oversized single paragraphs on word boundaries so "Read more" expands cumulatively without
 * slicing lines or leaving fenced code blocks open.
 */
fun truncateBlocks(blocks: List<MdBlock>, limit: Int = INITIAL_READ_MORE_CHARS): TruncatedBlocks {
    if (blocks.isEmpty()) return TruncatedBlocks(emptyList(), false)
    var length = 0
    val kept = mutableListOf<MdBlock>()
    for ((index, block) in blocks.withIndex()) {
        val size = blockLength(block)
        val remaining = (limit - length).coerceAtLeast(0)
        if (size <= remaining) {
            kept += block
            length += size
            continue
        }
        when {
            block is MdBlock.Code && (kept.isEmpty() || remaining >= 200) -> {
                val sliced = truncateCodeBlock(block, remaining.coerceAtLeast(1))
                kept += sliced.first
                val more = sliced.second || index + 1 < blocks.size
                return TruncatedBlocks(kept, more)
            }
            block is MdBlock.Paragraph && (kept.isEmpty() || remaining >= 200) -> {
                val sliced = truncateParagraph(block, remaining.coerceAtLeast(1))
                kept += sliced.first
                val more = sliced.second || index + 1 < blocks.size
                return TruncatedBlocks(kept, more)
            }
            kept.isEmpty() -> {
                kept += block
                return TruncatedBlocks(kept, index + 1 < blocks.size)
            }
            else -> return TruncatedBlocks(kept, true)
        }
    }
    return TruncatedBlocks(kept, false)
}

/**
 * Truncates terminal screen captures cleanly on line boundaries up to [limit] characters.
 */
fun truncateScreenText(text: String, limit: Int = INITIAL_READ_MORE_CHARS): TruncatedText {
    if (text.length <= limit) return TruncatedText(text, false)
    val cut = truncateOnLineBoundary(text, limit)
    return TruncatedText(cut, cut.length < text.length)
}

private fun truncateCodeBlock(block: MdBlock.Code, limit: Int): Pair<MdBlock.Code, Boolean> {
    if (block.text.length <= limit) return block to false
    val cut = truncateOnLineBoundary(block.text, limit)
    return MdBlock.Code(cut) to (cut.length < block.text.length)
}

private fun truncateOnLineBoundary(text: String, limit: Int): String {
    if (text.length <= limit) return text
    val lines = text.split('\n')
    val out = StringBuilder()
    for (line in lines) {
        val nextLen = if (out.isEmpty()) line.length else out.length + 1 + line.length
        if (out.isNotEmpty() && nextLen > limit) break
        if (out.isNotEmpty()) out.append('\n')
        out.append(line)
        if (nextLen >= limit) break
    }
    return out.toString()
}

private fun truncateParagraph(block: MdBlock.Paragraph, limit: Int): Pair<MdBlock.Paragraph, Boolean> {
    val keptSpans = mutableListOf<MdSpan>()
    var used = 0
    for ((idx, span) in block.spans.withIndex()) {
        val remaining = limit - used
        if (remaining <= 0) return MdBlock.Paragraph(keptSpans) to true
        if (span.text.length <= remaining) {
            keptSpans += span
            used += span.text.length
        } else {
            val prefix = span.text.take(remaining)
            val breakAt = prefix.lastIndexOfAny(charArrayOf(' ', '\n', '\t'))
            val clean = if (breakAt > 0) prefix.substring(0, breakAt).trimEnd() else prefix.trimEnd()
            val text = if (clean.isEmpty()) prefix else "$clean…"
            keptSpans += span.copy(text = text)
            val more = clean.length < span.text.length || idx + 1 < block.spans.size
            return MdBlock.Paragraph(keptSpans) to more
        }
    }
    return MdBlock.Paragraph(keptSpans) to false
}

/** How much room a block takes, in characters. */
private fun blockLength(block: MdBlock): Int = when (block) {
    is MdBlock.Heading -> block.spans.sumOf { it.text.length }
    is MdBlock.Paragraph -> block.spans.sumOf { it.text.length }
    is MdBlock.ListItem -> block.marker.length + block.spans.sumOf { it.text.length }
    is MdBlock.Code -> block.text.length
    is MdBlock.Record -> block.fields.sumOf { (header, spans) -> header.length + spans.sumOf { it.text.length } }
    is MdBlock.Quote -> block.spans.sumOf { it.text.length }
    MdBlock.Rule -> 0
}

/**
 * Whether a chat matches the search: its name, the agent kind, its workspace or title, or the text
 * of the last thing it said.
 */
fun matchesQuery(agent: AgentState, history: List<HistoryItem>, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val last = history.firstOrNull { it.key == agent.key }
    return agent.label.contains(q, ignoreCase = true) ||
        agent.agent.contains(q, ignoreCase = true) ||
        (agent.workspace ?: "").contains(q, ignoreCase = true) ||
        (agent.title ?: "").contains(q, ignoreCase = true) ||
        (last?.response ?: "").contains(q, ignoreCase = true) ||
        (last?.query ?: "").contains(q, ignoreCase = true)
}

/** The time shown at the end of a chat row: the hour today, the day this week, the date after that. */
sealed interface ChatStamp {
    data class Today(val time: LocalTime) : ChatStamp
    data class ThisWeek(val day: DayOfWeek) : ChatStamp
    data class Older(val date: LocalDate) : ChatStamp
}

/**
 * The [ChatStamp] for an RFC 3339 [timestamp] at [now]: null when unreadable. A timestamp from tomorrow
 * (the host's clock ahead of the phone's) counts as today, like `ageOf`.
 */
fun chatStamp(timestamp: String, now: Instant, zone: ZoneId = ZoneId.systemDefault()): ChatStamp? =
    chatStamp(parseInstant(timestamp), now, zone)

/** [chatStamp] for an [instant] already parsed; null for none (an agent that never reported a time). */
fun chatStamp(instant: Instant?, now: Instant, zone: ZoneId = ZoneId.systemDefault()): ChatStamp? {
    if (instant == null) return null
    val at = instant.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(at.toLocalDate(), today)
    return when {
        days <= 0 -> ChatStamp.Today(at.toLocalTime())
        days < 7 -> ChatStamp.ThisWeek(at.dayOfWeek)
        else -> ChatStamp.Older(at.toLocalDate())
    }
}

/** Whether a day separator reads "Today", "Yesterday", a weekday this week, or a full date. */
sealed interface ChatDay {
    data object Today : ChatDay
    data object Yesterday : ChatDay
    data class ThisWeek(val day: DayOfWeek) : ChatDay
    data class Older(val date: LocalDate) : ChatDay
}

fun chatDay(date: LocalDate, today: LocalDate): ChatDay {
    val days = ChronoUnit.DAYS.between(date, today)
    return when {
        days <= 0L -> ChatDay.Today
        days == 1L -> ChatDay.Yesterday
        days < 7L -> ChatDay.ThisWeek(date.dayOfWeek)
        else -> ChatDay.Older(date)
    }
}

/**
 * State of the floating top date header for a scrolled chat list: [date] is the day of the topmost
 * visible entry, and [isDaySeparatorAtTop] is true when that item is itself the inline
 * [ChatEntry.Day] separator (so the floating pill hides while the inline pill sits flush at the top).
 */
data class StickyDayState(
    val date: LocalDate,
    val isDaySeparatorAtTop: Boolean
)

/** Resolves the floating top date pill for [firstVisibleIndex] in the conversation LazyColumn. */
fun stickyDayAt(
    entries: List<ChatEntry>,
    firstVisibleIndex: Int,
    hasInfoHeader: Boolean
): StickyDayState? {
    if (entries.isEmpty()) return null
    val entryIndex = firstVisibleIndex - if (hasInfoHeader) 1 else 0
    if (entryIndex < 0) return null
    val clamped = entryIndex.coerceAtMost(entries.lastIndex)
    val atTop = entries[clamped]
    if (atTop is ChatEntry.Day) {
        return StickyDayState(date = atTop.date, isDaySeparatorAtTop = true)
    }
    for (i in clamped downTo 0) {
        val e = entries[i]
        if (e is ChatEntry.Day) {
            return StickyDayState(date = e.date, isDaySeparatorAtTop = false)
        }
    }
    return null
}

internal fun parseInstant(value: String): Instant? =
    value.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
