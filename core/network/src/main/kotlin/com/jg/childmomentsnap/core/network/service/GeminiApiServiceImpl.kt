package com.jg.childmomentsnap.core.network.service

import com.jg.childmomentsnap.core.common.provider.ApiKeyProvider
import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.network.api.GeminiGenerateContentApi
import com.jg.childmomentsnap.core.network.model.gemini.GeminiGenerateContentRequestDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiGenerateContentResponseDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiRequestContentDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiRequestPartDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiResponseDto
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject

private const val FINISH_REASON_STOP = "STOP"

class GeminiApiServiceImpl @Inject constructor(
    private val api: GeminiGenerateContentApi,
    private val apiKeyProvider: ApiKeyProvider
) : GeminiApiService {

    override suspend fun generateContent(prompt: String): DataResult<GeminiResponseDto> =
        safeRunCatching {
            api.generateContent(
                apiKey = apiKeyProvider.getGeminiApiKey(),
                model = apiKeyProvider.getGeminiModel(),
                request = GeminiGenerateContentRequestDto(
                    contents = listOf(
                        GeminiRequestContentDto(
                            role = "user",
                            parts = listOf(GeminiRequestPartDto(text = prompt))
                        )
                    )
                )
            )
        }.fold(
            onSuccess = { response ->
                response.completedTextOrNull()
                    ?.let { DataResult.Success(GeminiResponseDto(analysisResult = it)) }
                    ?: DataResult.Fail(code = -1, message = "Gemini response is blocked or incomplete")
            },
            onFailure = { e ->
                // 헤더 검증·역직렬화 예외 메시지에는 키나 본문이 들어갈 수 있어 통신 예외만 넘긴다.
                DataResult.Fail(
                    code = (e as? HttpException)?.code() ?: -1,
                    message = "Gemini request failed",
                    throwable = e as? IOException
                )
            }
        )
}

/** 정상 종료(STOP)된 첫 후보의 본문. 차단·미완료·빈 응답이면 null. */
private fun GeminiGenerateContentResponseDto.completedTextOrNull(): String? {
    if (promptFeedback?.blockReason != null) return null
    val candidate = candidates.firstOrNull() ?: return null
    if (candidate.finishReason != FINISH_REASON_STOP) return null
    return candidate.content?.parts.orEmpty()
        .filterNot { it.thought }
        .joinToString(separator = "") { it.text.orEmpty() }
        .trim()
        .takeIf { it.isNotEmpty() }
}
