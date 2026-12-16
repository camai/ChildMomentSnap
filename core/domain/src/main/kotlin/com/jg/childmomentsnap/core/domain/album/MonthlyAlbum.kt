package com.jg.childmomentsnap.core.domain.album

import com.jg.childmomentsnap.core.model.JournalMoment
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

data class RecentAlbum(val month: YearMonth, val count: Int)

/** 호출자가 열람 권한을 확인한 일기를 전달한다. 오늘의 일기 목록에는 회고에서 숨긴 글도 남는다. */
fun recentAlbum(
    entries: List<JournalMoment>,
    selectedChildId: String?,
    today: LocalDate
): RecentAlbum? {
    val filtered = entries.forChild(selectedChildId)
    if (filtered.any { it.date == today }) return null
    return filtered.recentBefore(today)
}

data class MonthlyAlbum(
    val entries: List<JournalMoment>,
    val hidden: List<HiddenMoment>,
    val previous: RecentAlbum?
) {
    val days = entries.groupBy { it.date }
    val first = entries.lastOrNull()
    val latest = entries.firstOrNull()?.takeIf { entries.size > 1 }
}

// 복원 목록으로 본문, 사진, 아이 이름을 넘기지 않는다.
data class HiddenMoment(
    val key: String,
    val date: LocalDate,
    val createdAtMillis: Long?,
    val author: String,
    val legacyTime: LocalTime? = null
)

fun monthlyAlbum(
    entries: List<JournalMoment>,
    month: YearMonth,
    selectedChildId: String?
): MonthlyAlbum {
    val filtered = entries.forChild(selectedChildId)
    // 사용자가 고른 날짜가 기준이다. 저장 시각은 같은 날짜 안에서만 순서를 정한다.
    val (hidden, visible) = filtered
        .filter { it.date.year == month.year && it.date.monthValue == month.monthValue }
        .sortedWith(JournalMoment.newestFirst)
        .partition { it.hidden }
    return MonthlyAlbum(
        entries = visible,
        hidden = hidden.map { HiddenMoment(it.key, it.date, it.createdAtMillis, it.author, it.legacyTime) },
        previous = if (visible.isEmpty()) filtered.recentBefore(month.atDay(1)) else null
    )
}

private fun List<JournalMoment>.forChild(id: String?): List<JournalMoment> =
    asSequence()
        .filter { entry -> id == null || entry.children.any { it.id == id } }
        .distinctBy { it.key }
        .toList()

private fun List<JournalMoment>.recentBefore(before: LocalDate): RecentAlbum? {
    val earlier = filter { !it.hidden && it.date < before }
    val lastDate = earlier.maxOfOrNull { it.date } ?: return null
    val month = YearMonth.from(lastDate)
    return RecentAlbum(month, earlier.count { YearMonth.from(it.date) == month })
}
