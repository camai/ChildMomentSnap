package com.jg.childmomentsnap.feature.home.family

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.model.DraftStatus
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild

@Composable
fun FamilyScreen(
    state: FamilyState,
    localChildren: List<JournalChild>,
    draft: DraftStatus,
    busy: Boolean,
    onAction: (FamilyAction) -> Unit,
    onAddLocalChild: (String) -> Unit,
    onRevoke: () -> Unit,
    modifier: Modifier = Modifier
) {
    var settings by remember(state.userId) { mutableStateOf(false) }
    val loggedIn = state.configured && state.userId != null
    val local = localChildren.filter { it.familyId == null }
    BackHandler(enabled = settings) { settings = false }

    Box(modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (settings) {
                    IconButton(onClick = { settings = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "가족으로 돌아가기")
                    }
                }
                Text(
                    if (settings) "내 설정" else "우리 가족",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() }
                )
                if (loggedIn) {
                    IconButton(onClick = { onAction(FamilyAction.Refresh) }, enabled = !busy) {
                        Icon(Icons.Outlined.Refresh, "가족 정보 새로고침")
                    }
                }
                if (!settings) {
                    IconButton(onClick = { settings = true }) {
                        Icon(Icons.Outlined.Settings, "내 설정")
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            key(settings, state.userId, state.familyId, state.role, state.name, state.joinStatus) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (state.pendingDeletion) {
                        FamilyCard {
                            SectionTitle("이 기기의 삭제 요청 확인 중")
                            Hint("접수를 확인한 뒤 해당 계정의 기기 기록을 지워요. 요청 후 30일 동안 다시 확인할 수 있어요.")
                            TextButton(onClick = { onAction(FamilyAction.Refresh) }, enabled = !busy) {
                                Text("삭제 접수 다시 확인")
                            }
                        }
                    }
                    if (settings) {
                        FamilySettings(state, draft, busy, onAction, onRevoke)
                    } else {
                        when {
                            !state.configured -> FamilyCard {
                                SectionTitle("이 기기에서 시작하세요")
                                Hint("가족 공유와 AI 초안은 준비 중이에요. 직접 쓴 일기와 사진은 이 기기에서 볼 수 있어요.")
                            }
                            !loggedIn -> AccountLogin(busy, onAction)
                            !state.online -> FamilyCard {
                                SectionTitle("가족 정보를 확인할 수 없어요")
                                Hint("인터넷 연결을 확인한 뒤 새로고침해 주세요. 기기에 보관한 일기는 계속 볼 수 있어요.")
                            }
                            state.name.isNullOrBlank() -> RegisterProfile(busy, onAction)
                            state.familyId == null -> JoinOrCreate(state, local, busy, onAction)
                            state.hasAccess -> key(state.scopeVersion) {
                                ConnectedFamily(state, busy, onAction)
                            }
                            else -> Hint("가족 권한을 확인할 수 없어요. 새로고침해 주세요.")
                        }
                        if (state.familyId == null && state.canWrite) {
                            LocalChildren(local, busy, onAddLocalChild)
                        }
                    }
                }
            }
        }
    }
}

// 서버가 확인해 준 현재 멤버십이 없으면 이전 화면의 가족 정보도 사용하지 않는다.
internal val FamilyState.hasAccess: Boolean
    get() = configured && online && !userId.isNullOrBlank() && !name.isNullOrBlank() &&
        !familyId.isNullOrBlank() && role in setOf("admin", "guardian", "viewer") && joinStatus == null

@Composable
internal fun FamilyCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
}

@Composable
internal fun Hint(message: String) {
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ConfirmAction(
    label: String,
    message: String,
    enabled: Boolean,
    confirm: String = label,
    destructive: Boolean = false,
    onConfirm: () -> Unit
) {
    var open by remember(label, message) { mutableStateOf(false) }
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    TextButton(
        onClick = { open = true },
        modifier = Modifier.heightIn(min = 48.dp),
        enabled = enabled
    ) {
        Text(label, color = if (enabled) color else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text("취소") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        open = false
                        onConfirm()
                    },
                    enabled = enabled
                ) {
                    Text(confirm, color = color)
                }
            }
        )
    }
}
