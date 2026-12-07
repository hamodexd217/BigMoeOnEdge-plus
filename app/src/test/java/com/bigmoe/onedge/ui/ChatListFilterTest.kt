package com.bigmoe.onedge.ui

import com.bigmoe.onedge.data.repository.ChatSessionDomainModel
import com.bigmoe.onedge.ui.home.ChatListFilter
import com.bigmoe.onedge.ui.home.ChatRange
import com.bigmoe.onedge.ui.home.ChatSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListFilterTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day + 15 * 60 * 60 * 1000 // 15:00 on day 100
    private val startOfToday = 100 * day

    private fun chat(id: String, title: String, updatedAt: Long, models: List<String> = emptyList()) =
        ChatSessionDomainModel(id = id, title = title, createdAt = updatedAt, updatedAt = updatedAt, modelNames = models)

    private val sessions = listOf(
        chat("a", "Fix APK signature mismatch", now - 2 * day),
        chat("b", "code a random game 2d", now - 3_600_000, listOf("Qwen3.6-35B-A3B")),
        chat("c", "Éclair recipe", now - 40 * day),
        chat("d", "hello", now - 6 * day),
    )

    @Test
    fun anEmptyQueryKeepsEverythingNewestFirst() {
        val out = ChatListFilter.apply(sessions, "  ", ChatSort.NEWEST, ChatRange.ALL, now, startOfToday)
        assertEquals(listOf("b", "a", "d", "c"), out.map { it.id })
    }

    @Test
    fun everyWordOfTheQueryMustMatchInAnyOrderIgnoringCaseAndAccents() {
        assertEquals(listOf("a"), ChatListFilter.apply(sessions, "MISMATCH apk", ChatSort.NEWEST, ChatRange.ALL, now, startOfToday).map { it.id })
        assertEquals(listOf("c"), ChatListFilter.apply(sessions, "eclair", ChatSort.NEWEST, ChatRange.ALL, now, startOfToday).map { it.id })
        assertTrue(ChatListFilter.apply(sessions, "apk banana", ChatSort.NEWEST, ChatRange.ALL, now, startOfToday).isEmpty())
    }

    @Test
    fun theModelNameIsSearchableToo() {
        assertEquals(listOf("b"), ChatListFilter.apply(sessions, "qwen3.6", ChatSort.NEWEST, ChatRange.ALL, now, startOfToday).map { it.id })
    }

    @Test
    fun rangesCutByAge() {
        assertEquals(listOf("b"), ChatListFilter.apply(sessions, "", ChatSort.NEWEST, ChatRange.TODAY, now, startOfToday).map { it.id })
        assertEquals(listOf("b", "a", "d"), ChatListFilter.apply(sessions, "", ChatSort.NEWEST, ChatRange.WEEK, now, startOfToday).map { it.id })
        assertEquals(listOf("b", "a", "d"), ChatListFilter.apply(sessions, "", ChatSort.NEWEST, ChatRange.MONTH, now, startOfToday).map { it.id })
        assertEquals(4, ChatListFilter.apply(sessions, "", ChatSort.NEWEST, ChatRange.ALL, now, startOfToday).size)
    }

    @Test
    fun sortOrders() {
        assertEquals(listOf("c", "d", "a", "b"), ChatListFilter.apply(sessions, "", ChatSort.OLDEST, ChatRange.ALL, now, startOfToday).map { it.id })
        // "Éclair" sorts as "eclair", between "code" and "Fix"
        assertEquals(listOf("b", "c", "a", "d"), ChatListFilter.apply(sessions, "", ChatSort.TITLE, ChatRange.ALL, now, startOfToday).map { it.id })
    }

    @Test
    fun queryAndRangeCombine() {
        assertTrue(ChatListFilter.apply(sessions, "eclair", ChatSort.NEWEST, ChatRange.WEEK, now, startOfToday).isEmpty())
    }

    @Test
    fun normalizeAndDefaults() {
        assertEquals("creme brulee", ChatListFilter.normalize("  Crème   BRÛLÉE "))
        assertTrue(ChatListFilter.isDefault("", ChatSort.NEWEST, ChatRange.ALL))
        assertFalse(ChatListFilter.isDefault("x", ChatSort.NEWEST, ChatRange.ALL))
        assertFalse(ChatListFilter.isDefault("", ChatSort.TITLE, ChatRange.ALL))
        assertEquals(ChatSort.NEWEST, ChatListFilter.sortOf("nonsense"))
        assertEquals(ChatSort.TITLE, ChatListFilter.sortOf("TITLE"))
        assertEquals(ChatRange.ALL, ChatListFilter.rangeOf(null))
        assertEquals(ChatRange.WEEK, ChatListFilter.rangeOf("WEEK"))
    }
}
