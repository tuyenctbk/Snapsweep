package com.example.data.scanner

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.R
import com.example.data.analyzer.ImageAnalyzer
import com.example.data.local.CleanupDao
import com.example.data.local.MediaAnalysisCacheEntity
import com.example.data.model.CategorySummary
import com.example.data.model.MediaCategory
import com.example.data.model.MediaItem
import com.example.data.model.ScanThresholds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Calendar
import kotlin.math.abs

/**
 * Resolves a reliable media timestamp: prefers DATE_TAKEN, falls back to DATE_MODIFIED (in millis),
 * and only uses current wall clock if MediaStore provides neither.
 */
internal fun resolveMediaDateMillis(
    dateTakenMillis: Long,
    dateModifiedMillis: Long,
    fallbackNowMillis: Long = System.currentTimeMillis()
): Long {
    return when {
        dateTakenMillis > 0L -> dateTakenMillis
        dateModifiedMillis > 0L -> dateModifiedMillis
        else -> fallbackNowMillis
    }
}

/**
 * Identifies genuine screenshots from filename/folder metadata instead of flagging every PNG file.
 */
internal fun isLikelyScreenshot(
    displayName: String,
    relativePath: String?,
    bucketName: String?
): Boolean {
    val nameLower = displayName.lowercase()
    val pathLower = relativePath.orEmpty().lowercase()
    val bucketLower = bucketName.orEmpty().lowercase()
    return nameLower.contains("screenshot") ||
        nameLower.contains("screen_shot") ||
        nameLower.contains("screencap") ||
        nameLower.contains("screen capture") ||
        pathLower.contains("screenshot") ||
        bucketLower.contains("screenshot")
}

class MediaScannerRepository(
    private val context: Context,
    private val cleanupDao: CleanupDao
) {

    suspend fun scanMedia(
        thresholds: ScanThresholds = ScanThresholds(),
        onProgress: (Float) -> Unit
    ): List<CategorySummary> = withContext(Dispatchers.IO) {
        val keptIds = cleanupDao.getAllKeptMediaIds().toSet()
        val analysisCache = cleanupDao.getAllAnalysisCache().associateBy { it.mediaId }

        onProgress(0.1f)
        val rawItems = queryMediaStore(keptIds, analysisCache, thresholds, onProgress)
        onProgress(0.8f)

        val categoryMap = MediaCategory.entries.associateWith { mutableListOf<MediaItem>() }
        for (item in rawItems) {
            categoryMap[item.category]?.add(item)
        }

        val summaries = categoryMap.map { (cat, items) ->
            val sortedItems = if (cat == MediaCategory.SIMILAR_BURSTS) {
                items.sortedWith(
                    compareByDescending<MediaItem> { it.burstGroupId?.startsWith("exact_dup_") == true }
                        .thenByDescending { it.dateTakenMillis / 15_000L }
                        .thenBy { it.burstGroupId ?: "" }
                        .thenByDescending { it.isBestInBurst }
                        .thenByDescending { it.blurScore }
                )
            } else {
                items.sortedByDescending { it.dateTakenMillis }
            }
            CategorySummary(
                category = cat,
                count = sortedItems.size,
                totalSizeBytes = sortedItems.sumOf { it.sizeBytes },
                items = sortedItems
            )
        }

        onProgress(1.0f)
        summaries
    }

    private class AnalyzedImage(
        val item: MediaItem,
        val matchedFallbackCategory: Boolean,
        val hash: String,
        val dateTakenMillis: Long,
        var burstGroupId: String? = null
    )

    private suspend fun queryMediaStore(
        keptIds: Set<Long>,
        analysisCache: Map<Long, MediaAnalysisCacheEntity>,
        thresholds: ScanThresholds,
        onProgress: (Float) -> Unit
    ): List<MediaItem> {
        val mediaList = mutableListOf<MediaItem>()
        val cacheUpdates = mutableListOf<MediaAnalysisCacheEntity>()

        val projectionList = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.MediaColumns.RELATIVE_PATH)
        }
        val projection = projectionList.toTypedArray()

        val screenshotCutoffMillis = if (thresholds.screenshotMinAgeDays <= 0) {
            Long.MAX_VALUE
        } else {
            System.currentTimeMillis() - (thresholds.screenshotMinAgeDays.toLong() * 24 * 60 * 60 * 1000)
        }
        val heavyMediaMinBytes = thresholds.heavyMediaMinMb.toLong() * 1024 * 1024
        val blurThreshold = thresholds.blurSensitivity.scoreThreshold
        val calendar = Calendar.getInstance()
        val currentMonth = calendar.get(Calendar.MONTH)
        val currentDay = calendar.get(Calendar.DAY_OF_MONTH)
        val currentYear = calendar.get(Calendar.YEAR)

        // Query Images (positive roomMediaId) sorted by DATE_MODIFIED DESC so missing DATE_TAKEN photos stay grouped properly
        val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        try {
            context.contentResolver.query(
                imageUri,
                projection,
                null,
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val totalRows = cursor.count.coerceAtLeast(1)
                var processedRows = 0
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                val modifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val widthColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val heightColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val bucketColumn = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val relPathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else {
                    -1
                }

                val recentWindow = mutableListOf<AnalyzedImage>()
                val analyzedImages = mutableListOf<AnalyzedImage>()
                var burstGroupCounter = 0

                while (cursor.moveToNext()) {
                    processedRows++
                    if (processedRows % 25 == 0 || processedRows == totalRows) {
                        val fraction = processedRows.toFloat() / totalRows.toFloat()
                        onProgress(0.1f + fraction * 0.65f)
                    }
                    val id = cursor.getLong(idColumn)
                    if (keptIds.contains(id)) continue

                    val name = cursor.getString(nameColumn) ?: context.getString(R.string.default_photo_name)
                    val size = cursor.getLong(sizeColumn)
                    val rawDateTaken = cursor.getLong(dateColumn)
                    // MediaStore DATE_MODIFIED is in seconds; normalize to millis
                    val dateModifiedMillis = if (modifiedColumn >= 0) {
                        cursor.getLong(modifiedColumn) * 1000L
                    } else {
                        0L
                    }
                    val dateTaken = resolveMediaDateMillis(rawDateTaken, dateModifiedMillis)
                    val width = cursor.getInt(widthColumn)
                    val height = cursor.getInt(heightColumn)
                    val bucketName = if (bucketColumn >= 0) cursor.getString(bucketColumn) else null
                    val relativePath = if (relPathColumn >= 0) cursor.getString(relPathColumn) else null

                    val contentUri = ContentUris.withAppendedId(imageUri, id)

                    val isScreenshot = isLikelyScreenshot(
                        displayName = name,
                        relativePath = relativePath,
                        bucketName = bucketName
                    )

                    val itemCalendar = Calendar.getInstance().apply { timeInMillis = dateTaken }
                    val isOnThisDay = itemCalendar.get(Calendar.MONTH) == currentMonth &&
                        itemCalendar.get(Calendar.DAY_OF_MONTH) == currentDay &&
                        itemCalendar.get(Calendar.YEAR) < currentYear

                    when {
                        isScreenshot && (thresholds.screenshotMinAgeDays <= 0 || dateTaken < screenshotCutoffMillis) -> {
                            mediaList.add(
                                MediaItem(
                                    id = id,
                                    uri = contentUri,
                                    title = name,
                                    sizeBytes = size,
                                    dateTakenMillis = dateTaken,
                                    category = MediaCategory.OLD_SCREENSHOTS,
                                    width = width,
                                    height = height,
                                    blurScore = 150f,
                                    isVideo = false
                                )
                            )
                        }
                        isScreenshot -> {
                            // Skip recent screenshots below configured minimum age
                        }
                        size > heavyMediaMinBytes -> {
                            mediaList.add(
                                MediaItem(
                                    id = id,
                                    uri = contentUri,
                                    title = name,
                                    sizeBytes = size,
                                    dateTakenMillis = dateTaken,
                                    category = MediaCategory.HEAVY_MEDIA,
                                    width = width,
                                    height = height,
                                    blurScore = 150f,
                                    isVideo = false
                                )
                            )
                        }
                        else -> {
                            val cached = analysisCache[id]
                            val finalBlurScore: Float
                            val hash: String
                            val mlCategory: MediaCategory?

                            if (cached != null && dateModifiedMillis > 0L && cached.dateModifiedMillis == dateModifiedMillis) {
                                // Cache hit — skip expensive thumbnail decode & pixel analysis
                                finalBlurScore = cached.blurScore
                                hash = cached.perceptualHash
                                mlCategory = cached.mlCategoryName?.let { nameKey ->
                                    MediaCategory.entries.firstOrNull { it.name == nameKey }
                                }
                            } else {
                                var computedBlur = 150f
                                var computedHash = ""
                                var computedMl: MediaCategory? = null

                                val thumb = loadThumbnail(context, contentUri)
                                if (thumb != null) {
                                    try {
                                        computedBlur = ImageAnalyzer.calculateBlurScore(thumb)
                                        computedHash = ImageAnalyzer.computePerceptualHash(thumb)
                                        computedMl = ImageAnalyzer.classifySmartCategory(thumb, name)
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    } finally {
                                        if (!thumb.isRecycled) thumb.recycle()
                                    }
                                }

                                finalBlurScore = computedBlur
                                hash = computedHash
                                mlCategory = computedMl

                                if (dateModifiedMillis > 0L) {
                                    cacheUpdates.add(
                                        MediaAnalysisCacheEntity(
                                            mediaId = id,
                                            dateModifiedMillis = dateModifiedMillis,
                                            blurScore = finalBlurScore,
                                            perceptualHash = hash,
                                            mlCategoryName = mlCategory?.name,
                                            updatedAtMillis = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }

                            // Clutter checks run before On This Day so memories never hide blurry/duplicate clutter
                            val fallbackCategory = when {
                                finalBlurScore < blurThreshold -> MediaCategory.BLURRY_PHOTOS
                                isOnThisDay -> MediaCategory.ON_THIS_DAY
                                mlCategory != null -> mlCategory
                                name.contains("receipt", ignoreCase = true) ||
                                    name.contains("doc", ignoreCase = true) -> MediaCategory.RECEIPTS_DOCS
                                else -> null
                            }

                            val analyzed = AnalyzedImage(
                                item = MediaItem(
                                    id = id,
                                    uri = contentUri,
                                    title = name,
                                    sizeBytes = size,
                                    dateTakenMillis = dateTaken,
                                    category = fallbackCategory ?: MediaCategory.SIMILAR_BURSTS,
                                    width = width,
                                    height = height,
                                    blurScore = finalBlurScore,
                                    hash = hash,
                                    isVideo = false
                                ),
                                matchedFallbackCategory = fallbackCategory != null,
                                hash = hash,
                                dateTakenMillis = dateTaken
                            )

                            if (hash.isNotEmpty()) {
                                val match = recentWindow.firstOrNull { prev ->
                                    abs(dateTaken - prev.dateTakenMillis) < 15_000L &&
                                        ImageAnalyzer.hammingDistance(hash, prev.hash) <= 8
                                }
                                if (match != null) {
                                    val groupId = match.burstGroupId ?: run {
                                        burstGroupCounter++
                                        "burst_$burstGroupCounter".also { match.burstGroupId = it }
                                    }
                                    analyzed.burstGroupId = groupId
                                }
                                recentWindow.add(analyzed)
                                if (recentWindow.size > 25) {
                                    recentWindow.removeAt(0)
                                }
                            }

                            analyzedImages.add(analyzed)
                        }
                    }
                }

                // 1. Exact duplicate detection across all dates (only hash files sharing identical byte size)
                val emittedGroupIds = mutableSetOf<Long>()
                var exactDupCounter = 0
                val sizeBuckets = analyzedImages
                    .filter { it.item.sizeBytes > 0L }
                    .groupBy { it.item.sizeBytes }
                    .filterValues { it.size >= 2 }

                for ((_, sameSizeItems) in sizeBuckets) {
                    val md5Buckets = mutableMapOf<String, MutableList<AnalyzedImage>>()
                    for (candidate in sameSizeItems) {
                        val md5 = computeExactMd5(context, candidate.item.uri)
                        if (md5.isNotEmpty()) {
                            md5Buckets.getOrPut(md5) { mutableListOf() }.add(candidate)
                        }
                    }
                    for ((md5, exactMatches) in md5Buckets) {
                        if (exactMatches.size < 2) continue
                        exactDupCounter++
                        val groupId = "exact_dup_$exactDupCounter"
                        val ranked = exactMatches.map { it.item }.sortedWith(
                            compareByDescending<MediaItem> { it.blurScore }
                                .thenByDescending { it.width.toLong() * it.height.toLong() }
                                .thenByDescending { it.dateTakenMillis }
                                .thenBy { it.id }
                        )
                        ranked.forEachIndexed { index, item ->
                            emittedGroupIds.add(item.id)
                            mediaList.add(
                                item.copy(
                                    category = MediaCategory.SIMILAR_BURSTS,
                                    hash = md5,
                                    burstGroupId = groupId,
                                    isBestInBurst = index == 0
                                )
                            )
                        }
                    }
                }

                // 2. Reconcile visual burst groups (skip images already emitted in an exact duplicate group)
                val burstGroups = analyzedImages
                    .filter { it.burstGroupId != null && !emittedGroupIds.contains(it.item.id) }
                    .groupBy { it.burstGroupId!! }

                for ((groupId, members) in burstGroups) {
                    if (members.size < 2) continue
                    val ranked = members.map { it.item }.sortedWith(
                        compareByDescending<MediaItem> { it.blurScore }
                            .thenByDescending { it.width.toLong() * it.height.toLong() }
                            .thenByDescending { it.sizeBytes }
                    )
                    ranked.forEachIndexed { index, item ->
                        emittedGroupIds.add(item.id)
                        mediaList.add(
                            item.copy(
                                category = MediaCategory.SIMILAR_BURSTS,
                                burstGroupId = groupId,
                                isBestInBurst = index == 0
                            )
                        )
                    }
                }

                // 3. Emit remaining non-duplicate images that matched a fallback category
                for (candidate in analyzedImages) {
                    if (emittedGroupIds.contains(candidate.item.id)) continue
                    if (!candidate.matchedFallbackCategory) continue
                    mediaList.add(candidate.item.copy(burstGroupId = null, isBestInBurst = false))
                }
            }
        } catch (e: SecurityException) {
            e.printStackTrace()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Persist newly computed cache entries in one batch
        if (cacheUpdates.isNotEmpty()) {
            cleanupDao.upsertAnalysisCache(cacheUpdates)
        }

        // Query Videos > configured heavyMediaMinMb (negative roomMediaId prevents collisions with image IDs)
        val videoProjection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        val videoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        try {
            context.contentResolver.query(
                videoUri,
                videoProjection,
                "${MediaStore.MediaColumns.SIZE} > ?",
                arrayOf("$heavyMediaMinBytes"),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                val modifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn)
                    val videoRoomId = -id
                    if (keptIds.contains(videoRoomId)) continue

                    val name = cursor.getString(nameColumn) ?: context.getString(R.string.default_video_name)
                    val size = cursor.getLong(sizeColumn)
                    val rawDateTaken = cursor.getLong(dateColumn)
                    val dateModifiedMillis = if (modifiedColumn >= 0) {
                        cursor.getLong(modifiedColumn) * 1000L
                    } else {
                        0L
                    }
                    val dateTaken = resolveMediaDateMillis(rawDateTaken, dateModifiedMillis)

                    val contentUri = ContentUris.withAppendedId(videoUri, id)

                    mediaList.add(
                        MediaItem(
                            id = id,
                            uri = contentUri,
                            title = name,
                            sizeBytes = size,
                            dateTakenMillis = dateTaken,
                            category = MediaCategory.HEAVY_MEDIA,
                            isVideo = true
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            e.printStackTrace()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return mediaList
    }

    private fun computeExactMd5(context: Context, uri: Uri): String {
        return try {
            val digest = MessageDigest.getInstance("MD5")
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(16 * 1024)
                var bytesRead: Int
                while (stream.read(buffer).also { bytesRead = it } != -1) {
                    digest.update(buffer, 0, bytesRead)
                }
            } ?: return ""
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    private fun loadThumbnail(context: Context, uri: Uri): Bitmap? {
        return try {
            val contentResolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentResolver.loadThumbnail(uri, android.util.Size(128, 128), null)
            } else {
                val options = android.graphics.BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                val boundsOpened = contentResolver.openInputStream(uri)?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream, null, options)
                    true
                } ?: false
                if (!boundsOpened) return null

                val targetSize = 128
                var scale = 1
                while (options.outWidth / scale / 2 >= targetSize && options.outHeight / scale / 2 >= targetSize) {
                    scale *= 2
                }

                val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = scale
                }
                contentResolver.openInputStream(uri)?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream, null, decodeOptions)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}
