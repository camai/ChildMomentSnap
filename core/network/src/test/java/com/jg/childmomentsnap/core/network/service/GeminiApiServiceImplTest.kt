package com.jg.childmomentsnap.core.network.service

import com.jg.childmomentsnap.core.common.provider.ApiKeyProvider
import com.jg.childmomentsnap.core.common.provider.AppInfoProvider
import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.network.api.GeminiGenerateContentApi
import com.jg.childmomentsnap.core.network.di.AIServiceProviderModule
import com.jg.childmomentsnap.core.network.di.NetworkModule
import com.jg.childmomentsnap.core.network.model.gemini.GeminiGenerateContentRequestDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiGenerateContentResponseDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiResponseDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

// 실제 키가 아닌 테스트 구분용 문자열
private const val TEST_HEADER_VALUE = "header-marker"

class GeminiApiServiceImplTest {
    private val keyProvider = object : ApiKeyProvider {
        override fun getVisionApiKey() = "unused"
        override fun getGeminiApiKey() = TEST_HEADER_VALUE
        override fun getGeminiModel() = "test-model"
    }
    private val appInfoProvider = object : AppInfoProvider {
        override fun getPackageName() = "test.package"
        override fun getCertificateFingerprint(): String? = null
    }
    private val client = NetworkModule.provideOkHttpClient(appInfoProvider)
    private var request: Request? = null

    @Test
    fun `설정한_모델로_보내고_키는_URL이_아닌_헤더에만_담는다`() = runTest {
        service(body = completed("""{"text":"일기"}""")).generateContent("사진과 이야기")

        val sent = requireNotNull(request)
        val sentBody = Buffer().also { requireNotNull(sent.body).writeTo(it) }.readUtf8()
        assertEquals("/v1beta/models/test-model:generateContent", sent.url.encodedPath)
        assertFalse(sent.url.toString().contains(TEST_HEADER_VALUE))
        assertEquals(TEST_HEADER_VALUE, sent.header("x-goog-api-key"))
        assertTrue(Regex("\"role\"\\s*:\\s*\"user\"").containsMatchIn(sentBody))
        assertTrue(sentBody.contains("사진과 이야기"))
        assertFalse(sentBody.contains(TEST_HEADER_VALUE))
    }

    @Test
    fun `생각_파트를_빼고_본문_파트만_합친다`() = runTest {
        val body = completed(
            """{"text":"내부 생각","thought":true},{"text":" 첫 문장."},{"text":" 둘째 문장. "}"""
        )

        assertEquals(
            DataResult.Success(GeminiResponseDto(analysisResult = "첫 문장. 둘째 문장.")),
            service(body = body).generateContent("prompt")
        )
    }

    @Test
    fun `차단되거나_비어_있거나_끝나지_않은_응답은_실패다`() = runTest {
        val parts = """"content":{"parts":[{"text":"일부"}]}"""
        val bodies = listOf(
            "{}",
            """{"promptFeedback":{"blockReason":"SAFETY"}}""",
            """{"candidates":[{$parts,"finishReason":"STOP"}],"promptFeedback":{"blockReason":"OTHER"}}""",
            """{"candidates":[{"finishReason":"STOP"}]}""",
            """{"candidates":[{$parts,"finishReason":"MAX_TOKENS"}]}""",
            """{"candidates":[{$parts,"finishReason":"SAFETY"}]}""",
            """{"candidates":[{$parts}]}""",
            completed("""{"text":" "}"""),
            completed("""{"text":"생각뿐","thought":true}""")
        )

        bodies.forEach { body ->
            val result = service(body = body).generateContent("prompt")
            assertTrue(body, result is DataResult.Fail)
        }
    }

    @Test
    fun `HTTP_오류는_코드만_전달하고_응답_원문은_담지_않는다`() = runTest {
        val result = service(code = 429, body = "server-marker").generateContent("prompt")

        assertEquals(429, (result as DataResult.Fail).code)
        assertFalse(result.toString().contains("server-marker"))
    }

    @Test
    fun `통신_예외는_구분해서_전달한다`() = runTest {
        val result = service { throw IOException("offline") }.generateContent("prompt")

        assertTrue((result as DataResult.Fail).throwable is IOException)
    }

    @Test
    fun `그_밖의_예외에_든_키와_본문은_전달하지_않는다`() = runTest {
        val result = GeminiApiServiceImpl(
            throwingApi(IllegalArgumentException("$TEST_HEADER_VALUE prompt-marker")),
            keyProvider
        ).generateContent("prompt-marker")

        assertTrue(result is DataResult.Fail)
        assertFalse(result.toString().contains(TEST_HEADER_VALUE))
        assertFalse(result.toString().contains("prompt-marker"))
    }

    @Test
    fun `취소는_실패로_바꾸지_않고_전파한다`() = runTest {
        var cancelled = false
        try {
            GeminiApiServiceImpl(throwingApi(CancellationException()), keyProvider)
                .generateContent("prompt")
        } catch (e: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun `HTTP_로그는_기록하지_않는다`() {
        val loggers = (client.interceptors + client.networkInterceptors)
            .filterIsInstance<HttpLoggingInterceptor>()

        assertTrue(loggers.all { it.level == HttpLoggingInterceptor.Level.NONE })
    }

    private fun completed(parts: String) =
        """{"candidates":[{"content":{"parts":[$parts]},"finishReason":"STOP"}]}"""

    private fun service(code: Int = 200, body: String): GeminiApiServiceImpl = service { chain ->
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("test")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    /** 네트워크에 나가지 않도록 마지막 인터셉터가 바로 응답한다. */
    private fun service(respond: (Interceptor.Chain) -> Response): GeminiApiServiceImpl {
        val offlineClient = client.newBuilder()
            .addInterceptor(
                Interceptor { chain ->
                    request = chain.request()
                    respond(chain)
                }
            )
            .build()
        return GeminiApiServiceImpl(
            AIServiceProviderModule.provideGeminiGenerateContentApi(
                offlineClient,
                NetworkModule.providesNetworkJson()
            ),
            keyProvider
        )
    }

    private fun throwingApi(exception: Exception) = object : GeminiGenerateContentApi {
        override suspend fun generateContent(
            apiKey: String,
            model: String,
            request: GeminiGenerateContentRequestDto
        ): GeminiGenerateContentResponseDto = throw exception
    }
}
