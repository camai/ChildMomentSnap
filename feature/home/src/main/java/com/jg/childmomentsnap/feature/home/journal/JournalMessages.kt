package com.jg.childmomentsnap.feature.home.journal

import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.photo.PhotoException
import com.jg.childmomentsnap.core.data.photo.PhotoFailure
import com.jg.childmomentsnap.core.model.DraftStatus
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

internal fun DraftStatus.quotaLabel(): String {
    val limit = monthlyLimit?.takeIf { it >= remaining && it > 0 }?.let { "${it}회 중 " }.orEmpty()
    val reset = resetAt?.let {
        try {
            OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of("Asia/Seoul"))
                .format(DateTimeFormatter.ofPattern("M월 d일", Locale.KOREA))
        } catch (_: DateTimeParseException) {
            null
        }
    }
    return "이번 달 $limit${remaining}회 남음" + (reset?.let { " · $it 갱신 (한국 시간)" } ?: "")
}

internal fun journalMessage(error: Throwable): String = when (error) {
    is PhotoException -> when (error.reason) {
        PhotoFailure.FULL -> "저장 공간이 부족해요. 공간을 확보하고 다시 시도해 주세요."
        PhotoFailure.ACCESS -> "사진을 읽을 수 없어요. 사진을 다시 선택해 주세요."
        PhotoFailure.INVALID -> "열 수 없는 사진이에요. 다른 사진을 골라 주세요."
        PhotoFailure.IO -> "사진을 복사하지 못했어요. 입력한 글은 그대로 있어요."
    }
    is ServiceError -> when (error.code) {
        "deletion_unknown" -> "삭제 접수를 확인하지 못했어요. 연결 후 가족 화면에서 다시 확인해 주세요."
        "cleanup_pending" -> "삭제를 접수했어요. 기기 기록 정리는 가족 화면에서 다시 시도해 주세요."
        "ownership_changed" -> "일기를 보관할 곳이 달라졌어요. 아이와 공개 범위를 다시 확인해 주세요."
        "duplicate_nickname" -> "이미 쓰는 별명이에요. 다른 별명으로 구분해 주세요."
        "verify_email" -> "메일에서 가입을 확인한 다음 로그인해 주세요."
        "signed_out", "UNAUTHORIZED" -> "다시 로그인해 주세요."
        "edit_photo_unavailable" -> "기존 사진을 받지 못했어요. 연결한 뒤 다시 저장하거나 다른 사진을 선택해 주세요. 입력한 글은 그대로 있어요."
        "offline" -> "인터넷 연결을 확인하고 다시 시도해 주세요."
        "unconfigured", "UNAVAILABLE" -> "서비스 준비 중이에요. 사진이나 글은 직접 저장할 수 있어요."
        "invalid_credentials", "email_not_confirmed" -> "이메일 인증과 비밀번호를 확인해 주세요."
        "scope_changed", "invalid_children" -> "가족 구성이 바뀌었어요. 새로고침 후 공개 대상을 다시 확인해 주세요."
        "forbidden", "FORBIDDEN" -> "현재 권한으로 할 수 없는 작업이에요. 가족 상태를 다시 확인해 주세요."
        "invite_expired" -> "초대가 만료됐어요. 새 코드를 요청해 주세요."
        "invite_invalid" -> "초대 코드를 확인해 주세요."
        "invite_cancelled" -> "관리자가 초대를 취소했어요."
        "invite_used" -> "이미 사용한 초대 코드예요."
        "already_connected" -> "이미 가족과 연결된 계정이에요."
        "approval_pending" -> "이미 승인을 기다리는 초대가 있어요."
        "transfer_or_close_required" -> "먼저 관리자를 넘기거나 가족 공간을 닫아 주세요."
        "revision_conflict", "deleted", "request_reused" -> "다른 기기에서 일기가 바뀌었어요. 새로고침 후 내용을 확인해 주세요."
        "CONSENT_REQUIRED" -> "전송 안내가 달라졌어요. 다시 확인하고 동의해 주세요."
        "LIMIT_REACHED" -> "이번 달 초안을 모두 썼어요. 직접 저장할 수 있어요."
        "TIMEOUT", "GENERATION_FAILED" -> "초안을 만들지 못했어요. 원문으로 저장하거나 다시 시도해 주세요."
        "ALREADY_COMPLETED", "CANCELLED" -> "이 요청은 이미 끝났어요. 원문을 유지했어요."
        "IN_PROGRESS" -> "이미 초안을 만들고 있어요."
        else -> when (error.status) {
            401 -> "로그인을 다시 확인해 주세요."
            429 -> "잠시 후 다시 시도해 주세요."
            else -> "요청을 마치지 못했어요. 입력한 내용을 확인하고 다시 시도해 주세요."
        }
    }
    is IllegalArgumentException -> "날짜와 아이, 입력한 내용을 확인해 주세요."
    else -> "저장하거나 불러오지 못했어요. 다시 시도해 주세요."
}
