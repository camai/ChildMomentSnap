package com.jg.childmomentsnap.feature.home.album

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon

@Composable
internal fun ChildFilters(
    children: List<JournalChild>,
    selected: String?,
    onSelect: (String?) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text("전체") },
            colors = colors,
            shape = CircleShape,
            modifier = Modifier.heightIn(min = 48.dp)
        )
        // 기기 별명과 가족 별명이 같아도 서로 다른 아이 ID를 임의로 합치지 않는다.
        val counts = children.groupingBy { it.nickname.trim().lowercase() }.eachCount()
        children.forEachIndexed { index, child ->
            val dot = if (index % 2 == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
            val label = when {
                counts[child.nickname.trim().lowercase()] == 1 -> child.nickname
                child.familyId == null -> "${child.nickname} · 기기"
                else -> "${child.nickname} · 가족"
            }
            FilterChip(
                selected = selected == child.id,
                onClick = { onSelect(child.id) },
                label = { Text(label) },
                leadingIcon = { Box(Modifier.size(9.dp).background(dot, CircleShape)) },
                colors = colors,
                shape = CircleShape,
                modifier = Modifier.heightIn(min = 48.dp)
            )
        }
    }
}

@Composable
internal fun AlbumHighlights(
    first: JournalMoment,
    latest: JournalMoment?,
    onOpen: (String) -> Unit,
    photo: @Composable (JournalMoment, Modifier) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val firstLabel = if (latest == null) "이달의 기록" else "첫 기록"
        val latestLabel = if (first.date == latest?.date) "같은 날" else "최근 기록"
        if (latest == null || maxWidth < 280.dp || LocalDensity.current.fontScale >= 1.5f) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Highlight(first, firstLabel, onOpen, photo, Modifier.fillMaxWidth())
                if (latest != null) {
                    Highlight(latest, latestLabel, onOpen, photo, Modifier.fillMaxWidth())
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Highlight(first, firstLabel, onOpen, photo, Modifier.weight(1f))
                Highlight(latest, latestLabel, onOpen, photo, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Highlight(
    entry: JournalMoment,
    label: String,
    onOpen: (String) -> Unit,
    photo: @Composable (JournalMoment, Modifier) -> Unit,
    modifier: Modifier
) {
    Surface(
        onClick = { onOpen(entry.key) },
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val height = minOf(208.dp, maxWidth / 1.3f)
                Thumbnail(entry, photo, Modifier.fillMaxWidth().height(height).clip(MaterialTheme.shapes.large))
            }
            Column(Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp, bottom = 4.dp)) {
                Text(
                    "$label · ${entry.date.dayOfMonth}일",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    entry.title(),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun AlbumEntry(
    entry: JournalMoment,
    photo: @Composable (JournalMoment, Modifier) -> Unit,
    onOpen: () -> Unit,
    onHide: (() -> Unit)? = null
) {
    val children = entry.children.joinToString(", ") { it.nickname }
    val caption = listOf("${entry.date.dayOfMonth}일", entry.author, children)
        .filter { it.isNotBlank() }.joinToString(" · ")
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f)
                .clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Thumbnail(entry, photo, Modifier.size(56.dp).clip(MaterialTheme.shapes.medium))
            Column(Modifier.weight(1f)) {
                Text(
                    caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    entry.title(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
        if (onHide != null) {
            IconButton(onClick = onHide) {
                Icon(
                    Icons.Outlined.VisibilityOff,
                    contentDescription = "$caption, ${entry.title().take(32)} 내 돌아보기에서 빼기",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun JournalMoment.title(): String =
    text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "사진 일기"

@Composable
private fun Thumbnail(
    entry: JournalMoment,
    photo: @Composable (JournalMoment, Modifier) -> Unit,
    modifier: Modifier
) {
    if (entry.photo.isNotBlank()) {
        photo(entry, modifier)
    } else {
        Box(
            modifier.background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center
        ) {
            MomentsIcon(MomentsArt.DIARY, Modifier.size(36.dp))
        }
    }
}
