package com.watchtoolkit.app.core.graph

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

enum class AngleMode(val label: String) {
    RADIANS("RAD"),
    DEGREES("DEG")
}

object GraphSliderRules {
    val RESERVED_IDENTIFIERS = setOf("x", "y", "t", "e", "pi", "theta")

    fun isSliderLetterAllowed(letter: Char, isPolarMode: Boolean): Boolean {
        val lower = letter.lowercaseChar()
        if (lower !in 'a'..'z') return false
        if (lower == 'x' || lower == 'y' || lower == 't' || lower == 'e') return false
        if (isPolarMode && lower == 'r') return false
        return true
    }

    fun availableSliderLetters(isPolarMode: Boolean): List<Char> =
        ('a'..'z').filter { isSliderLetterAllowed(it, isPolarMode) }

    fun collectFreeSliders(node: MathNode, isPolarMode: Boolean): Set<Char> {
        val out = LinkedHashSet<Char>()
        collectInto(node, isPolarMode, out)
        return out
    }

    private fun collectInto(node: MathNode, isPolarMode: Boolean, out: MutableSet<Char>) {
        when (node) {
            is MathNode.SliderNode -> {
                if (isSliderLetterAllowed(node.letter, isPolarMode)) {
                    out.add(node.letter)
                }
            }
            is MathNode.UnaryNode -> collectInto(node.child, isPolarMode, out)
            is MathNode.PostfixFactorialNode -> collectInto(node.child, isPolarMode, out)
            is MathNode.BinaryNode -> {
                collectInto(node.left, isPolarMode, out)
                collectInto(node.right, isPolarMode, out)
            }
            is MathNode.CallNode -> {
                for (arg in node.args) {
                    collectInto(arg, isPolarMode, out)
                }
            }
            is MathNode.NumberNode,
            is MathNode.ConstantNode,
            is MathNode.VariableNode -> Unit
        }
    }
}

enum class BinaryOp {
    ADD, SUB, MUL, DIV, POW
}

enum class BuiltinVar {
    X, Y, T, THETA
}

enum class BuiltinConst(val value: Double) {
    PI_CONST(PI),
    E_CONST(kotlin.math.E)
}

enum class MathFunc(val arityMin: Int, val arityMax: Int) {
    SIN(1, 1),
    COS(1, 1),
    TAN(1, 1),
    ASIN(1, 1),
    ACOS(1, 1),
    ATAN(1, 1),
    SINH(1, 1),
    COSH(1, 1),
    TANH(1, 1),
    SQRT(1, 1),
    CBRT(1, 1),
    ABS(1, 1),
    LN(1, 1),
    LOG(1, 2),
    EXP(1, 1),
    FLOOR(1, 1),
    CEIL(1, 1),
    ROUND(1, 1),
    SIGN(1, 1),
    MIN(2, 8),
    MAX(2, 8),
    NCR(2, 2),
    NPR(2, 2),
    FACTORIAL(1, 1);

    companion object {
        private val lookup = entries.associateBy { it.name.lowercase() }
        fun fromName(name: String): MathFunc? = when (name.lowercase()) {
            "ncr" -> NCR
            "npr" -> NPR
            else -> lookup[name.lowercase()]
        }
    }
}

class EvalContext(
    var x: Double = 0.0,
    var y: Double = 0.0,
    var t: Double = 0.0,
    var theta: Double = 0.0,
    val sliders: DoubleArray = DoubleArray(26) { 1.0 },
    var angleMode: AngleMode = AngleMode.RADIANS,
    var maxOps: Int = 500_000,
    var deadlineNs: Long = Long.MAX_VALUE
) {
    var opCount: Int = 0
    var timedOut: Boolean = false

    fun resetBudget(maxOps: Int = 500_000, timeoutMs: Long = 350L) {
        this.opCount = 0
        this.timedOut = false
        this.maxOps = maxOps
        this.deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
    }

    fun step(): Boolean {
        if (timedOut) return false
        opCount++
        if (opCount > maxOps || ((opCount and 1023) == 0 && System.nanoTime() > deadlineNs)) {
            timedOut = true
            return false
        }
        return true
    }
}

sealed interface MathNode {
    fun eval(ctx: EvalContext): Double

    data class NumberNode(val value: Double) : MathNode {
        override fun eval(ctx: EvalContext): Double = value
    }

    data class ConstantNode(val constant: BuiltinConst) : MathNode {
        override fun eval(ctx: EvalContext): Double = constant.value
    }

    data class VariableNode(val variable: BuiltinVar) : MathNode {
        override fun eval(ctx: EvalContext): Double = when (variable) {
            BuiltinVar.X -> ctx.x
            BuiltinVar.Y -> ctx.y
            BuiltinVar.T -> ctx.t
            BuiltinVar.THETA -> ctx.theta
        }
    }

    data class SliderNode(val letter: Char) : MathNode {
        private val index = (letter.lowercaseChar() - 'a').coerceIn(0, 25)
        override fun eval(ctx: EvalContext): Double = ctx.sliders[index]
    }

    data class UnaryNode(val negate: Boolean, val child: MathNode) : MathNode {
        override fun eval(ctx: EvalContext): Double {
            if (!ctx.step()) return Double.NaN
            val v = child.eval(ctx)
            return if (negate) -v else v
        }
    }

    data class PostfixFactorialNode(val child: MathNode) : MathNode {
        override fun eval(ctx: EvalContext): Double {
            if (!ctx.step()) return Double.NaN
            return MathFunctions.factorial(child.eval(ctx))
        }
    }

    data class BinaryNode(val op: BinaryOp, val left: MathNode, val right: MathNode) : MathNode {
        override fun eval(ctx: EvalContext): Double {
            if (!ctx.step()) return Double.NaN
            val a = left.eval(ctx)
            if (!a.isFinite()) return Double.NaN
            val b = right.eval(ctx)
            if (!b.isFinite()) return Double.NaN
            val res = when (op) {
                BinaryOp.ADD -> a + b
                BinaryOp.SUB -> a - b
                BinaryOp.MUL -> a * b
                BinaryOp.DIV -> if (b == 0.0) Double.NaN else a / b
                BinaryOp.POW -> MathFunctions.safePow(a, b)
            }
            return if (res.isFinite()) res else Double.NaN
        }
    }

    data class CallNode(val func: MathFunc, val args: List<MathNode>) : MathNode {
        override fun eval(ctx: EvalContext): Double {
            if (!ctx.step()) return Double.NaN
            val a = args[0].eval(ctx)
            if (!a.isFinite()) return Double.NaN
            val res = when (func) {
                MathFunc.SIN -> sin(toRad(a, ctx.angleMode))
                MathFunc.COS -> cos(toRad(a, ctx.angleMode))
                MathFunc.TAN -> {
                    val rad = toRad(a, ctx.angleMode)
                    val c = cos(rad)
                    if (abs(c) < 1e-12) Double.NaN else tan(rad)
                }
                MathFunc.ASIN -> if (a < -1.0 || a > 1.0) Double.NaN else fromRad(asin(a), ctx.angleMode)
                MathFunc.ACOS -> if (a < -1.0 || a > 1.0) Double.NaN else fromRad(acos(a), ctx.angleMode)
                MathFunc.ATAN -> fromRad(atan(a), ctx.angleMode)
                MathFunc.SINH -> sinh(a)
                MathFunc.COSH -> cosh(a)
                MathFunc.TANH -> tanh(a)
                MathFunc.SQRT -> if (a < 0.0) Double.NaN else sqrt(a)
                MathFunc.CBRT -> cbrt(a)
                MathFunc.ABS -> abs(a)
                MathFunc.LN -> if (a <= 0.0) Double.NaN else ln(a)
                MathFunc.LOG -> {
                    if (args.size == 1) {
                        if (a <= 0.0) Double.NaN else log10(a)
                    } else {
                        val base = args[1].eval(ctx)
                        if (a <= 0.0 || !base.isFinite() || base <= 0.0 || base == 1.0) {
                            Double.NaN
                        } else {
                            ln(a) / ln(base)
                        }
                    }
                }
                MathFunc.EXP -> exp(a)
                MathFunc.FLOOR -> floor(a)
                MathFunc.CEIL -> ceil(a)
                MathFunc.ROUND -> round(a)
                MathFunc.SIGN -> sign(a)
                MathFunc.MIN -> {
                    var best = a
                    for (i in 1 until args.size) {
                        val v = args[i].eval(ctx)
                        if (!v.isFinite()) return Double.NaN
                        best = min(best, v)
                    }
                    best
                }
                MathFunc.MAX -> {
                    var best = a
                    for (i in 1 until args.size) {
                        val v = args[i].eval(ctx)
                        if (!v.isFinite()) return Double.NaN
                        best = max(best, v)
                    }
                    best
                }
                MathFunc.NCR -> {
                    val b = args[1].eval(ctx)
                    MathFunctions.nCr(a, b)
                }
                MathFunc.NPR -> {
                    val b = args[1].eval(ctx)
                    MathFunctions.nPr(a, b)
                }
                MathFunc.FACTORIAL -> MathFunctions.factorial(a)
            }
            return if (res.isFinite()) res else Double.NaN
        }

        private fun toRad(angle: Double, mode: AngleMode): Double =
            if (mode == AngleMode.DEGREES) angle * (PI / 180.0) else angle

        private fun fromRad(rad: Double, mode: AngleMode): Double =
            if (mode == AngleMode.DEGREES) rad * (180.0 / PI) else rad
    }
}

object MathFunctions {
    fun safePow(base: Double, exponent: Double): Double {
        if (!base.isFinite() || !exponent.isFinite()) return Double.NaN
        if (base == 0.0) {
            return when {
                exponent > 0.0 -> 0.0
                exponent == 0.0 -> 1.0
                else -> Double.NaN
            }
        }
        if (base < 0.0) {
            val rounded = round(exponent)
            if (abs(exponent - rounded) > 1e-9) {
                return Double.NaN
            }
        }
        val out = base.pow(exponent)
        return if (out.isFinite()) out else Double.NaN
    }

    fun factorial(x: Double): Double {
        if (!x.isFinite() || x < -1e-9) return Double.NaN
        val n = round(x)
        if (abs(x - n) > 1e-9 || n > 170.0) return Double.NaN
        val ni = n.toInt()
        var prod = 1.0
        for (i in 2..ni) {
            prod *= i.toDouble()
        }
        return if (prod.isFinite()) prod else Double.NaN
    }

    fun nCr(nVal: Double, rVal: Double): Double {
        if (!nVal.isFinite() || !rVal.isFinite()) return Double.NaN
        val nRound = round(nVal)
        val rRound = round(rVal)
        if (abs(nVal - nRound) > 1e-9 || abs(rVal - rRound) > 1e-9) return Double.NaN
        val n = nRound.toLong()
        val r = rRound.toLong()
        if (n < 0 || r < 0 || r > n || n > 1000) return Double.NaN
        val k = min(r, n - r)
        var res = 1.0
        for (i in 1L..k) {
            res = res * (n - k + i).toDouble() / i.toDouble()
            if (!res.isFinite()) return Double.NaN
        }
        return round(res)
    }

    fun nPr(nVal: Double, rVal: Double): Double {
        if (!nVal.isFinite() || !rVal.isFinite()) return Double.NaN
        val nRound = round(nVal)
        val rRound = round(rVal)
        if (abs(nVal - nRound) > 1e-9 || abs(rVal - rRound) > 1e-9) return Double.NaN
        val n = nRound.toLong()
        val r = rRound.toLong()
        if (n < 0 || r < 0 || r > n || n > 170) return Double.NaN
        var res = 1.0
        for (i in 0L until r) {
            res *= (n - i).toDouble()
            if (!res.isFinite()) return Double.NaN
        }
        return res
    }
}
