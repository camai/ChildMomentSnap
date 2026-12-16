package com.jg.childmomentsnap.feature.home.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.SyncState
import java.time.LocalDate

private enum class Confirmation { REMOVE, SEND, REPORT, REPLACE, DISCARD, WITHDRAW }

@Composable
internal fun DetailScreen(entry: JournalMoment, vm: JournalViewModel) {
    val journal = vm.journal
    val family = journal.family
    var broken by remember(entry.photo) { mutableStateOf(false) }
    var confirm by remember(entry.key, family.scopeVersion, entry.revision) { mutableStateOf<Confirmation?>(null) }
    val conflict = entry.key in journal.conflicts
    val latest = journal.conflicts[entry.key]
    val pending = entry.sync !in setOf(SyncState.PRIVATE, SyncState.SHARED)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxSize()) {
            BackTitle(entry.date.label()) { vm.detail = null }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (entry.photo.isNotBlank()) {
                    DiaryImage(entry.photo, vm::photo, Modifier.fillMaxWidth().aspectRatio(1f)
                        .clip(MaterialTheme.shapes.large), fit = true, onBroken = { broken = it })
                    if (broken) {
                        Text("사진을 열 수 없어요. 글은 그대로 남아 있어요.")
                        if (entry.canEdit) OutlinedButton(onClick = { vm.start(entry = entry) }) {
                            Text("사진 다시 연결하기")
                        }
                    }
                }
                Text(listOf(entry.author, entry.clockLabel(), entry.visibility)
                    .filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.primary)
                if (entry.children.isNotEmpty()) {
                    Text(entry.children.joinToString(" · ") { it.nickname }, style = MaterialTheme.typography.titleMedium)
                }
                if (entry.text.isNotBlank()) Text(entry.text, style = MaterialTheme.typography.bodyLarge)
                if (conflict) {
                    HorizontalDivider()
                    Text("다른 기기에서 바뀌었어요", style = MaterialTheme.typography.titleMedium)
                    if (latest == null) {
                        Text("가족 일기에서 삭제됐어요. 기기 수정본은 나만 볼 수 있게 남길 수 있어요.")
                    } else {
                        Text("가족에게 보이는 글")
                        if (latest.photo.isNotEmpty()) {
                            DiaryImage(latest.photo, vm::photo, Modifier.fillMaxWidth().height(152.dp))
                        }
                        Text(latest.text)
                    }
                    OutlinedButton(onClick = { confirm = Confirmation.DISCARD }, enabled = !vm.busy) {
                        Text(if (latest == null) "기기 수정본 지우기" else "가족에게 보이는 글 유지")
                    }
                    Button(onClick = { confirm = Confirmation.REPLACE }, enabled = !vm.busy) {
                        Text(if (latest == null) "기기에만 남기기" else "기기 변경 적용")
                    }
                } else if (pending && !family.canWrite) {
                    Text("지금은 읽기 전용이라 변경을 보낼 수 없어요. 가족 관리자에게 보호자 권한을 요청해 주세요.")
                } else if (pending) {
                    val action = when (entry.sync) {
                        SyncState.WITHDRAW_PENDING -> "공유 취소 재시도"
                        SyncState.DELETE_PENDING -> "가족 글 삭제 재시도"
                        SyncState.PRIVATE_PENDING -> "나만 보기로 전환 재시도"
                        else -> "공개 대상 확인 후 보내기"
                    }
                    FilledTonalButton(onClick = {
                        if (family.online) confirm = Confirmation.SEND else vm.family(FamilyAction.Refresh)
                    }, enabled = !vm.busy) { Text(if (family.online) action else "연결 상태 다시 확인") }
                }
                if (family.canWrite && entry.sync == SyncState.SHARE_UNCERTAIN && family.familyId == entry.familyId) {
                    OutlinedButton(onClick = { confirm = Confirmation.WITHDRAW }, enabled = !vm.busy) {
                        Text("공유 취소하고 기기에만 남기기")
                    }
                }
                if (entry.canEdit && !conflict) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Button(onClick = { vm.start(entry = entry) }, enabled = !vm.busy) { Text("수정하기") }
                        TextButton(onClick = { confirm = Confirmation.REMOVE }, enabled = !vm.busy) {
                            Icon(Icons.Outlined.Delete, null)
                            Text("삭제하기")
                        }
                    }
                }
                if (entry.date != LocalDate.MIN && entry.sync != SyncState.DELETE_PENDING) {
                    TextButton(onClick = { vm.hidden(entry.key, !entry.hidden) }, enabled = !vm.busy) {
                        Text(if (entry.hidden) "내 돌아보기에 다시 표시" else "내 돌아보기에서 숨기기")
                    }
                }
                if (entry.authorId != null && entry.authorId != family.userId) {
                    TextButton(onClick = { confirm = Confirmation.REPORT }, enabled = !vm.busy) {
                        Icon(Icons.Outlined.Flag, null)
                        Text("이 일기 신고")
                    }
                }
            }
        }
    }
    val dismiss = { confirm = null }
    when (confirm) {
        Confirmation.REMOVE -> ConfirmDialog("일기를 삭제할까요?",
            if (entry.remoteRevision == null) "이 기기에서 삭제하면 되돌릴 수 없어요."
            else "가족 일기에서도 삭제해요. 서버에 반영되기 전까지는 이전 글이 보여요.",
            "삭제", dismiss) { dismiss(); vm.delete(entry, family) }
        Confirmation.WITHDRAW -> ConfirmDialog(
            "공유 요청을 취소할까요?", "서버가 취소를 확인하기 전까지 가족이 볼 수 있어요. 기기에는 일기를 남겨요.",
            "공유 취소", dismiss
        ) { dismiss(); vm.withdraw(entry, family) }
        Confirmation.SEND -> ConfirmDialog(
            "변경을 반영할까요?", pendingText(entry, family.audienceText()), "반영", dismiss
        ) { dismiss(); vm.publish(entry, family) }
        Confirmation.REPORT -> ConfirmDialog("이 일기를 신고할까요?",
            "신고한 글의 번호와 작성자 번호를 운영자에게 보내요.", "신고", dismiss) {
            dismiss()
            vm.family(FamilyAction.Report(requireNotNull(entry.authorId), entry.stableId, "부적절한 가족 일기"))
        }
        Confirmation.REPLACE -> ConfirmDialog("기기 변경을 적용할까요?",
            if (latest == null) "이 기기에 비공개로 남겨요. 가족에게는 다시 올리지 않아요."
            else pendingText(entry, family.audienceText()), "적용", dismiss
        ) { dismiss(); vm.resolve(entry, latest, true) }
        Confirmation.DISCARD -> ConfirmDialog("기기 변경을 버릴까요?",
            "이 기기에서 보낸 적 없는 변경은 되돌릴 수 없어요.", "버리기", dismiss
        ) { dismiss(); vm.resolve(entry, latest, false) }
        null -> Unit
    }
}

private fun pendingText(entry: JournalMoment, audience: String) = when (entry.sync) {
    SyncState.PRIVATE_PENDING, SyncState.WITHDRAW_PENDING -> "기기에만 남기고 가족 일기에서 사진과 글을 내려요."
    SyncState.DELETE_PENDING -> "가족과 이 기기에서 글과 사진을 삭제해요. 되돌릴 수 없어요."
    else -> audience
}
