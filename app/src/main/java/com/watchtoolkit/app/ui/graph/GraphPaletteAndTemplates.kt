package com.watchtoolkit.app.ui.graph

import com.watchtoolkit.app.core.graph.GraphEntry
import kotlin.math.PI

data class GraphTemplate(
    val title: String,
    val subtitle: String,
    val expression: String,
    val paramMin: Double = 0.0,
    val paramMax: Double = 2.0 * PI
)

object GraphPaletteAndTemplates {
    // Verified >= 7.5:1 WCAG AA contrast on OLED black (#000000).
    val CURVE_COLORS = intArrayOf(
        0xFF22D3EE.toInt(), // Cyan 11.62:1
        0xFFFBBF24.toInt(), // Amber 12.58:1
        0xFF4ADE80.toInt(), // Green 12.05:1
        0xFFF87171.toInt()  // Rose 7.59:1
    )

    val TEMPLATES = listOf(
        GraphTemplate("Line", "Slope-intercept", "y = a*x + b"),
        GraphTemplate("Parabola", "Quadratic", "y = x^2 - 2"),
        GraphTemplate("Sine", "Wave", "y = a*sin(x)"),
        GraphTemplate("Circle", "Implicit x^2 + y^2 = 4", "x^2 + y^2 = 4"),
        GraphTemplate("Ellipse", "Implicit", "x^2/9 + y^2/4 = 1"),
        GraphTemplate("Hyperbola", "Implicit", "x^2 - y^2 = 1"),
        GraphTemplate("Spiral", "Polar r = 0.3*theta", "r = 0.3*theta", paramMin = 0.0, paramMax = 6.0 * PI),
        GraphTemplate("Parametric", "Lissajous", "(2*sin(2*t), 2*sin(3*t))", paramMin = 0.0, paramMax = 2.0 * PI)
    )

    fun defaultStarterEntries(): List<GraphEntry> = listOf(
        GraphEntry(
            id = "slot_0",
            rawText = "y = sin(x)",
            visible = true,
            colorArgb = CURVE_COLORS[0]
        ),
        GraphEntry(
            id = "slot_1",
            rawText = "y = 0.5*x",
            visible = true,
            colorArgb = CURVE_COLORS[1]
        )
    )

    fun spokenToMathExpression(spoken: String): String {
        var s = spoken.lowercase().trim()
        val replacements = listOf(
            " equals " to " = ",
            " equal to " to " = ",
            " greater than or equal to " to " >= ",
            " less than or equal to " to " <= ",
            " greater than " to " > ",
            " less than " to " < ",
            " squared" to "^2",
            " cubed" to "^3",
            " to the power of " to "^",
            " power " to "^",
            " square root of " to "sqrt(",
            " cube root of " to "cbrt(",
            " absolute value of " to "abs(",
            " natural log of " to "ln(",
            " sine of " to "sin(",
            " sine " to "sin(",
            " cosine of " to "cos(",
            " cosine " to "cos(",
            " tangent of " to "tan(",
            " tangent " to "tan(",
            " plus " to " + ",
            " minus " to " - ",
            " times " to "*",
            " multiplied by " to "*",
            " divided by " to "/",
            " over " to "/",
            " theta" to "theta",
            " pi" to "pi"
        )
        for ((k, v) in replacements) {
            s = s.replace(k, v)
        }
        val openCount = s.count { it == '(' }
        val closeCount = s.count { it == ')' }
        if (openCount > closeCount) {
            s += ")".repeat(openCount - closeCount)
        }
        return s.replace(Regex("\\s+"), " ").trim()
    }
}
