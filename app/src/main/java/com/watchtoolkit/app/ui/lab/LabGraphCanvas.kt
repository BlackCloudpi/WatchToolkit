package com.watchtoolkit.app.ui.lab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.core.lab.CentripetalMath
import com.watchtoolkit.app.core.lab.LabGraphMode
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class LabGraphRenderData(
    val mode: LabGraphMode,
    val pointCount: Int = 0,
    val series0: FloatArray = FloatArray(0),
    val series1: FloatArray = FloatArray(0),
    val series2: FloatArray = FloatArray(0),
    val scatterX: FloatArray = FloatArray(0),
    val scatterY: FloatArray = FloatArray(0),
    val scatterCount: Int = 0,
    val centripetalFit: CentripetalMath.FitResult? = null,
    val spectrumBinHz: Float = 0f,
    val spectrumMaxFreqHz: Float = 0f,
    val peakFreqHz: Float = 0f,
    val axisLabels: Triple<String, String, String>? = null
)

@Composable
fun LabGraphCanvas(
    data: LabGraphRenderData,
    accent: Color,
    isAmbient: Boolean,
    modifier: Modifier = Modifier
) {
    val path0 = remember { Path() }
    val path1 = remember { Path() }
    val path2 = remember { Path() }

    val colorX = if (isAmbient) Color.White else accent
    val colorY = Color.White
    val colorZ = if (isAmbient) Color(0xFFAAAAAA) else {
        if (accent == ToolkitPalette.LuxAccent) ToolkitPalette.CompassAccent else ToolkitPalette.LuxAccent
    }
    val gridColor = if (isAmbient) Color(0xFF333333) else ToolkitPalette.OutlineSubtle

    val rangeText = remember(data) { computeRangeLabel(data) }

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            val w = size.width
            val h = size.height
            drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1.dp.toPx())
            drawLine(gridColor, Offset(0f, h - 1f), Offset(w, h - 1f), strokeWidth = 1.dp.toPx())

            when (data.mode) {
                LabGraphMode.TIME_SERIES_1D,
                LabGraphMode.WAVEFORM -> {
                    val count = data.pointCount.coerceAtMost(data.series0.size)
                    if (count >= 2) {
                        val (minV, maxV) = computeRange1D(data.series0, count, data.mode == LabGraphMode.WAVEFORM)
                        drawSeriesPath(path0, data.series0, count, minV, maxV, w, h, colorX, 1.8.dp.toPx())
                    }
                }

                LabGraphMode.TIME_SERIES_3D -> {
                    val count = data.pointCount.coerceAtMost(
                        minOf(data.series0.size, data.series1.size, data.series2.size)
                    )
                    if (count >= 2) {
                        var minV = Float.POSITIVE_INFINITY
                        var maxV = Float.NEGATIVE_INFINITY
                        for (i in 0 until count) {
                            val a = data.series0[i]
                            val b = data.series1[i]
                            val c = data.series2[i]
                            if (a.isFinite()) {
                                minV = min(minV, a)
                                maxV = max(maxV, a)
                            }
                            if (b.isFinite()) {
                                minV = min(minV, b)
                                maxV = max(maxV, b)
                            }
                            if (c.isFinite()) {
                                minV = min(minV, c)
                                maxV = max(maxV, c)
                            }
                        }
                        if (!minV.isFinite() || !maxV.isFinite()) return@Canvas
                        if (maxV - minV < 1e-4f) {
                            minV -= 1f
                            maxV += 1f
                        }
                        drawSeriesPath(path0, data.series0, count, minV, maxV, w, h, colorX, 1.6.dp.toPx())
                        drawSeriesPath(path1, data.series1, count, minV, maxV, w, h, colorY, 1.4.dp.toPx())
                        drawSeriesPath(path2, data.series2, count, minV, maxV, w, h, colorZ, 1.4.dp.toPx())
                    }
                }

                LabGraphMode.SPECTRUM -> {
                    val count = data.pointCount.coerceAtMost(data.series0.size)
                    if (count >= 2) {
                        var maxMag = 1e-6f
                        for (i in 1 until count) {
                            val v = data.series0[i]
                            if (v.isFinite() && v > maxMag) maxMag = v
                        }
                        path0.reset()
                        for (i in 1 until count) {
                            val x = ((i - 1).toFloat() / (count - 2).coerceAtLeast(1)) * w
                            val norm = (data.series0[i] / maxMag).coerceIn(0f, 1f)
                            val y = h - norm * (h - 2.dp.toPx())
                            if (i == 1) path0.moveTo(x, y) else path0.lineTo(x, y)
                        }
                        drawPath(
                            path = path0,
                            color = colorX,
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        )
                        if (data.peakFreqHz > 0f && data.spectrumMaxFreqHz > 0f) {
                            val px = (data.peakFreqHz / data.spectrumMaxFreqHz).coerceIn(0f, 1f) * w
                            drawLine(
                                color = Color.White,
                                start = Offset(px, 0f),
                                end = Offset(px, h),
                                strokeWidth = 1.2.dp.toPx()
                            )
                        }
                    }
                }

                LabGraphMode.XY_SCATTER_FIT -> {
                    val n = data.scatterCount.coerceAtMost(minOf(data.scatterX.size, data.scatterY.size))
                    if (n >= 1) {
                        var maxX = 1f
                        var maxY = 1f
                        for (i in 0 until n) {
                            if (data.scatterX[i].isFinite()) maxX = max(maxX, data.scatterX[i])
                            if (data.scatterY[i].isFinite()) maxY = max(maxY, data.scatterY[i])
                        }
                        val dotR = 2.2.dp.toPx()
                        for (i in 0 until n) {
                            val px = (data.scatterX[i] / maxX).coerceIn(0f, 1f) * w
                            val py = h - (data.scatterY[i] / maxY).coerceIn(0f, 1f) * h
                            drawCircle(color = colorX, radius = dotR, center = Offset(px, py))
                        }
                        val fit = data.centripetalFit
                        if (fit != null && fit.radiusMeters.isFinite()) {
                            val y0 = fit.interceptMps2
                            val y1 = fit.radiusMeters * maxX + fit.interceptMps2
                            val py0 = h - (y0 / maxY).coerceIn(0f, 1f) * h
                            val py1 = h - (y1 / maxY).coerceIn(0f, 1f) * h
                            drawLine(
                                color = Color.White,
                                start = Offset(0f, py0),
                                end = Offset(w, py1),
                                strokeWidth = 1.6.dp.toPx()
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (data.mode == LabGraphMode.TIME_SERIES_3D && data.axisLabels != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = data.axisLabels.first,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorX
                    )
                    Text(
                        text = data.axisLabels.second,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorY
                    )
                    Text(
                        text = data.axisLabels.third,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorZ
                    )
                }
            } else {
                Text(
                    text = "",
                    style = MaterialTheme.typography.labelSmall,
                    color = ToolkitPalette.TextSecondary
                )
            }
            Text(
                text = rangeText,
                style = MaterialTheme.typography.bodyExtraSmall.tabular(),
                color = ToolkitPalette.TextSecondary
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSeriesPath(
    path: Path,
    values: FloatArray,
    count: Int,
    minV: Float,
    maxV: Float,
    w: Float,
    h: Float,
    color: Color,
    strokeWidthPx: Float
) {
    val span = max(maxV - minV, 1e-5f)
    path.reset()
    val stepX = w / (count - 1).coerceAtLeast(1)
    for (i in 0 until count) {
        val v = values[i]
        val norm = if (v.isFinite()) ((v - minV) / span).coerceIn(0f, 1f) else 0.5f
        val x = i * stepX
        val y = h - norm * (h - 2f) - 1f
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
    )
}

private fun computeRange1D(values: FloatArray, count: Int, symmetric: Boolean): Pair<Float, Float> {
    if (symmetric) {
        var peak = 0.05f
        for (i in 0 until count) {
            val a = kotlin.math.abs(values[i])
            if (a.isFinite() && a > peak) peak = a
        }
        return -peak to peak
    }
    var minV = Float.POSITIVE_INFINITY
    var maxV = Float.NEGATIVE_INFINITY
    for (i in 0 until count) {
        val v = values[i]
        if (v.isFinite()) {
            minV = min(minV, v)
            maxV = max(maxV, v)
        }
    }
    if (!minV.isFinite() || !maxV.isFinite()) return 0f to 1f
    if (maxV - minV < 1e-4f) {
        return (minV - 0.5f) to (maxV + 0.5f)
    }
    return minV to maxV
}

private fun computeRangeLabel(data: LabGraphRenderData): String = when (data.mode) {
    LabGraphMode.SPECTRUM -> {
        if (data.spectrumMaxFreqHz > 0f) {
            String.format(Locale.US, "0..%.0f Hz", data.spectrumMaxFreqHz)
        } else {
            "--"
        }
    }
    LabGraphMode.XY_SCATTER_FIT -> {
        if (data.scatterCount > 0) "${data.scatterCount} pts" else "No pts"
    }
    LabGraphMode.WAVEFORM -> "Waveform"
    LabGraphMode.TIME_SERIES_1D, LabGraphMode.TIME_SERIES_3D -> {
        if (data.pointCount < 2) {
            "--"
        } else {
            val (mn, mx) = computeRange1D(data.series0, data.pointCount.coerceAtMost(data.series0.size), false)
            String.format(Locale.US, "%.2f..%.2f", mn, mx)
        }
    }
}
