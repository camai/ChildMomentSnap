package com.jg.childmomentsnap.core.model

import java.time.LocalDate
import java.time.LocalTime

data class JournalChild(
    val id: String, val nickname: String, val familyId: String? = null, val ownerId: String? = null
)

data class JournalMoment(
    val key: String,
    val date: LocalDate,
    val createdAtMillis: Long?,
    val text: String,
    val photo: String,
    val children: List<JournalChild>,
    val author: String,
    val visibility: String,
    val hidden: Boolean,
    val canEdit: Boolean,
    val localId: Long? = null,
    val stableId: String? = null,
    val revision: Long = 0,
    val authorId: String? = null,
    val familyId: String? = null,
    val sync: SyncState = SyncState.PRIVATE,
    val remoteRevision: Long? = null,
    val favorite: Boolean = false,
    val mutationId: String? = null,
    val serverPhoto: String? = null,
    // 구버전은 기록일에 시각만 붙였다. 실제 작성일과 시간대는 알 수 없다.
    val legacyTime: LocalTime? = null
) {
    companion object {
        val newestFirst = compareByDescending<JournalMoment> { it.date }
            .thenByDescending { it.createdAtMillis }
            .thenByDescending { it.legacyTime }
            .thenBy { it.key }
    }
}

enum class SyncState {
    PRIVATE, SHARE_PENDING, SHARE_UNCERTAIN, WITHDRAW_PENDING, SHARED, EDIT_PENDING, PRIVATE_PENDING, DELETE_PENDING
}

enum class DeviceDiaryChoice { KEEP_ON_DEVICE, MOVE_TO_ACCOUNT }

data class JournalInput(
    val date: LocalDate,
    val text: String,
    val photo: String,
    val childIds: List<String>,
    val shared: Boolean,
    val original: JournalMoment? = null,
    val draftId: String? = null,
    val id: String = java.util.UUID.randomUUID().toString(),
    val photoReselected: Boolean = false,
    val draftOriginalPhoto: String? = null,
    val deviceChoice: DeviceDiaryChoice? = null
)

data class OldDraft(
    val id: String,
    val date: LocalDate?,
    val photo: String,
    val text: String,
    val transcript: String,
    val suggestion: String?
)
