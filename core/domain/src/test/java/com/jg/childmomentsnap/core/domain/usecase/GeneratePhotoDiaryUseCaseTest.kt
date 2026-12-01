package com.jg.childmomentsnap.core.domain.usecase

import com.jg.childmomentsnap.core.common.result.DataResult
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.common.result.HttpStatusException
import com.jg.childmomentsnap.core.domain.repository.DiaryRepository
import com.jg.childmomentsnap.core.domain.repository.PhotoRepository
import com.jg.childmomentsnap.core.domain.repository.VoiceRepository
import com.jg.childmomentsnap.core.model.Diary
import com.jg.childmomentsnap.core.model.GeminiAnalysis
import com.jg.childmomentsnap.core.model.VisionAnalysis
import com.jg.childmomentsnap.core.model.VisionLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.YearMonth

@OptIn(ExperimentalCoroutinesApi::class)
class GeneratePhotoDiaryUseCaseTest {
    private val analysis = VisionAnalysis(
        labels = listOf(VisionLabel("birthday-cake", 0.9f, null)),
        objects = emptyList(),
        faces = emptyList(),
        detectedText = null
    )
    private val image = byteArrayOf(1)

    private var analyze: suspend () -> VisionAnalysis = { analysis }
    private var generate: suspend () -> DataResult<String> = { DataResult.Success("초안") }
    private val prompts = mutableListOf<String>()

    private val photoRepository = object : PhotoRepository {
        override suspend fun analyzeImage(imageBytes: ByteArray) = analyze()
    }
    private val useCase = GeneratePhotoDiaryUseCaseImpl(photoRepository, FakeDiaryRepository())

    @Test
    fun `사진_분석과_이야기를_같은_프롬프트로_보낸다`() = runTest {
        val result = useCase(image, "촛불을 혼자 껐어")

        assertEquals(DomainResult.Success(GeminiAnalysis("초안", analysis)), result)
        assertTrue(prompts.single().contains("birthday-cake"))
        assertTrue(prompts.single().contains("<story>\n촛불을 혼자 껐어\n</story>"))
    }

    @Test
    fun `이야기가_비어_있으면_사진만으로_생성한다`() = runTest {
        assertTrue(useCase(image, " \n") is DomainResult.Success)
        assertTrue(prompts.single().contains("birthday-cake"))
        assertFalse(prompts.single().contains("<story>"))
    }

    @Test
    fun `Vision_예외는_도메인_실패로_바꾸고_Gemini를_호출하지_않는다`() = runTest {
        val cases = listOf(
            IOException() to GenerateDiaryError.NETWORK,
            SocketTimeoutException() to GenerateDiaryError.TIMEOUT,
            HttpStatusException(429) to GenerateDiaryError.RATE_LIMITED,
            HttpStatusException(500) to GenerateDiaryError.FAILED,
            IllegalStateException() to GenerateDiaryError.FAILED
        )
        cases.forEach { (exception, expected) ->
            analyze = { throw exception }
            assertEquals(DomainResult.Fail(expected), useCase(image))
        }
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun `Gemini_실패와_빈_응답과_예외는_도메인_실패로_바꾼다`() = runTest {
        val cases = listOf<Pair<suspend () -> DataResult<String>, GenerateDiaryError>>(
            suspend { DataResult.Fail(code = 429) } to GenerateDiaryError.RATE_LIMITED,
            suspend { DataResult.Fail(code = 500) } to GenerateDiaryError.FAILED,
            suspend { DataResult.Fail(code = -1, throwable = IOException()) } to
                GenerateDiaryError.NETWORK,
            suspend { DataResult.Success(" \n") } to GenerateDiaryError.FAILED,
            suspend { throw IllegalStateException() } to GenerateDiaryError.FAILED
        )
        cases.forEach { (response, expected) ->
            generate = response
            assertEquals(DomainResult.Fail(expected), useCase(image))
        }
    }

    @Test
    fun `취소는_실패로_바꾸지_않고_전파한다`() = runTest {
        analyze = { throw CancellationException() }
        assertCancelled { useCase(image) }

        analyze = { analysis }
        generate = { throw CancellationException() }
        assertCancelled { useCase(image) }
    }

    @Test
    fun `Vision과_Gemini를_합쳐_10초를_넘기면_시간_초과다`() = runTest {
        analyze = {
            delay(6_000)
            analysis
        }
        generate = {
            delay(6_000)
            DataResult.Success("늦은 초안")
        }

        assertEquals(DomainResult.Fail(GenerateDiaryError.TIMEOUT), useCase(image))
        assertEquals(DIARY_GENERATION_TIMEOUT_MS, currentTime)
    }

    @Test
    fun `사진_음성_병렬_처리의_실패는_Result로_받고_취소는_전파한다`() = runTest {
        val processMoment = ProcessMomentUseCase(
            photoRepository,
            object : VoiceRepository {
                override suspend fun transcribe(voiceFile: File): String = awaitCancellation()
            }
        )

        analyze = { throw IOException() }
        assertTrue(processMoment(image, File("unused")).exceptionOrNull() is IOException)

        analyze = { throw CancellationException() }
        assertCancelled { processMoment(image, File("unused")) }
    }

    private suspend fun assertCancelled(block: suspend () -> Unit) {
        var cancelled = false
        try {
            block()
        } catch (e: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    private inner class FakeDiaryRepository : DiaryRepository {
        override suspend fun generateGeminiDairy(prompt: String): DataResult<String> {
            prompts += prompt
            return generate()
        }
        override suspend fun getDiaryById(id: Long): DataResult<Diary?> = error("Unexpected read")
        override suspend fun updateDiaryContent(id: Long, content: String): DataResult<Boolean> = error("Unexpected update")
        override suspend fun setDiary(diary: Diary): DataResult<Boolean> = error("Unexpected insert")
        override suspend fun getDiariesByDate(startDate: String, endDate: String): DataResult<List<Diary>> = error("Unexpected list")
        override suspend fun getDiariesByMonth(yearMonth: YearMonth): DataResult<List<Diary>> = error("Unexpected list")
        override suspend fun setFavorite(id: Long, isFavorite: Boolean): DataResult<Boolean> = error("Unexpected favorite")
        override suspend fun deleteDiary(diary: Diary): DataResult<Boolean> = error("Unexpected delete")
        override fun searchDiary(query: String): Flow<DataResult<List<Diary>>> = error("Unexpected search")
    }
}
