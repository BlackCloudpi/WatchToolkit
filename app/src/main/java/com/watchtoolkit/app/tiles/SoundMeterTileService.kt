package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.ToolId
import kotlin.math.roundToInt

private const val SOUND_ACCENT = 0xFF2DD4BFL

class SoundMeterTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(SOUND_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val prefs = applicationContext.toolkitPreferences()
        val snapshots = prefs.getTileSnapshots()
        val settings = prefs.getHearingSettings()

        val approx = if (settings.hasUserCalibrated) "" else " (Approx)"
        val valueText = snapshots.lastSoundDba?.let { "${it.roundToInt()} dBA" } ?: "Sound Meter"
        val subtitleText = snapshots.lastSoundZone?.let { "$it$approx" } ?: "Tap to measure"

        return sensorLaunchTile(
            context = applicationContext,
            toolId = ToolId.SOUND,
            title = "Sound Meter",
            valueText = valueText,
            subtitleText = subtitleText,
            iconResId = R.drawable.ic_tile_sound,
            accentArgb = SOUND_ACCENT
        )
    }
}
