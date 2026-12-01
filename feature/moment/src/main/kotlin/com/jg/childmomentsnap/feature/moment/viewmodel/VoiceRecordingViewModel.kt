package com.jg.childmomentsnap.feature.moment.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jg.childmomentsnap.core.common.result.DomainResult
import com.jg.childmomentsnap.core.domain.usecase.GenerateDiaryError
import com.jg.childmomentsnap.core.domain.usecase.GeneratePhotoDiaryUseCase
import com.jg.childmomentsnap.core.domain.usecase.WriteDiaryUseCase
import com.jg.childmomentsnap.core.model.Diary
import com.jg.childmomentsnap.core.model.VisionAnalysis
import com.jg.childmomentsnap.core.model.VisionLikelihood
import com.jg.childmomentsnap.core.common.util.DateUtils
import com.jg.childmomentsnap.core.model.EmotionKey
import com.jg.childmomentsnap.feature.moment.DiaryStep
import com.jg.childmomentsnap.feature.moment.RecordingState
import com.jg.childmomentsnap.feature.moment.VoiceRecordingUiState
import com.jg.childmomentsnap.feature.moment.model.VoiceRecordingError
import com.jg.childmomentsnap.feature.moment.model.VoiceRecordingUiEffect
import com.jg.childmomentsnap.feature.moment.util.MomentImageLoader
import com.jg.childmomentsnap.feature.moment.util.VoicePlayer
import com.jg.childmomentsnap.feature.moment.util.VoiceRecorder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import kotlin.time.TimeSource

private const val MAX_AMPLITUDE_HISTORY = 40
private val MAX_MEDIA_RECORDER_AMPLITUDE = Short.MAX_VALUE.toFloat()

// Navigation 인자(imageUri)도 같은 SavedStateHandle에 들어가므로 접두사로 구분한다.
private const val KEY_STEP = "moment_step"
private const val KEY_STORY = "moment_story"
private const val KEY_CONTENT = "moment_content"
private const val KEY_EMOTIONS = "moment_emotions"
private const val KEY_SAVED = "moment_saved"

/**
 * 사진 일기 작성 ViewModel
 *
 * - 사진과 이야기(음성 전사·텍스트)를 함께 보내 초안 생성
 * - 초안 편집과 저장 (생성 후 자동 저장하지 않음)
 * - 녹음 제어 (시작, 일시정지, 재개, 정지)
 * - 재생 제어
 * - 파일 관리
 *
 * 주의: 권한 처리는 CameraViewModel에서 담당합니다.
 */
@HiltViewModel
class VoiceRecordingViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val generatePhotoDiaryUseCase: GeneratePhotoDiaryUseCase,
    private val writeDiaryUseCase: WriteDiaryUseCase,
    private val imageLoader: MomentImageLoader,
    private val voiceRecorder: VoiceRecorder,
    private val voicePlayer: VoicePlayer
) : ViewModel() {

    private val _uiState = MutableStateFlow(restoreState())
    val uiState: StateFlow<VoiceRecordingUiState> = _uiState.asStateFlow()

    private val _uiEffect = MutableSharedFlow<VoiceRecordingUiEffect>(extraBufferCapacity = 1)
    val uiEffect = _uiEffect.asSharedFlow()

    private var generationJob: Job? = null

    // 취소된 요청이 늦게 끝나도 새 요청의 상태를 건드리지 않게 구분한다.
    private var generationId = 0
    private var sttTimerJob: Job? = null

    init {
        observeRecordingData()
        observePlaybackPosition()
    }

    private fun observeRecordingData() {
        viewModelScope.launch {
            voiceRecorder.recordingData.collectLatest { data ->
                if (_uiState.value.recordingState == RecordingState.RECODING) {
                    _uiState.update { currentState ->
                        val normalizedAmplitude = normalizeAmplitude(data.maxAmplitude)
                        val updatedAmplitudes = appendAmplitude(
                            currentState.amplitudes,
                            normalizedAmplitude
                        )
                        currentState.copy(
                            recordingDurationMs = data.durationMs,
                            amplitudes = updatedAmplitudes
                        )
                    }
                }
            }
        }
    }

    private fun observePlaybackPosition() {
        viewModelScope.launch {
            voicePlayer.playbackPosition.collectLatest { position ->
                if (_uiState.value.isPlayingRecording) {
                    _uiState.update { it.copy(playbackPositionMs = position) }
                }
            }
        }
    }

    private fun restoreState() = VoiceRecordingUiState(
        step = savedStateHandle.get<String>(KEY_STEP)?.let(DiaryStep::valueOf) ?: DiaryStep.INPUT,
        story = savedStateHandle.get<String>(KEY_STORY).orEmpty(),
        editedContent = savedStateHandle.get<String>(KEY_CONTENT).orEmpty(),
        emotionChips = savedStateHandle.get<ArrayList<String>>(KEY_EMOTIONS).orEmpty()
            .map(EmotionKey::valueOf),
        isSaved = savedStateHandle.get<Boolean>(KEY_SAVED) ?: false
    )

    /** 프로세스가 종료돼도 남아야 하는 값을 바꿀 때 쓴다. */
    private fun updateDraft(transform: (VoiceRecordingUiState) -> VoiceRecordingUiState) {
        _uiState.update(transform)
        val state = _uiState.value
        savedStateHandle[KEY_STEP] = state.step.name
        savedStateHandle[KEY_STORY] = state.story
        savedStateHandle[KEY_CONTENT] = state.editedContent
        savedStateHandle[KEY_EMOTIONS] = ArrayList(state.emotionChips.map { it.name })
        savedStateHandle[KEY_SAVED] = state.isSaved
    }

    /** 화면 재진입·회전 때 다시 불려도 작성 중인 내용은 바꾸지 않는다. */
    fun initialize(uri: String, filePath: String) {
        _uiState.update { it.copy(imageUri = uri, recordingFilePath = filePath) }
    }

    private fun getEmotionChips(visionAnalysis: VisionAnalysis): List<EmotionKey> {
        return visionAnalysis.faces.flatMap { face ->
            buildList {
                if (face.joy.isPositive()) add(EmotionKey.JOY)
                if (face.sorrow.isPositive()) add(EmotionKey.SORROW)
                if (face.anger.isPositive()) add(EmotionKey.ANGER)
                if (face.surprise.isPositive()) add(EmotionKey.SURPRISE)
            }
        }.distinct()
    }

    private fun VisionLikelihood.isPositive(): Boolean =
        this == VisionLikelihood.LIKELY || this == VisionLikelihood.VERY_LIKELY || this == VisionLikelihood.POSSIBLE

    fun updateContent(content: String) {
        val current = _uiState.value
        if (current.isProcessing || current.isSaved) return
        updateDraft {
            when (it.step) {
                DiaryStep.INPUT -> it.copy(story = content, error = null)
                DiaryStep.REVIEW -> it.copy(editedContent = content, error = null)
            }
        }
    }

    /**
     * STT 인식 결과를 AI에 보낼 이야기 뒤에 이어붙임. 검토 중인 본문에는 붙이지 않는다.
     */
    fun appendSttResult(recognizedText: String) {
        val current = _uiState.value
        if (recognizedText.isBlank() || current.step != DiaryStep.INPUT || current.isProcessing) return
        updateDraft {
            val separator = if (it.story.isEmpty() || it.story.last().isWhitespace()) "" else " "
            it.copy(story = it.story + separator + recognizedText, error = null)
        }
    }

    /** 사진과 현재 이야기를 함께 보내 초안을 만든다. 이야기가 없으면 사진만 보낸다. */
    fun generateDiary() {
        val current = _uiState.value
        if (
            current.step != DiaryStep.INPUT ||
            current.isProcessing ||
            current.recordingState == RecordingState.RECODING
        ) return

        val imageUri = current.imageUri
        if (imageUri.isNullOrBlank()) {
            showError(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET)
            return
        }

        val requestId = ++generationId
        _uiState.update {
            it.copy(isGenerating = true, error = null, generationDurationMs = null)
        }
        generationJob = viewModelScope.launch {
            val startedAt = TimeSource.Monotonic.markNow()
            try {
                val result = imageLoader.load(imageUri)
                    ?.let { generatePhotoDiaryUseCase(it, current.story) }
                if (requestId != generationId) return@launch

                when (result) {
                    null -> showError(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET)
                    is DomainResult.Success -> updateDraft {
                        it.copy(
                            step = DiaryStep.REVIEW,
                            editedContent = result.data.content,
                            emotionChips = getEmotionChips(result.data.visionAnalysis)
                        )
                    }
                    is DomainResult.Fail -> showError(result.error.toRecordingError())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestId == generationId) {
                    showError(VoiceRecordingError.PHOTO_DIARY_GENERATION_FAILED)
                }
            } finally {
                if (requestId == generationId) {
                    _uiState.update {
                        it.copy(
                            isGenerating = false,
                            generationDurationMs = startedAt.elapsedNow().inWholeMilliseconds
                        )
                    }
                }
            }
        }
    }

    fun cancelGeneration() {
        if (!_uiState.value.isGenerating) return
        generationId++
        generationJob?.cancel()
        generationJob = null
        // 코루틴이 시작되기 전에 취소되면 finally가 실행되지 않으므로 여기서 해제한다.
        _uiState.update { it.copy(isGenerating = false) }
    }

    /** AI 없이 지금까지의 이야기를 본문으로 옮겨 직접 작성한다. */
    fun writeManually() {
        val current = _uiState.value
        if (
            current.step != DiaryStep.INPUT ||
            current.isProcessing ||
            current.recordingState == RecordingState.RECODING
        ) return
        updateDraft {
            it.copy(step = DiaryStep.REVIEW, editedContent = it.story, error = null)
        }
    }

    fun saveDiary() {
        val current = _uiState.value
        if (current.step != DiaryStep.REVIEW || current.isProcessing || current.isSaved) return
        if (current.editedContent.isBlank()) {
            showError(VoiceRecordingError.EMPTY_CONTENT)
            return
        }
        val imageUri = current.imageUri
        if (imageUri.isNullOrBlank()) {
            showError(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET)
            return
        }

        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            try {
                // 작성하는 동안 사진이 삭제되거나 읽기 권한이 사라졌을 수 있다.
                if (!imageLoader.canDecode(imageUri)) {
                    showError(VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET)
                    return@launch
                }
                val result = writeDiaryUseCase(
                    Diary(
                        date = DateUtils.createDiaryDateAndTime(),
                        content = current.editedContent,
                        imagePath = imageUri,
                        isFavorite = false,
                        emotion = current.emotionChips
                    )
                )
                if (result is DomainResult.Success && result.data) {
                    updateDraft { it.copy(isSaved = true) }
                } else {
                    showError(VoiceRecordingError.DIARY_SAVE_FAILED)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(VoiceRecordingError.DIARY_SAVE_FAILED)
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    private fun showError(error: VoiceRecordingError) {
        _uiState.update { it.copy(error = error) }
    }

    private fun GenerateDiaryError.toRecordingError(): VoiceRecordingError = when (this) {
        GenerateDiaryError.TIMEOUT -> VoiceRecordingError.PHOTO_DIARY_GENERATION_TIMEOUT
        GenerateDiaryError.NETWORK -> VoiceRecordingError.PHOTO_DIARY_GENERATION_NETWORK
        GenerateDiaryError.RATE_LIMITED -> VoiceRecordingError.PHOTO_DIARY_GENERATION_BUSY
        GenerateDiaryError.FAILED -> VoiceRecordingError.PHOTO_DIARY_GENERATION_FAILED
    }

    // ── STT 비주얼 상태 관리 ──

    fun startSttListeningState() {
        sttTimerJob?.cancel()
        _uiState.update {
            it.copy(
                recordingState = RecordingState.RECODING,
                recordingDurationMs = 0L,
                amplitudes = emptyList()
            )
        }
        startSttTimer()
    }

    fun pauseSttListeningState() {
        if (_uiState.value.recordingState != RecordingState.RECODING) return
        sttTimerJob?.cancel()
        _uiState.update {
            it.copy(recordingState = RecordingState.PAUSED)
        }
    }

    fun resumeSttListeningState() {
        _uiState.update {
            it.copy(recordingState = RecordingState.RECODING)
        }
        startSttTimer()
    }

    fun stopSttListeningState() {
        sttTimerJob?.cancel()
        sttTimerJob = null
        _uiState.update {
            it.copy(recordingState = RecordingState.STOPPED)
        }
    }

    fun updateSttAmplitude(normalizedAmplitude: Float) {
        if (_uiState.value.recordingState == RecordingState.RECODING) {
            _uiState.update { currentState ->
                val updatedAmplitudes = appendAmplitude(currentState.amplitudes, normalizedAmplitude)
                currentState.copy(amplitudes = updatedAmplitudes)
            }
        }
    }

    private fun startSttTimer() {
        sttTimerJob = viewModelScope.launch {
            while (isActive) {
                delay(100)
                _uiState.update {
                    it.copy(recordingDurationMs = it.recordingDurationMs + 100)
                }
            }
        }
    }

    /**
     * 녹음 시작
     */
    fun startRecording() {
        viewModelScope.launch {
            try {
                val filePath = _uiState.value.recordingFilePath
                if (filePath.isNullOrEmpty()) {
                    _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.RECORDING_FILE_PATH_NOT_SET))
                    return@launch
                }

                voicePlayer.stopPlayback()
                voiceRecorder.startRecording(filePath, viewModelScope)

                _uiState.update { currentState ->
                    currentState.copy(
                        recordingState = RecordingState.RECODING,
                        recordingDurationMs = 0L,
                        amplitudes = emptyList()
                    )
                }

            } catch (e: Exception) {
                _uiState.update {
                    it.copy(recordingState = RecordingState.IDLE)
                }
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.RECORDING_START_FAILED))
            }
        }
    }

    /**
     * 녹음 일시정지
     */
    fun pauseRecording() {
        viewModelScope.launch {
            try {
                voiceRecorder.pauseRecording()
                _uiState.update { currentState ->
                    currentState.copy(recordingState = RecordingState.PAUSED)
                }
            } catch (e: Exception) {
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.RECORDING_PAUSE_FAILED))
            }
        }
    }

    /**
     * 녹음 재개
     */
    fun resumeRecording() {
        viewModelScope.launch {
            try {
                voiceRecorder.resumeRecording(viewModelScope)
                _uiState.update { currentState ->
                    currentState.copy(recordingState = RecordingState.RECODING)
                }
            } catch (e: Exception) {
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.RECORDING_RESUME_FAILED))
            }
        }
    }

    /**
     * 녹음 정지
     */
    fun stopRecording() {
        viewModelScope.launch {
            try {
                voiceRecorder.stopRecording()

                _uiState.update { currentState ->
                    currentState.copy(recordingState = RecordingState.STOPPED)
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(recordingState = RecordingState.STOPPED)
                }
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.RECORDING_STOP_FAILED))
            }
        }
    }

    /**
     * 녹음 파일 재생
     */
    fun playRecording() {
        viewModelScope.launch {
            try {
                val filePath = _uiState.value.recordingFilePath
                if (filePath.isNullOrEmpty()) {
                    _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.NO_RECORDING_FILE_TO_PLAY))
                    return@launch
                }

                voicePlayer.play(
                    filePath = filePath,
                    scope = viewModelScope,
                    onCompletion = {
                        viewModelScope.launch {
                            stopPlayback()
                        }
                    },
                    onError = {
                        viewModelScope.launch {
                            _uiState.update {
                                it.copy(isPlayingRecording = false)
                            }
                            _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.PLAYBACK_ERROR))
                        }
                    }
                )

                _uiState.update { currentState ->
                    currentState.copy(
                        isPlayingRecording = true,
                        playbackPositionMs = 0L,
                        recordingState = RecordingState.ON_PLAYING
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isPlayingRecording = false)
                }
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.PLAYBACK_START_FAILED))
            }
        }
    }

    /**
     * 녹음 파일 재생 정지
     */
    fun stopPlayback() {
        viewModelScope.launch {
            try {
                voicePlayer.stopPlayback()

                _uiState.update { currentState ->
                    currentState.copy(
                        isPlayingRecording = false,
                        playbackPositionMs = 0L,
                        recordingState = RecordingState.STOPPED
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isPlayingRecording = false,
                        playbackPositionMs = 0L,
                        recordingState = RecordingState.STOPPED
                    )
                }
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.PLAYBACK_STOP_FAILED))
            }
        }
    }

    private fun normalizeAmplitude(rawAmplitude: Int): Float {
        if (rawAmplitude <= 0) return 0f
        return (rawAmplitude / MAX_MEDIA_RECORDER_AMPLITUDE).coerceIn(0f, 1f)
    }

    private fun appendAmplitude(
        amplitudes: List<Float>,
        newAmplitude: Float
    ): List<Float> {
        val updated = amplitudes + newAmplitude
        return if (updated.size > MAX_AMPLITUDE_HISTORY) {
            updated.takeLast(MAX_AMPLITUDE_HISTORY)
        } else {
            updated
        }
    }

    /**
     * 녹음 리셋 (재시작을 위해 모든 내용 초기화)
     */
    fun resetRecording() {
        viewModelScope.launch {
            try {
                voiceRecorder.stopRecording()
                voicePlayer.stopPlayback()

                // 녹음 파일 삭제
                _uiState.value.recordingFilePath?.let { filePath ->
                    val file = File(filePath)
                    if (file.exists()) {
                        file.delete()
                    }
                }

                // UI 상태 초기화
                _uiState.update {
                    it.copy(
                        recordingState = RecordingState.IDLE,
                        recordingDurationMs = 0L,
                        isPlayingRecording = false,
                        playbackPositionMs = 0L,
                        amplitudes = emptyList()
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        recordingState = RecordingState.IDLE,
                        recordingDurationMs = 0L,
                        isPlayingRecording = false,
                        playbackPositionMs = 0L,
                        amplitudes = emptyList()
                    )
                }
                _uiEffect.emit(VoiceRecordingUiEffect.ShowErrorToast(VoiceRecordingError.RESET_FAILED))
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceRecorder.stopRecording()
        voicePlayer.stopPlayback()
    }
}
