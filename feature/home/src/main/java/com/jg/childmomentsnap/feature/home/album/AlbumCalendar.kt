package com.jg.childmomentsnap.feature.home.album

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.model.JournalMoment
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth

@Composable
internal fun MonthHeader(month: YearMonth, current: YearMonth, onMonth: (YearMonth) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = { picking = true },
            modifier = Modifier.weight(1f).wrapContentWidth(Alignment.Start),
            shape = MaterialTheme.shapes.small,
            contentPadding = PaddingValues(0.dp)
        ) {
            AlbumLabel(
                first = "${month.year}년",
                second = "${month.monthValue}월",
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.headlineSmall.copy(color = MaterialTheme.colorScheme.onSurface)
            )
            Icon(Icons.Default.KeyboardArrowDown, null)
        }
        IconButton(
            onClick = { onMonth(month.minusMonths(1)) },
            enabled = month != YearMonth.of(Year.MIN_VALUE, 1)
        ) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "이전 달")
        }
        IconButton(onClick = { onMonth(month.plusMonths(1)) }, enabled = month < current) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "다음 달")
        }
    }
    if (picking) {
        var year by remember { mutableStateOf(month.year) }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { year-- }, enabled = year > Year.MIN_VALUE) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "이전 해")
                    }
                    Text("${year}년", Modifier.weight(1f), textAlign = TextAlign.Center)
                    IconButton(onClick = { year++ }, enabled = year < current.year) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "다음 해")
                    }
                }
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    repeat(4) { row ->
                        Row {
                            repeat(3) { column ->
                                val next = YearMonth.of(year, row * 3 + column + 1)
                                val active = month == next
                                TextButton(
                                    onClick = {
                                        picking = false
                                        onMonth(next)
                                    },
                                    enabled = next <= current,
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    modifier = Modifier.weight(1f).semantics { selected = active }
                                ) {
                                    Text(
                                        "${next.monthValue}월",
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picking = false }) { Text("닫기") }
            }
        )
    }
}

private val weekdays = listOf("일", "월", "화", "수", "목", "금", "토")

@Composable
internal fun PhotoCalendar(
    month: YearMonth,
    today: LocalDate,
    days: Map<LocalDate, List<JournalMoment>>,
    photo: @Composable (JournalMoment, Modifier) -> Unit,
    onChoose: (LocalDate, List<JournalMoment>) -> Unit
) {
    val firstColumn = month.atDay(1).dayOfWeek.value % 7
    val rows = (firstColumn + month.lengthOfMonth() + 6) / 7
    val style = MaterialTheme.typography.bodyMedium
    val minimum = with(LocalDensity.current) { maxOf(48.dp, style.fontSize.toDp() * 2 + 16.dp) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = maxOf(maxWidth / 7, minimum)
        Column(Modifier.horizontalScroll(rememberScrollState()).width(cell * 7)) {
            Row(Modifier.clearAndSetSemantics {}) {
                weekdays.forEach {
                    Text(
                        it,
                        modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            repeat(rows) { row ->
                Row(Modifier.fillMaxWidth().height(cell)) {
                    repeat(7) { column ->
                        val number = row * 7 + column - firstColumn + 1
                        val modifier = Modifier.weight(1f).fillMaxSize()
                        if (number in 1..month.lengthOfMonth()) {
                            val date = month.atDay(number)
                            val entries = days[date].orEmpty()
                            CalendarDay(date, date == today, entries, photo, modifier) {
                                onChoose(date, entries)
                            }
                        } else {
                            Box(modifier)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDay(
    date: LocalDate,
    today: Boolean,
    entries: List<JournalMoment>,
    photo: @Composable (JournalMoment, Modifier) -> Unit,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val picture = entries.firstOrNull { it.photo.isNotBlank() }
    val colors = MaterialTheme.colorScheme
    val weekday = weekdays[date.dayOfWeek.value % 7]
    val label = "${date.year}년 ${date.monthValue}월 ${date.dayOfMonth}일 ${weekday}요일, 일기 ${entries.size}개"
    val action = if (entries.isEmpty()) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Box(
        modifier = modifier.clip(MaterialTheme.shapes.medium)
            .then(action)
            .semantics { contentDescription = if (today) "오늘, $label" else label }
            .padding(2.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.medium).clearAndSetSemantics {},
            contentAlignment = Alignment.Center
        ) {
            if (picture != null) {
                photo(picture, Modifier.fillMaxSize())
            } else if (entries.isNotEmpty()) {
                Box(Modifier.fillMaxSize().background(colors.secondaryContainer))
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                        .size(4.dp).background(colors.primary, CircleShape)
                )
            }
            Text(
                date.dayOfMonth.toString(),
                modifier = if (picture == null) Modifier else Modifier
                    .align(Alignment.BottomCenter)
                    .background(colors.surface.copy(alpha = 0.93f), CircleShape)
                    .padding(horizontal = 5.dp),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (today || entries.isNotEmpty()) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    picture != null -> colors.onSurface
                    entries.isNotEmpty() -> colors.onSecondaryContainer
                    today -> colors.primary
                    else -> colors.onSurfaceVariant
                }
            )
        }
    }
}
