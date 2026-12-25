package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.CategorySummary
import com.example.data.model.MediaCategory
import com.example.data.model.formatStorageBytes
import java.util.Locale

internal data class StorageChartSliceSpec(
    val id: String,
    val titleResId: Int,
    val bytes: Long,
    val count: Int,
    val colorHex: Long,
    val isScreenshot: Boolean = false
)

internal fun buildStorageChartSlices(categories: List<CategorySummary>): List<StorageChartSliceSpec> {
    val screenshotBytes = categories.firstOrNull { it.category == MediaCategory.OLD_SCREENSHOTS }?.totalSizeBytes ?: 0L
    val screenshotCount = categories.firstOrNull { it.category == MediaCategory.OLD_SCREENSHOTS }?.count ?: 0

    val duplicateBytes = categories.firstOrNull { it.category == MediaCategory.SIMILAR_BURSTS }?.totalSizeBytes ?: 0L
    val duplicateCount = categories.firstOrNull { it.category == MediaCategory.SIMILAR_BURSTS }?.count ?: 0

    val blurryBytes = categories.firstOrNull { it.category == MediaCategory.BLURRY_PHOTOS }?.totalSizeBytes ?: 0L
    val blurryCount = categories.firstOrNull { it.category == MediaCategory.BLURRY_PHOTOS }?.count ?: 0

    val heavyBytes = categories.firstOrNull { it.category == MediaCategory.HEAVY_MEDIA }?.totalSizeBytes ?: 0L
    val heavyCount = categories.firstOrNull { it.category == MediaCategory.HEAVY_MEDIA }?.count ?: 0

    val otherCategories = categories.filter {
        it.category != MediaCategory.OLD_SCREENSHOTS &&
            it.category != MediaCategory.SIMILAR_BURSTS &&
            it.category != MediaCategory.BLURRY_PHOTOS &&
            it.category != MediaCategory.HEAVY_MEDIA
    }
    val otherBytes = otherCategories.sumOf { it.totalSizeBytes }
    val otherCount = otherCategories.sumOf { it.count }

    val list = mutableListOf<StorageChartSliceSpec>()
    if (screenshotBytes > 0L || screenshotCount > 0) {
        list.add(
            StorageChartSliceSpec(
                id = "screenshots",
                titleResId = R.string.storage_chart_screenshots,
                bytes = screenshotBytes,
                count = screenshotCount,
                colorHex = MediaCategory.OLD_SCREENSHOTS.badgeColorHex,
                isScreenshot = true
            )
        )
    }
    if (duplicateBytes > 0L || duplicateCount > 0) {
        list.add(
            StorageChartSliceSpec(
                id = "duplicates",
                titleResId = R.string.storage_chart_duplicates,
                bytes = duplicateBytes,
                count = duplicateCount,
                colorHex = MediaCategory.SIMILAR_BURSTS.badgeColorHex
            )
        )
    }
    if (blurryBytes > 0L || blurryCount > 0) {
        list.add(
            StorageChartSliceSpec(
                id = "blurry",
                titleResId = R.string.storage_chart_blurry,
                bytes = blurryBytes,
                count = blurryCount,
                colorHex = MediaCategory.BLURRY_PHOTOS.badgeColorHex
            )
        )
    }
    if (heavyBytes > 0L || heavyCount > 0) {
        list.add(
            StorageChartSliceSpec(
                id = "heavy",
                titleResId = R.string.storage_chart_heavy,
                bytes = heavyBytes,
                count = heavyCount,
                colorHex = MediaCategory.HEAVY_MEDIA.badgeColorHex
            )
        )
    }
    if (otherBytes > 0L || otherCount > 0) {
        list.add(
            StorageChartSliceSpec(
                id = "other",
                titleResId = R.string.storage_chart_other,
                bytes = otherBytes,
                count = otherCount,
                colorHex = MediaCategory.RECEIPTS_DOCS.badgeColorHex
            )
        )
    }
    return list
}

/**
 * Circular Storage Chart rendered natively with Jetpack Compose Canvas.
 * Visualizes actual scanned clutter categories without placeholder estimates.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StorageDistributionChart(
    categories: List<CategorySummary>,
    modifier: Modifier = Modifier
) {
    val slices = remember(categories) { buildStorageChartSlices(categories) }
    val totalBytes = remember(slices) { slices.sumOf { it.bytes } }
    val hasClutterData = slices.isNotEmpty() && totalBytes > 0L
    val screenshotSlice = remember(slices) { slices.firstOrNull { it.isScreenshot } }
    val screenshotPercentage = remember(slices, totalBytes) {
        if (totalBytes <= 0L || screenshotSlice == null) 0f
        else (screenshotSlice.bytes.toFloat() / totalBytes.toFloat()) * 100f
    }

    val totalFormatted = remember(totalBytes) {
        formatStorageBytes(totalBytes)
    }

    val animatedProgress = remember(totalBytes) { Animatable(0f) }
    LaunchedEffect(totalBytes) {
        animatedProgress.snapTo(0f)
        animatedProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing)
        )
    }

    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val cleanRingColor = MaterialTheme.colorScheme.secondary

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("storage_distribution_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            // Header Row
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
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (hasClutterData) Icons.Default.PieChart else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (hasClutterData) MaterialTheme.colorScheme.primary else cleanRingColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.storage_distribution_title),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.storage_distribution_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = (if (hasClutterData) MaterialTheme.colorScheme.primary else cleanRingColor).copy(alpha = 0.12f),
                    border = BorderStroke(
                        1.dp,
                        (if (hasClutterData) MaterialTheme.colorScheme.primary else cleanRingColor).copy(alpha = 0.35f)
                    )
                ) {
                    Text(
                        text = if (hasClutterData) {
                            stringResource(R.string.storage_chart_screenshots_share, screenshotPercentage)
                        } else {
                            stringResource(R.string.storage_chart_clean_badge)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (hasClutterData) MaterialTheme.colorScheme.primary else cleanRingColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Donut Chart & Center Metrics Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(156.dp)
                        .testTag("storage_donut_chart_canvas"),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidth = 20.dp.toPx()
                        val padding = strokeWidth / 2f + 4.dp.toPx()
                        val diameter = size.minDimension - (padding * 2f)
                        val arcSize = Size(diameter, diameter)
                        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)

                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth)
                        )

                        if (hasClutterData) {
                            var currentStartAngle = -90f
                            val gapAngle = if (slices.size > 1) 3f else 0f

                            for (slice in slices) {
                                val sliceRatio = slice.bytes.toFloat() / totalBytes.toFloat()
                                val fullSweep = sliceRatio * (360f - (gapAngle * slices.size))
                                val animatedSweep = fullSweep * animatedProgress.value

                                if (animatedSweep > 0.5f) {
                                    drawArc(
                                        color = Color(slice.colorHex),
                                        startAngle = currentStartAngle,
                                        sweepAngle = animatedSweep,
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = Stroke(
                                            width = strokeWidth,
                                            cap = StrokeCap.Round
                                        )
                                    )
                                }
                                currentStartAngle += fullSweep + gapAngle
                            }
                        } else {
                            drawArc(
                                color = cleanRingColor.copy(alpha = 0.45f),
                                startAngle = -90f,
                                sweepAngle = 360f * animatedProgress.value,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth)
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = totalFormatted,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Black,
                                fontSize = 18.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (hasClutterData) {
                                stringResource(R.string.storage_chart_total)
                            } else {
                                stringResource(R.string.storage_chart_zero_clutter)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (!hasClutterData) {
                Text(
                    text = stringResource(R.string.storage_chart_no_clutter_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 2
                ) {
                    slices.forEach { slice ->
                        val percentage = if (totalBytes > 0L) (slice.bytes.toFloat() / totalBytes.toFloat()) * 100f else 0f
                        Surface(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .testTag("storage_legend_${slice.id}"),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color(slice.colorHex))
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f, fill = false)) {
                                    Text(
                                        text = stringResource(slice.titleResId),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatStorageBytes(slice.bytes)} • ${String.format(Locale.getDefault(), "%.0f%%", percentage)}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 10.sp,
                                            color = if (slice.isScreenshot) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
