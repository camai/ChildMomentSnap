package com.jg.childmomentsnap.core.ui.component.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.R

enum class MomentsTab(
    @param:StringRes @get:StringRes internal val label: Int,
    internal val art: MomentsArt
) {
    DIARY(R.string.core_ui_tab_diary, MomentsArt.DIARY),
    MONTH(R.string.core_ui_tab_month, MomentsArt.MONTH),
    FAMILY(R.string.core_ui_tab_family, MomentsArt.FAMILY)
}

/** 상위 Scaffold에서 시스템 여백을 처리한다. 하위 화면은 selected를 null로 전달한다. */
@Composable
fun MomentsShell(
    selected: MomentsTab?,
    canWrite: Boolean,
    onSelect: (MomentsTab) -> Unit,
    onWrite: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val rail = maxWidth >= 600.dp
        val expanded = maxWidth >= 1200.dp
        val showWrite = canWrite && selected == MomentsTab.DIARY
        Row(Modifier.fillMaxSize()) {
            if (rail && selected != null) {
                MomentsRail(
                    selected = selected,
                    expanded = expanded,
                    onSelect = onSelect,
                    onWrite = if (showWrite) onWrite else null
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    content()
                    if (!rail && showWrite) {
                        WriteButton(
                            onClick = onWrite,
                            expanded = true,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                        )
                    }
                }
                if (!rail && selected != null) {
                    MomentsBottomBar(selected, onSelect)
                }
            }
        }
    }
}

@Composable
private fun MomentsBottomBar(selected: MomentsTab, onSelect: (MomentsTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup().padding(vertical = 6.dp),
            verticalAlignment = Alignment.Top
        ) {
            MomentsTab.entries.forEach { tab ->
                TabItem(tab, selected, onSelect, expanded = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MomentsRail(
    selected: MomentsTab,
    expanded: Boolean,
    onSelect: (MomentsTab) -> Unit,
    onWrite: (() -> Unit)?
) {
    // '돌아보기'와 '기록하기'가 큰 글자에서도 한 줄에 들어가도록 네 글자 폭을 확보한다.
    val style = if (expanded) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium
    val labelWidth = with(LocalDensity.current) { style.fontSize.toDp() * 4 }
    val width = if (expanded) 112.dp + labelWidth else maxOf(94.dp, 16.dp + labelWidth)
    Surface(
        modifier = Modifier.fillMaxHeight().width(width),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (onWrite != null) {
                WriteButton(onWrite, expanded)
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MomentsTab.entries.forEach { tab ->
                    TabItem(tab, selected, onSelect, expanded, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun TabItem(
    tab: MomentsTab,
    selected: MomentsTab,
    onSelect: (MomentsTab) -> Unit,
    expanded: Boolean,
    modifier: Modifier
) {
    val active = tab == selected
    val colors = MaterialTheme.colorScheme
    val indicator = if (active) colors.primaryContainer else Color.Transparent
    val target = modifier
        .heightIn(min = 60.dp)
        .clip(MaterialTheme.shapes.large)
        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(tab) })
    val label = @Composable {
        Text(
            text = stringResource(tab.label),
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = when {
                active && expanded -> colors.onPrimaryContainer
                active -> colors.onSecondaryContainer
                else -> colors.onSurfaceVariant
            }
        )
    }
    val iconSize = when {
        active && tab == MomentsTab.FAMILY -> 32.dp
        active || tab == MomentsTab.FAMILY -> 31.dp
        else -> 28.dp
    }
    if (expanded) {
        Row(
            modifier = target.background(indicator).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MomentsIcon(tab.art, Modifier.size(iconSize))
            label()
        }
    } else {
        Column(
            modifier = target,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier.size(64.dp, 38.dp).background(indicator, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                MomentsIcon(tab.art, Modifier.size(iconSize))
            }
            label()
        }
    }
}

@Composable
private fun WriteButton(onClick: () -> Unit, expanded: Boolean, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.core_ui_write)
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        expanded = expanded,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(19.dp),
        text = { Text(label, style = MaterialTheme.typography.labelLarge) },
        icon = {
            MomentsIcon(
                art = MomentsArt.WRITE,
                modifier = Modifier.size(30.dp),
                // Material 3의 확장 FAB는 펼친 문구도 접근성 트리에서 제외한다.
                contentDescription = label
            )
        }
    )
}
