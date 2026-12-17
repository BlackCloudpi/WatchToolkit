package com.watchtoolkit.app.tiles

import android.content.ComponentName
import android.content.Context
import androidx.annotation.DrawableRes
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.material3.CardDefaults.filledTonalCardColors
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.iconDataCard
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile
import androidx.wear.protolayout.TimelineBuilders.Timeline
import com.watchtoolkit.app.MainActivity
import com.watchtoolkit.app.WatchToolkitApp
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.data.ToolkitPreferences

fun Context.toolkitPreferences(): ToolkitPreferences =
    (applicationContext as WatchToolkitApp).preferences

fun toolkitTileColorScheme(accentArgb: Long): ColorScheme = ColorScheme(
    primary = accentArgb.argb,
    onPrimary = 0xFF000000L.argb,
    surfaceContainerLow = 0xFF0D0F12L.argb,
    surfaceContainer = 0xFF16191EL.argb,
    surfaceContainerHigh = 0xFF20252DL.argb,
    onSurface = 0xFFFFFFFFL.argb,
    onSurfaceVariant = 0xFFC4C9D4L.argb,
    background = 0xFF000000L.argb,
    onBackground = 0xFFFFFFFFL.argb,
    outline = 0xFF565E6BL.argb
)

fun launchToolClickable(context: Context, toolId: ToolId): Clickable {
    val action = ActionBuilders.launchAction(
        ComponentName(context, MainActivity::class.java),
        mapOf(MainActivity.EXTRA_TOOL_ROUTE to ActionBuilders.stringExtra(toolId.route))
    )
    return clickable(action = action, id = "open_${toolId.route}")
}

fun MaterialScope.sensorLaunchTile(
    context: Context,
    toolId: ToolId,
    title: String,
    valueText: String,
    subtitleText: String,
    @DrawableRes iconResId: Int,
    accentArgb: Long
): Tile {
    val openClickable = launchToolClickable(context, toolId)
    val root = primaryLayout(
        titleSlot = {
            text(
                text = title.layoutString,
                typography = Typography.TITLE_SMALL,
                color = accentArgb.argb,
                maxLines = 1
            )
        },
        mainSlot = {
            iconDataCard(
                onClick = openClickable,
                title = {
                    text(
                        text = valueText.layoutString,
                        typography = Typography.TITLE_LARGE,
                        maxLines = 1
                    )
                },
                content = {
                    text(
                        text = subtitleText.layoutString,
                        typography = Typography.BODY_SMALL,
                        maxLines = 1
                    )
                },
                secondaryIcon = {
                    icon(
                        resource = imageResource(androidImageResource(iconResId)),
                        tintColor = accentArgb.argb
                    )
                },
                width = expand(),
                height = expand(),
                colors = filledTonalCardColors()
            )
        },
        bottomSlot = {
            textEdgeButton(onClick = openClickable) {
                text(text = "Open".layoutString)
            }
        }
    )

    // No periodic freshness interval: tiles stay quiet until opened or updated explicitly.
    return tile(timeline = Timeline.fromLayoutElement(root))
}
