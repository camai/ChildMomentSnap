package com.jg.childmomentsnap.feature.moment.model

/**
 * 음성 녹음 관련 UI 이벤트
 * ViewModel에서 Screen으로 일회성 이벤트를 전달하기 위한 sealed class
 *
 * 저장 완료처럼 놓치면 안 되는 결과는 VoiceRecordingUiState로 전달한다.
 */
sealed interface VoiceRecordingUiEffect {
    /**
     * 에러 메시지 Toast 표시
     * @param errorType 에러 타입 (String Resource와 매핑)
     */
    data class ShowErrorToast(val errorType: VoiceRecordingError) : VoiceRecordingUiEffect
}
