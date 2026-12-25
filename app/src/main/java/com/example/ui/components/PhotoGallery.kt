package com.example.ui.components

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.minimumInteractiveComponentSize
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.CleanedMediaSummary
import com.example.data.model.MediaCategory
import com.example.data.model.MediaItem
import com.example.data.model.formatStorageBytes
import com.example.data.scanner.isLikelyScreenshot
import com.example.data.scanner.resolveMediaDateMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LocalPhotoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val dateTakenMillis: Long,
    val width: Int = 0,
    val height: Int = 0,
    val isLowQuality: Boolean = false,
    val isScreenshot: Boolean = false
) {
    val formattedSize: String
        get() {
            val mb = sizeBytes / (1024f * 1024f)
            return if (mb >= 1024) {
                String.format("%.2f GB", mb / 1024f)
            } else if (mb >= 1) {
                String.format("%.1f MB", mb)
            } else {
                val kb = sizeBytes / 1024f
                String.format("%.0f KB", kb)
            }
        }
}

enum class GalleryGroupMode {
    DATE_TAKEN, APP_ORIGIN, ALL
}

enum class GalleryFilterMode {
    ALL, LOW_QUALITY, SCREENSHOTS, LARGE_FILES
}

/**
 * A responsive Photo Gallery composable that queries local images using [ContentResolver]
 * and displays them in a LazyVerticalGrid layout with quick 'Select All', 'Select Filtered',
 * 'Select Low-Quality', and batch deletion capabilities.
 */
@Composable
fun PhotoGallery(
    modifier: Modifier = Modifier,
    columnsCount: Int = 3,
    refreshTrigger: Int = 0,
    onPhotoClick: ((LocalPhotoItem) -> Unit)? = null,
    onPhotosDeleted: (List<CleanedMediaSummary>) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var photos by remember { mutableStateOf<List<LocalPhotoItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedPhoto by remember { mutableStateOf<LocalPhotoItem?>(null) }
    var groupMode by remember { mutableStateOf(GalleryGroupMode.DATE_TAKEN) }
    var filterMode by remember { mutableStateOf(GalleryFilterMode.ALL) }

    // Multi-selection mode states
    var isSelectionMode by remember { mutableStateOf(false) }
    val selectedPhotos = remember { mutableStateListOf<LocalPhotoItem>() }
    var showDeleteConfirmation by remember { mutableStateOf(false) }

    val deleteRequestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val attempted = selectedPhotos.toList()
            selectedPhotos.clear()
            isSelectionMode = false
            isLoading = true
            coroutineScope.launch {
                val updated = fetchLocalPhotos(context)
                val remainingIds = updated.map { it.id }.toSet()
                val deleted = attempted.filter { !remainingIds.contains(it.id) }
                photos = updated
                isLoading = false
                if (deleted.isNotEmpty()) {
                    onPhotosDeleted(deleted.map { it.toCleanedSummary() })
                }
            }
        }
    }

    LaunchedEffect(refreshTrigger) {
        isLoading = true
        photos = fetchLocalPhotos(context)
        isLoading = false
    }

    // Apply active filter to photo list
    val filteredPhotos = remember(photos, filterMode) {
        when (filterMode) {
            GalleryFilterMode.ALL -> photos
            GalleryFilterMode.LOW_QUALITY -> photos.filter { it.isLowQuality }
            GalleryFilterMode.SCREENSHOTS -> photos.filter { it.isScreenshot }
            GalleryFilterMode.LARGE_FILES -> photos.filter { it.sizeBytes > 3L * 1024 * 1024 }
        }
    }

    // Localized group labels
    val labelToday = stringResource(R.string.gallery_group_today)
    val labelYesterday = stringResource(R.string.gallery_group_yesterday)
    val labelThisWeek = stringResource(R.string.gallery_group_this_week)
    val labelThisMonth = stringResource(R.string.gallery_group_this_month)
    val labelOlder = stringResource(R.string.gallery_group_older)
    val labelScreenshots = stringResource(R.string.gallery_group_screenshots)
    val labelWhatsapp = stringResource(R.string.gallery_group_whatsapp)
    val labelCamera = stringResource(R.string.gallery_group_camera)
    val labelDownloads = stringResource(R.string.gallery_group_downloads)
    val labelPhotos = stringResource(R.string.gallery_group_photos)

    // Compute grouped photos from filtered list
    val groupedPhotos = remember(
        filteredPhotos,
        groupMode,
        labelToday,
        labelYesterday,
        labelThisWeek,
        labelThisMonth,
        labelOlder,
        labelScreenshots,
        labelWhatsapp,
        labelCamera,
        labelDownloads,
        labelPhotos
    ) {
        when (groupMode) {
            GalleryGroupMode.DATE_TAKEN -> {
                filteredPhotos.groupBy { photo ->
                    val now = System.currentTimeMillis()
                    val diffDays = (now - photo.dateTakenMillis) / (1000 * 60 * 60 * 24)
                    when {
                        diffDays <= 0 -> labelToday
                        diffDays <= 1 -> labelYesterday
                        diffDays <= 7 -> labelThisWeek
                        diffDays <= 30 -> labelThisMonth
                        else -> labelOlder
                    }
                }
            }
            GalleryGroupMode.APP_ORIGIN -> {
                filteredPhotos.groupBy { photo ->
                    when {
                        photo.isScreenshot -> labelScreenshots
                        photo.displayName.contains("WA", ignoreCase = true) || photo.displayName.contains("WhatsApp", ignoreCase = true) -> labelWhatsapp
                        photo.displayName.contains("IMG", ignoreCase = true) || photo.displayName.contains("PXL", ignoreCase = true) -> labelCamera
                        else -> labelDownloads
                    }
                }
            }
            GalleryGroupMode.ALL -> mapOf(labelPhotos to filteredPhotos)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("photo_gallery_container")
    ) {
        // Title and Selection Mode Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isSelectionMode) stringResource(R.string.batch_delete_mode) else stringResource(R.string.local_gallery),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                ),
                color = if (isSelectionMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isSelectionMode) {
                    Text(
                        text = stringResource(R.string.cancel),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable {
                                isSelectionMode = false
                                selectedPhotos.clear()
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("gallery_cancel_selection_btn")
                    )
                } else {
                    Text(
                        text = stringResource(R.string.select_multiple),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { isSelectionMode = true }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("gallery_select_mode_toggle")
                    )
                }
            }
        }

        // Quick Batch Selection Action Bar (Select All / Select Low Quality / Select Filtered)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Select All Button
            val allSelected = selectedPhotos.size == filteredPhotos.size && filteredPhotos.isNotEmpty()
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSelectionMode && allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable {
                        isSelectionMode = true
                        if (selectedPhotos.size == filteredPhotos.size) {
                            selectedPhotos.clear()
                        } else {
                            selectedPhotos.clear()
                            selectedPhotos.addAll(filteredPhotos)
                        }
                    }
                    .testTag("gallery_select_all_btn")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.SelectAll,
                        contentDescription = null,
                        tint = if (allSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (allSelected) {
                            stringResource(R.string.deselect_all)
                        } else {
                            stringResource(R.string.select_all)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (allSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            }

            // Select Low-Quality Button (One-tap select low-quality photos for deletion)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selectedPhotos.isNotEmpty() && selectedPhotos.all { it.isLowQuality }) MaterialTheme.colorScheme.error.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable {
                        isSelectionMode = true
                        val lowQualityPhotos = photos.filter { it.isLowQuality }
                        selectedPhotos.clear()
                        selectedPhotos.addAll(lowQualityPhotos)
                    }
                    .testTag("gallery_select_low_quality_btn")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.select_low_quality),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            }

            // Select Filtered Button (If a filter is active)
            if (filterMode != GalleryFilterMode.ALL) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable {
                            isSelectionMode = true
                            selectedPhotos.clear()
                            selectedPhotos.addAll(filteredPhotos)
                        }
                        .testTag("gallery_select_filtered_btn")
                ) {
                    Text(
                        text = stringResource(R.string.select_filtered),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Filter Bar Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.filter_by),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            GalleryFilterChip(
                label = stringResource(R.string.filter_all),
                isSelected = filterMode == GalleryFilterMode.ALL,
                onClick = { filterMode = GalleryFilterMode.ALL },
                testTag = "filter_chip_all"
            )

            GalleryFilterChip(
                label = stringResource(R.string.filter_low_quality),
                isSelected = filterMode == GalleryFilterMode.LOW_QUALITY,
                onClick = { filterMode = GalleryFilterMode.LOW_QUALITY },
                testTag = "filter_chip_low_quality"
            )

            GalleryFilterChip(
                label = stringResource(R.string.filter_screenshots),
                isSelected = filterMode == GalleryFilterMode.SCREENSHOTS,
                onClick = { filterMode = GalleryFilterMode.SCREENSHOTS },
                testTag = "filter_chip_screenshots"
            )

            GalleryFilterChip(
                label = stringResource(R.string.filter_large_files),
                isSelected = filterMode == GalleryFilterMode.LARGE_FILES,
                onClick = { filterMode = GalleryFilterMode.LARGE_FILES },
                testTag = "filter_chip_large_files"
            )
        }

        // Group Mode Chips Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.group_by),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            GalleryGroupChip(
                label = stringResource(R.string.group_date_taken),
                isSelected = groupMode == GalleryGroupMode.DATE_TAKEN,
                onClick = { groupMode = GalleryGroupMode.DATE_TAKEN }
            )

            GalleryGroupChip(
                label = stringResource(R.string.group_app_origin),
                isSelected = groupMode == GalleryGroupMode.APP_ORIGIN,
                onClick = { groupMode = GalleryGroupMode.APP_ORIGIN }
            )

            GalleryGroupChip(
                label = stringResource(R.string.group_all),
                isSelected = groupMode == GalleryGroupMode.ALL,
                onClick = { groupMode = GalleryGroupMode.ALL }
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when {
                isLoading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("photo_gallery_loading")
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.loading_photos_gallery),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                filteredPhotos.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Collections,
                                contentDescription = stringResource(R.string.no_photos_gallery_title),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = if (photos.isEmpty()) {
                                stringResource(R.string.no_photos_gallery_title)
                            } else {
                                stringResource(R.string.no_photos_match_filter)
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (photos.isEmpty()) {
                                stringResource(R.string.no_photos_gallery_desc)
                            } else {
                                stringResource(R.string.gallery_filter_empty_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columnsCount),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("photo_gallery_grid"),
                        contentPadding = PaddingValues(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        groupedPhotos.forEach { (headerTitle, sectionPhotos) ->
                            item(span = { GridItemSpan(columnsCount) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = 4.dp)
                                ) {
                                    Text(
                                        text = "$headerTitle (${sectionPhotos.size})",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            items(
                                items = sectionPhotos,
                                key = { photo -> "${headerTitle}_${photo.id}" }
                            ) { photo ->
                                val isSelected = selectedPhotos.any { it.id == photo.id }
                                PhotoGridTile(
                                    photo = photo,
                                    isSelected = isSelected,
                                    isSelectionMode = isSelectionMode,
                                    onClick = {
                                        if (isSelectionMode) {
                                            if (isSelected) {
                                                selectedPhotos.removeAll { it.id == photo.id }
                                            } else {
                                                selectedPhotos.add(photo)
                                            }
                                        } else {
                                            if (onPhotoClick != null) {
                                                onPhotoClick(photo)
                                            } else {
                                                selectedPhoto = photo
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Fullscreen zoom viewer reused from FullscreenViewer
            selectedPhoto?.let { photo ->
                val headerLabel = when {
                    photo.isScreenshot -> stringResource(R.string.screenshot_badge)
                    photo.isLowQuality -> stringResource(R.string.low_quality_badge)
                    else -> stringResource(R.string.gallery_group_photos)
                }
                FullscreenViewer(
                    item = photo.toMediaItem(),
                    showActions = false,
                    headerLabelOverride = headerLabel,
                    onDismiss = { selectedPhoto = null }
                )
            }

            // Floating multi-delete bar
            androidx.compose.animation.AnimatedVisibility(
                visible = isSelectionMode && selectedPhotos.isNotEmpty(),
                enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.photos_selected, selectedPhotos.size),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            val totalSize = selectedPhotos.sumOf { it.sizeBytes }
                            val formatted = formatStorageBytes(totalSize)
                            Text(
                                text = stringResource(R.string.to_free, formatted),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                            )
                        }
                        Button(
                            onClick = { showDeleteConfirmation = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("gallery_confirm_delete_bar_btn")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.delete_selected), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }

            // Delete Confirmation Dialog
            if (showDeleteConfirmation) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirmation = false },
                    title = { Text(stringResource(R.string.delete_selected_title)) },
                    text = { Text(stringResource(R.string.delete_selected_confirm, selectedPhotos.size)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDeleteConfirmation = false
                                val uris = selectedPhotos.map { it.uri }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    try {
                                        val pendingIntent = MediaStore.createDeleteRequest(context.contentResolver, uris)
                                        deleteRequestLauncher.launch(
                                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                        )
                                    } catch (e: Exception) {
                                        val attempted = selectedPhotos.toList()
                                        coroutineScope.launch {
                                            val deleted = deleteLocalPhotosDirectly(context, attempted)
                                            selectedPhotos.clear()
                                            isSelectionMode = false
                                            photos = fetchLocalPhotos(context)
                                            if (deleted.isNotEmpty()) {
                                                onPhotosDeleted(deleted.map { it.toCleanedSummary() })
                                            }
                                        }
                                    }
                                } else {
                                    val attempted = selectedPhotos.toList()
                                    coroutineScope.launch {
                                        val deleted = deleteLocalPhotosDirectly(context, attempted)
                                        selectedPhotos.clear()
                                        isSelectionMode = false
                                        photos = fetchLocalPhotos(context)
                                        if (deleted.isNotEmpty()) {
                                            onPhotosDeleted(deleted.map { it.toCleanedSummary() })
                                        }
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(R.string.delete_button), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteConfirmation = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun GalleryFilterChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        )
    }
}

@Composable
private fun GalleryGroupChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        )
    }
}

suspend fun deleteLocalPhotosDirectly(context: Context, items: List<LocalPhotoItem>): List<LocalPhotoItem> {
    val deleted = mutableListOf<LocalPhotoItem>()
    withContext(Dispatchers.IO) {
        for (item in items) {
            try {
                val rows = context.contentResolver.delete(item.uri, null, null)
                if (rows > 0) deleted.add(item)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
    return deleted
}

@Composable
private fun PhotoGridTile(
    photo: LocalPhotoItem,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("photo_gallery_item_${photo.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(
            if (isSelected) 2.dp else 0.5.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(photo.uri)
                    .crossfade(true)
                    .size(256)
                    .build(),
                contentDescription = photo.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Top Badges (Low Quality, Screenshot)
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (photo.isLowQuality) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.92f)
                    ) {
                        Text(
                            text = stringResource(R.string.low_quality_badge),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiary
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
                if (photo.isScreenshot) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
                    ) {
                        Text(
                            text = stringResource(R.string.screenshot_badge),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // Selection overlay and checkbox
            if (isSelectionMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent
                        )
                )

                Box(
                    modifier = Modifier
                        .padding(6.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.5f)
                        )
                        .align(Alignment.TopEnd),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Bottom Gradient & Size Overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                        )
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Text(
                    text = photo.formattedSize,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun LocalPhotoItem.toCleanedSummary(): CleanedMediaSummary {
    val categoryName = when {
        isScreenshot -> MediaCategory.OLD_SCREENSHOTS.name
        isLowQuality -> MediaCategory.BLURRY_PHOTOS.name
        else -> MediaCategory.ON_THIS_DAY.name
    }
    return CleanedMediaSummary(
        roomMediaId = id,
        sizeBytes = sizeBytes,
        categoryName = categoryName
    )
}

private fun LocalPhotoItem.toMediaItem(): MediaItem {
    val category = when {
        isScreenshot -> MediaCategory.OLD_SCREENSHOTS
        isLowQuality -> MediaCategory.BLURRY_PHOTOS
        else -> MediaCategory.ON_THIS_DAY
    }
    return MediaItem(
        id = id,
        uri = uri,
        title = displayName,
        sizeBytes = sizeBytes,
        dateTakenMillis = dateTakenMillis,
        category = category,
        width = width,
        height = height,
        isVideo = false
    )
}

/**
 * Queries [MediaStore.Images.Media.EXTERNAL_CONTENT_URI] reusing shared screenshot detection
 * and reliable date fallback helpers from MediaScannerRepository.
 */
suspend fun fetchLocalPhotos(context: Context): List<LocalPhotoItem> = withContext(Dispatchers.IO) {
    val photos = mutableListOf<LocalPhotoItem>()
    val projection = mutableListOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.DATE_TAKEN,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.WIDTH,
        MediaStore.Images.Media.HEIGHT,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(MediaStore.Images.Media.RELATIVE_PATH)
        }
    }.toTypedArray()
    val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

    try {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            sortOrder
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val dateTakenColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
            val dateModifiedColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
            val widthColumn = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
            val heightColumn = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
            val bucketColumn = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val relativePathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                -1
            }

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val name = cursor.getString(nameColumn) ?: context.getString(R.string.default_photo_numbered, id)
                val size = cursor.getLong(sizeColumn)
                val rawDateTaken = if (dateTakenColumn >= 0) cursor.getLong(dateTakenColumn) else 0L
                val rawDateModifiedSec = if (dateModifiedColumn >= 0) cursor.getLong(dateModifiedColumn) else 0L
                val dateMillis = resolveMediaDateMillis(
                    dateTakenMillis = rawDateTaken,
                    dateModifiedMillis = rawDateModifiedSec * 1000L
                )
                val width = if (widthColumn >= 0) cursor.getInt(widthColumn) else 0
                val height = if (heightColumn >= 0) cursor.getInt(heightColumn) else 0
                val bucketName = if (bucketColumn >= 0) cursor.getString(bucketColumn) else null
                val relativePath = if (relativePathColumn >= 0) cursor.getString(relativePathColumn) else null
                val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

                val isScreenshot = isLikelyScreenshot(
                    displayName = name,
                    relativePath = relativePath,
                    bucketName = bucketName
                )
                val isLowQuality = ((width > 0 && width < 720) || (height > 0 && height < 720) || (size in 1..95_000))

                photos.add(
                    LocalPhotoItem(
                        id = id,
                        uri = contentUri,
                        displayName = name,
                        sizeBytes = size,
                        dateTakenMillis = dateMillis,
                        width = width,
                        height = height,
                        isLowQuality = isLowQuality,
                        isScreenshot = isScreenshot
                    )
                )
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return@withContext photos
}
