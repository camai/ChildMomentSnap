package com.jg.childmomentsnap

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.util.Base64
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.jg.childmomentsnap.apps.MainActivity
import com.jg.childmomentsnap.database.entity.JournalChildEntity
import com.jg.childmomentsnap.database.room.DiaryDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DraftReviewFlowTest {
    @get:Rule val ui = createEmptyComposeRule()

    private val spoken = "봄이가 공을 찼다"
    private val corrected = "봄이가 공을 굴렸다"
    private val proposal = "봄이가 빨간 공을 굴렸다."
    private val edited = "봄이가 노란 공을 내게 굴렸다."
    private val notice = "확인한 문장과 사진 한 장을 초안 작성에 사용해요."
    private val delivery = UUID.randomUUID().toString()
    private val sent = CopyOnWriteArrayList<JSONObject>()
    private val actions get() = sent.map { it.getString("action") }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val payload = when (request.url.encodedPath) {
            "/rest/v1/rpc/family_state" -> JSONObject(
                """{"user_id":"adult","profile":{"display_name":"보호자"},"scope_version":1,
                   "diary_count":0,"members":[],"invites":[],"children":[]}"""
            )
            "/functions/v1/diary-draft" -> {
                val buffer = Buffer()
                request.body!!.writeTo(buffer)
                val input = JSONObject(buffer.readUtf8())
                sent += input
                val status = JSONObject().put("enabled", true).put("consented", "consent" in actions)
                    .put("policyVersion", "policy-v1").put("notice", notice)
                    .put("monthlyLimit", 8).put("resetAt", "2026-12-31T15:00:00Z")
                    .put("remaining", if ("ack" in actions) 1 else 2)
                when (input.getString("action")) {
                    "status", "consent" -> status
                    "generate" -> status.put("requestId", input.getString("requestId"))
                        .put("draft", proposal).put("deliveryId", delivery)
                    "ack", "report" -> status.put("requestId", input.getString("requestId"))
                    else -> throw IOException("Unexpected AI action")
                }
            }
            else -> throw IOException("Unexpected route")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(payload.toString().toResponseBody()).build()
    }.build()

    @After fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        releaseDiaryFixture()
    }

    private fun open(saved: Bundle? = null) = Robolectric.buildActivity(MainActivity::class.java).apply {
        create(saved)
        val database = DiaryDatabase.getInstance(get())
        if (saved == null) runBlocking {
            database.journalDao().addChild(JournalChildEntity("child", "봄이", ownerId = "adult"))
        }
        JournalTestFixture.install(get(), database, http, false)
        start()
        if (saved != null) restoreInstanceState(saved)
        resume().visible().windowFocusChanged(true)
    }

    private fun awaitText(label: String) {
        ui.waitUntil(8_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun choosePicture(host: MainActivity): ByteArray {
        ui.onNodeWithText("사진 선택").performScrollTo().performClick()
        val request = checkNotNull(shadowOf(host).nextStartedActivityForResult)
        val uri = Uri.parse("content://cms.test/draft-photo")
        val image = ByteArrayOutputStream().use { stream ->
            val bitmap = Bitmap.createBitmap(80, 48, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xffefc944.toInt())
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            bitmap.recycle()
            stream.toByteArray()
        }
        shadowOf(host.contentResolver).registerInputStreamSupplier(uri) { image.inputStream() }
        assertTrue(host.activityResultRegistry.dispatchResult(
            request.requestCode, Activity.RESULT_OK, Intent().setData(uri)
        ))
        awaitText("사진 바꾸기")
        return image
    }

    private fun speak(host: MainActivity) {
        shadowOf(host.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        ui.onNodeWithText("말하기").performScrollTo().performClick()
        ui.onNodeWithText("원음을 보관하지 않아요", substring = true).assertExists()
        ui.onNodeWithText("말하기 시작").performClick()
        ui.runOnIdle {
            val speech = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            speech.triggerOnResults(Bundle().apply {
                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(spoken))
            })
            assertTrue(speech.isDestroyed)
        }
        ui.onNodeWithTag("diary_content").assertTextContains(spoken)
    }

    @Test fun onlyTheReviewedCorrectionIsSentAndOnlyTheEditedDraftIsSavedAfterRecreation() {
        val first = open()
        val saved = Bundle()
        val photo: ByteArray
        try {
            awaitText("Moments")
            ui.onNodeWithContentDescription("기록하기").performClick()
            awaitText("AI 초안")
            photo = choosePicture(first.get())
            speak(first.get())
            awaitText(notice)
            ui.onNodeWithText("이번 달 8회 중 2회 남음 · 1월 1일 갱신 (한국 시간)").assertExists()
            ui.onNodeWithText("지금 확인한 사진 한 장과 문장만 보내요.", substring = true).assertExists()
            val confirm = ui.onNodeWithText("보낼 사진 한 장과 위 문장을 확인했어요.")
            val agree = ui.onNodeWithText("AI 초안을 위한 전송에 동의해요.")
            val generate = ui.onNodeWithText("AI 초안 만들기")
            confirm.performScrollTo().performClick()
            generate.assertIsNotEnabled()
            agree.performScrollTo().performClick()
            generate.assertIsEnabled()
            ui.onNodeWithTag("diary_content").performScrollTo().performTextReplacement(corrected)
            confirm.assertIsOff()
            generate.assertIsNotEnabled()
            assertTrue(sent.all { it.keys().asSequence().toSet() == setOf("action") && it.getString("action") == "status" })
            confirm.performScrollTo().performClick()
            generate.performScrollTo().performClick()
            awaitText("AI 초안 확인")
            ui.onNodeWithTag("generated_content").assertTextContains(proposal)
            ui.waitUntil(8_000) { "ack" in actions }
            val dao = DiaryDatabase.getInstance(first.get()).journalDao()
            assertTrue(runBlocking { dao.observeEntries().first().isEmpty() })
            first.pause().stop().saveInstanceState(saved)
        } finally {
            first.close()
        }

        val second = open(saved)
        try {
            awaitText("AI 초안 확인")
            ui.onNodeWithTag("generated_content").assertTextContains(proposal)
            ui.onNodeWithText("원문 보기").performScrollTo().performClick()
            ui.onNodeWithText(corrected).assertExists()
            ui.onNodeWithText("원문으로 되돌리기").performScrollTo().performClick()
            ui.onNodeWithTag("diary_content").assertTextContains(corrected)
            ui.onNodeWithText("제안된 초안 다시 보기").performScrollTo().performClick()
            ui.onNodeWithTag("generated_content").assertTextContains(proposal)
                .performScrollTo().performTextReplacement(edited)
            ui.onNodeWithText("AI 제안 신고").performScrollTo().performClick()
            ui.onNodeWithText("사실과 달라요").performClick()
            awaitText("AI 제안을 신고했어요.")
            ui.onNodeWithTag("generated_content").assertTextContains(edited)
            val dao = DiaryDatabase.getInstance(second.get()).journalDao()
            assertTrue(runBlocking { dao.observeEntries().first().isEmpty() })
            // 같은 프레임에서 버튼이 두 번 눌려도 한 건만 저장한다.
            ui.onNodeWithTag("save_diary").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick) {
                it()
                it()
            }
            awaitText("Moments")
            awaitText(edited)
            val entry = runBlocking { dao.observeEntries().first().single() }
            assertEquals(edited, entry.diary.content)
            assertEquals("PRIVATE", entry.diary.syncState)
            assertEquals("adult", entry.diary.authorId)
            assertEquals("child", entry.children.single().id)
            val file = File(checkNotNull(Uri.parse(entry.diary.imagePath).path))
            assertArrayEquals(photo, file.readBytes())
        } finally {
            second.close()
        }

        assertEquals(listOf("consent", "generate", "ack", "report"), actions.filterNot { it == "status" })
        fun sentFor(action: String) = sent.single { it.getString("action") == action }
        val consent = sentFor("consent")
        assertEquals(setOf("action", "policyVersion"), consent.keys().asSequence().toSet())
        assertEquals("policy-v1", consent.getString("policyVersion"))
        val generated = sentFor("generate")
        assertEquals(setOf("action", "policyVersion", "confirmed", "requestId", "transcript", "photoBase64"),
            generated.keys().asSequence().toSet())
        assertEquals(corrected, generated.getString("transcript"))
        assertTrue(generated.getBoolean("confirmed"))
        val jpeg = Base64.decode(generated.getString("photoBase64"), Base64.NO_WRAP)
        val pixels = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(80, pixels.width)
        assertEquals(48, pixels.height)
        pixels.recycle()
        val id = generated.getString("requestId")
        assertEquals(id, sentFor("ack").getString("requestId"))
        assertEquals(delivery, sentFor("ack").getString("deliveryId"))
        val report = sentFor("report")
        assertEquals(setOf("action", "reason", "requestId"), report.keys().asSequence().toSet())
        assertEquals(id, report.getString("requestId"))
        assertEquals("inaccurate", report.getString("reason"))
    }
}
