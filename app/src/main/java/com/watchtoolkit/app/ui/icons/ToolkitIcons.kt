package com.watchtoolkit.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom lightweight 24dp vector instrument glyphs (avoids bundling material-icons-extended).
 */
object ToolkitIcons {
    private val stroke = SolidColor(Color.White)

    val Compass: ImageVector by lazy {
        ImageVector.Builder("Compass", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 2f)
                arcTo(10f, 10f, 0f, true, true, 11.99f, 2f)
                moveTo(15.5f, 8.5f)
                lineTo(13.5f, 13.5f)
                lineTo(8.5f, 15.5f)
                lineTo(10.5f, 10.5f)
                close()
            }
        }.build()
    }

    val BubbleLevel: ImageVector by lazy {
        ImageVector.Builder("BubbleLevel", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
                moveTo(12f, 8.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 11.99f, 8.5f)
                moveTo(3f, 12f)
                horizontalLineTo(7f)
                moveTo(17f, 12f)
                horizontalLineTo(21f)
            }
        }.build()
    }

    val LuxMeter: ImageVector by lazy {
        ImageVector.Builder("LuxMeter", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 7.5f)
                arcTo(4.5f, 4.5f, 0f, true, true, 11.99f, 7.5f)
                moveTo(12f, 2f)
                verticalLineTo(4.2f)
                moveTo(12f, 19.8f)
                verticalLineTo(22f)
                moveTo(4.9f, 4.9f)
                lineTo(6.5f, 6.5f)
                moveTo(17.5f, 17.5f)
                lineTo(19.1f, 19.1f)
                moveTo(2f, 12f)
                horizontalLineTo(4.2f)
                moveTo(19.8f, 12f)
                horizontalLineTo(22f)
                moveTo(4.9f, 19.1f)
                lineTo(6.5f, 17.5f)
                moveTo(17.5f, 6.5f)
                lineTo(19.1f, 4.9f)
            }
        }.build()
    }

    val SoundMeter: ImageVector by lazy {
        ImageVector.Builder("SoundMeter", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 10f)
                verticalLineTo(14f)
                moveTo(8f, 6f)
                verticalLineTo(18f)
                moveTo(12f, 3f)
                verticalLineTo(21f)
                moveTo(16f, 7f)
                verticalLineTo(17f)
                moveTo(20f, 10f)
                verticalLineTo(14f)
            }
        }.build()
    }

    val HearingReport: ImageVector by lazy {
        ImageVector.Builder("HearingReport", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
                moveTo(7.5f, 14.5f)
                verticalLineTo(12f)
                moveTo(12f, 14.5f)
                verticalLineTo(9f)
                moveTo(16.5f, 14.5f)
                verticalLineTo(11f)
            }
        }.build()
    }

    val Dice: ImageVector by lazy {
        ImageVector.Builder("Dice", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 4f)
                horizontalLineTo(18f)
                quadTo(20f, 4f, 20f, 6f)
                verticalLineTo(18f)
                quadTo(20f, 20f, 18f, 20f)
                horizontalLineTo(6f)
                quadTo(4f, 20f, 4f, 18f)
                verticalLineTo(6f)
                quadTo(4f, 4f, 6f, 4f)
                close()
                moveTo(8.5f, 8.5f)
                horizontalLineTo(8.6f)
                moveTo(15.5f, 8.5f)
                horizontalLineTo(15.6f)
                moveTo(12f, 12f)
                horizontalLineTo(12.1f)
                moveTo(8.5f, 15.5f)
                horizontalLineTo(8.6f)
                moveTo(15.5f, 15.5f)
                horizontalLineTo(15.6f)
            }
        }.build()
    }

    val Coin: ImageVector by lazy {
        ImageVector.Builder("Coin", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 2.5f)
                arcTo(9.5f, 9.5f, 0f, true, true, 11.99f, 2.5f)
                moveTo(12f, 6.5f)
                arcTo(5.5f, 5.5f, 0f, true, true, 11.99f, 6.5f)
                moveTo(12f, 9f)
                verticalLineTo(15f)
            }
        }.build()
    }

    val Counter: ImageVector by lazy {
        ImageVector.Builder("Counter", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 6f)
                horizontalLineTo(19f)
                quadTo(21f, 6f, 21f, 8f)
                verticalLineTo(16f)
                quadTo(21f, 18f, 19f, 18f)
                horizontalLineTo(5f)
                quadTo(3f, 18f, 3f, 16f)
                verticalLineTo(8f)
                quadTo(3f, 6f, 5f, 6f)
                close()
                moveTo(8.5f, 9.5f)
                verticalLineTo(14.5f)
                moveTo(6f, 12f)
                horizontalLineTo(11f)
                moveTo(14f, 12f)
                horizontalLineTo(18f)
            }
        }.build()
    }

    val Sos: ImageVector by lazy {
        ImageVector.Builder("Sos", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                lineTo(21f, 19f)
                horizontalLineTo(3f)
                close()
                moveTo(12f, 9f)
                verticalLineTo(13.5f)
                moveTo(12f, 16.5f)
                horizontalLineTo(12.1f)
            }
        }.build()
    }

    val LockScreen: ImageVector by lazy {
        ImageVector.Builder("LockScreen", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 11f)
                horizontalLineTo(17f)
                quadTo(19f, 11f, 19f, 13f)
                verticalLineTo(19f)
                quadTo(19f, 21f, 17f, 21f)
                horizontalLineTo(7f)
                quadTo(5f, 21f, 5f, 19f)
                verticalLineTo(13f)
                quadTo(5f, 11f, 7f, 11f)
                close()
                moveTo(8.5f, 11f)
                verticalLineTo(7.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 15.5f, 7.5f)
                verticalLineTo(11f)
            }
        }.build()
    }

    val Screenshot: ImageVector by lazy {
        ImageVector.Builder("Screenshot", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 8f)
                verticalLineTo(5f)
                horizontalLineTo(7f)
                moveTo(17f, 5f)
                horizontalLineTo(20f)
                verticalLineTo(8f)
                moveTo(4f, 16f)
                verticalLineTo(19f)
                horizontalLineTo(7f)
                moveTo(17f, 19f)
                horizontalLineTo(20f)
                verticalLineTo(16f)
                moveTo(12f, 9f)
                arcTo(3f, 3f, 0f, true, true, 11.99f, 9f)
            }
        }.build()
    }

    val Settings: ImageVector by lazy {
        ImageVector.Builder("Settings", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 9f)
                arcTo(3f, 3f, 0f, true, true, 11.99f, 9f)
                moveTo(12f, 3f)
                verticalLineTo(5f)
                moveTo(12f, 19f)
                verticalLineTo(21f)
                moveTo(3f, 12f)
                horizontalLineTo(5f)
                moveTo(19f, 12f)
                horizontalLineTo(21f)
                moveTo(5.6f, 5.6f)
                lineTo(7f, 7f)
                moveTo(17f, 17f)
                lineTo(18.4f, 18.4f)
                moveTo(5.6f, 18.4f)
                lineTo(7f, 17f)
                moveTo(17f, 7f)
                lineTo(18.4f, 5.6f)
            }
        }.build()
    }

    val RawSensors: ImageVector by lazy {
        ImageVector.Builder("RawSensors", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3f, 12f)
                horizontalLineTo(6.5f)
                lineTo(9.5f, 5f)
                lineTo(14.5f, 19f)
                lineTo(17.5f, 12f)
                horizontalLineTo(21f)
            }
        }.build()
    }

    val Mechanics: ImageVector by lazy {
        ImageVector.Builder("Mechanics", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 4f)
                horizontalLineTo(18f)
                moveTo(12f, 4f)
                lineTo(16f, 15.5f)
                moveTo(16f, 15.5f)
                arcTo(2.5f, 2.5f, 0f, true, true, 15.99f, 15.5f)
            }
        }.build()
    }

    val Timers: ImageVector by lazy {
        ImageVector.Builder("Timers", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 3f)
                horizontalLineTo(15f)
                moveTo(12f, 6f)
                arcTo(7.5f, 7.5f, 0f, true, true, 11.99f, 6f)
                moveTo(12f, 13.5f)
                lineTo(15.5f, 10f)
            }
        }.build()
    }

    val Everyday: ImageVector by lazy {
        ImageVector.Builder("Everyday", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 4f)
                verticalLineTo(20f)
                moveTo(8.5f, 7.5f)
                lineTo(12f, 4f)
                lineTo(15.5f, 7.5f)
                moveTo(8.5f, 16.5f)
                lineTo(12f, 20f)
                lineTo(15.5f, 16.5f)
            }
        }.build()
    }

    val LabTools: ImageVector by lazy {
        ImageVector.Builder("LabTools", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 18f)
                horizontalLineTo(20f)
                moveTo(6f, 18f)
                lineTo(18f, 6f)
                moveTo(8f, 18f)
                arcTo(6f, 6f, 0f, false, false, 12.2f, 11.8f)
            }
        }.build()
    }

    val CsvExport: ImageVector by lazy {
        ImageVector.Builder("CsvExport", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 3f)
                horizontalLineTo(14f)
                lineTo(18f, 7f)
                verticalLineTo(20f)
                horizontalLineTo(6f)
                close()
                moveTo(9f, 13f)
                horizontalLineTo(15f)
                moveTo(9f, 16.5f)
                horizontalLineTo(15f)
            }
        }.build()
    }

    val GraphingCalc: ImageVector by lazy {
        ImageVector.Builder("GraphingCalc", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 4f)
                verticalLineTo(20f)
                horizontalLineTo(20f)
                moveTo(6f, 16f)
                quadTo(10f, 5f, 13f, 12f)
                quadTo(16f, 19f, 19.5f, 7f)
            }
        }.build()
    }
}
