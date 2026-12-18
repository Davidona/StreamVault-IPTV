package com.streamvault.app.di

import android.content.Context
import com.streamvault.app.R
import com.streamvault.domain.usecase.VirtualCategoryLabels
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Localized names for domain-generated virtual categories (every consumer shows the same label). */
@Module
@InstallIn(SingletonComponent::class)
object AppVirtualCategoryLabelsModule {
    @Provides
    @Singleton
    fun provideVirtualCategoryLabels(@ApplicationContext context: Context): VirtualCategoryLabels =
        object : VirtualCategoryLabels {
            override fun favorites(): String = context.getString(R.string.tv_channel_favorites_title)
        }
}
