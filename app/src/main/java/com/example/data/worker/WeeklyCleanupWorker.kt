package com.example.data.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.data.model.MediaCategory
import com.example.data.scanner.MediaScannerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Background WorkManager task that runs weekly to scan for duplicate screenshots,
 * bursts, and out-of-focus clutter to keep device storage optimized automatically.
 */
class WeeklyCleanupWorker(
    private val appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val WORK_NAME = "WeeklyCleanupWorker"
        const val CHANNEL_ID = "weekly_cleanup_channel"
        const val NOTIFICATION_ID = 2002
        const val KEY_ITEMS_FOUND = "items_found"
        const val KEY_SCREENSHOTS_FOUND = "screenshots_found"
        const val KEY_BYTES_RECLAIMABLE = "bytes_reclaimable"
        const val KEY_NOTIFIED = "notified"
        const val KEY_THRESHOLD_USED = "threshold_used"
        const val DEFAULT_CLUTTER_NOTIFY_THRESHOLD = UserPreferences.DEFAULT_WEEKLY_NOTIFY_THRESHOLD

        /**
         * Schedules the periodic weekly WorkManager scan with battery constraints and flex interval.
         */
        fun scheduleWeeklyScan(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()

            val periodicRequest = PeriodicWorkRequestBuilder<WeeklyCleanupWorker>(
                7, TimeUnit.DAYS,
                12, TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .addTag(WORK_NAME)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicRequest
            )
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val database = AppDatabase.getInstance(appContext)
            val prefs = UserPreferencesRepository(appContext).preferencesFlow.first()
            val threshold = prefs.weeklyNotifyThreshold.coerceAtLeast(1)

            val repository = MediaScannerRepository(appContext, database.cleanupDao())
            val summaries = repository.scanMedia(thresholds = prefs.scanThresholds) { }

            val screenshotSummary = summaries.firstOrNull { it.category == MediaCategory.OLD_SCREENSHOTS }
            val duplicateSummary = summaries.firstOrNull { it.category == MediaCategory.SIMILAR_BURSTS }
            val blurrySummary = summaries.firstOrNull { it.category == MediaCategory.BLURRY_PHOTOS }

            val screenshotCount = screenshotSummary?.count ?: 0
            // Count only non-best burst photos as clutter
            val duplicateItems = duplicateSummary?.items?.filter { !it.isBestInBurst } ?: emptyList()
            val duplicateCount = duplicateItems.size
            val blurryCount = blurrySummary?.count ?: 0

            val totalClutterCount = screenshotCount + duplicateCount + blurryCount
            val totalReclaimableBytes = (screenshotSummary?.totalSizeBytes ?: 0L) +
                    duplicateItems.sumOf { it.sizeBytes } +
                    (blurrySummary?.totalSizeBytes ?: 0L)

            var didNotify = false
            if (totalClutterCount >= threshold) {
                didNotify = showWeeklyNotification(totalClutterCount, screenshotCount + duplicateCount, blurryCount)
            }

            Result.success(
                workDataOf(
                    KEY_ITEMS_FOUND to totalClutterCount,
                    KEY_SCREENSHOTS_FOUND to (screenshotCount + duplicateCount),
                    KEY_BYTES_RECLAIMABLE to totalReclaimableBytes,
                    KEY_NOTIFIED to didNotify,
                    KEY_THRESHOLD_USED to threshold
                )
            )
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure()
        }
    }

    private fun showWeeklyNotification(total: Int, screenshotsAndDups: Int, blurry: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channelName = appContext.getString(R.string.weekly_scan_title)
            val channelDesc = appContext.getString(R.string.weekly_scan_desc)
            val channel = NotificationChannel(
                CHANNEL_ID,
                channelName,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = channelDesc
            }
            manager.createNotificationChannel(channel)
        }

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notificationTitle = appContext.getString(R.string.weekly_scan_notification_title)
        val notificationText = appContext.getString(R.string.weekly_scan_notification_body, total, screenshotsAndDups, blurry)

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(notificationTitle)
            .setContentText(notificationText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationText))
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        return try {
            manager.notify(NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            e.printStackTrace()
            false
        }
    }
}
