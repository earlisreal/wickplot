package io.github.earlisreal.wickplot

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

// Shared layout metrics so the composable's pointer math and the renderer agree on the plot rect.
private val PRICE_AXIS_INSET = 4.dp
private val BOTTOM_AXIS_DP = 22.dp
private val TOP_PAD_DP = 8.dp

// Target vertical gap between horizontal price gridlines; the actual line count adapts to plot height.
private val PRICE_GRID_SPACING_DP = 56.dp

// Trade-diamond fill opacity.
private const val MARKER_ALPHA = 0.8f

/**
 * Draws the whole candlestick chart (grid, volume, candles, axes, trade diamonds, crosshair, legend)
 * onto a [DrawScope]. This is the single source of truth for the visual: the live
 * [CandlestickCanvasChart] composable calls it inside a `Canvas {}`, and an offscreen Skia surface can
 * call it directly for screenshot/export — so what a headless render produces is exactly what the app
 * shows.
 */
fun DrawScope.drawCandlestickChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    viewport: ChartViewport,
    colors: ChartColors,
    textMeasurer: TextMeasurer,
    title: String,
    crosshair: Offset? = null,
    overlays: List<LineOverlay> = emptyList(),
    intraday: Boolean = false,
    crosshairTimeFormatter: ((LocalDateTime) -> String)? = null,
) = drawCandlestickChart(
    bars, markers, viewport, colors, textMeasurer, title, crosshair, overlays, intraday,
    backgroundBands = emptyList(),
    crosshairTimeFormatter = crosshairTimeFormatter,
)

/** Draws the chart with [backgroundBands] clipped to the visible plot. */
fun DrawScope.drawCandlestickChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    viewport: ChartViewport,
    colors: ChartColors,
    textMeasurer: TextMeasurer,
    title: String,
    crosshair: Offset? = null,
    overlays: List<LineOverlay> = emptyList(),
    intraday: Boolean = false,
    backgroundBands: List<BackgroundBand>,
    crosshairTimeFormatter: ((LocalDateTime) -> String)? = null,
) = drawCandlestickChart(
    bars, markers, viewport, colors, textMeasurer, title, crosshair, overlays, intraday, backgroundBands,
    crosshairTimeFormatter, appearance = ChartAppearance(),
)

/** Draws the chart with host-selected drawing options. */
fun DrawScope.drawCandlestickChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    viewport: ChartViewport,
    colors: ChartColors,
    textMeasurer: TextMeasurer,
    title: String,
    crosshair: Offset? = null,
    overlays: List<LineOverlay> = emptyList(),
    intraday: Boolean = false,
    backgroundBands: List<BackgroundBand> = emptyList(),
    crosshairTimeFormatter: ((LocalDateTime) -> String)? = null,
    appearance: ChartAppearance,
) {
    val layout = layoutCandlestickChart(
        size, viewport, markers, bars, appearance, textMeasurer,
        reserveCrosshairPrice = crosshair != null,
    )
    drawCandlestickChart(
        bars, markers, viewport, colors, textMeasurer, title, crosshair, overlays, intraday,
        backgroundBands, crosshairTimeFormatter, appearance, layout,
    )
}

internal fun DrawScope.drawCandlestickChart(
    bars: List<Candle>,
    markers: List<PriceMarker>,
    viewport: ChartViewport,
    colors: ChartColors,
    textMeasurer: TextMeasurer,
    title: String,
    crosshair: Offset?,
    overlays: List<LineOverlay>,
    intraday: Boolean,
    backgroundBands: List<BackgroundBand>,
    crosshairTimeFormatter: ((LocalDateTime) -> String)?,
    appearance: ChartAppearance,
    layout: CandlestickChartLayout,
) {
    drawRect(colors.background, size = size)
    if (bars.isEmpty() || viewport.visibleBars <= 0) return

    val plotLeft = 0f
    val plotWidth = layout.plotWidth
    val plotTop = layout.top
    val plotHeight = layout.priceHeight
    val plotBottom = layout.bottom
    val start = viewport.startIndex
    val end = (start + viewport.visibleBars).coerceAtMost(bars.size)
    val slot = viewport.slotWidth(plotWidth)
    val separateVolumeWidth = if (appearance.compactCandles) floor(slot * 0.72f).coerceAtLeast(1f)
        else (slot * 0.7f).coerceAtLeast(1f)
    val bodyW = if (appearance.compactCandles) compactCandleBodyWidth(slot, density).toFloat() else separateVolumeWidth
    // Leave a pixel between volume bars while letting them show past the candle body.
    val volumeBarWidth = if (appearance.overlapVolume) maxOf(separateVolumeWidth, floor(slot) - 1f)
        else separateVolumeWidth
    val wickW = if (appearance.compactCandles) compactCandleWickWidth(density).toFloat()
        else (slot * 0.12f).coerceIn(1f, 3f)
    val priceViewport = layout.priceViewport
    fun priceY(price: Double) = priceViewport.priceToY(price, plotTop, plotHeight)
    fun candleCenter(index: Int): Float {
        val center = viewport.xCenter(index, plotLeft, plotWidth)
        if (!appearance.compactCandles || slot < 1f) return center
        return if (wickW.toInt() % 2 == 0) round(center) else floor(center) + 0.5f
    }
    for (band in backgroundBands) {
        val first = maxOf(band.startIndex, start)
        val endExclusive = minOf(band.endIndexExclusive, end)
        if (first < endExclusive) {
            val left = (first - start) * slot
            val right = ((endExclusive - start) * slot).coerceAtMost(plotWidth)
            drawRect(
                band.color,
                topLeft = Offset(plotLeft + left, plotTop),
                size = Size(right - left, layout.height),
            )
        }
    }
    val crosshairBar = crosshair
        ?.takeIf { it.x in plotLeft..plotWidth }
        ?.let { viewport.barIndexAt(it.x, plotLeft, plotWidth) }
        ?.takeIf { it in bars.indices }
    val resolvedCrosshairTimeFormatter = crosshairTimeFormatter ?: defaultCrosshairTimeFormatter(bars)

    val axisStyle = layout.axisStyle.copy(color = colors.axisText)
    val dateTagStyle = TextStyle(color = colors.background, fontSize = axisStyle.fontSize)
    val priceTagY = if (crosshair != null && crosshairBar != null &&
        (layout.priceBottom == plotBottom || crosshair.y <= layout.priceBottom)) {
        crosshair.y.coerceIn(plotTop, layout.priceBottom)
    } else null
    val priceTag = priceTagY?.let {
        textMeasurer.measure(fmt2(priceViewport.yToPrice(it, plotTop, plotHeight)), layout.priceTagStyle)
    }?.takeIf(layout::fitsPriceLabel)
    val priceTagHeight = (priceTag?.size?.height ?: 0) + 4.dp.toPx()

    // ── Price grid + right-axis labels (TradingView-style "nice" round steps) ──
    for ((price, label) in layout.priceLabels) {
        val y = priceY(price)
        drawLine(colors.grid, Offset(plotLeft, y), Offset(plotLeft + plotWidth, y), strokeWidth = 1f)
        if (!layout.fitsPriceLabel(label)) continue
        if (appearance.adaptiveTimeAxis && priceTag != null &&
            abs(y - priceTagY) < (label.size.height + priceTagHeight) / 2f
        ) continue
        drawText(
            label,
            color = colors.axisText,
            topLeft = Offset(size.width - label.size.width - layout.axisInset, y - label.size.height / 2f),
        )
    }
    drawLine(colors.axisLine, Offset(plotLeft + plotWidth, plotTop), Offset(plotLeft + plotWidth, plotBottom), strokeWidth = 1f)

    // ── Vertical grid (background; bars shared with the time-axis labels below) ──
    val tickIndices = if (appearance.adaptiveTimeAxis) {
        val labelWidth = textMeasurer.measure(
            if (intraday && appearance.timeAxisSeconds) "00:00:00" else "00-00", axisStyle,
        ).size.width + 14.dp.toPx()
        spacedTimeTicks(bars, start, end, ceil(labelWidth / slot).toInt(), intraday)
    } else {
        (0..4).map { start + (end - 1 - start) * it / 4 }
            .filter { it in start until end }.distinct()
    }
    for (idx in tickIndices) {
        val x = candleCenter(idx)
        drawLine(colors.grid, Offset(x, plotTop), Offset(x, plotBottom), strokeWidth = 1f)
    }

    // ── Volume (bottom band, semi-transparent, drawn under the candles) ──
    for (i in start until end) {
        val b = bars[i]
        val x = candleCenter(i)
        val left = (x - volumeBarWidth / 2f).coerceAtLeast(plotLeft)
        val right = (x + volumeBarWidth / 2f).coerceAtMost(plotWidth)
        val h = viewport.volumeToHeight(b.volume, layout.volumeHeight)
        val col = (if (b.close >= b.open) colors.up else colors.down)
            .copy(alpha = if (appearance.overlapVolume || appearance.reservedVolumeFraction > 0f) 0.5f else 0.35f)
        drawRect(col, topLeft = Offset(left, plotBottom - h), size = Size(right - left, h))
    }

    // ── Candles ──
    for (i in start until end) {
        val b = bars[i]
        val x = candleCenter(i)
        val left = (x - bodyW / 2f).coerceAtLeast(plotLeft)
        val right = (x + bodyW / 2f).coerceAtMost(plotWidth)
        val col = if (b.close >= b.open) colors.up else colors.down
        drawLine(
            col,
            Offset(x, priceY(b.high)),
            Offset(x, priceY(b.low)),
            strokeWidth = wickW,
        )
        val top = priceY(maxOf(b.open, b.close))
        val bot = priceY(minOf(b.open, b.close))
        drawRect(col, topLeft = Offset(left, top), size = Size(right - left, (bot - top).coerceAtLeast(1f)))
    }

    // ── Line overlays (clipped to the plot so they never paint over the axis) ──
    if (overlays.isNotEmpty()) {
        clipRect(left = plotLeft, top = plotTop, right = plotLeft + plotWidth, bottom = layout.priceBottom) {
            for (overlay in overlays) {
                val col = overlay.color ?: colors.overlay
                var prev: LinePoint? = null
                for (p in overlay.points) {
                    val a = prev
                    if (a != null && (a.barIndex in start until end || p.barIndex in start until end)) {
                        drawLine(
                            col,
                            Offset(candleCenter(a.barIndex), priceY(a.value)),
                            Offset(candleCenter(p.barIndex), priceY(p.value)),
                            strokeWidth = overlay.strokeWidth,
                        )
                    }
                    prev = p
                }
            }
        }
    }

    // ── Time axis labels (aligned with the vertical grid; HH:MM intraday, MM-DD daily/weekly) ──
    val dateTagPadX = 4.dp.toPx()
    val dateTagPadY = 2.dp.toPx()
    val axisLabelY = plotBottom + 3.dp.toPx()

    // ── Cursor date tag (aligned with the snapped crosshair candle) ──
    val dateTagRange = if (crosshairBar != null) {
        val x = candleCenter(crosshairBar)
        val rawText = resolvedCrosshairTimeFormatter(bars[crosshairBar].timestamp).replace('\n', ' ')
        val maxTextWidth = (plotWidth - dateTagPadX * 2f).toInt().coerceAtLeast(1)
        val text = fitSingleLine(rawText, textMeasurer, dateTagStyle, maxTextWidth)
        val layout = textMeasurer.measure(text, dateTagStyle)
        val tagW = (layout.size.width + dateTagPadX * 2f).coerceAtMost(plotWidth)
        val tagH = layout.size.height + dateTagPadY * 2f
        val maxTagX = (plotLeft + plotWidth - tagW).coerceAtLeast(plotLeft)
        val tagX = (x - tagW / 2f).coerceIn(plotLeft, maxTagX)
        val tagY = axisLabelY - dateTagPadY
        drawRect(
            colors.crosshair,
            topLeft = Offset(tagX, tagY),
            size = Size(tagW, tagH),
        )
        clipRect(left = tagX, top = tagY, right = tagX + tagW, bottom = tagY + tagH) {
            drawText(layout, topLeft = Offset(tagX + dateTagPadX, tagY + dateTagPadY))
        }
        tagX..(tagX + tagW)
    } else null

    for (idx in tickIndices) {
        val x = candleCenter(idx)
        val layout = textMeasurer.measure(timeLabel(bars[idx].timestamp, intraday, appearance.timeAxisSeconds), axisStyle)
        if (layout.size.width > plotWidth) continue
        val lx = (x - layout.size.width / 2f).coerceIn(0f, plotWidth - layout.size.width)
        if (dateTagRange != null && lx < dateTagRange.endInclusive && lx + layout.size.width > dateTagRange.start) continue
        drawText(layout, topLeft = Offset(lx, axisLabelY))
    }

    // ── Trade markers (exact-price diamonds) ──
    val r = 6.dp.toPx()
    for (mk in markers) {
        if (mk.barIndex !in start until end || !mk.price.isFinite()) continue
        val x = candleCenter(mk.barIndex)
        val y = priceY(mk.price)
        val path = Path().apply {
            moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close()
        }
        drawPath(path, (if (mk.isBuy) colors.buyMarker else colors.sellMarker).copy(alpha = MARKER_ALPHA))
        if (appearance.showMarkerOutline) {
            drawPath(path, Color(0x8C000000), style = Stroke(width = 1f))
        }
    }

    // ── Crosshair + price tag (vertical snaps to the nearest bar; the price line floats with the cursor) ──
    if (crosshair != null && crosshairBar != null) {
        val x = candleCenter(crosshairBar)
        val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
        drawLine(colors.crosshair, Offset(x, plotTop), Offset(x, plotBottom), strokeWidth = 1f, pathEffect = dash)
        if (priceTagY != null && priceTag != null) {
            drawLine(colors.crosshair, Offset(plotLeft, priceTagY), Offset(plotLeft + plotWidth, priceTagY), strokeWidth = 1f, pathEffect = dash)
            drawRect(colors.crosshair, topLeft = Offset(plotLeft + plotWidth, priceTagY - priceTagHeight / 2f), size = Size(layout.rightAxis, priceTagHeight))
            drawText(
                priceTag,
                color = colors.background,
                topLeft = Offset(size.width - priceTag.size.width - layout.axisInset, priceTagY - priceTag.size.height / 2f),
            )
        }
    }

    val legendEntries = crosshairBar?.let { overlayLegendEntries(overlays, it) } ?: emptyList()
    drawLegend(textMeasurer, colors, title, crosshairBar?.let { bars.getOrNull(it) }, legendEntries)
}

private fun DrawScope.drawLegend(
    tm: TextMeasurer,
    colors: ChartColors,
    title: String,
    bar: Candle?,
    overlayEntries: List<Pair<LineOverlay, Double>>,
) {
    val titleStyle = TextStyle(color = colors.legendText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val lineStyle = TextStyle(color = colors.legendText, fontSize = 11.sp)
    val lines = buildList {
        add(tm.measure(title, titleStyle))
        if (bar != null) {
            val col = if (bar.close >= bar.open) colors.up else colors.down
            add(tm.measure("O ${fmt2(bar.open)}  H ${fmt2(bar.high)}  L ${fmt2(bar.low)}  C ${fmt2(bar.close)}", lineStyle.copy(color = col)))
            add(tm.measure("Vol ${compactVol(bar.volume)}", lineStyle))
        }
        for ((overlay, value) in overlayEntries) {
            add(tm.measure("${overlay.label} ${fmt2(value)}", lineStyle.copy(color = overlay.color ?: colors.overlay)))
        }
    }
    val pad = 8.dp.toPx()
    val gap = 2.dp.toPx()
    val boxW = lines.maxOf { it.size.width } + pad * 2
    val boxH = lines.sumOf { it.size.height } + pad * 2 + gap * (lines.size - 1)
    drawRoundRect(colors.legendBg, topLeft = Offset(pad, pad), size = Size(boxW, boxH), cornerRadius = CornerRadius(6.dp.toPx()))
    var y = pad * 2
    for (layout in lines) {
        drawText(layout, topLeft = Offset(pad * 2, y))
        y += layout.size.height + gap
    }
}

internal fun defaultCrosshairTimeFormatter(bars: List<Candle>): (LocalDateTime) -> String {
    val includeTime = bars.any {
        val timestamp = it.timestamp
        timestamp.hour != 0 || timestamp.minute != 0 || timestamp.second != 0 || timestamp.nanosecond != 0
    }
    val includeSeconds = bars.any { it.timestamp.second != 0 || it.timestamp.nanosecond != 0 }
    return { ts ->
        val weekday = WEEKDAY_NAMES[ts.date.dayOfWeek.ordinal]
        val month = MONTH_NAMES[ts.month.ordinal]
        val time = if (includeTime) {
            val seconds = if (includeSeconds) ":${pad2(ts.second)}" else ""
            " ${pad2(ts.hour)}:${pad2(ts.minute)}$seconds"
        } else ""
        "$weekday, $month ${ts.day}, ${ts.year}$time"
    }
}

internal fun defaultCrosshairTimeLabel(bars: List<Candle>, ts: LocalDateTime): String =
    defaultCrosshairTimeFormatter(bars)(ts)

private val WEEKDAY_NAMES = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTH_NAMES = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

private fun fitSingleLine(text: String, tm: TextMeasurer, style: TextStyle, maxWidth: Int): String {
    if (tm.measure(text, style).size.width <= maxWidth) return text
    for (end in text.length downTo 1) {
        val candidate = text.take(end) + "…"
        if (tm.measure(candidate, style).size.width <= maxWidth) return candidate
    }
    return "…"
}

private fun timeLabel(ts: LocalDateTime, intraday: Boolean, seconds: Boolean): String {
    if (!intraday) return ts.date.toString().substring(5)
    val minutes = "${pad2(ts.hour)}:${pad2(ts.minute)}"
    return if (seconds) "$minutes:${pad2(ts.second)}" else minutes
}

internal class CandlestickChartLayout(
    size: Size,
    density: Density,
    appearance: ChartAppearance,
    val priceViewport: ChartViewport,
    textMeasurer: TextMeasurer,
    reserveCrosshairPrice: Boolean,
) {
    val top = with(density) { TOP_PAD_DP.toPx() }
    val height = with(density) { (size.height - BOTTOM_AXIS_DP.toPx() - top).coerceAtLeast(1f) }
    val bottom = top + height
    val volumeHeight = height * when {
        appearance.overlapVolume -> 0.25f
        appearance.reservedVolumeFraction > 0f -> appearance.reservedVolumeFraction
        else -> 0.18f
    }
    val priceHeight = if (appearance.overlapVolume) height else height * (1f - appearance.reservedVolumeFraction)
    val priceBottom = top + priceHeight

    val axisStyle = TextStyle(fontSize = if (appearance.adaptiveTimeAxis) 11.sp else 10.sp)
    // Equal-width digits make the longest possible cursor label measurable from the price bounds.
    val priceTagStyle = axisStyle.copy(fontFamily = FontFamily.Monospace)
    val axisInset = with(density) { PRICE_AXIS_INSET.toPx() }
    private val priceTarget = with(density) {
        (priceHeight / PRICE_GRID_SPACING_DP.toPx()).toInt().coerceIn(2, 8)
    }
    val priceLabels: List<Pair<Double, TextLayoutResult>> =
        priceGrid(priceViewport.priceLow, priceViewport.priceHigh, priceTarget).let { grid ->
            val decimals = axisDecimals(grid.step)
            grid.values.map { price -> price to textMeasurer.measure(fmt(price, decimals), axisStyle) }
        }

    private val cursorLabelWidth = if (reserveCrosshairPrice) {
        listOf(top, priceBottom).maxOf { y ->
            val price = priceViewport.yToPrice(y, top, priceHeight)
            textMeasurer.measure(fmt2(price), priceTagStyle).size.width
        }
    } else 0
    val rightAxis = (maxOf(priceLabels.maxOf { it.second.size.width }, cursorLabelWidth) + 2 * axisInset)
        .coerceAtMost((size.width - 1f).coerceAtLeast(0f))
    val plotWidth = (size.width - rightAxis).coerceAtLeast(1f)

    fun fitsPriceLabel(label: TextLayoutResult): Boolean = label.size.width + 2 * axisInset <= rightAxis
}

internal fun Density.layoutCandlestickChart(
    size: Size,
    viewport: ChartViewport,
    markers: List<PriceMarker>,
    bars: List<Candle>,
    appearance: ChartAppearance,
    textMeasurer: TextMeasurer,
    reserveCrosshairPrice: Boolean,
): CandlestickChartLayout {
    val priceViewport = when {
        appearance.overlapVolume && bars.isNotEmpty() -> {
            val visible = ChartViewport.fit(bars, BarWindow(viewport.startIndex, viewport.visibleBars), padFraction = 0.0)
            val fitted = visible.includingFills(markers, bars.size, padFraction = 0.0)
            // Eight percent of the final price region on each side of the visible candle and fill range.
            val pad = (fitted.priceHigh - fitted.priceLow) * (0.08 / 0.84)
            fitted.copy(priceLow = fitted.priceLow - pad, priceHigh = fitted.priceHigh + pad)
        }
        appearance.reservedVolumeFraction > 0f -> viewport.includingFills(markers, bars.size)
        else -> viewport
    }
    return CandlestickChartLayout(size, this, appearance, priceViewport, textMeasurer, reserveCrosshairPrice)
}

private fun ChartViewport.includingFills(
    markers: List<PriceMarker>,
    barCount: Int,
    padFraction: Double = 0.06,
): ChartViewport {
    val end = (startIndex + visibleBars).coerceAtMost(barCount)
    var low = priceLow
    var high = priceHigh
    for (marker in markers) {
        if (marker.barIndex !in startIndex until end || !marker.price.isFinite()) continue
        low = minOf(low, marker.price)
        high = maxOf(high, marker.price)
    }
    if (low == priceLow && high == priceHigh) return this
    val pad = (high - low) * padFraction
    return copy(
        priceLow = if (low < priceLow) low - pad else low,
        priceHigh = if (high > priceHigh) high + pad else high,
    )
}

internal fun spacedTimeTicks(
    bars: List<Candle>,
    start: Int,
    end: Int,
    minSpacing: Int,
    intraday: Boolean,
): List<Int> {
    val ticks = mutableListOf<Int>()
    val candidates = (start until end).sortedByDescending { index ->
        val timestamp = bars[index].timestamp
        when {
            index > 0 && timestamp.month != bars[index - 1].timestamp.month -> 4
            intraday && timestamp.second == 0 && timestamp.minute == 0 -> 3
            intraday && timestamp.second == 0 && timestamp.minute % 5 == 0 -> 2
            intraday && timestamp.second == 0 -> 1
            else -> 0
        }
    }
    // Leave extra room at the edges, where labels have to move inward to fit.
    val spacing = (minSpacing * 1.5).toInt().coerceAtLeast(1)
    for (candidate in candidates) {
        if (ticks.none { abs(it - candidate) < spacing }) ticks.add(candidate)
    }
    return ticks.sorted()
}

private fun pad2(n: Int): String = n.toString().padStart(2, '0')

// ── kotlinx-common number formatting (no String.format in commonMain) ──

private fun fmt2(v: Double): String = fmt(v, 2)

/** Fixed-decimal formatting (no String.format in commonMain); [decimals] <= 0 rounds to a whole number. */
private fun fmt(v: Double, decimals: Int): String {
    if (decimals <= 0) return round(v).toLong().toString()
    var factor = 1L
    repeat(decimals) { factor *= 10 }
    val scaled = round(abs(v) * factor).toLong()
    val frac = (scaled % factor).toString().padStart(decimals, '0')
    return (if (v < 0) "-" else "") + "${scaled / factor}.$frac"
}

private fun compactVol(v: Long): String = when {
    v >= 1_000_000_000 -> "${fmt1(v / 1e9)}B"
    v >= 1_000_000 -> "${fmt1(v / 1e6)}M"
    v >= 1_000 -> "${fmt1(v / 1e3)}K"
    else -> v.toString()
}

private fun fmt1(v: Double): String {
    val scaled = round(v * 10).toLong()
    return "${scaled / 10}.${scaled % 10}"
}
