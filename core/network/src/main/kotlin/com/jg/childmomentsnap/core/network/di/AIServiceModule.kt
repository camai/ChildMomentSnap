package com.jg.childmomentsnap.core.network.di

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.jg.childmomentsnap.core.network.api.GeminiGenerateContentApi
import com.jg.childmomentsnap.core.network.service.GeminiApiService
import com.jg.childmomentsnap.core.network.service.GeminiApiServiceImpl
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AIServiceBindingModule {
    @Binds
    abstract fun bindGeminiApiService(geminiApiService: GeminiApiServiceImpl): GeminiApiService
}

@Module
@InstallIn(SingletonComponent::class)
object AIServiceProviderModule {
    private const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/"

    @Provides
    @Singleton
    fun provideGeminiGenerateContentApi(
        okHttpClient: OkHttpClient,
        json: Json
    ): GeminiGenerateContentApi = Retrofit.Builder()
        .baseUrl(GEMINI_BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(GeminiGenerateContentApi::class.java)
}
