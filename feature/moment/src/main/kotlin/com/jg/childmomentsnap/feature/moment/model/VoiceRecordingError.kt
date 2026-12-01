package com.jg.childmomentsnap.feature.moment.model

/**
 * 음성 녹음 관련 에러 타입
 * String Resource ID와 매핑하여 사용
 */
enum class VoiceRecordingError {
    /** 녹음 파일 경로가 설정되지 않음 */
    RECORDING_FILE_PATH_NOT_SET,
    
    /** 녹음 시작 중 오류 */
    RECORDING_START_FAILED,
    
    /** 녹음 일시정지 중 오류 */
    RECORDING_PAUSE_FAILED,
    
    /** 녹음 재개 중 오류 */
    RECORDING_RESUME_FAILED,
    
    /** 녹음 정지 중 오류 */
    RECORDING_STOP_FAILED,
    
    /** 재생할 녹음 파일이 없음 */
    NO_RECORDING_FILE_TO_PLAY,
    
    /** 녹음 파일을 찾을 수 없음 */
    RECORDING_FILE_NOT_FOUND,
    
    /** 재생 시작 중 오류 */
    PLAYBACK_START_FAILED,
    
    /** 재생 중 오류 */
    PLAYBACK_ERROR,
    
    /** 재생 정지 중 오류 */
    PLAYBACK_STOP_FAILED,
    
    /** 리셋 중 오류 */
    RESET_FAILED,

    /** 이미지 파일 생성되어 있지 않음 */
    IMAGE_FILE_PATH_NOT_SET,

    /** AI 일기 생성 실패 */
    PHOTO_DIARY_GENERATION_FAILED,

    /** AI 일기 생성 제한 시간 초과 */
    PHOTO_DIARY_GENERATION_TIMEOUT,

    /** AI 일기 생성 중 네트워크 오류 */
    PHOTO_DIARY_GENERATION_NETWORK,

    /** AI 서버 요청 한도 초과 */
    PHOTO_DIARY_GENERATION_BUSY,

    /** 저장할 본문이 비어 있음 */
    EMPTY_CONTENT,

    /** 다이어리 저장 실패 */
    DIARY_SAVE_FAILED
}