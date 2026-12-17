package com.lolremote.di

import android.content.Context
import com.lolremote.data.assets.DataDragonRepository
import com.lolremote.data.discovery.LanDiscoveryManager
import com.lolremote.data.storage.PairedServerStore
import com.lolremote.data.storage.RunePresetStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Provides
    @Singleton
    fun providePairedServerStore(
        @ApplicationContext context: Context,
        json: Json
    ): PairedServerStore = PairedServerStore(context, json)

    @Provides
    @Singleton
    fun provideRunePresetStore(
        @ApplicationContext context: Context,
        json: Json
    ): RunePresetStore = RunePresetStore(context, json)

    @Provides
    @Singleton
    fun provideLanDiscoveryManager(
        @ApplicationContext context: Context
    ): LanDiscoveryManager = LanDiscoveryManager(context)

    @Provides
    @Singleton
    fun provideDataDragonRepository(
        @ApplicationContext context: Context,
        json: Json
    ): DataDragonRepository = DataDragonRepository(context, json)
}
