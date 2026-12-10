package io.github.earlisreal.wickplot

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor

/** Optional drawing settings for financial charts. Defaults preserve the original appearance. */
data class ChartAppearance(
    val reservedVolumeFraction: Float = 0f,
    val compactCandles: Boolean = false,
    val adaptiveTimeAxis: Boolean = false,
    val timeAxisSeconds: Boolean = false,
    val showMarkerOutline: Boolean = true,
    /**
     * Draws volume beneath price in the bottom quarter and fits the axis to visible candles and fills.
     * When enabled, this takes precedence over [reservedVolumeFraction].
     */
    val overlapVolume: Boolean = false,
) {
    init {
        require(reservedVolumeFraction in 0f..0.5f)
    }
}

internal fun compactCandleWickWidth(pixelRatio: Float): Int = floor(pixelRatio).toInt().coerceAtLeast(1)

/** Compact body sizing calibrated to Lightweight Charts 5.2 at matched logical bar spacing. */
internal fun compactCandleBodyWidth(slotWidth: Float, pixelRatio: Float): Int {
    val logicalSpacing = slotWidth / pixelRatio
    val wickWidth = compactCandleWickWidth(pixelRatio)
    val width = if (logicalSpacing in 2.5f..4f) {
        floor(3f * pixelRatio).toInt()
    } else {
        val extraSpacing = (logicalSpacing - 4f).coerceAtLeast(0f).toDouble()
        val widthReduction = 0.2 * atan(extraSpacing) / (PI / 2)
        floor(slotWidth * (1.0 - widthReduction)).toInt().coerceAtLeast(wickWidth)
    }
    // Set the same pixel parity as the wick so the body and wick share a crisp center.
    return if (width > wickWidth && width % 2 != wickWidth % 2) width - 1 else width
}
