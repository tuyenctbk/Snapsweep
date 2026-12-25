package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.BurstGroup
import com.example.data.model.CategorySummary
import com.example.data.model.MediaCategory
import com.example.data.model.MediaItem
import com.example.data.model.formatStorageBytes
import com.example.ui.components.FullscreenViewer
import com.example.ui.components.StorageDistributionChart
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanResultsScreen(
    categories: List<CategorySummary>,
    onDeleteCategory: (MediaCategory) -> Unit,
    onDeleteItems: (List<MediaItem>) -> Unit = { items ->
        items.firstOrNull()?.category?.let { onDeleteCategory(it) }
    },
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var previewItem by remember { mutableStateOf<MediaItem?>(null) }

    val screenshotSummary = remember(categories) {
        categories.firstOrNull { it.category == MediaCategory.OLD_SCREENSHOTS }
    }

    val duplicateSummary = remember(categories) {
        categories.firstOrNull { it.category == MediaCategory.SIMILAR_BURSTS }
    }

    val blurrySummary = remember(categories) {
        categories.firstOrNull { it.category == MediaCategory.BLURRY_PHOTOS }
    }

    val heavySummary = remember(categories) {
        categories.firstOrNull { it.category == MediaCategory.HEAVY_MEDIA }
    }

    // Track items explicitly excluded (unchecked) by the user before deletion
    val excludedKeys = remember(categories) { mutableStateMapOf<String, Boolean>() }

    // Group burst photos by burstGroupId so the best shot is always protected
    val burstGroups = remember(duplicateSummary) {
        val rawItems = duplicateSummary?.items ?: emptyList()
        if (rawItems.isEmpty()) {
            emptyList()
        } else {
            val grouped = rawItems.groupBy { it.burstGroupId ?: "burst_single_${it.dateTakenMillis / 15_000L}" }
            grouped.entries.mapNotNull { (groupId, items) ->
                if (items.size < 2) return@mapNotNull null
                val ranked = items.sortedWith(
                    compareByDescending<MediaItem> { it.isBestInBurst }
                        .thenByDescending { it.blurScore }
                        .thenByDescending { it.width.toLong() * it.height.toLong() }
                        .thenByDescending { it.sizeBytes }
                )
                val best = ranked.first()
                BurstGroup(
                    groupId = groupId,
                    bestItem = best,
                    duplicates = ranked.drop(1),
                    allItems = ranked
                )
            }
        }
    }

    // User-overridden best-shot key per burst group
    val chosenBestByGroup = remember(burstGroups) {
        mutableStateMapOf<String, String>().apply {
            burstGroups.forEach { group -> put(group.groupId, group.bestItem.uniqueKey) }
        }
    }

    val excludedSnapshot = excludedKeys.toMap()
    val chosenBestSnapshot = chosenBestByGroup.toMap()

    val selectedDuplicateItems = remember(burstGroups, chosenBestSnapshot) {
        burstGroups.flatMap { group ->
            val keepKey = chosenBestSnapshot[group.groupId] ?: group.bestItem.uniqueKey
            group.allItems.filter { it.uniqueKey != keepKey }
        }
    }

    val selectedScreenshots = remember(screenshotSummary, excludedSnapshot) {
        (screenshotSummary?.items ?: emptyList()).filter { excludedSnapshot[it.uniqueKey] != true }
    }
    val selectedBlurry = remember(blurrySummary, excludedSnapshot) {
        (blurrySummary?.items ?: emptyList()).filter { excludedSnapshot[it.uniqueKey] != true }
    }
    val selectedHeavy = remember(heavySummary, excludedSnapshot) {
        (heavySummary?.items ?: emptyList()).filter { excludedSnapshot[it.uniqueKey] != true }
    }

    val screenshotBytes = selectedScreenshots.sumOf { it.sizeBytes }
    val duplicateBytes = selectedDuplicateItems.sumOf { it.sizeBytes }
    val blurryBytes = selectedBlurry.sumOf { it.sizeBytes }
    val heavyBytes = selectedHeavy.sumOf { it.sizeBytes }
    val totalItemsCount = selectedScreenshots.size +
        selectedDuplicateItems.size +
        selectedBlurry.size +
        selectedHeavy.size
    val totalSizeByteCount = screenshotBytes + duplicateBytes + blurryBytes + heavyBytes

    val formattedTotalSize = remember(totalSizeByteCount) { formatSize(totalSizeByteCount) }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("scan_results_screen"),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.scan_summary_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("back_to_dashboard_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                StorageDistributionChart(categories = categories)
            }

            // Summary Banner
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(16.dp))

                        Column {
                            Text(
                                text = stringResource(R.string.total_clutter),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formattedTotalSize,
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.found_deletable_files, totalItemsCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 1. OLD SCREENSHOTS SECTION
            item {
                CategoryScanCard(
                    title = stringResource(R.string.screenshots),
                    description = stringResource(R.string.category_old_screenshots_desc),
                    icon = Icons.Default.PhonelinkSetup,
                    badgeColor = MaterialTheme.colorScheme.primary,
                    summary = screenshotSummary,
                    excludedKeys = excludedSnapshot,
                    onToggleInclude = { key ->
                        excludedKeys[key] = excludedKeys[key] != true
                    },
                    onPreviewItem = { previewItem = it },
                    onDeleteSelected = { items ->
                        if (items.isNotEmpty()) onDeleteItems(items)
                    },
                    testTagSuffix = "screenshots"
                )
            }

            // 2. GROUPED DUPLICATE BURSTS SECTION (keeps best shot safe)
            item {
                GroupedBurstsCard(
                    burstGroups = burstGroups,
                    chosenBestByGroup = chosenBestSnapshot,
                    onChooseBest = { groupId, keepKey ->
                        chosenBestByGroup[groupId] = keepKey
                    },
                    onPreviewItem = { previewItem = it },
                    onDeleteDuplicates = {
                        if (selectedDuplicateItems.isNotEmpty()) {
                            onDeleteItems(selectedDuplicateItems)
                        }
                    }
                )
            }

            // 3. BLURRY PHOTOS SECTION
            item {
                CategoryScanCard(
                    title = stringResource(R.string.category_blurry_photos_title),
                    description = stringResource(R.string.category_blurry_photos_desc),
                    icon = Icons.Default.BlurOn,
                    badgeColor = MaterialTheme.colorScheme.tertiary,
                    summary = blurrySummary,
                    excludedKeys = excludedSnapshot,
                    onToggleInclude = { key ->
                        excludedKeys[key] = excludedKeys[key] != true
                    },
                    onPreviewItem = { previewItem = it },
                    onDeleteSelected = { items ->
                        if (items.isNotEmpty()) onDeleteItems(items)
                    },
                    testTagSuffix = "blurry"
                )
            }

            // 4. HEAVY MEDIA SECTION
            item {
                CategoryScanCard(
                    title = stringResource(R.string.category_heavy_media_title),
                    description = stringResource(R.string.category_heavy_media_desc),
                    icon = Icons.Default.Videocam,
                    badgeColor = MaterialTheme.colorScheme.error,
                    summary = heavySummary,
                    excludedKeys = excludedSnapshot,
                    onToggleInclude = { key ->
                        excludedKeys[key] = excludedKeys[key] != true
                    },
                    onPreviewItem = { previewItem = it },
                    onDeleteSelected = { items ->
                        if (items.isNotEmpty()) onDeleteItems(items)
                    },
                    testTagSuffix = "heavy"
                )
            }
        }
    }

    previewItem?.let { item ->
        FullscreenViewer(
            item = item,
            showActions = false,
            onDismiss = { previewItem = null }
        )
    }
}

@Composable
private fun GroupedBurstsCard(
    burstGroups: List<BurstGroup>,
    chosenBestByGroup: Map<String, String>,
    onChooseBest: (groupId: String, itemKey: String) -> Unit,
    onPreviewItem: (MediaItem) -> Unit,
    onDeleteDuplicates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedDuplicates = burstGroups.flatMap { group ->
        val keepKey = chosenBestByGroup[group.groupId] ?: group.bestItem.uniqueKey
        group.allItems.filter { it.uniqueKey != keepKey }
    }
    val totalReclaimable = selectedDuplicates.sumOf { it.sizeBytes }
    val formattedSize = remember(totalReclaimable) { formatSize(totalReclaimable) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.category_similar_bursts_title),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.burst_keep_best_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formattedSize,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Black),
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = stringResource(R.string.burst_groups_count, burstGroups.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (burstGroups.isEmpty() || selectedDuplicates.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.scan_clean_empty),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    burstGroups.forEachIndexed { idx, group ->
                        val keepKey = chosenBestByGroup[group.groupId] ?: group.bestItem.uniqueKey
                        val groupDupBytes = group.allItems
                            .filter { it.uniqueKey != keepKey }
                            .sumOf { it.sizeBytes }
                        val isExactDup = group.groupId.startsWith("exact_dup_")

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (isExactDup) Icons.Default.ContentCopy else Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isExactDup) {
                                                stringResource(R.string.exact_dup_group_label, idx + 1, group.allItems.size)
                                            } else {
                                                stringResource(R.string.burst_group_label, idx + 1, group.allItems.size)
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.burst_reclaim_label, formatSize(groupDupBytes)),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(group.allItems, key = { it.uniqueKey }) { item ->
                                        val isKept = item.uniqueKey == keepKey
                                        BurstThumbnailTile(
                                            item = item,
                                            isKeptBest = isKept,
                                            isAutoRecommended = item.isBestInBurst,
                                            onSelectAsBest = { onChooseBest(group.groupId, item.uniqueKey) },
                                            onZoom = { onPreviewItem(item) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = onDeleteDuplicates,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("delete_duplicates_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = stringResource(R.string.delete_duplicates_cta, selectedDuplicates.size, formattedSize),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.delete_duplicates_cta, selectedDuplicates.size, formattedSize),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun BurstThumbnailTile(
    item: MediaItem,
    isKeptBest: Boolean,
    isAutoRecommended: Boolean,
    onSelectAsBest: () -> Unit,
    onZoom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keepColor = MaterialTheme.colorScheme.secondary
    val trashColor = MaterialTheme.colorScheme.error
    val onKeepColor = MaterialTheme.colorScheme.onSecondary
    val onTrashColor = MaterialTheme.colorScheme.onError
    val borderColor = if (isKeptBest) keepColor else trashColor.copy(alpha = 0.8f)

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(124.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(if (isKeptBest) 2.5.dp else 1.5.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onSelectAsBest)
            .testTag("burst_item_${item.uniqueKey}")
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(item.uri)
                .crossfade(true)
                .build(),
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent, Color.Black.copy(alpha = 0.8f))
                    )
                )
        )

        // Top badge: Best Shot (Keep) vs Duplicate (Trash)
        Surface(
            color = if (isKeptBest) keepColor else trashColor,
            shape = RoundedCornerShape(bottomEnd = 8.dp),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Icon(
                    imageVector = if (isKeptBest) Icons.Default.Verified else Icons.Default.DeleteOutline,
                    contentDescription = null,
                    tint = if (isKeptBest) onKeepColor else onTrashColor,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = if (isKeptBest) {
                        stringResource(R.string.best_shot_badge)
                    } else {
                        stringResource(R.string.delete_badge)
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Black,
                        fontSize = 9.sp
                    ),
                    color = if (isKeptBest) onKeepColor else onTrashColor
                )
            }
        }

        // Top-end zoom inspect button (full 48.dp touch target)
        IconButton(
            onClick = onZoom,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .testTag("burst_zoom_${item.uniqueKey}")
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.ZoomIn,
                    contentDescription = stringResource(R.string.cd_zoom),
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        // Bottom metrics
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
        ) {
            Text(
                text = if (isAutoRecommended) {
                    stringResource(R.string.sharpest_hint)
                } else {
                    item.formattedSize
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp
                ),
                color = if (isAutoRecommended) keepColor else Color.White
            )
            Text(
                text = stringResource(R.string.scan_results_burst_metric, item.formattedSize, item.blurScore.toInt()),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Color.White.copy(alpha = 0.85f)
            )
        }
    }
}

@Composable
private fun CategoryScanCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeColor: Color,
    summary: CategorySummary?,
    excludedKeys: Map<String, Boolean>,
    onToggleInclude: (String) -> Unit,
    onPreviewItem: (MediaItem) -> Unit,
    onDeleteSelected: (List<MediaItem>) -> Unit,
    testTagSuffix: String,
    modifier: Modifier = Modifier
) {
    val itemsList = summary?.items ?: emptyList()
    val selectedItems = remember(itemsList, excludedKeys) {
        itemsList.filter { excludedKeys[it.uniqueKey] != true }
    }
    val selectedCount = selectedItems.size
    val selectedBytes = selectedItems.sumOf { it.sizeBytes }
    val selectedSizeText = remember(selectedBytes) { formatSize(selectedBytes) }
    val allSelected = itemsList.isNotEmpty() && selectedCount == itemsList.size

    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(badgeColor.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = selectedSizeText,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Black),
                        color = badgeColor
                    )
                    Text(
                        text = if (itemsList.isEmpty() || allSelected) {
                            stringResource(R.string.scan_results_files_count, itemsList.size)
                        } else {
                            stringResource(R.string.scan_results_selected_ratio, selectedCount, itemsList.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (itemsList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.scan_clean_empty),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.scan_results_tap_preview_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp)
                ) {
                    items(itemsList, key = { it.uniqueKey }) { item ->
                        val isIncluded = excludedKeys[item.uniqueKey] != true
                        ScanThumbnailItem(
                            item = item,
                            isIncluded = isIncluded,
                            onPreview = { onPreviewItem(item) },
                            onToggleInclude = { onToggleInclude(item.uniqueKey) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = { onDeleteSelected(selectedItems) },
                    enabled = selectedItems.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("delete_${testTagSuffix}_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (allSelected) {
                            stringResource(R.string.scan_results_delete_all_cta, title.uppercase(), selectedSizeText)
                        } else {
                            stringResource(R.string.scan_results_delete_selected_cta, selectedCount, selectedSizeText)
                        },
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanThumbnailItem(
    item: MediaItem,
    isIncluded: Boolean,
    onPreview: () -> Unit,
    onToggleInclude: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val dateStr = remember(item.dateTakenMillis) {
        val sdf = SimpleDateFormat("MMM dd", Locale.getDefault())
        sdf.format(Date(item.dateTakenMillis))
    }

    Box(
        modifier = modifier
            .size(116.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = if (isIncluded) 2.dp else 1.dp,
                color = if (isIncluded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onPreview)
            .testTag("scan_thumb_${item.uniqueKey}")
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(item.uri)
                .crossfade(true)
                .build(),
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            alpha = if (isIncluded) 1f else 0.45f,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent, Color.Black.copy(alpha = 0.8f))
                    )
                )
        )

        if (item.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Videocam,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        // Top-end include/exclude toggle button (full 48.dp touch target)
        IconButton(
            onClick = onToggleInclude,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .testTag("scan_toggle_${item.uniqueKey}")
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (isIncluded) MaterialTheme.colorScheme.error else Color.Black.copy(alpha = 0.6f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isIncluded) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = stringResource(
                        if (isIncluded) R.string.cd_include_in_delete else R.string.cd_exclude_from_delete
                    ),
                    tint = if (isIncluded) MaterialTheme.colorScheme.onError else Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
            contentAlignment = Alignment.BottomStart
        ) {
            Column {
                Text(
                    text = item.formattedSize,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp
                    ),
                    color = Color.White
                )
                Text(
                    text = dateStr,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    color = Color.White.copy(alpha = 0.85f)
                )
            }
        }
    }
}

private fun formatSize(bytes: Long): String = formatStorageBytes(bytes)
