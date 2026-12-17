package com.watchtoolkit.app.ui.graph

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.core.graph.CompiledGraphEntry
import com.watchtoolkit.app.core.graph.GraphEntry
import com.watchtoolkit.app.core.graph.GraphExpressionCompiler
import com.watchtoolkit.app.core.graph.GraphSliderRules
import com.watchtoolkit.app.core.graph.GraphStorage
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular

private enum class EditorTab {
    CORE_KEYS,
    FUNCTIONS_AND_SLIDERS,
    TEMPLATES,
    HISTORY
}

@Composable
fun GraphKeypadEditorScreen(
    initialText: String,
    accentColor: Color,
    onDone: (String, Double?, Double?) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scrollState = rememberScrollState()

    var text by remember(initialText) { mutableStateOf(initialText) }
    var cursor by remember(initialText) { mutableIntStateOf(initialText.length) }
    var tab by remember { mutableStateOf(EditorTab.CORE_KEYS) }
    var pendingParamMin by remember { mutableStateOf<Double?>(null) }
    var pendingParamMax by remember { mutableStateOf<Double?>(null) }

    val history = remember { GraphStorage.loadHistory(context) }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val mapped = GraphPaletteAndTemplates.spokenToMathExpression(spoken)
                text = mapped.take(160)
                cursor = text.length
            }
        }
    }

    val compiledPreview = remember(text) {
        GraphExpressionCompiler.compile(
            GraphEntry(id = "preview", rawText = text, colorArgb = 0xFF22D3EE.toInt())
        )
    }
    val isPolar = text.trimStart().startsWith("r=", ignoreCase = true) ||
        text.trimStart().startsWith("r =", ignoreCase = true)
    val allowedSliders = remember(isPolar) { GraphSliderRules.availableSliderLetters(isPolar) }

    val statusText: Pair<String, Color> = when (compiledPreview) {
        is CompiledGraphEntry.ExplicitY -> "y = f(x)" to accentColor
        is CompiledGraphEntry.ExplicitX -> "x = f(y)" to accentColor
        is CompiledGraphEntry.ImplicitEq -> "Implicit equation" to accentColor
        is CompiledGraphEntry.Inequality -> "Inequality ${compiledPreview.op.symbol}" to accentColor
        is CompiledGraphEntry.Parametric -> "Parametric (x(t), y(t))" to accentColor
        is CompiledGraphEntry.Polar -> "Polar r = f(theta)" to accentColor
        is CompiledGraphEntry.PointsTable -> "Points" to accentColor
        is CompiledGraphEntry.ParseError -> compiledPreview.message to ToolkitPalette.Error
    }

    fun insertToken(tok: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val safeCursor = cursor.coerceIn(0, text.length)
        val next = text.substring(0, safeCursor) + tok + text.substring(safeCursor)
        if (next.length <= 160) {
            text = next
            cursor = safeCursor + tok.length
        }
    }

    fun backspace() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val safeCursor = cursor.coerceIn(0, text.length)
        if (safeCursor > 0) {
            text = text.removeRange(safeCursor - 1, safeCursor)
            cursor = safeCursor - 1
        }
    }

    fun clearAll() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        text = ""
        cursor = 0
        pendingParamMin = null
        pendingParamMax = null
    }

    ScreenScaffold(scrollState = scrollState) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding(), vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Formula bar with clear cursor '|'
            val safeCursor = cursor.coerceIn(0, text.length)
            val displayWithCursor = text.substring(0, safeCursor) + "|" + text.substring(safeCursor)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(ToolkitPalette.Surface)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (text.isEmpty()) "|" else displayWithCursor,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    color = ToolkitPalette.TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = statusText.first,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusText.second,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Cursor & edit bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                KeyBtn("<", Modifier.weight(1f)) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    cursor = (cursor - 1).coerceAtLeast(0)
                }
                KeyBtn(">", Modifier.weight(1f)) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    cursor = (cursor + 1).coerceAtMost(text.length)
                }
                KeyBtn("Del", Modifier.weight(1f)) { backspace() }
                KeyBtn("Clr", Modifier.weight(1f)) { clearAll() }
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onDone(text.trim(), pendingParamMin, pendingParamMax)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(text = "Done", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }

            // Page / Tab selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TabChip("123", tab == EditorTab.CORE_KEYS, accentColor, Modifier.weight(1f)) {
                    tab = EditorTab.CORE_KEYS
                }
                TabChip("f(x)", tab == EditorTab.FUNCTIONS_AND_SLIDERS, accentColor, Modifier.weight(1f)) {
                    tab = EditorTab.FUNCTIONS_AND_SLIDERS
                }
                TabChip("Tpl", tab == EditorTab.TEMPLATES, accentColor, Modifier.weight(1f)) {
                    tab = EditorTab.TEMPLATES
                }
                TabChip("Hist", tab == EditorTab.HISTORY, accentColor, Modifier.weight(1f)) {
                    tab = EditorTab.HISTORY
                }
            }

            when (tab) {
                EditorTab.CORE_KEYS -> {
                    val rows = listOf(
                        listOf("7", "8", "9", "/", "("),
                        listOf("4", "5", "6", "*", ")"),
                        listOf("1", "2", "3", "-", "^"),
                        listOf("0", ".", "x", "+", "="),
                        listOf("y", "t", "theta", ",", "pi")
                    )
                    for (row in rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            for (key in row) {
                                KeyBtn(key, Modifier.weight(1f)) { insertToken(key) }
                            }
                        }
                    }
                }

                EditorTab.FUNCTIONS_AND_SLIDERS -> {
                    val fnRows = listOf(
                        listOf("sin(", "cos(", "tan("),
                        listOf("asin(", "acos(", "atan("),
                        listOf("sinh(", "cosh(", "tanh("),
                        listOf("sqrt(", "cbrt(", "abs("),
                        listOf("ln(", "log(", "exp("),
                        listOf("floor(", "ceil(", "round("),
                        listOf("sign(", "min(", "max("),
                        listOf("nCr(", "nPr("),
                        listOf("factorial(", "!"),
                        listOf("<", "<=", ">", ">="),
                        listOf("pi", "e", "theta", "t")
                    )
                    for (row in fnRows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            for (fn in row) {
                                KeyBtn(fn, Modifier.weight(1f)) { insertToken(fn) }
                            }
                        }
                    }
                    Text(
                        text = if (isPolar) {
                            "Free sliders (x, y, t, e, r reserved)"
                        } else {
                            "Free sliders (x, y, t, e reserved)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = ToolkitPalette.TextSecondary
                    )
                    for (chunk in allowedSliders.chunked(5)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            for (letter in chunk) {
                                KeyBtn(letter.toString(), Modifier.weight(1f)) {
                                    insertToken(letter.toString())
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(
                                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                )
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak math expression")
                            }
                            if (intent.resolveActivity(context.packageManager) != null) {
                                runCatching { voiceLauncher.launch(intent) }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "Voice input unavailable",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            } else {
                                Toast.makeText(
                                    context,
                                    "System speech recognizer unavailable",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Voice (may need internet via system recognizer)",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2
                        )
                    }
                }

                EditorTab.TEMPLATES -> {
                    for (tpl in GraphPaletteAndTemplates.TEMPLATES) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                text = tpl.expression
                                cursor = text.length
                                pendingParamMin = tpl.paramMin
                                pendingParamMax = tpl.paramMax
                                tab = EditorTab.CORE_KEYS
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = ToolkitPalette.Surface,
                                contentColor = ToolkitPalette.TextPrimary,
                                secondaryContentColor = ToolkitPalette.TextSecondary
                            ),
                            secondaryLabel = {
                                Text(text = "${tpl.expression} (${tpl.subtitle})", maxLines = 1)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(text = tpl.title, maxLines = 1)
                        }
                    }
                }

                EditorTab.HISTORY -> {
                    if (history.isEmpty()) {
                        Text(
                            text = "No recent expressions yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ToolkitPalette.TextSecondary
                        )
                    } else {
                        for (item in history) {
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    text = item
                                    cursor = text.length
                                    tab = EditorTab.CORE_KEYS
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = ToolkitPalette.Surface,
                                    contentColor = ToolkitPalette.TextPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(text = item, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text(text = "Cancel", maxLines = 1)
            }
        }
    }
}

@Composable
private fun KeyBtn(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = ToolkitPalette.SurfaceHigh,
            contentColor = ToolkitPalette.TextPrimary
        ),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
        modifier = modifier.defaultMinSize(minHeight = 48.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabular(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) accent else ToolkitPalette.Surface,
            contentColor = if (selected) ToolkitPalette.OledBlack else ToolkitPalette.TextPrimary
        ),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
        modifier = modifier.defaultMinSize(minHeight = 48.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
