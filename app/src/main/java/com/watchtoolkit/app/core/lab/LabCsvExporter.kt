package com.watchtoolkit.app.core.lab

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class CsvExportMetadata(
    val experimentTitle: String,
    val deviceInfo: String,
    val sensorInfo: String,
    val measuredSampleRateHz: Float,
    val exportedAtIso: String,
    val columns: List<CsvColumn>
)

data class SavedCsvResult(
    val file: File,
    val rowCount: Int,
    val adbPullHint: String
)

object LabCsvExporter {
    const val EXPORTS_DIR_NAME = "exports"

    fun defaultDeviceInfo(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})"

    fun currentIsoTimestamp(nowMs: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(nowMs))
    }

    fun formatCsv(
        meta: CsvExportMetadata,
        snapshot: LabSessionRecorder.Snapshot
    ): String {
        val sb = StringBuilder(maxOf(512, snapshot.rowCount * 48))
        sb.append("# Watch Toolkit Physics Lab CSV\n")
        sb.append("# Experiment: ").append(sanitizeComment(meta.experimentTitle)).append('\n')
        sb.append("# Device: ").append(sanitizeComment(meta.deviceInfo)).append('\n')
        sb.append("# Sensor: ").append(sanitizeComment(meta.sensorInfo)).append('\n')
        sb.append("# Measured Sample Rate (Hz): ")
            .append(String.format(Locale.US, "%.2f", meta.measuredSampleRateHz)).append('\n')
        sb.append("# Exported At: ").append(sanitizeComment(meta.exportedAtIso)).append('\n')

        val unitLine = meta.columns.joinToString(", ") { "${it.name} (${it.unit})" }
        sb.append("# Units: timestamp_ns (ns), elapsed_s (s)")
        if (unitLine.isNotEmpty()) sb.append(", ").append(unitLine)
        sb.append('\n')

        sb.append("timestamp_ns,elapsed_s")
        for (col in meta.columns) {
            sb.append(',').append(escapeCsvCell(col.name))
        }
        sb.append('\n')

        val colCount = meta.columns.size.coerceAtMost(snapshot.values.size)
        val t0 = snapshot.startTimestampNs
        for (r in 0 until snapshot.rowCount) {
            val ts = snapshot.timestampsNs[r]
            val elapsedSec = (ts - t0) / 1_000_000_000.0
            sb.append(ts).append(',')
            sb.append(String.format(Locale.US, "%.6f", elapsedSec))
            for (c in 0 until colCount) {
                val v = snapshot.values[c][r]
                sb.append(',')
                if (v.isFinite()) {
                    sb.append(String.format(Locale.US, "%.6f", v))
                }
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun exportsDirectory(context: Context): File {
        val base = context.getExternalFilesDir(EXPORTS_DIR_NAME)
            ?: File(context.filesDir, EXPORTS_DIR_NAME)
        if (!base.exists()) {
            base.mkdirs()
        }
        return base
    }

    fun saveCsvToWatch(
        context: Context,
        experimentId: ExperimentId,
        meta: CsvExportMetadata,
        snapshot: LabSessionRecorder.Snapshot
    ): SavedCsvResult {
        val dir = exportsDirectory(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val slug = experimentId.name.lowercase(Locale.US)
        val file = File(dir, "${slug}_${stamp}.csv")
        val content = formatCsv(meta, snapshot)
        file.writeText(content, Charsets.UTF_8)
        return SavedCsvResult(
            file = file,
            rowCount = snapshot.rowCount,
            adbPullHint = "adb pull \"${file.absolutePath}\" ."
        )
    }

    fun listSavedCsvFiles(context: Context): List<File> {
        val dir = exportsDirectory(context)
        return dir.listFiles { f -> f.isFile && f.extension.equals("csv", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    private fun sanitizeComment(text: String): String =
        text.replace('\r', ' ').replace('\n', ' ')

    private fun escapeCsvCell(text: String): String {
        return if (text.contains(',') || text.contains('"') || text.contains('\n')) {
            "\"${text.replace("\"", "\"\"")}\""
        } else {
            text
        }
    }
}
