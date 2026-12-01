package com.jg.childmomentsnap.feature.moment.viewmodel

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.GenerateDiaryError
import com.jg.childmomentsnap.core.domain.usecase.GeneratePhotoDiaryUseCase
import com.jg.childmomentsnap.core.domain.usecase.WriteDiaryUseCase
import com.jg.childmomentsnap.core.model.Diary
import com.jg.childmomentsnap.core.model.EmotionKey
import com.jg.childmomentsnap.core.model.GeminiAnalysis
import com.jg.childmomentsnap.core.model.VisionAnalysis
import com.jg.childmomentsnap.core.model.VisionFaceEmotion
import com.jg.childmomentsnap.core.model.VisionLikelihood
import com.jg.childmomentsnap.feature.moment.DiaryStep
import com.jg.childmomentsnap.feature.moment.model.VoiceRecordingError
import com.jg.childmomentsnap.feature.moment.util.MomentImageLoader
import com.jg.childmomentsnap.feature.moment.util.VoicePlayer
import com.jg.childmomentsnap.feature.moment.util.VoiceRecorder
import com.jg.childmomentsnap.feature.moment.util.calculateSampleSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val IMAGE_URI = "content://photo/1"

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceRecordingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val stories = mutableListOf<String>()
    private val saved = mutableListOf<Diary>()
    private var imageBytes: ByteArray? = byteArrayOf(1)
    private var generate: suspend () -> DomainResult<GeminiAnalysis, GenerateDiaryError> =
        { success("초안") }
    private var write: suspend () -> DomainResult<Boolean, String> = { DomainResult.Success(true) }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `전사와_입력_텍스트를_보내고_초안에_덧붙이거나_자동_저장하지_않는다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.updateContent("생일이야.")
        viewModel.appendSttResult("촛불을 껐어")

        viewModel.generateDiary()
        assertTrue(viewModel.uiState.value.isGenerating)
        runCurrent()

        val state = viewModel.uiState.value
        assertEquals(listOf("생일이야. 촛불을 껐어"), stories)
        assertEquals(DiaryStep.REVIEW, state.step)
        assertEquals("초안", state.editedContent)
        assertEquals(listOf(EmotionKey.JOY), state.emotionChips)
        assertFalse(state.isGenerating)
        assertNotNull(state.generationDurationMs)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `이야기_없이_사진만으로_생성하고_중복_요청은_막는다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.generateDiary()
        viewModel.generateDiary()
        runCurrent()
        // 검토 중에 다시 불려도 본문을 덮지 않는다.
        viewModel.updateContent("고친 본문")
        viewModel.generateDiary()
        runCurrent()

        assertEquals(listOf(""), stories)
        assertEquals("고친 본문", viewModel.uiState.value.editedContent)
    }

    @Test
    fun `실패하면_로딩을_풀고_이야기를_유지하며_재시도할_수_있다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.updateContent("이야기")
        val expected = mapOf(
            GenerateDiaryError.TIMEOUT to VoiceRecordingError.PHOTO_DIARY_GENERATION_TIMEOUT,
            GenerateDiaryError.NETWORK to VoiceRecordingError.PHOTO_DIARY_GENERATION_NETWORK,
            GenerateDiaryError.RATE_LIMITED to VoiceRecordingError.PHOTO_DIARY_GENERATION_BUSY,
            GenerateDiaryError.FAILED to VoiceRecordingError.PHOTO_DIARY_GENERATION_FAILED
        )

        expected.forEach { (domainError, uiError) ->
            generate = { DomainResult.Fail(domainError) }
            viewModel.generateDiary()
            runCurrent()
            assertInputKept(viewModel, uiError)
        }

        generate = { throw IllegalStateException() }
        viewModel.generateDiary()
        runCurrent()
        assertInputKept(viewModel, VoiceRecordingError.PHOTO_DIARY_GENERATION_FAILED)

        generate = { success("재시도 초안") }
        viewModel.generateDiary()
        runCurrent()
        assertEquals("재시도 초안", viewModel.uiState.value.editedContent)
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `사진이_없거나_읽지_못하면_생성을_호출하지_않는다`() = runTest(dispatcher) {
        val withoutUri = createViewModel(imageUri = null)
        withoutUri.generateDiary()
        assertEquals(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET, withoutUri.uiState.value.error)

        imageBytes = null
        val unreadable = createViewModel()
        unreadable.generateDiary()
        runCurrent()
        assertEquals(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET, unreadable.uiState.value.error)
        assertFalse(unreadable.uiState.value.isGenerating)
        assertTrue(stories.isEmpty())
    }

    @Test
    fun `시작_전후에_취소해도_로딩이_풀리고_늦은_결과는_무시한다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.updateContent("이야기")

        viewModel.generateDiary()
        viewModel.cancelGeneration()
        assertFalse(viewModel.uiState.value.isGenerating)
        runCurrent()
        assertTrue(stories.isEmpty())

        // 취소를 바로 따르지 않는 요청이 새 요청보다 늦게 끝나는 상황
        val late = CompletableDeferred<Unit>()
        generate = {
            withContext(NonCancellable) { late.await() }
            success("늦은 초안")
        }
        viewModel.generateDiary()
        runCurrent()
        viewModel.cancelGeneration()

        val current = CompletableDeferred<Unit>()
        generate = {
            current.await()
            success("새 초안")
        }
        viewModel.generateDiary()
        runCurrent()
        late.complete(Unit)
        runCurrent()
        assertTrue(viewModel.uiState.value.isGenerating)
        assertEquals(DiaryStep.INPUT, viewModel.uiState.value.step)
        assertEquals("이야기", viewModel.uiState.value.story)

        current.complete(Unit)
        runCurrent()
        assertEquals("새 초안", viewModel.uiState.value.editedContent)
        assertFalse(viewModel.uiState.value.isGenerating)
    }

    @Test
    fun `하위_작업이_취소돼도_오류_없이_로딩을_푼다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        generate = { throw CancellationException() }
        viewModel.generateDiary()
        runCurrent()

        assertFalse(viewModel.uiState.value.isGenerating)
        assertNull(viewModel.uiState.value.error)
    }

    @Test
    fun `생성_중_입력과_검토_중_음성_결과와_재초기화는_내용을_바꾸지_않는다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.updateContent("이야기")
        viewModel.generateDiary()
        viewModel.updateContent("생성 중 입력")
        viewModel.appendSttResult("생성 중 음성")
        assertEquals("이야기", viewModel.uiState.value.story)
        runCurrent()

        viewModel.updateContent("고친 본문")
        viewModel.appendSttResult("늦은 음성")
        viewModel.initialize(IMAGE_URI, "recording.mp4")
        assertEquals("고친 본문", viewModel.uiState.value.editedContent)
        assertEquals("이야기", viewModel.uiState.value.story)
    }

    @Test
    fun `녹음_중에는_넘어가지_않고_멈춘_뒤_직접_작성할_수_있다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.updateContent("이야기")
        viewModel.startSttListeningState()
        viewModel.generateDiary()
        viewModel.writeManually()
        assertFalse(viewModel.uiState.value.isGenerating)
        assertEquals(DiaryStep.INPUT, viewModel.uiState.value.step)

        viewModel.pauseSttListeningState()
        viewModel.writeManually()
        assertEquals(DiaryStep.REVIEW, viewModel.uiState.value.step)
        assertEquals("이야기", viewModel.uiState.value.editedContent)
        assertTrue(stories.isEmpty())
    }

    @Test
    fun `공백_본문과_사진_없는_저장은_저장소에_전달하지_않는다`() = runTest(dispatcher) {
        val viewModel = createViewModel(imageUri = null)
        viewModel.writeManually()
        viewModel.updateContent(" \n")
        viewModel.saveDiary()
        assertEquals(VoiceRecordingError.EMPTY_CONTENT, viewModel.uiState.value.error)

        viewModel.updateContent("본문")
        viewModel.saveDiary()
        runCurrent()
        assertEquals(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET, viewModel.uiState.value.error)
        assertFalse(viewModel.uiState.value.isSaving)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `읽을_수_없는_사진은_직접_작성해도_저장하지_않는다`() = runTest(dispatcher) {
        imageBytes = null
        val viewModel = createViewModel()
        viewModel.writeManually()
        viewModel.updateContent("직접 쓴 본문")

        viewModel.saveDiary()
        assertTrue(viewModel.uiState.value.isSaving)
        runCurrent()

        assertUnreadableImageKeepsDraft(viewModel, "직접 쓴 본문")
    }

    @Test
    fun `생성_후_사진이_삭제되면_저장하지_않고_다시_읽히면_저장한다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.generateDiary()
        runCurrent()
        viewModel.updateContent("고친 초안")

        imageBytes = null
        viewModel.saveDiary()
        runCurrent()
        assertUnreadableImageKeepsDraft(viewModel, "고친 초안")

        imageBytes = byteArrayOf(1)
        viewModel.saveDiary()
        runCurrent()
        assertEquals("고친 초안", saved.single().content)
        assertTrue(viewModel.uiState.value.isSaved)
    }

    @Test
    fun `저장이_false_실패_예외면_초안을_유지하고_성공할_때만_완료한다`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        viewModel.writeManually()
        viewModel.updateContent("본문")

        val failures = listOf<suspend () -> DomainResult<Boolean, String>>(
            { DomainResult.Success(false) },
            { DomainResult.Fail("db") },
            { throw IllegalStateException() }
        )
        failures.forEach { failure ->
            write = failure
            viewModel.saveDiary()
            runCurrent()
            val state = viewModel.uiState.value
            assertEquals(VoiceRecordingError.DIARY_SAVE_FAILED, state.error)
            assertEquals("본문", state.editedContent)
            assertFalse(state.isSaving)
            assertFalse(state.isSaved)
        }

        saved.clear()
        write = { DomainResult.Success(true) }
        viewModel.saveDiary()
        viewModel.saveDiary()
        runCurrent()
        viewModel.saveDiary()
        runCurrent()

        assertEquals("본문", saved.single().content)
        assertEquals(IMAGE_URI, saved.single().imagePath)
        assertTrue(viewModel.uiState.value.isSaved)
        assertFalse(viewModel.uiState.value.isSaving)
    }

    @Test
    fun `프로세스가_다시_만들어져도_초안을_복원한다`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = createViewModel(handle)
        first.updateContent("이야기")
        first.generateDiary()
        runCurrent()
        first.updateContent("고친 본문")

        val restored = createViewModel(handle).uiState.value
        assertEquals(DiaryStep.REVIEW, restored.step)
        assertEquals("이야기", restored.story)
        assertEquals("고친 본문", restored.editedContent)
        assertEquals(listOf(EmotionKey.JOY), restored.emotionChips)
        assertFalse(restored.isGenerating)
    }

    @Test
    fun `큰_사진은_긴_변이_2048_이하가_되게_줄인다`() {
        assertEquals(1, calculateSampleSize(2048, 1000))
        assertEquals(2, calculateSampleSize(1000, 4096))
        assertEquals(8, calculateSampleSize(12000, 9000))
    }

    private fun assertInputKept(viewModel: VoiceRecordingViewModel, error: VoiceRecordingError) {
        val state = viewModel.uiState.value
        assertEquals(error, state.error)
        assertEquals(DiaryStep.INPUT, state.step)
        assertEquals("이야기", state.story)
        assertFalse(state.isGenerating)
        assertNotNull(state.generationDurationMs)
    }

    private fun assertUnreadableImageKeepsDraft(
        viewModel: VoiceRecordingViewModel,
        content: String
    ) {
        val state = viewModel.uiState.value
        assertEquals(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET, state.error)
        assertEquals(DiaryStep.REVIEW, state.step)
        assertEquals(content, state.editedContent)
        assertFalse(state.isSaving)
        assertFalse(state.isSaved)
        assertTrue(saved.isEmpty())
    }

    private fun success(content: String) = DomainResult.Success(
        GeminiAnalysis(
            content = content,
            visionAnalysis = VisionAnalysis(
                labels = emptyList(),
                objects = emptyList(),
                faces = listOf(
                    VisionFaceEmotion(
                        detectionConfidence = 1f,
                        joy = VisionLikelihood.VERY_LIKELY,
                        sorrow = VisionLikelihood.VERY_UNLIKELY,
                        anger = VisionLikelihood.VERY_UNLIKELY,
                        surprise = VisionLikelihood.VERY_UNLIKELY
                    )
                ),
                detectedText = null
            )
        )
    )

    private fun createViewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        imageUri: String? = IMAGE_URI
    ) = VoiceRecordingViewModel(
        savedStateHandle = handle,
        generatePhotoDiaryUseCase = object : GeneratePhotoDiaryUseCase {
            override suspend fun invoke(
                imageBytes: ByteArray,
                story: String
            ): DomainResult<GeminiAnalysis, GenerateDiaryError> {
                stories += story
                return generate()
            }
        },
        writeDiaryUseCase = object : WriteDiaryUseCase {
            override suspend fun invoke(diary: Diary): DomainResult<Boolean, String> {
                saved += diary
                return write()
            }
        },
        imageLoader = object : MomentImageLoader(context) {
            override suspend fun load(imageUri: String): ByteArray? = imageBytes
            override suspend fun canDecode(imageUri: String): Boolean = imageBytes != null
        },
        voiceRecorder = VoiceRecorder(context),
        voicePlayer = VoicePlayer()
    ).apply {
        if (imageUri != null) initialize(imageUri, "recording.mp4")
    }
}
