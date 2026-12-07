package com.bigmoe.onedge.ui.home

import com.bigmoe.onedge.data.repository.ChatSessionDomainModel
import java.text.Normalizer
import java.util.Locale

/** How the chat list is ordered (the filter button of the chat list, like the one in the tablet layout of the Claude app). */
enum class ChatSort { NEWEST, OLDEST, TITLE }

/** How far back the chat list reaches. */
enum class ChatRange { ALL, TODAY, WEEK, MONTH }

/** Search, sort and date range of the chat list. Pure, so it is unit-tested; the panel only holds the three choices. */
object ChatListFilter {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Lower case, accents removed, runs of spaces collapsed: "Crème  Brûlée" matches "creme brulee". */
    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Every word of [query] must appear in the title or in one of the model names; an empty query matches everything. */
    fun matches(session: ChatSessionDomainModel, query: String): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = normalize(session.title + " " + session.modelNames.joinToString(" "))
        return words.all { it in haystack }
    }

    /** [startOfToday] is the local midnight in epoch milliseconds (the caller knows the time zone). */
    fun inRange(session: ChatSessionDomainModel, range: ChatRange, now: Long, startOfToday: Long): Boolean = when (range) {
        ChatRange.ALL -> true
        ChatRange.TODAY -> session.updatedAt >= startOfToday
        ChatRange.WEEK -> session.updatedAt >= now - 7 * DAY_MS
        ChatRange.MONTH -> session.updatedAt >= now - 30 * DAY_MS
    }

    fun apply(
        sessions: List<ChatSessionDomainModel>,
        query: String,
        sort: ChatSort,
        range: ChatRange,
        now: Long,
        startOfToday: Long
    ): List<ChatSessionDomainModel> {
        val kept = sessions.filter { matches(it, query) && inRange(it, range, now, startOfToday) }
        return when (sort) {
            ChatSort.NEWEST -> kept.sortedByDescending { it.updatedAt }
            ChatSort.OLDEST -> kept.sortedBy { it.updatedAt }
            ChatSort.TITLE -> kept.sortedWith(compareBy<ChatSessionDomainModel> { normalize(it.title) }.thenByDescending { it.updatedAt })
        }
    }

    /** The default view: nothing searched, newest first, no date limit. */
    fun isDefault(query: String, sort: ChatSort, range: ChatRange): Boolean =
        query.isBlank() && sort == ChatSort.NEWEST && range == ChatRange.ALL

    /** Parses a saved choice, falling back to the default instead of failing on an unknown name. */
    fun sortOf(name: String?): ChatSort = ChatSort.entries.firstOrNull { it.name == name } ?: ChatSort.NEWEST
    fun rangeOf(name: String?): ChatRange = ChatRange.entries.firstOrNull { it.name == name } ?: ChatRange.ALL
}
