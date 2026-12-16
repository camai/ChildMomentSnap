package com.jg.childmomentsnap.feature.home.family

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.jg.childmomentsnap.core.model.DraftStatus
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyState
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun FamilySettings(
    state: FamilyState,
    draft: DraftStatus,
    busy: Boolean,
    onAction: (FamilyAction) -> Unit,
    onRevoke: () -> Unit
) {
    val signedIn = state.configured && state.userId != null
    val available = signedIn && state.online
    val registered = signedIn && !state.name.isNullOrBlank()
    FamilyCard {
        SectionTitle("기기 일기와 공개 범위")
        Hint("‘나만 보기’ 일기와 사진은 이 기기에만 있어요. 기기를 잃거나 앱을 지우면 사라질 수 있어요.")
        Hint("기존 일기는 직접 공유해야 가족에게 보여요. 새 가족도 승인 뒤에는 이전에 공유한 모든 아이의 글과 사진을 볼 수 있어요.")
        Hint("내 돌아보기에서 뺀 글은 원문이 남아요. 해당 달 아래에서 다시 표시할 수 있어요.")
    }
    FamilyCard {
        SectionTitle("AI 초안")
        when {
            !state.configured -> Hint("AI 초안을 준비하고 있어요.")
            !signedIn -> Hint("AI 초안은 성인 계정으로 로그인한 뒤 쓸 수 있어요.")
            draft.pendingRevocation -> {
                Text("서버 동의 철회 대기 중")
                Hint("이 기기에서는 AI 전송을 중지했어요. 서버에는 아직 동의가 남아 있을 수 있어요. 연결 후 다시 요청해 주세요.")
            }
            !state.online -> Hint("연결 후 새로고침하면 동의 상태를 확인할 수 있어요.")
            !registered -> Hint("가족 화면에서 성인 확인과 표시 이름 등록을 마쳐 주세요.")
            !state.canWrite -> Hint("읽기 전용 가족에게는 AI 초안 작성 권한이 없어요.")
            !draft.enabled -> Hint("AI 초안을 준비하고 있어요.")
            else -> {
                Text(if (draft.consented) "AI 전송에 동의했어요" else "AI 전송에 동의하지 않았어요")
                draft.notice?.takeIf { it.isNotBlank() }?.let { Hint(it) }
                val reset = draft.resetAt?.let { value ->
                    runCatching {
                        OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.of("Asia/Seoul"))
                            .format(DateTimeFormatter.ofPattern("M월 d일", Locale.KOREA))
                    }.getOrNull()
                }
                Text("이번 달 ${draft.remaining}회 남음" + (reset?.let { " · $it 갱신 (한국 시간)" } ?: ""))
            }
        }
        Hint("동의 후 선택한 사진과 확인한 문장만 보내요. 사진과 글에 얼굴이나 이름이 담길 수 있어요. 앱은 원음을 보관하지 않아요.")
        if (registered || (signedIn && (!state.online || draft.pendingRevocation))) {
            when {
                draft.pendingRevocation -> ConfirmAction(
                    "AI 전송 동의 철회 다시 요청",
                    "서버에도 동의 철회를 다시 요청해요. 이미 저장한 일기는 그대로 남아요.",
                    !busy && state.online,
                    confirm = "다시 요청하기",
                    onConfirm = onRevoke
                )
                !state.online -> ConfirmAction(
                    "이 기기에서 AI 전송 중지",
                    "이 기기의 전송을 먼저 중지해요. 서버에 요청이 전달되지 않으면 연결 후 다시 철회해 주세요.",
                    !busy,
                    confirm = "중지하기",
                    onConfirm = onRevoke
                )
                // 읽기 전용으로 바뀌어도 이전에 동의한 계정의 철회 경로를 남긴다.
                draft.consented || !state.canWrite || !draft.enabled -> ConfirmAction(
                    if (draft.consented) "AI 전송 동의 철회" else "이전 AI 전송 동의 철회",
                    "기존 동의가 있다면 철회해요. 다시 동의할 때까지 AI 초안에 사진과 문장을 보내지 않아요. 이미 저장한 일기는 그대로 남아요.",
                    !busy,
                    confirm = "동의 철회하기",
                    onConfirm = onRevoke
                )
            }
        }
    }
    FamilyCard {
        SectionTitle("개인정보와 도움말")
        PrivacyNotice(showLinks = true)
    }
    if (!signedIn) return
    FamilyCard {
        SectionTitle("내 계정")
        if (state.hasAccess) {
            if (state.admin) {
                Hint("가족 공간을 유지하려면 ‘가족 구성원’에서 다른 보호자의 설정을 열고 관리자 역할을 제안해 주세요. 상대가 수락하면 나갈 수 있어요.")
                ConfirmAction(
                    "가족 공간 종료",
                    "$closeExplanation 계정은 남아요. $copiesExplanation",
                    !busy,
                    confirm = "공간 종료하기",
                    destructive = true
                ) { onAction(FamilyAction.Leave(close = true)) }
            } else {
                ConfirmAction(
                    "가족 나가기",
                    "$leaveExplanation 계정은 남아요. $copiesExplanation",
                    !busy,
                    confirm = "나가기",
                    destructive = true
                ) { onAction(FamilyAction.Leave(close = false)) }
            }
        }
        Hint("로그아웃하면 이 계정의 일기와 아이 별명은 숨겨져요. 계정으로 옮기지 않은 기기 일기는 계속 보여요.")
        TextButton(onClick = { onAction(FamilyAction.Logout) }, enabled = !busy) { Text("로그아웃") }
        if (available && (state.familyId == null || state.hasAccess)) {
            val close = state.hasAccess && state.admin
            val impact = when {
                close -> closeExplanation
                state.hasAccess -> leaveExplanation
                else -> ""
            }
            ConfirmAction(
                "계정 삭제 요청",
                listOf(
                    "요청을 접수하면 즉시 계정 접근을 차단한 뒤 서버에서 삭제를 처리해요.",
                    impact,
                    "접수가 확인되면 이 계정의 일기와 아이 별명도 이 기기에서 지워요. 계정으로 옮기지 않은 기기 일기는 남아요.",
                    "연결이 끊기면 30일 안에 이 앱에서 접수를 다시 확인해 주세요. 확인하지 못하면 기기 기록이 남을 수 있어요.",
                    "다른 사람이 따로 저장한 사본은 지울 수 없어요."
                ).filter { it.isNotBlank() }.joinToString(" "),
                !busy,
                confirm = if (close) "가족 공간 종료 및 계정 삭제 요청" else "삭제 요청하기",
                destructive = true
            ) { onAction(FamilyAction.DeleteAccount(close)) }
        } else {
            Hint("계정 삭제를 요청하려면 인터넷에 연결한 뒤 가족 정보를 새로고침해 주세요.")
        }
    }
}

private const val closeExplanation =
    "가족 공간을 닫으면 모두가 이 공간의 일기와 사진을 볼 수 없어요. 다른 사람이 공유한 글도 함께 사라져요."
private const val leaveExplanation =
    "가족 공간에서 내가 공유한 글과 사진을 제거하고 내 접근 권한을 끊어요. 다른 사람이 공유한 글은 남아요."
private const val copiesExplanation =
    "기기의 개인 일기는 남아요. 다른 사람이 따로 저장한 사본은 지울 수 없어요."
