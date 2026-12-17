package com.watchtoolkit.app.core.crash

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Process
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

enum class CrashRecoveryAction {
    RESTART_TO_HOME,
    SHOW_DIAGNOSTICS_NO_RESTART
}

data class CrashLogEntry(
    val timestampEpochMs: Long,
    val threadName: String,
    val exceptionType: String,
    val message: String,
    val stackTrace: String
)

data class CrashRecoveryState(
    val showFriendlyBannerOnHome: Boolean = false,
    val openDiagnosticsDirectly: Boolean = false,
    val crashLoopTriggered: Boolean = false
)

/**
 * Pure crash-loop guard: if a crash recurs within 10 seconds of a prior crash-guard restart,
 * suppress auto-restart and direct the next open to Diagnostics.
 */
object CrashLoopPolicy {
    const val CRASH_LOOP_WINDOW_MS = 10_000L

    fun decide(nowEpochMs: Long, lastRestartEpochMs: Long): CrashRecoveryAction {
        if (lastRestartEpochMs > 0L && nowEpochMs >= lastRestartEpochMs) {
            if ((nowEpochMs - lastRestartEpochMs) <= CRASH_LOOP_WINDOW_MS) {
                return CrashRecoveryAction.SHOW_DIAGNOSTICS_NO_RESTART
            }
        }
        return CrashRecoveryAction.RESTART_TO_HOME
    }
}

/**
 * Global uncaught exception guard storing crash reports locally and preventing restart loops.
 */
object CrashGuard {
    const val EXTRA_CRASH_NOTICE = "extra_crash_notice"
    private const val DIR_NAME = "crash_guard"
    private const val FILE_NAME = "state.json"

    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)
    private val fileLock = Any()

    @SuppressLint("WearRecents")
    fun install(app: Application, mainActivityClass: Class<*>) {
        if (!installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (!handling.compareAndSet(false, true)) {
                previous?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            var action = CrashRecoveryAction.RESTART_TO_HOME
            try {
                action = recordCrashAndDecide(app, thread.name, throwable)
                if (action == CrashRecoveryAction.RESTART_TO_HOME) {
                    val restartIntent = Intent(app, mainActivityClass).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION
                        )
                        putExtra(EXTRA_CRASH_NOTICE, true)
                    }
                    app.startActivity(restartIntent)
                }
            } catch (_: Throwable) {
                // Never throw inside the uncaught exception handler.
            }

            if (action == CrashRecoveryAction.RESTART_TO_HOME) {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } else {
                // Condition 4: second crash within 10s must not restart again; let system finish cleanly.
                if (previous != null) {
                    previous.uncaughtException(thread, throwable)
                } else {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
        }
    }

    internal fun recordCrashAndDecide(
        context: Context,
        threadName: String,
        throwable: Throwable,
        nowEpochMs: Long = System.currentTimeMillis()
    ): CrashRecoveryAction {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val trimmedTrace = sw.toString().lineSequence().take(36).joinToString("\n").take(3500)
        val entry = CrashLogEntry(
            timestampEpochMs = nowEpochMs,
            threadName = threadName.ifBlank { "unknown" }.take(64),
            exceptionType = throwable::class.java.simpleName.ifBlank { "Throwable" },
            message = (throwable.message ?: "Unexpected failure").take(240),
            stackTrace = trimmedTrace
        )

        synchronized(fileLock) {
            val prev = readStateUnlocked(context)
            val lastRestart = prev.optLong("last_restart_ms", 0L)
            val decision = CrashLoopPolicy.decide(nowEpochMs, lastRestart)

            val root = JSONObject().apply {
                put("crash_ts_ms", entry.timestampEpochMs)
                put("thread", entry.threadName)
                put("type", entry.exceptionType)
                put("msg", entry.message)
                put("trace", entry.stackTrace)
                put(
                    "last_restart_ms",
                    if (decision == CrashRecoveryAction.RESTART_TO_HOME) nowEpochMs else 0L
                )
                put(
                    "recovery_mode",
                    if (decision == CrashRecoveryAction.SHOW_DIAGNOSTICS_NO_RESTART) {
                        "DIAGNOSTICS"
                    } else {
                        "HOME_BANNER"
                    }
                )
            }
            writeStateUnlocked(context, root)
            return decision
        }
    }

    fun consumePendingRecovery(context: Context): CrashRecoveryState {
        synchronized(fileLock) {
            val root = readStateUnlocked(context)
            val mode = root.optString("recovery_mode", "")
            if (mode.isBlank()) return CrashRecoveryState()

            root.put("recovery_mode", "")
            writeStateUnlocked(context, root)

            return when (mode) {
                "DIAGNOSTICS" -> CrashRecoveryState(
                    showFriendlyBannerOnHome = false,
                    openDiagnosticsDirectly = true,
                    crashLoopTriggered = true
                )
                "HOME_BANNER" -> CrashRecoveryState(
                    showFriendlyBannerOnHome = true,
                    openDiagnosticsDirectly = false,
                    crashLoopTriggered = false
                )
                else -> CrashRecoveryState()
            }
        }
    }

    fun readLastCrash(context: Context): CrashLogEntry? {
        synchronized(fileLock) {
            val root = readStateUnlocked(context)
            val ts = root.optLong("crash_ts_ms", 0L)
            if (ts <= 0L) return null
            return CrashLogEntry(
                timestampEpochMs = ts,
                threadName = root.optString("thread", "unknown"),
                exceptionType = root.optString("type", "Error"),
                message = root.optString("msg", ""),
                stackTrace = root.optString("trace", "")
            )
        }
    }

    fun clearCrashLog(context: Context) {
        synchronized(fileLock) {
            val file = stateFile(context)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun stateFile(context: Context): File {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, FILE_NAME)
    }

    private fun readStateUnlocked(context: Context): JSONObject {
        val file = stateFile(context)
        if (!file.exists()) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    }

    private fun writeStateUnlocked(context: Context, root: JSONObject) {
        val file = stateFile(context)
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString())
            tmp.delete()
        }
    }
}
