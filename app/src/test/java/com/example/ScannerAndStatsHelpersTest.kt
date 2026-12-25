package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.example.data.analyzer.ImageAnalyzer
import com.example.data.model.BlurSensitivity
import com.example.data.model.CategorySummary
import com.example.data.model.MediaCategory
import com.example.data.model.MediaItem
import com.example.data.model.MonthlyCleanupStats
import com.example.data.model.ScanThresholds
import com.example.data.model.StorageStats
import com.example.data.model.calculateUpdatedStreak
import com.example.data.model.formatStorageBytes
import com.example.data.model.startOfCurrentMonthMillis
import com.example.data.scanner.isLikelyScreenshot
import com.example.data.scanner.resolveMediaDateMillis
import com.example.ui.components.buildStorageChartSlices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ScannerAndStatsHelpersTest {

    @Test
    fun isLikelyScreenshot_detectsScreenshotNamesAndFolders() {
        assertTrue(isLikelyScreenshot("Screenshot_20261201-120000.png", "Pictures/", "Pictures"))
        assertTrue(isLikelyScreenshot("Screen_Shot_01.jpg", null, null))
        assertTrue(isLikelyScreenshot("screencap_2026.png", null, null))
        assertTrue(isLikelyScreenshot("capture.png", "Pictures/Screenshots/", "Camera"))
        assertTrue(isLikelyScreenshot("IMG_1234.jpg", "DCIM/", "Screenshots"))
    }

    @Test
    fun isLikelyScreenshot_ignoresRegularPngAndCameraPhotos() {
        assertFalse(isLikelyScreenshot("app_logo.png", "Download/", "Download"))
        assertFalse(isLikelyScreenshot("avatar_export.png", "Pictures/Design/", "Design"))
        assertFalse(isLikelyScreenshot("IMG_20261201_140500.jpg", "DCIM/Camera/", "Camera"))
        assertFalse(isLikelyScreenshot("PXL_20261201_140500.jpg", null, "Camera"))
    }

    @Test
    fun resolveMediaDateMillis_prefersTakenThenModifiedThenFallback() {
        val taken = 1_700_000_000_000L
        val modified = 1_690_000_000_000L
        val fallback = 1_710_000_000_000L

        assertEquals(taken, resolveMediaDateMillis(taken, modified, fallback))
        assertEquals(modified, resolveMediaDateMillis(0L, modified, fallback))
        assertEquals(modified, resolveMediaDateMillis(-1L, modified, fallback))
        assertEquals(fallback, resolveMediaDateMillis(0L, 0L, fallback))
    }

    @Test
    fun startOfCurrentMonthMillis_resetsToFirstDayMidnight() {
        val midMonth = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 24, 15, 42, 33)
            set(Calendar.MILLISECOND, 789)
        }.timeInMillis

        val result = Calendar.getInstance().apply {
            timeInMillis = startOfCurrentMonthMillis(midMonth)
        }

        assertEquals(2026, result.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, result.get(Calendar.MONTH))
        assertEquals(1, result.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, result.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, result.get(Calendar.MINUTE))
        assertEquals(0, result.get(Calendar.SECOND))
        assertEquals(0, result.get(Calendar.MILLISECOND))
    }

    @Test
    fun startOfCurrentMonthMillis_handlesFirstDayOfJanuary() {
        val janFirst = Calendar.getInstance().apply {
            set(2027, Calendar.JANUARY, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals(janFirst, startOfCurrentMonthMillis(janFirst))
    }

    @Test
    fun formattedFreedStorage_switchesBetweenMbAndGb() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val mbStats = StorageStats(totalBytesFreed = 250L * 1024L * 1024L)
            assertEquals("250.0 MB", mbStats.formattedFreedStorage)

            val gbStats = StorageStats(totalBytesFreed = 2L * 1024L * 1024L * 1024L)
            assertEquals("2.00 GB", gbStats.formattedFreedStorage)

            val monthlyMb = MonthlyCleanupStats(bytesFreed = 42L * 1024L * 1024L, itemsCleaned = 8)
            assertEquals("42.0 MB", monthlyMb.formattedFreedStorage)

            val monthlyGb = MonthlyCleanupStats(bytesFreed = 1536L * 1024L * 1024L, itemsCleaned = 40)
            assertEquals("1.50 GB", monthlyGb.formattedFreedStorage)
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun mediaItem_keysDoNotCollideBetweenImageAndVideoWithSameId() {
        val image = MediaItem(
            id = 42L,
            uri = Uri.parse("content://media/external/images/media/42"),
            title = "photo.jpg",
            sizeBytes = 1024L,
            dateTakenMillis = 1000L,
            category = MediaCategory.BLURRY_PHOTOS,
            isVideo = false
        )
        val video = MediaItem(
            id = 42L,
            uri = Uri.parse("content://media/external/video/media/42"),
            title = "clip.mp4",
            sizeBytes = 2048L,
            dateTakenMillis = 1000L,
            category = MediaCategory.HEAVY_MEDIA,
            isVideo = true
        )

        assertNotEquals(image.uniqueKey, video.uniqueKey)
        assertNotEquals(image.roomMediaId, video.roomMediaId)
        assertEquals(42L, image.roomMediaId)
        assertEquals(-42L, video.roomMediaId)
    }

    @Test
    fun computeScaledDimensions_preservesAspectRatioAndClampsMinimum() {
        assertEquals(128 to 64, ImageAnalyzer.computeScaledDimensions(1000, 500, 128))
        assertEquals(64 to 128, ImageAnalyzer.computeScaledDimensions(500, 1000, 128))
        assertEquals(80 to 60, ImageAnalyzer.computeScaledDimensions(80, 60, 128))
        assertEquals(128 to 3, ImageAnalyzer.computeScaledDimensions(4000, 20, 128))
    }

    @Test
    fun scanThresholds_defaultsAndBlurSensitivityOrdering() {
        val defaults = ScanThresholds()
        assertEquals(30, defaults.screenshotMinAgeDays)
        assertEquals(50, defaults.heavyMediaMinMb)
        assertEquals(BlurSensitivity.BALANCED, defaults.blurSensitivity)
        assertTrue(BlurSensitivity.STRICT.scoreThreshold > BlurSensitivity.BALANCED.scoreThreshold)
        assertTrue(BlurSensitivity.BALANCED.scoreThreshold > BlurSensitivity.LENIENT.scoreThreshold)
    }

    @Test
    fun buildStorageChartSlices_returnsEmptyWhenZeroClutterExists() {
        val emptySummaries = listOf(
            CategorySummary(MediaCategory.OLD_SCREENSHOTS, 0, 0L, emptyList()),
            CategorySummary(MediaCategory.SIMILAR_BURSTS, 0, 0L, emptyList()),
            CategorySummary(MediaCategory.BLURRY_PHOTOS, 0, 0L, emptyList()),
            CategorySummary(MediaCategory.HEAVY_MEDIA, 0, 0L, emptyList())
        )
        assertTrue(buildStorageChartSlices(emptySummaries).isEmpty())
    }

    @Test
    fun buildStorageChartSlices_omitsZeroCategoriesAndPreservesExactBytes() {
        val summaries = listOf(
            CategorySummary(MediaCategory.OLD_SCREENSHOTS, 0, 0L, emptyList()),
            CategorySummary(MediaCategory.SIMILAR_BURSTS, 3, 12L * 1024L * 1024L, emptyList()),
            CategorySummary(MediaCategory.HEAVY_MEDIA, 1, 80L * 1024L * 1024L, emptyList())
        )
        val slices = buildStorageChartSlices(summaries)
        assertEquals(2, slices.size)
        assertEquals("duplicates", slices[0].id)
        assertEquals(12L * 1024L * 1024L, slices[0].bytes)
        assertEquals("heavy", slices[1].id)
        assertEquals(80L * 1024L * 1024L, slices[1].bytes)
    }

    @Test
    fun formatStorageBytes_formatsKbMbGbCorrectly() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("0.0 MB", formatStorageBytes(0L))
            assertEquals("512 KB", formatStorageBytes(512L * 1024L))
            assertEquals("25.5 MB", formatStorageBytes((25.5 * 1024 * 1024).toLong()))
            assertEquals("2.00 GB", formatStorageBytes(2L * 1024L * 1024L * 1024L))
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun imageAnalyzer_handlesSmallBitmapsWithoutCrashing() {
        val sizes = listOf(1 to 1, 16 to 16, 48 to 48)
        for ((w, h) in sizes) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            try {
                ImageAnalyzer.classifySmartCategory(bmp, "IMG_001.jpg")
                val hash = ImageAnalyzer.computePerceptualHash(bmp)
                assertEquals(64, hash.length)
                val blur = ImageAnalyzer.calculateBlurScore(bmp)
                assertTrue(blur >= 0f)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    @Test
    fun calculateUpdatedStreak_handlesCalendarDayTransitions() {
        val day1Morning = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 10, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day1Night = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 10, 23, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day2Morning = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 11, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val day4Morning = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 13, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // First cleanup
        assertEquals(1, calculateUpdatedStreak(0, 0L, day1Morning))
        // Same calendar day keeps current streak (at least 1)
        assertEquals(3, calculateUpdatedStreak(3, day1Morning, day1Night))
        assertEquals(1, calculateUpdatedStreak(0, day1Morning, day1Night))
        // Next calendar day even < 24h apart (23:30 -> 08:00) increments streak
        assertEquals(4, calculateUpdatedStreak(3, day1Night, day2Morning))
        // Gap of 2+ calendar days resets streak to 1
        assertEquals(1, calculateUpdatedStreak(5, day2Morning, day4Morning))
    }

    @Test
    fun storageStats_rankTitleResId_matchesUnifiedThresholds() {
        val mb = 1024L * 1024L
        assertEquals(R.string.rank_storage_starter, StorageStats(totalBytesFreed = 0L).rankTitleResId)
        assertEquals(R.string.rank_space_cadet, StorageStats(totalBytesFreed = 50L * mb).rankTitleResId)
        assertEquals(R.string.rank_storage_hero, StorageStats(totalBytesFreed = 250L * mb).rankTitleResId)
        assertEquals(R.string.rank_storage_master, StorageStats(totalBytesFreed = 1024L * mb).rankTitleResId)
    }
}
