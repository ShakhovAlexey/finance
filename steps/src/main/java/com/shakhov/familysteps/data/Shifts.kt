package com.shakhov.familysteps.data

import android.content.Context
import java.time.LocalDate

object Shifts {
    const val BASE_HOURS = 8

    /** Сколько мс в каждом часе дня человек был в месте «Работа» (по геолокации). */
    fun workOverlap(day: DayData): LongArray {
        val out = LongArray(24)
        val base = java.time.LocalDate.parse(day.date).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        for (v in day.visits) {
            if (v.kind != Place.KIND_WORK) continue
            for (h in 0..23) {
                val hs = base + h * 3_600_000L
                val ov = minOf(v.end, hs + 3_600_000L) - maxOf(v.start, hs)
                if (ov > 0) out[h] += ov
            }
        }
        return out
    }

    fun hasGeo(day: DayData) = day.visits.any { it.kind == Place.KIND_WORK }

    /** Часы дня [date], которые попадают на работу: по геолокации, а если её нет — по выбранной смене. */
    fun workMask(c: Context, date: String): BooleanArray {
        val day = DayStore.get(c, date)
        if (hasGeo(day)) {
            val ov = workOverlap(day)
            return BooleanArray(24) { ov[it] >= 30 * 60_000L }
        }
        val mask = BooleanArray(24)
        val d = LocalDate.parse(date)
        // своя смена
        mark(c, d.toString(), mask, 0)
        // хвост вчерашней смены (ночь переходит через полночь)
        mark(c, d.minusDays(1).toString(), mask, -24)
        return mask
    }

    private fun mark(c: Context, date: String, mask: BooleanArray, offset: Int) {
        // есть график из «Зарплаты» — берём смену оттуда
        if (Plan.typeFor(c, date) != null) {
            val p = Plan.forDate(c, date) ?: return
            val st = p.start.toInt()
            for (h in st until st + p.hours) { val idx = h + offset; if (idx in 0..23) mask[idx] = true }
            return
        }
        val t = Prefs.shiftFor(c, date)
        if (t == ShiftType.OFF) return
        val start = Prefs.shiftStart(c, t)
        val len = BASE_HOURS + if (Prefs.extraFor(c, date)) 4 else 0
        for (h in start until start + len) {
            val idx = h + offset
            if (idx in 0..23) mask[idx] = true
        }
    }

    data class Split(val workSteps: Int, val homeSteps: Int, val workHours: Int)

    fun split(c: Context, day: DayData): Split {
        if (hasGeo(day)) {
            // шаги часа делим пропорционально времени, проведённому на работе в этом часе
            val ov = workOverlap(day)
            var w = 0.0
            for (h in 0..23) w += day.hSteps[h] * (ov[h].coerceAtMost(3_600_000L) / 3_600_000.0)
            val work = w.toInt().coerceAtMost(day.steps)
            return Split(work, day.steps - work, ov.count { it > 0 })
        }
        val m = workMask(c, day.date)
        var w = 0; var h = 0
        for (i in 0..23) if (m[i]) w += day.hSteps[i] else h += day.hSteps[i]
        return Split(w, h, m.count { it })
    }
}
