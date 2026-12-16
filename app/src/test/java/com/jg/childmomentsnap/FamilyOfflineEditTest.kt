package com.jg.childmomentsnap

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.jg.childmomentsnap.apps.MainActivity
import com.jg.childmomentsnap.database.entity.DiaryEntity
import com.jg.childmomentsnap.database.entity.JournalChildEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w390dp-h844dp-xhdpi")
class FamilyOfflineEditTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val today = LocalDate.now()
    @Volatile private var online = true
    private val remotePhoto = "09c04b10-34d6-4d12-b19e-fb512b94516d/".repeat(4) + "photo.jpg"
    private var attachment = ""
    private val sample by lazy {
        ByteArrayOutputStream().use { output ->
            val bitmap = Bitmap.createBitmap(80, 48, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.CYAN)
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output))
            bitmap.recycle()
            output.toByteArray()
        }
    }
    private val calls = CopyOnWriteArrayList<String>()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val rpc = chain.request().url.pathSegments.last()
        calls.add(rpc)
        if (!online) throw IOException("Offline")
        if (rpc == "photo.jpg" && chain.request().url.encodedPath.endsWith("/$remotePhoto")) {
            return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("Test").body(sample.toResponseBody()).build()
        }
        val data = when (rpc) {
            "family_state" -> """{"user_id":"adult","family_id":"family","role":"guardian","scope_version":1,
                "profile":{"display_name":"보호자"},"members":[],"diary_count":1,"invites":[],
                "children":[{"id":"child","nickname":"첫째"}]}"""
            "family_diaries" -> """[{"id":"diary","author_id":"adult","child_ids":["child"],
                "recorded_on":"$today","created_at_millis":1,"content":"이미 공유한 글","author_name":"보호자",
                "hidden":false,"revision":1$attachment}]"""
            else -> throw IOException("Unexpected request")
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Test")
            .body(data.toResponseBody()).build()
    }.build()

    @After fun finish() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        releaseDiaryFixture()
    }

    private fun awaitText(label: String) = ui.waitUntil(8_000) {
        ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun anAlreadyOpenedPhotoFromAnotherDeviceIsSavedWithTheOfflineEdit() {
        val screen = Robolectric.buildActivity(MainActivity::class.java)
        try {
            attachment = ",\"photo_path\":\"$remotePhoto\""
            val activity = screen.create().get()
            val db = DiaryDatabase.getInstance(activity)
            val dao = db.journalDao()
            JournalTestFixture.install(activity, db, http, false)
            screen.start().resume().visible().windowFocusChanged(true)
            awaitText("이미 공유한 글")
            ui.onNodeWithText("이미 공유한 글").performClick()
            ui.onNodeWithText("수정하기").performScrollTo().performClick()
            ui.waitUntil(8_000) {
                ui.onAllNodesWithContentDescription("일기 사진").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("photo.jpg" in calls)
            assertTrue(runBlocking { dao.ownedShared("adult").isEmpty() })
            online = false
            calls.clear()
            screen.pause().stop().restart().start().resume().visible().windowFocusChanged(true)
            ui.waitUntil(8_000) { "family_state" in calls }
            ui.onNodeWithTag("diary_content").performTextReplacement("사진과 함께 고친 글")
            ui.onNodeWithTag("save_diary").performClick()
            ui.onNodeWithText("변경 대기로 저장할까요?").assertExists()
            ui.onNodeWithText("저장").performClick()
            awaitText("사진과 함께 고친 글")
            val pending = runBlocking { dao.ownedShared("adult").single() }
            assertEquals("사진과 함께 고친 글", pending.content)
            assertEquals("EDIT_PENDING", pending.syncState)
            assertEquals(remotePhoto, pending.serverPhoto)
            assertTrue(File(requireNotNull(Uri.parse(pending.imagePath).path)).length() > 100)
            assertFalse("photo.jpg" in calls || "family_save" in calls)
        } finally {
            screen.close()
        }
    }

    @Test fun publishedEditKeepsThePreviousAudienceUntilConfirmedButANewShareStaysPrivate() {
        val screen = Robolectric.buildActivity(MainActivity::class.java)
        try {
            val activity = screen.create().get()
            val db = DiaryDatabase.getInstance(activity)
            val dao = db.journalDao()
            val id = runBlocking {
                dao.addChild(JournalChildEntity("child", "첫째", "family"))
                dao.saveEntry(DiaryEntity(date = today.toString(), content = "이미 공유한 글", imagePath = "",
                    authorId = "adult", familyId = "family", stableId = "diary",
                    syncState = "SHARED", remoteRevision = 1L), listOf("child"))
            }
            JournalTestFixture.install(activity, db, http, false)
            screen.start().resume().visible().windowFocusChanged(true)
            awaitText("이미 공유한 글")
            online = false
            calls.clear()
            screen.pause().stop().restart().start().resume().visible().windowFocusChanged(true)
            ui.waitUntil(8_000) { "family_state" in calls }
            awaitText("이미 공유한 글")
            ui.onNodeWithText("이미 공유한 글").performClick()
            ui.onNodeWithText("수정하기").performScrollTo().performClick()
            ui.onNodeWithTag("diary_content").performTextReplacement("기기에서 고친 글")
            ui.onNodeWithTag("save_diary").performClick()
            ui.onNodeWithText("변경 대기로 저장할까요?").assertExists()
            ui.onNodeWithText("가족에게 이전 글과 사진이 보여요", substring = true).assertExists()
            ui.onNodeWithText("공유 대기", substring = true).assertDoesNotExist()
            ui.onNodeWithText("저장").performClick()
            awaitText("기기에서 고친 글")
            val saved = runBlocking { requireNotNull(dao.findEntry(id)).diary }
            assertEquals("EDIT_PENDING", saved.syncState)
            assertEquals(1L, saved.remoteRevision)
            ui.onNodeWithContentDescription("기록하기").performClick()
            ui.onNodeWithText("직접 쓰기").performClick()
            ui.onNodeWithTag("diary_content").performTextInput("아직 보내지 않은 새 글")
            ui.onNodeWithText("가족").performScrollTo().performClick()
            ui.onNodeWithTag("save_diary").performClick()
            ui.onNodeWithText("공유 대기로 저장할까요?").assertExists()
            ui.onNodeWithText("지금은 나만 볼 수 있어요", substring = true).assertExists()
            ui.onNodeWithText("이전 글", substring = true).assertDoesNotExist()
            ui.onNodeWithText("저장").performClick()
            awaitText("아직 보내지 않은 새 글")
            val rows = runBlocking { dao.ownedShared("adult") }
            assertEquals(setOf("SHARE_PENDING", "EDIT_PENDING"), rows.map { it.syncState }.toSet())
            assertFalse("family_save" in calls)
        } finally {
            screen.close()
        }
    }
}
