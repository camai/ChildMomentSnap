package com.jg.childmomentsnap.core.domain.usecase

import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.common.result.HttpStatusException
import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.domain.repository.DiaryRepository
import com.jg.childmomentsnap.core.domain.repository.PhotoRepository
import com.jg.childmomentsnap.core.model.DiaryPromptTemplate
import com.jg.childmomentsnap.core.model.GeminiAnalysis
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import javax.inject.Inject

/** Vision과 Gemini 호출을 합친 제한 시간 */
const val DIARY_GENERATION_TIMEOUT_MS = 10_000L

private const val HTTP_TOO_MANY_REQUESTS = 429

enum class GenerateDiaryError {
    TIMEOUT,
    NETWORK,
    RATE_LIMITED,
    FAILED
}

interface GeneratePhotoDiaryUseCase {
    /**
     * @param story 사용자가 확인한 음성 전사·입력 텍스트. 비어 있으면 사진만으로 생성한다.
     */
    suspend operator fun invoke(
        imageBytes: ByteArray,
        story: String = ""
    ): DomainResult<GeminiAnalysis, GenerateDiaryError>
}

class GeneratePhotoDiaryUseCaseImpl @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val diaryRepository: DiaryRepository
) : GeneratePhotoDiaryUseCase {

    override suspend fun invoke(
        imageBytes: ByteArray,
        story: String
    ): DomainResult<GeminiAnalysis, GenerateDiaryError> =
        withTimeoutOrNull(DIARY_GENERATION_TIMEOUT_MS) {
            safeRunCatching { generate(imageBytes, story) }
                .getOrElse { DomainResult.Fail(it.toGenerateDiaryError()) }
        } ?: DomainResult.Fail(GenerateDiaryError.TIMEOUT)

    private suspend fun generate(
        imageBytes: ByteArray,
        story: String
    ): DomainResult<GeminiAnalysis, GenerateDiaryError> {
        val visionResult = photoRepository.analyzeImage(imageBytes)

        val prompt = DiaryPromptTemplate.createDiaryPrompt(
            labels = visionResult.labels.map { it.description },
            objects = visionResult.objects.map { it.name },
            emotions = DiaryPromptTemplate.extractEmotions(visionResult.faces),
            story = story
        )

        return when (val result = diaryRepository.generateGeminiDairy(prompt)) {
            is DataResult.Success ->
                if (result.data.isBlank()) {
                    DomainResult.Fail(GenerateDiaryError.FAILED)
                } else {
                    DomainResult.Success(
                        GeminiAnalysis(
                            content = result.data,
                            visionAnalysis = visionResult
                        )
                    )
                }

            is DataResult.Fail -> DomainResult.Fail(
                if (result.code == HTTP_TOO_MANY_REQUESTS) {
                    GenerateDiaryError.RATE_LIMITED
                } else {
                    result.throwable.toGenerateDiaryError()
                }
            )
        }
    }
}

private fun Throwable?.toGenerateDiaryError(): GenerateDiaryError = when (this) {
    is HttpStatusException ->
        if (code == HTTP_TOO_MANY_REQUESTS) {
            GenerateDiaryError.RATE_LIMITED
        } else {
            GenerateDiaryError.FAILED
        }
    is SocketTimeoutException -> GenerateDiaryError.TIMEOUT
    is IOException -> GenerateDiaryError.NETWORK
    else -> GenerateDiaryError.FAILED
}
