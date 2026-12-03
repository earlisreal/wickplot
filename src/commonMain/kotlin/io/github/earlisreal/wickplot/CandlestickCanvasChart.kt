package io.github.earlisreal.wickplot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlinx.datetime.LocalDateTime

/**
 * Native Compose-[Canvas] candlestick chart. Interaction: drag to pan, scroll to zoom
 * (cursor-anchored), hover for the crosshair + OHLCV legend. All drawing goes through
 * [drawCandlestickChart]; state here is just the visible [BarWindow] and the hovered bar. Interaction
 * uses the common `awaitPointerEventScope` API (not the desktop-only `onPointerEvent`) so the
 * composable stays in commonMain and works on every Compose Multiplatform target.
 */
@Composable
fun CandlestickCanvasChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    title: String,
    modifier: Modifier = Modifier,
    colors: ChartColors = ChartColors.Light,
    overlays: List<LineOverlay> = emptyList(),
    intraday: Boolean = false,
    initialWindow: BarWindow = BarWindow.initial(bars.size),
    crosshairTimeFormatter: ((LocalDateTime) -> String)? = null,
) = CandlestickCanvasChart(
    bars, markers, title, modifier, colors, overlays, intraday, initialWindow,
    backgroundBands = emptyList(),
    crosshairTimeFormatter = crosshairTimeFormatter,
)

/** Native candlestick chart with [backgroundBands] painted below the grid and series. */
@Composable
fun CandlestickCanvasChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    title: String,
    modifier: Modifier = Modifier,
    colors: ChartColors = ChartColors.Light,
    overlays: List<LineOverlay> = emptyList(),
    intraday: Boolean = false,
    initialWindow: BarWindow = BarWindow.initial(bars.size),
    backgroundBands: List<BackgroundBand>,
    crosshairTimeFormatter: ((LocalDateTime) -> String)? = null,
) = CandlestickCanvasChart(
    bars, markers, title, modifier, colors, overlays, intraday, initialWindow, backgroundBands,
    crosshairTimeFormatter, appearance = ChartAppearance(),
)

/** Native chart with host-selected drawing options. */
@Composable
fun CandlestickCanvasChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    title: String,
    modifier: Modifier = Modifier,
    colors: ChartColors = ChartColors.Light,
    overlays: List<LineOverlay> = emptyList(),
    intraday: Boolean = false,
    initialWindow: BarWindow = BarWindow.initial(bars.size),
    backgroundBands: List<BackgroundBand> = emptyList(),
    crosshairTimeFormatter: ((LocalDateTime) -> String)? = null,
    appearance: ChartAppearance,
) {
    val textMeasurer = rememberTextMeasurer()
    val defaultTimeFormatter = remember(bars) { defaultCrosshairTimeFormatter(bars) }
    var window by remember(bars) { mutableStateOf(initialWindow) }
    var crosshair by remember(bars) { mutableStateOf<Offset?>(null) }

    val density = LocalDensity.current
    var chartSize by remember { mutableStateOf(IntSize.Zero) }
    val viewport by remember(bars) { derivedStateOf { ChartViewport.fit(bars, window) } }
    val layout by remember(bars, markers, appearance, density, textMeasurer) {
        derivedStateOf {
            density.layoutCandlestickChart(
                chartSize.toSize(), viewport, markers, bars.size, appearance, textMeasurer,
                reserveCrosshairPrice = true,
            )
        }
    }

    Canvas(
        modifier = modifier
            .onSizeChanged { chartSize = it }
            .pointerInput(bars, markers, appearance, density, textMeasurer) {
                var panRemainder = 0f
                detectDragGestures(
                    onDragStart = { panRemainder = 0f },
                ) { change, drag ->
                    change.consume()
                    val plotWidth = layout.plotWidth
                    val slot = plotWidth / window.visibleBars.coerceAtLeast(1)
                    val (deltaBars, remainder) = accumulatePan(panRemainder, drag.x, slot)
                    panRemainder = remainder
                    if (deltaBars != 0) window = window.pan(deltaBars, bars.size)
                }
            }
            .pointerInput(bars, markers, appearance, density, textMeasurer) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Scroll -> {
                                val change = event.changes.first()
                                val focus = (change.position.x / layout.plotWidth).coerceIn(0f, 1f).toDouble()
                                val factor = if (change.scrollDelta.y > 0f) 1.15 else 0.87 // scroll down = zoom out
                                window = window.zoom(factor, focus, bars.size)
                                change.consume()
                            }
                            PointerEventType.Move -> {
                                val pos = event.changes.first().position
                                crosshair = if (bars.isNotEmpty() && pos.x in 0f..layout.plotWidth) pos else null
                            }
                            PointerEventType.Exit -> crosshair = null
                        }
                    }
                }
            },
    ) {
        drawCandlestickChart(
            bars,
            markers,
            viewport,
            colors,
            textMeasurer,
            title,
            crosshair,
            overlays,
            intraday,
            backgroundBands = backgroundBands,
            crosshairTimeFormatter = crosshairTimeFormatter ?: defaultTimeFormatter,
            appearance = appearance,
            layout = layout,
        )
    }
}
