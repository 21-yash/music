package com.synq.widgets.sports

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Background worker enqueued by FCM match events (other than `match_concluded`)
 * to refresh [SportsGlanceWidget] without hitting `Service.onDestroy` cancellation.
 */
@HiltWorker
class SportsWidgetRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val sportsWidgetSync: SportsWidgetSync,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        sportsWidgetSync.refreshFromNetwork(showSpinner = false)
        return Result.success()
    }
}
