package com.jg.childmomentsnap.core.common.provider

interface ApiKeyProvider {
    fun getVisionApiKey(): String
    fun getGeminiApiKey(): String
    fun getGeminiModel(): String = DEFAULT_GEMINI_MODEL

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-3.8-flash"
    }
}
