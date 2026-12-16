package com.jg.childmomentsnap.core.data.journal

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.core.data.cloud.FamilyRemote
import com.jg.childmomentsnap.core.data.cloud.MomentsCloud
import com.jg.childmomentsnap.core.data.cloud.ServiceSettings
import com.jg.childmomentsnap.core.data.cloud.Session
import com.jg.childmomentsnap.core.data.cloud.SessionVault
import com.jg.childmomentsnap.core.data.photo.DiaryPhotoStore
import com.jg.childmomentsnap.core.data.photo.ShareableJpeg
import com.jg.childmomentsnap.core.domain.album.monthlyAlbum
import com.jg.childmomentsnap.core.model.FamilyAction
import com.jg.childmomentsnap.core.model.JournalInput
import com.jg.childmomentsnap.core.model.SyncState
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.File
import java.net.Proxy
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opt in via supabase/tests/android_family.py. All sessions are synthetic and local. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidFamilyLocalTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val config = JSONObject(File(requireNotNull(System.getenv("CMS_ANDROID_LOCAL_FIXTURE"))).readText())
    private val endpoint = config.getString("url").also {
        require(it.matches(Regex("http://127[.]0[.]0[.]1:[1-9][0-9]{3,4}")))
    }
    @Volatile private var dropped = false
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).proxy(Proxy.NO_PROXY).addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (chain.request().url.encodedPath.endsWith("/family_request_deletion") && response.isSuccessful) {
                response.close()
                dropped = true
                throw java.io.IOException("Simulated lost reply after a real commit")
            }
            response
        }.build()
    private val databases = mutableListOf<DiaryDatabase>()
    private val restarts = mutableMapOf<JournalService, () -> JournalService>()
    private val day = LocalDate.of(2024, 2, 29)
    private lateinit var drafts: DraftService

    private suspend fun login(index: Int, register: Boolean = true): JournalService {
        val account = config.getJSONArray("accounts").getJSONObject(index)
        val root = File(context.cacheDir, "client-" + databases.size).apply { mkdirs() }
        val files = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir() = root
        }
        val db = Room.inMemoryDatabaseBuilder(context, DiaryDatabase::class.java)
            .allowMainThreadQueries().build()
        databases += db
        val vault = object : SessionVault {
            private var value: String? = null
            override fun read() = value?.let { Session.parse(JSONObject(it)) }
            override fun store(session: Session?) { value = session?.stored()?.toString() }
        }
        val cloud = MomentsCloud(ServiceSettings(endpoint, config.getString("key"), true), vault, client)
        if (index == 0 && register) {
            val draftUrl = config.getString("draftUrl")
            require(draftUrl.matches(Regex("http://127[.]0[.]0[.]1:[1-9][0-9]{3,4}")))
            val gateway = MomentsCloud(ServiceSettings(draftUrl, config.getString("key"), true), vault, client)
            drafts = DraftService(files, gateway, ShareableJpeg(files))
        }
        val service = JournalService(JournalLocal(db, DiaryPhotoStore(files, db)),
            FamilyRemote(cloud, ShareableJpeg(files)), AccountDeletionQueue(files, cloud.settings))
        restarts[service] = {
            val restored = MomentsCloud(cloud.settings, vault, client)
            JournalService(JournalLocal(db, DiaryPhotoStore(files, db)), FamilyRemote(restored, ShareableJpeg(files)),
                AccountDeletionQueue(files, cloud.settings))
        }
        val user = service.familyAction(FamilyAction.Login(account.getString("email"), account.getString("password"), false))
        check(user.userId == account.getString("id"))
        if (register) service.familyAction(FamilyAction.Register("예시" + index, adult = true, terms = true))
        return service
    }

    private suspend fun JournalService.refresh() = familyAction(FamilyAction.Refresh)
    private suspend fun JournalService.snapshot() = content.first()

    private suspend fun join(admin: JournalService, invited: JournalService, role: String) {
        val code = requireNotNull(admin.familyAction(FamilyAction.Invite(role)).inviteCode)
        val pending = invited.familyAction(FamilyAction.Accept(code))
        check(pending.joinStatus == "accepted" && pending.familyId == null && pending.diaryCount == 0)
        check(pending.children.isEmpty() && invited.snapshot().entries.isEmpty())
        val invitation = admin.refresh().invites.single { it.status == "accepted" }
        check(pending.joinReference == invitation.id.substringBefore('-'))
        admin.familyAction(FamilyAction.Approve(invitation.id))
        val approved = invited.refresh()
        check(approved.role == role && approved.joinReference == null)
    }

    private suspend fun compareAlbums(
        admin: JournalService, writer: JournalService, viewer: JournalService, ids: List<String>, shared: String
    ) {
        val month = YearMonth.from(day)
        val first = JournalInput(month.atDay(2), "첫째가 그린 그림", "", listOf(ids[0]), true)
        val second = JournalInput(month.atDay(8), "둘째의 산책", "", listOf(ids[1]), true)
        val more = JournalInput(month.atDay(16), "둘째와 도서관", "", listOf(ids[1]), true)
        val extra = listOf(writer to first, admin to second, writer to more)
        for ((author, entry) in extra) check(author.save(entry, author.refresh()))
        val clients = listOf(admin, writer, viewer)
        for (member in clients) {
            check(member.refresh().diaryCount == 4)
            val data = member.snapshot()
            check(data.family.children.map { it.id }.toSet() == ids.toSet())
            for ((child, expected) in listOf(
                null to listOf(shared, more.id, second.id, first.id),
                ids[0] to listOf(shared, first.id),
                ids[1] to listOf(shared, more.id, second.id)
            )) {
                val monthView = monthlyAlbum(data.entries, month, child)
                check(monthView.entries.map { it.key } == expected)
                check(monthView.days.size == expected.size)
                check(monthView.first?.key == expected.last() && monthView.latest?.key == expected.first())
                check(monthView.hidden.isEmpty())
            }
        }
        val photo = viewer.snapshot().entries.single { it.key == shared }
        viewer.hidden(photo, true)
        for (member in clients) {
            member.refresh()
            val album = monthlyAlbum(member.snapshot().entries, month, ids[1])
            if (member === viewer) {
                check(album.hidden.single().key == shared && album.entries.size == 2 && album.latest?.key == more.id)
            } else check(album.hidden.isEmpty() && album.entries.size == 3 && album.latest?.key == shared)
        }
        viewer.hidden(photo, false)
        for ((author, input) in extra) {
            val live = author.refresh()
            val written = author.snapshot().entries.single { it.key == input.id }
            check(author.delete(written, live))
        }
        for (member in clients) {
            check(member.refresh().diaryCount == 1)
            val remaining = monthlyAlbum(member.snapshot().entries, month, null)
            check(remaining.entries.single().key == shared && remaining.latest == null)
        }
    }

    @After fun close() {
        databases.forEach { it.close() }
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    @Test fun sharingAndRevocationAcrossIndependentRoomStores() = runBlocking {
        val admin = login(0)
        val writer = login(1)
        val viewer = login(2)
        val group = admin.familyAction(FamilyAction.Create(listOf("첫째", "둘째")))
        val ids = group.children.map { it.id }
        check(ids.size == 2)
        val camera = File(context.cacheDir, "camera").apply { mkdirs() }
        val sample = File(camera, "art.png")
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff0b8266.toInt())
        sample.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        val input = JournalInput(day, "함께 본 바다", Uri.fromFile(sample).toString(), ids, true)
        val owner = requireNotNull(group.userId)
        val policy = drafts.status(owner)
        check(policy.enabled && !policy.consented && policy.monthlyLimit == 1 && policy.remaining == 1)
        val id = java.util.UUID.randomUUID().toString()
        check(runCatching { drafts.generate(owner, policy, false, true, input.photo, input.text, id) }.isFailure)
        val draft = drafts.generate(owner, policy, true, true, input.photo, input.text, id)
        check(draft.text == "바다를 같이 봤다.")
        drafts.report(owner, draft.requestId, "other")
        check(drafts.acknowledge(owner, draft).remaining == 0)
        check(drafts.acknowledge(owner, draft).remaining == 0)
        drafts.revoke(owner)
        check(!drafts.status(owner).consented)
        // Direct writing, access and family sharing still work at zero AI balance.
        check(admin.save(input, group))
        val original = admin.snapshot().entries.single()
        check(original.sync == SyncState.SHARED && original.photo.startsWith("file:"))
        join(admin, writer, "guardian")
        join(admin, viewer, "viewer")
        val readOnly = viewer.snapshot()
        val restarted = restarts.getValue(viewer).invoke()
        val restored = restarted.snapshot()
        check(!restored.family.canWrite && !restored.family.online && restored.family.userId == readOnly.family.userId)
        check(restored.entries.isEmpty() && restored.filters.isEmpty())
        check(runCatching { restarted.addChild("쓰기 제한") }.isFailure)
        val shared = readOnly.entries.single()
        check(!shared.canEdit && shared.text == original.text && shared.children.size == 2)
        check(viewer.readPhoto(shared.photo).size > 100)
        viewer.clearRemote()
        val disconnected = viewer.snapshot()
        check(!disconnected.family.online && !disconnected.family.canWrite)
        check(disconnected.filters.isEmpty() && disconnected.entries.isEmpty())
        check(runCatching { viewer.readPhoto(shared.photo) }.isFailure)
        check(viewer.refresh().role == "viewer")
        check(viewer.snapshot().filters.map { it.id }.toSet() == ids.toSet())
        check(runCatching { viewer.delete(shared, readOnly.family) }.isFailure)
        check(runCatching { writer.delete(shared, writer.refresh()) }.isFailure)
        compareAlbums(admin, writer, viewer, ids, shared.key)
        viewer.hidden(shared, true)
        check(viewer.snapshot().entries.single().hidden)
        check(!admin.snapshot().entries.single().hidden)

        val second = login(0, register = false)
        val copy = second.snapshot().entries.single()
        check(copy.localId == null && copy.photo.startsWith("family:"))
        val edit = input.copy(text = "다른 기기에서 수정", photo = copy.photo, original = copy, id = "edit-only")
        check(runCatching { viewer.readEditPhoto(shared, edit.id) }.isFailure)
        check(runCatching { writer.readEditPhoto(copy, edit.id) }.isFailure)
        val prepared = second.readEditPhoto(copy, edit.id)
        second.clearRemote()
        val disconnectedOwner = second.snapshot().family
        check(runCatching { second.save(edit, disconnectedOwner) }.isFailure)
        check(runCatching { second.save(edit.copy(id = "unrelated"), disconnectedOwner, prepared) }.isFailure)
        check(runCatching { second.save(edit.copy(photoReselected = true), disconnectedOwner, prepared) }.isFailure)
        check(second.snapshot().entries.isEmpty())
        check(!second.save(edit, disconnectedOwner, prepared))
        val waiting = second.snapshot().entries.single()
        check(waiting.sync == SyncState.EDIT_PENDING && waiting.serverPhoto == original.serverPhoto)
        check(waiting.photo.startsWith("file:") && File(requireNotNull(Uri.parse(waiting.photo).path)).length() > 100)
        admin.refresh()
        check(admin.snapshot().entries.single().text == original.text)
        second.publish(waiting, second.refresh())
        admin.refresh()
        val refreshed = admin.snapshot().entries.single()
        check(refreshed.localId == original.localId && refreshed.photo == original.photo)
        check(refreshed.text == "다른 기기에서 수정" && refreshed.remoteRevision == 2L)
        check(refreshed.serverPhoto == original.serverPhoto)
        writer.refresh()
        writer.clearRemote()
        val offline = writer.snapshot().family
        check(!writer.save(JournalInput(day, "보호자 메모", "", ids, true), offline))
        val live = writer.refresh()
        val staged = writer.snapshot().entries.single { it.sync == SyncState.SHARE_PENDING }
        check(admin.refresh().diaryCount == 1)
        writer.publish(staged, live)
        check(writer.snapshot().entries.size == 2)
        check(viewer.refresh().diaryCount == 2)
        val written = writer.snapshot().entries.single { it.key == staged.key }
        check(writer.delete(written, writer.snapshot().family))
        check(admin.refresh().diaryCount == 1)
        admin.familyAction(FamilyAction.Member(requireNotNull(readOnly.family.userId), "remove"))
        val revoked = viewer.refresh()
        check(revoked.familyId == null && revoked.joinStatus == "revoked")
        check(revoked.children.isEmpty() && revoked.members.isEmpty() && revoked.diaryCount == 0)
        check(restarts.getValue(viewer).invoke().snapshot().family.canWrite)
        check(viewer.snapshot().entries.isEmpty())
        check(runCatching { viewer.readPhoto(shared.photo) }.isFailure)
        val privateId = admin.addChild("기기 별명")
        val own = admin.snapshot().entries.single()
        val makePrivate = JournalInput(day, own.text, own.photo, listOf(privateId), false, own)
        check(admin.save(makePrivate, admin.snapshot().family))
        val kept = admin.snapshot().entries.single()
        check(kept.sync == SyncState.PRIVATE && kept.photo == original.photo && kept.serverPhoto == null)
        check(writer.refresh().diaryCount == 0)
        check(writer.snapshot().entries.isEmpty())
        admin.familyAction(FamilyAction.Leave(true))
        check(writer.refresh().familyId == null)
        check(admin.snapshot().entries.single().sync == SyncState.PRIVATE)
        val actualCopy = File(requireNotNull(Uri.parse(kept.photo).path))
        check(actualCopy.isFile)
        check(runCatching { admin.familyAction(FamilyAction.DeleteAccount(false)) }.isFailure)
        check(dropped && actualCopy.isFile && admin.snapshot().family.pendingDeletion)
        check(!admin.refresh().pendingDeletion)
        check(!actualCopy.exists() && admin.snapshot().entries.isEmpty())
        val account = config.getJSONArray("accounts").getJSONObject(0)
        // Auth still holds the account but the family service has revoked access.
        check(runCatching {
            admin.familyAction(FamilyAction.Login(account.getString("email"), account.getString("password"), false))
        }.isFailure)
        check(admin.snapshot().family.userId == null)
    }
}
