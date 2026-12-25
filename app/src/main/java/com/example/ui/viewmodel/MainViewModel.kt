package com.example.ui.viewmodel

import android.Manifest
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.content.ContentUris
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.firebase.FirebaseManager
import com.example.data.local.AppDatabase
import com.example.data.local.CleanupRecordEntity
import com.example.data.local.KeptMediaEntity
import com.example.data.local.PendingTrashEntity
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.data.local.UserStatsEntity
import com.example.data.model.BlurSensitivity
import com.example.data.model.CategorySummary
import com.example.data.model.CleanedMediaSummary
import com.example.data.model.KeptMediaDisplayItem
import com.example.data.model.MediaCategory
import com.example.data.model.MediaItem
import com.example.data.model.MonthlyCleanupStats
import com.example.data.model.ScanThresholds
import com.example.data.model.StorageStats
import com.example.data.model.calculateUpdatedStreak
import com.example.data.model.formatStorageBytes
import com.example.data.model.startOfCurrentMonthMillis
import com.example.data.scanner.MediaScannerRepository
import com.example.data.worker.MediaScanWorker
import com.example.data.worker.WeeklyCleanupWorker
import com.example.ui.screens.SmartSortOption
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SwipeAction {
    data class Trashed(val item: MediaItem) : SwipeAction
    data class Kept(val item: MediaItem) : SwipeAction
}

data class MainUiState(
    val isPrefsLoaded: Boolean = false,
    val isScanning: Boolean = false,
    val scanProgress: Float = 0f,
    val categories: List<CategorySummary> = emptyList(),
    val pendingTrash: List<MediaItem> = emptyList(),
    val activeCategory: MediaCategory? = null,
    val activeQueue: List<MediaItem> = emptyList(),
    val activeIndex: Int = 0,
    val activeSortOption: SmartSortOption = SmartSortOption.HIGHEST_CLUTTER,
    val swipeHistory: List<SwipeAction> = emptyList(),
    val stats: StorageStats = StorageStats(),
    val fullscreenItem: MediaItem? = null,
    val showTrashSheet: Boolean = false,
    val userNotification: String? = null,
    val pendingDeleteIntentSender: IntentSender? = null,
    val pendingDeleteItems: List<MediaItem> = emptyList(),
    val hasImagesPermission: Boolean = false,
    val hasVideosPermission: Boolean = false,
    val hasPartialMediaAccess: Boolean = false,
    val hasNotificationsPermission: Boolean = false,
    val taggedMediaCount: Int = 0,
    val isBackgroundWorkerRunning: Boolean = false,
    val bgWorkerMessage: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showRateDialog: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val showPrivacyInfoDialog: Boolean = false,
    val isPowerSavingMode: Boolean = false,
    val showMonthlyReportDialog: Boolean = false,
    val hasUserRatedApp: Boolean = false,
    val hasCompletedOnboarding: Boolean = false,
    val showOnboarding: Boolean = false,
    val lastTrashedItem: MediaItem? = null,
    val showBulkCleanDialog: Boolean = false,
    val isAutoPurgeEnabled: Boolean = true,
    val showGestureGuideOverlay: Boolean = false,
    val hasSeenGestureGuide: Boolean = false,
    val weeklyWorkerMessage: String? = null,
    val weeklyNotifyThreshold: Int = UserPreferences.DEFAULT_WEEKLY_NOTIFY_THRESHOLD,
    val cleanupStreakDays: Int = 0,
    val lastCleanupDateMillis: Long = 0L,
    val expiredTrashCount: Int = 0,
    val showCleanupCompleteDialog: Boolean = false,
    val lastCleanupCount: Int = 0,
    val lastCleanupBytes: Long = 0L,
    val keptMedia: List<KeptMediaDisplayItem> = emptyList(),
    val cleanupHistory: List<CleanupRecordEntity> = emptyList(),
    val monthlyStats: MonthlyCleanupStats = MonthlyCleanupStats(),
    val screenshotMinAgeDays: Int = ScanThresholds.DEFAULT_SCREENSHOT_MIN_AGE_DAYS,
    val heavyMediaMinMb: Int = ScanThresholds.DEFAULT_HEAVY_MEDIA_MIN_MB,
    val blurSensitivity: BlurSensitivity = BlurSensitivity.BALANCED,
    val galleryRefreshKey: Int = 0
)

class MainViewModel(
    private val database: AppDatabase,
    private val preferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val cleanupDao = database.cleanupDao()
    private var pendingDeleteCallback: (() -> Unit)? = null
    private var scanRulesDirty = false
    private var bgScanObserverJob: Job? = null
    private var weeklyObserverJob: Job? = null

    init {
        observePreferences()
        observeStats()
        observePendingTrash()
        observeKeptAndHistory()
    }

    private fun observeKeptAndHistory() {
        viewModelScope.launch {
            cleanupDao.getAllKeptMediaFlow().collect { entities ->
                val items = entities.map { entity ->
                    val isVideo = entity.mediaId < 0L
                    val rawId = if (isVideo) -entity.mediaId else entity.mediaId
                    val baseUri = if (isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    KeptMediaDisplayItem(
                        roomMediaId = entity.mediaId,
                        uri = ContentUris.withAppendedId(baseUri, rawId),
                        isVideo = isVideo,
                        keptAtMillis = entity.keptAtMillis
                    )
                }
                _uiState.update { it.copy(keptMedia = items) }
            }
        }
        viewModelScope.launch {
            cleanupDao.getRecentCleanupRecordsFlow().collect { records ->
                _uiState.update { it.copy(cleanupHistory = records) }
            }
        }
    }

    fun unkeepMedia(context: Context, roomMediaId: Long) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            cleanupDao.deleteKeptMedia(roomMediaId)
            _uiState.update { it.copy(userNotification = appContext.getString(R.string.msg_photo_restored_to_queue)) }
            scan(appContext)
        }
    }

    fun clearAllKeptMedia(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            cleanupDao.clearKeptMedia()
            _uiState.update { it.copy(userNotification = appContext.getString(R.string.msg_all_kept_restored)) }
            scan(appContext)
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            preferencesRepository.preferencesFlow.collect { prefs ->
                _uiState.update { state ->
                    val shouldShowOnboarding = if (!state.isPrefsLoaded) {
                        !prefs.hasCompletedOnboarding
                    } else {
                        state.showOnboarding
                    }
                    state.copy(
                        isPrefsLoaded = true,
                        hasCompletedOnboarding = prefs.hasCompletedOnboarding,
                        showOnboarding = shouldShowOnboarding,
                        hasSeenGestureGuide = prefs.hasSeenGestureGuide,
                        hasUserRatedApp = prefs.hasUserRatedApp,
                        themeMode = prefs.themeMode,
                        isAutoPurgeEnabled = prefs.isAutoPurgeEnabled,
                        activeSortOption = prefs.activeSortOption,
                        cleanupStreakDays = prefs.cleanupStreakDays,
                        lastCleanupDateMillis = prefs.lastCleanupDateMillis,
                        weeklyNotifyThreshold = prefs.weeklyNotifyThreshold,
                        screenshotMinAgeDays = prefs.screenshotMinAgeDays,
                        heavyMediaMinMb = prefs.heavyMediaMinMb,
                        blurSensitivity = prefs.blurSensitivity
                    )
                }
            }
        }
    }

    private fun observeStats() {
        viewModelScope.launch {
            cleanupDao.getUserStatsFlow().collect { entity ->
                if (entity != null) {
                    _uiState.update {
                        it.copy(
                            stats = StorageStats(
                                totalBytesFreed = entity.totalBytesFreed,
                                totalItemsCleaned = entity.totalItemsCleaned,
                                lastCleanupMillis = entity.lastCleanupMillis
                            )
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            cleanupDao.getCleanupStatsSinceFlow(startOfCurrentMonthMillis()).collect { row ->
                _uiState.update {
                    it.copy(
                        monthlyStats = MonthlyCleanupStats(
                            bytesFreed = row.bytesFreed,
                            itemsCleaned = row.itemsCleaned
                        )
                    )
                }
            }
        }
    }

    private fun observePendingTrash() {
        viewModelScope.launch {
            cleanupDao.getPendingTrashFlow().collect { entities ->
                val items = entities.map { it.toMediaItem() }
                val thirtyDaysAgo = System.currentTimeMillis() - THIRTY_DAYS_MILLIS
                val expiredCount = items.count { it.trashedAtMillis > 0L && it.trashedAtMillis < thirtyDaysAgo }
                _uiState.update {
                    it.copy(
                        pendingTrash = items,
                        expiredTrashCount = expiredCount
                    )
                }
            }
        }
    }

    fun dismissCleanupCompleteDialog() {
        _uiState.update { it.copy(showCleanupCompleteDialog = false) }
    }

    /**
     * Deletes items safely — for SIMILAR_BURSTS this only removes non-best duplicates
     * unless specific items are passed via [deleteSpecificItems].
     */
    fun deleteCategoryItemsDirectly(context: Context, category: MediaCategory) {
        val categorySummary = _uiState.value.categories.firstOrNull { it.category == category } ?: return
        val itemsToDelete = if (category == MediaCategory.SIMILAR_BURSTS) {
            categorySummary.items.filter { !it.isBestInBurst }
        } else {
            categorySummary.items
        }
        deleteSpecificItems(context, itemsToDelete)
    }

    fun deleteSpecificItems(
        context: Context,
        itemsToDelete: List<MediaItem>,
        onComplete: () -> Unit = {}
    ) {
        if (itemsToDelete.isEmpty()) return
        val appContext = context.applicationContext

        viewModelScope.launch {
            val (existingItems, missingItems) = withContext(Dispatchers.IO) {
                itemsToDelete.partition { uriStillExists(appContext, it.uri) }
            }

            if (missingItems.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    cleanupDao.deletePendingTrashByKeys(missingItems.map { it.uniqueKey })
                }
            }

            if (existingItems.isEmpty()) {
                _uiState.update { state ->
                    state.copy(
                        showTrashSheet = false,
                        userNotification = appContext.getString(R.string.msg_no_items_deleted)
                    )
                }
                scan(appContext)
                onComplete()
                return@launch
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val uris = existingItems.map { it.uri }
                    val pendingIntent = MediaStore.createDeleteRequest(appContext.contentResolver, uris)
                    pendingDeleteCallback = onComplete
                    _uiState.update { state ->
                        state.copy(
                            pendingDeleteIntentSender = pendingIntent.intentSender,
                            pendingDeleteItems = existingItems
                        )
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    performDirectDeletion(appContext, existingItems, onComplete)
                }
            } else {
                performDirectDeletion(appContext, existingItems, onComplete)
            }
        }
    }

    fun updatePermissionState(
        hasImages: Boolean,
        hasVideos: Boolean,
        hasNotifications: Boolean,
        hasPartialMediaAccess: Boolean = false
    ) {
        _uiState.update {
            it.copy(
                hasImagesPermission = hasImages,
                hasVideosPermission = hasVideos,
                hasPartialMediaAccess = hasPartialMediaAccess,
                hasNotificationsPermission = hasNotifications
            )
        }
    }

    fun checkPermissions(context: Context): Boolean {
        val hasImages: Boolean
        val hasVideos: Boolean
        val hasPartial: Boolean
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasImages = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
            hasVideos = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
            val hasSelectedPhotos = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
            hasPartial = hasSelectedPhotos && !(hasImages && hasVideos)
        } else {
            val hasStorage = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            hasImages = hasStorage
            hasVideos = hasStorage
            hasPartial = false
        }
        val hasNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        updatePermissionState(hasImages, hasVideos, hasNotifications, hasPartial)
        return hasImages || hasVideos || hasPartial
    }

    fun onAppResumed(context: Context) {
        val appContext = context.applicationContext
        val prev = _uiState.value
        val prevAccess = Triple(prev.hasImagesPermission, prev.hasVideosPermission, prev.hasPartialMediaAccess)
        val hasAnyAccess = checkPermissions(appContext)
        val next = _uiState.value
        val nextAccess = Triple(next.hasImagesPermission, next.hasVideosPermission, next.hasPartialMediaAccess)
        checkPowerSavingMode(appContext)
        if (prevAccess != nextAccess) {
            _uiState.update { it.copy(galleryRefreshKey = it.galleryRefreshKey + 1) }
            if (hasAnyAccess) {
                scan(appContext)
            }
        }
    }

    fun scan(context: Context) {
        if (_uiState.value.isScanning) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, scanProgress = 0.05f) }
            try {
                val repository = MediaScannerRepository(appContext, cleanupDao)
                val stateSnapshot = _uiState.value
                val thresholds = ScanThresholds(
                    screenshotMinAgeDays = stateSnapshot.screenshotMinAgeDays,
                    heavyMediaMinMb = stateSnapshot.heavyMediaMinMb,
                    blurSensitivity = stateSnapshot.blurSensitivity
                )

                val summaries = repository.scanMedia(thresholds = thresholds) { progress ->
                    _uiState.update { it.copy(scanProgress = progress) }
                }

                val taggedCount = cleanupDao.getAllTaggedMedia().size

                _uiState.update { state ->
                    val shouldRefreshActiveQueue = state.activeCategory != null && state.activeIndex >= state.activeQueue.size
                    val updatedQueue = if (shouldRefreshActiveQueue) {
                        val pendingKeys = state.pendingTrash.map { it.uniqueKey }.toSet()
                        val rawItems = summaries.firstOrNull { it.category == state.activeCategory }
                            ?.items
                            ?.filter { !pendingKeys.contains(it.uniqueKey) }
                            ?: emptyList()
                        sortQueue(rawItems, state.activeSortOption)
                    } else {
                        state.activeQueue
                    }
                    state.copy(
                        isScanning = false,
                        scanProgress = 1.0f,
                        categories = summaries,
                        taggedMediaCount = taggedCount,
                        galleryRefreshKey = state.galleryRefreshKey + 1,
                        activeQueue = updatedQueue,
                        activeIndex = if (shouldRefreshActiveQueue) 0 else state.activeIndex,
                        swipeHistory = if (shouldRefreshActiveQueue) emptyList() else state.swipeHistory
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _uiState.update { it.copy(isScanning = false) }
            }
        }
    }

    fun triggerBackgroundScan(context: Context) {
        val appContext = context.applicationContext
        _uiState.update {
            it.copy(
                isBackgroundWorkerRunning = true,
                bgWorkerMessage = appContext.getString(R.string.msg_bg_scan_initiated)
            )
        }

        val workRequest = androidx.work.OneTimeWorkRequestBuilder<MediaScanWorker>().build()
        val workManager = androidx.work.WorkManager.getInstance(appContext)
        workManager.enqueueUniqueWork(
            MediaScanWorker.WORK_NAME,
            androidx.work.ExistingWorkPolicy.REPLACE,
            workRequest
        )

        bgScanObserverJob?.cancel()
        bgScanObserverJob = viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(workRequest.id).collect { workInfo ->
                if (workInfo != null) {
                    when (workInfo.state) {
                        androidx.work.WorkInfo.State.SUCCEEDED -> {
                            val paused = workInfo.outputData.getBoolean("power_saving_paused", false)
                            if (paused) {
                                val pausedMsg = appContext.getString(R.string.power_saving_notif_body)
                                _uiState.update {
                                    it.copy(
                                        isBackgroundWorkerRunning = false,
                                        isPowerSavingMode = true,
                                        bgWorkerMessage = pausedMsg,
                                        userNotification = pausedMsg
                                    )
                                }
                            } else {
                                val dups = workInfo.outputData.getInt(MediaScanWorker.KEY_DUPLICATES_COUNT, 0)
                                val screenshots = workInfo.outputData.getInt(MediaScanWorker.KEY_SCREENSHOTS_COUNT, 0)
                                val total = workInfo.outputData.getInt(MediaScanWorker.KEY_TOTAL_TAGGED, 0)
                                val taggedCount = cleanupDao.getAllTaggedMedia().size
                                _uiState.update {
                                    it.copy(
                                        isBackgroundWorkerRunning = false,
                                        taggedMediaCount = taggedCount,
                                        bgWorkerMessage = appContext.getString(R.string.msg_bg_scan_tagged_summary, dups, screenshots),
                                        userNotification = appContext.getString(R.string.msg_bg_scan_complete, total)
                                    )
                                }
                                scan(appContext)
                            }
                        }
                        androidx.work.WorkInfo.State.FAILED -> {
                            _uiState.update {
                                it.copy(
                                    isBackgroundWorkerRunning = false,
                                    bgWorkerMessage = appContext.getString(R.string.msg_bg_scan_failed)
                                )
                            }
                        }
                        androidx.work.WorkInfo.State.CANCELLED -> {
                            _uiState.update { it.copy(isBackgroundWorkerRunning = false) }
                        }
                        androidx.work.WorkInfo.State.RUNNING -> {
                            _uiState.update {
                                it.copy(
                                    isBackgroundWorkerRunning = true,
                                    bgWorkerMessage = appContext.getString(R.string.msg_bg_scan_running)
                                )
                            }
                        }
                        else -> {}
                    }
                    if (workInfo.state.isFinished) {
                        cancel()
                    }
                }
            }
        }
    }

    private fun sortQueue(items: List<MediaItem>, sortOption: SmartSortOption): List<MediaItem> {
        return when (sortOption) {
            SmartSortOption.HIGHEST_CLUTTER -> items.sortedByDescending {
                if (it.category == MediaCategory.BLURRY_PHOTOS) 100f - it.blurScore else it.sizeBytes.toFloat()
            }
            SmartSortOption.LARGEST_FIRST -> items.sortedByDescending { it.sizeBytes }
            SmartSortOption.NEWEST_FIRST -> items.sortedByDescending { it.dateTakenMillis }
            SmartSortOption.OLDEST_FIRST -> items.sortedBy { it.dateTakenMillis }
        }
    }

    fun setSortOption(sortOption: SmartSortOption) {
        viewModelScope.launch {
            preferencesRepository.setActiveSortOption(sortOption)
        }
        _uiState.update { state ->
            val remaining = state.activeQueue.drop(state.activeIndex)
            val sorted = sortQueue(remaining, sortOption)
            state.copy(
                activeSortOption = sortOption,
                activeQueue = sorted,
                activeIndex = 0,
                swipeHistory = emptyList()
            )
        }
    }

    fun setShowMonthlyReportDialog(show: Boolean) {
        _uiState.update { it.copy(showMonthlyReportDialog = show) }
    }

    private fun updateStreak() {
        val now = System.currentTimeMillis()
        val lastClean = _uiState.value.lastCleanupDateMillis
        val currentStreak = _uiState.value.cleanupStreakDays
        val newStreak = calculateUpdatedStreak(currentStreak, lastClean, now)

        _uiState.update { it.copy(cleanupStreakDays = newStreak, lastCleanupDateMillis = now) }
        viewModelScope.launch {
            preferencesRepository.setStreak(newStreak, now)
        }
    }

    fun openCategoryCleaner(
        category: MediaCategory,
        sortOption: SmartSortOption = _uiState.value.activeSortOption
    ) {
        val summary = _uiState.value.categories.firstOrNull { it.category == category }
        val pendingKeys = _uiState.value.pendingTrash.map { it.uniqueKey }.toSet()
        val rawItems = summary?.items?.filter { !pendingKeys.contains(it.uniqueKey) } ?: emptyList()
        val sortedItems = sortQueue(rawItems, sortOption)

        val showGuide = !_uiState.value.hasSeenGestureGuide

        _uiState.update {
            it.copy(
                activeCategory = category,
                activeQueue = sortedItems,
                activeSortOption = sortOption,
                activeIndex = 0,
                swipeHistory = emptyList(),
                showGestureGuideOverlay = showGuide,
                hasSeenGestureGuide = true
            )
        }
        if (showGuide) {
            viewModelScope.launch {
                preferencesRepository.setHasSeenGestureGuide(true)
            }
        }
    }

    fun closeCategoryCleaner() {
        _uiState.update {
            it.copy(
                activeCategory = null,
                activeQueue = emptyList(),
                activeIndex = 0,
                swipeHistory = emptyList()
            )
        }
    }

    fun swipeLeft(item: MediaItem) {
        var didAdvance = false
        val trashedItem = item.copy(trashedAtMillis = System.currentTimeMillis(), isPendingTrash = true)

        _uiState.update { state ->
            val current = state.activeQueue.getOrNull(state.activeIndex)
            if (current == null || current.uniqueKey != item.uniqueKey) {
                return@update state
            }
            didAdvance = true
            state.copy(
                activeIndex = state.activeIndex + 1,
                swipeHistory = state.swipeHistory + SwipeAction.Trashed(trashedItem),
                lastTrashedItem = trashedItem
            )
        }
        if (didAdvance) {
            viewModelScope.launch {
                cleanupDao.upsertPendingTrashItem(trashedItem.toPendingTrashEntity())
            }
        }
    }

    fun dismissLastTrashedItem() {
        _uiState.update { it.copy(lastTrashedItem = null) }
    }

    fun setShowBulkCleanDialog(show: Boolean) {
        _uiState.update { it.copy(showBulkCleanDialog = show) }
    }

    fun bulkCleanCategories(
        context: Context,
        targetCategories: List<MediaCategory> = listOf(MediaCategory.OLD_SCREENSHOTS, MediaCategory.BLURRY_PHOTOS)
    ) {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val existingKeys = _uiState.value.pendingTrash.map { it.uniqueKey }.toSet()
        val newItems = _uiState.value.categories
            .filter { targetCategories.contains(it.category) }
            .flatMap { it.items }
            .filter { !existingKeys.contains(it.uniqueKey) }
            .map { it.copy(trashedAtMillis = now, isPendingTrash = true) }

        if (newItems.isEmpty()) {
            _uiState.update { it.copy(showBulkCleanDialog = false, showTrashSheet = true) }
            return
        }

        viewModelScope.launch {
            cleanupDao.upsertPendingTrash(newItems.map { it.toPendingTrashEntity() })
            _uiState.update { state ->
                state.copy(
                    showBulkCleanDialog = false,
                    showTrashSheet = true,
                    userNotification = appContext.getString(R.string.msg_added_to_trash_queue, newItems.size)
                )
            }
        }
    }

    fun swipeRight(item: MediaItem) {
        var didAdvance = false

        _uiState.update { state ->
            val current = state.activeQueue.getOrNull(state.activeIndex)
            if (current == null || current.uniqueKey != item.uniqueKey) {
                return@update state
            }
            didAdvance = true
            state.copy(
                activeIndex = state.activeIndex + 1,
                swipeHistory = state.swipeHistory + SwipeAction.Kept(item)
            )
        }
        if (didAdvance) {
            viewModelScope.launch {
                cleanupDao.insertKeptMedia(KeptMediaEntity(item.roomMediaId, System.currentTimeMillis()))
            }
        }
    }

    fun undoLastSwipe() {
        val history = _uiState.value.swipeHistory
        if (history.isEmpty()) return

        val lastAction = history.last()
        val remainingHistory = history.dropLast(1)

        viewModelScope.launch {
            when (lastAction) {
                is SwipeAction.Trashed -> cleanupDao.deletePendingTrashByKey(lastAction.item.uniqueKey)
                is SwipeAction.Kept -> cleanupDao.deleteKeptMedia(lastAction.item.roomMediaId)
            }
        }

        _uiState.update { state ->
            state.copy(
                activeIndex = (state.activeIndex - 1).coerceAtLeast(0),
                swipeHistory = remainingHistory
            )
        }
    }

    fun removeFromTrash(item: MediaItem) {
        viewModelScope.launch {
            cleanupDao.deletePendingTrashByKey(item.uniqueKey)
        }
    }

    fun confirmAndPurgeTrash(context: Context, onComplete: () -> Unit = {}) {
        val itemsToDelete = _uiState.value.pendingTrash
        if (itemsToDelete.isEmpty()) return
        deleteSpecificItems(context, itemsToDelete, onComplete)
    }

    private suspend fun performDirectDeletion(
        context: Context,
        items: List<MediaItem>,
        onComplete: () -> Unit = {}
    ) {
        val appContext = context.applicationContext
        var freedBytes = 0L
        val records = mutableListOf<CleanupRecordEntity>()
        val deletedKeys = mutableListOf<String>()
        var updatedTotalItemsCleaned = _uiState.value.stats.totalItemsCleaned

        withContext(Dispatchers.IO) {
            for (item in items) {
                try {
                    val deleted = appContext.contentResolver.delete(item.uri, null, null)
                    if (deleted > 0) {
                        freedBytes += item.sizeBytes
                        deletedKeys.add(item.uniqueKey)
                        records.add(
                            CleanupRecordEntity(
                                mediaId = item.roomMediaId,
                                categoryName = item.category.name,
                                sizeBytes = item.sizeBytes,
                                cleanedAtMillis = System.currentTimeMillis()
                            )
                        )
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            if (records.isNotEmpty()) {
                val currentStats = cleanupDao.getUserStats() ?: UserStatsEntity()
                updatedTotalItemsCleaned = currentStats.totalItemsCleaned + records.size
                val newStats = UserStatsEntity(
                    id = 1,
                    totalBytesFreed = currentStats.totalBytesFreed + freedBytes,
                    totalItemsCleaned = updatedTotalItemsCleaned,
                    lastCleanupMillis = System.currentTimeMillis()
                )
                cleanupDao.insertCleanupRecords(records)
                cleanupDao.insertOrUpdateUserStats(newStats)
                cleanupDao.deletePendingTrashByKeys(deletedKeys)
            }
        }

        _uiState.update { state ->
            state.copy(
                showTrashSheet = false,
                userNotification = if (records.isNotEmpty()) {
                    appContext.getString(R.string.msg_cleaned_items_simple, records.size)
                } else {
                    appContext.getString(R.string.msg_no_items_deleted)
                },
                activeCategory = if (records.isNotEmpty()) null else state.activeCategory,
                activeQueue = if (records.isNotEmpty()) emptyList() else state.activeQueue,
                lastCleanupCount = if (records.isNotEmpty()) records.size else state.lastCleanupCount,
                lastCleanupBytes = if (records.isNotEmpty()) freedBytes else state.lastCleanupBytes,
                showCleanupCompleteDialog = records.isNotEmpty()
            )
        }
        if (records.isNotEmpty()) {
            updateStreak()
            checkForRatingMilestone(updatedTotalItemsCleaned)
        }
        scan(appContext)
        onComplete()
    }

    fun consumePendingDeleteIntentSender() {
        _uiState.update { it.copy(pendingDeleteIntentSender = null) }
    }

    fun onDeleteRequestCompleted(
        context: Context,
        requestedItems: List<MediaItem> = _uiState.value.pendingDeleteItems
    ) {
        val appContext = context.applicationContext
        val itemsToCheck = requestedItems.ifEmpty { _uiState.value.pendingDeleteItems }
        val callback = pendingDeleteCallback
        pendingDeleteCallback = null

        viewModelScope.launch {
            val actuallyDeleted = withContext(Dispatchers.IO) {
                itemsToCheck.filter { !uriStillExists(appContext, it.uri) }
            }

            var freedBytes = 0L
            val records = mutableListOf<CleanupRecordEntity>()
            val deletedKeys = actuallyDeleted.map { it.uniqueKey }

            for (item in actuallyDeleted) {
                freedBytes += item.sizeBytes
                records.add(
                    CleanupRecordEntity(
                        mediaId = item.roomMediaId,
                        categoryName = item.category.name,
                        sizeBytes = item.sizeBytes,
                        cleanedAtMillis = System.currentTimeMillis()
                    )
                )
            }

            val didDelete = records.isNotEmpty()
            var updatedTotalItemsCleaned = _uiState.value.stats.totalItemsCleaned
            if (didDelete) {
                withContext(Dispatchers.IO) {
                    val currentStats = cleanupDao.getUserStats() ?: UserStatsEntity()
                    updatedTotalItemsCleaned = currentStats.totalItemsCleaned + actuallyDeleted.size
                    val newStats = UserStatsEntity(
                        id = 1,
                        totalBytesFreed = currentStats.totalBytesFreed + freedBytes,
                        totalItemsCleaned = updatedTotalItemsCleaned,
                        lastCleanupMillis = System.currentTimeMillis()
                    )
                    cleanupDao.insertCleanupRecords(records)
                    cleanupDao.insertOrUpdateUserStats(newStats)
                    cleanupDao.deletePendingTrashByKeys(deletedKeys)
                }
                updateStreak()
                FirebaseManager.logStorageCleaned(freedBytes, "batch_media")
            }

            val freedFormatted = formatStorageBytes(freedBytes)
            val msg = if (didDelete) {
                appContext.getString(R.string.msg_cleaned_items_with_size, actuallyDeleted.size, freedFormatted)
            } else {
                appContext.getString(R.string.msg_no_items_deleted)
            }

            _uiState.update { state ->
                state.copy(
                    pendingDeleteIntentSender = null,
                    pendingDeleteItems = emptyList(),
                    showTrashSheet = false,
                    userNotification = msg,
                    activeCategory = if (didDelete) null else state.activeCategory,
                    activeQueue = if (didDelete) emptyList() else state.activeQueue,
                    lastCleanupCount = if (didDelete) actuallyDeleted.size else state.lastCleanupCount,
                    lastCleanupBytes = if (didDelete) freedBytes else state.lastCleanupBytes,
                    showCleanupCompleteDialog = didDelete
                )
            }

            scan(appContext)
            if (didDelete) {
                checkForRatingMilestone(updatedTotalItemsCleaned)
            }
            callback?.invoke()
        }
    }

    fun recordExternalPhotoDeletions(context: Context, deletedItems: List<CleanedMediaSummary>) {
        if (deletedItems.isEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val freedBytes = deletedItems.sumOf { it.sizeBytes }
            val records = deletedItems.map { item ->
                CleanupRecordEntity(
                    mediaId = item.roomMediaId,
                    categoryName = item.categoryName,
                    sizeBytes = item.sizeBytes,
                    cleanedAtMillis = now
                )
            }
            val deletedKeys = deletedItems.map {
                if (it.roomMediaId < 0L) "v:${-it.roomMediaId}" else "i:${it.roomMediaId}"
            }

            var updatedTotalItemsCleaned = _uiState.value.stats.totalItemsCleaned
            withContext(Dispatchers.IO) {
                val currentStats = cleanupDao.getUserStats() ?: UserStatsEntity()
                updatedTotalItemsCleaned = currentStats.totalItemsCleaned + records.size
                val newStats = UserStatsEntity(
                    id = 1,
                    totalBytesFreed = currentStats.totalBytesFreed + freedBytes,
                    totalItemsCleaned = updatedTotalItemsCleaned,
                    lastCleanupMillis = now
                )
                cleanupDao.insertCleanupRecords(records)
                cleanupDao.insertOrUpdateUserStats(newStats)
                cleanupDao.deletePendingTrashByKeys(deletedKeys)
            }

            updateStreak()
            FirebaseManager.logStorageCleaned(freedBytes, "gallery_grid")

            val freedFormatted = formatStorageBytes(freedBytes)
            _uiState.update { state ->
                state.copy(
                    userNotification = appContext.getString(R.string.msg_cleaned_items_with_size, records.size, freedFormatted),
                    lastCleanupCount = records.size,
                    lastCleanupBytes = freedBytes,
                    showCleanupCompleteDialog = true,
                    galleryRefreshKey = state.galleryRefreshKey + 1
                )
            }

            scan(appContext)
            checkForRatingMilestone(updatedTotalItemsCleaned)
        }
    }

    private fun uriStillExists(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null
            )?.use { cursor -> cursor.count > 0 } ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun clearPendingDeleteRequest() {
        pendingDeleteCallback = null
        _uiState.update {
            it.copy(
                pendingDeleteIntentSender = null,
                pendingDeleteItems = emptyList()
            )
        }
    }

    fun setFullscreenItem(item: MediaItem?) {
        _uiState.update { it.copy(fullscreenItem = item) }
    }

    fun setShowTrashSheet(show: Boolean) {
        _uiState.update { it.copy(showTrashSheet = show) }
    }

    fun clearNotification() {
        _uiState.update { it.copy(userNotification = null) }
    }

    fun finishOnboarding() {
        viewModelScope.launch {
            preferencesRepository.setHasCompletedOnboarding(true)
        }
        _uiState.update {
            it.copy(
                hasCompletedOnboarding = true,
                showOnboarding = false
            )
        }
    }

    fun reopenOnboarding() {
        viewModelScope.launch {
            preferencesRepository.setHasCompletedOnboarding(false)
        }
        _uiState.update { it.copy(showOnboarding = true) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferencesRepository.setThemeMode(mode)
        }
        _uiState.update { it.copy(themeMode = mode) }
        FirebaseManager.logEvent("theme_changed", mapOf("mode" to mode.name))
    }

    fun setWeeklyNotifyThreshold(threshold: Int) {
        val safeValue = threshold.coerceAtLeast(1)
        viewModelScope.launch {
            preferencesRepository.setWeeklyNotifyThreshold(safeValue)
        }
        _uiState.update { it.copy(weeklyNotifyThreshold = safeValue) }
    }

    fun setScreenshotMinAgeDays(days: Int) {
        val safeValue = days.coerceAtLeast(0)
        if (_uiState.value.screenshotMinAgeDays != safeValue) {
            scanRulesDirty = true
        }
        viewModelScope.launch {
            preferencesRepository.setScreenshotMinAgeDays(safeValue)
        }
        _uiState.update { it.copy(screenshotMinAgeDays = safeValue) }
    }

    fun setHeavyMediaMinMb(mb: Int) {
        val safeValue = mb.coerceAtLeast(1)
        if (_uiState.value.heavyMediaMinMb != safeValue) {
            scanRulesDirty = true
        }
        viewModelScope.launch {
            preferencesRepository.setHeavyMediaMinMb(safeValue)
        }
        _uiState.update { it.copy(heavyMediaMinMb = safeValue) }
    }

    fun setBlurSensitivity(sensitivity: BlurSensitivity) {
        if (_uiState.value.blurSensitivity != sensitivity) {
            scanRulesDirty = true
        }
        viewModelScope.launch {
            preferencesRepository.setBlurSensitivity(sensitivity)
        }
        _uiState.update { it.copy(blurSensitivity = sensitivity) }
    }

    fun setShowSettingsDialog(show: Boolean) {
        if (show) {
            scanRulesDirty = false
        }
        _uiState.update { it.copy(showSettingsDialog = show) }
    }

    fun dismissSettingsAndRescanIfNeeded(context: Context) {
        val shouldRescan = scanRulesDirty
        scanRulesDirty = false
        _uiState.update { it.copy(showSettingsDialog = false) }
        if (shouldRescan) {
            scan(context)
        }
    }

    fun setShowPrivacyInfoDialog(show: Boolean) {
        _uiState.update { it.copy(showPrivacyInfoDialog = show) }
    }

    fun checkPowerSavingMode(context: Context) {
        val batteryStatus: android.content.Intent? =
            android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED).let { filter ->
                context.registerReceiver(null, filter)
            }
        val level: Int = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale: Int = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct: Float = if (level >= 0 && scale > 0) level * 100 / scale.toFloat() else 100f

        val status: Int = batteryStatus?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging: Boolean = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL

        val isLowBattery = batteryPct < 20f && !isCharging
        _uiState.update { it.copy(isPowerSavingMode = isLowBattery) }
    }

    fun setShowRateDialog(show: Boolean) {
        _uiState.update { it.copy(showRateDialog = show) }
    }

    fun onUserRatedApp(context: Context, stars: Int) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            preferencesRepository.setHasUserRatedApp(true)
        }
        _uiState.update {
            it.copy(
                hasUserRatedApp = true,
                showRateDialog = false,
                userNotification = appContext.getString(R.string.msg_thank_you_rating)
            )
        }
        FirebaseManager.logAppRated(stars)
    }

    fun checkForRatingMilestone(totalItemsCleaned: Int = _uiState.value.stats.totalItemsCleaned) {
        val currentState = _uiState.value
        if (!currentState.hasUserRatedApp && totalItemsCleaned >= 10) {
            _uiState.update { it.copy(showRateDialog = true) }
        }
    }

    fun setAutoPurgeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoPurgeEnabled(enabled)
        }
        _uiState.update { it.copy(isAutoPurgeEnabled = enabled) }
    }

    fun setShowGestureGuideOverlay(show: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setHasSeenGestureGuide(true)
        }
        _uiState.update { it.copy(showGestureGuideOverlay = show, hasSeenGestureGuide = true) }
    }

    fun scheduleWeeklyCleanupWorker(context: Context) {
        WeeklyCleanupWorker.scheduleWeeklyScan(context)
    }

    fun triggerWeeklyWorkerNow(context: Context) {
        val appContext = context.applicationContext
        val oneTimeRequest = androidx.work.OneTimeWorkRequestBuilder<WeeklyCleanupWorker>().build()
        val workManager = androidx.work.WorkManager.getInstance(appContext)
        workManager.enqueueUniqueWork(
            "WeeklyCleanupTestWork",
            androidx.work.ExistingWorkPolicy.REPLACE,
            oneTimeRequest
        )

        _uiState.update { it.copy(weeklyWorkerMessage = appContext.getString(R.string.msg_weekly_enqueued)) }

        weeklyObserverJob?.cancel()
        weeklyObserverJob = viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(oneTimeRequest.id).collect { workInfo ->
                if (workInfo != null) {
                    when (workInfo.state) {
                        androidx.work.WorkInfo.State.SUCCEEDED -> {
                            val itemsFound = workInfo.outputData.getInt(WeeklyCleanupWorker.KEY_ITEMS_FOUND, 0)
                            val notified = workInfo.outputData.getBoolean(WeeklyCleanupWorker.KEY_NOTIFIED, false)
                            val threshold = workInfo.outputData.getInt(
                                WeeklyCleanupWorker.KEY_THRESHOLD_USED,
                                _uiState.value.weeklyNotifyThreshold
                            )
                            val detail = when {
                                notified -> appContext.getString(R.string.msg_weekly_notified, itemsFound)
                                itemsFound >= threshold -> appContext.getString(R.string.msg_weekly_perm_disabled, itemsFound)
                                else -> appContext.getString(R.string.msg_weekly_below_threshold, itemsFound, threshold)
                            }
                            _uiState.update {
                                it.copy(
                                    weeklyWorkerMessage = detail,
                                    userNotification = appContext.getString(R.string.msg_weekly_complete, itemsFound)
                                )
                            }
                        }
                        androidx.work.WorkInfo.State.FAILED,
                        androidx.work.WorkInfo.State.CANCELLED -> {
                            _uiState.update {
                                it.copy(weeklyWorkerMessage = appContext.getString(R.string.msg_bg_scan_failed))
                            }
                        }
                        else -> {}
                    }
                    if (workInfo.state.isFinished) {
                        cancel()
                    }
                }
            }
        }
    }

    /**
     * Checks items based on when they were TRASHED (trashedAtMillis), not when taken.
     * Queries Room directly so cold-start races never skip expired items.
     */
    fun checkAndExecute30DayAutoPurge(context: Context) {
        if (!_uiState.value.isAutoPurgeEnabled) return
        val appContext = context.applicationContext

        viewModelScope.launch {
            val expiredTrashItems = withContext(Dispatchers.IO) {
                val thirtyDaysAgo = System.currentTimeMillis() - THIRTY_DAYS_MILLIS
                cleanupDao.getPendingTrash()
                    .map { it.toMediaItem() }
                    .filter { it.trashedAtMillis > 0L && it.trashedAtMillis < thirtyDaysAgo }
            }

            if (expiredTrashItems.isEmpty()) return@launch

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                _uiState.update {
                    it.copy(
                        expiredTrashCount = expiredTrashItems.size,
                        userNotification = appContext.getString(R.string.msg_expired_trash_confirm, expiredTrashItems.size)
                    )
                }
            } else {
                performDirectDeletion(appContext, expiredTrashItems)
                _uiState.update {
                    it.copy(userNotification = appContext.getString(R.string.msg_auto_purged_expired, expiredTrashItems.size))
                }
            }
        }
    }

    companion object {
        const val THIRTY_DAYS_MILLIS = 30L * 24 * 60 * 60 * 1000

        fun factory(
            database: AppDatabase,
            preferencesRepository: UserPreferencesRepository
        ) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MainViewModel(database, preferencesRepository) as T
            }
        }
    }
}

private fun MediaItem.toPendingTrashEntity(): PendingTrashEntity {
    return PendingTrashEntity(
        uniqueKey = uniqueKey,
        mediaId = id,
        uriString = uri.toString(),
        title = title,
        sizeBytes = sizeBytes,
        dateTakenMillis = dateTakenMillis,
        categoryName = category.name,
        width = width,
        height = height,
        blurScore = blurScore,
        hash = hash,
        isVideo = isVideo,
        burstGroupId = burstGroupId,
        isBestInBurst = isBestInBurst,
        trashedAtMillis = if (trashedAtMillis > 0L) trashedAtMillis else System.currentTimeMillis()
    )
}

private fun PendingTrashEntity.toMediaItem(): MediaItem {
    val category = MediaCategory.entries.firstOrNull { it.name == categoryName }
        ?: MediaCategory.OLD_SCREENSHOTS
    return MediaItem(
        id = mediaId,
        uri = Uri.parse(uriString),
        title = title,
        sizeBytes = sizeBytes,
        dateTakenMillis = dateTakenMillis,
        category = category,
        width = width,
        height = height,
        blurScore = blurScore,
        hash = hash,
        isVideo = isVideo,
        isPendingTrash = true,
        burstGroupId = burstGroupId,
        isBestInBurst = isBestInBurst,
        trashedAtMillis = trashedAtMillis
    )
}
