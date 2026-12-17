package com.watchtoolkit.app.ui.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.core.lab.LabCsvExporter
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SavedCsvsScreen() {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val listState = rememberScalingLazyListState()

    var refreshKey by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }

    val files = remember(refreshKey) { LabCsvExporter.listSavedCsvFiles(context) }
    val exportPath = remember {
        LabCsvExporter.exportsDirectory(context).absolutePath
    }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        if (files.isEmpty()) {
            ToolEmptyOrErrorScreen(
                title = "Saved CSVs",
                message = "No CSV exports yet. Save any experiment run, then copy from $exportPath via adb pull.",
                accentColor = ToolkitPalette.CounterAccent
            )
            return@ScreenScaffold
        }

        ScalingLazyColumn(
            state = listState,
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
        ) {
            item(key = "csv_header") {
                ListHeader {
                    Text(
                        text = "Saved CSVs (${files.size})",
                        color = ToolkitPalette.TextPrimary
                    )
                }
            }

            item(key = "csv_adb_path") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.Surface)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Copy via adb pull",
                        style = MaterialTheme.typography.labelMedium,
                        color = ToolkitPalette.CounterAccent
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = exportPath,
                        style = MaterialTheme.typography.bodyExtraSmall,
                        color = ToolkitPalette.TextSecondary
                    )
                }
            }

            items(
                items = files,
                key = { it.name }
            ) { file ->
                val kb = (file.length() / 1024.0).coerceAtLeast(0.1)
                val modified = dateFmt.format(Date(file.lastModified()))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ToolkitPalette.SurfaceLow)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = ToolkitPalette.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f KB | %s", kb, modified),
                        style = MaterialTheme.typography.bodyExtraSmall.tabular(),
                        color = ToolkitPalette.TextSecondary,
                        maxLines = 1
                    )
                }
            }

            item(key = "csv_clear_all") {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!confirmClear) {
                            confirmClear = true
                        } else {
                            confirmClear = false
                            files.forEach { runCatching { it.delete() } }
                            refreshKey++
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = if (confirmClear) "Tap again to delete all" else "Delete all CSVs",
                        color = if (confirmClear) ToolkitPalette.Error else ToolkitPalette.TextPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
