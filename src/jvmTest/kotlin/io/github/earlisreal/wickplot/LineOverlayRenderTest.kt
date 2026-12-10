package io.github.earlisreal.wickplot

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.math.ceil
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Offscreen pixel-level checks that [drawCandlestickChart] actually paints each [LineOverlay]. Flat
 * bars keep the viewport's price range predictable so the horizontal overlay lines land inside the
 * plot; the assertions scan the raw bitmap for the overlays' exact colours (which appear nowhere in
 * [ChartColors.Dark] or the test data).
 */
class LineOverlayRenderTest {

    private val magenta = Color(0xFFFF00FF)
    private val cyan = Color(0xFF00FFFF)

    @Test
    fun `draws every overlay in its own colour`() {
        val pixels = renderPixels(
            overlays = listOf(
                LineOverlay(points = horizontalLine(100.8), color = magenta, strokeWidth = 4f),
                LineOverlay(points = horizontalLine(99.2), color = cyan, strokeWidth = 4f),
            ),
        )
        assertTrue(pixels.contains(0xFFFF00FF.toInt()), "magenta overlay should be painted")
        assertTrue(pixels.contains(0xFF00FFFF.toInt()), "cyan overlay should be painted")
    }

    @Test
    fun `overlay without an explicit colour uses the theme overlay colour`() {
        val pixels = renderPixels(
            overlays = listOf(LineOverlay(points = horizontalLine(100.8), strokeWidth = 4f)),
        )
        val themeOverlay = 0xFF3FB950.toInt() // ChartColors.Dark.overlay
        assertTrue(pixels.contains(themeOverlay), "default-coloured overlay should use ChartColors.overlay")
    }

    @Test
    fun `reserved volume uses its own band and price overlays use the shorter price region`() {
        val window = BarWindow(startIndex = 10, visibleBars = 10)
        val overlay = LineOverlay(points = horizontalLine(100.8), color = magenta, strokeWidth = 4f)
        val overlapped = renderPixels(listOf(overlay), window)
        val reserved = renderPixels(
            listOf(overlay), window,
            appearance = ChartAppearance(reservedVolumeFraction = 0.25f, compactCandles = true),
        )
        val viewport = ChartViewport.fit(flatBars(), window)
        val fullY = viewport.priceToY(100.8, 8f, 270f).toInt()
        val reservedY = viewport.priceToY(100.8, 8f, 270f * 0.75f).toInt()
        assertEquals(magenta.toArgb(), overlapped[fullY * 500 + 100])
        assertEquals(magenta.toArgb(), reserved[reservedY * 500 + 100])
        assertTrue(overlapped[220 * 500 + 22] != reserved[220 * 500 + 22], "reserved volume starts higher")
        assertTrue((211 until 278).none { y ->
            (0 until 444).any { x -> reserved[y * 500 + x] == ChartColors.Dark.up.toArgb() }
        }, "full-strength candles stay above the volume area")
    }

    @Test
    fun `a fill outside the candle range stays in the price region`() {
        val pixels = renderPixels(
            emptyList(),
            window = BarWindow(startIndex = 10, visibleBars = 10),
            appearance = ChartAppearance(reservedVolumeFraction = 0.25f),
            markers = listOf(PriceMarker(barIndex = 10, price = 96.0, isBuy = true)),
            colors = ChartColors.Dark.copy(buyMarker = magenta),
        )
        val markerRows = (0 until 300).filter { y ->
            val pixel = pixels[y * 500 + 22]
            (pixel ushr 16 and 0xff) > 150 && (pixel and 0xff) > 150 && (pixel ushr 8 and 0xff) < 100
        }
        assertTrue(markerRows.isNotEmpty(), "the fill should be visible on its own candle")
        assertTrue(markerRows.all { it in 8..210 }, "the fill stays above the reserved volume band")
    }

    @Test
    fun `overlap paints quarter-height volume behind candles and keeps an outlying fill visible`() {
        val window = BarWindow(startIndex = 10, visibleBars = 10)
        val appearance = ChartAppearance(overlapVolume = true, compactCandles = true)
        val colors = ChartColors.Dark.copy(grid = Color.Transparent)
        val pixels = renderPixels(emptyList(), window, appearance = appearance, colors = colors)

        fun pixel(y: Int) = pixels[y * 500 + 20]
        assertEquals(ChartColors.Dark.background.toArgb(), pixel(205))
        assertTrue((19..27).any { pixels[230 * 500 + it] == colors.up.toArgb() }, "the wick is above the volume")
        assertEquals(pixel(220), pixel(270), "volume is visible on both sides of the wick")
        assertTrue(pixel(270) != ChartColors.Dark.background.toArgb())

        val withFill = renderPixels(
            emptyList(), window, appearance = appearance,
            markers = listOf(PriceMarker(barIndex = 10, price = 96.0, isBuy = true)),
            colors = colors.copy(buyMarker = magenta),
        )
        assertTrue((19..27).any { x ->
            val pixel = withFill[256 * 500 + x]
            (pixel ushr 16 and 0xff) > 150 && (pixel and 0xff) > 150 && (pixel ushr 8 and 0xff) < 100
        }, "the outlying fill stays visible in the volume area")
    }

    @Test
    fun `volume extends past both sides of a candle body in the overlap area`() {
        val window = BarWindow(startIndex = 10, visibleBars = 10)
        val bars = flatBars().toMutableList()
        bars[10] = bars[10].copy(open = 95.1, high = 95.3, low = 94.0, close = 94.2)
        val colors = ChartColors.Dark.copy(grid = Color.Transparent, down = Color.Red)
        val pixels = renderPixels(
            emptyList(), window,
            appearance = ChartAppearance(overlapVolume = true, compactCandles = true),
            colors = colors,
            bars = bars,
        )
        val row = (0 until 48).map { x -> pixels[240 * 500 + x] }
        val candleColor = colors.down.toArgb()
        fun showsVolume(pixel: Int) = (pixel ushr 16 and 0xff) > 100
        val left = row.indexOf(candleColor)
        val right = row.lastIndexOf(candleColor)
        assertTrue(left > 0 && right in (left + 1) until row.lastIndex, "the row crosses the candle body")
        assertTrue(row.take(left).any(::showsVolume), "volume is visible on the left")
        assertTrue(row.drop(right + 1).any(::showsVolume), "volume is visible on the right")
    }

    @Test
    fun `hiding the diamond outline keeps its fill and removes the dark edge`() {
        val window = BarWindow(startIndex = 10, visibleBars = 10)
        val marker = PriceMarker(barIndex = 10, price = 100.8, isBuy = true)
        val colors = ChartColors.Dark.copy(buyMarker = magenta)
        val outlined = renderPixels(emptyList(), window, markers = listOf(marker), colors = colors)
        val fillOnly = renderPixels(
            emptyList(), window,
            appearance = ChartAppearance(showMarkerOutline = false),
            markers = listOf(marker),
            colors = colors,
        )

        val centerY = ChartViewport.fit(flatBars(), window).priceToY(marker.price, 8f, 270f).toInt()
        val center = centerY * 500 + 22
        assertEquals(outlined[center], fillOnly[center])
        assertTrue((centerY - 7..centerY + 7).any { y ->
            (15..29).any { x ->
                val index = y * 500 + x
                val redWithoutOutline = fillOnly[index] ushr 16 and 0xff
                val redWithOutline = outlined[index] ushr 16 and 0xff
                redWithoutOutline > 100 && redWithoutOutline > redWithOutline
            }
        }, "the borderless fill has no dark stroke at its edge")
    }

    @Test
    fun `background bands follow the visible slots and stay behind candles and inside the plot`() {
        val tint = Color(0xFF665544)
        val window = BarWindow(startIndex = 10, visibleBars = 10)
        val pixels = renderPixels(
            overlays = emptyList(),
            window = window,
            backgroundBands = listOf(BackgroundBand(7, 13, tint), BackgroundBand(18, 60, tint)),
        )
        val colors = ChartColors.Dark
        val viewport = ChartViewport.fit(flatBars(), window)
        val plotWidth = chartLayout(viewport).plotWidth
        val slotBoundary = ceil(viewport.slotWidth(plotWidth) * 3).toInt()
        fun pixel(x: Int, y: Int) = pixels[y * 500 + x]

        assertEquals(tint.toArgb(), pixel(3, 15))
        assertEquals(tint.toArgb(), pixel(3, 275), "tint reaches the volume area")
        assertEquals(colors.background.toArgb(), pixel(slotBoundary + 1, 15), "tint ends at the slot boundary")
        assertEquals(tint.toArgb(), pixel(plotWidth.toInt() - 2, 15))
        assertEquals(colors.background.toArgb(), pixel(3, 3), "top padding")
        assertEquals(colors.background.toArgb(), pixel(3, 299), "time axis")
        assertEquals(colors.background.toArgb(), pixel(plotWidth.toInt() + 2, 15), "price axis")
        val candleY = ChartViewport.fit(flatBars(), window).priceToY(100.25, 8f, 270f).toInt()
        assertEquals(colors.up.toArgb(), pixel(22, candleY), "candle is above the tint")
    }

    @Test
    fun `print axis fits tight labels and expands to fit long fractional prices`() {
        val viewport = ChartViewport.fit(flatBars(), BarWindow.initial(60))
        val short = chartLayout(viewport)
        val long = chartLayout(viewport.copy(priceLow = 99_999.0001, priceHigh = 99_999.0009))
        assertTrue(short.rightAxis < 56f)
        assertTrue(long.rightAxis > short.rightAxis)
        for (layout in listOf(short, long)) {
            assertEquals(
                layout.priceLabels.maxOf { it.second.size.width } + 2 * layout.axisInset,
                layout.rightAxis,
            )
        }
    }

    @Test
    fun `interactive axis has room for signed prices rounded across a digit boundary`() {
        val viewport = ChartViewport.fit(flatBars(), BarWindow.initial(60))
            .copy(priceLow = -99_999.999, priceHigh = 99_999.999)
        val printed = chartLayout(viewport)
        val interactive = chartLayout(viewport, reserveCrosshairPrice = true)
        val text = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr)
        val widestCursor = text.measure("-100000.00", interactive.priceTagStyle)
        assertTrue(interactive.rightAxis > printed.rightAxis)
        assertTrue(interactive.fitsPriceLabel(widestCursor))
    }

    private fun chartLayout(viewport: ChartViewport, reserveCrosshairPrice: Boolean = false): CandlestickChartLayout {
        val density = Density(1f)
        val text = TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr)
        return density.layoutCandlestickChart(
            Size(500f, 300f), viewport, emptyList(), flatBars(), ChartAppearance(), text, reserveCrosshairPrice,
        )
    }

    // ── Fixtures ──────────────────────────────────────────────────────────────

    /** Identical bars so the fitted price range is exactly [99, 101] every run. */
    private fun flatBars(n: Int = 60): List<OhlcvCandle> {
        val day = LocalDate(2025, 6, 2)
        return (0 until n).map { i ->
            val t = LocalTime(9 + (30 + i) / 60, (30 + i) % 60)
            OhlcvCandle(LocalDateTime(day, t), open = 100.0, high = 101.0, low = 99.0, close = 100.5, volume = 50_000)
        }
    }

    private fun horizontalLine(value: Double, n: Int = 60): List<LinePoint> =
        (0 until n).map { LinePoint(barIndex = it, value = value) }

    /** Renders the chart offscreen and returns every pixel as ARGB ints. */
    private fun renderPixels(
        overlays: List<LineOverlay>,
        window: BarWindow = BarWindow.initial(60),
        backgroundBands: List<BackgroundBand> = emptyList(),
        width: Int = 500,
        height: Int = 300,
        appearance: ChartAppearance = ChartAppearance(),
        markers: List<PriceMarker> = emptyList(),
        colors: ChartColors = ChartColors.Dark,
        bars: List<OhlcvCandle> = flatBars(),
    ): IntArray {
        val viewport = ChartViewport.fit(bars, window)
        val surface = Surface.makeRasterN32Premul(width, height)
        val density = Density(1f)
        val textMeasurer = TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr)
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            canvas = surface.canvas.asComposeCanvas(),
            size = Size(width.toFloat(), height.toFloat()),
        ) {
            drawCandlestickChart(
                bars = bars,
                markers = markers,
                viewport = viewport,
                colors = colors,
                textMeasurer = textMeasurer,
                title = "TEST",
                overlays = overlays,
                backgroundBands = backgroundBands,
                appearance = appearance,
            )
        }
        val bitmap = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(width, height)) }
        surface.readPixels(bitmap, 0, 0)
        val pixels = IntArray(width * height)
        var i = 0
        for (y in 0 until height) for (x in 0 until width) pixels[i++] = bitmap.getColor(x, y)
        return pixels
    }
}
