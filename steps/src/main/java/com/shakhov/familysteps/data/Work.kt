package com.shakhov.familysteps.data

import android.content.Context
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor

/** Рабочие сессии по геолокации «Работа». */
object Work {
    data class Session(val start: Long, val end: Long) {
        val date get() = DayStore.dateOf(start)
        val ms get() = end - start
        /** Целые часы для калькулятора ЗП: 8:25 → 8, 8:40 → 9, ровно половина → вниз. */
        val hours: Int get() {
            val h = ms / 3_600_000.0
            val base = floor(h)
            return (base + if (h - base > 0.5) 1 else 0).toInt()
        }
    }

    private const val GAP_MS = 30 * 60_000L
    const val MONTH_LIMIT = 240

    /** Фактические часы за текущий месяц. */
    fun monthHours(c: Context): Int {
        val ym = java.time.YearMonth.now()
        return sessions(c, ym.atDay(1).toString(), LocalDate.now().toString()).sumOf { it.hours }
    }

    /** Часы по графику за текущий месяц (весь месяц). */
    fun monthPlanHours(c: Context): Int {
        val ym = java.time.YearMonth.now()
        return (1..ym.lengthOfMonth()).sumOf { Plan.forDate(c, ym.atDay(it).toString())?.hours ?: 0 }
    }

    /** Сессии, начавшиеся с from по to включительно (даты yyyy-MM-dd). */
    fun sessions(c: Context, from: String, to: String): List<Session> {
        val f = LocalDate.parse(from).minusDays(1)
        val t = LocalDate.parse(to).plusDays(1)
        val visits = generateSequence(f) { it.plusDays(1) }.takeWhile { !it.isAfter(t) }
            .flatMap { DayStore.get(c, it.toString()).visits.asSequence() }
            .filter { it.kind == Place.KIND_WORK }
            .sortedBy { it.start }
            .toList()
        val out = mutableListOf<Session>()
        var s = -1L; var e = -1L
        for (v in visits) {
            if (s < 0) { s = v.start; e = v.end; continue }
            if (v.start - e <= GAP_MS) e = maxOf(e, v.end) else { out += Session(s, e); s = v.start; e = v.end }
        }
        if (s >= 0) out += Session(s, e)
        return out.filter { it.ms >= 30 * 60_000 && it.date >= from && it.date <= to }
    }

    /** Определить тип смены по времени прихода и поставить его, если ты не выбрал руками. */
    fun autoShift(c: Context) {
        val today = LocalDate.now()
        for (s in sessions(c, today.minusDays(1).toString(), today.toString())) {
            if (s.ms < 4 * 3_600_000L) continue
            val date = s.date
            if (Prefs.shiftManual(c, date) || Plan.typeFor(c, date) != null) continue
            val startH = DayStore.hourOf(s.start) + (s.start / 60_000 % 60) / 60.0
            val best = ShiftType.entries.filter { it != ShiftType.OFF }.minByOrNull { t ->
                val d = abs(startH - Prefs.shiftStart(c, t)); minOf(d, 24 - d)
            } ?: continue
            val d = abs(startH - Prefs.shiftStart(c, best))
            if (minOf(d, 24 - d) > 3) continue
            Prefs.setShiftFor(c, date, best, manual = false)
            Prefs.setExtraFor(c, date, s.ms >= 11 * 3_600_000L, manual = false)
        }
    }
}
