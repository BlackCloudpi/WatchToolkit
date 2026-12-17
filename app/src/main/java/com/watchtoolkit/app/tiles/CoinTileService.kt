package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.material3.CardDefaults.filledTonalCardColors
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.iconDataCard
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.loadAction
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import com.watchtoolkit.app.R
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.math.FairRandom

private const val COIN_ACCENT = 0xFFFB923CL
private const val CLICK_FLIP_COIN = "flip_coin"

class CoinTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(COIN_ACCENT)
) {
    private val rng = FairRandom()

    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val prefs = applicationContext.toolkitPreferences()
        val coinSide = if (requestParams.currentState.lastClickableId == CLICK_FLIP_COIN) {
            rng.flipCoin().also { prefs.setCoinSide(it) }
        } else {
            prefs.getTileSnapshots().coinSide
        }

        val openClickable = launchToolClickable(applicationContext, ToolId.COIN)
        val flipClickable = clickable(action = loadAction(), id = CLICK_FLIP_COIN)

        val root = primaryLayout(
            titleSlot = {
                text(
                    text = "Coin Flip".layoutString,
                    typography = Typography.TITLE_SMALL,
                    color = COIN_ACCENT.argb,
                    maxLines = 1
                )
            },
            mainSlot = {
                iconDataCard(
                    onClick = openClickable,
                    title = {
                        text(
                            text = (coinSide?.label ?: "--").layoutString,
                            typography = Typography.TITLE_LARGE,
                            maxLines = 1
                        )
                    },
                    content = {
                        text(
                            text = (if (coinSide != null) "Tap to open" else "Tap Flip below").layoutString,
                            typography = Typography.BODY_SMALL,
                            maxLines = 1
                        )
                    },
                    secondaryIcon = {
                        icon(
                            resource = imageResource(androidImageResource(R.drawable.ic_tile_coin)),
                            tintColor = COIN_ACCENT.argb
                        )
                    },
                    width = expand(),
                    height = expand(),
                    colors = filledTonalCardColors()
                )
            },
            bottomSlot = {
                textEdgeButton(onClick = flipClickable) {
                    text(text = "Flip".layoutString)
                }
            }
        )

        return tile(timeline = Timeline.fromLayoutElement(root))
    }
}
