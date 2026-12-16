package com.jg.childmomentsnap.core.ui.component.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.ui.R

/** 왼쪽 탐색 영역을 빼기 전의 창 너비를 사용한다. */
@Composable
fun isMomentsWide(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { window.width.toDp() >= 840.dp }
}

@Composable
fun MomentsPanes(
    showDetail: Boolean,
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val wide = isMomentsWide()
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.widthIn(max = 1320.dp).fillMaxSize()) {
            val pane = Modifier.weight(1f).fillMaxHeight().clipToBounds().semantics { isTraversalGroup = true }
            if (wide || !showDetail) {
                Box(pane) { list() }
            }
            if (wide) VerticalDivider()
            if (wide || showDetail) {
                Box(pane, contentAlignment = Alignment.Center) {
                    if (showDetail) {
                        detail()
                    } else {
                        Text(
                            text = stringResource(R.string.core_ui_select_diary),
                            modifier = Modifier.padding(24.dp),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
