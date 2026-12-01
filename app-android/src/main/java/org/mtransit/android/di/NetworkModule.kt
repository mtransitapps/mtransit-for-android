package org.mtransit.android.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import org.mtransit.android.commons.setupDefaultInterceptors
import org.mtransit.android.commons.setupTimeouts
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Singleton
    @Provides
    fun providesOkHttpClient(
        @ApplicationContext appContext: Context,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .setupTimeouts(large = true)
            .setupDefaultInterceptors(appContext.applicationContext)
            .build()
    }
}
