package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import kotlin.math.roundToInt

private const val COMPASS_ACCENT = 0xFF22D3EEL

class CompassTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(COMPASS_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val hasSensor = ToolkitSensorRepository(applicationContext).hasCompassSensor()
        val snapshots = applicationContext.toolkitPreferences().getTileSnapshots()

        val valueText: String
        val subtitleText: String
        if (!hasSensor) {
            valueText = "No sensor"
            subtitleText = "Compass unavailable"
        } else if (snapshots.lastCompassDeg != null && snapshots.lastCompassCardinal != null) {
            valueText = "${snapshots.lastCompassDeg.roundToInt()}° ${snapshots.lastCompassCardinal}"
            subtitleText = "Last heading"
        } else {
            valueText = "Compass"
            subtitleText = "Tap to measure"
        }

        return sensorLaunchTile(
            context = applicationContext,
            toolId = ToolId.COMPASS,
            title = "Compass",
            valueText = valueText,
            subtitleText = subtitleText,
            iconResId = R.drawable.ic_tile_compass,
            accentArgb = COMPASS_ACCENT
        )
    }
}
