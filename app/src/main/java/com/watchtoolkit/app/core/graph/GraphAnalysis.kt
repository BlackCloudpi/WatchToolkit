package com.watchtoolkit.app.core.graph

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class GraphExtremaResult(
    val minima: List<DataPoint2D>,
    val maxima: List<DataPoint2D>
)

data class GraphAnalysisSummary(
    val roots: List<Double>,
    val yIntercept: Double?,
    val minima: List<DataPoint2D>,
    val maxima: List<DataPoint2D>,
    val intersections: List<DataPoint2D>
)

/**
 * Off-main-thread approximate numeric analysis engine (Brent's method, Golden-Section Search,
 * 4th-order central-difference derivative, and composite Simpson integration).
 */
object GraphAnalysis {
    private val GOLDEN_INV = (sqrt(5.0) - 1.0) / 2.0

    fun brentRoot(
        fn: (Double) -> Double,
        xLower: Double,
        xUpper: Double,
        tol: Double = 1e-8,
        maxIter: Int = 80
    ): Double? {
        var a = xLower
        var b = xUpper
        var fa = fn(a)
        var fb = fn(b)
        if (!fa.isFinite() || !fb.isFinite()) return null
        if (abs(fa) <= 1e-12) return a
        if (abs(fb) <= 1e-12) return b
        if (fa * fb > 0.0) return null

        var c = a
        var fc = fa
        var d = b - a
        var e = d

        for (iter in 0 until maxIter) {
            if ((fb > 0.0 && fc > 0.0) || (fb < 0.0 && fc < 0.0)) {
                c = a
                fc = fa
                d = b - a
                e = d
            }
            if (abs(fc) < abs(fb)) {
                a = b
                b = c
                c = a
                fa = fb
                fb = fc
                fc = fa
            }
            val tol1 = 2.0 * 1e-15 * abs(b) + 0.5 * tol
            val xm = 0.5 * (c - b)
            if (abs(xm) <= tol1 || abs(fb) <= 1e-12) {
                return if (abs(fb) < 1e-4) b else null
            }

            if (abs(e) >= tol1 && abs(fa) > abs(fb)) {
                val s = fb / fa
                var p: Double
                var q: Double
                if (a == c) {
                    p = 2.0 * xm * s
                    q = 1.0 - s
                } else {
                    q = fa / fc
                    val r = fb / fc
                    p = s * (2.0 * xm * q * (q - r) - (b - a) * (r - 1.0))
                    q = (q - 1.0) * (r - 1.0) * (s - 1.0)
                }
                if (p > 0.0) q = -q
                p = abs(p)
                val min1 = 3.0 * xm * q - abs(tol1 * q)
                val min2 = abs(e * q)
                if (2.0 * p < min(min1, min2)) {
                    e = d
                    d = p / q
                } else {
                    d = xm
                    e = d
                }
            } else {
                d = xm
                e = d
            }
            a = b
            fa = fb
            b += if (abs(d) > tol1) d else if (xm >= 0.0) tol1 else -tol1
            fb = fn(b)
            if (!fb.isFinite()) return null
        }
        return if (abs(fb) < 1e-4) b else null
    }

    fun goldenSectionMinimize(
        fn: (Double) -> Double,
        xLower: Double,
        xUpper: Double,
        tol: Double = 1e-7,
        maxIter: Int = 80
    ): DataPoint2D? {
        var a = min(xLower, xUpper)
        var b = max(xLower, xUpper)
        if (!a.isFinite() || !b.isFinite() || b - a <= 0.0) return null

        var c = b - GOLDEN_INV * (b - a)
        var d = a + GOLDEN_INV * (b - a)
        var fc = fn(c)
        var fd = fn(d)
        if (!fc.isFinite() || !fd.isFinite()) return null

        for (iter in 0 until maxIter) {
            if (abs(b - a) <= tol) break
            if (fc < fd) {
                b = d
                d = c
                fd = fc
                c = b - GOLDEN_INV * (b - a)
                fc = fn(c)
            } else {
                a = c
                c = d
                fc = fd
                d = a + GOLDEN_INV * (b - a)
                fd = fn(d)
            }
            if (!fc.isFinite() || !fd.isFinite()) return null
        }
        val xBest = 0.5 * (a + b)
        val yBest = fn(xBest)
        return if (yBest.isFinite()) DataPoint2D(xBest, yBest) else null
    }

    fun findRoots(
        expr: MathNode,
        xMin: Double,
        xMax: Double,
        ctx: EvalContext,
        steps: Int = 240
    ): List<Double> {
        ctx.resetBudget(maxOps = 400_000, timeoutMs = 250L)
        fun evalF(x: Double): Double {
            ctx.x = x
            return expr.eval(ctx)
        }
        return findScalarRoots(::evalF, xMin, xMax, steps)
    }

    fun findIntersections(
        exprA: MathNode,
        exprB: MathNode,
        xMin: Double,
        xMax: Double,
        ctx: EvalContext,
        steps: Int = 240
    ): List<DataPoint2D> {
        ctx.resetBudget(maxOps = 450_000, timeoutMs = 250L)
        fun evalDiff(x: Double): Double {
            ctx.x = x
            val ya = exprA.eval(ctx)
            val yb = exprB.eval(ctx)
            return if (ya.isFinite() && yb.isFinite()) ya - yb else Double.NaN
        }
        val xs = findScalarRoots(::evalDiff, xMin, xMax, steps)
        return xs.mapNotNull { x ->
            ctx.x = x
            val y = exprA.eval(ctx)
            if (y.isFinite()) DataPoint2D(x, y) else null
        }
    }

    private fun findScalarRoots(
        fn: (Double) -> Double,
        xMin: Double,
        xMax: Double,
        steps: Int
    ): List<Double> {
        if (xMax <= xMin) return emptyList()
        val n = steps.coerceIn(40, 400)
        val dx = (xMax - xMin) / n
        val dedupTol = max(1e-4, dx * 0.15)
        val roots = ArrayList<Double>()

        fun addUnique(root: Double) {
            if (!root.isFinite()) return
            val clean = if (abs(root) < 1e-11) 0.0 else root
            if (roots.none { abs(it - clean) < dedupTol }) {
                roots.add(clean)
            }
        }

        var prevX = xMin
        var prevY = fn(prevX)
        var midX = prevX
        var midY = prevY

        if (prevY.isFinite() && abs(prevY) < 1e-7) {
            addUnique(prevX)
        }

        for (i in 1..n) {
            val x = xMin + i * dx
            val y = fn(x)
            if (prevY.isFinite() && y.isFinite()) {
                if (abs(y) < 1e-9) {
                    addUnique(x)
                } else if ((prevY < 0.0 && y > 0.0) || (prevY > 0.0 && y < 0.0)) {
                    brentRoot(fn, prevX, x)?.let(::addUnique)
                } else if (i >= 2 && midY.isFinite() && abs(midY) < abs(prevY) && abs(midY) < abs(y) && abs(midY) < 0.15) {
                    // Handles tangent / even-multiplicity roots like (x - 2)^2 = 0
                    val pt = goldenSectionMinimize({ xv -> abs(fn(xv)) }, prevX - dx, x)
                    if (pt != null && pt.y < 1e-5) {
                        addUnique(pt.x)
                    }
                }
            }
            midX = prevX
            midY = prevY
            prevX = x
            prevY = y
        }
        return roots
    }

    fun findExtrema(
        expr: MathNode,
        xMin: Double,
        xMax: Double,
        ctx: EvalContext,
        steps: Int = 240
    ): GraphExtremaResult {
        if (xMax <= xMin) return GraphExtremaResult(emptyList(), emptyList())
        ctx.resetBudget(maxOps = 400_000, timeoutMs = 250L)
        fun evalF(x: Double): Double {
            ctx.x = x
            return expr.eval(ctx)
        }

        val n = steps.coerceIn(40, 400)
        val dx = (xMax - xMin) / n
        val dedupTol = max(1e-4, dx * 0.25)
        val minima = ArrayList<DataPoint2D>()
        val maxima = ArrayList<DataPoint2D>()

        var x0 = xMin
        var y0 = evalF(x0)
        var x1 = xMin + dx
        var y1 = evalF(x1)

        for (i in 2..n) {
            val x2 = xMin + i * dx
            val y2 = evalF(x2)
            if (y0.isFinite() && y1.isFinite() && y2.isFinite()) {
                if (y1 < y0 && y1 < y2) {
                    goldenSectionMinimize(::evalF, x0, x2)?.let { pt ->
                        if (minima.none { abs(it.x - pt.x) < dedupTol }) minima.add(pt)
                    }
                } else if (y1 > y0 && y1 > y2) {
                    goldenSectionMinimize({ xv -> -evalF(xv) }, x0, x2)?.let { pt ->
                        val maxPt = DataPoint2D(pt.x, -pt.y)
                        if (maxima.none { abs(it.x - maxPt.x) < dedupTol }) maxima.add(maxPt)
                    }
                }
            }
            x0 = x1; y0 = y1
            x1 = x2; y1 = y2
        }
        return GraphExtremaResult(minima, maxima)
    }

    fun yIntercept(expr: MathNode, ctx: EvalContext): Double? {
        ctx.resetBudget(maxOps = 50_000, timeoutMs = 50L)
        ctx.x = 0.0
        val y = expr.eval(ctx)
        return if (y.isFinite()) y else null
    }

    /**
     * 4th-order central difference derivative at [x0].
     */
    fun derivativeAt(expr: MathNode, x0: Double, ctx: EvalContext): Double? {
        if (!x0.isFinite()) return null
        ctx.resetBudget(maxOps = 50_000, timeoutMs = 50L)
        val h = 1e-4 * max(1.0, abs(x0))
        fun f(x: Double): Double {
            ctx.x = x
            return expr.eval(ctx)
        }
        val fm2 = f(x0 - 2.0 * h)
        val fm1 = f(x0 - h)
        val fp1 = f(x0 + h)
        val fp2 = f(x0 + 2.0 * h)
        if (!fm2.isFinite() || !fm1.isFinite() || !fp1.isFinite() || !fp2.isFinite()) return null
        val d = (-fp2 + 8.0 * fp1 - 8.0 * fm1 + fm2) / (12.0 * h)
        return if (d.isFinite()) d else null
    }

    /**
     * Composite Simpson's rule definite integral over [a, b].
     */
    fun definiteIntegral(
        expr: MathNode,
        a: Double,
        b: Double,
        ctx: EvalContext,
        subIntervals: Int = 200
    ): Double? {
        if (!a.isFinite() || !b.isFinite()) return null
        if (a == b) return 0.0
        val signFlip = if (b < a) -1.0 else 1.0
        val lo = min(a, b)
        val hi = max(a, b)
        val n = (subIntervals / 2).coerceIn(20, 400) * 2
        val h = (hi - lo) / n
        ctx.resetBudget(maxOps = 250_000, timeoutMs = 150L)

        fun f(x: Double): Double {
            ctx.x = x
            return expr.eval(ctx)
        }

        val f0 = f(lo)
        val fn = f(hi)
        if (!f0.isFinite() || !fn.isFinite()) return null
        var sum = f0 + fn
        for (i in 1 until n) {
            val y = f(lo + i * h)
            if (!y.isFinite()) return null
            sum += (if (i % 2 == 0) 2.0 else 4.0) * y
        }
        val res = signFlip * sum * (h / 3.0)
        return if (res.isFinite()) res else null
    }

    fun analyzeWorkspace(
        compiled: List<CompiledGraphEntry>,
        primaryIndex: Int,
        viewport: GraphViewport,
        sliders: DoubleArray,
        angleMode: AngleMode
    ): GraphAnalysisSummary? {
        val visibleExplicit = compiled.filterIsInstance<CompiledGraphEntry.ExplicitY>()
            .filter { it.entry.visible }
        val target = (compiled.getOrNull(primaryIndex) as? CompiledGraphEntry.ExplicitY)
            ?.takeIf { it.entry.visible }
            ?: visibleExplicit.firstOrNull()
            ?: return null

        val ctx = EvalContext(sliders = sliders, angleMode = angleMode)
        val roots = findRoots(target.expr, viewport.xMin, viewport.xMax, ctx)
        val yInt = yIntercept(target.expr, ctx)
        val extrema = findExtrema(target.expr, viewport.xMin, viewport.xMax, ctx)
        val second = visibleExplicit.firstOrNull { it.entry.id != target.entry.id }
        val intersections = if (second != null) {
            findIntersections(target.expr, second.expr, viewport.xMin, viewport.xMax, ctx)
        } else {
            emptyList()
        }
        return GraphAnalysisSummary(
            roots = roots.take(6),
            yIntercept = yInt,
            minima = extrema.minima.take(4),
            maxima = extrema.maxima.take(4),
            intersections = intersections.take(4)
        )
    }

    fun traceOnCompiled(
        target: CompiledGraphEntry,
        worldX: Double,
        worldY: Double,
        viewport: GraphViewport,
        sliders: DoubleArray,
        angleMode: AngleMode
    ): GraphTraceMarker? {
        val ctx = EvalContext(sliders = sliders, angleMode = angleMode).apply {
            resetBudget(maxOps = 120_000, timeoutMs = 80L)
        }
        return when (target) {
            is CompiledGraphEntry.ExplicitY -> {
                ctx.x = worldX
                val y = target.expr.eval(ctx)
                if (y.isFinite()) GraphTraceMarker(worldX, y, target.entry.colorArgb) else null
            }
            is CompiledGraphEntry.ExplicitX -> {
                ctx.y = worldY
                val x = target.expr.eval(ctx)
                if (x.isFinite()) GraphTraceMarker(x, worldY, target.entry.colorArgb) else null
            }
            is CompiledGraphEntry.Parametric -> {
                var bestPt: DataPoint2D? = null
                var bestDist = Double.POSITIVE_INFINITY
                val segs = GraphSampler.sampleParametricSegments(
                    target.xExpr,
                    target.yExpr,
                    target.entry.paramMin,
                    target.entry.paramMax,
                    180,
                    ctx
                )
                for (seg in segs) {
                    for (pt in seg) {
                        val dx = pt.x - worldX
                        val dy = pt.y - worldY
                        val d = dx * dx + dy * dy
                        if (d < bestDist) {
                            bestDist = d
                            bestPt = pt
                        }
                    }
                }
                bestPt?.let { GraphTraceMarker(it.x, it.y, target.entry.colorArgb) }
            }
            is CompiledGraphEntry.Polar -> {
                var bestPt: DataPoint2D? = null
                var bestDist = Double.POSITIVE_INFINITY
                val segs = GraphSampler.samplePolarSegments(
                    target.rExpr,
                    target.entry.paramMax.coerceAtLeast(2.0 * PI),
                    240,
                    ctx
                )
                for (seg in segs) {
                    for (pt in seg) {
                        val dx = pt.x - worldX
                        val dy = pt.y - worldY
                        val d = dx * dx + dy * dy
                        if (d < bestDist) {
                            bestDist = d
                            bestPt = pt
                        }
                    }
                }
                bestPt?.let { GraphTraceMarker(it.x, it.y, target.entry.colorArgb) }
            }
            is CompiledGraphEntry.ImplicitEq -> {
                var bestPt: DataPoint2D? = null
                var bestDist = Double.POSITIVE_INFINITY
                val segs = GraphSampler.extractImplicitSegments(target.diffExpr, viewport, 24, 24, ctx)
                for (seg in segs) {
                    val mx = 0.5 * (seg.x1 + seg.x2)
                    val my = 0.5 * (seg.y1 + seg.y2)
                    val d = (mx - worldX) * (mx - worldX) + (my - worldY) * (my - worldY)
                    if (d < bestDist) {
                        bestDist = d
                        bestPt = DataPoint2D(mx, my)
                    }
                }
                bestPt?.let { GraphTraceMarker(it.x, it.y, target.entry.colorArgb) }
            }
            is CompiledGraphEntry.PointsTable -> {
                val best = target.entry.points.minByOrNull { pt ->
                    (pt.x - worldX) * (pt.x - worldX) + (pt.y - worldY) * (pt.y - worldY)
                }
                best?.let { GraphTraceMarker(it.x, it.y, target.entry.colorArgb) }
            }
            is CompiledGraphEntry.Inequality -> {
                val boundary = target.explicitYBoundary
                if (boundary != null) {
                    ctx.x = worldX
                    val y = boundary.eval(ctx)
                    if (y.isFinite()) GraphTraceMarker(worldX, y, target.entry.colorArgb) else null
                } else {
                    null
                }
            }
            is CompiledGraphEntry.ParseError -> null
        }
    }
}
