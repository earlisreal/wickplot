package io.github.earlisreal.wickplot

import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class CrosshairTimeFormatterTest {

    @Test
    fun `default format includes seconds when any candle has sub-minute precision`() {
        val bars = listOf(
            candle(LocalDateTime(2026, 9, 20, 18, 56, 0)),
            candle(LocalDateTime(2026, 9, 20, 18, 56, 10)),
        )

        assertEquals(
            "Sun, Sep 20, 2026 18:56:00",
            defaultCrosshairTimeLabel(bars, bars[0].timestamp),
        )
        assertEquals(
            "Sun, Sep 20, 2026 18:56:10",
            defaultCrosshairTimeLabel(bars, bars[1].timestamp),
        )
    }

    @Test
    fun `default format omits seconds for minute-aligned data`() {
        val timestamp = LocalDateTime(2026, 9, 20, 18, 56)
        assertEquals(
            "Sun, Sep 20, 2026 18:56",
            defaultCrosshairTimeLabel(listOf(candle(timestamp)), timestamp),
        )
    }

    @Test
    fun `default format omits time for midnight-only data`() {
        val timestamp = LocalDateTime(2026, 9, 20, 0, 0)
        assertEquals(
            "Sun, Sep 20, 2026",
            defaultCrosshairTimeLabel(listOf(candle(timestamp)), timestamp),
        )
    }

    @Test
    fun `default format treats fractional seconds as sub-minute precision`() {
        val timestamp = LocalDateTime(2026, 9, 20, 18, 56, 0, 1)
        assertEquals(
            "Sun, Sep 20, 2026 18:56:00",
            defaultCrosshairTimeLabel(listOf(candle(timestamp)), timestamp),
        )
    }

    @Test
    fun `default format handles date rollover`() {
        val timestamp = LocalDateTime(2027, 1, 1, 0, 0, 10)
        assertEquals(
            "Fri, Jan 1, 2027 00:00:10",
            defaultCrosshairTimeLabel(listOf(candle(timestamp)), timestamp),
        )
    }

    @Test
    fun `host formatter controls the complete label`() {
        val timestamp = LocalDateTime(2026, 9, 20, 18, 56, 40)
        val formatter: (LocalDateTime) -> String = { "${it.date} ${it.hour}:${it.minute}" }
        assertEquals("2026-09-20 18:56", formatter(timestamp))
    }

    private fun candle(timestamp: LocalDateTime) =
        OhlcvCandle(timestamp, 1.0, 2.0, 0.5, 1.5, 10)
}
