package com.jg.childmomentsnap.core.data.datasource.remote

import com.jg.childmomentsnap.core.common.provider.ApiKeyProvider
import com.jg.childmomentsnap.core.common.result.HttpStatusException
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.network.api.GoogleVisionApiService
import com.jg.childmomentsnap.core.network.model.vision.VisionRequestDto
import com.jg.childmomentsnap.core.network.model.vision.VisionResponseDto
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class GoogleVisionRemoteDataSourceTest {

    @Test
    fun `HTTP_429는_상태_코드만_전달하고_원본_응답은_담지_않는다`() = runTest {
        val dataSource = GoogleVisionRemoteDataSourceImpl(
            object : GoogleVisionApiService {
                override suspend fun analyzeImage(
                    apiKey: String,
                    request: VisionRequestDto
                ): VisionResponseDto = throw HttpException(
                    Response.error<VisionResponseDto>(429, "server-marker".toResponseBody())
                )
            },
            object : ApiKeyProvider {
                override fun getVisionApiKey() = "unused"
                override fun getGeminiApiKey() = "unused"
            }
        )

        val error = safeRunCatching {
            dataSource.analyzeImage(VisionRequestDto(requests = emptyList()))
        }.exceptionOrNull()

        assertEquals(429, (error as HttpStatusException).code)
        assertNull(error.cause)
        assertFalse(error.toString().contains("server-marker"))
    }
}
