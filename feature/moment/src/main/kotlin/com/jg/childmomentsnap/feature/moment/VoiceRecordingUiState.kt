package com.jg.childmomentsnap.feature.moment

import androidx.compose.runtime.Stable
import com.jg.childmomentsnap.core.model.EmotionKey
import com.jg.childmomentsnap.feature.moment.model.VoiceRecordingError

/** 사진 일기 작성 단계 */
enum class DiaryStep {
    /** 사진과 함께 AI에 보낼 이야기(음성 전사·텍스트)를 확인하는 단계 */
    INPUT,

    /** 생성된 초안 또는 직접 쓴 본문을 고치고 저장하는 단계 */
    REVIEW
}

/**
 * 사진 일기 작성(음성 입력 → 생성 → 검토·저장) 화면의 UI 상태
 */
@Stable
data class VoiceRecordingUiState(
    val recordingState: RecordingState = RecordingState.IDLE,
    val recordingDurationMs: Long = 0L,
    val recordingFilePath: String? = null,
    val isPlayingRecording: Boolean = false,
    val playbackPositionMs: Long = 0L,
    val amplitudes: List<Float> = emptyList(),
    val imageUri: String? = null,
    val step: DiaryStep = DiaryStep.INPUT,
    /** AI 입력으로 쓰는 이야기. 생성된 본문과 섞지 않는다. */
    val story: String = "",
    /** 저장할 일기 본문 */
    val editedContent: String = "",
    val emotionChips: List<EmotionKey> = emptyList(),
    val isGenerating: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val error: VoiceRecordingError? = null,
    /** 마지막 생성 시도(사진 읽기 포함)에 걸린 시간. 취소했거나 시도 전이면 null */
    val generationDurationMs: Long? = null
) {
    val content: String
        get() = if (step == DiaryStep.INPUT) story else editedContent

    val isProcessing: Boolean
        get() = isGenerating || isSaving

    val hasUnsavedChanges: Boolean
        get() = !isSaved && content.isNotBlank()

    /**
     * RecordingControlsState로 변환하는 편의 함수
     */
    fun toRecordingControlsState(): RecordingControlsState {
        return RecordingControlsState.fromRecordingState(recordingState)
    }
}
