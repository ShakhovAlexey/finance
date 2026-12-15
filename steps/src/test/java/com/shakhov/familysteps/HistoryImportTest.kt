package com.shakhov.familysteps

import com.shakhov.familysteps.data.DayData
import com.shakhov.familysteps.sync.HistoryImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HistoryImportTest {
    private fun remote(vararg hours: Pair<Int, Int>) = DayData("2026-12-10").apply {
        hours.forEach { (h, v) -> hSteps[h] = v }
        steps = hSteps.sum()
    }

    @Test fun pastDayCopiedFully() {
        val local = DayData("2026-12-10")
        assert(HistoryImport.merge(local, remote(8 to 1203, 17 to 4000)))
        assertEquals(5203, local.steps)
        assertEquals(1203, local.hSteps[8])
        assertEquals(4000, local.hSteps[17])
    }

    @Test fun ownHoursNotTouched() {
        val local = DayData("2026-12-15").apply { qPhone[17 * 4 + 1] = 500; recompute() }
        HistoryImport.merge(local, remote(8 to 1000, 17 to 3000))
        assertEquals(500, local.hSteps[17])   // этот час уже считает «Мой центр»
        assertEquals(1000, local.hSteps[8])   // а утро — из старого приложения
        assertEquals(1500, local.steps)
    }

    @Test fun secondImportChangesNothing() {
        val local = DayData("2026-12-10")
        HistoryImport.merge(local, remote(9 to 2000))
        assertFalse(HistoryImport.merge(local, remote(9 to 2000)))
        assertEquals(2000, local.steps)
    }

    @Test fun survivesSaveAndLoad() {
        val local = DayData("2026-12-10")
        HistoryImport.merge(local, remote(10 to 2222))
        val back = DayData.fromJson(local.toJson()).also { it.recompute() }
        assertEquals(2222, back.steps)
    }
}
