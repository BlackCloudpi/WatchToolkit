package com.watchtoolkit.app.tools.hearing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.data.DailyHearingSummary
import com.watchtoolkit.app.core.data.HearingHealthSettings
import com.watchtoolkit.app.core.data.HearingReportSnapshot
import com.watchtoolkit.app.core.data.TodayHearingReport
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun HearingReportScreen(
    onOpenSoundMeter: () -> Unit,
    onOpenHearingSettings: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as WatchToolkitApp }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current
    val listState = rememberScalingLazyListState()

    val settings by app.preferences.hearingSettingsFlow.collectAsStateWithLifecycle(
        initialValue = HearingHealthSettings()
    )
    val snapshot by app.hearingStore.reportFlow.collectAsStateWithLifecycle(
        initialValue = HearingReportSnapshot(
            today = TodayHearingReport(dateIso = LocalDate.now().toString()),
            weekly = emptyList()
        )
    )
    val liveDbA by app.hearingStore.liveCurrentDbA.collectAsStateWithLifecycle()
    val pauseReason by app.hearingStore.pauseReason.collectAsStateWithLifecycle()

    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.hearingStore.rolloverIfNeeded()
    }

    val today = snapshot.today
    val currentDb = liveDbA ?: today.currentDbA
    val approxSuffix = if (settings.hasUserCalibrated) "" else " (Approximate)"

    val doseColor = when {
        ambientState.isAmbient -> Color.White
        today.dosePercent >= 100.0 -> ToolkitPalette.ZoneHarmful
        today.dosePercent >= 80.0 -> ToolkitPalette.ZoneLoud
        today.dosePercent >= 50.0 -> ToolkitPalette.ZoneModerate
        else -> ToolkitPalette.ZoneQuiet
    }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        ScalingLazyColumn(
            state = listState,
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
        ) {
            item(key = "header_today") {
                ListHeader {
                    Text(
                        text = "Hearing Today",
                        color = ToolkitPalette.TextPrimary
                    )
                }
            }

            item(key = "dose_ring") {
                val doseInt = today.dosePercent.roundToInt()
                Box(
                    modifier = Modifier
                        .size(110.dp)
                        .semantics {
                            contentDescription = "Estimated daily noise dose $doseInt percent"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeW = 9.dp.toPx()
                        val arcSize = Size(size.width - strokeW, size.height - strokeW)
                        val topLeft = Offset(strokeW / 2f, strokeW / 2f)
                        drawArc(
                            color = if (ambientState.isAmbient) Color(0xFF333333) else ToolkitPalette.SurfaceHigh,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                        val sweep = (min(today.dosePercent, 100.0) / 100.0 * 360.0).toFloat()
                        if (sweep > 0f) {
                            drawArc(
                                color = doseColor,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round)
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "$doseInt%",
                            style = MaterialTheme.typography.titleLarge.tabular(),
                            color = doseColor,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Est. dose",
                            style = MaterialTheme.typography.labelSmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    }
                }
            }

            item(key = "status_line") {
                val statusLabel = when {
                    !settings.soundMonitoringEnabled -> "Noise Guard off"
                    pauseReason != null -> "Paused: ${pauseReason?.label}"
                    else -> "Noise Guard active (16 kHz Eco)"
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ambientState.isAmbient) Color.White else ToolkitPalette.HearingAccent,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item(key = "today_metrics") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    MetricRow(
                        label = "Current",
                        value = currentDb?.let { "${it.roundToInt()} dBA$approxSuffix" } ?: "Not measured"
                    )
                    MetricRow(
                        label = "Above ${settings.loudThresholdDb} dBA",
                        value = formatDuration(today.timeAboveThresholdSec)
                    )
                    MetricRow(
                        label = "Peak",
                        value = today.peakDbA?.let { "${it.roundToInt()} dBA$approxSuffix" } ?: "--"
                    )
                    MetricRow(
                        label = "Average",
                        value = today.averageDbA?.let { "${it.roundToInt()} dBA$approxSuffix" } ?: "--"
                    )
                }
            }

            item(key = "header_weekly") {
                ListHeader {
                    Text(
                        text = "Weekly Dose",
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            item(key = "weekly_chart") {
                WeeklyDoseChart(
                    weekly = snapshot.weekly,
                    isAmbient = ambientState.isAmbient,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .padding(horizontal = 10.dp)
                )
            }

            item(key = "loudest_hour") {
                val loudest = snapshot.weekly
                    .filter { it.loudestHour != null && it.loudestHourDb != null }
                    .maxByOrNull { it.loudestHourDb ?: 0f }
                val loudestText = if (loudest != null && loudest.loudestHour != null && loudest.loudestHourDb != null) {
                    val hr = String.format(Locale.US, "%02d:00", loudest.loudestHour)
                    "Loudest hour: ${loudest.dateIso.takeLast(5)} $hr (${loudest.loudestHourDb.roundToInt()} dBA)"
                } else {
                    "Loudest hour: no data yet"
                }
                Text(
                    text = loudestText,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = ToolkitPalette.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!ambientState.isAmbient) {
                item(key = "open_sound_meter") {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenSoundMeter()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ToolkitPalette.SoundAccent,
                            contentColor = ToolkitPalette.OledBlack
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Live Sound Meter", maxLines = 1)
                    }
                }

                item(key = "open_hearing_settings") {
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenHearingSettings()
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ToolkitPalette.Surface,
                            contentColor = ToolkitPalette.TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(text = "Hearing Health settings", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                item(key = "clear_data") {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (!confirmClear) {
                                confirmClear = true
                            } else {
                                confirmClear = false
                                scope.launch {
                                    app.hearingStore.clearAllData()
                                    TileService.getUpdater(context)
                                        .requestUpdate(NoiseGuardTileService::class.java)
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = if (confirmClear) "Tap again to clear" else "Clear data",
                            color = if (confirmClear) ToolkitPalette.Error else ToolkitPalette.TextPrimary,
                            maxLines = 1
                        )
                    }
                }
            }

            item(key = "awareness_disclaimer") {
                Text(
                    text = "Awareness tool only, not a medical device. Stored on watch only.",
                    style = MaterialTheme.typography.bodyExtraSmall,
                    color = ToolkitPalette.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = ToolkitPalette.TextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = ToolkitPalette.TextPrimary,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun WeeklyDoseChart(
    weekly: List<DailyHearingSummary>,
    isAmbient: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val slots = 7
            val barSlotW = size.width / slots
            val barW = barSlotW * 0.56f
            val h = size.height
            val baseColor = if (isAmbient) Color(0xFF333333) else ToolkitPalette.SurfaceHigh

            val padded = List(slots) { idx ->
                val offset = idx - (slots - weekly.size)
                if (offset >= 0) weekly[offset] else null
            }

            for ((i, item) in padded.withIndex()) {
                val x = i * barSlotW + (barSlotW - barW) / 2f
                drawRoundRect(
                    color = baseColor,
                    topLeft = Offset(x, 0f),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                val pct = (item?.dosePercent ?: 0.0).coerceIn(0.0, 100.0)
                if (pct > 0.0) {
                    val fillH = (pct / 100.0 * h).toFloat().coerceAtLeast(3.dp.toPx())
                    val color = when {
                        isAmbient -> Color.White
                        pct >= 100.0 -> ToolkitPalette.ZoneHarmful
                        pct >= 80.0 -> ToolkitPalette.ZoneLoud
                        pct >= 50.0 -> ToolkitPalette.ZoneModerate
                        else -> ToolkitPalette.ZoneQuiet
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, h - fillH),
                        size = Size(barW, fillH),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            val labels = List(7) { idx ->
                val offset = idx - (7 - weekly.size)
                if (offset >= 0) {
                    runCatching { LocalDate.parse(weekly[offset].dateIso).dayOfWeek.name.take(1) }
                        .getOrDefault("-")
                } else {
                    "-"
                }
            }
            for (lbl in labels) {
                Text(
                    text = lbl,
                    style = MaterialTheme.typography.labelSmall,
                    color = ToolkitPalette.TextSecondary
                )
            }
        }
    }
}

private fun formatDuration(totalSec: Long): String {
    if (totalSec <= 0L) return "0m 0s"
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m ${secs}s"
        else -> "${secs}s"
    }
}
