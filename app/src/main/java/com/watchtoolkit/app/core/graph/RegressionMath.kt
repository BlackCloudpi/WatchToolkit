package com.watchtoolkit.app.core.graph

import kotlin.math.abs

data class DataPoint2D(
    val x: Double,
    val y: Double
)

enum class RegressionMode(val label: String) {
    NONE("Points only"),
    LINEAR("Linear"),
    QUADRATIC("Quadratic")
}

data class LinearRegressionResult(
    val slope: Double,
    val intercept: Double,
    val rSquared: Double
) {
    fun eval(x: Double): Double = slope * x + intercept
}

data class QuadraticRegressionResult(
    val a: Double,
    val b: Double,
    val c: Double,
    val rSquared: Double
) {
    fun eval(x: Double): Double = (a * x + b) * x + c
}

object RegressionMath {
    fun fitLinear(points: List<DataPoint2D>): LinearRegressionResult? {
        val valid = points.filter { it.x.isFinite() && it.y.isFinite() }
        val n = valid.size
        if (n < 2) return null

        var sumX = 0.0
        var sumY = 0.0
        for (p in valid) {
            sumX += p.x
            sumY += p.y
        }
        val meanX = sumX / n
        val meanY = sumY / n

        var sxx = 0.0
        var sxy = 0.0
        var syy = 0.0
        for (p in valid) {
            val dx = p.x - meanX
            val dy = p.y - meanY
            sxx += dx * dx
            sxy += dx * dy
            syy += dy * dy
        }
        if (sxx < 1e-12) return null

        val slope = sxy / sxx
        val intercept = meanY - slope * meanX
        val r2 = if (syy > 1e-15) ((sxy * sxy) / (sxx * syy)).coerceIn(0.0, 1.0) else 1.0
        return LinearRegressionResult(slope, intercept, r2)
    }

    fun fitQuadratic(points: List<DataPoint2D>): QuadraticRegressionResult? {
        val valid = points.filter { it.x.isFinite() && it.y.isFinite() }
        val n = valid.size
        if (n < 3) return null

        var sx = 0.0
        var sx2 = 0.0
        var sx3 = 0.0
        var sx4 = 0.0
        var sy = 0.0
        var sxy = 0.0
        var sx2y = 0.0

        for (p in valid) {
            val x = p.x
            val x2 = x * x
            val y = p.y
            sx += x
            sx2 += x2
            sx3 += x2 * x
            sx4 += x2 * x2
            sy += y
            sxy += x * y
            sx2y += x2 * y
        }

        // Solve normal equations for [c, b, a] in y = a*x^2 + b*x + c
        val mat = arrayOf(
            doubleArrayOf(n.toDouble(), sx, sx2, sy),
            doubleArrayOf(sx, sx2, sx3, sxy),
            doubleArrayOf(sx2, sx3, sx4, sx2y)
        )

        for (col in 0 until 3) {
            var pivot = col
            var bestAbs = abs(mat[col][col])
            for (r in (col + 1) until 3) {
                val cand = abs(mat[r][col])
                if (cand > bestAbs) {
                    bestAbs = cand
                    pivot = r
                }
            }
            if (bestAbs < 1e-12) return null
            if (pivot != col) {
                val tmp = mat[col]
                mat[col] = mat[pivot]
                mat[pivot] = tmp
            }

            val div = mat[col][col]
            for (c in col until 4) {
                mat[col][c] /= div
            }
            for (r in 0 until 3) {
                if (r == col) continue
                val factor = mat[r][col]
                for (c in col until 4) {
                    mat[r][c] -= factor * mat[col][c]
                }
            }
        }

        val c = mat[0][3]
        val b = mat[1][3]
        val a = mat[2][3]
        if (!a.isFinite() || !b.isFinite() || !c.isFinite()) return null

        val meanY = sy / n
        var ssTot = 0.0
        var ssRes = 0.0
        for (p in valid) {
            val pred = (a * p.x + b) * p.x + c
            val res = p.y - pred
            val tot = p.y - meanY
            ssRes += res * res
            ssTot += tot * tot
        }
        val r2 = if (ssTot > 1e-15) (1.0 - ssRes / ssTot).coerceIn(0.0, 1.0) else 1.0
        return QuadraticRegressionResult(a, b, c, r2)
    }
}
