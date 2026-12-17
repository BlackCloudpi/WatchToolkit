package com.watchtoolkit.app.core.graph

import android.content.Context
import android.graphics.Bitmap
import com.watchtoolkit.app.core.lab.LabCsvExporter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedGraphDocument(
    val id: String,
    val name: String,
    val savedAtMs: Long,
    val angleMode: AngleMode,
    val viewport: GraphViewport,
    val entries: List<GraphEntry>,
    val sliders: Map<Char, Double>
)

data class SavedPngResult(
    val file: File,
    val adbPullHint: String
)

object GraphStorage {
    private const val GRAPHS_DIR = "graphs"
    private const val HISTORY_FILE = "_history.json"
    private const val MAX_HISTORY = 20

    private fun graphsDir(context: Context): File {
        val dir = File(context.filesDir, GRAPHS_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun encodeDocument(doc: SavedGraphDocument): String {
        val root = JSONObject().apply {
            put("id", doc.id)
            put("name", doc.name)
            put("savedAtMs", doc.savedAtMs)
            put("angleMode", doc.angleMode.name)
            put("viewport", JSONObject().apply {
                put("cx", doc.viewport.centerX)
                put("cy", doc.viewport.centerY)
                put("hx", doc.viewport.halfSpanX)
                put("hy", doc.viewport.halfSpanY)
            })
            val entriesArr = JSONArray()
            for (e in doc.entries) {
                val eo = JSONObject().apply {
                    put("id", e.id)
                    put("raw", e.rawText)
                    put("visible", e.visible)
                    put("color", e.colorArgb)
                    put("isPoints", e.isPointsEntry)
                    put("reg", e.regressionMode.name)
                    put("pMin", e.paramMin)
                    put("pMax", e.paramMax)
                    val ptsArr = JSONArray()
                    for (pt in e.points) {
                        ptsArr.put(JSONObject().apply {
                            put("x", pt.x)
                            put("y", pt.y)
                        })
                    }
                    put("points", ptsArr)
                }
                entriesArr.put(eo)
            }
            put("entries", entriesArr)
            val slidersObj = JSONObject()
            for ((k, v) in doc.sliders) {
                slidersObj.put(k.toString(), v)
            }
            put("sliders", slidersObj)
        }
        return root.toString()
    }

    fun decodeDocument(json: String): SavedGraphDocument? = runCatching {
        val root = JSONObject(json)
        val vpObj = root.getJSONObject("viewport")
        val viewport = GraphViewport(
            centerX = vpObj.optDouble("cx", 0.0),
            centerY = vpObj.optDouble("cy", 0.0),
            halfSpanX = vpObj.optDouble("hx", 6.0),
            halfSpanY = vpObj.optDouble("hy", 6.0)
        ).clamped()
        val angleMode = runCatching {
            AngleMode.valueOf(root.optString("angleMode", AngleMode.RADIANS.name))
        }.getOrDefault(AngleMode.RADIANS)

        val entriesArr = root.getJSONArray("entries")
        val entries = ArrayList<GraphEntry>(entriesArr.length())
        for (i in 0 until entriesArr.length()) {
            val eo = entriesArr.getJSONObject(i)
            val ptsArr = eo.optJSONArray("points")
            val pts = ArrayList<DataPoint2D>()
            if (ptsArr != null) {
                for (p in 0 until ptsArr.length()) {
                    val po = ptsArr.getJSONObject(p)
                    pts.add(DataPoint2D(po.getDouble("x"), po.getDouble("y")))
                }
            }
            val reg = runCatching {
                RegressionMode.valueOf(eo.optString("reg", RegressionMode.NONE.name))
            }.getOrDefault(RegressionMode.NONE)
            entries.add(
                GraphEntry(
                    id = eo.optString("id", "e$i"),
                    rawText = eo.optString("raw", ""),
                    visible = eo.optBoolean("visible", true),
                    colorArgb = eo.optInt("color", 0xFF22D3EE.toInt()),
                    isPointsEntry = eo.optBoolean("isPoints", false),
                    points = pts,
                    regressionMode = reg,
                    paramMin = eo.optDouble("pMin", 0.0),
                    paramMax = eo.optDouble("pMax", 2.0 * kotlin.math.PI)
                )
            )
        }

        val slidersObj = root.optJSONObject("sliders")
        val sliders = HashMap<Char, Double>()
        if (slidersObj != null) {
            val keys = slidersObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val ch = k.firstOrNull()?.lowercaseChar() ?: continue
                if (ch in 'a'..'z') {
                    sliders[ch] = slidersObj.getDouble(k)
                }
            }
        }

        SavedGraphDocument(
            id = root.getString("id"),
            name = root.getString("name"),
            savedAtMs = root.optLong("savedAtMs", System.currentTimeMillis()),
            angleMode = angleMode,
            viewport = viewport,
            entries = entries.take(4),
            sliders = sliders
        )
    }.getOrNull()

    fun saveGraph(context: Context, doc: SavedGraphDocument): File {
        val dir = graphsDir(context)
        val safeName = doc.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(dir, "graph_$safeName.json")
        file.writeText(encodeDocument(doc), Charsets.UTF_8)
        return file
    }

    fun listSavedGraphs(context: Context): List<SavedGraphDocument> {
        val dir = graphsDir(context)
        val files = dir.listFiles { f ->
            f.isFile && f.name.startsWith("graph_") && f.extension.equals("json", ignoreCase = true)
        } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.let(::decodeDocument)
        }.sortedByDescending { it.savedAtMs }
    }

    fun deleteSavedGraph(context: Context, docId: String) {
        val dir = graphsDir(context)
        val safeName = docId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        File(dir, "graph_$safeName.json").delete()
    }

    fun addExpressionHistory(context: Context, expr: String) {
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return
        val existing = loadHistory(context).toMutableList()
        existing.removeAll { it == trimmed }
        existing.add(0, trimmed)
        val trimmedList = existing.take(MAX_HISTORY)
        val arr = JSONArray()
        trimmedList.forEach { arr.put(it) }
        File(graphsDir(context), HISTORY_FILE).writeText(arr.toString(), Charsets.UTF_8)
    }

    fun loadHistory(context: Context): List<String> {
        val file = File(graphsDir(context), HISTORY_FILE)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    add(arr.getString(i))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun exportPngSnapshot(context: Context, bitmap: Bitmap): SavedPngResult {
        val dir = LabCsvExporter.exportsDirectory(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "graph_$stamp.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return SavedPngResult(
            file = file,
            adbPullHint = "adb pull \"${file.absolutePath}\" ."
        )
    }
}
