package com.watchtoolkit.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import androidx.wear.compose.navigation.rememberSwipeDismissableNavHostState
import androidx.wear.tiles.TileService
import com.watchtoolkit.app.core.ambient.AmbientStateController
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.crash.CrashGuard
import com.watchtoolkit.app.core.data.ToolId
import com.watchtoolkit.app.core.data.ToolkitSettings
import com.watchtoolkit.app.core.lab.ExperimentId
import com.watchtoolkit.app.core.lab.LabCategory
import com.watchtoolkit.app.core.registry.ToolRegistry
import com.watchtoolkit.app.core.sensor.ToolkitSensorRepository
import com.watchtoolkit.app.service.NoiseGuardService
import com.watchtoolkit.app.tiles.NoiseGuardTileService
import com.watchtoolkit.app.tools.bubble.BubbleLevelScreen
import com.watchtoolkit.app.tools.coin.CoinScreen
import com.watchtoolkit.app.tools.compass.CompassScreen
import com.watchtoolkit.app.tools.counter.CounterScreen
import com.watchtoolkit.app.tools.dice.DiceScreen
import com.watchtoolkit.app.tools.hearing.HearingReportScreen
import com.watchtoolkit.app.tools.lux.LuxMeterScreen
import com.watchtoolkit.app.tools.sos.SosScreen
import com.watchtoolkit.app.tools.sound.SoundMeterScreen
import com.watchtoolkit.app.ui.diagnostics.DiagnosticsScreen
import com.watchtoolkit.app.ui.diagnostics.SelfTestScreen
import com.watchtoolkit.app.ui.graph.GraphCalculatorScreen
import com.watchtoolkit.app.ui.home.HomeScreen
import com.watchtoolkit.app.ui.lab.LabCategoryListScreen
import com.watchtoolkit.app.ui.lab.LabExperimentScreen
import com.watchtoolkit.app.ui.lab.SavedCsvsScreen
import com.watchtoolkit.app.ui.onboarding.OnboardingScreen
import com.watchtoolkit.app.ui.settings.BatteryGuideScreen
import com.watchtoolkit.app.ui.settings.HearingHealthSettingsScreen
import com.watchtoolkit.app.ui.settings.SettingsScreen
import com.watchtoolkit.app.ui.theme.WatchToolkitTheme

object ToolkitRoutes {
    const val HOME = ToolRegistry.ROUTE_HOME
    const val ONBOARDING = ToolRegistry.ROUTE_ONBOARDING
    const val SETTINGS = ToolRegistry.ROUTE_SETTINGS
    const val HEARING_SETTINGS = ToolRegistry.ROUTE_HEARING_SETTINGS
    const val BATTERY_GUIDE = ToolRegistry.ROUTE_BATTERY_GUIDE
    const val DIAGNOSTICS = ToolRegistry.ROUTE_DIAGNOSTICS
    const val SELF_TEST = ToolRegistry.ROUTE_SELF_TEST
    const val GRAPHING_CALC = ToolRegistry.ROUTE_GRAPHING_CALC
    const val LAB_SAVED_CSVS = ToolRegistry.ROUTE_LAB_SAVED_CSVS
    const val LAB_CATEGORY_PATTERN = "lab_category/{categoryId}"
    const val LAB_EXPERIMENT_PATTERN = "lab_experiment/{experimentId}"

    fun labCategory(category: LabCategory): String = "lab_category/${category.id}"
    fun labExperiment(experimentId: ExperimentId): String = "lab_experiment/${experimentId.routeId}"
}

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_TOOL_ROUTE = "extra_tool_route"
        const val EXTRA_START_NOISE_GUARD = "extra_start_noise_guard"
        const val EXTRA_HIGHLIGHT_SWITCH = "extra_highlight_switch"
    }

    private lateinit var ambientController: AmbientStateController
    private var pendingNewIntentRoute by mutableStateOf<String?>(null)
    private var startNoiseGuardRequested by mutableStateOf(false)
    private var highlightSwitchRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ambientController = AmbientStateController(this, this)
        val launchRoute = extractValidRoute(intent)
        startNoiseGuardRequested = intent?.getBooleanExtra(EXTRA_START_NOISE_GUARD, false) == true
        highlightSwitchRequested = intent?.getBooleanExtra(EXTRA_HIGHLIGHT_SWITCH, false) == true

        val app = application as WatchToolkitApp
        val crashRecovery = CrashGuard.consumePendingRecovery(applicationContext)
        val fromCrashNotice = intent?.getBooleanExtra(CrashGuard.EXTRA_CRASH_NOTICE, false) == true

        val sensorRepository by lazy(LazyThreadSafetyMode.NONE) {
            ToolkitSensorRepository(applicationContext)
        }

        setContent {
            val ambientState by ambientController.state.collectAsStateWithLifecycle()
            var startupHydrated by remember { mutableStateOf(false) }
            var showCrashBanner by remember {
                mutableStateOf(crashRecovery.showFriendlyBannerOnHome || fromCrashNotice)
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                startupHydrated = true
            }
            val settings by if (startupHydrated) {
                app.preferences.settingsFlow.collectAsStateWithLifecycle(
                    initialValue = ToolkitSettings()
                )
            } else {
                remember { mutableStateOf(ToolkitSettings()) }
            }
            val navController = rememberSwipeDismissableNavController()
            val navHostState = rememberSwipeDismissableNavHostState()

            val startDestination = remember {
                val hasMic = ContextCompat.checkSelfPermission(
                    applicationContext,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                when {
                    crashRecovery.openDiagnosticsDirectly -> ToolkitRoutes.DIAGNOSTICS
                    startNoiseGuardRequested && !hasMic -> ToolkitRoutes.HEARING_SETTINGS
                    launchRoute != null -> launchRoute
                    !app.preferences.isOnboardingCompletedFast() -> ToolkitRoutes.ONBOARDING
                    else -> ToolkitRoutes.HOME
                }
            }

            LaunchedEffect(startNoiseGuardRequested) {
                if (!startNoiseGuardRequested) return@LaunchedEffect
                if (ContextCompat.checkSelfPermission(
                        applicationContext,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    app.preferences.setOnboardingCompleted(true)
                    app.preferences.setSoundMonitoringEnabled(true)
                    app.watchdogStore.setMonitoringEnabled(true)
                    NoiseGuardService.startMonitoring(applicationContext)
                    TileService.getUpdater(applicationContext)
                        .requestUpdate(NoiseGuardTileService::class.java)
                } else if (navController.currentDestination?.route != ToolkitRoutes.HEARING_SETTINGS) {
                    highlightSwitchRequested = true
                    navController.navigate(ToolkitRoutes.HEARING_SETTINGS) {
                        launchSingleTop = true
                    }
                }
                startNoiseGuardRequested = false
            }

            LaunchedEffect(pendingNewIntentRoute) {
                val target = pendingNewIntentRoute ?: return@LaunchedEffect
                if (navController.currentDestination?.route != target) {
                    navController.navigate(target) {
                        launchSingleTop = true
                    }
                }
                pendingNewIntentRoute = null
            }

            CompositionLocalProvider(LocalAmbientState provides ambientState) {
                WatchToolkitTheme(isAmbient = ambientState.isAmbient) {
                    AppScaffold {
                        SwipeDismissableNavHost(
                            navController = navController,
                            startDestination = startDestination,
                            state = navHostState
                        ) {
                            composable(ToolkitRoutes.ONBOARDING) {
                                OnboardingScreen(
                                    onFinished = {
                                        navController.navigate(ToolkitRoutes.HOME) {
                                            popUpTo(ToolkitRoutes.ONBOARDING) { inclusive = true }
                                        }
                                    }
                                )
                            }

                            composable(ToolkitRoutes.HOME) {
                                HomeScreen(
                                    preferences = app.preferences,
                                    sensorRepository = sensorRepository,
                                    showCrashBanner = showCrashBanner,
                                    onDismissCrashBanner = { showCrashBanner = false },
                                    onOpenTool = { tool ->
                                        navController.navigate(tool.route)
                                    },
                                    onOpenGraphingCalc = {
                                        navController.navigate(ToolkitRoutes.GRAPHING_CALC)
                                    },
                                    onOpenLabCategory = { category ->
                                        navController.navigate(ToolkitRoutes.labCategory(category))
                                    },
                                    onOpenSavedCsvs = {
                                        navController.navigate(ToolkitRoutes.LAB_SAVED_CSVS)
                                    },
                                    onOpenSelfTest = {
                                        navController.navigate(ToolkitRoutes.SELF_TEST)
                                    },
                                    onOpenDiagnostics = {
                                        navController.navigate(ToolkitRoutes.DIAGNOSTICS)
                                    },
                                    onOpenHearingSettings = {
                                        highlightSwitchRequested = false
                                        navController.navigate(ToolkitRoutes.HEARING_SETTINGS)
                                    },
                                    onOpenSettings = {
                                        navController.navigate(ToolkitRoutes.SETTINGS)
                                    }
                                )
                            }

                            composable(ToolkitRoutes.GRAPHING_CALC) {
                                GraphCalculatorScreen(
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolkitRoutes.LAB_SAVED_CSVS) {
                                SavedCsvsScreen()
                            }

                            composable(ToolkitRoutes.LAB_CATEGORY_PATTERN) { backStackEntry ->
                                val catId = backStackEntry.arguments?.getString("categoryId")
                                val category = LabCategory.fromId(catId) ?: LabCategory.RAW_SENSORS
                                LabCategoryListScreen(
                                    category = category,
                                    sensorRepository = sensorRepository,
                                    onOpenExperiment = { exp ->
                                        navController.navigate(ToolkitRoutes.labExperiment(exp))
                                    }
                                )
                            }

                            composable(ToolkitRoutes.LAB_EXPERIMENT_PATTERN) { backStackEntry ->
                                val expRoute = backStackEntry.arguments?.getString("experimentId")
                                val exp = ExperimentId.fromRoute(expRoute) ?: ExperimentId.ACCEL_WITH_G
                                LabExperimentScreen(
                                    experimentId = exp,
                                    sensorRepository = sensorRepository
                                )
                            }

                            composable(ToolkitRoutes.SETTINGS) {
                                SettingsScreen(
                                    preferences = app.preferences,
                                    onOpenHearingHealth = {
                                        highlightSwitchRequested = false
                                        navController.navigate(ToolkitRoutes.HEARING_SETTINGS)
                                    },
                                    onOpenSelfTest = {
                                        navController.navigate(ToolkitRoutes.SELF_TEST)
                                    },
                                    onOpenDiagnostics = {
                                        navController.navigate(ToolkitRoutes.DIAGNOSTICS)
                                    },
                                    onOpenBatteryGuide = {
                                        navController.navigate(ToolkitRoutes.BATTERY_GUIDE)
                                    }
                                )
                            }

                            composable(ToolkitRoutes.HEARING_SETTINGS) {
                                HearingHealthSettingsScreen(
                                    autoPromptEnable = intent?.getBooleanExtra(EXTRA_START_NOISE_GUARD, false) == true,
                                    highlightSwitch = highlightSwitchRequested,
                                    onOpenBatteryGuide = {
                                        navController.navigate(ToolkitRoutes.BATTERY_GUIDE)
                                    },
                                    onOpenSelfTest = {
                                        navController.navigate(ToolkitRoutes.SELF_TEST)
                                    },
                                    onOpenDiagnostics = {
                                        navController.navigate(ToolkitRoutes.DIAGNOSTICS)
                                    }
                                )
                            }

                            composable(ToolkitRoutes.BATTERY_GUIDE) {
                                BatteryGuideScreen()
                            }

                            composable(ToolkitRoutes.SELF_TEST) {
                                SelfTestScreen(
                                    onOpenBatteryGuide = {
                                        navController.navigate(ToolkitRoutes.BATTERY_GUIDE)
                                    },
                                    onOpenDiagnostics = {
                                        navController.navigate(ToolkitRoutes.DIAGNOSTICS)
                                    }
                                )
                            }

                            composable(ToolkitRoutes.DIAGNOSTICS) {
                                DiagnosticsScreen(
                                    openedFromCrashLoop = crashRecovery.crashLoopTriggered,
                                    onOpenSelfTest = {
                                        navController.navigate(ToolkitRoutes.SELF_TEST)
                                    },
                                    onOpenBatteryGuide = {
                                        navController.navigate(ToolkitRoutes.BATTERY_GUIDE)
                                    }
                                )
                            }

                            composable(ToolId.COMPASS.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.COMPASS) }
                                CompassScreen(
                                    preferences = app.preferences,
                                    sensorRepository = sensorRepository,
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolId.BUBBLE.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.BUBBLE) }
                                BubbleLevelScreen(
                                    preferences = app.preferences,
                                    sensorRepository = sensorRepository,
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolId.LUX.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.LUX) }
                                LuxMeterScreen(
                                    preferences = app.preferences,
                                    sensorRepository = sensorRepository,
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolId.SOUND.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.SOUND) }
                                SoundMeterScreen(
                                    keepScreenOn = settings.keepScreenOn,
                                    onOpenHearingReport = {
                                        navController.navigate(ToolId.HEARING.route)
                                    }
                                )
                            }

                            composable(ToolId.HEARING.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.HEARING) }
                                HearingReportScreen(
                                    onOpenSoundMeter = {
                                        navController.navigate(ToolId.SOUND.route)
                                    },
                                    onOpenHearingSettings = {
                                        highlightSwitchRequested = false
                                        navController.navigate(ToolkitRoutes.HEARING_SETTINGS)
                                    }
                                )
                            }

                            composable(ToolId.DICE.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.DICE) }
                                DiceScreen(
                                    preferences = app.preferences,
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolId.COIN.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.COIN) }
                                CoinScreen(
                                    preferences = app.preferences,
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolId.COUNTER.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.COUNTER) }
                                CounterScreen(
                                    preferences = app.preferences,
                                    keepScreenOn = settings.keepScreenOn
                                )
                            }

                            composable(ToolId.SOS.route) {
                                LaunchedEffect(Unit) { app.preferences.recordToolLaunch(ToolId.SOS) }
                                SosScreen(
                                    onStop = {
                                        if (!navController.popBackStack()) {
                                            finish()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val route = extractValidRoute(intent)
        if (route != null) {
            pendingNewIntentRoute = route
        }
        if (intent.getBooleanExtra(EXTRA_START_NOISE_GUARD, false)) {
            startNoiseGuardRequested = true
        }
        if (intent.getBooleanExtra(EXTRA_HIGHLIGHT_SWITCH, false)) {
            highlightSwitchRequested = true
        }
    }

    private fun extractValidRoute(intent: Intent?): String? {
        val candidate = intent?.getStringExtra(EXTRA_TOOL_ROUTE) ?: return null
        return if (candidate in ToolRegistry.validLaunchRoutes()) candidate else null
    }
}
