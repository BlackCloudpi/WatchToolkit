package com.watchtoolkit.app.ui.graph

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.watchtoolkit.app.core.ambient.LocalAmbientState
import com.watchtoolkit.app.core.graph.AngleMode
import com.watchtoolkit.app.core.graph.CompiledGraphEntry
import com.watchtoolkit.app.core.graph.DataPoint2D
import com.watchtoolkit.app.core.graph.EvalContext
import com.watchtoolkit.app.core.graph.GraphAnalysis
import com.watchtoolkit.app.core.graph.GraphAnalysisSummary
import com.watchtoolkit.app.core.graph.GraphBitmapRenderer
import com.watchtoolkit.app.core.graph.GraphEntry
import com.watchtoolkit.app.core.graph.GraphExpressionCompiler
import com.watchtoolkit.app.core.graph.GraphStorage
import com.watchtoolkit.app.core.graph.GraphTraceMarker
import com.watchtoolkit.app.core.graph.GraphViewport
import com.watchtoolkit.app.core.graph.RegressionMode
import com.watchtoolkit.app.core.graph.SavedGraphDocument
import com.watchtoolkit.app.ui.components.KeepScreenOnEffect
import com.watchtoolkit.app.ui.components.roundSafeHorizontalPadding
import com.watchtoolkit.app.ui.components.watchRotaryVerticalScroll
import com.watchtoolkit.app.ui.theme.ToolkitPalette
import com.watchtoolkit.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class GraphInteractionMode(val label: String) {
    PAN("Pan"),
    ZOOM("Zoom"),
    TRACE("Trace"),
    SLIDER("Slider")
}

private sealed interface GraphSubView {
    data object Workspace : GraphSubView
    data class KeypadEditor(val slotIndex: Int) : GraphSubView
    data class PointsEditor(val slotIndex: Int) : GraphSubView
    data object Analysis : GraphSubView
    data object Files : GraphSubView
}

private data class RenderTriggerSnapshot(
    val widthPx: Int,
    val heightPx: Int,
    val viewport: GraphViewport,
    val compiled: List<CompiledGraphEntry>,
    val sliderVersion: Long,
    val angleMode: AngleMode,
    val isAmbient: Boolean,
    val traceMarker: GraphTraceMarker?
)

private data class GraphRenderRequest(
    val version: Long,
    val widthPx: Int,
    val heightPx: Int,
    val viewport: GraphViewport,
    val compiled: List<CompiledGraphEntry>,
    val sliders: DoubleArray,
    val angleMode: AngleMode,
    val isAmbient: Boolean,
    val traceMarker: GraphTraceMarker?
)

@Composable
fun GraphCalculatorScreen(
    keepScreenOn: Boolean
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ambientState = LocalAmbientState.current

    var entries by remember { mutableStateOf(GraphPaletteAndTemplates.defaultStarterEntries()) }
    var viewport by remember { mutableStateOf(GraphViewport()) }
    var angleMode by remember { mutableStateOf(AngleMode.RADIANS) }
    var sliders by remember { mutableStateOf(DoubleArray(26) { 1.0 }) }
    var sliderVersion by remember { mutableLongStateOf(0L) }
    var selectedSlotIndex by remember { mutableIntStateOf(0) }
    var activeSliderChar by remember { mutableStateOf<Char?>(null) }
    var interactionMode by remember { mutableStateOf(GraphInteractionMode.PAN) }
    var traceMarker by remember { mutableStateOf<GraphTraceMarker?>(null) }
    var subView by remember { mutableStateOf<GraphSubView>(GraphSubView.Workspace) }

    var canvasSizePx by remember { mutableStateOf(IntSize.Zero) }
    var panOffsetPx by remember { mutableStateOf(Offset.Zero) }
    var bitmapRevision by remember { mutableIntStateOf(0) }
    var isResumed by remember { mutableStateOf(true) }

    val renderer = remember { GraphBitmapRenderer() }
    val renderTriggerFlow = remember { MutableStateFlow<GraphRenderRequest?>(null) }

    val compiled = remember(entries) {
        entries.map { GraphExpressionCompiler.compile(it) }
    }
    val activeSlidersList = remember(compiled) {
        GraphExpressionCompiler.collectFreeSliders(compiled).toList()
    }
    LaunchedEffect(activeSlidersList) {
        if (activeSlidersList.isNotEmpty() && activeSliderChar !in activeSlidersList) {
            activeSliderChar = activeSlidersList.first()
        } else if (activeSlidersList.isEmpty()) {
            activeSliderChar = null
        }
    }

    KeepScreenOnEffect(enabled = keepScreenOn && !ambientState.isAmbient)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isResumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { isResumed = false }
    DisposableEffect(Unit) {
        onDispose { renderer.release() }
    }

    val latestCompiledForFlow by rememberUpdatedState(compiled)
    val latestAmbientForFlow by rememberUpdatedState(ambientState.isAmbient)

    // Queue throttled background renders whenever state changes without invalidating outer composition.
    LaunchedEffect(Unit) {
        var reqVersion = 0L
        snapshotFlow {
            RenderTriggerSnapshot(
                widthPx = canvasSizePx.width,
                heightPx = canvasSizePx.height,
                viewport = viewport,
                compiled = latestCompiledForFlow,
                sliderVersion = sliderVersion,
                angleMode = angleMode,
                isAmbient = latestAmbientForFlow,
                traceMarker = traceMarker
            )
        }.collect { snap ->
            if (snap.widthPx <= 0 || snap.heightPx <= 0) return@collect
            reqVersion++
            renderTriggerFlow.value = GraphRenderRequest(
                version = reqVersion,
                widthPx = snap.widthPx,
                heightPx = snap.heightPx,
                viewport = snap.viewport,
                compiled = snap.compiled,
                sliders = sliders.copyOf(),
                angleMode = snap.angleMode,
                isAmbient = snap.isAmbient,
                traceMarker = snap.traceMarker
            )
        }
    }

    // Condition 3: cancel stale renders, rate-limit slider/crown re-renders to ~30/sec, reuse 1 bitmap.
    LaunchedEffect(isResumed) {
        if (!isResumed) return@LaunchedEffect
        var lastRenderFinishMs = 0L
        renderTriggerFlow
            .filterNotNull()
            .collectLatest { req ->
                val sinceLast = SystemClock.elapsedRealtime() - lastRenderFinishMs
                if (sinceLast in 0L until 33L) {
                    delay(33L - sinceLast)
                }
                val bmp = withContext(Dispatchers.Default) {
                    renderer.render(
                        widthPx = req.widthPx,
                        heightPx = req.heightPx,
                        viewport = req.viewport,
                        compiled = req.compiled,
                        sliders = req.sliders,
                        angleMode = req.angleMode,
                        isAmbient = req.isAmbient,
                        traceMarker = req.traceMarker
                    )
                }
                lastRenderFinishMs = SystemClock.elapsedRealtime()
                if (bmp != null) {
                    bitmapRevision++
                }
            }
    }

    when (val view = subView) {
        is GraphSubView.KeypadEditor -> {
            val slot = entries.getOrNull(view.slotIndex)
            val accent = Color(slot?.colorArgb ?: GraphPaletteAndTemplates.CURVE_COLORS[0])
            GraphKeypadEditorScreen(
                initialText = slot?.rawText ?: "",
                accentColor = accent,
                onDone = { newText, pMin, pMax ->
                    val list = entries.toMutableList()
                    if (newText.isNotEmpty()) {
                        GraphStorage.addExpressionHistory(context, newText)
                        if (view.slotIndex in list.indices) {
                            val existing = list[view.slotIndex]
                            list[view.slotIndex] = existing.copy(
                                rawText = newText,
                                isPointsEntry = false,
                                paramMin = pMin ?: existing.paramMin,
                                paramMax = pMax ?: existing.paramMax
                            )
                        } else if (list.size < 4) {
                            list.add(
                                GraphEntry(
                                    id = "slot_${System.currentTimeMillis()}",
                                    rawText = newText,
                                    visible = true,
                                    colorArgb = GraphPaletteAndTemplates.CURVE_COLORS[list.size % 4],
                                    paramMin = pMin ?: 0.0,
                                    paramMax = pMax ?: (2.0 * kotlin.math.PI)
                                )
                            )
                            selectedSlotIndex = list.lastIndex
                        }
                        entries = list
                    }
                    subView = GraphSubView.Workspace
                },
                onCancel = { subView = GraphSubView.Workspace }
            )
        }

        is GraphSubView.PointsEditor -> {
            val slot = entries.getOrNull(view.slotIndex)
            if (slot != null) {
                PointsTableEditorScreen(
                    entry = slot,
                    onSave = { updated ->
                        val list = entries.toMutableList()
                        list[view.slotIndex] = updated
                        entries = list
                        subView = GraphSubView.Workspace
                    },
                    onBack = { subView = GraphSubView.Workspace }
                )
            } else {
                subView = GraphSubView.Workspace
            }
        }

        GraphSubView.Analysis -> {
            GraphAnalysisScreen(
                compiled = compiled,
                primarySlotIndex = selectedSlotIndex,
                viewport = viewport,
                sliders = sliders,
                angleMode = angleMode,
                onBack = { subView = GraphSubView.Workspace }
            )
        }

        GraphSubView.Files -> {
            GraphFilesScreen(
                currentViewport = viewport,
                currentAngleMode = angleMode,
                currentEntries = entries,
                currentSliders = sliders,
                renderer = renderer,
                onLoadDocument = { doc ->
                    entries = doc.entries.ifEmpty { GraphPaletteAndTemplates.defaultStarterEntries() }
                    viewport = doc.viewport.clamped()
                    angleMode = doc.angleMode
                    val nextSliders = DoubleArray(26) { 1.0 }
                    for ((ch, v) in doc.sliders) {
                        val idx = ch - 'a'
                        if (idx in 0..25 && v.isFinite()) nextSliders[idx] = v
                    }
                    sliders = nextSliders
                    sliderVersion++
                    selectedSlotIndex = 0
                    traceMarker = null
                    subView = GraphSubView.Workspace
                },
                onBack = { subView = GraphSubView.Workspace }
            )
        }

        GraphSubView.Workspace -> {
            val scrollState = rememberScrollState()
            val crownFocus = remember { FocusRequester() }
            var lastRotaryHapticMs by remember { mutableLongStateOf(0L) }
            LaunchedEffect(interactionMode) {
                if (interactionMode == GraphInteractionMode.ZOOM ||
                    interactionMode == GraphInteractionMode.SLIDER
                ) {
                    runCatching { crownFocus.requestFocus() }
                }
            }

            val rootModifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .then(
                    if (interactionMode == GraphInteractionMode.ZOOM ||
                        interactionMode == GraphInteractionMode.SLIDER
                    ) {
                        Modifier
                            .onRotaryScrollEvent { ev ->
                                val delta = ev.verticalScrollPixels
                                if (abs(delta) < 0.01f) return@onRotaryScrollEvent true
                                val now = SystemClock.uptimeMillis()
                                if (now - lastRotaryHapticMs >= 64L) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    lastRotaryHapticMs = now
                                }
                                if (interactionMode == GraphInteractionMode.ZOOM) {
                                    val factor = if (delta > 0f) 0.88 else 1.14
                                    viewport = viewport.zoomBy(factor)
                                } else {
                                    val ch = activeSliderChar
                                    if (ch != null) {
                                        val idx = ch - 'a'
                                        val step = if (delta > 0f) 0.1 else -0.1
                                        sliders[idx] = ((sliders[idx] + step) * 10.0)
                                            .roundToInt() / 10.0
                                        sliders[idx] = sliders[idx].coerceIn(-50.0, 50.0)
                                        sliderVersion++
                                    }
                                }
                                true
                            }
                            .focusRequester(crownFocus)
                            .focusable()
                            .verticalScroll(scrollState)
                    } else {
                        Modifier.watchRotaryVerticalScroll(scrollState)
                    }
                )

            val hPad = roundSafeHorizontalPadding()
            val latestCompiled by rememberUpdatedState(compiled)

            ScreenScaffold(scrollState = scrollState) { _ ->
                Column(
                    modifier = rootModifier.padding(horizontal = hPad, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    GraphStatusHeader(
                        isAmbient = ambientState.isAmbient,
                        interactionMode = interactionMode,
                        traceMarkerProvider = { traceMarker },
                        activeSliderChar = activeSliderChar,
                        sliderValueProvider = { ch -> sliders[ch - 'a'] },
                        sliderVersionProvider = { sliderVersion },
                        halfSpanXProvider = { viewport.halfSpanX },
                        angleMode = angleMode,
                        onToggleAngleMode = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            angleMode = if (angleMode == AngleMode.RADIANS) {
                                AngleMode.DEGREES
                            } else {
                                AngleMode.RADIANS
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    GraphCanvasBox(
                        expressionCount = entries.count { it.visible },
                        renderer = renderer,
                        bitmapRevisionProvider = { bitmapRevision },
                        panOffsetProvider = { panOffsetPx },
                        onSizeChanged = { canvasSizePx = it },
                        modifier = Modifier.pointerInput(interactionMode, canvasSizePx) {
                            var lastTapMs = 0L
                            var lastTapPos = Offset.Zero
                            awaitEachGesture {
                                val first = awaitFirstDown(requireUnconsumed = false)
                                var totalMove = 0f
                                var wasPinch = false

                                if (interactionMode == GraphInteractionMode.TRACE) {
                                    updateTraceAt(
                                        posPx = first.position,
                                        sizePx = canvasSizePx,
                                        viewport = viewport,
                                        compiled = latestCompiled,
                                        selectedSlot = selectedSlotIndex,
                                        sliders = sliders,
                                        angleMode = angleMode
                                    )?.let { traceMarker = it }
                                }

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.count { it.pressed }
                                    if (pressed == 0) break

                                    if (pressed >= 2) {
                                        wasPinch = true
                                        panOffsetPx = Offset.Zero
                                        val zoom = event.calculateZoom()
                                        val centroid = event.calculateCentroid()
                                        if (zoom.isFinite() && abs(zoom - 1f) > 0.005f &&
                                            canvasSizePx.width > 0 && canvasSizePx.height > 0
                                        ) {
                                            val nx = (centroid.x / canvasSizePx.width).toDouble()
                                            val ny = (centroid.y / canvasSizePx.height).toDouble()
                                            viewport = viewport.zoomBy(1.0 / zoom.toDouble(), nx, ny)
                                        }
                                        event.changes.forEach { it.consume() }
                                    } else {
                                        val pan = event.calculatePan()
                                        totalMove += pan.getDistance()
                                        val change = event.changes.firstOrNull()
                                        if (change != null) {
                                            if (interactionMode == GraphInteractionMode.TRACE && totalMove > 4f) {
                                                updateTraceAt(
                                                    posPx = change.position,
                                                    sizePx = canvasSizePx,
                                                    viewport = viewport,
                                                    compiled = latestCompiled,
                                                    selectedSlot = selectedSlotIndex,
                                                    sliders = sliders,
                                                    angleMode = angleMode
                                                )?.let { traceMarker = it }
                                                change.consume()
                                            } else if (!wasPinch && totalMove > 4f) {
                                                panOffsetPx += pan
                                                change.consume()
                                            }
                                        }
                                    }
                                }

                                if (!wasPinch && panOffsetPx != Offset.Zero) {
                                    viewport = viewport.panByPixels(
                                        panOffsetPx.x,
                                        panOffsetPx.y,
                                        canvasSizePx.width,
                                        canvasSizePx.height
                                    )
                                    panOffsetPx = Offset.Zero
                                } else if (!wasPinch && totalMove < 12f) {
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastTapMs < 320L &&
                                        (first.position - lastTapPos).getDistance() < 40f
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewport = fitOrResetViewport(entries)
                                        traceMarker = null
                                        lastTapMs = 0L
                                    } else {
                                        lastTapMs = now
                                        lastTapPos = first.position
                                    }
                                }
                            }
                        }
                    )

                    if (!ambientState.isAmbient) {
                        Spacer(modifier = Modifier.height(6.dp))

                        // 3-control bar under canvas
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val modes = GraphInteractionMode.entries
                                    var nextIdx = (interactionMode.ordinal + 1) % modes.size
                                    if (modes[nextIdx] == GraphInteractionMode.SLIDER && activeSlidersList.isEmpty()) {
                                        nextIdx = (nextIdx + 1) % modes.size
                                    }
                                    interactionMode = modes[nextIdx]
                                    if (interactionMode != GraphInteractionMode.TRACE) {
                                        traceMarker = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ToolkitPalette.CompassAccent,
                                    contentColor = ToolkitPalette.OledBlack
                                ),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = interactionMode.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }

                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val targetIdx = if (entries.size < 4) entries.size else selectedSlotIndex
                                    subView = GraphSubView.KeypadEditor(targetIdx)
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = ToolkitPalette.SurfaceHigh,
                                    contentColor = ToolkitPalette.TextPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = if (entries.size < 4) "+ Expr" else "Edit",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }

                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    subView = GraphSubView.Analysis
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = ToolkitPalette.SurfaceHigh,
                                    contentColor = ToolkitPalette.TextPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "Analyze",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Expression list (up to 4)
                        Text(
                            text = "Expressions (${entries.size}/4)",
                            style = MaterialTheme.typography.labelMedium,
                            color = ToolkitPalette.TextSecondary,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        for ((idx, item) in compiled.withIndex()) {
                            val entry = item.entry
                            val entryColor = Color(entry.colorArgb)
                            val errMsg = (item as? CompiledGraphEntry.ParseError)?.message
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(
                                        if (idx == selectedSlotIndex) ToolkitPalette.SurfaceHigh else ToolkitPalette.Surface
                                    )
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(if (entry.visible) entryColor else ToolkitPalette.OutlineSubtle)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val next = entries.toMutableList()
                                            next[idx] = entry.copy(visible = !entry.visible)
                                            entries = next
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (entry.visible) "On" else "Off",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (entry.visible) Color.Black else ToolkitPalette.TextPrimary
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            selectedSlotIndex = idx
                                            subView = if (entry.isPointsEntry) {
                                                GraphSubView.PointsEditor(idx)
                                            } else {
                                                GraphSubView.KeypadEditor(idx)
                                            }
                                        }
                                ) {
                                    Text(
                                        text = if (entry.isPointsEntry) {
                                            "Table (${entry.points.size} pts, ${entry.regressionMode.label})"
                                        } else {
                                            entry.rawText
                                        },
                                        style = MaterialTheme.typography.bodySmall.tabular(),
                                        color = ToolkitPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (errMsg != null) {
                                        Text(
                                            text = errMsg,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ToolkitPalette.Error,
                                            maxLines = 1
                                        )
                                    }
                                }

                                if (entries.size > 1) {
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val next = entries.toMutableList()
                                            next.removeAt(idx)
                                            entries = next
                                            selectedSlotIndex = selectedSlotIndex.coerceAtMost(next.lastIndex)
                                        },
                                        contentPadding = PaddingValues(0.dp),
                                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    ) {
                                        Text(text = "X", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }

                        // Sliders panel isolated so sliderValue/sliderVersion changes only recompose slider rows
                        if (activeSlidersList.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            GraphSlidersPanel(
                                activeSlidersList = activeSlidersList,
                                activeSliderChar = activeSliderChar,
                                sliderVersionProvider = { sliderVersion },
                                sliderValueProvider = { ch -> sliders[ch - 'a'] },
                                onSelectSlider = { ch ->
                                    activeSliderChar = ch
                                    interactionMode = GraphInteractionMode.SLIDER
                                },
                                onStepSlider = { ch, delta ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val idx = ch - 'a'
                                    sliders[idx] = (((sliders[idx] + delta) * 10.0).roundToInt() / 10.0)
                                        .coerceIn(-50.0, 50.0)
                                    sliderVersion++
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (entries.size < 4) {
                                        val next = entries.toMutableList()
                                        next.add(
                                            GraphEntry(
                                                id = "pts_${System.currentTimeMillis()}",
                                                rawText = "",
                                                visible = true,
                                                colorArgb = GraphPaletteAndTemplates.CURVE_COLORS[next.size % 4],
                                                isPointsEntry = true,
                                                points = listOf(
                                                    DataPoint2D(-2.0, -1.0),
                                                    DataPoint2D(0.0, 1.0),
                                                    DataPoint2D(2.0, 3.0)
                                                ),
                                                regressionMode = RegressionMode.LINEAR
                                            )
                                        )
                                        entries = next
                                        selectedSlotIndex = next.lastIndex
                                        subView = GraphSubView.PointsEditor(next.lastIndex)
                                    } else {
                                        val target = entries.indexOfFirst { it.isPointsEntry }
                                        if (target >= 0) {
                                            subView = GraphSubView.PointsEditor(target)
                                        } else {
                                            Toast.makeText(context, "Max 4 slots used", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Points/Fit", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }

                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    subView = GraphSubView.Files
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Save / PNG", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewport = fitOrResetViewport(entries)
                                traceMarker = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Reset / Fit View", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private fun updateTraceAt(
    posPx: Offset,
    sizePx: IntSize,
    viewport: GraphViewport,
    compiled: List<CompiledGraphEntry>,
    selectedSlot: Int,
    sliders: DoubleArray,
    angleMode: AngleMode
): GraphTraceMarker? {
    if (sizePx.width <= 0 || sizePx.height <= 0) return null
    val wx = viewport.xMin + (posPx.x / sizePx.width.toDouble()) * (viewport.xMax - viewport.xMin)
    val wy = viewport.yMax - (posPx.y / sizePx.height.toDouble()) * (viewport.yMax - viewport.yMin)
    val target = compiled.getOrNull(selectedSlot)?.takeIf { it.entry.visible }
        ?: compiled.firstOrNull { it.entry.visible }
        ?: return null
    return GraphAnalysis.traceOnCompiled(target, wx, wy, viewport, sliders, angleMode)
}

private fun fitOrResetViewport(entries: List<GraphEntry>): GraphViewport {
    val pts = entries.filter { it.visible && it.isPointsEntry }.flatMap { it.points }
    if (pts.size >= 2) {
        val minX = pts.minOf { it.x }
        val maxX = pts.maxOf { it.x }
        val minY = pts.minOf { it.y }
        val maxY = pts.maxOf { it.y }
        val cx = 0.5 * (minX + maxX)
        val cy = 0.5 * (minY + maxY)
        val hx = maxOf(1.0, (maxX - minX) * 0.7)
        val hy = maxOf(1.0, (maxY - minY) * 0.7)
        return GraphViewport(cx, cy, hx, hy).clamped()
    }
    return GraphViewport()
}

@Composable
private fun GraphAnalysisScreen(
    compiled: List<CompiledGraphEntry>,
    primarySlotIndex: Int,
    viewport: GraphViewport,
    sliders: DoubleArray,
    angleMode: AngleMode,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()
    var summary by remember { mutableStateOf<GraphAnalysisSummary?>(null) }
    var x0 by remember { mutableDoubleStateOf(1.0) }
    var intA by remember { mutableDoubleStateOf(0.0) }
    var intB by remember { mutableDoubleStateOf(2.0) }
    var derivVal by remember { mutableStateOf<Double?>(null) }
    var integralVal by remember { mutableStateOf<Double?>(null) }

    val primaryExpr = remember(compiled, primarySlotIndex) {
        (compiled.getOrNull(primarySlotIndex) as? CompiledGraphEntry.ExplicitY)
            ?.takeIf { it.entry.visible }
            ?: compiled.filterIsInstance<CompiledGraphEntry.ExplicitY>().firstOrNull { it.entry.visible }
    }

    LaunchedEffect(compiled, primarySlotIndex, viewport, x0, intA, intB, angleMode) {
        withContext(Dispatchers.Default) {
            summary = GraphAnalysis.analyzeWorkspace(compiled, primarySlotIndex, viewport, sliders, angleMode)
            val expr = primaryExpr?.expr
            if (expr != null) {
                val ctx = EvalContext(sliders = sliders, angleMode = angleMode)
                derivVal = GraphAnalysis.derivativeAt(expr, x0, ctx)
                integralVal = GraphAnalysis.definiteIntegral(expr, intA, intB, ctx)
            } else {
                derivVal = null
                integralVal = null
            }
        }
    }

    ScreenScaffold(scrollState = scrollState) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding(), vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Analysis (Approximate)",
                style = MaterialTheme.typography.titleSmall,
                color = ToolkitPalette.CompassAccent
            )
            if (primaryExpr == null) {
                Text(
                    text = "Select a visible y = f(x) curve for numeric roots, extrema, derivative, and integral.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ToolkitPalette.TextSecondary
                )
            } else {
                Text(
                    text = "Active: ${primaryExpr.entry.rawText}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ToolkitPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val s = summary
                if (s != null) {
                    AnalysisRow("y-intercept", s.yIntercept?.let { fmtNum(it) } ?: "None")
                    AnalysisRow(
                        "Roots",
                        if (s.roots.isEmpty()) "None in view" else s.roots.joinToString(", ") { fmtNum(it) }
                    )
                    AnalysisRow(
                        "Local min",
                        if (s.minima.isEmpty()) "None" else s.minima.joinToString(", ") { "(${fmtNum(it.x)}, ${fmtNum(it.y)})" }
                    )
                    AnalysisRow(
                        "Local max",
                        if (s.maxima.isEmpty()) "None" else s.maxima.joinToString(", ") { "(${fmtNum(it.x)}, ${fmtNum(it.y)})" }
                    )
                    AnalysisRow(
                        "Intersections",
                        if (s.intersections.isEmpty()) "None in view" else s.intersections.joinToString(", ") {
                            "(${fmtNum(it.x)}, ${fmtNum(it.y)})"
                        }
                    )
                }

                // Derivative at x0
                SmallStepper("dy/dx at x0 = ${fmtNum(x0)}", derivVal?.let { fmtNum(it) } ?: "--", { x0 -= 0.5 }, { x0 += 0.5 })
                // Definite integral [a, b]
                SmallStepper("Integral a = ${fmtNum(intA)}", "b = ${fmtNum(intB)}", { intA -= 0.5 }, { intA += 0.5 })
                SmallStepper("Upper b = ${fmtNum(intB)}", integralVal?.let { "Area ~ ${fmtNum(it)}" } ?: "--", { intB -= 0.5 }, { intB += 0.5 })
            }

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Back")
            }
        }
    }
}

@Composable
private fun AnalysisRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(ToolkitPalette.Surface)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = ToolkitPalette.TextSecondary)
        Text(text = value, style = MaterialTheme.typography.bodySmall.tabular(), color = ToolkitPalette.TextPrimary)
    }
}

@Composable
private fun SmallStepper(
    title: String,
    result: String,
    onDec: () -> Unit,
    onInc: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(ToolkitPalette.Surface)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = onDec,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        ) { Text("-") }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = title, style = MaterialTheme.typography.labelSmall.tabular(), color = ToolkitPalette.TextSecondary, maxLines = 1)
            Text(text = result, style = MaterialTheme.typography.bodySmall.tabular(), color = ToolkitPalette.TextPrimary, maxLines = 1)
        }
        OutlinedButton(
            onClick = onInc,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        ) { Text("+") }
    }
}

@Composable
private fun PointsTableEditorScreen(
    entry: GraphEntry,
    onSave: (GraphEntry) -> Unit,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()
    var pts by remember(entry) { mutableStateOf(entry.points) }
    var regMode by remember(entry) { mutableStateOf(entry.regressionMode) }
    var newX by remember { mutableDoubleStateOf(1.0) }
    var newY by remember { mutableDoubleStateOf(2.0) }

    val fitSummary = remember(pts, regMode) {
        when (regMode) {
            RegressionMode.NONE -> "No fit selected"
            RegressionMode.LINEAR -> com.watchtoolkit.app.core.graph.RegressionMath.fitLinear(pts)?.let {
                String.format(Locale.US, "y=%.2fx%+.2f (R2=%.3f)", it.slope, it.intercept, it.rSquared)
            } ?: "Need >= 2 distinct points"
            RegressionMode.QUADRATIC -> com.watchtoolkit.app.core.graph.RegressionMath.fitQuadratic(pts)?.let {
                String.format(Locale.US, "%.2fx2%+.2fx%+.2f (R2=%.3f)", it.a, it.b, it.c, it.rSquared)
            } ?: "Need >= 3 distinct points"
        }
    }

    ScreenScaffold(scrollState = scrollState) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding(), vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Points & Regression", style = MaterialTheme.typography.titleSmall, color = ToolkitPalette.CompassAccent)
            Button(
                onClick = {
                    val modes = RegressionMode.entries
                    regMode = modes[(regMode.ordinal + 1) % modes.size]
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = ToolkitPalette.SurfaceHigh,
                    contentColor = ToolkitPalette.TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Fit: ${regMode.label}")
            }
            Text(text = fitSummary, style = MaterialTheme.typography.bodySmall.tabular(), color = ToolkitPalette.TextSecondary)

            SmallStepper("New x", fmtNum(newX), { newX -= 0.5 }, { newX += 0.5 })
            SmallStepper("New y", fmtNum(newY), { newY -= 0.5 }, { newY += 0.5 })
            Button(
                onClick = {
                    if (pts.size < 16) pts = pts + DataPoint2D(newX, newY)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ToolkitPalette.CompassAccent,
                    contentColor = ToolkitPalette.OledBlack
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Add point")
            }

            for ((idx, pt) in pts.withIndex()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(ToolkitPalette.Surface)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "(${fmtNum(pt.x)}, ${fmtNum(pt.y)})",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = ToolkitPalette.TextPrimary
                    )
                    OutlinedButton(
                        onClick = { pts = pts.toMutableList().apply { removeAt(idx) } },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) { Text("X") }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)) {
                    Text("Back")
                }
                Button(
                    onClick = { onSave(entry.copy(points = pts, regressionMode = regMode, isPointsEntry = true)) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ToolkitPalette.CompassAccent,
                        contentColor = ToolkitPalette.OledBlack
                    ),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                ) { Text("Apply") }
            }
        }
    }
}

@Composable
private fun GraphFilesScreen(
    currentViewport: GraphViewport,
    currentAngleMode: AngleMode,
    currentEntries: List<GraphEntry>,
    currentSliders: DoubleArray,
    renderer: GraphBitmapRenderer,
    onLoadDocument: (SavedGraphDocument) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    var refreshKey by remember { mutableIntStateOf(0) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    val savedDocs = remember(refreshKey) { GraphStorage.listSavedGraphs(context) }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }

    ScreenScaffold(scrollState = scrollState) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ToolkitPalette.OledBlack)
                .watchRotaryVerticalScroll(scrollState)
                .padding(horizontal = roundSafeHorizontalPadding(), vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Graphs & Snapshots", style = MaterialTheme.typography.titleSmall, color = ToolkitPalette.CompassAccent)

            Button(
                onClick = {
                    scope.launch {
                        val sliderMap = buildMap {
                            for (i in 0..25) {
                                if (currentSliders[i] != 1.0) put(('a' + i), currentSliders[i])
                            }
                        }
                        val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        val doc = SavedGraphDocument(
                            id = id,
                            name = currentEntries.firstOrNull()?.rawText?.take(20)?.ifBlank { "Graph $id" } ?: "Graph",
                            savedAtMs = System.currentTimeMillis(),
                            angleMode = currentAngleMode,
                            viewport = currentViewport,
                            entries = currentEntries,
                            sliders = sliderMap
                        )
                        withContext(Dispatchers.IO) { GraphStorage.saveGraph(context, doc) }
                        refreshKey++
                        statusNote = "Saved JSON: ${doc.name}"
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ToolkitPalette.CompassAccent,
                    contentColor = ToolkitPalette.OledBlack
                ),
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Save Graph (JSON)")
            }

            Button(
                onClick = {
                    scope.launch {
                        var savedPath: String? = null
                        withContext(Dispatchers.IO) {
                            renderer.withBitmap { bmp ->
                                savedPath = GraphStorage.exportPngSnapshot(context, bmp).file.name
                            }
                        }
                        statusNote = savedPath?.let { "PNG saved: $it (adb pull exports/)" } ?: "Render graph first"
                    }
                },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = ToolkitPalette.SurfaceHigh,
                    contentColor = ToolkitPalette.TextPrimary
                ),
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Export PNG Snapshot")
            }

            if (statusNote != null) {
                Text(
                    text = statusNote!!,
                    style = MaterialTheme.typography.bodyExtraSmall,
                    color = ToolkitPalette.CompassAccent,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Text(
                text = "Saved (${savedDocs.size})",
                style = MaterialTheme.typography.labelMedium,
                color = ToolkitPalette.TextSecondary
            )

            for (doc in savedDocs) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(ToolkitPalette.Surface)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onLoadDocument(doc) }
                    ) {
                        Text(doc.name, style = MaterialTheme.typography.bodySmall, color = ToolkitPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(dateFmt.format(Date(doc.savedAtMs)), style = MaterialTheme.typography.labelSmall, color = ToolkitPalette.TextSecondary)
                    }
                    OutlinedButton(
                        onClick = {
                            GraphStorage.deleteSavedGraph(context, doc.id)
                            refreshKey++
                        },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    ) { Text("X") }
                }
            }

            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
            ) { Text("Back") }
        }
    }
}

private fun fmtNum(v: Double): String {
    if (!v.isFinite()) return "--"
    val clean = if (abs(v) < 1e-9) 0.0 else v
    return if (abs(clean) >= 1000.0 || (abs(clean) > 0.0 && abs(clean) < 1e-3)) {
        String.format(Locale.US, "%.3e", clean)
    } else {
        String.format(Locale.US, "%.4f", clean).trimEnd('0').trimEnd('.')
    }
}

@Composable
private fun GraphStatusHeader(
    isAmbient: Boolean,
    interactionMode: GraphInteractionMode,
    traceMarkerProvider: () -> GraphTraceMarker?,
    activeSliderChar: Char?,
    sliderValueProvider: (Char) -> Double,
    sliderVersionProvider: () -> Long,
    halfSpanXProvider: () -> Double,
    angleMode: AngleMode,
    onToggleAngleMode: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        GraphStatusLabel(
            isAmbient = isAmbient,
            interactionMode = interactionMode,
            traceMarkerProvider = traceMarkerProvider,
            activeSliderChar = activeSliderChar,
            sliderValueProvider = sliderValueProvider,
            sliderVersionProvider = sliderVersionProvider,
            halfSpanXProvider = halfSpanXProvider,
            modifier = Modifier.weight(1f)
        )
        if (!isAmbient) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 32.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(ToolkitPalette.SurfaceHigh)
                    .clickable(onClick = onToggleAngleMode)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = angleMode.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = ToolkitPalette.TextPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun GraphStatusLabel(
    isAmbient: Boolean,
    interactionMode: GraphInteractionMode,
    traceMarkerProvider: () -> GraphTraceMarker?,
    activeSliderChar: Char?,
    sliderValueProvider: (Char) -> Double,
    sliderVersionProvider: () -> Long,
    halfSpanXProvider: () -> Double,
    modifier: Modifier = Modifier
) {
    val headerText = when {
        isAmbient -> "Ambient"
        interactionMode == GraphInteractionMode.TRACE -> {
            val traceMarker = traceMarkerProvider()
            if (traceMarker != null) {
                String.format(Locale.US, "Approx (%.2f, %.2f)", traceMarker.x, traceMarker.y)
            } else {
                "Pan / Pinch (2x tap reset)"
            }
        }
        interactionMode == GraphInteractionMode.SLIDER && activeSliderChar != null -> {
            @Suppress("UNUSED_VARIABLE")
            val ver = sliderVersionProvider()
            String.format(
                Locale.US,
                "%c = %.1f (Crown)",
                activeSliderChar,
                sliderValueProvider(activeSliderChar)
            )
        }
        interactionMode == GraphInteractionMode.ZOOM -> {
            String.format(Locale.US, "Zoom +/-%.2g (Crown)", halfSpanXProvider())
        }
        else -> "Pan / Pinch (2x tap reset)"
    }
    Text(
        text = headerText,
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = if (isAmbient) Color.White else ToolkitPalette.CompassAccent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun GraphSlidersPanel(
    activeSlidersList: List<Char>,
    activeSliderChar: Char?,
    sliderVersionProvider: () -> Long,
    sliderValueProvider: (Char) -> Double,
    onSelectSlider: (Char) -> Unit,
    onStepSlider: (Char, Double) -> Unit
) {
    @Suppress("UNUSED_VARIABLE")
    val sVer = sliderVersionProvider()
    Text(
        text = "Sliders (tap to pick for Crown)",
        style = MaterialTheme.typography.labelSmall,
        color = ToolkitPalette.TextSecondary,
        modifier = Modifier.fillMaxWidth()
    )
    for (ch in activeSlidersList) {
        val valNow = sliderValueProvider(ch)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clip(MaterialTheme.shapes.large)
                .background(
                    if (ch == activeSliderChar) ToolkitPalette.SurfaceHigh else ToolkitPalette.Surface
                )
                .clickable { onSelectSlider(ch) }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { onStepSlider(ch, -0.5) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Text("-")
            }
            Text(
                text = String.format(Locale.US, "%c = %.1f", ch, valNow),
                style = MaterialTheme.typography.titleSmall.tabular(),
                color = if (ch == activeSliderChar) ToolkitPalette.CompassAccent else ToolkitPalette.TextPrimary
            )
            OutlinedButton(
                onClick = { onStepSlider(ch, 0.5) },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            ) {
                Text("+")
            }
        }
    }
}

@Composable
private fun GraphCanvasBox(
    expressionCount: Int,
    renderer: GraphBitmapRenderer,
    bitmapRevisionProvider: () -> Int,
    panOffsetProvider: () -> Offset,
    onSizeChanged: (IntSize) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(114.dp)
            .clip(MaterialTheme.shapes.large)
            .clipToBounds()
            .background(Color.Black)
            .onSizeChanged(onSizeChanged)
            .semantics {
                contentDescription = "Graph canvas showing $expressionCount expressions"
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val off = panOffsetProvider()
                    translationX = off.x
                    translationY = off.y
                }
        ) {
            @Suppress("UNUSED_VARIABLE")
            val rev = bitmapRevisionProvider()
            renderer.withBitmap { bmp ->
                drawIntoCanvas { c ->
                    c.nativeCanvas.drawBitmap(bmp, 0f, 0f, null)
                }
            }
        }
    }
}
