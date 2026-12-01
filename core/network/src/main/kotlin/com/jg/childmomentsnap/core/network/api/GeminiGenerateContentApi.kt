package com.jg.childmomentsnap.core.network.api

import com.jg.childmomentsnap.core.network.model.gemini.GeminiGenerateContentRequestDto
import com.jg.childmomentsnap.core.network.model.gemini.GeminiGenerateContentResponseDto
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

interface GeminiGenerateContentApi {
    // 키는 URL(query)에 넣지 않고 헤더로만 보낸다.
    @POST("v1beta/models/{model}:generateContent")
    suspend fun generateContent(
        @Header("x-goog-api-key") apiKey: String,
        @Path("model") model: String,
        @Body request: GeminiGenerateContentRequestDto
    ): GeminiGenerateContentResponseDto
}
