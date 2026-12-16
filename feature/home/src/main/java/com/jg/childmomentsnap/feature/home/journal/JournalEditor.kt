package com.jg.childmomentsnap.feature.home.journal

import com.jg.childmomentsnap.core.model.DeviceDiaryChoice
import com.jg.childmomentsnap.core.model.DraftStatus
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalInput
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.OldDraft
import com.jg.childmomentsnap.core.model.SyncState
import java.time.LocalDate
import java.util.UUID

internal data class ConsentChoice(val userId: String, val version: String)

internal data class JournalEditor(
    val date: LocalDate,
    val transcript: String = "",
    val photo: String = "",
    val photoReselected: Boolean = false,
    val photoRevision: Int = 0,
    val selected: Set<String> = emptySet(),
    val shared: Boolean = false,
    val direct: Boolean = false,
    val confirmed: Boolean = false,
    val consent: ConsentChoice? = null,
    val generated: String? = null,
    val suggestion: String? = null,
    val proposalId: String? = null,
    val requestId: String = UUID.randomUUID().toString(),
    val draftId: String? = null,
    val draftOriginalPhoto: String? = null,
    val original: JournalMoment? = null,
    val saveId: String = UUID.randomUUID().toString()
) {
    fun agreed(userId: String?, status: DraftStatus): Boolean =
        consent != null && consent.userId == userId && consent.version == status.policyVersion

    val body get() = generated ?: transcript
    val mayKeepUnclassified get() = original?.children?.isEmpty() == true && !shared
    val validation: String? get() = when {
        date > LocalDate.now() -> "오늘까지의 날짜를 골라 주세요."
        selected.isEmpty() && !mayKeepUnclassified -> "함께한 아이를 한 명 이상 골라 주세요."
        body.isBlank() && photo.isBlank() -> "사진 한 장이나 한 줄을 남겨 주세요."
        else -> null
    }

    fun editPhrase(value: String) = if (value == transcript) this else copy(
        transcript = value, confirmed = false, generated = null, suggestion = null, proposalId = null,
        requestId = UUID.randomUUID().toString()
    )

    fun changePhoto(source: String) = copy(
        photo = source, photoRevision = photoRevision + 1, photoReselected = source.isNotEmpty() && source == (original?.photo ?: draftOriginalPhoto),
        confirmed = false, suggestion = null, proposalId = null, requestId = UUID.randomUUID().toString()
    )

    fun input(choice: DeviceDiaryChoice? = null) = JournalInput(
        date, body, photo, selected.toList(), shared, original, draftId, saveId, photoReselected, draftOriginalPhoto, choice
    )

    fun deviceChoice(user: String?, children: List<JournalChild>): DeviceDiaryChoice? = when {
        original == null || original.authorId != null || user == null -> null
        shared || children.any { it.id in selected && it.ownerId == user } -> DeviceDiaryChoice.MOVE_TO_ACCOUNT
        else -> DeviceDiaryChoice.KEEP_ON_DEVICE
    }

    fun chooseAudience(toFamily: Boolean, options: List<JournalChild>) =
        copy(shared = toFamily, selected = options.singleOrNull()?.id?.let { setOf(it) }.orEmpty())

    companion object {
        fun start(
            day: LocalDate, children: List<JournalChild>, selected: String?, direct: Boolean,
            entry: JournalMoment? = null, draft: OldDraft? = null
        ): JournalEditor {
            val initial = entry?.children?.map { it.id }?.toSet()
                ?: (children.singleOrNull()?.id ?: selected?.takeIf { id -> children.any { it.id == id } })
                    ?.let { setOf(it) }.orEmpty()
            return JournalEditor(
                date = entry?.date?.takeUnless { it == LocalDate.MIN } ?: draft?.date ?: day,
                transcript = entry?.text ?: draft?.text?.ifBlank { draft.transcript }.orEmpty(),
                photo = entry?.photo ?: draft?.photo.orEmpty(),
                selected = initial, direct = direct || entry != null || draft != null,
                shared = entry?.sync in setOf(SyncState.SHARED, SyncState.EDIT_PENDING, SyncState.SHARE_PENDING),
                original = entry, draftId = draft?.id, draftOriginalPhoto = draft?.photo, suggestion = draft?.suggestion
            )
        }
    }
}

internal fun JournalEditor.canWriteWith(family: FamilyState): Boolean =
    family.canWrite && (original?.familyId == null ||
        (original.familyId == family.familyId && original.authorId == family.userId)) &&
        (!shared || family.familyId != null)
