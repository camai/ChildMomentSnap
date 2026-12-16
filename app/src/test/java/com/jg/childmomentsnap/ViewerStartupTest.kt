package com.jg.childmomentsnap

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.jg.childmomentsnap.apps.MainActivity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w390dp-h844dp-xhdpi")
class ViewerStartupTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val calls = CopyOnWriteArrayList<String>()
    @Volatile private var connected = false
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val path = chain.request().url.encodedPath
        calls.add(path)
        if (!connected) throw IOException("No network")
        val payload = when (path) {
            "/rest/v1/rpc/family_state" ->
                """{"user_id":"adult","family_id":"family","role":"viewer","scope_version":2,
                    "profile":{"display_name":"열람자"},"diary_count":0,"members":[],"invites":[],
                    "children":[{"id":"first","nickname":"가족별명"}]}"""
            "/rest/v1/rpc/family_diaries" -> "[]"
            else -> throw IOException("Unavailable")
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
            .body(payload.toResponseBody()).build()
    }.build()

    @After fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        releaseDiaryFixture()
    }

    @Test fun leavingTheAppHidesFamilyNicknamesUntilAccessIsConfirmedAgain() {
        val screen = Robolectric.buildActivity(MainActivity::class.java)
        fun waitFor(label: String) = ui.waitUntil(8_000) {
            ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        try {
            connected = true
            val activity = screen.create().get()
            JournalTestFixture.install(activity, DiaryDatabase.getInstance(activity), client, true)
            screen.start().resume().visible().windowFocusChanged(true)
            waitFor("가족별명")
            ui.onNodeWithContentDescription("기록하기").assertDoesNotExist()
            connected = false
            screen.pause().stop().restart().start().resume().visible().windowFocusChanged(true)
            waitFor("가족 일기 다시 불러오기")
            ui.onNodeWithText("가족별명").assertDoesNotExist()
            ui.onNodeWithContentDescription("기록하기").assertDoesNotExist()
            ui.onNodeWithText("돌아보기").performClick()
            ui.onNodeWithText("가족별명").assertDoesNotExist()
            ui.onNodeWithText("일기").performClick()
            connected = true
            ui.onNodeWithText("가족 일기 다시 불러오기").performScrollTo().performClick()
            waitFor("가족별명")
            ui.onNodeWithContentDescription("기록하기").assertDoesNotExist()
        } finally {
            screen.close()
        }
    }

    @Test fun noWriteOrAddChildActionsWhileOfflineEvenAfterManualRefresh() {
        val screen = Robolectric.buildActivity(MainActivity::class.java)
        try {
            val activity = screen.create().get()
            JournalTestFixture.install(activity, DiaryDatabase.getInstance(activity), client, true)
            screen.start().resume().visible().windowFocusChanged(true)
            val retry = "가족 일기 다시 불러오기"
            ui.waitUntil(8_000) { ui.onAllNodesWithText(retry).fetchSemanticsNodes().isNotEmpty() && calls.isNotEmpty() }
            ui.onNodeWithContentDescription("기록하기").assertDoesNotExist()
            ui.onNodeWithText("한 줄만 쓰기").assertDoesNotExist()
            ui.onNodeWithText("이날은 아직 일기가 없어요.").assertDoesNotExist()
            ui.onNodeWithText(retry).performScrollTo().performClick()
            ui.waitUntil(8_000) {
                ui.onAllNodesWithText("인터넷 연결을 확인하고 다시 시도해 주세요.").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(calls.size >= 2)
            ui.onNodeWithText("돌아보기 열기").assertExists()
            ui.onNodeWithContentDescription("기록하기").assertDoesNotExist()
            ui.onNodeWithText("가족").performClick()
            ui.onNodeWithText("가족 정보를 확인할 수 없어요").assertExists()
            ui.onNodeWithText("기기에 아이 추가").assertDoesNotExist()
            ui.onNodeWithText("가족에 아이 추가").assertDoesNotExist()
            assertTrue(calls.all { it == "/rest/v1/rpc/family_state" })
        } finally {
            screen.close()
        }
    }
}
