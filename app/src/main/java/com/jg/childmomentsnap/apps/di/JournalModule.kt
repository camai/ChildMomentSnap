package com.jg.childmomentsnap.apps.di

import com.jg.childmomentsnap.apps.BuildConfig
import com.jg.childmomentsnap.core.data.cloud.ServiceSettings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object JournalModule {
    @Provides
    fun serviceSettings() = ServiceSettings(
        BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY, BuildConfig.DEBUG
    )
}
