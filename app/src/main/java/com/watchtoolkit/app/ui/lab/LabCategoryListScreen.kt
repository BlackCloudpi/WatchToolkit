package com.watchtoolkit.app.ui.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.lab.LabCategory
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.ui.components.ToolEmptyOrErrorScreen
import com.watchtoolkit.app.ui.theme.ToolkitPalette

@Composable
fun LabCategoryListScreen(
    category: LabCategory,
    sensorRepository: ToolkitSensorRepository,
    onOpenExperiment: (ExperimentId) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val listState = rememberScalingLazyListState()
    val accent = LabCatalog.categoryAccent(category)
    val icon = LabCatalog.categoryIcon(category)

    val supportedExperiments = remember(category, sensorRepository) {
        ExperimentId.byCategory(category).filter { sensorRepository.isExperimentSupported(it) }
    }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        if (supportedExperiments.isEmpty()) {
            ToolEmptyOrErrorScreen(
                title = category.title,
                message = "No required sensors found on this watch.",
                accentColor = accent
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
            item(key = "cat_header") {
                ListHeader {
                    Text(
                        text = category.title,
                        color = accent
                    )
                }
            }

            items(
                items = supportedExperiments,
                key = { it.routeId }
            ) { exp ->
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenExperiment(exp)
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ToolkitPalette.Surface,
                        contentColor = ToolkitPalette.TextPrimary,
                        secondaryContentColor = ToolkitPalette.TextSecondary,
                        iconColor = accent
                    ),
                    icon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = exp.shortSubtitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = exp.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
