package com.jg.childmomentsnap.feature.home.journal

import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.journal.DraftService
import com.jg.childmomentsnap.core.data.journal.EditPhoto
import com.jg.childmomentsnap.core.data.journal.JournalService
import com.jg.childmomentsnap.core.data.journal.JournalView
import com.jg.childmomentsnap.core.model.DeviceDiaryChoice
import com.jg.childmomentsnap.core.model.DraftStatus
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.FamilyState
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.OldDraft
import com.jg.childmomentsnap.core.ui.component.home.MomentsTab
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

@HiltViewModel
internal class JournalViewModel @Inject constructor(
    private val service: JournalService,
    private val drafts: DraftService,
    state: SavedStateHandle,
    @ApplicationContext context: Context
) : ViewModel() {
    private val recovery = JournalRecovery(context.cacheDir)
    private var pending = state.remove<Bundle>("writing")
    var journal by mutableStateOf(JournalView())
        private set
    var loaded by mutableStateOf(false)
        private set
    var loadError by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var generating by mutableStateOf(false)
        private set
    var quota by mutableStateOf(DraftStatus())
        private set
    var editor by mutableStateOf<JournalEditor?>(null)
        private set
    var accountOverlay by mutableStateOf(false)
    var selected by mutableStateOf(MomentsTab.DIARY)
    var day by mutableStateOf(pending?.takeIf { it.containsKey("day") }?.let { LocalDate.ofEpochDay(it.getLong("day")) }
        ?: LocalDate.now())
    var month by mutableStateOf(YearMonth.now())
    var childId by mutableStateOf<String?>(null)
    var detail by mutableStateOf<String?>(null)
    var feedback by mutableStateOf<String?>(null)
    private var editPhoto: EditPhoto? = null
    private var cameraCopy: java.io.File? = null
    private val suspendedEditors = mutableMapOf<String, Pair<JournalEditor, java.io.File?>>()
    private var forgettingAccount: String? = null
    private var generation: Job? = null
    private var loading: Job? = null
    private var refresh: Job? = null
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()
    val welcome get() = journal.localChildren.isEmpty() && journal.entries.isEmpty() &&
        journal.drafts.isEmpty() && journal.undated.isEmpty() && journal.family.familyId == null &&
        journal.family.userId == null

    init {
        pending = pending?.takeIf { it.containsKey("save") }
        state.setSavedStateProvider("writing") {
            val current = editor
            val saved = if (current != null) {
                safeRunCatching {
                    recovery.snapshot(current, journal.family.userId, journal.family.familyId, cameraCopy)
                }.getOrElse { Bundle() }
            } else pending ?: Bundle()
            saved.apply { putLong("day", day.toEpochDay()) }
        }
        observe()
    }

    private fun resumeWriting(updated: JournalView) {
        val saved = pending ?: return
        val family = updated.family
        if (saved.getString("owner") == family.userId && saved.getString("family") != null &&
            family.familyId == null && !family.online) return
        pending = null
        if (editor != null) return
        val prior = recovery.restore(saved, updated)
        if (prior != null) {
            editor = prior.first
            camera(prior.second)
            day = prior.first.date
            month = YearMonth.from(day)
        } else if (saved.getString("owner") == family.userId) {
            notify("작성하던 내용을 열지 못했어요. 일기와 가족 권한을 다시 확인해 주세요.")
        }
    }

    fun observe() {
        if (loading?.isActive == true) return
        loadError = false
        loading = viewModelScope.launch {
            service.content.catch { loadError = true }.collect { updated ->
                if (journal.family.userId != updated.family.userId || journal.family.familyId != updated.family.familyId ||
                    journal.family.scopeVersion != updated.family.scopeVersion || !updated.family.canWrite
                ) editPhoto = null
                if (journal.family.userId != updated.family.userId) {
                    quota = DraftStatus(pendingRevocation = updated.family.userId?.let(drafts::pending) == true)
                    cancelGeneration()
                    val previous = journal.family.userId
                    if (previous != null) {
                        // 재인증 동안만 메모리에 보관한다. 다른 계정에 전사문이나 촬영본을 노출하지 않는다.
                        editor?.takeIf { previous != forgettingAccount }?.let {
                            suspendedEditors.put(previous, it.copy(confirmed = false, consent = null) to cameraCopy)
                                ?.second?.delete()
                            cameraCopy = null
                        }
                        forgettingAccount = null
                        editor = null
                        camera(null)
                        detail = null
                        feedback = null
                        childId = null
                    } else {
                        editor = editor?.copy(consent = null, confirmed = false)
                    }
                }
                // 세션 복원과 가족 조회가 따로 도착할 수 있다. 같은 작성자가 권한까지 확인한 뒤에만 복원한다.
                if (editor == null && updated.family.online && updated.family.canWrite) {
                    updated.family.userId?.let { suspendedEditors.remove(it) }?.let { (draft, file) ->
                        camera(file)
                        editor = draft
                        feedback = "다시 로그인했어요. 작성하던 일기와 공개 범위를 확인해 주세요."
                    }
                }
                journal = updated
                resumeWriting(updated)
                if (updated.filters.none { it.id == childId }) childId = null
                loaded = true
            }
        }
        viewModelScope.launch {
            safeRunCatching { service.prepare() }.onSuccess { errors ->
                if (errors.isNotEmpty()) notify("일부 사진을 열지 못했어요. 일기를 열어 사진을 다시 연결해 주세요.")
            }
        }
    }

    fun notify(text: String) { notices.trySend(text) }

    fun resume() {
        if (busy || refresh?.isActive == true) return
        refresh = viewModelScope.launch {
            safeRunCatching { service.familyAction(FamilyAction.Refresh) }
                .onSuccess { checkQuota(it) }
        }
    }

    fun background() {
        refresh?.cancel()
        service.clearRemote()
    }

    private suspend fun checkQuota(state: FamilyState) {
        val id = state.userId
        val local = DraftStatus(pendingRevocation = id != null && drafts.pending(id))
        val available = if (id != null && state.name != null && state.online) {
            safeRunCatching { drafts.status(id) }.getOrDefault(local)
        } else local
        if (journal.family.userId == id || id == null) {
            if (available.policyVersion != quota.policyVersion) {
                editor = editor?.copy(consent = null, confirmed = false)
            }
            quota = available
        }
    }

    private fun runOnce(action: suspend () -> Unit) {
        if (busy || generating) return
        busy = true
        feedback = null
        viewModelScope.launch {
            try {
                safeRunCatching { action() }.onFailure { error ->
                    val message = journalMessage(error)
                    if (editor != null && !accountOverlay) feedback = message else notify(message)
                }
            } finally {
                busy = false
            }
        }
    }

    fun family(action: FamilyAction, shown: FamilyState = journal.family) = runOnce {
        if (action == FamilyAction.Logout || action is FamilyAction.DeleteAccount) {
            forgettingAccount = journal.family.userId
            forgettingAccount?.let { suspendedEditors.remove(it)?.second?.delete() }
        }
        val state = try {
            service.familyAction(action, shown)
        } catch (error: Exception) {
            forgettingAccount = null
            throw error
        }
        when (action) {
            is FamilyAction.DeleteAccount -> notify("계정 삭제를 요청하고 이 기기에서 해당 계정의 일기를 지웠어요.")
            is FamilyAction.Report -> notify("신고를 접수했어요.")
            is FamilyAction.Leave -> notify("가족 공간과 연결을 해제했어요.")
            is FamilyAction.Logout -> notify("로그아웃했어요.")
            is FamilyAction.Accept -> notify("수락했어요. 가족 관리자가 승인하면 일기를 볼 수 있어요.")
            is FamilyAction.Register -> notify("계정 설정을 저장했어요.")
            else -> Unit
        }
        if (action != FamilyAction.ClearCode) checkQuota(state)
    }

    fun addChild(name: String) = runOnce {
        val id = service.addChild(name)
        val current = editor
        if (current != null && !current.shared) editor = current.copy(selected = current.selected + id)
        if (current == null && selected == MomentsTab.FAMILY) notify("아이 별명을 저장했어요.")
    }

    fun start(direct: Boolean = false, entry: JournalMoment? = null, draft: OldDraft? = null) {
        if (busy || !journal.family.canWrite || entry?.canEdit == false) return
        feedback = null
        pending = null
        editPhoto = null
        editor = JournalEditor.start(day, journal.localChildren, childId, direct, entry, draft)
    }

    fun edit(value: JournalEditor) {
        if (!busy && !generating && value.saveId == editor?.saveId) {
            feedback = null
            if (value.photoRevision != editor?.photoRevision) editPhoto = null
            editor = value
        }
    }

    fun photoResult(owner: String?, source: String, file: java.io.File?) {
        val current = editor
        if (current == null || current.saveId != owner || busy || generating) {
            file?.delete()
            return
        }
        edit(current.changePhoto(source))
        camera(file)
    }

    fun camera(file: java.io.File?) {
        if (file != cameraCopy) cameraCopy?.delete()
        cameraCopy = file
    }

    override fun onCleared() {
        editPhoto = null
        recovery.discard()
        camera(null)
        suspendedEditors.values.forEach { it.second?.delete() }
        suspendedEditors.clear()
    }

    fun closeEditor() {
        if (busy) return
        cancelGeneration()
        recovery.discard()
        camera(null)
        editPhoto = null
        editor = null
        feedback = null
    }

    fun save(audience: FamilyState, choice: DeviceDiaryChoice? = null) {
        val current = editor ?: return
        current.validation?.let { feedback = it; return }
        runOnce {
            val sent = service.save(current.input(choice), audience, editPhoto)
            editPhoto = null
            day = current.date
            month = YearMonth.from(day)
            childId = childId?.takeIf { it in current.selected }
            selected = MomentsTab.DIARY
            recovery.discard()
            camera(null)
            editor = null
            detail = null
            notify(when {
                sent -> "일기를 저장했어요."
                audience.online -> "기기에 저장했어요. 가족 일기에 반영됐는지 확인해 주세요."
                current.original?.remoteRevision != null -> "변경 대기 중이에요. 가족에게 이전 글과 사진이 보여요."
                else -> "공유 대기 중이에요. 연결 후 공개 대상을 확인해 주세요."
            })
        }
    }

    fun delete(entry: JournalMoment, audience: FamilyState) = runOnce {
        val done = service.delete(entry, audience)
        detail = null
        notify(if (done) "일기를 삭제했어요." else "삭제 대기 중이에요. 가족에게 이전 글이 보여요.")
    }

    fun withdraw(entry: JournalMoment, audience: FamilyState) = runOnce {
        val done = service.withdraw(entry, audience)
        detail = null
        notify(if (done) "공유를 취소하고 기기에만 남겼어요." else "공유 취소 대기 중이에요. 가족에게 보일 수 있어요.")
    }

    fun publish(entry: JournalMoment, audience: FamilyState) = runOnce {
        try {
            service.publish(entry, audience)
            detail = null
            notify("가족 일기에 반영했어요.")
        } catch (e: ServiceError) {
            safeRunCatching { service.familyAction(FamilyAction.Refresh) }
            throw e
        }
    }

    fun resolve(entry: JournalMoment, latest: JournalMoment?, keep: Boolean) = runOnce {
        service.resolve(entry, latest, keep)
        detail = null
    }

    fun hidden(key: String, hidden: Boolean) {
        val entry = journal.entries.find { it.key == key } ?: return
        runOnce {
            service.hidden(entry, hidden)
            if (hidden && selected == MomentsTab.MONTH && detail == key) detail = null
            notify(if (hidden) "내 돌아보기에서 숨겼어요." else "돌아보기에 다시 표시해요.")
        }
    }

    suspend fun photo(path: String) = service.readPhoto(path)

    suspend fun editorPhoto(path: String): ByteArray {
        val current = checkNotNull(editor)
        val original = checkNotNull(current.original)
        check(path == original.photo && path == current.photo)
        editPhoto?.let { return it.bytes }
        val loaded = service.readEditPhoto(original, current.saveId)
        val active = editor
        check(active?.saveId == current.saveId && active.photoRevision == current.photoRevision)
        editPhoto = loaded
        return loaded.bytes
    }

    fun generate() {
        val current = editor ?: return
        val user = journal.family.userId ?: return
        if (busy || generating || !journal.family.canWrite || !journal.family.online) return
        // 체크는 한 번의 요청에만 사용한다. 재시도는 최신 서버 동의 상태를 다시 확인한다.
        editor = current.copy(consent = null)
        generating = true
        feedback = null
        generation = viewModelScope.launch {
            try {
                safeRunCatching {
                    drafts.generate(user, quota, current.confirmed, current.agreed(user, quota), current.photo,
                        current.transcript, current.requestId)
                }.onSuccess { result ->
                    if (journal.family.userId == user && editor?.saveId == current.saveId) {
                        editor = current.copy(generated = result.text, suggestion = result.text,
                            proposalId = result.requestId, consent = null)
                        quota = result.status
                        viewModelScope.launch {
                            safeRunCatching { drafts.acknowledge(user, result) }
                                .onSuccess { received ->
                                    if (journal.family.userId == user && !drafts.pending(user)) quota = received
                                }
                                .onFailure {
                                    notify("초안은 받았어요. 남은 횟수는 다시 연결한 뒤 확인해 주세요.")
                                }
                        }
                    }
                }.onFailure { error ->
                    feedback = journalMessage(error)
                    if (error is ServiceError && error.code in setOf("CANCELLED", "ALREADY_COMPLETED")) {
                        editor = current.copy(requestId = UUID.randomUUID().toString(), consent = null)
                    }
                    checkQuota(journal.family)
                }
            } finally {
                generating = false
            }
        }
    }

    fun cancelGeneration() {
        if (!generating) return
        generation?.cancel()
        editor = editor?.copy(requestId = UUID.randomUUID().toString())
        feedback = "초안 만들기를 취소했어요. 원문은 그대로예요."
    }

    fun report(reason: String) {
        val user = journal.family.userId ?: return
        val request = editor?.proposalId ?: return
        runOnce {
            drafts.report(user, request, reason)
            notify("AI 제안을 신고했어요.")
        }
    }

    fun revoke() {
        val user = journal.family.userId ?: return
        runOnce {
            editor = editor?.copy(consent = null, confirmed = false)
            quota = quota.copy(consented = false)
            safeRunCatching { drafts.revoke(user) }.fold(
                onSuccess = {
                    quota = quota.copy(pendingRevocation = false)
                    notify("AI 전송 동의를 철회했어요.")
                },
                onFailure = {
                    quota = quota.copy(pendingRevocation = drafts.pending(user))
                    notify("이 기기에서 전송을 중지했어요. 연결 후 서버에서도 철회해 주세요.")
                }
            )
        }
    }
}
