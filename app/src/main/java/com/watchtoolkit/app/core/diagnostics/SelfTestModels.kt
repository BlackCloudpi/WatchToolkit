package com.watchtoolkit.app.core.diagnostics

enum class SelfTestStatus(val label: String) {
    PASS("PASS"),
    WARN("WARN"),
    FAIL("FAIL")
}

enum class SelfTestFixAction {
    GRANT_MIC_PERMISSION,
    GRANT_NOTIFICATION_PERMISSION,
    OPEN_ALERT_CHANNEL_SETTINGS,
    OPEN_BATTERY_SETTINGS,
    OPEN_APP_INFO,
    OPEN_DIAGNOSTICS
}

data class SelfTestCheckResult(
    val id: String,
    val title: String,
    val status: SelfTestStatus,
    val detail: String,
    val fixAction: SelfTestFixAction? = null,
    val fixLabel: String? = null
)

data class SelfTestReport(
    val completedEpochMs: Long,
    val results: List<SelfTestCheckResult>
) {
    val passCount: Int get() = results.count { it.status == SelfTestStatus.PASS }
    val warnCount: Int get() = results.count { it.status == SelfTestStatus.WARN }
    val failCount: Int get() = results.count { it.status == SelfTestStatus.FAIL }
}
