package com.jg.childmomentsnap.feature.home.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyMember
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon

internal fun roleName(role: String) = when (role) {
    "admin" -> "관리자"
    "guardian" -> "보호자"
    "viewer" -> "읽기 전용"
    else -> "역할 확인 필요"
}

@Composable
internal fun ConnectedFamily(state: FamilyState, busy: Boolean, onAction: (FamilyAction) -> Unit) {
    FamilyCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MomentsIcon(MomentsArt.FAMILY, Modifier.size(44.dp))
            Text(
                "함께 보는 일기 ${state.diaryCount}개 · 가족 ${state.members.size}명",
                style = MaterialTheme.typography.titleLarge
            )
        }
        if (state.canWrite) {
            Hint("새 일기는 ‘나만 보기’로 시작해요. 함께 볼 글은 저장 전에 ‘가족’을 직접 선택해 주세요. 기존 기기 일기는 자동으로 공유하지 않아요.")
        } else {
            Hint("읽기 전용으로 초대받았어요. 가족 일기와 월간 앨범을 볼 수 있어요.")
        }
    }
    if (state.pendingTransferTo == state.userId && state.role == "guardian") {
        FamilyCard {
            SectionTitle("관리자 역할 제안이 왔어요")
            ConfirmAction(
                "관리자 역할 수락",
                "수락하면 내가 가족과 초대를 관리하고, 현재 관리자는 보호자가 돼요. 아직 승인하지 않은 초대는 취소돼요.",
                !busy,
                confirm = "관리 맡기"
            ) { onAction(FamilyAction.AcceptTransfer) }
        }
    }
    FamilyCard {
        SectionTitle("아이")
        state.children.forEach { Text(it.nickname) }
        Hint("아이를 골라도 가족 일기는 승인받은 가족 모두에게 보여요.")
        if (state.admin) {
            AddChild(state.children, busy, "가족에 아이 추가") { onAction(FamilyAction.AddChild(it)) }
        }
    }
    if (state.admin) FamilyInvites(state, busy, onAction)

    FamilyCard {
        SectionTitle("가족 구성원")
        Hint("관리자와 보호자는 자기 글만 수정하거나 삭제할 수 있어요.")
        state.members.forEach { member ->
            key(member.id, member.role, member.blocked) {
                HorizontalDivider()
                MemberActions(state, member, busy, onAction)
            }
        }
    }
}

@Composable
private fun MemberActions(
    state: FamilyState,
    member: FamilyMember,
    busy: Boolean,
    onAction: (FamilyAction) -> Unit
) {
    val me = member.id == state.userId
    val name = member.name.displayName() ?: "가족 구성원"
    var expanded by remember { mutableStateOf(false) }
    var report by remember(expanded) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (me) "$name · 나" else name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium
        )
        Text(roleName(member.role), style = MaterialTheme.typography.labelMedium)
        if (!me) {
            IconButton(onClick = { expanded = !expanded }, enabled = !busy) {
                Icon(Icons.Default.MoreVert, "$name 구성원 설정")
            }
        }
    }
    if (me) return
    if (member.blocked) Hint("차단한 구성원이에요.")
    if (state.admin && state.pendingTransferTo == member.id) Hint("관리자 역할 수락을 기다리고 있어요.")
    if (!expanded) return

    if (state.admin && member.role in setOf("guardian", "viewer")) {
        val next = if (member.role == "viewer") "guardian" else "viewer"
        val rule = if (next == "guardian") {
            "가족 일기를 쓰고 자기 글을 수정하거나 삭제할 수 있어요."
        } else {
            "기존 가족 일기는 남고, 새 글을 쓰거나 수정·삭제할 수 없어요."
        }
        val label = if (next == "guardian") "보호자로 변경" else "읽기 전용으로 변경"
        ConfirmAction(label, "$name 님의 역할을 바꿔요. $rule", !busy, "역할 변경") {
            onAction(FamilyAction.Member(member.id, next))
        }
        if (member.role == "guardian") {
            if (state.pendingTransferTo == member.id) {
                ConfirmAction(
                    "관리자 제안 취소", "$name 님에게 보낸 제안을 취소해요. 내가 계속 관리자로 남아요.", !busy,
                    confirm = "제안 거두기"
                ) { onAction(FamilyAction.Transfer(null)) }
            } else if (state.pendingTransferTo == null) {
                ConfirmAction(
                    "관리자 역할 넘기기",
                    "$name 님이 수락하면 나는 보호자가 돼요. 아직 승인하지 않은 초대는 취소돼요.",
                    !busy,
                    confirm = "역할 제안"
                ) { onAction(FamilyAction.Transfer(member.id)) }
            }
        }
        ConfirmAction(
            "접근 권한 회수",
            "$name 님은 가족 공간에 접근할 수 없고, 이 사람이 공유한 글과 사진이 가족 공간에서 사라져요. 다른 사람의 글은 남아요. 따로 저장한 사본은 회수할 수 없어요.",
            !busy,
            confirm = "권한 회수",
            destructive = true
        ) { onAction(FamilyAction.Member(member.id, "remove")) }
    }
    val block = !member.blocked
    ConfirmAction(
        if (block) "사용자 차단" else "차단 해제",
        if (block) "$name 님과 서로의 가족 일기를 볼 수 없게 돼요. 다른 구성원의 화면은 그대로예요."
        else "$name 님이 나를 차단하지 않았다면 서로의 가족 일기를 다시 볼 수 있어요.",
        !busy,
        confirm = if (block) "차단하기" else "해제하기"
    ) { onAction(FamilyAction.Block(member.id, block)) }
    TextButton(onClick = { report = !report }, enabled = !busy) {
        Text(if (report) "신고 취소" else "사용자 신고")
    }
    if (report) {
        var reason by remember { mutableStateOf("") }
        OutlinedTextField(
            value = reason,
            onValueChange = { reason = it },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag("family_report"),
            label = { Text("신고 사유") },
            isError = reason.length > 500,
            supportingText = { Text("사진이나 연락처 없이 500자 이내로 적어 주세요.") },
            maxLines = 6
        )
        Button(
            onClick = {
                onAction(FamilyAction.Report(member.id, null, reason.trim()))
                report = false
            },
            enabled = !busy && reason.isNotBlank() && reason.length <= 500
        ) { Text("신고 보내기") }
    }
}
