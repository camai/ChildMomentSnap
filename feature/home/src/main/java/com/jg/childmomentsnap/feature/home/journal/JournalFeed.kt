package com.jg.childmomentsnap.feature.home.journal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.domain.album.recentAlbum
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon
import com.jg.childmomentsnap.core.ui.component.home.MomentsTab
import com.jg.childmomentsnap.feature.home.album.ChildFilters
import com.jg.childmomentsnap.feature.home.album.label
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.ui.layout.ContentScale

internal fun LocalDate.label(): String =
    if (this == LocalDate.MIN) "날짜 확인 필요" else format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN))

internal fun JournalMoment.clockLabel(): String {
    val time = createdAtMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime() }
        ?: legacyTime
    return time?.format(DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN)).orEmpty()
}

@Composable
internal fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        val primary = MaterialTheme.colorScheme.primary
        Canvas(Modifier.size(27.dp)) {
            val w = size.width
            repeat(8) { leaf ->
                rotate(45f * leaf) {
                    drawOval(Color(0xFFF6A334), Offset(0.4f * w, 0f), Size(0.2f * w, 0.33f * w))
                }
            }
            drawCircle(primary, radius = w * .1f)
        }
        Text("Moments", style = MaterialTheme.typography.displayLarge, color = primary)
    }
}

@Composable
internal fun DiaryImage(
    source: String,
    remote: suspend (String) -> ByteArray,
    modifier: Modifier,
    fit: Boolean = false,
    onBroken: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    var bytes by remember(source) { mutableStateOf<ByteArray?>(null) }
    var broken by remember(source) { mutableStateOf(false) }
    val shared = source.startsWith("family:")
    val supported = source.startsWith("content://") || source.startsWith("file:/") || source.startsWith("/")
    LaunchedEffect(source) {
        if (shared) {
            bytes = safeRunCatching { remote(source) }.getOrNull()
            broken = bytes == null
        } else if (!supported) broken = true
    }
    LaunchedEffect(broken, source) { onBroken(broken) }
    val request = remember(source, bytes) {
        if ((shared && bytes != null) || supported) {
            ImageRequest.Builder(context).data(bytes ?: source)
                .diskCachePolicy(CachePolicy.DISABLED).networkCachePolicy(CachePolicy.DISABLED)
                .memoryCachePolicy(if (shared || source.startsWith("content:")) CachePolicy.DISABLED else CachePolicy.ENABLED)
                .build()
        } else null
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
        when {
            broken -> MomentsIcon(MomentsArt.CAMERA, Modifier.size(36.dp), "사진을 열 수 없어요")
            request == null -> CircularProgressIndicator(Modifier.size(24.dp))
            else -> AsyncImage(
                model = request, contentDescription = "일기 사진", modifier = Modifier.fillMaxSize(),
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                onError = { broken = true }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickDay(day: LocalDate, dismiss: () -> Unit, choose: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val selected = day.coerceIn(LocalDate.of(1900, 1, 1), today)
    val state = rememberDatePickerState(
        initialSelectedDateMillis = selected.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = 1900..today.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isAfter(today)
        }
    )
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, onClick = {
                state.selectedDateMillis?.let { choose(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                dismiss()
            }) { Text("선택") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("취소") } }
    ) { DatePicker(state) }
}

@Composable
internal fun JournalFeed(vm: JournalViewModel) {
    val state = vm.journal
    val today = LocalDate.now()
    val day = vm.day
    val writable = state.family.canWrite
    val matching = state.entries.filter { vm.childId == null || it.children.any { child -> child.id == vm.childId } }
    val entries = matching.filter { it.date == day }
    var pick by remember { mutableStateOf(false) }
    val onSelect: (LocalDate) -> Unit = { vm.day = it; vm.month = YearMonth.from(it); vm.detail = null }
    if (pick) PickDay(day, { pick = false }, onSelect)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 660.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 116.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item("header") {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Brand()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { pick = true }) {
                            Text("${day.year}년 ${day.monthValue}월")
                            Icon(Icons.Filled.KeyboardArrowDown, "날짜 선택")
                        }
                        IconButton(onClick = { vm.accountOverlay = true }) {
                            Icon(Icons.Outlined.Settings, "가족과 설정")
                        }
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    ChildFilters(state.filters, vm.childId) { vm.childId = it; vm.detail = null }
                    TextButton(onClick = { onSelect(today) }) { Text("오늘") }
                }
                Week(day, today, matching.map { it.date }.toSet(), onSelect)
            }
            if (state.drafts.isNotEmpty() && writable) {
                items(state.drafts, key = { "draft-${it.id}" }) { draft ->
                    OutlinedButton(onClick = { vm.start(draft = draft) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${draft.date?.label().orEmpty()} 작성 중인 일기 이어 쓰기")
                    }
                }
            }
            if (state.undated.isNotEmpty()) {
                items(state.undated, key = { it.key }) { undated ->
                    TextButton(onClick = { vm.detail = undated.key }) { Text("날짜를 확인할 일기 · ${undated.text.take(16)}") }
                }
            }
            item("day") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(day.label(), style = MaterialTheme.typography.titleLarge)
                    Text("${entries.size}개", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (entries.isEmpty()) {
                item("empty") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MomentsIcon(MomentsArt.DIARY, Modifier.size(72.dp))
                        if (!writable && !state.family.online) {
                            Text("인터넷에 연결하면 가족 일기를 볼 수 있어요.", style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(onClick = { vm.family(FamilyAction.Refresh) }, enabled = !vm.busy) {
                                Text("가족 일기 다시 불러오기")
                            }
                        } else {
                            Text("이날은 아직 일기가 없어요.", style = MaterialTheme.typography.titleMedium)
                        }
                        if (writable) {
                            Button(onClick = { vm.start(direct = true) }) { Text("한 줄만 쓰기") }
                        } else {
                            TextButton(onClick = { vm.selected = MomentsTab.MONTH }) { Text("돌아보기 열기") }
                        }
                        if (day == today) {
                            recentAlbum(state.entries, vm.childId, today)?.let { recent ->
                                OutlinedButton(onClick = { vm.month = recent.month; vm.selected = MomentsTab.MONTH }) {
                                    Text(recent.label)
                                }
                            }
                        }
                    }
                }
            }
            items(entries, key = { it.key }) { entry ->
                DiaryCard(entry, vm::photo) { vm.detail = entry.key }
            }
        }
    }
}

@Composable
private fun Week(day: LocalDate, today: LocalDate, days: Set<LocalDate>, onChoose: (LocalDate) -> Unit) {
    val week = day.minusDays((day.dayOfWeek.value % 7).toLong())
    val colors = MaterialTheme.colorScheme
    val font = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = maxOf(maxWidth / 7, maxOf(48.dp, (30 * font).dp))
        val scroll = rememberScrollState()
        val offset = with(LocalDensity.current) { (cell * (day.dayOfWeek.value % 7 + 1) - maxWidth).roundToPx() }
        LaunchedEffect(day, offset) { scroll.scrollTo(offset.coerceAtLeast(0)) }
        Row(Modifier.horizontalScroll(scroll)) {
            repeat(7) { index ->
                val date = week.plusDays(index.toLong())
                val selected = date == day
                val ink = when {
                    selected -> colors.onPrimary
                    date > today -> colors.onSurface.copy(alpha = .38f)
                    date == today -> colors.primary
                    else -> colors.onSurface
                }
                Column(
                    Modifier.width(cell).clip(CircleShape)
                        .background(if (selected) colors.primary else Color.Transparent)
                        .semantics { contentDescription = date.label() + if (date in days) " 기록 있음" else "" }
                        .selectable(selected, enabled = date <= today, role = Role.Button) { onChoose(date) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("일월화수목금토"[index].toString(), color = ink, style = MaterialTheme.typography.labelSmall)
                    Text(date.dayOfMonth.toString(), color = ink, style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (date == today) FontWeight.Bold else FontWeight.Medium)
                    Box(Modifier.size(5.dp).background(if (date in days) ink else Color.Transparent, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun DiaryCard(entry: JournalMoment, remote: suspend (String) -> ByteArray, open: () -> Unit) {
    var broken by remember(entry.photo) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(), onClick = open,
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        tonalElevation = 1.dp, shadowElevation = 1.dp
    ) {
        Column {
            if (entry.photo.isNotBlank()) {
                DiaryImage(entry.photo, remote, Modifier.fillMaxWidth().aspectRatio(1.52f), onBroken = { broken = it })
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (broken) Text(if (entry.canEdit) "사진 다시 연결하기" else "사진을 열 수 없어요.")
                if (entry.children.isNotEmpty()) {
                    Text(entry.children.joinToString("  ·  ") { it.nickname }, color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium)
                }
                if (entry.text.isNotBlank()) {
                    Text(entry.text, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(listOf(entry.author, entry.clockLabel()).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium)
                    Text(entry.visibility, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
