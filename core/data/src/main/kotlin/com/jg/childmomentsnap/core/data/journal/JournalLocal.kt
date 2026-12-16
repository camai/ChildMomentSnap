package com.jg.childmomentsnap.core.data.journal

import androidx.room.withTransaction
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.cloud.sharedPhotoPath
import com.jg.childmomentsnap.core.data.photo.DiaryPhotoStore
import com.jg.childmomentsnap.core.model.DeviceDiaryChoice
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalInput
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.OldDraft
import com.jg.childmomentsnap.core.model.SyncState
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.entity.JournalChildEntity
import com.jg.childmomentsnap.database.entity.JournalEntry
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DeviceJournal(
    val entries: List<JournalMoment> = emptyList(),
    val children: List<JournalChild> = emptyList(),
    val drafts: List<OldDraft> = emptyList(),
    val unrecognizedDates: List<JournalMoment> = emptyList()
)

private fun parseDay(raw: String): LocalDate? = runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
private val legacyFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private fun legacyTime(raw: String): LocalTime? =
    runCatching { LocalDateTime.parse(raw, legacyFormat).toLocalTime() }.getOrNull()

private fun JournalChildEntity.asChild() = JournalChild(id, nickname, familyId, ownerId)

internal fun JournalEntry.asMoment(): JournalMoment {
    val state = SyncState.valueOf(diary.syncState)
    val visibility = when (state) {
        SyncState.PRIVATE -> "나만 보기"
        SyncState.SHARED -> "가족"
        SyncState.SHARE_PENDING -> "공유 대기 · 아직 나만 봐요"
        SyncState.SHARE_UNCERTAIN -> "전송 결과 확인 필요 · 가족에게 보일 수 있어요"
        SyncState.WITHDRAW_PENDING -> "공유 취소 대기 · 가족에게 보일 수 있어요"
        SyncState.EDIT_PENDING, SyncState.PRIVATE_PENDING, SyncState.DELETE_PENDING ->
            "변경 대기 · 가족에게 이전 글이 보여요"
    }
    return JournalMoment(
        key = diary.stableId ?: "local-${diary.id}",
        date = parseDay(diary.date) ?: LocalDate.MIN,
        createdAtMillis = diary.createdAtMillis,
        legacyTime = if (diary.createdAtMillis == null) legacyTime(diary.date) else null,
        text = diary.content,
        photo = diary.imagePath,
        children = children.map { it.asChild() }.sortedBy { it.nickname },
        author = "나", visibility = visibility, hidden = diary.hidden, canEdit = state !in
            setOf(SyncState.DELETE_PENDING, SyncState.SHARE_UNCERTAIN, SyncState.WITHDRAW_PENDING),
        localId = diary.id, stableId = diary.stableId, revision = diary.revision,
        authorId = diary.authorId, familyId = diary.familyId,
        sync = state, remoteRevision = diary.remoteRevision, favorite = diary.isFavorite,
        mutationId = diary.mutationId, serverPhoto = diary.serverPhoto
    )
}

@Singleton
internal class JournalLocal @Inject constructor(
    private val database: DiaryDatabase,
    private val photos: DiaryPhotoStore
) {
    private val dao = database.journalDao()
    private val writes = Mutex()
    val content = combine(dao.observeEntries(), dao.observeChildren(), dao.observeDrafts()) { records, children, drafts ->
        val (valid, undated) = records.map { it.asMoment() }.partition { it.date != LocalDate.MIN }
        DeviceJournal(
            entries = valid,
            children = children.filter { it.familyId == null }.map { it.asChild() },
            drafts = drafts.map {
                OldDraft(it.id, parseDay(it.date), it.imagePath, it.content, it.story, it.suggestion)
            },
            unrecognizedDates = undated
        )
    }

    suspend fun prepare() = photos.preserveExisting()

    suspend fun addChild(raw: String, owner: String? = null): String = writes.withLock {
        val name = raw.trim()
        require(name.isNotBlank() && name.length <= 40)
        val child = JournalChildEntity(UUID.randomUUID().toString(), name, ownerId = owner)
        database.withTransaction {
            if (dao.localChildren().any {
                    (it.ownerId == null || it.ownerId == owner) && it.nickname.equals(name, ignoreCase = true)
                }) {
                throw ServiceError("duplicate_nickname")
            }
            dao.addChild(child)
        }
        child.id
    }

    suspend fun clearAccount(owner: String) = writes.withLock {
        require(owner.isNotBlank())
        dao.clearAccount(owner)
        photos.removeAbandoned()
    }

    // 자동 이전은 본문 revision을 바꾸지 않는다. 사진 잠금 안에서 주소를 확인한다.
    private suspend fun currentPhoto(row: DiaryEntity?, draftId: String? = null): String {
        if (row == null) return draftId?.let { checkNotNull(dao.unsavedDraftPhoto(it)) }.orEmpty()
        if (row.imagePath.isBlank()) return ""
        return checkNotNull(dao.findEntry(row.id)).diary.imagePath
    }

    suspend fun save(
        input: JournalInput,
        family: FamilyState,
        downloaded: ByteArray? = null,
        deleting: Boolean = false
    ): JournalMoment = writes.withLock {
        val old = input.original
        check(family.canWrite && old?.canEdit != false)
        val previous = old?.localId?.let { id ->
            checkNotNull(dao.findEntry(id)).diary.also {
                check(it.revision == old.revision && it.authorId == old.authorId && it.familyId == old.familyId)
            }
        }
        if (old?.authorId != null) check(old.authorId == family.userId)
        val currentRemote = old?.remoteRevision != null
        require(input.photo.isNotBlank() || input.text.isNotBlank() || deleting)
        require(input.childIds.isNotEmpty() || old?.children?.isEmpty() == true && !input.shared)
        val needsFamily = input.shared || currentRemote
        if (old?.familyId != null) {
            check(old.familyId == family.familyId && old.authorId == family.userId)
        }
        if (needsFamily) {
            check(family.familyId != null && family.userId != null && family.role in setOf("guardian", "admin"))
        }
        var accountChild = false
        if (deleting) {
            check(currentRemote && old?.authorId == family.userId)
        } else if (input.shared) {
            require(input.childIds.all { id -> family.children.any { it.id == id } })
        } else {
            for (id in input.childIds) {
                val child = requireNotNull(dao.findChild(id))
                require(child.familyId == null && (child.ownerId == null || child.ownerId == family.userId))
                if (child.ownerId != null) accountChild = true
            }
        }
        if (old != null && old.authorId == null && family.userId != null) {
            val expected = if (needsFamily || accountChild) DeviceDiaryChoice.MOVE_TO_ACCOUNT
                else DeviceDiaryChoice.KEEP_ON_DEVICE
            if (input.deviceChoice != expected) throw ServiceError("ownership_changed")
        }
        val state = when {
            deleting -> SyncState.DELETE_PENDING
            input.shared && currentRemote -> SyncState.EDIT_PENDING
            input.shared -> SyncState.SHARE_PENDING
            currentRemote -> SyncState.PRIVATE_PENDING
            else -> SyncState.PRIVATE
        }
        val timestamp = when {
            previous == null -> input.date.atTime(LocalTime.now()).format(legacyFormat)
            parseDay(previous.date) == input.date -> previous.date
            else -> legacyTime(previous.date)?.let { input.date.atTime(it).format(legacyFormat) }
                ?: input.date.toString()
        }
        val base = previous ?: DiaryEntity(date = timestamp, content = input.text, imagePath = "")
        photos.write(
            input.photo, old?.photo ?: input.draftOriginalPhoto.orEmpty(), downloaded,
            reselected = input.photoReselected,
            currentPath = { currentPhoto(previous, input.draftId) }
        ) { path ->
            database.withTransaction {
                if (input.shared && (previous == null || !deleting)) {
                    dao.refreshChildren(family.children.filter { it.id in input.childIds }.map {
                        JournalChildEntity(it.id, it.nickname, family.familyId)
                    })
                }
                val entity = base.copy(
                    date = timestamp, content = input.text, imagePath = path,
                    createdAtMillis = old?.createdAtMillis ?: if (old == null || needsFamily) System.currentTimeMillis() else null,
                    stableId = old?.stableId ?: input.id,
                    familyId = family.familyId.takeIf { needsFamily },
                    authorId = if (needsFamily || accountChild || old == null) family.userId else old.authorId,
                    serverPhoto = old?.serverPhoto?.takeIf {
                        currentRemote && input.photo == old.photo && !input.photoReselected
                    },
                    syncState = state.name,
                    mutationId = if (needsFamily) UUID.randomUUID().toString() else null,
                    hidden = old?.hidden ?: false, remoteRevision = old?.remoteRevision
                )
                val savedId = dao.saveEntry(entity, input.childIds)
                input.draftId?.let { draftId ->
                    val reselected = input.draftOriginalPhoto?.takeIf {
                        input.photoReselected && it.isNotBlank() && it == input.photo
                    }
                    check(dao.markSaved(draftId, savedId, reselected, path) == 1)
                }
                checkNotNull(dao.findEntry(savedId)).asMoment()
            }
        }
    }

    suspend fun remove(entry: JournalMoment) = writes.withLock {
        val id = requireNotNull(entry.localId)
        val current = checkNotNull(dao.findEntry(id)).diary
        check(current.revision == entry.revision)
        photos.write("", current.imagePath, currentPath = { currentPhoto(current) }) {
            check(dao.removeEntry(id, entry.revision) == 1)
        }
    }

    suspend fun hide(entry: JournalMoment, hidden: Boolean) {
        check(dao.setHidden(requireNotNull(entry.localId), hidden) == 1)
    }

    suspend fun <T> withPending(entry: JournalMoment, send: suspend (JournalMoment) -> T): T = writes.withLock {
        val current = checkNotNull(dao.findEntry(checkNotNull(entry.localId))).asMoment()
        check(current == entry && current.sync !in setOf(SyncState.PRIVATE, SyncState.SHARED))
        send(current)
    }

    suspend fun markSending(entry: JournalMoment): JournalMoment {
        if (entry.sync != SyncState.SHARE_PENDING) return entry
        check(dao.markSending(requireNotNull(entry.localId), entry.revision, checkNotNull(entry.mutationId)) == 1)
        return entry.copy(sync = SyncState.SHARE_UNCERTAIN, canEdit = false)
    }

    suspend fun withdraw(entry: JournalMoment): JournalMoment = writes.withLock {
        val id = requireNotNull(entry.localId)
        check(dao.startWithdraw(id, entry.revision, UUID.randomUUID().toString()) == 1)
        checkNotNull(dao.findEntry(id)).asMoment()
    }

    suspend fun rebaseWithdrawal(entry: JournalMoment, latestRevision: Long) = writes.withLock {
        val id = requireNotNull(entry.localId)
        check(entry.sync == SyncState.WITHDRAW_PENDING && latestRevision > 1L)
        database.withTransaction {
            val row = checkNotNull(dao.findEntry(id))
            check(row.asMoment() == entry)
            dao.saveEntry(row.diary.copy(
                remoteRevision = latestRevision, mutationId = UUID.randomUUID().toString()
            ), row.children.map { it.id })
            checkNotNull(dao.findEntry(id)).asMoment()
        }
    }

    suspend fun acknowledge(entry: JournalMoment, revision: Long) {
        val id = requireNotNull(entry.localId)
        when (entry.sync) {
            SyncState.DELETE_PENDING -> remove(entry)
            SyncState.WITHDRAW_PENDING -> detach(entry)
            SyncState.PRIVATE_PENDING -> {
                // 서버에는 삭제 표시가 남는다. 나중에 사용자가 다시 공유할 때 새 식별자를 쓴다.
                check(dao.makePrivate(id, entry.revision, UUID.randomUUID().toString()) == 1)
            }
            SyncState.EDIT_PENDING, SyncState.SHARE_PENDING, SyncState.SHARE_UNCERTAIN -> database.withTransaction {
                val current = checkNotNull(dao.findEntry(id))
                check(current.diary.revision == entry.revision)
                dao.saveEntry(current.diary.copy(syncState = "SHARED", remoteRevision = revision,
                    serverPhoto = entry.sharedPhotoPath(), mutationId = null),
                    current.children.map { it.id })
            }
            else -> error("No pending change")
        }
    }

    // 다른 기기에서 지웠거나 가족 권한을 잃은 글을 기기 사본으로 다시 공개하지 않는다.
    suspend fun detach(entry: JournalMoment) = database.withTransaction {
        val id = requireNotNull(entry.localId)
        check(dao.makePrivate(id, entry.revision, UUID.randomUUID().toString()) == 1)
        dao.unlinkFamily(id)
    }

    /** 같은 사진의 본문만 바뀌면 이 기기의 원본과 일기 번호를 그대로 둔다. */
    suspend fun adoptVersion(
        entry: JournalMoment,
        latest: JournalMoment,
        download: suspend (String) -> ByteArray
    ) {
        val id = requireNotNull(entry.localId)
        check(latest.authorId == entry.authorId && latest.familyId == entry.familyId &&
            latest.key == entry.key && latest.remoteRevision != null && latest.children.isNotEmpty())
        val reuse = latest.serverPhoto != null && latest.serverPhoto == entry.serverPhoto && entry.photo.isNotEmpty()
        val source = if (reuse) entry.photo else latest.photo
        val bytes = if (!reuse && source.isNotBlank()) download(source) else null
        writes.withLock {
            val current = checkNotNull(dao.findEntry(id)).diary
            check(current.revision == entry.revision && current.syncState == entry.sync.name &&
                current.authorId == entry.authorId && current.stableId == entry.stableId)
            photos.write(source, entry.photo, bytes, currentPath = { currentPhoto(current) }) { path ->
                database.withTransaction {
                    dao.refreshChildren(latest.children.map { JournalChildEntity(it.id, it.nickname, latest.familyId) })
                    val date = if (parseDay(current.date) == latest.date) current.date else latest.date.toString()
                    dao.saveEntry(current.copy(
                        date = date, content = latest.text, imagePath = path, serverPhoto = latest.serverPhoto,
                        createdAtMillis = latest.createdAtMillis, syncState = SyncState.SHARED.name,
                        remoteRevision = latest.remoteRevision, mutationId = null
                    ), latest.children.map { it.id })
                    dao.setHidden(id, latest.hidden)
                }
            }
        }
    }

    suspend fun reconcile(
        family: FamilyState, server: List<JournalMoment>,
        download: suspend (String) -> ByteArray = { error("No remote photo source") }
    ) {
        val user = family.userId ?: return
        if (!family.online) return
        val byId = server.associateBy { it.stableId }
        for (row in dao.ownedShared(user)) {
            val latest = byId[row.stableId]
            val state = SyncState.valueOf(row.syncState)
            val removed = row.familyId != family.familyId
            val stale = state == SyncState.SHARED && latest == null
            if (!removed && latest != null && latest.authorId == user && row.hidden != latest.hidden &&
                latest.remoteRevision == row.remoteRevision) {
                dao.setHidden(row.id, latest.hidden)
            }
            // 읽기 전용으로 바뀌어도 공개한 글은 남는다. 권한이 돌아올 때까지 취소·삭제 의도를 보존한다.
            if (!removed && !family.canWrite && state != SyncState.SHARED) continue
            if (!removed && state == SyncState.SHARE_UNCERTAIN && latest?.authorId == user &&
                latest.remoteRevision == 1L && latest.text == row.content && latest.date == parseDay(row.date)
            ) {
                val local = dao.findEntry(row.id)?.asMoment() ?: continue
                if (local.revision == row.revision && local.sync == state &&
                    latest.serverPhoto == local.sharedPhotoPath() &&
                    latest.children.map { it.id }.toSet() == local.children.map { it.id }.toSet()
                ) acknowledge(local, 1)
                continue
            }
            if (!removed && state == SyncState.SHARED && latest?.authorId == user &&
                (latest.remoteRevision ?: 0L) > (row.remoteRevision ?: 0L)
            ) {
                val entry = dao.findEntry(row.id)?.asMoment() ?: continue
                if (entry.revision == row.revision && entry.sync == state) {
                    adoptVersion(entry, latest, download)
                }
                continue
            }
            if (!removed && !stale) continue
            val entry = dao.findEntry(row.id)?.asMoment() ?: continue
            if (entry.revision != row.revision) continue
            if (state in setOf(SyncState.PRIVATE_PENDING, SyncState.SHARE_PENDING, SyncState.EDIT_PENDING,
                    SyncState.SHARE_UNCERTAIN, SyncState.WITHDRAW_PENDING)) {
                // 보내지 않은 본인 수정본은 기기 비공개로 남기고 이전 가족의 아이 연결은 제거한다.
                database.withTransaction {
                    check(dao.makePrivate(row.id, row.revision, UUID.randomUUID().toString()) == 1)
                    dao.unlinkFamily(row.id)
                }
            } else {
                remove(entry)
            }
        }
        dao.removeUnusedRemoteChildren()
    }
}
