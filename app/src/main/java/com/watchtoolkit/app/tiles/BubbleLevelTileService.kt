package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import java.util.Locale

private const val BUBBLE_ACCENT = 0xFF4ADE80L

class BubbleLevelTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(BUBBLE_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val hasSensor = ToolkitSensorRepository(applicationContext).hasBubbleSensor()
        val snapshots = applicationContext.toolkitPreferences().getTileSnapshots()

        val valueText: String
        val subtitleText: String
        if (!hasSensor) {
            valueText = "No sensor"
            subtitleText = "Level unavailable"
        } else if (snapshots.lastBubblePitchDeg != null && snapshots.lastBubbleRollDeg != null) {
            valueText = String.format(Locale.US, "%+.1f° / %+.1f°", snapshots.lastBubblePitchDeg, snapshots.lastBubbleRollDeg)
            subtitleText = "Last pitch / roll"
        } else {
            valueText = "Level"
            subtitleText = "Tap to measure"
        }

        return sensorLaunchTile(
            context = applicationContext,
            toolId = ToolId.BUBBLE,
            title = "Bubble Level",
            valueText = valueText,
            subtitleText = subtitleText,
            iconResId = R.drawable.ic_tile_bubble,
            accentArgb = BUBBLE_ACCENT
        )
    }
}
