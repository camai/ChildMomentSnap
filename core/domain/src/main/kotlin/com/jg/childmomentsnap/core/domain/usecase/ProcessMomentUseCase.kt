package com.jg.childmomentsnap.core.domain.usecase

import com.jg.childmomentsnap.core.common.result.safeRunCatching
import com.jg.childmomentsnap.core.domain.repository.PhotoRepository
import com.jg.childmomentsnap.core.domain.repository.VoiceRepository
import com.jg.childmomentsnap.core.model.MomentData
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File
import javax.inject.Inject

class ProcessMomentUseCase @Inject constructor(
    private val photoRepository: PhotoRepository,
    private val voiceRepository: VoiceRepository
) {
    // async 실패는 coroutineScope 자체를 실패시키므로 scope 바깥에서 잡아야 Result로 전달된다.
    suspend operator fun invoke(imageBytes: ByteArray, voiceFile: File): Result<MomentData> =
        safeRunCatching {
            coroutineScope {
                val analysis = async { photoRepository.analyzeImage(imageBytes) }
                val transcription = async { voiceRepository.transcribe(voiceFile) }

                MomentData(
                    analysis = analysis.await(),
                    transcription = transcription.await()
                )
            }
        }
}
