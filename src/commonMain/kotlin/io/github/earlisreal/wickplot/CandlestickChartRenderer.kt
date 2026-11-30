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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.LocalDateTime
import kotlin.math.abs
import kotlin.math.round

// Shared layout metrics so the composable's pointer math and the renderer agree on the plot rect.
internal val RIGHT_AXIS_DP = 56.dp
internal val BOTTOM_AXIS_DP = 22.dp
internal val TOP_PAD_DP = 8.dp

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
) {
    drawRect(colors.background, size = size)
    if (bars.isEmpty() || viewport.visibleBars <= 0) return

    val rightAxis = RIGHT_AXIS_DP.toPx()
    val bottomAxis = BOTTOM_AXIS_DP.toPx()
    val topPad = TOP_PAD_DP.toPx()
    val plotLeft = 0f
    val plotWidth = (size.width - rightAxis).coerceAtLeast(1f)
    val plotTop = topPad
    val plotHeight = (size.height - bottomAxis - topPad).coerceAtLeast(1f)
    val plotBottom = plotTop + plotHeight
    val volumeHeight = plotHeight * 0.18f
    val start = viewport.startIndex
    val end = (start + viewport.visibleBars).coerceAtMost(bars.size)
    val slot = viewport.slotWidth(plotWidth)
    for (band in backgroundBands) {
        val first = maxOf(band.startIndex, start)
        val endExclusive = minOf(band.endIndexExclusive, end)
        if (first < endExclusive) {
            val left = (first - start) * slot
            val right = ((endExclusive - start) * slot).coerceAtMost(plotWidth)
            drawRect(
                band.color,
                topLeft = Offset(plotLeft + left, plotTop),
                size = Size(right - left, plotHeight),
            )
        }
    }
    val crosshairBar = crosshair
        ?.let { viewport.barIndexAt(it.x, plotLeft, plotWidth) }
        ?.takeIf { it in bars.indices }
    val resolvedCrosshairTimeFormatter = crosshairTimeFormatter ?: defaultCrosshairTimeFormatter(bars)

    val axisStyle = TextStyle(color = colors.axisText, fontSize = 10.sp)

    // ── Price grid + right-axis labels (TradingView-style "nice" round steps) ──
    val priceTarget = (plotHeight / PRICE_GRID_SPACING_DP.toPx()).toInt().coerceIn(2, 8)
    val grid = priceGrid(viewport.priceLow, viewport.priceHigh, priceTarget)
    val priceDecimals = axisDecimals(grid.step)
    for (price in grid.values) {
        val y = viewport.priceToY(price, plotTop, plotHeight)
        drawLine(colors.grid, Offset(plotLeft, y), Offset(plotLeft + plotWidth, y), strokeWidth = 1f)
        val layout = textMeasurer.measure(fmt(price, priceDecimals), axisStyle)
        drawText(layout, topLeft = Offset(size.width - layout.size.width - 4.dp.toPx(), y - layout.size.height / 2f))
    }
    drawLine(colors.axisLine, Offset(plotLeft + plotWidth, plotTop), Offset(plotLeft + plotWidth, plotBottom), strokeWidth = 1f)

    val bodyW = (slot * 0.7f).coerceAtLeast(1f)
    val wickW = (slot * 0.12f).coerceIn(1f, 3f)

    // ── Vertical grid (background; bars shared with the time-axis labels below) ──
    val timeTickCount = 4
    val tickIndices = (0..timeTickCount)
        .map { start + (end - 1 - start) * it / timeTickCount }
        .filter { it in start until end }
        .distinct()
    for (idx in tickIndices) {
        val x = viewport.xCenter(idx, plotLeft, plotWidth)
        drawLine(colors.grid, Offset(x, plotTop), Offset(x, plotBottom), strokeWidth = 1f)
    }

    // ── Volume (bottom band, semi-transparent, drawn under the candles) ──
    for (i in start until end) {
        val b = bars[i]
        val x = viewport.xCenter(i, plotLeft, plotWidth)
        val h = viewport.volumeToHeight(b.volume, volumeHeight)
        val col = (if (b.close >= b.open) colors.up else colors.down).copy(alpha = 0.35f)
        drawRect(col, topLeft = Offset(x - bodyW / 2f, plotBottom - h), size = Size(bodyW, h))
    }

    // ── Candles ──
    for (i in start until end) {
        val b = bars[i]
        val x = viewport.xCenter(i, plotLeft, plotWidth)
        val col = if (b.close >= b.open) colors.up else colors.down
        drawLine(
            col,
            Offset(x, viewport.priceToY(b.high, plotTop, plotHeight)),
            Offset(x, viewport.priceToY(b.low, plotTop, plotHeight)),
            strokeWidth = wickW,
        )
        val top = viewport.priceToY(maxOf(b.open, b.close), plotTop, plotHeight)
        val bot = viewport.priceToY(minOf(b.open, b.close), plotTop, plotHeight)
        drawRect(col, topLeft = Offset(x - bodyW / 2f, top), size = Size(bodyW, (bot - top).coerceAtLeast(1f)))
    }

    // ── Line overlays (clipped to the plot so they never paint over the axis) ──
    if (overlays.isNotEmpty()) {
        clipRect(left = plotLeft, top = plotTop, right = plotLeft + plotWidth, bottom = plotBottom) {
            for (overlay in overlays) {
                val col = overlay.color ?: colors.overlay
                var prev: LinePoint? = null
                for (p in overlay.points) {
                    val a = prev
                    if (a != null && (a.barIndex in start until end || p.barIndex in start until end)) {
                        drawLine(
                            col,
                            Offset(viewport.xCenter(a.barIndex, plotLeft, plotWidth), viewport.priceToY(a.value, plotTop, plotHeight)),
                            Offset(viewport.xCenter(p.barIndex, plotLeft, plotWidth), viewport.priceToY(p.value, plotTop, plotHeight)),
                            strokeWidth = overlay.strokeWidth,
                        )
                    }
                    prev = p
                }
            }
        }
    }

    // ── Time axis labels (aligned with the vertical grid; HH:MM intraday, MM-DD daily/weekly) ──
    val dateTagStyle = TextStyle(color = colors.background, fontSize = 10.sp)
    val dateTagPadX = 4.dp.toPx()
    val dateTagPadY = 2.dp.toPx()
    val axisLabelY = plotBottom + 3.dp.toPx()
    for (idx in tickIndices) {
        val x = viewport.xCenter(idx, plotLeft, plotWidth)
        val layout = textMeasurer.measure(timeLabel(bars[idx].timestamp, intraday), axisStyle)
        val lx = (x - layout.size.width / 2f).coerceIn(0f, plotWidth - layout.size.width)
        drawText(layout, topLeft = Offset(lx, axisLabelY))
    }

    // ── Cursor date tag (aligned with the snapped crosshair candle) ──
    if (crosshairBar != null) {
        val x = viewport.xCenter(crosshairBar, plotLeft, plotWidth)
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
    }

    // ── Trade markers (exact-price diamonds) ──
    val r = 6.dp.toPx()
    for (mk in markers) {
        if (mk.barIndex !in start until end) continue
        val x = viewport.xCenter(mk.barIndex, plotLeft, plotWidth)
        val y = viewport.priceToY(mk.price, plotTop, plotHeight)
        val path = Path().apply {
            moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close()
        }
        drawPath(path, (if (mk.isBuy) colors.buyMarker else colors.sellMarker).copy(alpha = MARKER_ALPHA))
        drawPath(path, Color(0x8C000000), style = Stroke(width = 1f))
    }

    // ── Crosshair + price tag (vertical snaps to the nearest bar; the price line floats with the cursor) ──
    if (crosshair != null && crosshairBar != null) {
        val x = viewport.xCenter(crosshairBar, plotLeft, plotWidth)
        val y = crosshair.y.coerceIn(plotTop, plotBottom)
        val price = viewport.yToPrice(y, plotTop, plotHeight)
        val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
        drawLine(colors.crosshair, Offset(x, plotTop), Offset(x, plotBottom), strokeWidth = 1f, pathEffect = dash)
        drawLine(colors.crosshair, Offset(plotLeft, y), Offset(plotLeft + plotWidth, y), strokeWidth = 1f, pathEffect = dash)
        val tagStyle = TextStyle(color = colors.background, fontSize = 10.sp)
        val tag = textMeasurer.measure(fmt2(price), tagStyle)
        val tagH = tag.size.height + 4.dp.toPx()
        drawRect(colors.crosshair, topLeft = Offset(plotLeft + plotWidth, y - tagH / 2f), size = Size(rightAxis, tagH))
        drawText(tag, topLeft = Offset(plotLeft + plotWidth + 4.dp.toPx(), y - tag.size.height / 2f))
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

private fun timeLabel(ts: LocalDateTime, intraday: Boolean): String =
    if (intraday) "${pad2(ts.hour)}:${pad2(ts.minute)}" else ts.date.toString().substring(5) // MM-DD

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
