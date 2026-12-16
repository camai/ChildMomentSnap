package com.jg.childmomentsnap.feature.home.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jg.childmomentsnap.core.ui.component.home.MomentsArt
import com.jg.childmomentsnap.core.ui.component.home.MomentsIcon
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun VoiceMemo(
    enabled: Boolean,
    onTranscript: (String) -> Unit,
    onListening: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val canStart by rememberUpdatedState(enabled)
    val deliver by rememberUpdatedState(onTranscript)
    val listening by rememberUpdatedState(onListening)
    val session = remember(context, lifecycle) {
        VoiceSession(
            supported = { AndroidVoiceEngine.supported(context) },
            create = { AndroidVoiceEngine(context, it) },
            elapsedMillis = SystemClock::elapsedRealtime,
            onTranscript = { if (canStart) deliver(it) },
            onListening = { listening(it) }
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (canStart) {
            session.permissionResult(granted, lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        } else {
            session.cancel()
        }
    }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (canStart) session.resume()
                // The permission prompt itself can pause the Activity.
                Lifecycle.Event.ON_PAUSE -> if (session.state.active) session.cancel(VoiceProblem.INTERRUPTED)
                Lifecycle.Event.ON_STOP -> session.cancel()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.cancel()
        }
    }
    if (!enabled) SideEffect { session.cancel() }
    val state = session.state
    BackHandler(enabled = state.active) { session.cancel() }
    LaunchedEffect(session, state.active) {
        while (session.state.active) {
            delay(250)
            session.tick()
        }
    }

    var showNotice by remember(session, enabled) { mutableStateOf(false) }
    if (showNotice) {
        SpeechNotice(
            systemRetry = state.problem == VoiceProblem.LANGUAGE,
            onDismiss = { showNotice = false },
            onConfirm = {
                showNotice = false
                if (canStart && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    val mic = Manifest.permission.RECORD_AUDIO
                    session.request(context.checkSelfPermission(mic) == PackageManager.PERMISSION_GRANTED) {
                        try {
                            permission.launch(mic)
                        } catch (_: RuntimeException) {
                            session.cancel(VoiceProblem.PERMISSION)
                        }
                    }
                }
            }
        )
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.active) {
            Listening(state, onStop = session::stop, onCancel = { session.cancel() })
        } else {
            FilledTonalButton(
                enabled = enabled && state.phase == VoicePhase.IDLE,
                onClick = { showNotice = true },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                MomentsIcon(MomentsArt.MIC)
                Spacer(Modifier.width(8.dp))
                Text(if (state.problem == null) "말하기" else "다시 말하기")
            }
            state.problem?.let {
                Text(
                    text = it.message(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
}

@Composable
private fun SpeechNotice(systemRetry: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { MomentsIcon(MomentsArt.MIC) },
        title = { Text("말로 기록할까요?") },
        text = {
            Text(
                text = "Android 음성 인식 서비스가 목소리를 글로 바꿔요. 기기와 설정에 따라 " +
                    "외부 서버로 음성이 전송될 수 있어요. 이 앱은 원음을 보관하지 않아요.\n\n" +
                    "인식한 문장을 확인한 뒤에만 AI에 보낼 수 있어요.",
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text(if (systemRetry) "기본 음성 서비스로 말하기" else "말하기 시작") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("직접 입력") } }
    )
}

@Composable
private fun Listening(state: VoiceState, onStop: () -> Unit, onCancel: () -> Unit) {
    val label = when (state.phase) {
        VoicePhase.STARTING -> "마이크를 준비하고 있어요"
        VoicePhase.FINISHING -> "말씀하신 내용을 글로 바꾸고 있어요"
        else -> "듣고 있어요"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            String.format(Locale.ROOT, "%02d:%02d", state.seconds / 60, state.seconds % 60),
            style = MaterialTheme.typography.titleMedium
        )
    }
    if (state.phase == VoicePhase.LISTENING) {
        SoundLevels(state.levels)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.phase == VoicePhase.LISTENING) {
            Button(onClick = onStop, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("말하기 완료")
            }
        }
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("취소")
        }
    }
}

@Composable
private fun SoundLevels(levels: List<Float>) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = "마이크 음량" }
    ) {
        val count = 24
        val step = size.width / count
        val stroke = minOf(4.dp.toPx(), step * 0.6f)
        repeat(count) { index ->
            val level = levels.getOrNull(index - (count - levels.size)) ?: 0f
            val x = step * (index + 0.5f)
            val half = size.height * (0.04f + level * 0.38f)
            drawLine(
                color, Offset(x, center.y - half), Offset(x, center.y + half),
                strokeWidth = stroke, cap = StrokeCap.Round
            )
        }
    }
}

private fun VoiceProblem.message(): String = when (this) {
    VoiceProblem.PERMISSION -> "마이크 권한이 없어요. 직접 적거나 설정에서 마이크를 허용해 주세요."
    VoiceProblem.SILENCE -> "목소리를 듣지 못했어요. 다시 말하거나 직접 적어 주세요."
    VoiceProblem.UNSUPPORTED -> "이 기기에서 음성을 인식할 수 없어요. 직접 적어 주세요."
    VoiceProblem.LANGUAGE -> "기기에서 한국어를 인식할 수 없어요. 기본 음성 서비스로 다시 말하거나 직접 적어 주세요."
    VoiceProblem.INTERRUPTED -> "말하기를 중단했어요. 다시 말하거나 직접 적어 주세요."
    VoiceProblem.UNAVAILABLE -> "지금은 음성을 인식할 수 없어요. 잠시 후 다시 말하거나 직접 적어 주세요."
}
