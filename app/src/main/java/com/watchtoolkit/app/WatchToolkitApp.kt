package com.watchtoolkit.app

import android.app.Application
import android.os.StrictMode
import com.watchtoolkit.app.core.audio.SoundCaptureCoordinator
import com.watchtoolkit.app.core.audio.WatchdogLedgerStore
import com.watchtoolkit.app.core.crash.CrashGuard
import com.watchtoolkit.app.core.data.HearingDataStore
import com.watchtoolkit.app.core.data.ToolkitPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class WatchToolkitApp : Application() {
    val appScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    val preferences: ToolkitPreferences by lazy {
        ToolkitPreferences(applicationContext)
    }

    val hearingStore: HearingDataStore by lazy {
        HearingDataStore(applicationContext)
    }

    val captureCoordinator: SoundCaptureCoordinator by lazy {
        SoundCaptureCoordinator()
    }

    val watchdogStore: WatchdogLedgerStore by lazy {
        WatchdogLedgerStore(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
        CrashGuard.install(this, MainActivity::class.java)
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build()
            )
        }
    }
}
