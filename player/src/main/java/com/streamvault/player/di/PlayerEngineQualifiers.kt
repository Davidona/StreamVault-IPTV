package com.streamvault.player.di

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MainPlayerEngine

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AuxiliaryPlayerEngine

/** The small live preview: an auxiliary engine that a full-screen player can take over. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PreviewPlayerEngine
