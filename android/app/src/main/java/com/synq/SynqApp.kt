package com.synq

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.synq.core.network.NetworkMonitor
import com.synq.data.remote.api.NewPipeDownloader
import com.synq.features.sports.notifications.NotificationChannels
import com.synq.widgets.WidgetPresence
import com.synq.workers.SyncManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import javax.inject.Inject

/**
 * Application class.
 *
 * @HiltAndroidApp triggers Hilt's code generation for the dependency
 * injection container. All Hilt-injected components will use this
 * as the parent component.
 */
@HiltAndroidApp
class SynqApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var networkMonitor: NetworkMonitor

    @Inject
    lateinit var widgetPresence: WidgetPresence

    @Inject
    lateinit var musicWidgetSync: dagger.Lazy<com.synq.widgets.music.MusicWidgetSync>

    @Inject
    lateinit var sportsWidgetSync: dagger.Lazy<com.synq.widgets.sports.SportsWidgetSync>

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        
        // Initialize NewPipeExtractor
        // We use a clean OkHttpClient without AuthInterceptor so we don't leak app tokens to YouTube
        val cleanClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
            
        NewPipe.init(NewPipeDownloader(cleanClient))

        // Create notification channels early so OS Settings lists them immediately
        NotificationChannels.ensureCreated(this)

        // Start network monitoring & schedule periodic background library sync
        networkMonitor.startMonitoring()
        SyncManager.schedulePeriodicSync(this)

        // Start Glance widget observers only when widgets of that type are actually placed
        appScope.launch {
            if (widgetPresence.hasMusicWidgets()) {
                musicWidgetSync.get().start()
            }
            if (widgetPresence.hasSportsWidgets()) {
                sportsWidgetSync.get().start()
            }
        }
    }
}

