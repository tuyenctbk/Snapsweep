package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.CategorySummary
import com.example.data.model.CleanedMediaSummary
import com.example.data.model.MediaCategory
import com.example.data.model.MediaItem
import com.example.data.model.StorageStats
import com.example.data.model.formatStorageBytes
import com.example.ui.components.CategoryCard
import com.example.ui.components.GalleryPermissionCard
import com.example.ui.components.PhotoGallery
import com.example.ui.components.StorageHeader

import com.example.ui.components.BulkCleanDialog
import com.example.ui.components.ShareAppCard
import androidx.compose.material.icons.filled.Settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Surface
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.ui.components.StorageDistributionChart

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    stats: StorageStats,
    categories: List<CategorySummary>,
    pendingTrash: List<MediaItem>,
    isScanning: Boolean,
    scanProgress: Float,
    userNotification: String?,
    hasImagesPermission: Boolean = false,
    hasVideosPermission: Boolean = false,
    hasPartialMediaAccess: Boolean = false,
    isWorkerRunning: Boolean = false,
    taggedCount: Int = 0,
    bgWorkerMessage: String? = null,
    showBulkCleanDialog: Boolean = false,
    cleanupStreakDays: Int = 0,
    galleryRefreshKey: Int = 0,
    onRunBackgroundWorker: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    onRefreshScan: () -> Unit,
    onOpenCategory: (MediaCategory) -> Unit,
    onOpenTrashSheet: () -> Unit,
    onClearNotification: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenMonthlyReport: () -> Unit = {},
    onOpenBulkCleanDialog: () -> Unit = {},
    onConfirmBulkClean: () -> Unit = {},
    onDismissBulkCleanDialog: () -> Unit = {},
    onOpenScanResults: () -> Unit = {},
    onGalleryPhotosDeleted: (List<CleanedMediaSummary>) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(userNotification) {
        userNotification?.let {
            snackbarHostState.showSnackbar(it)
            onClearNotification()
        }
    }

    val screenshotsSummary = categories.firstOrNull { it.category == MediaCategory.OLD_SCREENSHOTS }
    val blurrySummary = categories.firstOrNull { it.category == MediaCategory.BLURRY_PHOTOS }
    val duplicatesSummary = categories.firstOrNull { it.category == MediaCategory.SIMILAR_BURSTS }
    val heavySummary = categories.firstOrNull { it.category == MediaCategory.HEAVY_MEDIA }

    val pendingKeys = remember(pendingTrash) { pendingTrash.map { it.uniqueKey }.toSet() }
    val unqueuedScreenshots = remember(screenshotsSummary, pendingKeys) {
        screenshotsSummary?.items?.filter { !pendingKeys.contains(it.uniqueKey) } ?: emptyList()
    }
    val unqueuedBlurry = remember(blurrySummary, pendingKeys) {
        blurrySummary?.items?.filter { !pendingKeys.contains(it.uniqueKey) } ?: emptyList()
    }
    val unqueuedScreenshotsBytes = remember(unqueuedScreenshots) { unqueuedScreenshots.sumOf { it.sizeBytes } }
    val unqueuedBlurryBytes = remember(unqueuedBlurry) { unqueuedBlurry.sumOf { it.sizeBytes } }

    val bulkCleanItemCount = unqueuedScreenshots.size + unqueuedBlurry.size

    val onThisDaySummary = categories.firstOrNull { it.category == MediaCategory.ON_THIS_DAY }
    val standardCategories = categories.filter { it.category != MediaCategory.ON_THIS_DAY }

    val totalPendingTrashBytes = remember(pendingTrash) { pendingTrash.sumOf { it.sizeBytes } }
    val formattedTrashSize = rememberFormattedBytes(totalPendingTrashBytes)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CleaningServices,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Black,
                                letterSpacing = (-0.5).sp
                            ),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.settings),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = onRefreshScan,
                        modifier = Modifier.testTag("refresh_scan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.refresh_scan_desc),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            // Floating Pending Trash Bar
            if (pendingTrash.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp)
                        .testTag("floating_trash_bar")
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenTrashSheet() }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = stringResource(R.string.pending_trash_queue),
                                    tint = MaterialTheme.colorScheme.onError,
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = stringResource(R.string.pending_trash_queue),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onError.copy(alpha = 0.85f)
                                    )
                                    Text(
                                        text = stringResource(R.string.items_to_free_count, pendingTrash.size, formattedTrashSize),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onError
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.onError)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.purge_button),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Black),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isWideScreen = maxWidth > 600.dp
            if (isWideScreen) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Left Pane: Core stats, circular storage distribution chart & status
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        StorageHeader(
                            stats = stats,
                            isScanning = isScanning,
                            scanProgress = scanProgress
                        )

                        // Circular Storage Distribution Chart
                        StorageDistributionChart(categories = categories)

                        // Compact Streak + Monthly Report Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CompactStreakCard(
                                streakDays = cleanupStreakDays,
                                modifier = Modifier.weight(1f)
                            )
                            CompactMonthlyReportCard(
                                onOpenReport = onOpenMonthlyReport,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (!(hasImagesPermission && hasVideosPermission)) {
                            GalleryPermissionCard(
                                hasImagesPermission = hasImagesPermission,
                                hasVideosPermission = hasVideosPermission,
                                hasPartialMediaAccess = hasPartialMediaAccess,
                                onRequestPermission = onRequestPermission
                            )
                        }

                        ScanResultsSummaryCard(
                            onViewResults = onOpenScanResults,
                            screenshotsCount = screenshotsSummary?.count ?: 0,
                            duplicatesCount = duplicatesSummary?.count ?: 0,
                            otherClutterCount = (blurrySummary?.count ?: 0) + (heavySummary?.count ?: 0)
                        )

                        if (onThisDaySummary != null && onThisDaySummary.count > 0) {
                            OnThisDayCard(
                                summary = onThisDaySummary,
                                onCleanClick = { onOpenCategory(MediaCategory.ON_THIS_DAY) }
                            )
                        }

                        if (bulkCleanItemCount > 0) {
                            BulkCleanQuickActionCard(
                                bulkCleanItemCount = bulkCleanItemCount,
                                onOpenBulkCleanDialog = onOpenBulkCleanDialog
                            )
                        }

                        ShareAppCard()
                    }

                    // Right Pane: Active cleanup & Local gallery preview
                    Column(
                        modifier = Modifier
                            .weight(1.2f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.smart_cleanup_queues),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.offline_ai_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        standardCategories.forEach { summary ->
                            CategoryCard(
                                summary = summary,
                                onCleanClick = onOpenCategory
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.local_gallery_preview),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.content_resolver_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(300.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
                        ) {
                            PhotoGallery(
                                columnsCount = 4,
                                refreshTrigger = galleryRefreshKey + stats.totalItemsCleaned,
                                onPhotosDeleted = onGalleryPhotosDeleted
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("dashboard_list"),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Storage Header
                    item {
                        StorageHeader(
                            stats = stats,
                            isScanning = isScanning,
                            scanProgress = scanProgress
                        )
                    }

                    // Circular Storage Distribution Chart
                    item {
                        StorageDistributionChart(categories = categories)
                    }

                    // Compact Streak + Monthly Report Row
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CompactStreakCard(
                                streakDays = cleanupStreakDays,
                                modifier = Modifier.weight(1f)
                            )
                            CompactMonthlyReportCard(
                                onOpenReport = onOpenMonthlyReport,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Scan Results Card
                    item {
                        ScanResultsSummaryCard(
                            onViewResults = onOpenScanResults,
                            screenshotsCount = screenshotsSummary?.count ?: 0,
                            duplicatesCount = duplicatesSummary?.count ?: 0,
                            otherClutterCount = (blurrySummary?.count ?: 0) + (heavySummary?.count ?: 0)
                        )
                    }

                    // Gallery Permission Status / Request Card (hidden once full access is granted)
                    if (!(hasImagesPermission && hasVideosPermission)) {
                        item {
                            GalleryPermissionCard(
                                hasImagesPermission = hasImagesPermission,
                                hasVideosPermission = hasVideosPermission,
                                hasPartialMediaAccess = hasPartialMediaAccess,
                                onRequestPermission = onRequestPermission
                            )
                        }
                    }

                    // "On This Day" Micro-Cleanup Feature
                    if (onThisDaySummary != null && onThisDaySummary.count > 0) {
                        item {
                            OnThisDayCard(
                                summary = onThisDaySummary,
                                onCleanClick = { onOpenCategory(MediaCategory.ON_THIS_DAY) }
                            )
                        }
                    }

                    // Bulk Clean Quick Action Card if items exist
                    if (bulkCleanItemCount > 0) {
                        item {
                            BulkCleanQuickActionCard(
                                bulkCleanItemCount = bulkCleanItemCount,
                                onOpenBulkCleanDialog = onOpenBulkCleanDialog
                            )
                        }
                    }

                    // Smart Categories Header Title
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.smart_cleanup_queues),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Text(
                                text = stringResource(R.string.offline_ai_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // List of Category Cards
                    items(standardCategories, key = { it.category.name }) { summary ->
                        CategoryCard(
                            summary = summary,
                            onCleanClick = onOpenCategory
                        )
                    }

                    // Local Photo Gallery Title & Component
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.local_gallery_preview),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Text(
                                text = stringResource(R.string.content_resolver_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(340.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
                        ) {
                            PhotoGallery(
                                columnsCount = 3,
                                refreshTrigger = galleryRefreshKey + stats.totalItemsCleaned,
                                onPhotosDeleted = onGalleryPhotosDeleted
                            )
                        }
                    }

                    // Smart Share App Growth Card
                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                        ShareAppCard()
                    }

                    item {
                        Spacer(modifier = Modifier.height(32.dp))
                    }
                }
            }
        }

        // Render Bulk Clean Confirmation Dialog if triggered
        if (showBulkCleanDialog) {
            BulkCleanDialog(
                screenshotsCount = unqueuedScreenshots.size,
                screenshotsSize = unqueuedScreenshotsBytes,
                blurryCount = unqueuedBlurry.size,
                blurrySize = unqueuedBlurryBytes,
                onConfirmBulkClean = onConfirmBulkClean,
                onDismiss = onDismissBulkCleanDialog
            )
        }
    }
}

@Composable
private fun BulkCleanQuickActionCard(
    bulkCleanItemCount: Int,
    onOpenBulkCleanDialog: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenBulkCleanDialog() }
            .testTag("bulk_clean_quick_action")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = stringResource(R.string.one_tap_bulk_clean),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.one_tap_bulk_clean),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        ),
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = stringResource(R.string.bulk_delete_prompt, bulkCleanItemCount),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = stringResource(R.string.screenshots_and_blurry_detected),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = onOpenBulkCleanDialog,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(48.dp)
            ) {
                Text(
                    text = stringResource(R.string.clean_now_btn),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Black)
                )
            }
        }
    }
}

@Composable
fun OnThisDayCard(
    summary: CategorySummary,
    onCleanClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCleanClick() }
            .testTag("on_this_day_card")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarToday,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.on_this_day_badge),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        ),
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = summary.formattedTotalSize,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.on_this_day_desc, summary.count),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = onCleanClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(48.dp)
            ) {
                Text(
                    text = stringResource(R.string.review_memories_cta, summary.count),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Black)
                )
            }
        }
    }
}

@Composable
fun CompactStreakCard(
    streakDays: Int,
    modifier: Modifier = Modifier
) {
    val accentOrange = MaterialTheme.colorScheme.tertiary
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accentOrange.copy(alpha = 0.35f)),
        modifier = modifier.testTag("cleanup_streak_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accentOrange.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LocalFireDepartment,
                        contentDescription = null,
                        tint = accentOrange,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.streak_days_short, streakDays),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (streakDays > 0) {
                        stringResource(R.string.streak_keep_going)
                    } else {
                        stringResource(R.string.streak_start_today)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    val activeDots = streakDays.coerceAtMost(5)
                    for (i in 1..5) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (i <= activeDots) accentOrange else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CompactMonthlyReportCard(
    onOpenReport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = modifier
            .clickable { onOpenReport() }
            .testTag("monthly_report_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.EmojiEvents,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.monthly_report_short),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }

            Text(
                text = stringResource(R.string.monthly_report_short_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun ScanResultsSummaryCard(
    onViewResults: () -> Unit,
    screenshotsCount: Int,
    duplicatesCount: Int,
    otherClutterCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val accentPurple = MaterialTheme.colorScheme.tertiary
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            Brush.horizontalGradient(
                colors = listOf(MaterialTheme.colorScheme.primary, accentPurple)
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onViewResults() }
            .testTag("scan_results_summary_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(accentPurple.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = null,
                        tint = accentPurple,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Text(
                        text = stringResource(R.string.detailed_scan_results_title),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.3.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (otherClutterCount > 0) {
                            stringResource(
                                R.string.scan_results_summary_all_counts,
                                screenshotsCount,
                                duplicatesCount,
                                otherClutterCount
                            )
                        } else {
                            stringResource(R.string.scan_results_summary_counts, screenshotsCount, duplicatesCount)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = onViewResults,
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentPurple,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("view_detailed_scan_results_button")
            ) {
                Text(
                    text = stringResource(R.string.analyze_btn),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

@Composable
private fun rememberFormattedBytes(bytes: Long): String {
    return androidx.compose.runtime.remember(bytes) {
        formatStorageBytes(bytes)
    }
}
