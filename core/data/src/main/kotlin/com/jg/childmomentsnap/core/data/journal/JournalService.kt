package com.jg.childmomentsnap.core.data.journal

import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.data.cloud.FamilyRemote
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalChild
import com.jg.childmomentsnap.core.model.JournalInput
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.OldDraft
import com.jg.childmomentsnap.core.model.SyncState
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// 편집 화면이 이미 읽은 작성자 본인의 사진 한 장만 같은 수정 요청에서 재사용한다.
class EditPhoto internal constructor(
    private val entry: JournalMoment,
    private val editId: String,
    private val scopeVersion: Long,
    val bytes: ByteArray
) {
    internal fun matches(input: JournalInput, account: FamilyState): Boolean =
        editId == input.id && entry == input.original && entry.photo == input.photo && !input.photoReselected &&
            entry.authorId == account.userId && entry.familyId == account.familyId &&
            account.canWrite && scopeVersion == account.scopeVersion
}

data class JournalView(
    val family: FamilyState = FamilyState(),
    val entries: List<JournalMoment> = emptyList(),
    val localChildren: List<JournalChild> = emptyList(),
    val drafts: List<OldDraft> = emptyList(),
    val undated: List<JournalMoment> = emptyList(),
    val conflicts: Map<String, JournalMoment?> = emptyMap()
) {
    val filters get() = localChildren + family.children
}

internal data class FamilyData(val state: FamilyState, val entries: List<JournalMoment> = emptyList())

private fun FamilyState.offlineOnly() = FamilyState(
    configured = configured,
    userId = userId,
    role = if (userId != null && !canWrite) "viewer" else null,
    pendingDeletion = pendingDeletion
)

internal fun combineJournal(local: DeviceJournal, family: FamilyData): JournalView {
    val account = family.state
    val remote = family.entries.associateBy { it.key }
    val conflicts = mutableMapOf<String, JournalMoment?>()
    val visible = local.entries.mapNotNull { entry ->
        if (entry.authorId != null && entry.authorId != account.userId) return@mapNotNull null
        if (entry.sync == SyncState.PRIVATE) return@mapNotNull entry.copy(canEdit = account.canWrite)
        if (!account.online && account.userId != null && account.familyId == null &&
            entry.sync != SyncState.SHARED && entry.authorId == account.userId
        ) return@mapNotNull entry.copy(
            canEdit = false,
            children = if (account.canWrite) entry.children else entry.children.filter { it.familyId == null }
        )
        if (entry.authorId != account.userId || entry.familyId != account.familyId) {
            return@mapNotNull null
        }
        if (!account.canWrite) {
            return@mapNotNull if (entry.sync == SyncState.SHARED) null else entry.copy(
                canEdit = false, visibility = "읽기 전용 · " + entry.visibility
            )
        }
        val live = remote[entry.key]
        if (account.online && entry.sync == SyncState.SHARED) {
            if (live == null) return@mapNotNull null
            if (entry.remoteRevision != live.remoteRevision) return@mapNotNull live.copy(
                localId = entry.localId, revision = entry.revision, favorite = entry.favorite
            )
            return@mapNotNull entry.copy(hidden = live.hidden, author = live.author)
        }
        if (account.online && live?.remoteRevision != entry.remoteRevision &&
            !(entry.sync == SyncState.WITHDRAW_PENDING && live?.remoteRevision == 1L)
        ) conflicts[entry.key] = live
        entry
    }
    val entries = (visible + remote.values).distinctBy { it.key }
        .sortedWith(JournalMoment.newestFirst)
    return JournalView(
        account, entries, local.children.filter { it.ownerId == null || it.ownerId == account.userId }, local.drafts,
        local.unrecognizedDates.filter { it.sync == SyncState.PRIVATE &&
            (it.authorId == null || it.authorId == account.userId) }.map { it.copy(canEdit = account.canWrite) },
        conflicts
    )
}

/** 동기화는 저장·공유 버튼에서만 시작한다. 재연결과 새로고침은 읽기 전용이다. */
@Singleton
class JournalService @Inject internal constructor(
    private val local: JournalLocal,
    private val remote: FamilyRemote,
    private val deletions: AccountDeletionQueue
) {
    private val family = MutableStateFlow(FamilyData(FamilyState(configured = remote.configured)))
    private val connection = Mutex()
    private val generation = AtomicLong()
    private val updates = Any()
    private val initialRead = Mutex()
    private var initialized = false

    // 앱 시작 시 서버가 응답하지 않아도 기기 일기와 마지막으로 확인한 권한은 함께 복원한다.
    private suspend fun hydrate() = initialRead.withLock {
        if (!initialized) {
            val tickets = deletions.pending()
            val saved = remote.offlineAccount()
            val allowed = saved.takeUnless { current ->
                tickets.any { it.owner == current.userId && !it.reauthenticated }
            } ?: FamilyState(configured = remote.configured)
            family.value = FamilyData(allowed.copy(pendingDeletion = tickets.isNotEmpty()))
            initialized = true
        }
    }

    val content = combine(local.content, family, ::combineJournal)
        .onStart { hydrate() }.flowOn(Dispatchers.Default)

    suspend fun prepare() = local.prepare()
    suspend fun addChild(nickname: String): String {
        hydrate()
        val account = family.value.state
        check(account.canWrite)
        return local.addChild(nickname, account.userId)
    }

    private suspend fun finishDeletion(ticket: AccountDeletionQueue.Ticket) {
        deletions.received(ticket)
        // A confirmed deletion can arrive after the user has logged back in.
        synchronized(updates) {
            if (family.value.state.userId == ticket.owner) {
                family.value = FamilyData(FamilyState(configured = remote.configured, pendingDeletion = true))
            }
        }
        if (remote.sessionOwner() == ticket.owner) remote.forgetSession()
        local.clearAccount(ticket.owner)
        deletions.forget(ticket, erased = true)
    }

    private suspend fun recoverDeletions() {
        for (ticket in deletions.pending()) {
            if (ticket.received || safeRunCatching { remote.deletionReceived(ticket.token) }.getOrDefault(false)) {
                finishDeletion(ticket)
            } else {
                if (!ticket.reauthenticated && remote.sessionOwner() == ticket.owner) remote.forgetSession()
                // 조회 가능 기간이 지나면 접수 여부를 추측해 기기 자료를 지우지 않는다.
                if (System.currentTimeMillis() - ticket.time >= 30L * 24 * 60 * 60 * 1000) {
                    deletions.forget(ticket)
                }
            }
        }
    }

    private suspend fun requestDeletion(before: FamilyState, close: Boolean): FamilyState {
        val owner = requireNotNull(before.userId)
        check(before.online)
        val ticket = deletions.begin(owner)
        family.value = FamilyData(FamilyState(configured = true, pendingDeletion = true))
        try {
            remote.requestDeletion(before, close, ticket.token)
        } catch (error: Exception) {
            if (error is ServiceError && error.status in 400..499 && error.status != 408) {
                deletions.forget(ticket)
                if (error.status in listOf(401, 403)) remote.forgetSession()
                family.value = FamilyData(remote.offlineAccount().copy(pendingDeletion = deletions.pending().isNotEmpty()))
                throw error
            }
            if (error is kotlinx.coroutines.CancellationException) throw error
            remote.forgetSession()
            throw ServiceError("deletion_unknown")
        }
        safeRunCatching { finishDeletion(ticket) }.getOrElse { throw ServiceError("cleanup_pending") }
        val done = FamilyState(configured = true, pendingDeletion = deletions.pending().isNotEmpty())
        family.value = FamilyData(done)
        return done
    }

    suspend fun familyAction(action: FamilyAction, shown: FamilyState = family.value.state): FamilyState = connection.withLock {
        hydrate()
        val before = family.value.state
        // 확인창이 떠 있는 동안 다른 기기에서 바뀐 가족에 예전 작업을 적용하지 않는다.
        if (action != FamilyAction.Refresh && action != FamilyAction.Logout && action != FamilyAction.ClearCode &&
            (shown.userId != before.userId || shown.familyId != before.familyId ||
                shown.scopeVersion != before.scopeVersion || shown.role != before.role)
        ) throw ServiceError("scope_changed")
        if (action is FamilyAction.DeleteAccount) return@withLock requestDeletion(before, action.close)
        // A deletion receipt belongs to this device, not to the current login.
        val pending = if (action == FamilyAction.Refresh && remote.configured) {
            recoverDeletions()
            val remaining = deletions.pending().isNotEmpty()
            // The next account lookup can fail independently of a successful receipt check.
            synchronized(updates) {
                val current = family.value
                family.value = current.copy(state = current.state.copy(pendingDeletion = remaining))
            }
            remaining
        } else before.pendingDeletion
        val signedOut = FamilyState(configured = remote.configured, pendingDeletion = pending)
        val sequence = generation.get()
        if (action == FamilyAction.ClearCode) {
            val state = before.copy(inviteCode = null)
            family.value = family.value.copy(state = state)
            return@withLock state
        }
        // 권한 변경의 응답이나 뒤이은 조회가 끊겨도 이전 가족의 자료를 다시 보여 주지 않는다.
        if (action is FamilyAction.Leave ||
            action is FamilyAction.Block || action is FamilyAction.Member ||
            action == FamilyAction.Logout || action is FamilyAction.Login
        ) {
            val cleared = if (action == FamilyAction.Logout || action is FamilyAction.Login) {
                signedOut
            } else before.offlineOnly()
            family.value = FamilyData(cleared)
        }
        try {
            val state = remote.perform(before, action).copy(pendingDeletion = pending)
            applyAccess(state)
            if (action is FamilyAction.Login) deletions.validatedLogin(requireNotNull(state.userId))
            if (action is FamilyAction.Leave) {
                local.reconcile(before.copy(online = true, familyId = null), emptyList())
            }
            update(state, sequence)
            state
        } catch (e: Exception) {
            if (e is ServiceError && (e.status == 401 || e.code in listOf("signed_out", "forbidden"))) {
                // 만료된 자격을 다음 화면 진입 때 오프라인 계정으로 다시 읽지 않는다.
                if (e.status == 401 || e.code == "signed_out" || action == FamilyAction.Refresh || action is FamilyAction.Login) {
                    remote.forgetSession()
                    family.value = FamilyData(signedOut)
                } else {
                    clearRemote()
                }
            } else if (action == FamilyAction.Refresh || action == FamilyAction.Logout) {
                clearRemote()
            }
            throw e
        }
    }

    // 권한을 받은 직후 메모리부터 제한한다. 화면 이탈로 갱신이 취소돼도 기기 상태를 함께 갱신한다.
    private suspend fun applyAccess(state: FamilyState) {
        restrictIfNeeded(state)
        if (state.userId != null && state.online) {
            withContext(NonCancellable) { remote.rememberAccess(state) }
        }
    }

    private fun restrictIfNeeded(state: FamilyState) = synchronized(updates) {
        val previous = family.value.state
        if (state.userId != previous.userId || state.familyId != previous.familyId ||
            (!state.canWrite && previous.canWrite)
        ) family.value = FamilyData(state.offlineOnly())
    }

    private suspend fun update(state: FamilyState, sequence: Long) {
        val items = remote.entries(state)
        local.reconcile(state, items) { remote.bytes(requireNotNull(state.userId), it) }
        synchronized(updates) {
            if (sequence == generation.get()) {
                family.value = FamilyData(state, items)
            } else if (state.userId != family.value.state.userId || state.familyId != family.value.state.familyId) {
                family.value = FamilyData(state.offlineOnly())
            }
        }
    }

    fun clearRemote() = synchronized(updates) {
        generation.incrementAndGet()
        val state = family.value.state
        // 보호자는 기기에 저장한 글을 오프라인에서도 작성한다. 열람만 하는 계정은 아이 목록도 비운다.
        val offline = if (state.canWrite) state.copy(
            online = false, members = emptyList(), invites = emptyList(), inviteCode = null,
            diaryCount = 0, pendingTransferTo = null
        ) else state.offlineOnly()
        family.value = FamilyData(offline)
    }

    suspend fun readPhoto(source: String): ByteArray {
        val sequence = generation.get()
        val before = family.value
        check(before.state.online && before.entries.any { it.photo == source })
        val bytes = remote.bytes(requireNotNull(before.state.userId), source)
        val after = family.value
        check(sequence == generation.get() && after.state.online && after.state.userId == before.state.userId &&
            after.state.familyId == before.state.familyId && after.entries.any { it.photo == source })
        return bytes
    }

    suspend fun readEditPhoto(entry: JournalMoment, editId: String): EditPhoto {
        fun allowed(data: FamilyData): Boolean = data.state.canWrite && entry.canEdit &&
            entry.authorId == data.state.userId && entry.familyId == data.state.familyId &&
            data.entries.any { it.key == entry.key && it.authorId == entry.authorId && it.canEdit &&
                it.remoteRevision == entry.remoteRevision && it.photo == entry.photo }
        val before = family.value
        check(allowed(before))
        val bytes = readPhoto(entry.photo)
        val after = family.value
        check(allowed(after) && before.state.scopeVersion == after.state.scopeVersion)
        return EditPhoto(entry, editId, after.state.scopeVersion, bytes)
    }

    suspend fun save(
        input: JournalInput, audience: FamilyState, prepared: EditPhoto? = null
    ): Boolean = withContext(Dispatchers.IO) {
        hydrate()
        val current = family.value.state
        check(current.userId == audience.userId)
        if (input.shared || input.original?.familyId != null) checkScope(current, audience)
        val downloaded = when {
            !input.photo.startsWith("family:") -> null
            prepared?.matches(input, current) == true -> prepared.bytes
            !current.online -> throw ServiceError("edit_photo_unavailable")
            else -> readPhoto(input.photo)
        }
        val entry = local.save(input, current, downloaded)
        sendIfConfirmed(entry, audience)
    }

    suspend fun delete(entry: JournalMoment, audience: FamilyState): Boolean {
        hydrate()
        val state = family.value.state
        check(entry.canEdit && state.canWrite)
        check(entry.authorId == null || state.userId == entry.authorId)
        if (entry.familyId != null) {
            checkScope(state, audience)
            check(entry.authorId == state.userId && entry.familyId == state.familyId)
        }
        if (entry.remoteRevision == null) {
            local.remove(entry)
            return true
        }
        // 삭제 요청은 원격 사진을 다시 내려받지 않는다.
        val photo = entry.photo.takeUnless { it.startsWith("family:") }.orEmpty()
        val request = JournalInput(entry.date, entry.text, photo, entry.children.map { it.id }, true, entry)
        val pending = local.save(request, state, deleting = true)
        return sendIfConfirmed(pending, audience)
    }

    suspend fun withdraw(entry: JournalMoment, audience: FamilyState): Boolean {
        hydrate()
        checkScope(family.value.state, audience)
        check(entry.authorId == audience.userId && entry.familyId == audience.familyId)
        val pending = local.withdraw(entry)
        return sendIfConfirmed(pending, audience)
    }

    private fun checkScope(live: FamilyState, confirmed: FamilyState) {
        if (live.userId != confirmed.userId || live.familyId != confirmed.familyId ||
            live.scopeVersion != confirmed.scopeVersion || !live.canWrite
        ) throw ServiceError("scope_changed")
    }

    private suspend fun sendIfConfirmed(entry: JournalMoment, audience: FamilyState): Boolean {
        if (entry.sync == SyncState.PRIVATE) return true
        if (!audience.online) return false
        // 이미 기기에 저장했다. 전송 실패를 저장 실패로 취급하면 사용자가 같은 일기를 두 번 쓸 수 있다.
        return safeRunCatching { publish(entry, audience) }.isSuccess
    }

    suspend fun publish(entry: JournalMoment, confirmed: FamilyState) = connection.withLock {
        val sequence = generation.get()
        val pendingDeletion = family.value.state.pendingDeletion
        val revision = local.withPending(entry) { current ->
            val live = remote.state().copy(pendingDeletion = pendingDeletion)
            applyAccess(live)
            checkScope(live, confirmed)
            check(live.userId == current.authorId && live.familyId == current.familyId)
            remote.send(local.markSending(current), live)
        }
        local.acknowledge(entry, revision)
        safeRunCatching {
            val updated = remote.state().copy(pendingDeletion = pendingDeletion)
            applyAccess(updated)
            update(updated, sequence)
        }.onFailure { clearRemote() }
        Unit
    }

    suspend fun resolve(entry: JournalMoment, latest: JournalMoment?, keepDevice: Boolean) {
        val state = family.value.state
        check(state.canWrite && state.online && entry.familyId == state.familyId && entry.authorId == state.userId)
        check(family.value.entries.find { it.key == entry.key } == latest)
        if (!keepDevice) {
            if (latest == null) local.remove(entry)
            else local.adoptVersion(entry, latest) { readPhoto(it) }
            return
        }
        if (latest == null) {
            // 다른 기기에서 지운 식별자는 서버에 다시 만들 수 없다.
            local.detach(entry)
            return
        }
        check(latest.authorId == entry.authorId && latest.canEdit)
        if (entry.sync == SyncState.WITHDRAW_PENDING) {
            val pending = local.rebaseWithdrawal(entry, requireNotNull(latest.remoteRevision))
            publish(pending, state)
            return
        }
        val rebased = entry.copy(remoteRevision = latest.remoteRevision, canEdit = true,
            serverPhoto = entry.serverPhoto?.takeIf { it == latest.serverPhoto })
        val change = JournalInput(
            entry.date, entry.text, entry.photo, entry.children.map { it.id },
            entry.sync != SyncState.PRIVATE_PENDING, rebased
        )
        val saved = local.save(change, state, deleting = entry.sync == SyncState.DELETE_PENDING)
        publish(saved, state)
    }

    suspend fun hidden(entry: JournalMoment, hidden: Boolean) {
        val current = family.value.state
        check(entry.authorId == null || current.userId == entry.authorId || entry.sync == SyncState.SHARED)
        if (entry.remoteRevision != null) {
            check(current.online && current.familyId == entry.familyId)
            remote.hide(requireNotNull(current.userId), requireNotNull(entry.stableId), hidden)
            family.value = family.value.copy(entries = family.value.entries.map {
                if (it.key == entry.key) it.copy(hidden = hidden) else it
            })
        }
        if (entry.localId != null) local.hide(entry, hidden)
    }
}
