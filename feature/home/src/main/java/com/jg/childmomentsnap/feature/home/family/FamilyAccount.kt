package com.jg.childmomentsnap.feature.home.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon

@Composable
internal fun AccountLogin(busy: Boolean, onAction: (FamilyAction) -> Unit) {
    var registering by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember(registering) { mutableStateOf("") }
    FamilyCard {
        MomentsIcon(MomentsArt.FAMILY)
        SectionTitle(if (registering) "성인 계정 만들기" else "가족과 함께 쓰려면 로그인하세요")
        Hint("가족 초대를 받았거나 AI 초안을 쓰려면 계정이 필요해요. 로그인해도 기기 일기와 사진은 올라가지 않아요.")
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("이메일") },
            modifier = Modifier.fillMaxWidth().testTag("family_email"),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true,
            enabled = !busy
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("비밀번호") },
            modifier = Modifier.fillMaxWidth().testTag("family_password"),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
            enabled = !busy
        )
        if (registering) {
            Hint("확인 메일을 받으면 메일의 링크를 연 뒤 로그인해 주세요.")
            PrivacyNotice()
        }
        Button(
            onClick = {
                val login = FamilyAction.Login(email.trim(), password, registering)
                password = ""
                onAction(login)
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && email.isNotBlank() && password.isNotEmpty()
        ) { Text(if (registering) "가입하기" else "로그인") }
        TextButton(enabled = !busy, onClick = { registering = !registering }) {
            Text(if (registering) "기존 계정으로 로그인" else "새 계정 만들기")
        }
    }
}

private fun String.validName(): Boolean =
    isNotBlank() && length <= 40 && none { it.isISOControl() }

private val phone = Regex("""(?:\+?82[- ]?|0)(?:1\d|2|[3-6]\d|70)[- ]?\d{3,4}[- ]?\d{4}""")

internal fun String.displayName(): String? =
    trim().takeIf { it.validName() && '@' !in it && !phone.containsMatchIn(it) }

@Composable
internal fun RegisterProfile(busy: Boolean, onAction: (FamilyAction) -> Unit) {
    var name by remember { mutableStateOf("") }
    var adult by remember { mutableStateOf(false) }
    var terms by remember { mutableStateOf(false) }
    FamilyCard {
        SectionTitle("가족에게 보일 이름")
        Hint("초대를 수락하면 관리자에게, 승인되면 가족에게 표시 이름과 역할이 보여요. 연락처를 빼고 40자 이내로 적어 주세요.")
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth().testTag("family_name"),
            label = { Text("표시 이름") },
            isError = name.isNotEmpty() && name.displayName() == null,
            singleLine = true,
            enabled = !busy
        )
        CheckLine("이 계정을 사용하는 본인은 성인입니다.", adult, !busy) { adult = it }
        PrivacyNotice()
        SectionTitle("가족 글 공유 약관")
        Hint("공유할 권한이 있는 글과 사진만 올려 주세요. 타인의 사생활을 침해하거나 다른 사람을 괴롭히는 글은 금지해요. 가족은 글이나 사용자를 신고하고 차단할 수 있어요.")
        CheckLine("가족 글 공유 약관에 동의합니다.", terms, !busy) { terms = it }
        Button(
            onClick = { onAction(FamilyAction.Register(name.trim(), adult, terms)) },
            enabled = !busy && name.displayName() != null && adult && terms,
            modifier = Modifier.fillMaxWidth()
        ) { Text("표시 이름 등록") }
    }
}

@Composable
private fun CheckLine(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label)
    }
}

@Composable
internal fun JoinOrCreate(
    state: FamilyState,
    local: List<JournalChild>,
    busy: Boolean,
    onAction: (FamilyAction) -> Unit
) {
    if (state.joinStatus == "accepted") {
        FamilyCard {
            SectionTitle("관리자 승인 대기 중")
            Hint("초대를 수락했어요. 관리자가 이름과 역할을 확인한 뒤 가족 일기가 열려요.")
            inviteReference(state.joinReference)?.let {
                Text("초대 확인 표시 $it", style = MaterialTheme.typography.titleMedium)
                Hint("초대한 가족에게 이 표시를 알려 주세요. 같은 이름의 다른 초대와 구분할 수 있어요.")
            }
            Button(onClick = { onAction(FamilyAction.Refresh) }, enabled = !busy) { Text("승인 상태 확인") }
        }
        return
    }

    var code by remember { mutableStateOf("") }
    val valid = code.matches(Regex("[a-fA-F0-9]{32}"))
    FamilyCard {
        SectionTitle("초대받은 가족과 연결하기")
        when (state.joinStatus) {
            "expired" -> Hint("초대가 만료됐어요. 관리자에게 새 코드를 요청해 주세요.")
            "cancelled" -> Hint("관리자가 초대를 취소했어요. 새 초대가 필요해요.")
            "used" -> Hint("이미 사용한 코드예요. 새 코드를 요청해 주세요.")
            "revoked" -> Hint("가족 접근 권한이 회수됐어요. 다시 함께하려면 관리자에게 새 초대를 요청해 주세요.")
        }
        Hint("수락하면 관리자에게 내 표시 이름이 보여요. 승인 전에는 가족 기록을 볼 수 없어요.")
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.trim() },
            label = { Text("초대 코드 32자리") },
            modifier = Modifier.fillMaxWidth().testTag("family_invite_input"),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
            enabled = !busy
        )
        Button(
            onClick = {
                val accept = FamilyAction.Accept(code)
                code = ""
                onAction(accept)
            },
            enabled = !busy && valid,
            modifier = Modifier.fillMaxWidth()
        ) { Text("초대 수락") }
    }
    FamilyCard {
        SectionTitle("새 가족 만들기")
        Hint("선택한 별명만 가족 서버에 보내요. 기기에 쓴 일기와 사진은 내가 직접 공유할 때까지 나만 봐요.")
        if (local.isEmpty()) {
            Hint("아래에서 이 기기에 아이 별명을 먼저 추가해 주세요.")
        } else {
            var selected by remember(local) { mutableStateOf(emptySet<String>()) }
            local.forEach { child ->
                CheckLine(child.nickname, child.id in selected, !busy) {
                    selected = if (it) selected + child.id else selected - child.id
                }
            }
            val names = local.filter { it.id in selected }.map { it.nickname }
            val duplicate = names.distinctBy { it.trim().lowercase() }.size != names.size
            if (duplicate) Hint("겹치는 별명은 하나만 고른 뒤 가족 화면에서 다른 별명을 추가해 주세요.")
            Button(
                onClick = { onAction(FamilyAction.Create(names)) },
                enabled = !busy && names.isNotEmpty() && !duplicate,
                modifier = Modifier.fillMaxWidth()
            ) { Text("선택한 별명으로 가족 만들기") }
        }
    }
}

@Composable
internal fun LocalChildren(children: List<JournalChild>, busy: Boolean, onAdd: (String) -> Unit) {
    FamilyCard {
        SectionTitle("이 기기의 아이")
        if (children.isNotEmpty()) Text(children.joinToString(" · ") { it.nickname })
        Hint("가족에게 공유하지 않은 일기는 이 기기에만 남아요.")
        AddChild(children, busy, "기기에 아이 추가", onAdd)
    }
}

@Composable
internal fun AddChild(
    children: List<JournalChild>,
    busy: Boolean,
    label: String,
    onAdd: (String) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    var nickname by remember(editing) { mutableStateOf("") }
    if (editing) {
        val trimmed = nickname.trim()
        val duplicate = children.any { it.nickname.equals(trimmed, ignoreCase = true) }
        OutlinedTextField(
            value = nickname,
            onValueChange = { nickname = it },
            modifier = Modifier.fillMaxWidth().testTag("family_child_name"),
            label = { Text("아이 별명") },
            singleLine = true,
            isError = duplicate || nickname.length > 40,
            enabled = !busy
        )
        if (duplicate) Hint("이미 있는 별명이에요. 다른 별명을 적어 주세요.")
        if (nickname.length > 40) Hint("별명을 40자 이내로 적어 주세요.")
        Button(
            onClick = {
                editing = false
                onAdd(trimmed)
            },
            enabled = !busy && trimmed.validName() && !duplicate
        ) { Text(label) }
        TextButton(onClick = { editing = false }) { Text("취소") }
    } else {
        TextButton(onClick = { editing = true }, enabled = !busy) { Text(label) }
    }
}
