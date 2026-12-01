package com.jg.childmomentsnap.feature.moment.screen

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.flowWithLifecycle
import com.jg.childmomentsnap.core.ui.permissions.AppPermissions
import com.jg.childmomentsnap.core.ui.permissions.hasAllPermissions
import com.jg.childmomentsnap.feature.moment.R
import com.jg.childmomentsnap.feature.moment.RecordingState
import com.jg.childmomentsnap.feature.moment.model.VoiceRecordingError
import com.jg.childmomentsnap.feature.moment.model.VoiceRecordingUiEffect
import com.jg.childmomentsnap.feature.moment.util.rememberSpeechToTextManager
import com.jg.childmomentsnap.feature.moment.viewmodel.VoiceRecordingViewModel
import kotlinx.coroutines.delay

private const val FILE_NAME = "recording.mp4"
private const val STT_FINAL_RESULT_TIMEOUT_MS = 3_000L

/**
 * RecordingScreen의 Navigation Entry Point
 *
 * 이미지 URI는 Navigation 인자로, 작성 중인 내용은 ViewModel의 SavedStateHandle로 복원합니다.
 */
@Composable
fun RecordingRoute(
    imageUri: String,
    onBackClick: () -> Unit,
    onCompleted: () -> Unit,
    viewModel: VoiceRecordingViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val speechToTextManager = rememberSpeechToTextManager()
    val sttState by speechToTextManager.state.collectAsStateWithLifecycle()

    // 음성 권한 요청 Launcher
    val voicePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { _ -> }
    )

    // 권한 상태 확인
    var hasVoicePermission by remember {
        mutableStateOf(context.hasAllPermissions(AppPermissions.Groups.getVoicePermissions()))
    }
    // 권한 창이나 설정에서 돌아왔을 때도 반영한다.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasVoicePermission =
            context.hasAllPermissions(AppPermissions.Groups.getVoicePermissions())
    }
    // 화면을 벗어나면 음성 인식이 멈추므로 녹음 상태와 타이머도 함께 멈춘다.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.pauseSttListeningState()
    }

    // 초기 설정
    LaunchedEffect(Unit) {
        // 녹음 파일 경로 설정
        val recordingFilePath = "${context.externalCacheDir?.absolutePath}/$FILE_NAME"
        viewModel.initialize(
            uri = imageUri,
            filePath = recordingFilePath
        )
    }

    // 오류가 바뀔 때 같은 문장이 다시 붙지 않도록 인식 결과와 오류를 따로 처리한다.
    LaunchedEffect(sttState.spokenText) {
        if (sttState.spokenText.isNotBlank()) {
            viewModel.appendSttResult(sttState.spokenText)

            if (viewModel.uiState.value.recordingState == RecordingState.RECODING) {
                speechToTextManager.startListening()
            }
        }
    }

    LaunchedEffect(sttState.error) {
        sttState.error?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.pauseSttListeningState()
            speechToTextManager.clearError()
        }
    }

    LaunchedEffect(sttState.isFinalizing) {
        if (sttState.isFinalizing) {
            delay(STT_FINAL_RESULT_TIMEOUT_MS)
            speechToTextManager.abandonFinalResult()
        }
    }

    // 백그라운드에서 저장이 끝나도 화면으로 돌아왔을 때 완료 처리한다.
    LaunchedEffect(uiState.isSaved) {
        if (uiState.isSaved) onCompleted()
    }

    LaunchedEffect(sttState.isSpeaking) {
        if (sttState.isSpeaking) {
            speechToTextManager.amplitude.collect { normalizedRms ->
                viewModel.updateSttAmplitude(normalizedRms)
            }
        }
    }

    // UI Effects 처리
    LaunchedEffect(Unit) {
        viewModel.uiEffect
            .flowWithLifecycle(lifecycleOwner.lifecycle, Lifecycle.State.STARTED)
            .collect { effect ->
                when (effect) {
                    is VoiceRecordingUiEffect.ShowErrorToast -> {
                        val message = getVoiceRecordingErrorMessage(context, effect.errorType)
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
    }

    RecordingScreen(
        capturedPhotoPath = imageUri,
        step = uiState.step,
        content = uiState.content,
        onContentChange = viewModel::updateContent,
        state = uiState.toRecordingControlsState(),
        amplitudes = uiState.amplitudes,
        onRecordingStart = {
            speechToTextManager.startListening()
            viewModel.startSttListeningState()
        },
        onRecordingPause = {
            speechToTextManager.stopListening()
            viewModel.pauseSttListeningState()
        },
        onRecordingResume = {
            speechToTextManager.startListening()
            viewModel.resumeSttListeningState()
        },
        onRecordingStop = {
            speechToTextManager.stopListening()
            viewModel.stopSttListeningState()
        },
        onPlaybackStart = viewModel::playRecording,
        onPlaybackStop = viewModel::stopPlayback,
        isGenerating = uiState.isGenerating,
        isSaving = uiState.isSaving,
        isVoiceFinalizing = sttState.isFinalizing,
        hasUnsavedChanges = uiState.hasUnsavedChanges,
        errorMessage = uiState.error?.let { getVoiceRecordingErrorMessage(context, it) },
        onGenerate = viewModel::generateDiary,
        onCancelGeneration = viewModel::cancelGeneration,
        onWriteManually = viewModel::writeManually,
        onSave = viewModel::saveDiary,
        emotionChips = uiState.emotionChips,
        hasVoicePermission = hasVoicePermission,
        onRequestVoicePermission = {
            voicePermissionLauncher.launch(
                AppPermissions.Groups.getVoicePermissions().toTypedArray()
            )
        },
        onBackClick = onBackClick
    )
}

/**
 * VoiceRecordingError enum을 String Resource 기반 에러 메시지로 변환
 */
private fun getVoiceRecordingErrorMessage(
    context: Context,
    errorType: VoiceRecordingError
): String {
    return when (errorType) {
        VoiceRecordingError.RECORDING_FILE_PATH_NOT_SET ->
            context.getString(R.string.feature_moment_error_recording_file_path_not_set)

        VoiceRecordingError.RECORDING_START_FAILED ->
            context.getString(R.string.feature_moment_error_recording_start_failed)

        VoiceRecordingError.RECORDING_PAUSE_FAILED ->
            context.getString(R.string.feature_moment_error_recording_pause_failed)

        VoiceRecordingError.RECORDING_RESUME_FAILED ->
            context.getString(R.string.feature_moment_error_recording_resume_failed)

        VoiceRecordingError.RECORDING_STOP_FAILED ->
            context.getString(R.string.feature_moment_error_recording_stop_failed)

        VoiceRecordingError.NO_RECORDING_FILE_TO_PLAY ->
            context.getString(R.string.feature_moment_error_no_recording_file_to_play)

        VoiceRecordingError.RECORDING_FILE_NOT_FOUND ->
            context.getString(R.string.feature_moment_error_recording_file_not_found)

        VoiceRecordingError.PLAYBACK_START_FAILED ->
            context.getString(R.string.feature_moment_error_playback_start_failed)

        VoiceRecordingError.PLAYBACK_ERROR ->
            context.getString(R.string.feature_moment_error_playback_error)

        VoiceRecordingError.PLAYBACK_STOP_FAILED ->
            context.getString(R.string.feature_moment_error_playback_stop_failed)

        VoiceRecordingError.RESET_FAILED ->
            context.getString(R.string.feature_moment_error_reset_failed)

        VoiceRecordingError.IMAGE_FILE_PATH_NOT_SET ->
            context.getString(R.string.feature_moment_error_image_path_not_set)

        VoiceRecordingError.PHOTO_DIARY_GENERATION_FAILED ->
            context.getString(R.string.feature_moment_error_photo_diary)

        VoiceRecordingError.PHOTO_DIARY_GENERATION_TIMEOUT ->
            context.getString(R.string.feature_moment_error_photo_diary_timeout)

        VoiceRecordingError.PHOTO_DIARY_GENERATION_NETWORK ->
            context.getString(R.string.feature_moment_error_photo_diary_network)

        VoiceRecordingError.PHOTO_DIARY_GENERATION_BUSY ->
            context.getString(R.string.feature_moment_error_photo_diary_busy)

        VoiceRecordingError.EMPTY_CONTENT ->
            context.getString(R.string.feature_moment_error_empty_content)

        VoiceRecordingError.DIARY_SAVE_FAILED ->
            context.getString(R.string.feature_moment_error_diary_save_failed)
    }
}
