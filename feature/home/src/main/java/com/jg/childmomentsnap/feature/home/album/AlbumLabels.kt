package com.jg.childmomentsnap.feature.home.album

import com.jg.childmomentsnap.core.domain.album.HiddenMoment
import com.jg.childmomentsnap.core.domain.album.RecentAlbum
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val RecentAlbum.label: String get() = "${month.monthValue}월 일기 ${count}개 돌아보기"

private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREA)

internal fun HiddenMoment.caption(zone: ZoneId): String {
    val time = createdAtMillis?.let { clock.format(Instant.ofEpochMilli(it).atZone(zone)) }
        ?: legacyTime?.format(clock)
    return "${date.dayOfMonth}일 · ${time ?: "시각 미상"} · $author"
}
