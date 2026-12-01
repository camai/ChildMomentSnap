package com.jg.childmomentsnap.core.network.model.gemini

import kotlinx.serialization.Serializable

@Serializable
data class GeminiGenerateContentRequestDto(
    val contents: List<GeminiRequestContentDto>
)

// role에 기본값을 두면 encodeDefaults=false 설정에서 요청 본문에 빠진다.
@Serializable
data class GeminiRequestContentDto(
    val role: String,
    val parts: List<GeminiRequestPartDto>
)

@Serializable
data class GeminiRequestPartDto(
    val text: String
)

@Serializable
data class GeminiGenerateContentResponseDto(
    val candidates: List<GeminiCandidateDto> = emptyList(),
    val promptFeedback: GeminiPromptFeedbackDto? = null
)

@Serializable
data class GeminiCandidateDto(
    val content: GeminiResponseContentDto? = null,
    val finishReason: String? = null
)

@Serializable
data class GeminiResponseContentDto(
    val parts: List<GeminiResponsePartDto> = emptyList()
)

@Serializable
data class GeminiResponsePartDto(
    val text: String? = null,
    val thought: Boolean = false
)

@Serializable
data class GeminiPromptFeedbackDto(
    val blockReason: String? = null
)
