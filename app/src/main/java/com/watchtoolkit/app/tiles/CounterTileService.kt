package com.watchtoolkit.app.tiles

import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.material3.ButtonDefaults.filledButtonColors
import androidx.wear.protolayout.material3.ButtonDefaults.filledTonalButtonColors
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.buttonGroup
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textButton
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.modifiers.loadAction
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.math.CounterMath

private const val COUNTER_ACCENT = 0xFF38BDF8L
private const val CLICK_INC = "counter_inc"
private const val CLICK_DEC = "counter_dec"
private const val CLICK_RESET = "counter_reset"

class CounterTileService : Material3TileService(
    allowDynamicTheme = false,
    defaultColorScheme = toolkitTileColorScheme(COUNTER_ACCENT)
) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val prefs = applicationContext.toolkitPreferences()
        val count = when (requestParams.currentState.lastClickableId) {
            CLICK_INC -> prefs.updateCounter(CounterMath::increment)
            CLICK_DEC -> prefs.updateCounter(CounterMath::decrement)
            CLICK_RESET -> {
                prefs.setCounter(CounterMath.reset())
                0
            }
            else -> prefs.getTileSnapshots().counterValue
        }

        val openClickable = launchToolClickable(applicationContext, ToolId.COUNTER)
        val decClickable = clickable(action = loadAction(), id = CLICK_DEC)
        val incClickable = clickable(action = loadAction(), id = CLICK_INC)
        val resetClickable = clickable(action = loadAction(), id = CLICK_RESET)

        val root = primaryLayout(
            titleSlot = {
                text(
                    text = count.toString().layoutString,
                    typography = Typography.NUMERAL_LARGE,
                    color = 0xFFFFFFFFL.argb,
                    maxLines = 1,
                    modifier = LayoutModifier
                        .clickable(openClickable)
                        .contentDescription("Counter $count, tap to open")
                )
            },
            mainSlot = {
                buttonGroup(width = expand(), height = expand()) {
                    buttonGroupItem {
                        textButton(
                            onClick = decClickable,
                            labelContent = {
                                text(
                                    text = "-".layoutString,
                                    typography = Typography.TITLE_LARGE
                                )
                            },
                            modifier = LayoutModifier.contentDescription("Decrement counter"),
                            width = expand(),
                            height = expand(),
                            colors = filledTonalButtonColors()
                        )
                    }
                    buttonGroupItem {
                        textButton(
                            onClick = incClickable,
                            labelContent = {
                                text(
                                    text = "+".layoutString,
                                    typography = Typography.TITLE_LARGE
                                )
                            },
                            modifier = LayoutModifier.contentDescription("Increment counter"),
                            width = expand(),
                            height = expand(),
                            colors = filledButtonColors()
                        )
                    }
                }
            },
            bottomSlot = {
                textEdgeButton(onClick = resetClickable) {
                    text(text = "Reset".layoutString)
                }
            }
        )

        return tile(timeline = Timeline.fromLayoutElement(root))
    }
}
