package com.jg.childmomentsnap.feature.home.journal

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.model.DeviceDiaryChoice
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon
import com.jg.childmomentsnap.feature.home.voice.VoiceMemo
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable
internal fun EditorScreen(vm: JournalViewModel, editor: JournalEditor) {
    val journal = vm.journal
    val state = journal.family
    val children = if (editor.shared) state.children else journal.localChildren
    val locked = vm.busy || vm.generating
    var listening by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    val choice = editor.deviceChoice(state.userId, journal.localChildren)
    var confirm by remember(editor.saveId, choice, state.userId, state.familyId, state.scopeVersion) {
        mutableStateOf<FamilyState?>(null)
    }
    var close by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    val dismiss = {
        if (!vm.busy) {
            if (vm.generating) vm.cancelGeneration()
            if (editor.body.isNotBlank() || editor.photo.isNotBlank()) close = true else vm.closeEditor()
        }
    }
    BackHandler { dismiss() }
    val accept = editor.canWriteWith(state)
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            BackTitle(
                when {
                    editor.generated != null -> "AI 초안 확인"
                    editor.original != null -> "일기 수정"
                    editor.direct -> "직접 쓰기"
                    else -> "한 장으로 기록하기"
                }, dismiss
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TextButton(onClick = { pickDate = true }, enabled = !locked) {
                    Icon(Icons.Outlined.CalendarToday, null)
                    Spacer(Modifier.width(8.dp))
                    Text("${editor.date.year}년 ${editor.date.label()}")
                }
                PhotoOptions(editor, vm, !locked && !listening)
                if (editor.generated == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !editor.direct, enabled = !locked && !listening,
                            onClick = { vm.edit(editor.copy(direct = false)) },
                            label = { Text("AI 초안") }, leadingIcon = { MomentsIcon(MomentsArt.MAGIC) },
                            modifier = Modifier.heightIn(min = 48.dp))
                        FilterChip(selected = editor.direct, enabled = !locked && !listening,
                            onClick = { vm.edit(editor.copy(direct = true)) },
                            label = { Text("직접 쓰기") }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                    if (!editor.direct) {
                        VoiceMemo(
                            enabled = !locked && accept,
                            onListening = { listening = it },
                            onTranscript = { words ->
                                vm.editor?.let { active ->
                                    vm.edit(active.editPhrase(listOf(active.transcript, words)
                                        .filter { it.isNotBlank() }.joinToString(" ")))
                                }
                            }
                        )
                    }
                    OutlinedTextField(
                        editor.transcript, { vm.edit(editor.editPhrase(it)) },
                        label = { Text(if (editor.direct) "일기" else "말한 내용이나 메모") },
                        placeholder = { Text("오늘 기억하고 싶은 말 한마디") },
                        enabled = !locked && !listening, minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("diary_content")
                    )
                    if (!editor.direct) DraftOptions(vm, editor, listening)
                    else if (editor.suggestion != null) {
                        TextButton(onClick = { vm.edit(editor.copy(generated = editor.suggestion)) }) {
                            Text("제안된 초안 다시 보기")
                        }
                    }
                } else ReviewDraft(vm, editor)
                HorizontalDivider()
                Text("함께한 아이", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    children.forEach { child ->
                        val checked = child.id in editor.selected
                        FilterChip(checked, {
                            val next = if (checked) editor.selected - child.id else editor.selected + child.id
                            vm.edit(editor.copy(selected = next))
                        }, label = { Text(child.nickname) }, enabled = !locked,
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                    if (!editor.shared) {
                        TextButton(onClick = { add = true }, enabled = !locked) { Text("+ 아이 추가") }
                    }
                }
                if (add) {
                    var nickname by remember { mutableStateOf("") }
                    OutlinedTextField(nickname, { nickname = it.take(40) },
                        label = { Text("아이 별명") }, enabled = !locked, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("additional_nickname"))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { vm.addChild(nickname); add = false },
                            enabled = !locked && nickname.isNotBlank()) { Text("추가") }
                        TextButton(onClick = { add = false }, enabled = !locked) { Text("취소") }
                    }
                }
                if (state.familyId != null) {
                    Text("공개 범위", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!editor.shared,
                            onClick = { if (editor.shared) vm.edit(editor.chooseAudience(false, journal.localChildren)) },
                            enabled = !locked, label = { Text("나만 보기") }, modifier = Modifier.heightIn(min = 48.dp))
                        FilterChip(editor.shared,
                            onClick = { if (!editor.shared) vm.edit(editor.chooseAudience(true, state.children)) },
                            enabled = !locked && state.canWrite, label = { Text("가족") },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                Text(
                    if (editor.shared) "이 가족의 모든 구성원과 앞으로 승인받을 가족이 볼 수 있어요."
                    else "이 기기에만 저장해요. 앱을 지우거나 기기를 잃으면 복구할 수 없어요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val reason = when {
                    !accept -> "가족 권한이 바뀌었어요. 공개 범위를 확인해 주세요."
                    else -> vm.feedback ?: editor.validation
                }
                if (reason != null) Text(
                    reason, style = MaterialTheme.typography.bodySmall,
                    color = if (vm.feedback != null || !accept) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (vm.generating) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = vm::cancelGeneration, modifier = Modifier.fillMaxWidth()) {
                        Text("초안 만들기 취소")
                    }
                } else {
                    Button(
                        onClick = {
                            if (choice != null || editor.shared || editor.original?.remoteRevision != null) confirm = state
                            else vm.save(state)
                        },
                        enabled = !locked && !listening && accept && editor.validation == null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag("save_diary")
                    ) { Text(if (vm.busy) "저장 중…" else if (editor.shared) "가족 일기에 저장" else "나만 보게 저장") }
                }
            }
        }
    }
    if (pickDate) PickDay(editor.date, { pickDate = false }) { vm.edit(editor.copy(date = it)) }
    if (close) ConfirmDialog("작성을 그만둘까요?", "저장하지 않은 변경은 사라져요.", "그만두기",
        { close = false }, { close = false; vm.closeEditor() })
    confirm?.let { audience ->
        val label = when {
            editor.shared -> "가족 일기에 저장할까요?"
            choice == DeviceDiaryChoice.MOVE_TO_ACCOUNT -> "이 계정의 일기로 옮길까요?"
            choice == DeviceDiaryChoice.KEEP_ON_DEVICE -> "기기 일기로 계속 저장할까요?"
            else -> "나만 보기로 바꿀까요?"
        }
        val body = buildList {
            if (choice == DeviceDiaryChoice.KEEP_ON_DEVICE) {
                add("로그인 전에 쓴 일기예요. 이 기기에서는 로그아웃하거나 다른 계정으로 로그인해도 수정한 글과 사진이 보여요.")
            } else if (choice == DeviceDiaryChoice.MOVE_TO_ACCOUNT) {
                add("이 기기에서 로그인한 계정으로 일기를 옮겨요. 로그아웃하면 숨겨지고 이 앱에서 계정 삭제 접수를 확인하면 함께 지워져요.")
            }
            if (choice == DeviceDiaryChoice.MOVE_TO_ACCOUNT && !editor.shared) {
                add("‘나만 보기’ 일기는 이 기기에만 남아요. 새 휴대폰에서 로그인해도 복구할 수 없어요.")
            }
            if (editor.shared) {
                add(audience.audienceText())
                if (!audience.online) add("지금은 공유 대기로 저장해요. 다시 연결되면 공개 대상을 확인하고 올려 주세요.")
            } else if (editor.original?.remoteRevision != null) {
                add("서버에 반영되면 다른 가족은 이 글과 사진을 볼 수 없어요. 반영 전에는 이전 글과 사진이 계속 보여요.")
            }
        }.joinToString("\n")
        ConfirmDialog(label, body, "저장", { confirm = null }, { confirm = null; vm.save(audience, choice) })
    }
}

internal fun FamilyState.audienceText(): String {
    val people = members.joinToString(", ") { it.name }
    return (if (people.isNotBlank()) "현재 구성원은 $people 님이에요.\n" else "") +
        "모든 가족과 나중에 승인받은 가족이 이 사진과 글을 볼 수 있어요."
}

@Composable
private fun PhotoOptions(editor: JournalEditor, vm: JournalViewModel, enabled: Boolean) {
    val context = LocalContext.current
    var cameraName by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerOwner by rememberSaveable { mutableStateOf<String?>(null) }
    fun scratch(name: String) = File(File(context.cacheDir, "camera"), name)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val owner = pickerOwner
        pickerOwner = null
        if (uri != null) vm.photoResult(owner, uri.toString(), null)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraName?.let(::scratch)
        val owner = cameraOwner
        cameraName = null
        cameraOwner = null
        if (ok && file != null && file.length() > 0) {
            vm.photoResult(owner, Uri.fromFile(file).toString(), file)
        } else {
            file?.delete()
            if (ok) vm.notify("촬영한 사진을 열지 못했어요. 사진을 다시 골라 주세요.")
        }
    }
    if (editor.photo.isNotEmpty()) key(editor.photo, editor.photoRevision) {
        var broken by remember { mutableStateOf(false) }
        DiaryImage(editor.photo, vm::photo, Modifier.fillMaxWidth().heightIn(max = 380.dp)
            .aspectRatio(1.25f).clip(MaterialTheme.shapes.large), fit = true, onBroken = { broken = it })
        if (broken) Text("사진을 다시 골라 연결해 주세요. 글과 날짜는 그대로 남아요.")
    }
    if (editor.generated != null) return
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = {
            safeRunCatching {
                pickerOwner = editor.saveId
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }.onFailure {
                pickerOwner = null
                vm.notify("사진 선택기를 열 수 없어요. 글만 저장할 수도 있어요.")
            }
        }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
            MomentsIcon(MomentsArt.DIARY)
            Spacer(Modifier.width(6.dp))
            Text(if (editor.photo.isEmpty()) "사진 선택" else "사진 바꾸기")
        }
        OutlinedButton(onClick = {
            val name = "${UUID.randomUUID()}.jpg"
            val file = scratch(name)
            safeRunCatching {
                file.parentFile?.mkdirs()
                check(file.createNewFile())
                cameraName = name
                cameraOwner = editor.saveId
                camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.camera", file))
            }.onFailure {
                cameraName = null
                cameraOwner = null
                file.delete()
                vm.notify("카메라를 열지 못했어요. 사진을 고르거나 직접 써 주세요.")
            }
        }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
            MomentsIcon(MomentsArt.CAMERA)
            Spacer(Modifier.width(6.dp))
            Text("촬영")
        }
        if (editor.photo.isNotEmpty()) {
            TextButton(onClick = { vm.edit(editor.changePhoto("")); vm.camera(null) }, enabled = enabled) { Text("빼기") }
        }
    }
}

@Composable
private fun DraftOptions(vm: JournalViewModel, editor: JournalEditor, listening: Boolean) {
    val family = vm.journal.family
    val status = vm.quota
    val active = !listening && !vm.generating && !vm.busy
    val hint = when {
        editor.photo.isEmpty() -> "사진 한 장과 확인한 문장으로 AI가 일기 초안을 써요."
        editor.transcript.isBlank() -> "사진 속 이야기를 들려주거나 메모해 주세요."
        editor.transcript.length > 2000 -> "초안을 만들려면 문장을 2,000자 안으로 줄여 주세요."
        !family.configured -> "AI 초안은 준비 중이에요. 지금 쓴 문장과 사진은 그대로 저장할 수 있어요."
        family.userId == null || family.name == null -> "AI 초안을 처음 쓸 때만 계정 확인이 필요해요."
        !family.online -> "인터넷에 연결된 뒤 다시 시도해 주세요. 직접 저장은 가능해요."
        !status.enabled || status.notice.isNullOrBlank() -> "지금은 AI 초안을 쓸 수 없어요. 직접 저장할 수 있어요."
        else -> null
    }
    if (hint != null) {
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (family.configured && (family.userId == null || family.name == null)) {
            TextButton(onClick = { vm.accountOverlay = true }, enabled = active) { Text("계정 확인하고 돌아오기") }
        } else if (family.configured && family.userId != null && (!family.online || !status.enabled)) {
            TextButton(onClick = { vm.family(com.jg.childmomentsnap.core.model.FamilyAction.Refresh) },
                enabled = active) { Text("사용 가능 여부 다시 확인") }
        }
        return
    }
    val reset = status.resetAt?.let { time ->
        safeRunCatching {
            Instant.parse(time).atZone(ZoneId.of("Asia/Seoul"))
                .format(DateTimeFormatter.ofPattern("M월 d일"))
        }.getOrNull()
    }
    Text("이번 달 ${status.remaining}회 남음" + (reset?.let { " · $it 갱신" } ?: ""),
        style = MaterialTheme.typography.titleMedium)
    if (status.remaining <= 0) {
        Text("이번 달 AI 초안을 모두 썼어요. 직접 쓰기와 돌아보기는 언제든 이용할 수 있어요.")
        TextButton(onClick = { vm.family(com.jg.childmomentsnap.core.model.FamilyAction.Refresh) },
            enabled = active) { Text("남은 횟수 다시 확인") }
        return
    }
    CheckLine("보낼 사진 한 장과 위 문장을 확인했어요.", editor.confirmed, active) {
        vm.edit(editor.copy(confirmed = it))
    }
    if (!status.consented || status.pendingRevocation) {
        Text("지금 확인한 사진 한 장과 문장만 보내요. 원음, 사진 파일의 촬영 위치, 아이 목록과 다른 일기는 보내지 않아요. 사진 속 얼굴이나 주소, 글 속 이름은 남을 수 있어요.",
            style = MaterialTheme.typography.bodyMedium)
        Text(status.notice.orEmpty(), style = MaterialTheme.typography.bodyMedium)
        CheckLine("AI 초안을 위한 전송에 동의해요.", editor.agreed(family.userId, status), active) { checked ->
            val choice = if (checked && family.userId != null && status.policyVersion != null) {
                ConsentChoice(requireNotNull(family.userId), requireNotNull(status.policyVersion))
            } else null
            vm.edit(editor.copy(consent = choice))
        }
    }
    FilledTonalButton(
        onClick = vm::generate,
        enabled = active && editor.confirmed && (status.consented || editor.agreed(family.userId, status)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    ) {
        MomentsIcon(MomentsArt.MAGIC)
        Spacer(Modifier.width(8.dp))
        Text("AI 초안 만들기")
    }
}

@Composable
private fun CheckLine(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ReviewDraft(vm: JournalViewModel, editor: JournalEditor) {
    var report by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MomentsIcon(MomentsArt.MAGIC)
            Text(" AI가 다듬은 일기", style = MaterialTheme.typography.titleMedium)
        }
        TextButton(onClick = { showSource = !showSource }) { Text(if (showSource) "원문 접기" else "원문 보기") }
    }
    if (showSource) {
        Text(editor.transcript)
        TextButton(onClick = { vm.edit(editor.copy(generated = null, direct = true)) }) { Text("원문으로 되돌리기") }
    }
    OutlinedTextField(
        value = editor.generated.orEmpty(), onValueChange = { vm.edit(editor.copy(generated = it)) },
        label = { Text("일기 초안") }, enabled = !vm.busy, minLines = 4,
        modifier = Modifier.fillMaxWidth().testTag("generated_content")
    )
    Text("사실과 다르게 쓴 부분이 없는지 확인해 주세요.", style = MaterialTheme.typography.bodyMedium)
    if (editor.proposalId != null) {
        TextButton(onClick = { report = true }, enabled = !vm.busy) {
            Icon(Icons.Outlined.Flag, null)
            Text("AI 제안 신고")
        }
    }
    if (report) {
        AlertDialog(
            onDismissRequest = { report = false }, title = { Text("AI 제안 신고") },
            text = {
                Column {
                    Text("신고 사유와 요청 번호만 보내요. 사진과 문장은 보내지 않아요.")
                    listOf("inaccurate" to "사실과 달라요", "inappropriate" to "부적절한 내용이에요",
                        "privacy" to "개인정보가 걱정돼요", "other" to "다른 이유가 있어요").forEach { (key, label) ->
                        TextButton(onClick = { report = false; vm.report(key) }) { Text(label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { report = false }) { Text("취소") } }
        )
    }
}

@Composable
internal fun ConfirmDialog(
    title: String, body: String, action: String, dismiss: () -> Unit, confirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("취소") } }
    )
}
