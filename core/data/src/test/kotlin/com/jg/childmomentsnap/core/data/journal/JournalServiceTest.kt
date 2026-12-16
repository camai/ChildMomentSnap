package com.jg.childmomentsnap.core.data.journal

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.core.data.cloud.FamilyRemote
import com.jg.childmomentsnap.core.data.cloud.MomentsCloud
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.cloud.ServiceSettings
import com.jg.childmomentsnap.core.data.cloud.Session
import com.jg.childmomentsnap.core.data.cloud.SessionVault
import com.jg.childmomentsnap.core.data.cloud.requestId
import com.jg.childmomentsnap.core.data.photo.DiaryPhotoStore
import com.jg.childmomentsnap.core.data.photo.ShareableJpeg
import com.jg.childmomentsnap.core.model.DeviceDiaryChoice
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.JournalInput
import com.jg.childmomentsnap.core.model.JournalMoment
import com.jg.childmomentsnap.core.model.SyncState
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Room과 앱의 실제 저장 경로를 사용하고 HTTP 응답만 기기 안에서 제공한다. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class JournalServiceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, DiaryDatabase::class.java)
        .allowMainThreadQueries().build()
    private val local = JournalLocal(database, DiaryPhotoStore(context, database))
    private val day = LocalDate.of(2024, 2, 29)
    @Volatile private var onSessionWrite: ((Session?) -> Unit)? = null
    private val vault = object : SessionVault {
        @Volatile private var session: Session? = Session("writer", "session", "refresh", Long.MAX_VALUE)
        override fun read() = session
        override fun store(session: Session?) {
            this.session = session
            onSessionWrite?.invoke(session)
        }
    }
    private val requests = CopyOnWriteArrayList<Pair<String, JSONObject>>()
    private val saves get() = requests.filter { it.first == "family_save" }.map { it.second }
    @Volatile private var scope = 1L
    @Volatile private var role = "guardian"
    @Volatile private var remoteEntry: JSONObject? = null
    @Volatile private var rejectSession = false
    @Volatile private var failWrite = false
    @Volatile private var failRead = false
    @Volatile private var failListing = false
    @Volatile private var acceptedDeletion = false

    private fun stateReply(): JSONObject = JSONObject()
        .put("user_id", vault.read()?.userId ?: "writer")
        .put("profile", JSONObject().put("display_name", "보호자"))
        .put("role", role).put("family_id", "family").put("scope_version", scope)
        .put("diary_count", if (remoteEntry == null) 0 else 1)
        .put("members", JSONArray()).put("invites", JSONArray())
        .put("children", JSONArray()
            .put(JSONObject().put("id", "a").put("nickname", "별이"))
            .put(JSONObject().put("id", "b").put("nickname", "달이")))

    private fun record(key: String, text: String, revision: Long, writer: String = "writer") =
        JSONObject().put("id", key).put("author_id", writer).put("author_name", "작성자")
            .put("recorded_on", day.toString()).put("created_at_millis", 1709251200000L)
            .put("child_ids", JSONArray(listOf("a", "b"))).put("content", text)
            .put("hidden", false).put("revision", revision)

    // Never call chain.proceed. The test must not reach the network or use real credentials.
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val operation = request.url.pathSegments.last()
        val input = Buffer().let { buffer ->
            request.body?.writeTo(buffer)
            JSONObject(buffer.readUtf8().ifEmpty { "{}" })
        }
        requests += operation to input
        val response = if (rejectSession) {
            JSONObject().put("message", "signed_out")
        } else when (operation) {
            "token" -> JSONObject().put("user", JSONObject().put("id", "writer"))
                .put("access_token", "renewed").put("refresh_token", "renewed-refresh")
                .put("expires_at", Long.MAX_VALUE)
            "family_state" -> if (failRead) throw IOException("No response") else stateReply()
            "family_leave", "family_block" -> {
                failRead = true
                JSONObject()
            }
            "family_delete" -> {
                remoteEntry = null
                JSONObject().put("id", input.getString("p_id")).put("deleted", true)
                    .put("revision", input.getLong("p_revision") + 1)
            }
            "family_diaries" -> if (failListing) throw IOException("Dropped listing") else JSONArray(listOfNotNull(remoteEntry))
            "family_save" -> {
                if (failWrite) throw IOException("Offline")
                JSONObject().put("id", input.getString("p_id")).put("deleted", false)
                    .put("revision", input.getLong("p_revision") + 1)
            }
            "family_request_deletion" -> if (failWrite) throw IOException("lost reply") else
                JSONObject().put("status", "requested")
            "family_deletion_received" -> JSONObject().put("received", acceptedDeletion)
            "family_hide", "logout" -> JSONObject()
            "family_withdraw" -> {
                if (failWrite) throw IOException("Offline")
                remoteEntry = null
                JSONObject().put("id", input.getString("p_id")).put("deleted", true).put("revision", 2)
            }
            else -> throw IOException("Unexpected operation")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .message("Fixture").code(if (rejectSession) 401 else 200)
            .body(response.toString().toResponseBody()).build()
    }.build()

    private fun createService(configured: Boolean): JournalService {
        val settings = if (configured) ServiceSettings("https://journal.invalid", "sb_publishable_test", false)
        else ServiceSettings("", "", false)
        return JournalService(local, FamilyRemote(MomentsCloud(settings, vault, client), ShareableJpeg(context)),
            AccountDeletionQueue(context, settings))
    }

    private val service = createService(true)
    private suspend fun refresh() = service.familyAction(FamilyAction.Refresh)
    private fun shared(text: String, original: JournalMoment? = null) =
        JournalInput(day, text, "", listOf("a", "b"), true, original)

    @After
    fun close() {
        database.close()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    @Test
    fun unconfiguredAppWritesReadsHidesAndDeletesWithoutTouchingNetwork() = runBlocking {
        val offline = createService(false)
        assertTrue(offline.prepare().isEmpty())
        val account = offline.familyAction(FamilyAction.Refresh)
        assertFalse(account.configured)
        assertNull(account.userId)
        val child = offline.addChild("혼자 기록")
        val input = JournalInput(day, "가입 없이 저장", "", listOf(child), false)
        assertTrue(offline.save(input, account))
        val entry = offline.content.first().entries.single()
        assertEquals(input.text, entry.text)
        assertEquals(day, entry.date)
        offline.hidden(entry, true)
        assertTrue(offline.content.first().entries.single().hidden)
        offline.hidden(entry, false)
        assertFalse(offline.content.first().entries.single().hidden)
        assertTrue(offline.delete(entry, account))
        assertTrue(offline.content.first().entries.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun reconnectOnlyReadsAndAudienceChangesRequireConfirmationBeforeSending() = runBlocking {
        val before = refresh()
        service.clearRemote()
        val offline = service.content.first().family
        val input = shared("가족에게 보여 줄 글")
        requests.clear()
        assertFalse(service.save(input, offline))
        assertTrue(requests.isEmpty())
        val pending = service.content.first().entries.single()
        assertEquals(SyncState.SHARE_PENDING, pending.sync)
        scope++
        val after = refresh()
        assertEquals(pending, service.content.first().entries.single())
        assertEquals(listOf("family_state", "family_diaries"), requests.map { it.first })
        assertEquals("scope_changed", expect<ServiceError> { service.publish(pending, before) }.code)
        assertTrue(saves.isEmpty())

        remoteEntry = record(pending.key, pending.text, 1)
        service.publish(pending, after)
        val sent = saves.single()
        assertEquals(pending.key, sent.getString("p_id"))
        assertEquals(requestId(pending), sent.getString("p_request_id"))
        assertEquals(scope, sent.getLong("p_scope_version"))
        assertEquals(day.toString(), sent.getString("p_recorded_on"))
        assertEquals(2, sent.getJSONArray("p_child_ids").length())
        val published = service.content.first().entries.single()
        assertEquals(SyncState.SHARED, published.sync)
        assertEquals(1L, published.remoteRevision)
        assertEquals(2, published.children.size)
        service.hidden(published, true)
        assertTrue(service.content.first().entries.single().hidden)
        assertTrue(requests.last().second.getBoolean("p_hidden"))
    }

    @Test
    fun failedSendKeepsOneDraftAndRetryReusesRequestIdentity() = runBlocking {
        val live = refresh()
        val input = shared("한 번만 공개")
        failWrite = true
        assertFalse(service.save(input, live))
        val pending = service.content.first().entries.single()
        assertEquals(SyncState.SHARE_UNCERTAIN, pending.sync)
        assertEquals(input.id, pending.key)
        failWrite = false
        remoteEntry = record(input.id, input.text, 1)
        service.publish(pending, live)
        assertEquals(2, saves.size)
        assertEquals(saves.first().getString("p_request_id"), saves.last().getString("p_request_id"))
        assertEquals(SyncState.SHARED, service.content.first().entries.single().sync)
        expect<IllegalStateException> { service.publish(pending, live) }
        assertEquals(2, saves.size)
    }

    @Test
    fun obsoletePublishCallbackCannotResurrectDeletedOrPrivateEntries() = runBlocking {
        val live = refresh()
        service.clearRemote()
        val offline = service.content.first().family
        val child = service.addChild("내 기록")
        assertFalse(service.save(shared("삭제 예정"), offline))
        val deleted = service.content.first().entries.single()
        assertTrue(service.delete(deleted, offline))
        expect<IllegalStateException> { service.publish(deleted, live) }
        assertFalse(service.save(shared("공유 취소 예정"), offline))
        val old = service.content.first().entries.single()
        val change = JournalInput(day, "비공개 수정본", "", listOf(child), false, old)
        assertTrue(service.save(change, offline))
        expect<IllegalStateException> { service.publish(old, live) }
        val only = service.content.first().entries.single()
        assertEquals(SyncState.PRIVATE, only.sync)
        assertEquals(change.text, only.text)
        assertTrue(saves.isEmpty())
    }

    @Test
    fun viewerAndOtherGuardiansCannotEditAnotherAuthorsEntry() = runBlocking {
        remoteEntry = record("remote", "다른 보호자의 글", 2, writer = "other")
        for (assigned in listOf("viewer", "guardian", "admin")) {
            role = assigned
            val current = refresh()
            val entry = service.content.first().entries.single()
            assertFalse(entry.canEdit)
            expect<IllegalStateException> { service.delete(entry, current) }
            if (assigned == "viewer") {
                expect<ServiceError> { service.save(shared("추가"), current) }
            } else {
                expect<IllegalStateException> { service.save(shared("수정", entry), current) }
                val forged = entry.copy(canEdit = true)
                expect<IllegalStateException> { service.save(shared("수정", forged), current) }
                expect<IllegalStateException> { service.delete(forged, current) }
            }
        }
        assertTrue(requests.all { it.first in setOf("family_state", "family_diaries") })
        assertTrue(local.content.first().entries.isEmpty())
    }

    @Test
    fun switchingAccountsOrLosingSessionRemovesOtherAuthorsAndPendingChangesFromView() = runBlocking {
        remoteEntry = record("remote", "보호자 글", 1, writer = "other")
            .put("photo_path", "protected-image")
        refresh()
        val remote = service.content.first().entries.single()
        service.clearRemote()
        val offline = service.content.first().family
        assertFalse(service.save(shared("전송 전 원문"), offline))
        val pending = service.content.first().entries.single()
        assertEquals("writer", pending.authorId)
        expect<IllegalStateException> { service.readPhoto(remote.photo) }

        vault.store(Session("other", "another-session", "refresh", Long.MAX_VALUE))
        refresh()
        val otherAccount = service.content.first()
        assertEquals("other", otherAccount.family.userId)
        assertEquals("remote", otherAccount.entries.single().key)
        assertTrue(otherAccount.conflicts.isEmpty())
        assertEquals(pending, local.content.first().entries.single())
        rejectSession = true
        assertEquals(401, expect<ServiceError> { refresh() }.status)
        val signedOut = service.content.first()
        assertNull(signedOut.family.userId)
        assertTrue(signedOut.entries.isEmpty())
        expect<IllegalStateException> { service.readPhoto(remote.photo) }
        assertTrue(saves.isEmpty())
    }

    @Test
    fun versionConflictPreservesBothTextsAndRebasesOnlyAfterExplicitChoice() = runBlocking {
        val member = refresh()
        val pending = local.save(shared("원래 글"), member)
        local.acknowledge(pending, 1)
        val original = local.content.first().entries.single()
        val device = local.save(shared("기기 수정본", original), member)
        remoteEntry = record(device.key, "다른 기기 수정본", 2)
        refresh()
        val conflict = service.content.first()
        val latest = checkNotNull(conflict.conflicts[device.key])
        assertEquals("다른 기기 수정본", latest.text)
        assertEquals(device, conflict.entries.single())
        assertTrue(saves.isEmpty())
        expect<IllegalStateException> { service.resolve(device, latest.copy(remoteRevision = 1), true) }
        assertTrue(saves.isEmpty())
        remoteEntry = record(device.key, device.text, 3)
        service.resolve(device, latest, keepDevice = true)
        assertEquals(2L, saves.single().getLong("p_revision"))
        assertEquals(device.text, saves.single().getString("p_content"))
        val resolved = service.content.first()
        assertTrue(resolved.conflicts.isEmpty())
        assertEquals(3L, resolved.entries.single().remoteRevision)
        assertEquals(SyncState.SHARED, resolved.entries.single().sync)
    }

    @Test
    fun choosingTheFamilyVersionReplacesTheUnsentEditInPlaceWithoutWritingToTheServer() = runBlocking {
        val member = refresh()
        val pending = local.save(shared("처음 글"), member)
        local.acknowledge(pending, 1)
        val original = local.content.first().entries.single()
        val edited = local.save(shared("보내지 않은 수정본", original), member)
        remoteEntry = record(edited.key, "가족이 보는 최신 글", 2)
        refresh()
        val latest = checkNotNull(service.content.first().conflicts[edited.key])
        service.resolve(edited, latest, keepDevice = false)
        val adopted = local.content.first().entries.single()
        assertEquals(edited.localId, adopted.localId)
        assertEquals(latest.text, adopted.text)
        assertEquals(SyncState.SHARED, adopted.sync)
        val view = service.content.first()
        assertEquals(latest.text, view.entries.single().text)
        assertTrue(view.conflicts.isEmpty())
        assertTrue(saves.isEmpty())
    }

    @Test
    fun remoteDeletionCanOnlyBeKeptAsANewUnclassifiedPrivateCopy() = runBlocking {
        val member = refresh()
        val pending = local.save(shared("원문"), member)
        local.acknowledge(pending, 1)
        val original = local.content.first().entries.single()
        val device = local.save(shared("기기 수정본", original), member)
        refresh()
        val conflict = service.content.first()
        assertTrue(conflict.conflicts.containsKey(device.key))
        assertNull(conflict.conflicts[device.key])
        service.resolve(device, null, keepDevice = true)
        val retained = service.content.first().entries.single()
        assertEquals(device.text, retained.text)
        assertNotEquals(device.key, retained.key)
        assertEquals("writer", retained.authorId)
        assertNull(retained.familyId)
        assertTrue(retained.children.isEmpty())
        assertEquals(SyncState.PRIVATE, retained.sync)
        expect<IllegalStateException> { service.publish(device, member) }
        assertTrue(saves.isEmpty())
    }

    @Test
    fun combiningEntriesUsesNewestSharedVersionAndKeepsHiddenStateWithoutDuplicates() = runBlocking {
        val member = refresh()
        val pending = local.save(shared("처음"), member)
        local.acknowledge(pending, 1)
        val records = local.content.first()
        val device = records.entries.single()
        val live = device.copy(localId = null, hidden = true, author = "가족이 보는 이름")
        val merged = combineJournal(records, FamilyData(member, listOf(live)))
        assertTrue(merged.entries.single().hidden)
        assertEquals(device.localId, merged.entries.single().localId)
        assertEquals(live.author, merged.entries.single().author)
        val newer = live.copy(remoteRevision = 2, text = "서버에서 수정")
        assertEquals(listOf(newer.copy(localId = device.localId)), combineJournal(records, FamilyData(member, listOf(newer))).entries)
        assertTrue(combineJournal(records, FamilyData(member)).entries.isEmpty())
        val offline = FamilyData(member.copy(online = false))
        assertEquals(listOf(device), combineJournal(records, offline).entries)
        assertTrue(combineJournal(records, FamilyData(member.copy(userId = "other"))).entries.isEmpty())
        assertTrue(combineJournal(records, FamilyData(member.copy(familyId = "other"))).entries.isEmpty())
    }

    @Test
    fun lostShareResponseCanBeWithdrawnEvenAfterAnotherReadOrRestart() = runBlocking {
        val state = refresh()
        failWrite = true
        assertFalse(service.save(shared("누가 보는지 확인"), state))
        val uncertain = service.content.first().entries.single()
        assertFalse(uncertain.canEdit)
        assertEquals(SyncState.SHARE_UNCERTAIN, uncertain.sync)
        assertFalse(service.withdraw(uncertain, state))
        val pending = service.content.first().entries.single()
        assertEquals(SyncState.WITHDRAW_PENDING, pending.sync)
        assertNotEquals(uncertain.mutationId, pending.mutationId)
        val next = createService(true)
        val offline = next.content.first()
        assertEquals(pending.key, offline.entries.single().key)
        assertFalse(offline.entries.single().canEdit)
        failWrite = false
        remoteEntry = record(pending.key, pending.text, 1)
        val reloaded = next.familyAction(FamilyAction.Refresh)
        assertTrue(next.content.first().conflicts.isEmpty())
        next.publish(pending, reloaded)
        val result = next.content.first().entries.single()
        assertEquals(SyncState.PRIVATE, result.sync)
        assertEquals(uncertain.text, result.text)
        assertTrue(result.children.isEmpty())
        assertNull(result.familyId)
        assertEquals(1, saves.size)
        val requestsToWithdraw = requests.filter { it.first == "family_withdraw" }
        assertEquals(2, requestsToWithdraw.size)
        assertTrue(requestsToWithdraw.all { it.second.getString("p_request_id") == pending.mutationId })
    }

    @Test
    fun samePhoneHidesPrivateChildrenFromOtherAccountsAndDeletesOnlyConfirmedOwnersRecords() = runBlocking {
        val guestChild = local.addChild("가입 전")
        val guest = local.save(JournalInput(day, "예전 글", "", listOf(guestChild), false),
            com.jg.childmomentsnap.core.model.FamilyState())
        val writer = refresh()
        val child = service.addChild("같은 별명")
        val first = JournalInput(day, "첫 계정 개인 글", "", listOf(child), false)
        assertTrue(service.save(first, writer))
        assertEquals(setOf(child, guestChild), service.content.first().localChildren.map { it.id }.toSet())
        vault.store(Session("other", "other-session", "refresh", Long.MAX_VALUE))
        val other = refresh()
        val changed = service.content.first()
        assertEquals(guestChild, changed.localChildren.single().id)
        assertEquals(guest.key, changed.entries.single().key)
        expect<IllegalStateException> { service.save(first, writer) }
        expect<IllegalArgumentException> { service.save(first, other) }
        val otherChild = service.addChild("같은 별명")
        val second = JournalInput(day, "다른 계정", "", listOf(otherChild), false)
        assertTrue(service.save(second, other))
        service.familyAction(FamilyAction.DeleteAccount(false))
        assertNull(vault.read())
        assertEquals(guest.key, service.content.first().entries.single().key)
        val retained = local.content.first()
        assertEquals(setOf(guestChild, child), retained.children.map { it.id }.toSet())
        assertEquals(setOf(guest.text, first.text), retained.entries.map { it.text }.toSet())
    }

    @Test
    fun aRemoteEditCanBeEditedAgainAfterOfflineReopenWithoutAnotherInsertion() = runBlocking {
        val family = refresh()
        val pending = local.save(shared("첫 버전"), family)
        local.acknowledge(pending, 1)
        remoteEntry = record(pending.key, "다른 기기에서 수정한 내용", 2).put("hidden", true)
        refresh()
        val fresh = service.content.first().entries.single()
        assertEquals(pending.localId, fresh.localId)
        assertTrue(fresh.hidden)
        val offline = createService(true)
        offline.familyAction(FamilyAction.Refresh)
        offline.clearRemote()
        val snapshot = offline.content.first()
        val previous = snapshot.entries.single()
        assertEquals(fresh.text, previous.text)
        assertTrue(previous.hidden)
        assertFalse(offline.save(shared("오프라인에서 또 수정", previous), snapshot.family))
        val edit = offline.content.first().entries.single()
        assertEquals(pending.localId, edit.localId)
        assertEquals(2L, edit.remoteRevision)
        assertNotEquals(pending.mutationId, edit.mutationId)
    }

    @Test
    fun withdrawingAfterConcurrentEditMayOnlyDeleteTheConfirmedRevisionNeverReshare() = runBlocking {
        val state = refresh()
        failWrite = true
        val request = shared("취소할 첫 번째 글")
        assertFalse(service.save(request, state))
        assertFalse(service.withdraw(service.content.first().entries.single(), state))
        remoteEntry = record(request.id, "다른 기기에서 수정", 2)
        failWrite = false
        refresh()
        val conflict = service.content.first()
        val latest = checkNotNull(conflict.conflicts[request.id])
        service.resolve(conflict.entries.single(), latest, true)
        assertEquals(1, saves.size)
        val deletion = requests.single { it.first == "family_delete" }.second
        assertEquals(2, deletion.getLong("p_revision"))
        assertFalse(deletion.has("p_content"))
        val result = service.content.first().entries.single()
        assertEquals(SyncState.PRIVATE, result.sync)
        assertNotEquals(request.id, result.key)
        assertEquals(request.text, result.text)
    }

    @Test
    fun readOnlyRolePreservesPendingWithdrawalAndBlocksSendingUntilRestored() = runBlocking {
        val original = refresh()
        failWrite = true
        val request = shared("이 글을 비공개로")
        service.save(request, original)
        service.withdraw(service.content.first().entries.single(), original)
        val pending = service.content.first().entries.single()
        failWrite = false
        remoteEntry = record(request.id, request.text, 1)
        role = "viewer"
        val viewer = refresh()
        val locked = service.content.first().entries.single()
        assertFalse(locked.canEdit)
        assertEquals(SyncState.WITHDRAW_PENDING, locked.sync)
        assertTrue(locked.visibility.contains("읽기 전용"))
        assertEquals(pending, local.content.first().entries.single())
        expect<ServiceError> { service.publish(pending, viewer) }
        role = "guardian"
        val restored = refresh()
        assertEquals(pending, service.content.first().entries.single())
        service.publish(pending, restored)
        assertEquals(SyncState.PRIVATE, service.content.first().entries.single().sync)
        assertEquals(1, saves.size)
    }

    @Test
    fun viewerStaysReadOnlyAfterRestartTokenRefreshAndNetworkLossUntilAConfirmedRoleChange() = runBlocking {
        val writer = refresh()
        val child = service.addChild("별이")
        val existing = JournalInput(day, "이전의 개인 기록", "", listOf(child), false)
        assertTrue(service.save(existing, writer))
        val old = service.content.first().entries.single()
        role = "viewer"
        assertFalse(refresh().canWrite)
        val stored = Session.parse(requireNotNull(vault.read()).stored())
        assertTrue(stored.readOnly)
        vault.store(Session(stored.userId, stored.access, stored.refresh, 0, stored.readOnly))
        failRead = true
        requests.clear()
        val restarted = createService(true)
        val offline = restarted.content.first()
        assertEquals("writer", offline.family.userId)
        assertEquals("viewer", offline.family.role)
        assertFalse(offline.family.online)
        assertFalse(offline.family.canWrite)
        assertFalse(offline.entries.single().canEdit)
        assertTrue(requests.isEmpty())
        expect<IllegalStateException> { restarted.addChild("추가") }
        expect<IllegalStateException> { restarted.save(existing.copy(text = "편집", original = old), writer) }
        expect<IllegalStateException> { restarted.delete(old, writer) }
        expect<ServiceError> { restarted.familyAction(FamilyAction.Refresh) }
        assertEquals("renewed", vault.read()?.access)
        assertTrue(vault.read()!!.readOnly)
        assertFalse(restarted.content.first().family.canWrite)
        assertFalse(createService(true).content.first().family.canWrite)
        assertEquals(existing.text, local.content.first().entries.single().text)
        failRead = false
        role = "guardian"
        assertTrue(restarted.familyAction(FamilyAction.Refresh).canWrite)
        assertFalse(Session.parse(vault.read()!!.stored()).readOnly)
        assertTrue(createService(true).content.first().family.canWrite)
    }

    @Test
    fun stoppingAtTheMomentTheViewerRoleIsSavedCannotRestoreThePreviousGuardian() = runBlocking {
        val writer = refresh()
        service.clearRemote()
        val input = shared("기기에 남기는 원문")
        assertFalse(service.save(input, service.content.first().family))
        val pending = local.content.first().entries.single()
        assertEquals(2, pending.children.size)
        role = "viewer"
        val update = launch(start = CoroutineStart.LAZY) { refresh() }
        onSessionWrite = { saved ->
            if (saved?.readOnly == true) {
                update.cancel()
                service.clearRemote()
            }
        }
        update.start()
        update.join()
        onSessionWrite = null
        assertTrue(update.isCancelled)
        assertTrue(requireNotNull(vault.read()).readOnly)
        failRead = true
        for (client in listOf(service, createService(true))) {
            expect<ServiceError> { client.familyAction(FamilyAction.Refresh) }
            val view = client.content.first()
            assertFalse(view.family.canWrite)
            assertTrue(view.filters.isEmpty())
            assertEquals(input.text, view.entries.single().text)
            assertTrue(view.entries.single().children.isEmpty())
            expect<IllegalStateException> { client.addChild("새 별명") }
            expect<IllegalStateException> { client.delete(pending, writer) }
        }
        assertEquals(pending, local.content.first().entries.single())
        failRead = false
        role = "guardian"
        assertTrue(refresh().canWrite)
        assertEquals(pending, service.content.first().entries.single())
    }

    @Test
    fun viewerLosesFamilyNamesAndDiaryFiltersAfterLeavingTheScreenOrFailingToRefresh() = runBlocking {
        role = "viewer"
        remoteEntry = record("remote", "보호자의 일기", 1, "other")
        for (background in listOf(true, false)) {
            failRead = false
            assertFalse(refresh().canWrite)
            assertEquals(2, service.content.first().filters.size)
            if (background) service.clearRemote() else {
                failRead = true
                expect<ServiceError> { refresh() }
            }
            val view = service.content.first()
            assertEquals("writer", view.family.userId)
            assertFalse(view.family.canWrite)
            assertFalse(view.family.online)
            assertNull(view.family.name)
            assertNull(view.family.familyId)
            assertTrue(view.filters.isEmpty())
            assertTrue(view.entries.isEmpty())
        }
    }

    @Test
    fun previousSessionsHaveNoWriteAccessUntilTheirRoleIsVerified() = runBlocking {
        val saved = requireNotNull(vault.read()).withReadOnly(false).stored()
        saved.remove("device_read_only")
        vault.store(Session.parse(saved))
        expect<IllegalStateException> { service.addChild("확인 전") }
        assertFalse(service.content.first().family.canWrite)
        assertTrue(requests.isEmpty())
        assertTrue(refresh().canWrite)
        assertTrue(service.addChild("확인 후").isNotBlank())
    }

    @Test
    fun viewerAccessIsEnforcedEvenWhenTheFollowUpDiaryListingFails() = runBlocking {
        assertTrue(refresh().canWrite)
        role = "viewer"
        failListing = true
        expect<ServiceError> { refresh() }
        assertFalse(service.content.first().family.canWrite)
        assertFalse(createService(true).content.first().family.canWrite)
        expect<IllegalStateException> { service.addChild("새 아이") }
        failListing = false
        service.familyAction(FamilyAction.Logout)
        assertTrue(service.content.first().family.canWrite)
        assertNull(vault.read())
        expect<ServiceError> {
            failListing = true
            service.familyAction(FamilyAction.Login("local@example.com", "fixture", false))
        }
        assertFalse(service.content.first().family.canWrite)
        assertFalse(createService(true).content.first().family.canWrite)
    }

    @Test
    fun cachedSharedContentIsClearedWhenLeaveOrBlockResponseIsLost() = runBlocking {
        role = "viewer"
        for (action in listOf(FamilyAction.Block("other", true), FamilyAction.Leave(false))) {
            failRead = false
            remoteEntry = record("remote", "더 이상 보여서는 안 되는 글", 1, "other")
            refresh()
            assertTrue(service.content.first().entries.isNotEmpty())
            expect<ServiceError> { service.familyAction(action) }
            val cleared = service.content.first()
            assertFalse(cleared.family.online)
            assertTrue(cleared.entries.isEmpty())
            assertTrue(cleared.family.members.isEmpty())
            assertFalse(cleared.family.canWrite)
            assertFalse(createService(true).content.first().family.canWrite)
        }
    }

    @Test
    fun hiddenChangesFromAnotherSessionSurviveGoingOfflineAtTheSameRevision() = runBlocking {
        val family = refresh()
        val pending = local.save(shared("다른 기기에서 숨길 글"), family)
        local.acknowledge(pending, 1)
        remoteEntry = record(pending.key, pending.text, 1).put("hidden", true)
        refresh()
        service.clearRemote()
        val cached = service.content.first().entries.single()
        assertEquals(1L, cached.remoteRevision)
        assertTrue(cached.hidden)
    }

    @Test
    fun editingAGuestDiaryNeverSilentlyChangesWhoCanReadOrDeleteIt() = runBlocking {
        val guest = com.jg.childmomentsnap.core.model.FamilyState()
        val child = local.addChild("기기")
        val input = JournalInput(day, "원본", "", listOf(child), false)
        val old = local.save(input, guest)
        val user = refresh()
        val signedChild = service.addChild("계정")
        val edit = input.copy(text = "수정", original = old)
        assertEquals("ownership_changed", expect<ServiceError> { service.save(edit, user) }.code)
        val kept = local.save(edit.copy(deviceChoice = DeviceDiaryChoice.KEEP_ON_DEVICE), user)
        assertNull(kept.authorId)
        val account = edit.copy(original = kept, childIds = listOf(signedChild))
        expect<ServiceError> { service.save(account, user) }
        expect<ServiceError> { service.save(account.copy(deviceChoice = DeviceDiaryChoice.KEEP_ON_DEVICE), user) }
        assertEquals(kept, service.content.first().entries.single())
        val moved = local.save(account.copy(deviceChoice = DeviceDiaryChoice.MOVE_TO_ACCOUNT), user)
        assertEquals(old.localId, moved.localId)
        assertEquals(user.userId, moved.authorId)
        service.familyAction(FamilyAction.Logout)
        assertTrue(service.content.first().entries.isEmpty())
    }

    @Test
    fun oldDialogMayNeverLeaveOrCloseTheRefreshedFamily() = runBlocking {
        val drawn = refresh()
        scope++
        val current = refresh()
        for (operation in listOf(FamilyAction.DeleteAccount(false), FamilyAction.Leave(false))) {
            for (wrong in listOf(drawn, current.copy(userId = "other"), current.copy(familyId = "old"))) {
                val rejected = expect<ServiceError> { service.familyAction(operation, wrong) }
                assertEquals("scope_changed", rejected.code)
            }
        }
        assertTrue(requests.none { it.first in listOf("family_leave", "family_request_deletion") })
        assertEquals(current, service.content.first().family)
    }

    @Test
    fun refreshedLoginRemainsValidAfterAnUnconfirmedRequestAndARestart() = runBlocking {
        refresh()
        failWrite = true
        expect<ServiceError> { service.familyAction(FamilyAction.DeleteAccount(false)) }
        assertNull(vault.read())
        assertNull(refresh().userId)
        val user = service.familyAction(FamilyAction.Login("local@example.com", "fixture", false))
        assertEquals("writer", user.userId)
        assertEquals("writer", refresh().userId)
        val restarted = createService(true)
        assertEquals("writer", restarted.content.first().family.userId)
        assertEquals("writer", restarted.familyAction(FamilyAction.Refresh).userId)
        assertEquals("renewed", vault.read()?.access)
        assertEquals(1, requests.count { it.first == "family_request_deletion" })
    }

    @Test
    fun failedLoginCannotHideTheOutstandingDeletionReceiptOrSendAnotherRequest() = runBlocking {
        refresh()
        failWrite = true
        expect<ServiceError> { service.familyAction(FamilyAction.DeleteAccount(false)) }
        assertTrue(service.content.first().family.pendingDeletion)

        for (rejected in listOf(false, true)) {
            rejectSession = rejected
            failRead = !rejected
            expect<ServiceError> {
                service.familyAction(FamilyAction.Login("local@example.com", "fixture", false))
            }
            val guest = service.content.first()
            assertTrue(guest.family.pendingDeletion)
            assertNull(guest.family.userId)
            assertTrue(guest.entries.isEmpty())
        }
        rejectSession = false
        failRead = false
        acceptedDeletion = true
        assertFalse(refresh().pendingDeletion)
        assertEquals(1, requests.count { it.first == "family_request_deletion" })
        assertEquals(1, requests.count { it.first == "family_deletion_received" })
    }

    @Test
    fun lateConfirmationClearsTheReauthenticatedOwnersSessionAndLocalEntries() = runBlocking {
        val user = refresh()
        val child = service.addChild("별이")
        assertTrue(service.save(JournalInput(day, "개인 일기", "", listOf(child), false), user))
        failWrite = true
        expect<ServiceError> { service.familyAction(FamilyAction.DeleteAccount(false)) }
        val login = service.familyAction(FamilyAction.Login("local@example.com", "fixture", false))
        assertTrue(login.pendingDeletion)
        assertEquals("개인 일기", service.content.first().entries.single().text)
        acceptedDeletion = true
        val cleared = refresh()
        assertNull(cleared.userId)
        assertFalse(cleared.pendingDeletion)
        assertNull(vault.read())
        assertTrue(service.content.first().entries.isEmpty())
        assertTrue(local.content.first().entries.isEmpty())
        assertEquals(1, requests.count { it.first == "family_request_deletion" })
    }

    @Test
    fun receivedDeletionIsClearedEvenIfAnotherAccountsRefreshFails() = runBlocking {
        refresh()
        failWrite = true
        expect<ServiceError> { service.familyAction(FamilyAction.DeleteAccount(false)) }
        vault.store(Session("other", "other-session", "refresh", Long.MAX_VALUE))
        val restarted = createService(true)
        assertTrue(restarted.content.first().family.pendingDeletion)
        acceptedDeletion = true
        failRead = true
        expect<ServiceError> { restarted.familyAction(FamilyAction.Refresh) }
        val current = restarted.content.first().family
        assertFalse(current.pendingDeletion)
        assertEquals("other", current.userId)
        assertEquals("other", vault.read()?.userId)
        assertEquals(1, requests.count { it.first == "family_deletion_received" })
    }

    @Test
    fun interruptedDeletionChecksOnlyItsReceiptOnRestartAndKeepsAnotherUsersSession() = runBlocking {
        val owner = refresh()
        val child = service.addChild("작은별")
        val input = JournalInput(day, "내 일기", "", listOf(child), false)
        assertTrue(service.save(input, owner))
        failWrite = true
        val failure = expect<ServiceError> { service.familyAction(FamilyAction.DeleteAccount(false), owner) }
        assertEquals("deletion_unknown", failure.code)
        val receipt = requests.single { it.first == "family_request_deletion" }.second.getString("p_receipt")
        assertTrue(receipt.matches(Regex("[a-f0-9]{64}")))
        assertEquals(input.text, local.content.first().entries.single().text)
        assertNull(vault.read())
        vault.store(Session("writer", "old", "refresh", Long.MAX_VALUE))
        val restarted = createService(true)
        assertTrue(restarted.content.first().entries.isEmpty())
        assertTrue(restarted.familyAction(FamilyAction.Refresh).pendingDeletion)
        assertEquals(input.text, local.content.first().entries.single().text)
        assertNull(vault.read())
        acceptedDeletion = true
        vault.store(Session("other", "other-session", "refresh", Long.MAX_VALUE))
        assertFalse(restarted.familyAction(FamilyAction.Refresh).pendingDeletion)
        assertEquals("other", vault.read()?.userId)
        assertTrue(local.content.first().entries.isEmpty())
        assertTrue(local.content.first().children.isEmpty())
        assertEquals(1, requests.count { it.first == "family_request_deletion" })
        assertEquals(listOf(receipt, receipt),
            requests.filter { it.first == "family_deletion_received" }.map { it.second.getString("p_receipt") })
    }

    private inline fun <reified E : Throwable> expect(block: () -> Unit): E {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("Expected ${E::class.simpleName}, got $error", error is E)
        return error as E
    }
}
