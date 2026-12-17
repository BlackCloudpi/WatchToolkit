package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.math.LuxClassifier
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository

private const val LUX_ACCENT = 0xFFFBBF24L

class LuxMeterTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(LUX_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val hasSensor = ToolkitSensorRepository(applicationContext).hasLightSensor()
        val snapshots = applicationContext.toolkitPreferences().getTileSnapshots()

        val valueText: String
        val subtitleText: String
        if (!hasSensor) {
            valueText = "No sensor"
            subtitleText = "Light unavailable"
        } else if (snapshots.lastLux != null && snapshots.lastLuxLabel != null) {
            valueText = "${LuxClassifier.formatLux(snapshots.lastLux)} lx"
            subtitleText = snapshots.lastLuxLabel
        } else {
            valueText = "Lux Meter"
            subtitleText = "Tap to measure"
        }

        return sensorLaunchTile(
            context = applicationContext,
            toolId = ToolId.LUX,
            title = "Lux Meter",
            valueText = valueText,
            subtitleText = subtitleText,
            iconResId = R.drawable.ic_tile_lux,
            accentArgb = LUX_ACCENT
        )
    }
}
