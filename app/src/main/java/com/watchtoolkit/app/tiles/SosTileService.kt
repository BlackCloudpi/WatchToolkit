package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.ToolId

private const val SOS_ACCENT = 0xFFF87171L

class SosTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(SOS_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        return sensorLaunchTile(
            context = applicationContext,
            toolId = ToolId.SOS,
            title = "SOS",
            valueText = "... --- ...",
            subtitleText = "Tap for flash beacon",
            iconResId = R.drawable.ic_tile_sos,
            accentArgb = SOS_ACCENT
        )
    }
}
