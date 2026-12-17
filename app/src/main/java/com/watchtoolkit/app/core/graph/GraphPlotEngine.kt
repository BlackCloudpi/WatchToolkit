package com.watchtoolkit.app.core.graph

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class GraphViewport(
    val centerX: Double = 0.0,
    val centerY: Double = 0.0,
    val halfSpanX: Double = 6.0,
    val halfSpanY: Double = 6.0
) {
    companion object {
        const val MIN_HALF_SPAN = 1e-6
        const val MAX_HALF_SPAN = 1e6
        const val MAX_CENTER = 1e9
    }

    val xMin: Double get() = centerX - halfSpanX
    val xMax: Double get() = centerX + halfSpanX
    val yMin: Double get() = centerY - halfSpanY
    val yMax: Double get() = centerY + halfSpanY

    fun clamped(): GraphViewport {
        val sx = if (halfSpanX.isFinite()) halfSpanX.coerceIn(MIN_HALF_SPAN, MAX_HALF_SPAN) else 6.0
        val sy = if (halfSpanY.isFinite()) halfSpanY.coerceIn(MIN_HALF_SPAN, MAX_HALF_SPAN) else 6.0
        val cx = if (centerX.isFinite()) centerX.coerceIn(-MAX_CENTER, MAX_CENTER) else 0.0
        val cy = if (centerY.isFinite()) centerY.coerceIn(-MAX_CENTER, MAX_CENTER) else 0.0
        return GraphViewport(cx, cy, sx, sy)
    }

    fun panByPixels(dxPx: Float, dyPx: Float, widthPx: Int, heightPx: Int): GraphViewport {
        if (widthPx <= 0 || heightPx <= 0) return this
        val worldDx = -(dxPx.toDouble() / widthPx.toDouble()) * (2.0 * halfSpanX)
        val worldDy = (dyPx.toDouble() / heightPx.toDouble()) * (2.0 * halfSpanY)
        return copy(centerX = centerX + worldDx, centerY = centerY + worldDy).clamped()
    }

    fun zoomBy(factor: Double, focusNormX: Double = 0.5, focusNormY: Double = 0.5): GraphViewport {
        if (!factor.isFinite() || factor <= 0.0) return this
        val fx = focusNormX.coerceIn(0.0, 1.0)
        val fy = focusNormY.coerceIn(0.0, 1.0)
        val worldFocusX = xMin + fx * (2.0 * halfSpanX)
        val worldFocusY = yMax - fy * (2.0 * halfSpanY)

        val nextSpanX = (halfSpanX * factor).coerceIn(MIN_HALF_SPAN, MAX_HALF_SPAN)
        val nextSpanY = (halfSpanY * factor).coerceIn(MIN_HALF_SPAN, MAX_HALF_SPAN)

        val nextCenterX = worldFocusX - (fx - 0.5) * (2.0 * nextSpanX)
        val nextCenterY = worldFocusY + (fy - 0.5) * (2.0 * nextSpanY)
        return GraphViewport(nextCenterX, nextCenterY, nextSpanX, nextSpanY).clamped()
    }
}

enum class InequalityOp(val symbol: String, val inclusive: Boolean) {
    LT("<", false),
    LE("<=", true),
    GT(">", false),
    GE(">=", true)
}

data class GraphEntry(
    val id: String,
    val rawText: String,
    val visible: Boolean = true,
    val colorArgb: Int,
    val isPointsEntry: Boolean = false,
    val points: List<DataPoint2D> = emptyList(),
    val regressionMode: RegressionMode = RegressionMode.NONE,
    val paramMin: Double = 0.0,
    val paramMax: Double = 2.0 * PI
)

sealed interface CompiledGraphEntry {
    val entry: GraphEntry

    data class ParseError(
        override val entry: GraphEntry,
        val message: String
    ) : CompiledGraphEntry

    data class ExplicitY(
        override val entry: GraphEntry,
        val expr: MathNode
    ) : CompiledGraphEntry

    data class ExplicitX(
        override val entry: GraphEntry,
        val expr: MathNode
    ) : CompiledGraphEntry

    data class ImplicitEq(
        override val entry: GraphEntry,
        val diffExpr: MathNode // F(x,y) = lhs - rhs == 0
    ) : CompiledGraphEntry

    data class Inequality(
        override val entry: GraphEntry,
        val op: InequalityOp,
        val lhs: MathNode,
        val rhs: MathNode,
        val explicitYBoundary: MathNode?,
        val explicitXBoundary: MathNode?
    ) : CompiledGraphEntry

    data class Parametric(
        override val entry: GraphEntry,
        val xExpr: MathNode,
        val yExpr: MathNode
    ) : CompiledGraphEntry

    data class Polar(
        override val entry: GraphEntry,
        val rExpr: MathNode
    ) : CompiledGraphEntry

    data class PointsTable(
        override val entry: GraphEntry,
        val linearFit: LinearRegressionResult?,
        val quadraticFit: QuadraticRegressionResult?
    ) : CompiledGraphEntry
}

data class Segment2D(
    val x1: Double,
    val y1: Double,
    val x2: Double,
    val y2: Double
)

object GraphExpressionCompiler {
    fun compile(entry: GraphEntry): CompiledGraphEntry {
        if (entry.isPointsEntry) {
            val lin = if (entry.regressionMode == RegressionMode.LINEAR) {
                RegressionMath.fitLinear(entry.points)
            } else {
                null
            }
            val quad = if (entry.regressionMode == RegressionMode.QUADRATIC) {
                RegressionMath.fitQuadratic(entry.points)
            } else {
                null
            }
            return CompiledGraphEntry.PointsTable(entry, lin, quad)
        }

        val normalized = MathParser.normalizeInput(entry.rawText)
            .replace("≤", "<=")
            .replace("≥", ">=")
        if (normalized.isEmpty()) {
            return CompiledGraphEntry.ParseError(entry, "Empty expression")
        }

        // 1) Parametric: (x(t), y(t)) at top level
        if (normalized.startsWith("(") && normalized.endsWith(")")) {
            val inner = normalized.substring(1, normalized.length - 1)
            val commaIdx = findTopLevelChar(inner, ',')
            if (commaIdx > 0 && findTopLevelChar(inner.substring(commaIdx + 1), ',') == -1) {
                val leftStr = inner.substring(0, commaIdx)
                val rightStr = inner.substring(commaIdx + 1)
                val xRes = MathParser.tryParse(leftStr, isPolarMode = false)
                val yRes = MathParser.tryParse(rightStr, isPolarMode = false)
                return if (xRes.isSuccess && yRes.isSuccess) {
                    CompiledGraphEntry.Parametric(entry, xRes.getOrThrow(), yRes.getOrThrow())
                } else {
                    val err = xRes.exceptionOrNull()?.message ?: yRes.exceptionOrNull()?.message ?: "Syntax error"
                    CompiledGraphEntry.ParseError(entry, err)
                }
            }
        }

        // 2) Top-level inequalities (<, <=, >, >=)
        val ineqMatch = findTopLevelInequality(normalized)
        if (ineqMatch != null) {
            val (op, idx, len) = ineqMatch
            val lhsStr = normalized.substring(0, idx).trim()
            val rhsStr = normalized.substring(idx + len).trim()
            val lhsRes = MathParser.tryParse(lhsStr, isPolarMode = false)
            val rhsRes = MathParser.tryParse(rhsStr, isPolarMode = false)
            if (lhsRes.isFailure || rhsRes.isFailure) {
                val err = lhsRes.exceptionOrNull()?.message ?: rhsRes.exceptionOrNull()?.message ?: "Syntax error"
                return CompiledGraphEntry.ParseError(entry, err)
            }
            val lhsNode = lhsRes.getOrThrow()
            val rhsNode = rhsRes.getOrThrow()
            val expY = if (lhsNode is MathNode.VariableNode &&
                lhsNode.variable == BuiltinVar.Y &&
                !usesVariable(rhsNode, BuiltinVar.Y)
            ) {
                rhsNode
            } else {
                null
            }
            val expX = if (lhsNode is MathNode.VariableNode &&
                lhsNode.variable == BuiltinVar.X &&
                !usesVariable(rhsNode, BuiltinVar.X)
            ) {
                rhsNode
            } else {
                null
            }
            return CompiledGraphEntry.Inequality(entry, op, lhsNode, rhsNode, expY, expX)
        }

        // 3) Top-level equality '='
        val eqIdx = findTopLevelChar(normalized, '=')
        if (eqIdx >= 0) {
            val lhsStr = normalized.substring(0, eqIdx).trim()
            val rhsStr = normalized.substring(eqIdx + 1).trim()
            if (findTopLevelChar(rhsStr, '=') >= 0) {
                return CompiledGraphEntry.ParseError(entry, "Multiple '=' signs")
            }
            if (lhsStr.equals("r", ignoreCase = true)) {
                val rRes = MathParser.tryParse(rhsStr, isPolarMode = true)
                return rRes.fold(
                    onSuccess = { CompiledGraphEntry.Polar(entry, it) },
                    onFailure = { CompiledGraphEntry.ParseError(entry, it.message ?: "Syntax error") }
                )
            }
            if (lhsStr.equals("y", ignoreCase = true)) {
                val rhsRes = MathParser.tryParse(rhsStr, isPolarMode = false)
                if (rhsRes.isSuccess) {
                    val rhsNode = rhsRes.getOrThrow()
                    if (!usesVariable(rhsNode, BuiltinVar.Y)) {
                        return CompiledGraphEntry.ExplicitY(entry, rhsNode)
                    }
                }
            }
            if (lhsStr.equals("x", ignoreCase = true)) {
                val rhsRes = MathParser.tryParse(rhsStr, isPolarMode = false)
                if (rhsRes.isSuccess) {
                    val rhsNode = rhsRes.getOrThrow()
                    if (!usesVariable(rhsNode, BuiltinVar.X)) {
                        return CompiledGraphEntry.ExplicitX(entry, rhsNode)
                    }
                }
            }
            val lhsRes = MathParser.tryParse(lhsStr, isPolarMode = false)
            val rhsRes = MathParser.tryParse(rhsStr, isPolarMode = false)
            return if (lhsRes.isSuccess && rhsRes.isSuccess) {
                val diff = MathNode.BinaryNode(BinaryOp.SUB, lhsRes.getOrThrow(), rhsRes.getOrThrow())
                CompiledGraphEntry.ImplicitEq(entry, diff)
            } else {
                val err = lhsRes.exceptionOrNull()?.message ?: rhsRes.exceptionOrNull()?.message ?: "Syntax error"
                CompiledGraphEntry.ParseError(entry, err)
            }
        }

        // 4) Bare expression -> y = f(x) unless it references y explicitly
        val exprRes = MathParser.tryParse(normalized, isPolarMode = false)
        return exprRes.fold(
            onSuccess = { node ->
                if (usesVariable(node, BuiltinVar.Y)) {
                    CompiledGraphEntry.ImplicitEq(entry, node)
                } else {
                    CompiledGraphEntry.ExplicitY(entry, node)
                }
            },
            onFailure = { CompiledGraphEntry.ParseError(entry, it.message ?: "Syntax error") }
        )
    }

    fun collectFreeSliders(compiled: List<CompiledGraphEntry>): Set<Char> {
        val hasPolar = compiled.any { it is CompiledGraphEntry.Polar && it.entry.visible }
        val out = LinkedHashSet<Char>()
        for (item in compiled) {
            if (!item.entry.visible) continue
            when (item) {
                is CompiledGraphEntry.ExplicitY -> out.addAll(GraphSliderRules.collectFreeSliders(item.expr, hasPolar))
                is CompiledGraphEntry.ExplicitX -> out.addAll(GraphSliderRules.collectFreeSliders(item.expr, hasPolar))
                is CompiledGraphEntry.ImplicitEq -> out.addAll(GraphSliderRules.collectFreeSliders(item.diffExpr, hasPolar))
                is CompiledGraphEntry.Inequality -> {
                    out.addAll(GraphSliderRules.collectFreeSliders(item.lhs, hasPolar))
                    out.addAll(GraphSliderRules.collectFreeSliders(item.rhs, hasPolar))
                }
                is CompiledGraphEntry.Parametric -> {
                    out.addAll(GraphSliderRules.collectFreeSliders(item.xExpr, hasPolar))
                    out.addAll(GraphSliderRules.collectFreeSliders(item.yExpr, hasPolar))
                }
                is CompiledGraphEntry.Polar -> out.addAll(GraphSliderRules.collectFreeSliders(item.rExpr, true))
                is CompiledGraphEntry.ParseError,
                is CompiledGraphEntry.PointsTable -> Unit
            }
        }
        return out
    }

    fun usesVariable(node: MathNode, target: BuiltinVar): Boolean = when (node) {
        is MathNode.VariableNode -> node.variable == target
        is MathNode.UnaryNode -> usesVariable(node.child, target)
        is MathNode.PostfixFactorialNode -> usesVariable(node.child, target)
        is MathNode.BinaryNode -> usesVariable(node.left, target) || usesVariable(node.right, target)
        is MathNode.CallNode -> node.args.any { usesVariable(it, target) }
        is MathNode.NumberNode,
        is MathNode.ConstantNode,
        is MathNode.SliderNode -> false
    }

    private fun findTopLevelChar(text: String, target: Char): Int {
        var depth = 0
        for (i in text.indices) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (depth > 0) depth--
                target -> if (depth == 0) return i
            }
        }
        return -1
    }

    private fun findTopLevelInequality(text: String): Triple<InequalityOp, Int, Int>? {
        var depth = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '(' -> depth++
                ch == ')' -> if (depth > 0) depth--
                depth == 0 && text.startsWith("<=", i) -> return Triple(InequalityOp.LE, i, 2)
                depth == 0 && text.startsWith(">=", i) -> return Triple(InequalityOp.GE, i, 2)
                depth == 0 && ch == '<' -> return Triple(InequalityOp.LT, i, 1)
                depth == 0 && ch == '>' -> return Triple(InequalityOp.GT, i, 1)
            }
            i++
        }
        return null
    }
}

object GraphSampler {
    /**
     * Adaptively samples y = f(x) and breaks segments across NaN gaps and asymptotes (e.g. tan(x), 1/x).
     */
    fun sampleExplicitYSegments(
        expr: MathNode,
        viewport: GraphViewport,
        baseSamples: Int,
        ctx: EvalContext
    ): List<List<DataPoint2D>> {
        return sample1DAdaptive(
            baseSamples = baseSamples.coerceIn(48, 512),
            tStart = viewport.xMin,
            tEnd = viewport.xMax,
            spanCross = viewport.yMax - viewport.yMin,
            evalAt = { x ->
                ctx.x = x
                expr.eval(ctx)
            },
            makePoint = { x, y -> DataPoint2D(x, y) },
            isJumpDiscontinuity = { y0, y1, ym, spanY ->
                isAsymptoteOrJump(y0, y1, ym, spanY)
            }
        )
    }

    fun sampleExplicitXSegments(
        expr: MathNode,
        viewport: GraphViewport,
        baseSamples: Int,
        ctx: EvalContext
    ): List<List<DataPoint2D>> {
        return sample1DAdaptive(
            baseSamples = baseSamples.coerceIn(48, 512),
            tStart = viewport.yMin,
            tEnd = viewport.yMax,
            spanCross = viewport.xMax - viewport.xMin,
            evalAt = { y ->
                ctx.y = y
                expr.eval(ctx)
            },
            makePoint = { y, x -> DataPoint2D(x, y) },
            isJumpDiscontinuity = { x0, x1, xm, spanX ->
                isAsymptoteOrJump(x0, x1, xm, spanX)
            }
        )
    }

    private fun isAsymptoteOrJump(v0: Double, v1: Double, vm: Double, span: Double): Boolean {
        if (!v0.isFinite() || !v1.isFinite()) return true
        val diff = abs(v1 - v0)
        if (diff <= span * 0.45) return false
        if (!vm.isFinite()) return true
        // Opposite signs across a large vertical jump indicate a vertical asymptote or step discontinuity.
        if ((v0 > 0 && v1 < 0) || (v0 < 0 && v1 > 0)) {
            if (diff > span * 0.85) return true
        }
        val minEnd = min(v0, v1)
        val maxEnd = max(v0, v1)
        if (vm < minEnd - span * 0.25 || vm > maxEnd + span * 0.25) return true
        return false
    }

    private fun sample1DAdaptive(
        baseSamples: Int,
        tStart: Double,
        tEnd: Double,
        spanCross: Double,
        evalAt: (Double) -> Double,
        makePoint: (Double, Double) -> DataPoint2D,
        isJumpDiscontinuity: (Double, Double, Double, Double) -> Boolean
    ): List<List<DataPoint2D>> {
        val segments = ArrayList<MutableList<DataPoint2D>>()
        var current = ArrayList<DataPoint2D>()

        fun flushSegment() {
            if (current.size >= 2) {
                segments.add(current)
            }
            current = ArrayList()
        }

        fun subdivide(t0: Double, v0: Double, t1: Double, v1: Double, depth: Int) {
            if (!v0.isFinite() || !v1.isFinite()) {
                flushSegment()
                return
            }
            val tm = 0.5 * (t0 + t1)
            val vm = evalAt(tm)
            if (isJumpDiscontinuity(v0, v1, vm, spanCross)) {
                if (depth < 3 && vm.isFinite()) {
                    subdivide(t0, v0, tm, vm, depth + 1)
                    flushSegment()
                    subdivide(tm, vm, t1, v1, depth + 1)
                } else {
                    flushSegment()
                }
                return
            }
            if (depth < 3 && abs(v1 - v0) > spanCross * 0.08) {
                subdivide(t0, v0, tm, vm, depth + 1)
                subdivide(tm, vm, t1, v1, depth + 1)
            } else {
                if (current.isEmpty()) current.add(makePoint(t0, v0))
                current.add(makePoint(t1, v1))
            }
        }

        val dt = (tEnd - tStart) / baseSamples
        var prevT = tStart
        var prevV = evalAt(prevT)
        for (i in 1..baseSamples) {
            val nextT = tStart + i * dt
            val nextV = evalAt(nextT)
            if (!prevV.isFinite() || !nextV.isFinite()) {
                flushSegment()
            } else {
                subdivide(prevT, prevV, nextT, nextV, depth = 0)
            }
            prevT = nextT
            prevV = nextV
        }
        flushSegment()
        return segments
    }

    /**
     * Marching Squares contour extraction for implicit F(x, y) = 0 with linear edge interpolation
     * and two secant refinement steps along each edge crossing.
     */
    fun extractImplicitSegments(
        diffExpr: MathNode,
        viewport: GraphViewport,
        gridCols: Int = 56,
        gridRows: Int = 56,
        ctx: EvalContext
    ): List<Segment2D> {
        val cols = gridCols.coerceIn(16, 80)
        val rows = gridRows.coerceIn(16, 80)
        val dx = (viewport.xMax - viewport.xMin) / cols
        val dy = (viewport.yMax - viewport.yMin) / rows
        val grid = DoubleArray((cols + 1) * (rows + 1))

        for (r in 0..rows) {
            val y = viewport.yMin + r * dy
            ctx.y = y
            val rowOff = r * (cols + 1)
            for (c in 0..cols) {
                ctx.x = viewport.xMin + c * dx
                grid[rowOff + c] = diffExpr.eval(ctx)
            }
        }

        fun evalXY(x: Double, y: Double): Double {
            ctx.x = x
            ctx.y = y
            return diffExpr.eval(ctx)
        }

        fun interpEdge(
            x0: Double,
            y0: Double,
            f0: Double,
            x1: Double,
            y1: Double,
            f1: Double
        ): Pair<Double, Double> {
            val denom = f1 - f0
            var t = if (abs(denom) > 1e-12) (-f0 / denom).coerceIn(0.0, 1.0) else 0.5
            // Two-step bracketed bisection/secant refinement for crisp curves
            var aT = 0.0
            var bT = 1.0
            var fa = f0
            var fb = f1
            for (step in 0 until 2) {
                val mx = x0 + t * (x1 - x0)
                val my = y0 + t * (y1 - y0)
                val fm = evalXY(mx, my)
                if (!fm.isFinite()) break
                if ((fa <= 0 && fm <= 0) || (fa >= 0 && fm >= 0)) {
                    aT = t
                    fa = fm
                } else {
                    bT = t
                    fb = fm
                }
                val d = fb - fa
                t = if (abs(d) > 1e-12) {
                    (aT - fa * (bT - aT) / d).coerceIn(aT, bT)
                } else {
                    0.5 * (aT + bT)
                }
            }
            return (x0 + t * (x1 - x0)) to (y0 + t * (y1 - y0))
        }

        val out = ArrayList<Segment2D>(cols * 4)
        for (r in 0 until rows) {
            val y0 = viewport.yMin + r * dy
            val y1 = y0 + dy
            val row0 = r * (cols + 1)
            val row1 = (r + 1) * (cols + 1)
            for (c in 0 until cols) {
                val x0 = viewport.xMin + c * dx
                val x1 = x0 + dx
                val f00 = grid[row0 + c]     // bottom-left
                val f10 = grid[row0 + c + 1] // bottom-right
                val f11 = grid[row1 + c + 1] // top-right
                val f01 = grid[row1 + c]     // top-left
                if (!f00.isFinite() || !f10.isFinite() || !f11.isFinite() || !f01.isFinite()) continue

                var mask = 0
                if (f00 > 0.0) mask = mask or 1
                if (f10 > 0.0) mask = mask or 2
                if (f11 > 0.0) mask = mask or 4
                if (f01 > 0.0) mask = mask or 8
                if (mask == 0 || mask == 15) continue

                // Edges: 0=bottom(00-10), 1=right(10-11), 2=top(11-01), 3=left(01-00)
                fun edgePt(edge: Int): Pair<Double, Double> = when (edge) {
                    0 -> interpEdge(x0, y0, f00, x1, y0, f10)
                    1 -> interpEdge(x1, y0, f10, x1, y1, f11)
                    2 -> interpEdge(x1, y1, f11, x0, y1, f01)
                    else -> interpEdge(x0, y1, f01, x0, y0, f00)
                }

                fun addSeg(e1: Int, e2: Int) {
                    val p1 = edgePt(e1)
                    val p2 = edgePt(e2)
                    out.add(Segment2D(p1.first, p1.second, p2.first, p2.second))
                }

                when (mask) {
                    1, 14 -> addSeg(3, 0)
                    2, 13 -> addSeg(0, 1)
                    3, 12 -> addSeg(3, 1)
                    4, 11 -> addSeg(1, 2)
                    6, 9 -> addSeg(0, 2)
                    7, 8 -> addSeg(3, 2)
                    5 -> {
                        val fc = evalXY(0.5 * (x0 + x1), 0.5 * (y0 + y1))
                        if (fc > 0.0) {
                            addSeg(3, 2); addSeg(0, 1)
                        } else {
                            addSeg(3, 0); addSeg(1, 2)
                        }
                    }
                    10 -> {
                        val fc = evalXY(0.5 * (x0 + x1), 0.5 * (y0 + y1))
                        if (fc > 0.0) {
                            addSeg(3, 0); addSeg(1, 2)
                        } else {
                            addSeg(3, 2); addSeg(0, 1)
                        }
                    }
                }
            }
        }
        return out
    }

    fun sampleParametricSegments(
        xExpr: MathNode,
        yExpr: MathNode,
        tMin: Double,
        tMax: Double,
        samples: Int = 240,
        ctx: EvalContext
    ): List<List<DataPoint2D>> {
        val segments = ArrayList<MutableList<DataPoint2D>>()
        var current = ArrayList<DataPoint2D>()
        val n = samples.coerceIn(32, 600)
        val dt = (tMax - tMin) / n
        for (i in 0..n) {
            ctx.t = tMin + i * dt
            val x = xExpr.eval(ctx)
            val y = yExpr.eval(ctx)
            if (x.isFinite() && y.isFinite()) {
                current.add(DataPoint2D(x, y))
            } else {
                if (current.size >= 2) segments.add(current)
                current = ArrayList()
            }
        }
        if (current.size >= 2) segments.add(current)
        return segments
    }

    fun samplePolarSegments(
        rExpr: MathNode,
        thetaMaxRad: Double = 2.0 * PI,
        samples: Int = 300,
        ctx: EvalContext
    ): List<List<DataPoint2D>> {
        val segments = ArrayList<MutableList<DataPoint2D>>()
        var current = ArrayList<DataPoint2D>()
        val n = samples.coerceIn(64, 720)
        val dTheta = thetaMaxRad / n
        for (i in 0..n) {
            val thRad = i * dTheta
            ctx.theta = if (ctx.angleMode == AngleMode.DEGREES) thRad * (180.0 / PI) else thRad
            val r = rExpr.eval(ctx)
            if (r.isFinite()) {
                current.add(DataPoint2D(r * cos(thRad), r * sin(thRad)))
            } else {
                if (current.size >= 2) segments.add(current)
                current = ArrayList()
            }
        }
        if (current.size >= 2) segments.add(current)
        return segments
    }
}

data class GraphTraceMarker(
    val x: Double,
    val y: Double,
    val colorArgb: Int
)

/**
 * Reuses a single offscreen Bitmap across all renders to eliminate per-render Bitmap allocations.
 */
class GraphBitmapRenderer {
    private val buffers = arrayOfNulls<Bitmap>(2)
    @Volatile
    private var frontIndex = 0
    private val drawLock = Any()

    private val canvas = Canvas()
    private val path = Path()
    private var implicitGrid = DoubleArray(0)
    private var implicitVertices = FloatArray(0)

    private val bgPaint = Paint().apply { color = Color.BLACK }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF222730.toInt()
        strokeWidth = 1.5f
        style = Paint.Style.STROKE
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF6B7280.toInt()
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFC4C9D4.toInt()
        textSize = 20f
        isSubpixelText = true
    }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4f
    }
    private val dashedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(12f, 9f), 0f)
    }
    private val fillPaint = Paint().apply {
        style = Paint.Style.FILL
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    private fun obtainWorkBitmap(workIdx: Int, widthPx: Int, heightPx: Int): Bitmap {
        val existing = buffers[workIdx]
        if (existing != null && !existing.isRecycled && existing.width == widthPx && existing.height == heightPx) {
            return existing
        }
        existing?.recycle()
        return createBitmap(widthPx, heightPx).also { buffers[workIdx] = it }
    }

    fun render(
        widthPx: Int,
        heightPx: Int,
        viewport: GraphViewport,
        compiled: List<CompiledGraphEntry>,
        sliders: DoubleArray,
        angleMode: AngleMode,
        isAmbient: Boolean,
        traceMarker: GraphTraceMarker? = null
    ): Bitmap? {
        if (widthPx <= 0 || heightPx <= 0) return null
        val workIdx = 1 - frontIndex
        val bmp = obtainWorkBitmap(workIdx, widthPx, heightPx)

        canvas.setBitmap(bmp)
        canvas.drawRect(0f, 0f, widthPx.toFloat(), heightPx.toFloat(), bgPaint)

        drawAxesAndGrid(widthPx, heightPx, viewport, isAmbient)

        val ctx = EvalContext(sliders = sliders, angleMode = angleMode)
        val xSpan = viewport.xMax - viewport.xMin
        val ySpan = viewport.yMax - viewport.yMin
        val baseSamples = (widthPx * 3 / 4).coerceIn(96, 260)

        fun toPxX(wx: Double): Float = (((wx - viewport.xMin) / xSpan) * widthPx).toFloat()
        fun toPxY(wy: Double): Float = (((viewport.yMax - wy) / ySpan) * heightPx).toFloat()

        for (item in compiled) {
            if (!item.entry.visible) continue
            ctx.resetBudget(maxOps = 450_000, timeoutMs = 250L)
            val drawColor = if (isAmbient) Color.WHITE else item.entry.colorArgb

            when (item) {
                is CompiledGraphEntry.ParseError -> Unit

                is CompiledGraphEntry.ExplicitY -> {
                    val segs = GraphSampler.sampleExplicitYSegments(item.expr, viewport, baseSamples, ctx)
                    drawPolylines(segs, drawColor, dashed = false, ::toPxX, ::toPxY)
                }

                is CompiledGraphEntry.ExplicitX -> {
                    val segs = GraphSampler.sampleExplicitXSegments(item.expr, viewport, baseSamples, ctx)
                    drawPolylines(segs, drawColor, dashed = false, ::toPxX, ::toPxY)
                }

                is CompiledGraphEntry.ImplicitEq -> {
                    drawImplicitFast(
                        diffExpr = item.diffExpr,
                        viewport = viewport,
                        widthPx = widthPx,
                        heightPx = heightPx,
                        gridCols = 48,
                        gridRows = 48,
                        colorArgb = drawColor,
                        dashed = false,
                        ctx = ctx
                    )
                }

                is CompiledGraphEntry.Inequality -> {
                    if (!isAmbient) {
                        drawInequalityShading(item, widthPx, heightPx, viewport, drawColor, ctx)
                    }
                    when {
                        item.explicitYBoundary != null -> {
                            val segs = GraphSampler.sampleExplicitYSegments(
                                item.explicitYBoundary,
                                viewport,
                                baseSamples,
                                ctx
                            )
                            drawPolylines(segs, drawColor, dashed = !item.op.inclusive, ::toPxX, ::toPxY)
                        }
                        item.explicitXBoundary != null -> {
                            val segs = GraphSampler.sampleExplicitXSegments(
                                item.explicitXBoundary,
                                viewport,
                                baseSamples,
                                ctx
                            )
                            drawPolylines(segs, drawColor, dashed = !item.op.inclusive, ::toPxX, ::toPxY)
                        }
                        else -> {
                            val diff = MathNode.BinaryNode(BinaryOp.SUB, item.lhs, item.rhs)
                            drawImplicitFast(
                                diffExpr = diff,
                                viewport = viewport,
                                widthPx = widthPx,
                                heightPx = heightPx,
                                gridCols = 44,
                                gridRows = 44,
                                colorArgb = drawColor,
                                dashed = !item.op.inclusive,
                                ctx = ctx
                            )
                        }
                    }
                }

                is CompiledGraphEntry.Parametric -> {
                    val segs = GraphSampler.sampleParametricSegments(
                        item.xExpr,
                        item.yExpr,
                        item.entry.paramMin,
                        item.entry.paramMax,
                        220,
                        ctx
                    )
                    drawPolylines(segs, drawColor, dashed = false, ::toPxX, ::toPxY)
                }

                is CompiledGraphEntry.Polar -> {
                    val segs = GraphSampler.samplePolarSegments(
                        item.rExpr,
                        item.entry.paramMax.coerceAtLeast(2.0 * PI),
                        260,
                        ctx
                    )
                    drawPolylines(segs, drawColor, dashed = false, ::toPxX, ::toPxY)
                }

                is CompiledGraphEntry.PointsTable -> {
                    pointPaint.color = drawColor
                    for (pt in item.entry.points) {
                        if (pt.x.isFinite() && pt.y.isFinite()) {
                            canvas.drawCircle(toPxX(pt.x), toPxY(pt.y), 6f, pointPaint)
                        }
                    }
                    item.linearFit?.let { fit ->
                        val p0 = DataPoint2D(viewport.xMin, fit.eval(viewport.xMin))
                        val p1 = DataPoint2D(viewport.xMax, fit.eval(viewport.xMax))
                        drawPolylines(listOf(listOf(p0, p1)), drawColor, dashed = true, ::toPxX, ::toPxY)
                    }
                    item.quadraticFit?.let { fit ->
                        val pts = ArrayList<DataPoint2D>(81)
                        val dx = xSpan / 80.0
                        for (i in 0..80) {
                            val x = viewport.xMin + i * dx
                            pts.add(DataPoint2D(x, fit.eval(x)))
                        }
                        drawPolylines(listOf(pts), drawColor, dashed = true, ::toPxX, ::toPxY)
                    }
                }
            }
        }

        if (traceMarker != null && traceMarker.x.isFinite() && traceMarker.y.isFinite()) {
            val px = toPxX(traceMarker.x)
            val py = toPxY(traceMarker.y)
            canvas.drawLine(px, 0f, px, heightPx.toFloat(), crosshairPaint)
            canvas.drawLine(0f, py, widthPx.toFloat(), py, crosshairPaint)
            pointPaint.color = if (isAmbient) Color.WHITE else traceMarker.colorArgb
            canvas.drawCircle(px, py, 8f, pointPaint)
        }

        bmp.prepareToDraw()
        synchronized(drawLock) {
            frontIndex = workIdx
        }
        return bmp
    }

    private fun drawImplicitFast(
        diffExpr: MathNode,
        viewport: GraphViewport,
        widthPx: Int,
        heightPx: Int,
        gridCols: Int,
        gridRows: Int,
        colorArgb: Int,
        dashed: Boolean,
        ctx: EvalContext
    ) {
        val cols = gridCols.coerceIn(16, 72)
        val rows = gridRows.coerceIn(16, 72)
        val gridNeeded = (cols + 1) * (rows + 1)
        if (implicitGrid.size < gridNeeded) {
            implicitGrid = DoubleArray(gridNeeded)
        }
        val dx = (viewport.xMax - viewport.xMin) / cols
        val dy = (viewport.yMax - viewport.yMin) / rows
        val xSpan = viewport.xMax - viewport.xMin
        val ySpan = viewport.yMax - viewport.yMin

        for (r in 0..rows) {
            ctx.y = viewport.yMin + r * dy
            val rowOff = r * (cols + 1)
            for (c in 0..cols) {
                ctx.x = viewport.xMin + c * dx
                implicitGrid[rowOff + c] = diffExpr.eval(ctx)
            }
        }

        val maxVertFloats = cols * rows * 8
        if (implicitVertices.size < maxVertFloats) {
            implicitVertices = FloatArray(maxVertFloats)
        }
        var vCount = 0

        fun appendEdgePoint(x0: Double, y0: Double, f0: Double, x1: Double, y1: Double, f1: Double) {
            val denom = f1 - f0
            var t = if (abs(denom) > 1e-12) (-f0 / denom).coerceIn(0.0, 1.0) else 0.5
            ctx.x = x0 + t * (x1 - x0)
            ctx.y = y0 + t * (y1 - y0)
            val fm = diffExpr.eval(ctx)
            if (fm.isFinite()) {
                val nextT = if ((f0 <= 0 && fm <= 0) || (f0 >= 0 && fm >= 0)) {
                    val d = f1 - fm
                    if (abs(d) > 1e-12) (t - fm * (1.0 - t) / d).coerceIn(t, 1.0) else t
                } else {
                    val d = fm - f0
                    if (abs(d) > 1e-12) (-f0 * t / d).coerceIn(0.0, t) else t
                }
                t = nextT
            }
            val wx = x0 + t * (x1 - x0)
            val wy = y0 + t * (y1 - y0)
            implicitVertices[vCount++] = (((wx - viewport.xMin) / xSpan) * widthPx).toFloat()
            implicitVertices[vCount++] = (((viewport.yMax - wy) / ySpan) * heightPx).toFloat()
        }

        fun appendSeg(
            e1: Int,
            e2: Int,
            x0: Double,
            y0: Double,
            x1: Double,
            y1: Double,
            f00: Double,
            f10: Double,
            f11: Double,
            f01: Double
        ) {
            when (e1) {
                0 -> appendEdgePoint(x0, y0, f00, x1, y0, f10)
                1 -> appendEdgePoint(x1, y0, f10, x1, y1, f11)
                2 -> appendEdgePoint(x1, y1, f11, x0, y1, f01)
                else -> appendEdgePoint(x0, y1, f01, x0, y0, f00)
            }
            when (e2) {
                0 -> appendEdgePoint(x0, y0, f00, x1, y0, f10)
                1 -> appendEdgePoint(x1, y0, f10, x1, y1, f11)
                2 -> appendEdgePoint(x1, y1, f11, x0, y1, f01)
                else -> appendEdgePoint(x0, y1, f01, x0, y0, f00)
            }
        }

        for (r in 0 until rows) {
            val y0 = viewport.yMin + r * dy
            val y1 = y0 + dy
            val row0 = r * (cols + 1)
            val row1 = (r + 1) * (cols + 1)
            for (c in 0 until cols) {
                val x0 = viewport.xMin + c * dx
                val x1 = x0 + dx
                val f00 = implicitGrid[row0 + c]
                val f10 = implicitGrid[row0 + c + 1]
                val f11 = implicitGrid[row1 + c + 1]
                val f01 = implicitGrid[row1 + c]
                if (!f00.isFinite() || !f10.isFinite() || !f11.isFinite() || !f01.isFinite()) continue

                var mask = 0
                if (f00 > 0.0) mask = mask or 1
                if (f10 > 0.0) mask = mask or 2
                if (f11 > 0.0) mask = mask or 4
                if (f01 > 0.0) mask = mask or 8
                if (mask == 0 || mask == 15) continue

                when (mask) {
                    1, 14 -> appendSeg(3, 0, x0, y0, x1, y1, f00, f10, f11, f01)
                    2, 13 -> appendSeg(0, 1, x0, y0, x1, y1, f00, f10, f11, f01)
                    3, 12 -> appendSeg(3, 1, x0, y0, x1, y1, f00, f10, f11, f01)
                    4, 11 -> appendSeg(1, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                    6, 9 -> appendSeg(0, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                    7, 8 -> appendSeg(3, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                    5 -> {
                        ctx.x = 0.5 * (x0 + x1)
                        ctx.y = 0.5 * (y0 + y1)
                        if (diffExpr.eval(ctx) > 0.0) {
                            appendSeg(3, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                            appendSeg(0, 1, x0, y0, x1, y1, f00, f10, f11, f01)
                        } else {
                            appendSeg(3, 0, x0, y0, x1, y1, f00, f10, f11, f01)
                            appendSeg(1, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                        }
                    }
                    10 -> {
                        ctx.x = 0.5 * (x0 + x1)
                        ctx.y = 0.5 * (y0 + y1)
                        if (diffExpr.eval(ctx) > 0.0) {
                            appendSeg(3, 0, x0, y0, x1, y1, f00, f10, f11, f01)
                            appendSeg(1, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                        } else {
                            appendSeg(3, 2, x0, y0, x1, y1, f00, f10, f11, f01)
                            appendSeg(0, 1, x0, y0, x1, y1, f00, f10, f11, f01)
                        }
                    }
                }
            }
        }

        if (vCount >= 4) {
            val p = if (dashed) dashedPaint else curvePaint
            p.color = colorArgb
            canvas.drawLines(implicitVertices, 0, vCount, p)
        }
    }

    private fun drawInequalityShading(
        item: CompiledGraphEntry.Inequality,
        widthPx: Int,
        heightPx: Int,
        viewport: GraphViewport,
        baseColor: Int,
        ctx: EvalContext
    ) {
        fillPaint.color = Color.argb(
            52,
            Color.red(baseColor),
            Color.green(baseColor),
            Color.blue(baseColor)
        )
        val xSpan = viewport.xMax - viewport.xMin
        val ySpan = viewport.yMax - viewport.yMin
        val hF = heightPx.toFloat()
        val wF = widthPx.toFloat()

        // Fast O(N) strip shading for explicit y <op> f(x) and x <op> f(y)
        val expY = item.explicitYBoundary
        if (expY != null) {
            val cols = 64
            val colW = wF / cols
            val dx = xSpan / cols
            val shadeAbove = item.op == InequalityOp.GT || item.op == InequalityOp.GE
            for (c in 0 until cols) {
                ctx.x = viewport.xMin + (c + 0.5) * dx
                val fy = expY.eval(ctx)
                if (!fy.isFinite()) continue
                val boundaryY = (((viewport.yMax - fy) / ySpan) * heightPx).toFloat()
                val left = c * colW
                val right = left + colW + 0.5f
                if (shadeAbove) {
                    val bottom = min(boundaryY, hF)
                    if (bottom > 0f) canvas.drawRect(left, 0f, right, bottom, fillPaint)
                } else {
                    val top = max(boundaryY, 0f)
                    if (top < hF) canvas.drawRect(left, top, right, hF, fillPaint)
                }
            }
            return
        }

        val expX = item.explicitXBoundary
        if (expX != null) {
            val rows = 64
            val rowH = hF / rows
            val dy = ySpan / rows
            val shadeRight = item.op == InequalityOp.GT || item.op == InequalityOp.GE
            for (r in 0 until rows) {
                ctx.y = viewport.yMax - (r + 0.5) * dy
                val fx = expX.eval(ctx)
                if (!fx.isFinite()) continue
                val boundaryX = (((fx - viewport.xMin) / xSpan) * widthPx).toFloat()
                val top = r * rowH
                val bottom = top + rowH + 0.5f
                if (shadeRight) {
                    val left = max(boundaryX, 0f)
                    if (left < wF) canvas.drawRect(left, top, wF, bottom, fillPaint)
                } else {
                    val right = min(boundaryX, wF)
                    if (right > 0f) canvas.drawRect(0f, top, right, bottom, fillPaint)
                }
            }
            return
        }

        // General 2D fallback with horizontal run-length merging
        val gridCols = 40
        val gridRows = 40
        val cellW = wF / gridCols
        val cellH = hF / gridRows
        val dx = xSpan / gridCols
        val dy = ySpan / gridRows

        for (r in 0 until gridRows) {
            ctx.y = viewport.yMax - (r + 0.5) * dy
            val top = r * cellH
            val bottom = top + cellH + 0.5f
            var runStart = -1
            for (c in 0 until gridCols) {
                ctx.x = viewport.xMin + (c + 0.5) * dx
                val l = item.lhs.eval(ctx)
                val rv = item.rhs.eval(ctx)
                val satisfied = l.isFinite() && rv.isFinite() && when (item.op) {
                    InequalityOp.LT -> l < rv
                    InequalityOp.LE -> l <= rv
                    InequalityOp.GT -> l > rv
                    InequalityOp.GE -> l >= rv
                }
                if (satisfied) {
                    if (runStart < 0) runStart = c
                } else if (runStart >= 0) {
                    canvas.drawRect(runStart * cellW, top, c * cellW + 0.5f, bottom, fillPaint)
                    runStart = -1
                }
            }
            if (runStart >= 0) {
                canvas.drawRect(runStart * cellW, top, gridCols * cellW + 0.5f, bottom, fillPaint)
            }
        }
    }

    private inline fun drawPolylines(
        segments: List<List<DataPoint2D>>,
        colorArgb: Int,
        dashed: Boolean,
        toPxX: (Double) -> Float,
        toPxY: (Double) -> Float
    ) {
        val paint = if (dashed) dashedPaint else curvePaint
        paint.color = colorArgb
        for (seg in segments) {
            if (seg.size < 2) continue
            path.reset()
            var started = false
            for (pt in seg) {
                val px = toPxX(pt.x)
                val py = toPxY(pt.y)
                if (!px.isFinite() || !py.isFinite()) continue
                if (!started) {
                    path.moveTo(px, py)
                    started = true
                } else {
                    path.lineTo(px, py)
                }
            }
            if (started) {
                canvas.drawPath(path, paint)
            }
        }
    }

    private fun drawAxesAndGrid(
        widthPx: Int,
        heightPx: Int,
        viewport: GraphViewport,
        isAmbient: Boolean
    ) {
        gridPaint.color = if (isAmbient) 0xFF303030.toInt() else 0xFF222730.toInt()
        axisPaint.color = if (isAmbient) 0xFFAAAAAA.toInt() else 0xFF717B8A.toInt()
        tickPaint.color = if (isAmbient) Color.WHITE else 0xFFC4C9D4.toInt()

        val xSpan = viewport.xMax - viewport.xMin
        val ySpan = viewport.yMax - viewport.yMin
        val xStep = niceGridStep(xSpan, targetTicks = 5)
        val yStep = niceGridStep(ySpan, targetTicks = 5)

        val xAxisY = (((viewport.yMax - 0.0) / ySpan) * heightPx).toFloat()
        val yAxisX = (((0.0 - viewport.xMin) / xSpan) * widthPx).toFloat()

        // Vertical grid lines
        val xFirst = ceil(viewport.xMin / xStep) * xStep
        var gx = xFirst
        var guard = 0
        while (gx <= viewport.xMax + 1e-12 && guard < 24) {
            val px = (((gx - viewport.xMin) / xSpan) * widthPx).toFloat()
            canvas.drawLine(px, 0f, px, heightPx.toFloat(), gridPaint)
            if (abs(gx) > xStep * 1e-4) {
                val labelY = xAxisY.coerceIn(22f, heightPx - 8f) + 18f
                val clampedLabelY = min(labelY, heightPx - 6f)
                canvas.drawText(formatTick(gx, xStep), px + 3f, clampedLabelY, tickPaint)
            }
            gx += xStep
            guard++
        }

        // Horizontal grid lines
        val yFirst = ceil(viewport.yMin / yStep) * yStep
        var gy = yFirst
        guard = 0
        while (gy <= viewport.yMax + 1e-12 && guard < 24) {
            val py = (((viewport.yMax - gy) / ySpan) * heightPx).toFloat()
            canvas.drawLine(0f, py, widthPx.toFloat(), py, gridPaint)
            if (abs(gy) > yStep * 1e-4) {
                val labelX = yAxisX.coerceIn(6f, widthPx - 64f) + 5f
                canvas.drawText(formatTick(gy, yStep), labelX, py - 4f, tickPaint)
            }
            gy += yStep
            guard++
        }

        if (xAxisY in 0f..heightPx.toFloat()) {
            canvas.drawLine(0f, xAxisY, widthPx.toFloat(), xAxisY, axisPaint)
        }
        if (yAxisX in 0f..widthPx.toFloat()) {
            canvas.drawLine(yAxisX, 0f, yAxisX, heightPx.toFloat(), axisPaint)
        }
    }

    private fun niceGridStep(span: Double, targetTicks: Int): Double {
        val raw = span / max(targetTicks, 2).toDouble()
        val exp10 = floor(log10(raw))
        val pow10 = 10.0.pow(exp10)
        val frac = raw / pow10
        val nice = when {
            frac < 1.5 -> 1.0
            frac < 3.5 -> 2.0
            frac < 7.5 -> 5.0
            else -> 10.0
        }
        return nice * pow10
    }

    private fun formatTick(value: Double, step: Double): String {
        val clean = if (abs(value) < step * 1e-6) 0.0 else value
        val absV = abs(clean)
        return when {
            absV == 0.0 -> "0"
            absV >= 10_000.0 || absV < 0.01 -> String.format(Locale.US, "%.1e", clean)
            step >= 1.0 && abs(clean - clean.roundToInt()) < 1e-6 -> "${clean.roundToInt()}"
            step >= 0.1 -> String.format(Locale.US, "%.1f", clean)
            else -> String.format(Locale.US, "%.2f", clean)
        }
    }

    fun withBitmap(block: (Bitmap) -> Unit) {
        synchronized(drawLock) {
            buffers[frontIndex]?.takeIf { !it.isRecycled }?.let(block)
        }
    }

    fun release() {
        synchronized(drawLock) {
            buffers[0]?.recycle()
            buffers[1]?.recycle()
            buffers[0] = null
            buffers[1] = null
        }
    }
}
