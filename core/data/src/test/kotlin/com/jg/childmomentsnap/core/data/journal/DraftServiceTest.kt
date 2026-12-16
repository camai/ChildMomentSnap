package com.jg.childmomentsnap.core.data.journal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jg.childmomentsnap.core.data.cloud.DeviceVault
import com.jg.childmomentsnap.core.data.cloud.MomentsCloud
import com.jg.childmomentsnap.core.data.cloud.ServiceError
import com.jg.childmomentsnap.core.data.cloud.ServiceSettings
import com.jg.childmomentsnap.core.data.cloud.Session
import com.jg.childmomentsnap.core.data.cloud.SessionVault
import com.jg.childmomentsnap.core.data.photo.ShareableJpeg
import com.jg.childmomentsnap.core.model.DraftStatus
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DraftServiceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val picked = Uri.parse("content://selected.test/photos/7")
    private val resolver = shadowOf(context.contentResolver)
    private val reads = AtomicInteger()
    private val image = ByteArrayOutputStream().use {
        val bitmap = Bitmap.createBitmap(14, 9, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff00695c.toInt())
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        bitmap.recycle()
        it.toByteArray()
    }
    private val account = "adult"
    private val requestId = UUID.randomUUID().toString()
    private val receipt = UUID.randomUUID().toString()
    private val text = "두 아이가 함께 눈사람을 만들었다."
    private val suggestion = "눈사람을 함께 만든 하루였다."
    private val status = DraftStatus(
        enabled = true, consented = true, policyVersion = "policy-v1", notice = "전송 안내",
        remaining = 2, resetAt = "2026-12-31T15:00:00Z", monthlyLimit = 8
    )
    private val settings = ServiceSettings("https://draft.invalid", "sb_publishable_test", false)
    private val vault = object : SessionVault {
        @Volatile private var session: Session? = Session(account, "session", "refresh", Long.MAX_VALUE)
        override fun read() = session
        override fun store(session: Session?) { this.session = session }
    }

    private class Sent(val request: Request, val action: String, val json: JSONObject)
    private class Reply(val body: ByteArray, val code: Int = 200, val location: String? = null)
    private val requests = CopyOnWriteArrayList<Sent>()
    private val actions get() = requests.map { it.action }
    @Volatile private var reply: (String) -> Reply = ::success

    // Reuse the client built by the production constructor. A test-only interceptor
    // terminates every request, including unexpected destinations, without opening a socket.
    private val client = run {
        val production = MomentsCloud(settings, DeviceVault(context, settings))
        val field = MomentsCloud::class.java.getDeclaredField("client").apply { isAccessible = true }
        val configured = field.get(production) as OkHttpClient
        configured.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            val json = Buffer().let { buffer ->
                request.body?.writeTo(buffer)
                JSONObject(buffer.readUtf8().ifEmpty { "{}" })
            }
            val action = if (request.method == "GET") "photo" else json.optString("action")
            requests += Sent(request, action, json)
            val result = reply(action)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(result.code).message("Test response")
                .apply { result.location?.let { header("Location", it) } }
                .body(result.body.toResponseBody()).build()
        }.build()
    }
    private val cloud = MomentsCloud(settings, vault, client)
    private fun createService() = DraftService(context, cloud, ShareableJpeg(context))
    private val service = createService()

    private fun state(value: DraftStatus = status) = JSONObject()
        .put("enabled", value.enabled).put("consented", value.consented)
        .put("policyVersion", value.policyVersion).put("notice", value.notice)
        .put("remaining", value.remaining).put("resetAt", value.resetAt).put("monthlyLimit", value.monthlyLimit)

    private fun json(body: JSONObject, code: Int = 200) = Reply(body.toString().toByteArray(), code)

    private fun success(action: String): Reply = when (action) {
        "photo" -> Reply(image)
        "consent", "status" -> json(state())
        "revoke" -> json(state(status.copy(consented = false)))
        "generate" -> json(state().put("requestId", requestId).put("draft", suggestion).put("deliveryId", receipt))
        "ack" -> json(state(status.copy(remaining = 1)).put("requestId", requestId))
        "cancel", "report" -> json(state().put("requestId", requestId))
        else -> throw IOException("Unexpected operation")
    }

    private suspend fun generate(
        displayed: DraftStatus = status,
        confirmed: Boolean = true,
        agree: Boolean = false,
        source: String = picked.toString(),
        transcript: String = text,
        user: String = account
    ) = service.generate(user, displayed, confirmed, agree, source, transcript, requestId)

    @Before
    fun setup() {
        context.getSharedPreferences("draft-choices", Context.MODE_PRIVATE).edit().clear().commit()
        resolver.registerInputStreamSupplier(picked) {
            reads.incrementAndGet()
            image.inputStream()
        }
    }

    @After
    fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        context.getSharedPreferences("draft-choices", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun declineUnconfirmedTextAndLocalLimitsDoNotReadTheImageOrContactTheServer() = runBlocking {
        expect<IllegalArgumentException> { generate(confirmed = false) }
        expect<IllegalArgumentException> { generate(source = "") }
        expect<IllegalArgumentException> { generate(transcript = "  ") }
        expect<IllegalArgumentException> { generate(transcript = "가".repeat(2001)) }
        expectCode("CONSENT_REQUIRED") { generate(status.copy(consented = false)) }
        expectCode("LIMIT_REACHED") { generate(status.copy(remaining = 0)) }
        expectCode("UNAVAILABLE") { generate(status.copy(enabled = false)) }
        expectCode("UNAVAILABLE") { generate(status.copy(notice = null)) }
        expectCode("UNAVAILABLE") { generate(status.copy(policyVersion = "")) }
        expectCode("signed_out") { generate(user = "someone-else") }
        assertEquals(0, reads.get())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun freshConsentPolicyAndQuotaAreCheckedBeforeAnyPhotoOrTextTransfer() = runBlocking {
        for ((fresh, error) in listOf(
            status.copy(consented = false) to "CONSENT_REQUIRED",
            status.copy(policyVersion = "policy-v2") to "CONSENT_REQUIRED",
            status.copy(enabled = false) to "CONSENT_REQUIRED",
            status.copy(remaining = 0) to "LIMIT_REACHED"
        )) {
            reply = { json(state(fresh)) }
            expectCode(error) { generate() }
            expectCode(error) { generate(source = "family:unreadable") }
        }
        assertEquals(0, reads.get())
        assertEquals(8, requests.size)
        assertTrue(requests.all { it.action == "status" && it.json.length() == 1 })
    }

    @Test
    fun firstConsentSendsOnlyOneEncodedJpegAndTheConfirmedTextBeforeReceipt() = runBlocking {
        val result = generate(status.copy(consented = false), agree = true, transcript = "  $text  ")
        assertEquals(listOf("consent", "generate"), actions)
        assertEquals(setOf("action", "policyVersion"), requests.first().json.keys().asSequence().toSet())
        for (sent in requests) {
            assertEquals("POST", sent.request.method)
            assertEquals("https://draft.invalid/functions/v1/diary-draft", sent.request.url.toString())
            assertEquals("no-store", sent.request.header("Cache-Control"))
            assertEquals("Bearer session", sent.request.header("Authorization"))
            assertEquals(settings.publicKey, sent.request.header("apikey"))
            assertEquals(status.policyVersion, sent.json.getString("policyVersion"))
        }
        val payload = requests.last().json
        assertEquals(
            setOf("action", "requestId", "policyVersion", "confirmed", "photoBase64", "transcript"),
            payload.keys().asSequence().toSet()
        )
        assertEquals(requestId, payload.getString("requestId"))
        assertEquals(text, payload.getString("transcript"))
        assertTrue(payload.getBoolean("confirmed"))
        assertFalse(payload.toString().contains(picked.toString()))
        val bytes = Base64.decode(payload.getString("photoBase64"), Base64.NO_WRAP)
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
        assertEquals("image/jpeg", info.outMimeType)
        assertEquals(14, info.outWidth)
        assertEquals(9, info.outHeight)
        assertEquals(suggestion, result.text)
        assertEquals(requestId, result.requestId)
        assertEquals(receipt, result.deliveryId)
        assertEquals(8, result.status.monthlyLimit)
        assertEquals(2, result.status.remaining)
    }

    @Test
    fun familyPhotoUsesTheAuthenticatedStoragePathOnlyAfterConsent() = runBlocking {
        val path = List(4) { UUID.randomUUID().toString() }.joinToString("/") + "/photo.jpg"
        val source = "family:$path"
        expectCode("CONSENT_REQUIRED") { generate(status.copy(consented = false), source = source) }
        assertTrue(requests.isEmpty())
        generate(source = source)
        assertEquals(listOf("status", "photo", "generate"), actions)
        val get = requests[1].request
        assertEquals("/storage/v1/object/authenticated/family-photos/$path", get.url.encodedPath)
        assertEquals("Bearer session", get.header("Authorization"))
        assertEquals("no-store", get.header("Cache-Control"))
        assertFalse(requests.last().json.toString().contains(path))
        assertEquals(0, reads.get())
    }

    @Test
    fun revocationSurvivesOfflineAndRestartsAndInvalidatesOldReceiptsEvenAfterNewConsent() = runBlocking {
        val original = generate()
        val oldReads = reads.get()
        reply = { if (it == "revoke") throw IOException() else success(it) }
        expectCode("offline") { service.revoke(account) }
        val restarted = createService()
        assertTrue(restarted.pending(account))
        assertFalse(restarted.pending("someone-else"))
        val offline = restarted.status(account)
        assertTrue(offline.pendingRevocation)
        assertFalse(offline.consented)
        requests.clear()
        expectCode("CONSENT_REQUIRED") {
            restarted.generate(account, status, true, false, picked.toString(), text, requestId)
        }
        expectCode("CONSENT_REQUIRED") { restarted.acknowledge(account, original) }
        assertTrue(requests.isEmpty())

        reply = ::success
        restarted.revoke(account)
        assertFalse(restarted.pending(account))
        assertFalse(createService().status(account).consented)
        requests.clear()
        expectCode("CONSENT_REQUIRED") { generate() }
        assertEquals(oldReads, reads.get())
        generate(displayed = status.copy(consented = false), agree = true)
        expectCode("CONSENT_REQUIRED") { service.acknowledge(account, original) }
        assertEquals(listOf("consent", "generate"), actions)
    }

    private class Gate {
        private val started = CompletableDeferred<Unit>()
        private val release = CountDownLatch(1)

        fun block() {
            started.complete(Unit)
            if (!release.await(10, TimeUnit.SECONDS)) throw IOException("Timed out waiting for test")
        }

        suspend fun await() = withTimeout(5_000) { started.await() }
        fun open() = release.countDown()
    }

    @Test
    fun revocationWhileReadingThePickedPhotoStopsUploadAfterConversion() = runBlocking {
        val gate = Gate()
        resolver.registerInputStreamSupplier(picked) {
            if (reads.incrementAndGet() == 1) gate.block()
            image.inputStream()
        }
        val upload = async(Dispatchers.IO) { runCatching { generate() } }
        try {
            gate.await()
            service.revoke(account)
        } finally {
            gate.open()
        }
        expectCode("CONSENT_REQUIRED") { upload.await().getOrThrow() }
        assertEquals(listOf("status", "revoke"), actions)
        assertTrue(requests.all { it.json.length() == 1 })
    }

    @Test
    fun lateGenerationResponseCannotRestoreADraftAfterRevocation() = runBlocking {
        val gate = Gate()
        reply = {
            if (it == "generate") gate.block()
            success(it)
        }
        val upload = async(Dispatchers.IO) { runCatching { generate() } }
        try {
            gate.await()
            service.revoke(account)
        } finally {
            gate.open()
        }
        expectCode("CONSENT_REQUIRED") { upload.await().getOrThrow() }
        assertEquals(listOf("status", "generate", "revoke"), actions)
    }

    @Test
    fun cancellingAnInFlightRequestOnlySendsItsIdentifierAndNeverAcknowledges() = runBlocking {
        val gate = Gate()
        reply = {
            if (it == "generate") gate.block()
            success(it)
        }
        val upload = async(Dispatchers.IO) { generate() }
        try {
            gate.await()
            withTimeout(5_000) { upload.cancelAndJoin() }
        } finally {
            gate.open()
        }
        assertTrue(upload.isCancelled)
        assertEquals(listOf("status", "generate", "cancel"), actions)
        val payload = requests.last().json
        assertEquals(setOf("action", "requestId"), payload.keys().asSequence().toSet())
        assertEquals(requestId, payload.getString("requestId"))
    }

    @Test
    fun lostAcknowledgementRetriesOnlyTheSameReceiptAndNeverReuploadsThePhoto() = runBlocking {
        val result = generate()
        val initialReads = reads.get()
        val attempts = AtomicInteger()
        reply = { if (attempts.incrementAndGet() == 1) throw IOException() else success(it) }
        val acknowledged = service.acknowledge(account, result)
        assertEquals(8, acknowledged.monthlyLimit)
        assertEquals(1, acknowledged.remaining)
        assertEquals(listOf("status", "generate", "ack", "ack"), actions)
        assertEquals(initialReads, reads.get())
        for (sent in requests.takeLast(2)) {
            assertEquals(
                setOf("action", "requestId", "policyVersion", "deliveryId"),
                sent.json.keys().asSequence().toSet()
            )
            assertEquals(requestId, sent.json.getString("requestId"))
            assertEquals(receipt, sent.json.getString("deliveryId"))
            assertEquals(status.policyVersion, sent.json.getString("policyVersion"))
        }
    }

    @Test
    fun transientErrorsRetryAcknowledgementOnceAndPermanentDenialsStopImmediately() = runBlocking {
        val unavailable = json(JSONObject().put("error", "UNAVAILABLE"), 503)
        reply = { if (it == "generate") unavailable else success(it) }
        expectCode("UNAVAILABLE") { generate() }
        assertEquals(listOf("status", "generate"), actions)

        reply = ::success
        val result = generate()
        requests.clear()
        reply = { unavailable }
        expectCode("UNAVAILABLE") { service.acknowledge(account, result) }
        assertEquals(listOf("ack", "ack"), actions)
        requests.clear()
        reply = { json(JSONObject().put("error", "CANCELLED"), 409) }
        expectCode("CANCELLED") { service.acknowledge(account, result) }
        assertEquals(listOf("ack"), actions)
    }

    @Test
    fun malformedOrUnrelatedResponsesAreNeverAcceptedForReview() = runBlocking {
        val generated = state().put("requestId", requestId).put("deliveryId", receipt)
        reply = { if (it == "generate") json(generated) else success(it) }
        generated.put("draft", "   ")
        expectCode("GENERATION_FAILED") { generate() }
        generated.put("draft", suggestion).put("requestId", UUID.randomUUID().toString())
        expect<IllegalStateException> { generate() }
        generated.put("requestId", requestId).put("deliveryId", "invalid")
        expect<IllegalArgumentException> { generate() }
        generated.put("deliveryId", receipt).put("policyVersion", "policy-v2")
        expect<IllegalStateException> { generate() }
        assertFalse(actions.contains("ack"))
    }

    @Test
    fun reportsOnlyContainAnAllowedCategoryAndTheRequestIdentifier() = runBlocking {
        expect<IllegalArgumentException> { service.report(account, requestId, text) }
        assertTrue(requests.isEmpty())
        val reasons = listOf("inaccurate", "inappropriate", "privacy", "other")
        for (reason in reasons) service.report(account, requestId, reason)
        assertEquals(reasons, requests.map { it.json.getString("reason") })
        for (sent in requests) {
            assertEquals("report", sent.action)
            assertEquals(setOf("action", "reason", "requestId"), sent.json.keys().asSequence().toSet())
            assertEquals(requestId, sent.json.getString("requestId"))
        }
    }

    @Test
    fun productionClientDisablesCachingAutomaticRetriesAndRedirects() = runBlocking {
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure)
        assertNull(client.cache)
        assertTrue(client.networkInterceptors.isEmpty())
        assertEquals(1, client.interceptors.size)
        reply = { Reply(ByteArray(0), 307, "https://elsewhere.invalid/") }
        val failure = expect<ServiceError> { service.status(account) }
        assertEquals(307, failure.status)
        assertEquals(listOf("status"), actions)
    }

    private inline fun expectCode(code: String, block: () -> Unit) {
        assertEquals(code, expect<ServiceError>(block).code)
    }

    private inline fun <reified E : Throwable> expect(block: () -> Unit): E {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("Expected ${E::class.simpleName}, got $error", error is E)
        return error as E
    }
}
