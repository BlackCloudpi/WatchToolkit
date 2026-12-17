package com.watchtoolkit.app.core.registry

import com.watchtoolkit.app.core.data.ToolId

enum class ToolSection {
    QUICK_TOOL,
    GRAPHING,
    PHYSICS_LAB,
    DIAGNOSTICS,
    SETTINGS
}

data class ToolRegistryEntry(
    val id: String,
    val route: String,
    val title: String,
    val shortTitle: String,
    val section: ToolSection,
    val toolId: ToolId? = null,
    val enabled: Boolean = true
)

/**
 * Central single-source catalog of all tools and system routes.
 * Setting [enabled] to false removes a tool from navigation and Home with one line.
 */
object ToolRegistry {
    const val ROUTE_HOME = "home"
    const val ROUTE_ONBOARDING = "onboarding"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_HEARING_SETTINGS = "hearing_settings"
    const val ROUTE_BATTERY_GUIDE = "battery_guide"
    const val ROUTE_DIAGNOSTICS = "diagnostics"
    const val ROUTE_SELF_TEST = "self_test"
    const val ROUTE_GRAPHING_CALC = "graphing_calc"
    const val ROUTE_LAB_SAVED_CSVS = "lab_csvs"

    val defaultEntries: List<ToolRegistryEntry> = listOf(
        ToolRegistryEntry("compass", ToolId.COMPASS.route, ToolId.COMPASS.title, ToolId.COMPASS.shortTitle, ToolSection.QUICK_TOOL, ToolId.COMPASS, enabled = true),
        ToolRegistryEntry("bubble", ToolId.BUBBLE.route, ToolId.BUBBLE.title, ToolId.BUBBLE.shortTitle, ToolSection.QUICK_TOOL, ToolId.BUBBLE, enabled = true),
        ToolRegistryEntry("lux", ToolId.LUX.route, ToolId.LUX.title, ToolId.LUX.shortTitle, ToolSection.QUICK_TOOL, ToolId.LUX, enabled = true),
        ToolRegistryEntry("sound", ToolId.SOUND.route, ToolId.SOUND.title, ToolId.SOUND.shortTitle, ToolSection.QUICK_TOOL, ToolId.SOUND, enabled = true),
        ToolRegistryEntry("hearing", ToolId.HEARING.route, ToolId.HEARING.title, ToolId.HEARING.shortTitle, ToolSection.QUICK_TOOL, ToolId.HEARING, enabled = true),
        ToolRegistryEntry("dice", ToolId.DICE.route, ToolId.DICE.title, ToolId.DICE.shortTitle, ToolSection.QUICK_TOOL, ToolId.DICE, enabled = true),
        ToolRegistryEntry("coin", ToolId.COIN.route, ToolId.COIN.title, ToolId.COIN.shortTitle, ToolSection.QUICK_TOOL, ToolId.COIN, enabled = true),
        ToolRegistryEntry("counter", ToolId.COUNTER.route, ToolId.COUNTER.title, ToolId.COUNTER.shortTitle, ToolSection.QUICK_TOOL, ToolId.COUNTER, enabled = true),
        ToolRegistryEntry("sos", ToolId.SOS.route, ToolId.SOS.title, ToolId.SOS.shortTitle, ToolSection.QUICK_TOOL, ToolId.SOS, enabled = true),
        ToolRegistryEntry("graphing_calc", ROUTE_GRAPHING_CALC, "Graphing Calc", "Graph", ToolSection.GRAPHING, enabled = true),
        ToolRegistryEntry("lab_saved_csvs", ROUTE_LAB_SAVED_CSVS, "Saved CSVs", "CSVs", ToolSection.PHYSICS_LAB, enabled = true),
        ToolRegistryEntry("self_test", ROUTE_SELF_TEST, "Self-Test", "Self-Test", ToolSection.DIAGNOSTICS, enabled = true),
        ToolRegistryEntry("diagnostics", ROUTE_DIAGNOSTICS, "Diagnostics", "Diag", ToolSection.DIAGNOSTICS, enabled = true),
        ToolRegistryEntry("battery_guide", ROUTE_BATTERY_GUIDE, "Battery Guide", "Battery", ToolSection.SETTINGS, enabled = true),
        ToolRegistryEntry("hearing_settings", ROUTE_HEARING_SETTINGS, "Hearing Health", "HearingCfg", ToolSection.SETTINGS, enabled = true),
        ToolRegistryEntry("settings", ROUTE_SETTINGS, "Settings", "Settings", ToolSection.SETTINGS, enabled = true)
    )

    fun enabledQuickTools(entries: List<ToolRegistryEntry> = defaultEntries): List<ToolId> =
        entries.filter { it.enabled && it.section == ToolSection.QUICK_TOOL }
            .mapNotNull { it.toolId }

    fun isEnabled(route: String, entries: List<ToolRegistryEntry> = defaultEntries): Boolean =
        entries.any { it.enabled && it.route == route }

    fun validLaunchRoutes(entries: List<ToolRegistryEntry> = defaultEntries): Set<String> =
        entries.filter { it.enabled }.map { it.route }.toSet() + ROUTE_HOME
}
