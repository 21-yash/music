package com.synq.widgets

import com.synq.data.local.SportsPreferences
import com.synq.data.local.ThemePreferences
import com.synq.data.local.TokenStorage
import com.synq.data.repository.RecentlyPlayedRepository
import com.synq.features.music.playback.MusicPlayerManager
import com.synq.widgets.music.MusicWidgetSync
import com.synq.widgets.sports.SportsWidgetSync
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Hilt entry point for Glance widgets and ActionCallbacks, which are instantiated
 * by the AppWidget framework outside standard Android ViewModel/Service injection.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun musicPlayerManager(): MusicPlayerManager
    fun recentlyPlayedRepository(): RecentlyPlayedRepository
    fun themePreferences(): ThemePreferences
    fun sportsPreferences(): SportsPreferences
    fun tokenStorage(): TokenStorage
    fun widgetStateStore(): WidgetStateStore
    fun widgetPresence(): WidgetPresence
    fun musicWidgetSync(): MusicWidgetSync
    fun sportsWidgetSync(): SportsWidgetSync
}
