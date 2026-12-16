package com.jg.childmomentsnap.feature.home.family

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyInvite
import com.jg.childmomentsnap.core.model.FamilyState
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// This identifier belongs to the invitation. Never show part of the secret acceptance code.
private val inviteReferencePattern = Regex("[0-9a-fA-F]{8}")

internal fun inviteReference(value: String?): String? =
    value?.takeIf(inviteReferencePattern::matches)?.uppercase(Locale.ROOT)
        ?.chunked(4)?.joinToString("-")

@Composable
internal fun FamilyInvites(state: FamilyState, busy: Boolean, onAction: (FamilyAction) -> Unit) {
    val names = state.children.joinToString(" · ") { it.nickname }
    val scope = "${names}의 기존 가족 일기 ${state.diaryCount}개와 앞으로 공유할 일기가 보여요. ‘나만 보기’로 저장한 글은 보이지 않아요."
    var expanded by remember { mutableStateOf(false) }
    if (!expanded) {
        Button(onClick = { expanded = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("가족 초대하기")
        }
    } else {
        var role by remember { mutableStateOf("viewer") }
        FamilyCard {
            SectionTitle("어떻게 함께할까요?")
            Column(Modifier.selectableGroup()) {
                listOf("viewer", "guardian").forEach { value ->
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(role == value, enabled = !busy, role = Role.RadioButton) { role = value },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = role == value, onClick = null, enabled = !busy)
                        Text(roleName(value))
                    }
                }
            }
            Hint(
                if (role == "viewer") "가족 일기와 월간 앨범을 볼 수 있어요."
                else "함께 쓰고 자기 글만 수정하거나 삭제할 수 있어요."
            )
            Text(scope)
            Hint("한 사람만 쓸 수 있는 24시간 초대예요. 초대를 수락한 사람을 관리자가 승인해야 앨범이 열려요.")
            ConfirmAction(
                "초대 내용 확인",
                "선택한 역할은 ${roleName(role)}입니다. $scope",
                enabled = !busy && state.children.isNotEmpty(),
                confirm = "초대 코드 만들기"
            ) {
                expanded = false
                onAction(FamilyAction.Invite(role))
            }
            TextButton(onClick = { expanded = false }) { Text("그만두기") }
        }
    }
    if (!busy) {
        state.inviteCode?.let { code -> InviteCodeDialog(code) { onAction(FamilyAction.ClearCode) } }
    }
    if (state.invites.isNotEmpty()) {
        FamilyCard {
            SectionTitle("초대 관리")
            state.invites.forEach { invite ->
                key(invite.id, invite.status) {
                    HorizontalDivider()
                    InviteRow(invite, scope, busy, onAction)
                }
            }
        }
    }
}

@Composable
private fun InviteRow(
    invite: FamilyInvite,
    scope: String,
    busy: Boolean,
    onAction: (FamilyAction) -> Unit
) {
    val expiry = runCatching { OffsetDateTime.parse(invite.expiresAt) }.getOrNull()
    val elapsed = expiry != null && !expiry.isAfter(OffsetDateTime.now())
    val status = if (elapsed && invite.status in setOf("issued", "accepted")) "expired" else invite.status
    val role = roleName(invite.role)
    val name = if (status == "accepted") invite.name?.displayName() else null
    val applicant = name?.let { "$it · " }.orEmpty()
    Text(
        when (status) {
            "issued" -> "수락 대기 중 · $role"
            "accepted" -> "관리자 승인 대기 · $applicant$role"
            "expired" -> "만료된 초대 · $role"
            "cancelled" -> "취소된 초대 · $role"
            "used" -> "이미 사용한 초대 · $role"
            else -> "초대 상태 확인 필요"
        },
        style = MaterialTheme.typography.titleMedium
    )
    if (status !in setOf("issued", "accepted")) return
    expiry?.let {
        val date = it.atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("M월 d일 HH:mm", Locale.KOREA))
        Hint("$date 만료")
    }
    if (status == "accepted") {
        if (name != null && invite.role in setOf("viewer", "guardian")) {
            val reference = inviteReference(invite.id.substringBefore('-'))
            val verify = if (reference != null) {
                Hint("초대 확인 표시 $reference")
                "초대받은 가족의 화면에도 $reference 표시가 있는지 확인해 주세요. " +
                    "표시가 없다면 초대받은 분이 직접 수락했는지 물어보세요. 누구인지 확실하지 않으면 승인을 미뤄 주세요."
            } else {
                "이름은 본인이 정한 별명이에요. 초대받은 가족이 직접 수락했는지 확인해 주세요."
            }
            ConfirmAction(
                "가입 승인",
                "$name 님을 $role 역할로 승인해요. $verify\n$scope",
                enabled = !busy,
                confirm = "승인하기"
            ) { onAction(FamilyAction.Approve(invite.id)) }
        } else {
            Hint("이름과 역할을 확인한 뒤 승인해 주세요.")
        }
    }
    ConfirmAction("초대 취소", "$applicant$role 초대 코드는 더 이상 쓸 수 없어요.", !busy, "초대 취소하기") {
        onAction(FamilyAction.Cancel(invite.id))
    }
}

@Composable
private fun InviteCodeDialog(code: String, clear: () -> Unit) {
    val context = LocalContext.current
    var copied by remember(code) { mutableStateOf(false) }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = clear,
        title = { Text("한 사람에게만 전달하세요") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(code, fontFamily = FontFamily.Monospace)
                Hint("이 창을 닫으면 코드를 다시 볼 수 없어요. 24시간 안에 한 번만 쓸 수 있어요.")
            }
        },
        dismissButton = { TextButton(onClick = clear) { Text("닫기") } },
        confirmButton = {
            TextButton(onClick = {
                val clip = ClipData.newPlainText("가족 초대", code)
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                context.getSystemService(ClipboardManager::class.java)?.let {
                    it.setPrimaryClip(clip)
                    copied = true
                }
            }) { Text(if (copied) "코드를 복사했어요" else "코드 복사") }
        }
    )
}
