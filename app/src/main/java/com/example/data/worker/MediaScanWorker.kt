package com.example.data.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppDatabase
import com.example.data.local.TaggedMediaEntity
import com.example.data.local.UserPreferencesRepository
import com.example.data.scanner.isLikelyScreenshot
import com.example.data.scanner.resolveMediaDateMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class MediaScanWorker(
    private val appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val WORK_NAME = "MediaScanWorker"
        const val CHANNEL_ID = "media_scan_channel"
        const val NOTIFICATION_ID = 1001

        const val KEY_DUPLICATES_COUNT = "duplicates_count"
        const val KEY_SCREENSHOTS_COUNT = "screenshots_count"
        const val KEY_TOTAL_TAGGED = "total_tagged"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            // Check Power Saving Mode (< 20% battery and not charging)
            if (isLowBattery(appContext)) {
                showPowerSavingNotification()
                return@withContext Result.success(
                    workDataOf("power_saving_paused" to true)
                )
            }

            val cleanupDao = AppDatabase.getInstance(appContext).cleanupDao()
            val prefs = UserPreferencesRepository(appContext).preferencesFlow.first()
            val keptIds = cleanupDao.getAllKeptMediaIds().toSet()

            val mediaItems = queryAllImages(appContext, keptIds)
            val taggedList = mutableListOf<TaggedMediaEntity>()
            val computedHashes = mutableMapOf<Long, String>()

            // 1. Exact Duplicate Detection — bucket by byte size first to avoid hashing unique files
            val sizeBuckets = mediaItems
                .filter { it.size > 0L }
                .groupBy { it.size }
                .filterValues { it.size >= 2 }

            var duplicateCount = 0
            for ((_, sameSizeItems) in sizeBuckets) {
                val hashMap = mutableMapOf<String, MutableList<ScannedImageInfo>>()
                for (item in sameSizeItems) {
                    val hash = computeFileHash(appContext, item.uri)
                    if (hash.isNotEmpty()) {
                        computedHashes[item.id] = hash
                        hashMap.getOrPut(hash) { mutableListOf() }.add(item)
                    }
                }
                for ((hash, itemsWithSameHash) in hashMap) {
                    if (itemsWithSameHash.size > 1) {
                        // Tag items after the first one as duplicates for potential deletion
                        itemsWithSameHash.drop(1).forEach { dupItem ->
                            duplicateCount++
                            taggedList.add(
                                TaggedMediaEntity(
                                    mediaId = dupItem.id,
                                    uriString = dupItem.uri.toString(),
                                    tagType = "DUPLICATE",
                                    fileHash = hash,
                                    tagReason = appContext.getString(R.string.worker_reason_duplicate, hash.take(8)),
                                    taggedAtMillis = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            }

            // 2. Screenshot Detection honoring configured minimum screenshot age
            val screenshotCutoffMillis = if (prefs.screenshotMinAgeDays <= 0) {
                Long.MAX_VALUE
            } else {
                System.currentTimeMillis() - (prefs.screenshotMinAgeDays.toLong() * 24 * 60 * 60 * 1000)
            }

            val displayMetrics = appContext.resources.displayMetrics
            val screenW = displayMetrics.widthPixels.toFloat()
            val screenH = displayMetrics.heightPixels.toFloat()
            val deviceScreenRatio = if (screenW > 0 && screenH > 0) {
                max(screenW, screenH) / min(screenW, screenH)
            } else {
                20f / 9f
            }

            // Standard mobile screenshot aspect ratios: 16:9, 18:9, 19.5:9, 20:9, 21:9
            val targetAspectRatios = listOf(16f / 9f, 18f / 9f, 19.5f / 9f, 20f / 9f, 21f / 9f, deviceScreenRatio)

            var screenshotCount = 0
            for (item in mediaItems) {
                if (item.width > 0 && item.height > 0) {
                    val isOldEnough = prefs.screenshotMinAgeDays <= 0 || item.dateTakenMillis < screenshotCutoffMillis
                    if (!isOldEnough) continue

                    val w = item.width.toFloat()
                    val h = item.height.toFloat()
                    val itemRatio = max(w, h) / min(w, h)

                    val isMatchingScreenRatio = targetAspectRatios.any { targetRatio ->
                        abs(itemRatio - targetRatio) < 0.04f
                    }

                    val isScreenshotCandidate = isLikelyScreenshot(
                        displayName = item.displayName,
                        relativePath = item.relativePath,
                        bucketName = item.bucketName
                    )

                    if (isMatchingScreenRatio && isScreenshotCandidate) {
                        if (taggedList.none { it.mediaId == item.id }) {
                            screenshotCount++
                            // Reuse previously computed hash if available instead of re-reading the file
                            val cachedHash = computedHashes[item.id].orEmpty()
                            taggedList.add(
                                TaggedMediaEntity(
                                    mediaId = item.id,
                                    uriString = item.uri.toString(),
                                    tagType = "SCREENSHOT",
                                    fileHash = cachedHash,
                                    tagReason = appContext.getString(
                                        R.string.worker_reason_screenshot,
                                        item.width,
                                        item.height,
                                        String.format(Locale.getDefault(), "%.2f", itemRatio)
                                    ),
                                    taggedAtMillis = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
            }

            // Replace tagged entities atomically so deleted/cleaned items do not remain stale
            cleanupDao.clearTaggedMedia()
            if (taggedList.isNotEmpty()) {
                cleanupDao.insertTaggedMedia(taggedList)
            }

            // Fire completion notification
            showNotification(duplicateCount, screenshotCount, taggedList.size)

            Result.success(
                workDataOf(
                    KEY_DUPLICATES_COUNT to duplicateCount,
                    KEY_SCREENSHOTS_COUNT to screenshotCount,
                    KEY_TOTAL_TAGGED to taggedList.size
                )
            )
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure()
        }
    }

    private fun queryAllImages(context: Context, keptIds: Set<Long>): List<ScannedImageInfo> {
        val list = mutableListOf<ScannedImageInfo>()
        val projectionList = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.Images.Media.RELATIVE_PATH)
        }
        val projection = projectionList.toTypedArray()

        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val dateTakenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val dateModifiedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val widthCol = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
                val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    -1
                }

                while (cursor.moveToNext()) {
                    val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                    if (keptIds.contains(id)) continue

                    val name = if (nameCol >= 0) {
                        cursor.getString(nameCol) ?: appContext.getString(R.string.default_photo_name)
                    } else {
                        appContext.getString(R.string.default_photo_name)
                    }
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    val rawTaken = if (dateTakenCol >= 0) cursor.getLong(dateTakenCol) else 0L
                    val modifiedMillis = if (dateModifiedCol >= 0) cursor.getLong(dateModifiedCol) * 1000L else 0L
                    val dateTakenMillis = resolveMediaDateMillis(rawTaken, modifiedMillis)
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "image/jpeg" else "image/jpeg"
                    val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                    val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                    val bucketName = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                    val relativePath = if (relPathCol >= 0) cursor.getString(relPathCol) else null
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

                    list.add(
                        ScannedImageInfo(
                            id = id,
                            uri = uri,
                            displayName = name,
                            size = size,
                            dateTakenMillis = dateTakenMillis,
                            mimeType = mime,
                            width = width,
                            height = height,
                            bucketName = bucketName,
                            relativePath = relativePath
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    private fun computeFileHash(context: Context, uri: Uri): String {
        return try {
            val digest = MessageDigest.getInstance("MD5")
            val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
            val maxBytesToHash = 4L * 1024 * 1024

            if (inputStream != null) {
                inputStream.use { stream ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    var totalRead = 0L

                    while (stream.read(buffer).also { bytesRead = it } != -1 && totalRead < maxBytesToHash) {
                        digest.update(buffer, 0, bytesRead)
                        totalRead += bytesRead
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            } else {
                val file = uri.path?.let { File(it) }
                if (file != null && file.exists()) {
                    file.inputStream().use { stream ->
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        var totalRead = 0L
                        while (stream.read(buffer).also { bytesRead = it } != -1 && totalRead < maxBytesToHash) {
                            digest.update(buffer, 0, bytesRead)
                            totalRead += bytesRead
                        }
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                } else {
                    ""
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }
    }

    private fun canPostNotifications(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createLaunchPendingIntent(): PendingIntent {
        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showNotification(duplicates: Int, screenshots: Int, total: Int) {
        if (!canPostNotifications()) return
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.media_scan_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = appContext.getString(R.string.media_scan_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        val contentText = if (total > 0) {
            appContext.getString(R.string.media_scan_notif_found, duplicates, screenshots)
        } else {
            appContext.getString(R.string.media_scan_notif_clean)
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(appContext.getString(R.string.media_scan_notif_title))
            .setContentText(contentText)
            .setContentIntent(createLaunchPendingIntent())
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }

    private fun isLowBattery(context: Context): Boolean {
        val batteryStatus: android.content.Intent? = android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED).let { filter ->
            context.registerReceiver(null, filter)
        }
        val level: Int = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale: Int = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return false
        val batteryPct: Float = level * 100 / scale.toFloat()

        val status: Int = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging: Boolean = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL

        return batteryPct < 20f && !isCharging
    }

    private fun showPowerSavingNotification() {
        if (!canPostNotifications()) return
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.media_scan_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = appContext.getString(R.string.media_scan_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(appContext.getString(R.string.power_saving_notif_title))
            .setContentText(appContext.getString(R.string.power_saving_notif_body))
            .setContentIntent(createLaunchPendingIntent())
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }
}

private data class ScannedImageInfo(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val size: Long,
    val dateTakenMillis: Long,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val bucketName: String? = null,
    val relativePath: String? = null
)
