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

private const val DICE_ACCENT = 0xFFA78BFAL
private const val CLICK_ROLL_DICE = "roll_dice"

class DiceTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(DICE_ACCENT)
) {
    private val rng = FairRandom()

    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val prefs = applicationContext.toolkitPreferences()
        val diceValue = if (requestParams.currentState.lastClickableId == CLICK_ROLL_DICE) {
            rng.rollD6().also { prefs.setDiceValue(it) }
        } else {
            prefs.getTileSnapshots().diceValue
        }

        val openClickable = launchToolClickable(applicationContext, ToolId.DICE)
        val rollClickable = clickable(action = loadAction(), id = CLICK_ROLL_DICE)

        val root = primaryLayout(
            titleSlot = {
                text(
                    text = "Dice Roll".layoutString,
                    typography = Typography.TITLE_SMALL,
                    color = DICE_ACCENT.argb,
                    maxLines = 1
                )
            },
            mainSlot = {
                iconDataCard(
                    onClick = openClickable,
                    title = {
                        text(
                            text = (diceValue?.toString() ?: "--").layoutString,
                            typography = Typography.NUMERAL_LARGE,
                            maxLines = 1
                        )
                    },
                    content = {
                        text(
                            text = (if (diceValue != null) "Tap to open" else "Tap Roll below").layoutString,
                            typography = Typography.BODY_SMALL,
                            maxLines = 1
                        )
                    },
                    secondaryIcon = {
                        icon(
                            resource = imageResource(androidImageResource(R.drawable.ic_tile_dice)),
                            tintColor = DICE_ACCENT.argb
                        )
                    },
                    width = expand(),
                    height = expand(),
                    colors = filledTonalCardColors()
                )
            },
            bottomSlot = {
                textEdgeButton(onClick = rollClickable) {
                    text(text = "Roll".layoutString)
                }
            }
        )

        return tile(timeline = Timeline.fromLayoutElement(root))
    }
}
