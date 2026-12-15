package com.shakhov.familysteps.data

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId

/**
 * Запасная оценка сна, когда нет данных ни от часов, ни от Google:
 * самый длинный отрезок (от 3 ч) без шагов с телефона и часов, пока человек дома.
 * Подходит и для дневного сна после ночной смены.
 */
object SleepEstimate {
    private const val QUIET = 15            // шагов за 15 минут — считаем, что лежит
    private const val MIN_Q = 12            // минимум 3 часа
    private const val MAX_GAP_Q = 1         // одна «шумная» четверть (встал попить воды) не разрывает сон

    /** Оценка сна, закончившегося в день [date]. null — не нашли. */
    fun forDay(c: Context, date: String): Seg? {
        val d = LocalDate.parse(date)
        val y = DayStore.get(c, d.minusDays(1).toString())
        val t = DayStore.get(c, date)
        // 48 четвертей: со вчерашнего 12:00 до сегодняшней полуночи → 144 четверти
        val q = IntArray(144); val home = BooleanArray(144)
        for (i in 0 until 48) q[i] = maxOf(y.qPhone[48 + i], y.qWatch[48 + i])
        for (i in 0 until 96) q[48 + i] = maxOf(t.qPhone[i], t.qWatch[i])
        val zone = ZoneId.systemDefault()
        val base = d.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 12 * 3_600_000L
        val hasHome = (y.visits + t.visits).any { it.kind == Place.KIND_HOME }
        for (v in y.visits + t.visits) {
            if (v.kind != Place.KIND_HOME) continue
            for (i in 0 until 144) {
                val s = base + i * 900_000L
                if (v.start < s + 900_000L && v.end > s) home[i] = true
            }
        }
        val now = System.currentTimeMillis()
        val lastQ = ((now - base) / 900_000L).toInt().coerceAtMost(144)

        var best: IntRange? = null
        var i = 0
        while (i < lastQ) {
            if (!quiet(q, home, hasHome, i)) { i++; continue }
            var j = i; var gaps = 0
            while (j + 1 < lastQ) {
                if (quiet(q, home, hasHome, j + 1)) { j++; gaps = 0 }
                else if (gaps < MAX_GAP_Q && j + 2 < lastQ && quiet(q, home, hasHome, j + 2)) { j += 2; gaps++ }
                else break
            }
            // сон должен закончиться (после него есть движение) и закончиться в этот день
            val ended = j + 1 < lastQ
            val endsToday = j + 1 >= 48
            if (ended && endsToday && j - i + 1 >= MIN_Q && (best == null || j - i > best.last - best.first)) best = i..j
            i = j + 1
        }
        return best?.let { Seg(base + it.first * 900_000L, base + (it.last + 1) * 900_000L) }
    }

    private fun quiet(q: IntArray, home: BooleanArray, hasHome: Boolean, i: Int) =
        q[i] <= QUIET && (!hasHome || home[i])
}
