package ua.blackout.cherkasy.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleFetcherTest {
    private val now = 100 * 3_600_000L
    private fun snapshot(hoursAgo: Int) = Snapshot(fetchedAt = now - hoursAgo * 3_600_000L, days = emptyList())

    @Test
    fun recentPublishedCopyReplacesOlderData() {
        val next = ScheduleFetcher.fallback(snapshot(2), snapshot(0), "HTTP 503", now)
        assertEquals(now, next.fetchedAt)
        assertNull(next.lastError)
    }

    @Test
    fun oldPublishedCopyKeepsTheError() {
        val next = ScheduleFetcher.fallback(snapshot(9), snapshot(5), "HTTP 503", now)
        assertEquals(snapshot(5).fetchedAt, next.fetchedAt)
        assertEquals("HTTP 503", next.lastError)
    }

    @Test
    fun publishedCopyNeverReplacesNewerData() {
        val next = ScheduleFetcher.fallback(snapshot(1), snapshot(3), "HTTP 503", now)
        assertEquals(snapshot(1).copy(lastError = "HTTP 503"), next)
    }

    @Test
    fun nothingAvailableReportsTheError() {
        val next = ScheduleFetcher.fallback(null, null, "offline", now)
        assertEquals(0, next.fetchedAt)
        assertEquals("offline", next.lastError)
    }

    @Test
    fun errorPageIsNotANewsList() {
        val list = javaClass.classLoader!!.getResource("list-2026-11-17.html")!!.readText()
        assertTrue(ScheduleParser.isNewsList(list))
        assertFalse(ScheduleParser.isNewsList("<html><body>Технічні роботи</body></html>"))
    }
}
