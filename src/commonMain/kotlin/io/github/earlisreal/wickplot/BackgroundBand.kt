package io.github.earlisreal.wickplot

import androidx.compose.ui.graphics.Color

/**
 * A plot background fill covering full candle slots from [startIndex] (inclusive) to
 * [endIndexExclusive]. Indices refer to the full candle list, independent of pan and zoom.
 */
data class BackgroundBand(
    val startIndex: Int,
    val endIndexExclusive: Int,
    val color: Color,
)
