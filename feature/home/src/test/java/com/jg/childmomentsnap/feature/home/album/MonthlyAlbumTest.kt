package com.jg.childmomentsnap.feature.home.album

import com.jg.childmomentsnap.core.domain.album.RecentAlbum
import com.jg.childmomentsnap.core.domain.album.monthlyAlbum
import com.jg.childmomentsnap.core.domain.album.recentAlbum
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.feature.home.journal.clockLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal val childA = JournalChild("a", "첫째")
internal val childB = JournalChild("b", "둘째")
internal val leapMonth: YearMonth = YearMonth.of(2024, 2)

internal fun moment(
    key: String,
    day: LocalDate,
    children: List<JournalChild> = listOf(childA),
    hidden: Boolean = false,
    saved: Long? = null,
    photo: String = ""
) = JournalMoment(
    key = key,
    date = day,
    createdAtMillis = saved,
    text = "본문 $key",
    photo = photo,
    children = children,
    author = "작성자",
    visibility = "나만 보기",
    hidden = hidden,
    canEdit = true
)

class MonthlyAlbumTest {
    @Test
    fun siblingEntryBelongsToEachChildAndOnlyOnceToAll() {
        val both = moment("both", leapMonth.atDay(4), listOf(childA, childB))
        val older = moment("older", leapMonth.atDay(5), listOf(childA))
        val unassigned = moment("legacy", leapMonth.atDay(6), emptyList())
        val input = listOf(both, older, both, unassigned)
        val all = monthlyAlbum(input, leapMonth, null)
        assertEquals(listOf(unassigned, older, both), all.entries)
        assertEquals(3, all.days.size)
        assertEquals(listOf(older, both), monthlyAlbum(input, leapMonth, "a").entries)
        val one = monthlyAlbum(input, leapMonth, "b")
        assertEquals(both, one.first)
        assertNull(one.latest)
        assertTrue(monthlyAlbum(input, leapMonth, "missing").entries.isEmpty())
    }

    @Test
    fun recordDayWinsOverSaveInstantAcrossMonthEndLeapDayAndZoneChanges() {
        val march = Instant.parse("2024-03-01T01:00:00Z").toEpochMilli()
        val first = moment("first", leapMonth.atDay(1), saved = march + 2)
        val last = moment("last", leapMonth.atEndOfMonth(), saved = march)
        val hidden = moment("hidden", leapMonth.atEndOfMonth(), hidden = true, saved = march)
        val entries = listOf(
            last, first, hidden,
            moment("jan", leapMonth.atDay(1).minusDays(1), saved = march),
            moment("mar", leapMonth.atEndOfMonth().plusDays(1), saved = march)
        )
        val album = monthlyAlbum(entries, leapMonth, null)
        assertEquals(first, album.first)
        assertEquals(last, album.latest)
        assertEquals(listOf(last), album.days[LocalDate.of(2024, 2, 29)])
        assertEquals(listOf(last, first), album.entries)
        val restored = album.hidden.single()
        assertEquals("29일 · 10:00 · 작성자", restored.caption(ZoneId.of("Asia/Seoul")))
        assertEquals("29일 · 17:00 · 작성자", restored.caption(ZoneId.of("America/Los_Angeles")))
    }

    @Test
    fun sameDayUsesSaveOrderAndKeepsTextOnlyEntries() {
        val first = moment("one", leapMonth.atDay(9), saved = 1L)
        val latest = moment("two", first.date, saved = 2L, photo = "content://test/picture")
        val album = monthlyAlbum(listOf(first, latest), leapMonth, null)
        assertEquals(1, album.days.size)
        assertEquals(listOf(latest, first), album.days[first.date])
        assertEquals(first, album.first)
        assertEquals(latest, album.latest)
    }

    @Test
    fun migratedClockOrdersTheFirstAndLatestAndKeepsItsWallTimeInEveryZone() {
        val first = moment("local-1", leapMonth.atDay(5)).copy(legacyTime = LocalTime.of(9, 37))
        val latest = moment("local-2", first.date).copy(legacyTime = LocalTime.of(15, 5))
        val hidden = moment("local-3", first.date, hidden = true).copy(legacyTime = LocalTime.of(21, 40))
        val album = monthlyAlbum(listOf(first, latest, hidden), leapMonth, null)
        assertEquals(first, album.first)
        assertEquals(latest, album.latest)
        assertEquals(listOf(latest, first), album.days[first.date])
        assertEquals("오전 9:37", first.clockLabel())
        assertEquals("오후 3:05", latest.clockLabel())
        for (zone in listOf("Asia/Seoul", "America/Los_Angeles")) {
            assertEquals("5일 · 21:40 · 작성자", album.hidden.single().caption(ZoneId.of(zone)))
        }
    }

    @Test
    fun hiddenOnlyMonthDoesNotRevealCountsPicturesOrAnInventedTime() {
        val hidden = moment("secret", leapMonth.atDay(1), hidden = true, photo = "file:///test")
        val album = monthlyAlbum(listOf(hidden), leapMonth, null)
        assertTrue(album.entries.isEmpty())
        assertTrue(album.days.isEmpty())
        assertNull(album.first)
        assertNull(album.latest)
        assertNull(album.previous)
        assertEquals("1일 · 시각 미상 · 작성자", album.hidden.single().caption(ZoneId.of("Asia/Seoul")))
        val restored = hidden.copy(hidden = false)
        assertEquals(restored, monthlyAlbum(listOf(restored), leapMonth, null).first)
        assertTrue(monthlyAlbum(emptyList(), leapMonth, null).hidden.isEmpty())
    }

    @Test
    fun januaryShortcutRespectsChildSelectionAndExcludesHiddenAndFutureDays() {
        val today = LocalDate.of(2025, 1, 3)
        val december = YearMonth.of(2024, 12)
        val onlyA = moment("a", december.atDay(1))
        val both = moment("both", december.atEndOfMonth(), listOf(childA, childB))
        val onlyB = moment("b", today.minusDays(1), listOf(childB))
        val input = listOf(
            onlyA, both, onlyB, both,
            moment("hidden", today.minusDays(1), hidden = true),
            moment("future", today.plusDays(1))
        )
        assertEquals(RecentAlbum(december, 2), recentAlbum(input, "a", today))
        assertEquals("12월 일기 2개 돌아보기", recentAlbum(input, "a", today)?.label)
        assertEquals(RecentAlbum(YearMonth.from(today), 1), recentAlbum(input, null, today))
        val withoutFuture = input.filter { it.date <= today }
        assertEquals(RecentAlbum(december, 2), monthlyAlbum(withoutFuture, YearMonth.from(today), "a").previous)
        assertNull(recentAlbum(input + moment("now", today), "a", today))
        assertNull(recentAlbum(emptyList(), null, today))
    }
}
