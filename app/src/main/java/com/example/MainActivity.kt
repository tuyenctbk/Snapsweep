package com.example

import com.example.review.InAppReviewAndShareManager

import com.example.update.InAppUpdateController
import com.example.update.InAppUpdateHost

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.data.local.AppDatabase
import com.example.data.local.UserPreferencesRepository
import com.example.ui.components.CleanupCompleteDialog
import com.example.ui.components.FullscreenViewer
import com.example.ui.components.MonthlyReportDialog
import com.example.ui.components.PendingTrashSheet
import com.example.ui.components.PrivacyInfoDialog
import com.example.ui.components.RateAppDialog
import com.example.ui.components.SettingsDialog
import com.example.ui.components.SwipeGestureGuideOverlay
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.ScanResultsScreen
import com.example.ui.screens.SwipeCleanerScreen
import com.example.ui.theme.SnapSweepTheme
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.SwipeAction

private const val ROUTE_ONBOARDING = "onboarding"
private const val ROUTE_DASHBOARD = "dashboard"
private const val ROUTE_SWIPE_CLEANER = "swipe_cleaner"
private const val ROUTE_SCAN_RESULTS = "scan_results"

class MainActivity : ComponentActivity() {
    private lateinit var inAppReviewAndShareManager: InAppReviewAndShareManager

    private lateinit var inAppUpdateController: InAppUpdateController

    private val inAppUpdateLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        inAppUpdateController.handleActivityResult(result.resultCode)
    }


    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        inAppReviewAndShareManager = InAppReviewAndShareManager(this).also {
            it.recordAppLaunch()
        }
        inAppUpdateController = InAppUpdateController(this).also {
            it.attach(inAppUpdateLauncher)
        }
        inAppUpdateController.checkForUpdates(manual = false, autoLaunchFlow = true)
        enableEdgeToEdge()

        val database = AppDatabase.getInstance(applicationContext)
        val preferencesRepository = UserPreferencesRepository(applicationContext)

        setContent {
            InAppUpdateHost(controller = inAppUpdateController) {

            val viewModel: MainViewModel = viewModel(
                factory = MainViewModel.factory(database, preferencesRepository)
            )
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val context = LocalContext.current

            SnapSweepTheme(themeMode = uiState.themeMode) {
                // Wait for DataStore to hydrate before choosing start destination (prevents onboarding flash)
                if (!uiState.isPrefsLoaded) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    )
                    return@SnapSweepTheme
                }

                val navController = rememberNavController()

                // Refresh permissions & power state when user returns from system Settings
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    viewModel.onAppResumed(context)
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    viewModel.checkPermissions(context)
                    viewModel.scan(context)
                }

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    viewModel.checkPermissions(context)
                }

                val requestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.checkPermissions(context)
                    }
                }

                val requestGalleryPermissions = {
                    val permissionsNeeded = mutableListOf<String>()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (ContextCompat.checkSelfPermission(
                                context, Manifest.permission.READ_MEDIA_IMAGES
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionsNeeded.add(Manifest.permission.READ_MEDIA_IMAGES)
                        }
                        if (ContextCompat.checkSelfPermission(
                                context, Manifest.permission.READ_MEDIA_VIDEO
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionsNeeded.add(Manifest.permission.READ_MEDIA_VIDEO)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                            (permissionsNeeded.isNotEmpty() || uiState.hasPartialMediaAccess)
                        ) {
                            if (permissionsNeeded.isEmpty()) {
                                permissionsNeeded.add(Manifest.permission.READ_MEDIA_IMAGES)
                                permissionsNeeded.add(Manifest.permission.READ_MEDIA_VIDEO)
                            }
                            permissionsNeeded.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                        }
                    } else {
                        if (ContextCompat.checkSelfPermission(
                                context, Manifest.permission.READ_EXTERNAL_STORAGE
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionsNeeded.add(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(
                                context, Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            permissionsNeeded.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                    }

                    if (permissionsNeeded.isNotEmpty()) {
                        permissionLauncher.launch(permissionsNeeded.toTypedArray())
                    } else {
                        viewModel.checkPermissions(context)
                        viewModel.scan(context)
                    }
                }

                LaunchedEffect(uiState.showOnboarding) {
                    val hasAnyMediaAccess = viewModel.checkPermissions(context)
                    if (!uiState.showOnboarding) {
                        viewModel.scheduleWeeklyCleanupWorker(context)
                        viewModel.checkAndExecute30DayAutoPurge(context)
                        viewModel.checkPowerSavingMode(context)
                        if (hasAnyMediaAccess) {
                            viewModel.scan(context)
                        } else {
                            requestGalleryPermissions()
                        }
                    }
                }

                // Navigate to onboarding if user explicitly replays it from Settings
                LaunchedEffect(uiState.showOnboarding) {
                    val currentRoute = navController.currentDestination?.route
                    if (uiState.showOnboarding && currentRoute != null && currentRoute != ROUTE_ONBOARDING) {
                        navController.navigate(ROUTE_ONBOARDING) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                }

                // System MediaStore delete confirmation launcher (Android 11+)
                val deleteRequestLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartIntentSenderForResult()
                ) { result ->
                    if (result.resultCode == RESULT_OK) {
                        viewModel.onDeleteRequestCompleted(context, uiState.pendingDeleteItems)
                    } else {
                        viewModel.clearPendingDeleteRequest()
                        viewModel.scan(context)
                    }
                }

                LaunchedEffect(uiState.pendingDeleteIntentSender) {
                    uiState.pendingDeleteIntentSender?.let { sender ->
                        viewModel.consumePendingDeleteIntentSender()
                        try {
                            deleteRequestLauncher.launch(
                                IntentSenderRequest.Builder(sender).build()
                            )
                        } catch (e: Exception) {
                            e.printStackTrace()
                            viewModel.clearPendingDeleteRequest()
                        }
                    }
                }

                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val startDestination = remember {
                    if (uiState.showOnboarding) ROUTE_ONBOARDING else ROUTE_DASHBOARD
                }

                NavHost(
                    navController = navController,
                    startDestination = startDestination
                ) {
                    composable(ROUTE_ONBOARDING) {
                        OnboardingScreen(
                            hasImagesPermission = uiState.hasImagesPermission,
                            hasVideosPermission = uiState.hasVideosPermission,
                            hasPartialMediaAccess = uiState.hasPartialMediaAccess,
                            onRequestPermissions = { requestGalleryPermissions() },
                            onFinishOnboarding = {
                                viewModel.finishOnboarding()
                                navController.navigate(ROUTE_DASHBOARD) {
                                    popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable(ROUTE_DASHBOARD) {
                        DashboardScreen(
                            stats = uiState.stats,
                            categories = uiState.categories,
                            pendingTrash = uiState.pendingTrash,
                            isScanning = uiState.isScanning,
                            scanProgress = uiState.scanProgress,
                            userNotification = uiState.userNotification,
                            hasImagesPermission = uiState.hasImagesPermission,
                            hasVideosPermission = uiState.hasVideosPermission,
                            hasPartialMediaAccess = uiState.hasPartialMediaAccess,
                            isWorkerRunning = uiState.isBackgroundWorkerRunning,
                            taggedCount = uiState.taggedMediaCount,
                            bgWorkerMessage = uiState.bgWorkerMessage,
                            showBulkCleanDialog = uiState.showBulkCleanDialog,
                            cleanupStreakDays = uiState.cleanupStreakDays,
                            galleryRefreshKey = uiState.galleryRefreshKey,
                            onRunBackgroundWorker = { viewModel.triggerBackgroundScan(context) },
                            onRequestPermission = { requestGalleryPermissions() },
                            onRefreshScan = { viewModel.scan(context) },
                            onOpenCategory = { category ->
                                viewModel.openCategoryCleaner(category)
                                navController.navigate(ROUTE_SWIPE_CLEANER)
                            },
                            onOpenTrashSheet = { viewModel.setShowTrashSheet(true) },
                            onClearNotification = { viewModel.clearNotification() },
                            onOpenSettings = { viewModel.setShowSettingsDialog(true) },
                            onOpenMonthlyReport = { viewModel.setShowMonthlyReportDialog(true) },
                            onOpenBulkCleanDialog = { viewModel.setShowBulkCleanDialog(true) },
                            onConfirmBulkClean = { viewModel.bulkCleanCategories(context) },
                            onDismissBulkCleanDialog = { viewModel.setShowBulkCleanDialog(false) },
                            onOpenScanResults = { navController.navigate(ROUTE_SCAN_RESULTS) },
                            onGalleryPhotosDeleted = { deleted ->
                                viewModel.recordExternalPhotoDeletions(context, deleted)
                            }
                        )
                    }

                    composable(ROUTE_SWIPE_CLEANER) {
                        val activeCategory = uiState.activeCategory
                        if (activeCategory != null) {
                            SwipeCleanerScreen(
                                category = activeCategory,
                                allCategories = uiState.categories,
                                activeSortOption = uiState.activeSortOption,
                                queue = uiState.activeQueue,
                                currentIndex = uiState.activeIndex,
                                pendingTrashCount = uiState.pendingTrash.size,
                                canUndo = uiState.swipeHistory.isNotEmpty(),
                                lastSwipeWasTrash = uiState.swipeHistory.lastOrNull() is SwipeAction.Trashed,
                                onBack = {
                                    viewModel.closeCategoryCleaner()
                                    navController.popBackStack()
                                },
                                onSelectCategory = { cat -> viewModel.openCategoryCleaner(cat) },
                                onSelectSortOption = { sort -> viewModel.setSortOption(sort) },
                                onSwipeLeft = { item -> viewModel.swipeLeft(item) },
                                onSwipeRight = { item -> viewModel.swipeRight(item) },
                                onUndo = { viewModel.undoLastSwipe() },
                                onZoom = { item -> viewModel.setFullscreenItem(item) },
                                onOpenTrashSheet = { viewModel.setShowTrashSheet(true) },
                                onScanAgain = { viewModel.scan(context) }
                            )
                        } else {
                            LaunchedEffect(Unit) {
                                navController.popBackStack()
                            }
                        }
                    }

                    composable(ROUTE_SCAN_RESULTS) {
                        ScanResultsScreen(
                            categories = uiState.categories,
                            onDeleteCategory = { category ->
                                viewModel.deleteCategoryItemsDirectly(context, category)
                            },
                            onDeleteItems = { items ->
                                viewModel.deleteSpecificItems(context, items)
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }

                // Cleanup Complete Celebration Dialog
                if (uiState.showCleanupCompleteDialog) {
                    CleanupCompleteDialog(
                        itemsCleaned = uiState.lastCleanupCount,
                        bytesFreed = uiState.lastCleanupBytes,
                        onDismiss = { viewModel.dismissCleanupCompleteDialog() }
                    )
                }

                // Monthly Cleanup Progress Report Dialog
                if (uiState.showMonthlyReportDialog) {
                    MonthlyReportDialog(
                        stats = uiState.stats,
                        monthlyStats = uiState.monthlyStats,
                        streakDays = uiState.cleanupStreakDays,
                        onDismiss = { viewModel.setShowMonthlyReportDialog(false) }
                    )
                }

                // Pending Trash Sheet Dialog (Queue / Kept Photos / Cleanup History)
                if (uiState.showTrashSheet) {
                    PendingTrashSheet(
                        pendingTrash = uiState.pendingTrash,
                        keptMedia = uiState.keptMedia,
                        cleanupHistory = uiState.cleanupHistory,
                        onRemoveFromTrash = { item -> viewModel.removeFromTrash(item) },
                        onConfirmDeleteAll = {
                            viewModel.confirmAndPurgeTrash(context)
                        },
                        onUnkeepMedia = { roomMediaId -> viewModel.unkeepMedia(context, roomMediaId) },
                        onClearAllKept = { viewModel.clearAllKeptMedia(context) },
                        onDismiss = { viewModel.setShowTrashSheet(false) },
                        sheetState = sheetState
                    )
                }

                // Settings & Customization Dialog
                if (uiState.showSettingsDialog) {
                    SettingsDialog(
                        currentThemeMode = uiState.themeMode,
                        onThemeSelected = { mode -> viewModel.setThemeMode(mode) },
                        isWorkerRunning = uiState.isBackgroundWorkerRunning,
                        taggedCount = uiState.taggedMediaCount,
                        bgWorkerMessage = uiState.bgWorkerMessage,
                        isAutoPurgeEnabled = uiState.isAutoPurgeEnabled,
                        onToggleAutoPurge = { enabled -> viewModel.setAutoPurgeEnabled(enabled) },
                        screenshotMinAgeDays = uiState.screenshotMinAgeDays,
                        onScreenshotMinAgeDaysChanged = { days ->
                            viewModel.setScreenshotMinAgeDays(days)
                        },
                        heavyMediaMinMb = uiState.heavyMediaMinMb,
                        onHeavyMediaMinMbChanged = { mb ->
                            viewModel.setHeavyMediaMinMb(mb)
                        },
                        blurSensitivity = uiState.blurSensitivity,
                        onBlurSensitivityChanged = { sensitivity ->
                            viewModel.setBlurSensitivity(sensitivity)
                        },
                        weeklyWorkerMessage = uiState.weeklyWorkerMessage,
                        weeklyNotifyThreshold = uiState.weeklyNotifyThreshold,
                        onWeeklyNotifyThresholdChanged = { threshold ->
                            viewModel.setWeeklyNotifyThreshold(threshold)
                        },
                        hasNotificationsPermission = uiState.hasNotificationsPermission,
                        onRequestNotificationsPermission = { requestNotificationPermission() },
                        onRunWeeklyWorkerNow = { viewModel.triggerWeeklyWorkerNow(context) },
                        onShowGestureGuide = { viewModel.setShowGestureGuideOverlay(true) },
                        onRunBackgroundWorker = { viewModel.triggerBackgroundScan(context) },
                        onReplayOnboarding = { viewModel.reopenOnboarding() },
                        onShowRateApp = { viewModel.setShowRateDialog(true) },
                        onOpenPrivacyInfo = { viewModel.setShowPrivacyInfoDialog(true) },
                        isPowerSavingMode = uiState.isPowerSavingMode,
                        onDismiss = { viewModel.dismissSettingsAndRescanIfNeeded(context) }
                    )
                }

                // Privacy Info & Trust Guarantee Dialog
                if (uiState.showPrivacyInfoDialog) {
                    PrivacyInfoDialog(
                        onDismiss = { viewModel.setShowPrivacyInfoDialog(false) }
                    )
                }

                // Educational Swipe Gesture Animation Overlay
                if (uiState.showGestureGuideOverlay) {
                    SwipeGestureGuideOverlay(
                        onDismiss = { viewModel.setShowGestureGuideOverlay(false) }
                    )
                }

                // Smart 5-Star Rate App Dialog
                if (uiState.showRateDialog) {
                    RateAppDialog(
                        onDismiss = { viewModel.setShowRateDialog(false) },
                        onRateSubmitted = { stars -> viewModel.onUserRatedApp(context, stars) }
                    )
                }

                // Fullscreen Zoom Dialog
                uiState.fullscreenItem?.let { item ->
                    FullscreenViewer(
                        item = item,
                        onDismiss = { viewModel.setFullscreenItem(null) },
                        onSwipeLeft = { itemToTrash -> viewModel.swipeLeft(itemToTrash) },
                        onSwipeRight = { itemToKeep -> viewModel.swipeRight(itemToKeep) }
                    )
                }
            }
        
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::inAppUpdateController.isInitialized) inAppUpdateController.onStart()
    }

    override fun onResume() {
        super.onResume()
        if (::inAppUpdateController.isInitialized) inAppUpdateController.resumeStalledUpdateIfNeeded()
    }

    override fun onStop() {
        if (::inAppUpdateController.isInitialized) inAppUpdateController.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        if (::inAppUpdateController.isInitialized) inAppUpdateController.onDestroy()
        super.onDestroy()
    }
}
