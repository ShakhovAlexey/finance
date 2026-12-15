package com.shakhov.familysteps

import com.shakhov.familysteps.data.Band
import com.shakhov.familysteps.data.DayData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class WatchMergeTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 11, 28, h, m, 0, 0, zone).toInstant()

    @Test fun spreadSplitsHourIntoQuarters() {
        val q = mapOf("2026-11-28" to IntArray(96))
        Band.spread(at(18, 0), at(19, 0), 1000, zone, q)
        val a = q.getValue("2026-11-28")
        assertEquals(1000, a.sum())
        assertEquals(250, a[18 * 4]); assertEquals(250, a[18 * 4 + 3])
    }

    @Test fun spreadAcrossMidnight() {
        val q = mapOf("2026-11-28" to IntArray(96), "2026-11-29" to IntArray(96))
        Band.spread(at(23, 30), at(23, 30).plusSeconds(3600), 600, zone, q)
        assertEquals(300, q.getValue("2026-11-28").sum())
        assertEquals(300, q.getValue("2026-11-29").sum())
    }

    @Test fun mergeTakesLargerNeverSum() {
        val d = DayData("2026-11-28")
        d.qPhone[8 * 4] = 2000            // на работе, только телефон
        d.qPhone[18 * 4] = 200; d.qWatch[18 * 4] = 900   // дома: телефон лежит, часы на руке
        d.qPhone[19 * 4] = 500; d.qWatch[19 * 4] = 480   // телефон в кармане и часы
        d.recompute()
        assertEquals(2000 + 900 + 500, d.steps)
        assertEquals(900, d.watchSteps()); assertEquals(2500, d.phoneSteps())
        assertTrue(d.watchHours()[18]); assertFalse(d.watchHours()[8]); assertFalse(d.watchHours()[19])
    }
}

class WornMaskTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 11, 28, h, m, 0, 0, zone).toInstant()

    @Test fun stepsWithoutPulseAreDropped() {
        val q = mapOf("2026-11-28" to IntArray(96))
        Band.spread(at(2, 0), at(6, 0), 8000, zone, q)      // ночная смена: Mi Fitness считает телефон
        Band.spread(at(18, 0), at(19, 0), 1000, zone, q)    // вечер: часы на руке
        Band.maskByWorn(q, listOf(at(18, 10), at(18, 40)), zone)
        val a = q.getValue("2026-11-28")
        assertEquals(1000, a.sum())
        assertEquals(0, (2 * 4 until 6 * 4).sumOf { a[it] })
    }
}

class SpikeFilterTest {
    @Test fun watchSpikeIsDropped() {
        val d = DayData("2026-11-28")
        d.qPhone[5 * 4] = 120
        d.qWatch[5 * 4] = 7400; d.qWatch[5 * 4 + 1] = 7400   // сбой: 29 тыс. за час
        d.qWatch[18 * 4] = 900                                // нормальная прогулка
        d.recompute()
        assertEquals(120 + 900, d.steps)
        assertEquals(14800, d.rejectedSteps())
        assertEquals(900, d.watchSteps())
    }

    @Test fun runningIsKept() {
        val d = DayData("2026-11-28")
        d.qWatch[7 * 4] = 2600   // бег ~175 шагов/мин — оставляем
        d.recompute()
        assertEquals(2600, d.steps); assertEquals(0, d.rejectedSteps())
    }
}
