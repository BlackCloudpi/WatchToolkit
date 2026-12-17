package com.watchtoolkit.app.core.graph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class Stage5GraphingCalcTest {

    @Test
    fun parserPrecedenceImplicitMultiplicationAndSyntaxErrors() {
        val ctx = EvalContext()

        // -x^2 = -(x^2)
        val negPow = MathParser.parse("-x^2")
        ctx.x = 3.0
        assertEquals(-9.0, negPow.eval(ctx), 1e-12)
        ctx.x = -3.0
        assertEquals(-9.0, negPow.eval(ctx), 1e-12)

        // 2^3^2 = 2^(3^2) = 512
        val rightAssoc = MathParser.parse("2^3^2")
        assertEquals(512.0, rightAssoc.eval(ctx), 1e-12)

        // Implicit multiplication: 2x, 3sin(x), (x+1)(x-1)
        val implicit1 = MathParser.parse("2x")
        ctx.x = 4.5
        assertEquals(9.0, implicit1.eval(ctx), 1e-12)

        val implicit2 = MathParser.parse("3sin(x)")
        ctx.x = PI / 2.0
        assertEquals(3.0, implicit2.eval(ctx), 1e-12)

        val implicit3 = MathParser.parse("(x+1)(x-1)")
        ctx.x = 5.0
        assertEquals(24.0, implicit3.eval(ctx), 1e-12)

        // Combinatorics & factorial & constants
        assertEquals(120.0, MathParser.parse("factorial(5)").eval(ctx), 1e-12)
        assertEquals(10.0, MathParser.parse("nCr(5, 2)").eval(ctx), 1e-12)
        assertEquals(20.0, MathParser.parse("nPr(5, 2)").eval(ctx), 1e-12)
        assertEquals(7.0, MathParser.parse("3! + 1").eval(ctx), 1e-12)
        assertEquals(kotlin.math.E, MathParser.parse("e").eval(ctx), 1e-12)

        // Degrees / Radians switch
        val sin30 = MathParser.parse("sin(30)")
        ctx.angleMode = AngleMode.DEGREES
        assertEquals(0.5, sin30.eval(ctx), 1e-12)

        // Invalid syntax / length / complexity errors
        assertTrue(MathParser.tryParse("").isFailure)
        assertTrue(MathParser.tryParse("2+*3").isFailure)
        assertTrue(MathParser.tryParse("sin(x").isFailure)
        assertTrue(MathParser.tryParse("x".repeat(MathParser.MAX_EXPRESSION_LENGTH + 1)).isFailure)
        val deepExpr = "(".repeat(40) + "x" + ")".repeat(40)
        assertTrue(MathParser.tryParse(deepExpr).isFailure)
    }

    @Test
    fun sliderLettersReserveCoordinateVariablesAndPolarR() {
        // Always reserved: x, y, t, e, pi, theta
        for (reserved in listOf('x', 'y', 't', 'e')) {
            assertFalse(GraphSliderRules.isSliderLetterAllowed(reserved, isPolarMode = false))
            assertFalse(GraphSliderRules.isSliderLetterAllowed(reserved, isPolarMode = true))
        }

        // 'r' is allowed in Cartesian/Implicit/Parametric, but reserved in Polar mode
        assertTrue(GraphSliderRules.isSliderLetterAllowed('r', isPolarMode = false))
        assertFalse(GraphSliderRules.isSliderLetterAllowed('r', isPolarMode = true))

        // Parser rejects 'r' on RHS in polar mode, allows 'a' and 'k'
        assertTrue(MathParser.tryParse("r + 1", isPolarMode = true).isFailure)
        val polarCompiled = GraphExpressionCompiler.compile(
            GraphEntry(id = "p", rawText = "r = a*cos(k*theta)", colorArgb = 0xFF22D3EE.toInt())
        )
        assertTrue(polarCompiled is CompiledGraphEntry.Polar)
        val freePolar = GraphExpressionCompiler.collectFreeSliders(listOf(polarCompiled))
        assertEquals(setOf('a', 'k'), freePolar)

        val circleCompiled = GraphExpressionCompiler.compile(
            GraphEntry(id = "c", rawText = "x^2 + y^2 = r^2", colorArgb = 0xFF22D3EE.toInt())
        )
        assertTrue(circleCompiled is CompiledGraphEntry.ImplicitEq)
        val freeCircle = GraphExpressionCompiler.collectFreeSliders(listOf(circleCompiled))
        assertEquals(setOf('r'), freeCircle)
    }

    @Test
    fun numericAnalysisAccuracyChecksPass() {
        val ctx = EvalContext(angleMode = AngleMode.RADIANS)

        // sin(pi) ~ 0
        val sinPi = MathParser.parse("sin(pi)").eval(ctx)
        assertEquals(0.0, sinPi, 1e-12)

        // Derivative of x^2 at x = 3 is 6 within 1e-6
        val xSq = MathParser.parse("x^2")
        val deriv = GraphAnalysis.derivativeAt(xSq, 3.0, ctx)
        assertNotNull(deriv)
        assertEquals(6.0, deriv!!, 1e-6)

        // Root of x^2 - 2 is sqrt(2) ~ 1.41421356
        val rootExpr = MathParser.parse("x^2 - 2")
        val roots = GraphAnalysis.findRoots(rootExpr, 0.0, 3.0, ctx)
        assertEquals(1, roots.size)
        assertEquals(1.41421356, roots[0], 1e-6)

        // Intersection of y = x and y = cos(x) is ~0.739085
        val eqX = MathParser.parse("x")
        val eqCos = MathParser.parse("cos(x)")
        val intersections = GraphAnalysis.findIntersections(eqX, eqCos, -1.0, 2.0, ctx)
        assertEquals(1, intersections.size)
        assertEquals(0.73908513, intersections[0].x, 1e-5)
        assertEquals(0.73908513, intersections[0].y, 1e-5)

        // Minimum of (x - 2)^2 + 1 at x = 2
        val minExpr = MathParser.parse("(x - 2)^2 + 1")
        val extrema = GraphAnalysis.findExtrema(minExpr, -2.0, 6.0, ctx)
        assertEquals(1, extrema.minima.size)
        assertEquals(2.0, extrema.minima[0].x, 1e-5)
        assertEquals(1.0, extrema.minima[0].y, 1e-5)

        // Definite integral of x^2 from 0 to 3 = 9
        val integral = GraphAnalysis.definiteIntegral(xSq, 0.0, 3.0, ctx)
        assertNotNull(integral)
        assertEquals(9.0, integral!!, 1e-6)

        // Linear & quadratic regression
        val lin = RegressionMath.fitLinear(listOf(DataPoint2D(0.0, 1.0), DataPoint2D(2.0, 5.0), DataPoint2D(4.0, 9.0)))!!
        assertEquals(2.0, lin.slope, 1e-9)
        assertEquals(1.0, lin.intercept, 1e-9)
        assertEquals(1.0, lin.rSquared, 1e-9)

        val quad = RegressionMath.fitQuadratic(listOf(DataPoint2D(-1.0, 2.0), DataPoint2D(0.0, 1.0), DataPoint2D(2.0, 5.0)))!!
        assertEquals(1.0, quad.a, 1e-9)
        assertEquals(0.0, quad.b, 1e-9)
        assertEquals(1.0, quad.c, 1e-9)
    }

    @Test
    fun implicitCircleAndAsymptotesAndDomainGapsBehaveSafely() {
        val ctx = EvalContext()
        val vp = GraphViewport(centerX = 0.0, centerY = 0.0, halfSpanX = 5.0, halfSpanY = 5.0)

        // Implicit circle x^2 + y^2 = 4: all marching-squares vertices lie on circle within tight tolerance
        val circle = GraphExpressionCompiler.compile(
            GraphEntry(id = "c", rawText = "x^2 + y^2 = 4", colorArgb = 0xFF22D3EE.toInt())
        ) as CompiledGraphEntry.ImplicitEq
        val segments = GraphSampler.extractImplicitSegments(circle.diffExpr, vp, gridCols = 56, gridRows = 56, ctx = ctx)
        assertTrue("Expected marching squares segments for circle", segments.size > 40)
        for (seg in segments) {
            val err1 = abs(seg.x1 * seg.x1 + seg.y1 * seg.y1 - 4.0)
            val err2 = abs(seg.x2 * seg.x2 + seg.y2 * seg.y2 - 4.0)
            assertTrue("Point 1 off circle: err=$err1", err1 < 0.02)
            assertTrue("Point 2 off circle: err=$err2", err2 < 0.02)
        }

        // tan(x) does not draw across asymptotes pi/2 or 3*pi/2
        val tanExpr = MathParser.parse("tan(x)")
        val tanVp = GraphViewport(centerX = 0.0, centerY = 0.0, halfSpanX = 4.0, halfSpanY = 5.0)
        val tanSegments = GraphSampler.sampleExplicitYSegments(tanExpr, tanVp, baseSamples = 300, ctx = ctx)
        assertTrue("Expected multiple disconnected branches for tan(x)", tanSegments.size >= 3)
        val asymptotes = listOf(-1.5 * PI, -0.5 * PI, 0.5 * PI, 1.5 * PI)
        for (seg in tanSegments) {
            for (i in 0 until seg.size - 1) {
                val x0 = seg[i].x
                val x1 = seg[i + 1].x
                for (a in asymptotes) {
                    assertFalse(
                        "Segment [$x0, $x1] crossed asymptote $a",
                        (x0 < a && x1 > a) || (x1 < a && x0 > a)
                    )
                }
            }
        }

        // Domain errors produce NaN / gaps, never crashes
        val sqrtNode = MathParser.parse("sqrt(x)")
        ctx.x = -1.0
        assertTrue(sqrtNode.eval(ctx).isNaN())
        val invNode = MathParser.parse("1/x")
        ctx.x = 0.0
        assertTrue(invNode.eval(ctx).isNaN())
        val sqrtSegs = GraphSampler.sampleExplicitYSegments(sqrtNode, vp, baseSamples = 120, ctx = ctx)
        assertTrue(sqrtSegs.isNotEmpty())
        assertTrue(sqrtSegs.all { branch -> branch.all { it.x >= 0.0 && it.y.isFinite() } })

        // Zoom clamping stays inside [1e-6, 1e6]
        val zoomedIn = vp.zoomBy(1e-12)
        assertEquals(GraphViewport.MIN_HALF_SPAN, zoomedIn.halfSpanX, 1e-15)
        val zoomedOut = vp.zoomBy(1e12)
        assertEquals(GraphViewport.MAX_HALF_SPAN, zoomedOut.halfSpanX, 1e-6)
    }

    @Test
    fun requiredGraphTypesSlidersTraceAndDegRadWorkAccurately() {
        val color = 0xFF22D3EE.toInt()
        val tanCompiled = GraphExpressionCompiler.compile(GraphEntry("1", "tan(x)", colorArgb = color)) as CompiledGraphEntry.ExplicitY
        val circleCompiled = GraphExpressionCompiler.compile(GraphEntry("2", "x^2 + y^2 = 4", colorArgb = color)) as CompiledGraphEntry.ImplicitEq
        val ineqCompiled = GraphExpressionCompiler.compile(GraphEntry("3", "y > x^2", colorArgb = color)) as CompiledGraphEntry.Inequality
        val sliderCompiled = GraphExpressionCompiler.compile(GraphEntry("4", "y = a*x", colorArgb = color)) as CompiledGraphEntry.ExplicitY

        assertNotNull(ineqCompiled.explicitYBoundary)
        assertEquals(InequalityOp.GT, ineqCompiled.op)
        assertEquals(setOf('a'), GraphExpressionCompiler.collectFreeSliders(listOf(sliderCompiled)))

        val radCtx = EvalContext(angleMode = AngleMode.RADIANS)
        val vp = GraphViewport(centerX = 0.0, centerY = 0.0, halfSpanX = 4.0, halfSpanY = 4.0)

        // Roots of tan(x) in [-4, 4] should be -pi, 0, pi (never asymptotes +/-pi/2)
        val tanRoots = GraphAnalysis.findRoots(tanCompiled.expr, -4.0, 4.0, radCtx)
        assertEquals(3, tanRoots.size)
        assertEquals(-PI, tanRoots[0], 1e-4)
        assertEquals(0.0, tanRoots[1], 1e-4)
        assertEquals(PI, tanRoots[2], 1e-4)

        // Intersection of tan(x) and y = 0.5*x at x = 0 and near x = 4.27478 in [-1, 4.5]
        val lineHalf = MathParser.parse("0.5*x")
        val tanLineX = GraphAnalysis.findIntersections(tanCompiled.expr, lineHalf, -1.0, 4.5, radCtx)
        assertTrue(tanLineX.any { abs(it.x) < 1e-4 && abs(it.y) < 1e-4 })
        assertTrue(tanLineX.any { abs(it.x - 4.27478) < 1e-3 })

        // Slider value affects y = a*x evaluation and trace
        val sliders = DoubleArray(26) { 1.0 }
        sliders[0] = 2.5 // a = 2.5
        val traceLine = GraphAnalysis.traceOnCompiled(sliderCompiled, 2.0, 0.0, vp, sliders, AngleMode.RADIANS)
        assertNotNull(traceLine)
        assertEquals(5.0, traceLine!!.y, 1e-6)

        // Trace on implicit circle x^2 + y^2 = 4 snaps onto circle radius ~2
        val traceCircle = GraphAnalysis.traceOnCompiled(circleCompiled, 1.5, 1.5, vp, sliders, AngleMode.RADIANS)
        assertNotNull(traceCircle)
        val rSq = traceCircle!!.x * traceCircle.x + traceCircle.y * traceCircle.y
        assertEquals(4.0, rSq, 0.08)

        // Degrees vs Radians switch changes tan(45) -> 1.0 in DEG vs 1.6197 in RAD
        val tan45 = MathParser.parse("tan(x)")
        radCtx.x = 45.0
        assertEquals(kotlin.math.tan(45.0), tan45.eval(radCtx), 1e-9)
        val degCtx = EvalContext(angleMode = AngleMode.DEGREES).apply { x = 45.0 }
        assertEquals(1.0, tan45.eval(degCtx), 1e-9)

        // sqrt(-1) and 1/0 produce NaN cleanly without crashing
        val sqrtNeg = MathParser.parse("sqrt(-1)")
        assertTrue(sqrtNeg.eval(radCtx).isNaN())
        val divZero = MathParser.parse("1/0")
        assertTrue(divZero.eval(radCtx).isNaN())
    }
}
