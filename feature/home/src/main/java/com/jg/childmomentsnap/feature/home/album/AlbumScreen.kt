package com.jg.childmomentsnap.feature.home.album

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.domain.album.RecentAlbum
import com.jg.childmomentsnap.core.domain.album.monthlyAlbum
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@Composable
fun AlbumScreen(
    entries: List<JournalMoment>,
    children: List<JournalChild>,
    month: YearMonth,
    selectedChildId: String?,
    onSelectChild: (String?) -> Unit,
    onMonth: (YearMonth) -> Unit,
    onOpen: (String) -> Unit,
    onHidden: (String, Boolean) -> Unit,
    photo: @Composable (JournalMoment, Modifier) -> Unit,
    modifier: Modifier = Modifier
) {
    val today = LocalDate.now()
    val current = YearMonth.from(today)
    val album = remember(entries, month, selectedChildId) { monthlyAlbum(entries, month, selectedChildId) }
    var selectedDay by remember(month, selectedChildId) { mutableStateOf<LocalDate?>(null) }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        key(month, selectedChildId) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        "돌아보기",
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() }
                    )
                }
                item { ChildFilters(children, selectedChildId, onSelectChild) }
                item { MonthHeader(month, current, onMonth) }
                val first = album.first
                if (first == null) {
                    item { EmptyMonth(album.previous, current, month, onMonth) }
                } else {
                    item { AlbumStats(album.days.size, album.entries.size) }
                    item { AlbumHighlights(first, album.latest, onOpen, photo) }
                    item { SectionTitle("사진 달력") }
                    item {
                        PhotoCalendar(month, today, album.days, photo) { day, moments ->
                            if (moments.size == 1) onOpen(moments.single().key)
                            else selectedDay = day
                        }
                    }
                    item { SectionTitle("이달의 일기") }
                    items(album.entries, key = { "entry-${it.key}" }) { entry ->
                        AlbumEntry(
                            entry = entry,
                            photo = photo,
                            onOpen = { onOpen(entry.key) },
                            onHide = { onHidden(entry.key, true) }
                        )
                    }
                }
                if (album.hidden.isNotEmpty()) {
                    item {
                        SectionTitle("돌아보기에서 뺀 일기")
                        Text(
                            "사진과 제목은 가려 두었어요.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    items(album.hidden, key = { "restore-${it.key}" }) { hidden ->
                        Surface(
                            onClick = { onHidden(hidden.key, false) },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(hidden.caption(ZoneId.systemDefault()))
                                Text(
                                    "다시 표시하기",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 날짜만 기억하고, 열린 목록도 권한이나 숨김 상태가 바뀔 때마다 다시 구한다.
    val day = selectedDay
    val sameDay = day?.let { album.days[it] }
    if (day != null && sameDay.isNullOrEmpty()) {
        // 권한 회수로 닫힌 목록이 이후 동기화에서 저절로 다시 열리지 않게 한다.
        SideEffect { selectedDay = null }
    } else if (day != null && !sameDay.isNullOrEmpty()) {
        AlertDialog(
            onDismissRequest = { selectedDay = null },
            title = { Text("${day.monthValue}월 ${day.dayOfMonth}일 일기 ${sameDay.size}개") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sameDay, key = { it.key }) { entry ->
                        AlbumEntry(entry, photo, onOpen = {
                            selectedDay = null
                            onOpen(entry.key)
                        })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedDay = null }) { Text("닫기") }
            }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 4.dp).semantics { heading() }
    )
}

@Composable
private fun AlbumStats(dayCount: Int, count: Int) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MomentsIcon(MomentsArt.DIARY, Modifier.size(22.dp))
            AlbumLabel(
                first = "${dayCount}일 동안 남긴",
                second = "일기 ${count}개",
                style = MaterialTheme.typography.bodyLarge,
                centered = true
            )
        }
    }
}

// 큰 글자에서 '년', '월', '개'만 다음 줄로 떨어지지 않도록 의미 단위로 배치한다.
@Composable
internal fun AlbumLabel(
    first: String,
    second: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    centered: Boolean = false
) {
    FlowRow(
        modifier = modifier.clearAndSetSemantics { text = AnnotatedString("$first $second") },
        horizontalArrangement = Arrangement.spacedBy(
            4.dp,
            if (centered) Alignment.CenterHorizontally else Alignment.Start
        )
    ) {
        Text(first, style = style)
        Text(second, style = style)
    }
}

@Composable
private fun EmptyMonth(
    previous: RecentAlbum?,
    current: YearMonth,
    month: YearMonth,
    onMonth: (YearMonth) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MomentsIcon(MomentsArt.MONTH)
        Text(
            "이달에 볼 기록이 없어요",
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        Text(
            "다른 달을 고르거나 아이 선택을 바꿔 보세요.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (previous != null) {
            Button(onClick = { onMonth(previous.month) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(previous.label, textAlign = TextAlign.Center)
            }
        }
        if (month != current) {
            TextButton(onClick = { onMonth(current) }) { Text("이번 달 보기") }
        }
    }
}
