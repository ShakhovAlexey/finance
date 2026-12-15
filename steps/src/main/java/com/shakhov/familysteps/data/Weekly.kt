package com.shakhov.familysteps.data

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Итоги недели (пн–вс). */
object Weekly {
    data class Summary(
        val from: String,
        val to: String,
        val days: List<DayData>,
        val steps: Int,
        val avgSteps: Int,
        val best: DayData?,
        val goalDays: Int,
        val walkKm: Double,
        val vehSec: Long,
        val vehKm: Double,
        val workHours: Int,
        val homeMs: Long,
        val avgSleepMin: Long,
        val places: List<Pair<String, Long>>,
    )

    fun weekStart(offsetWeeks: Long = 0): LocalDate =
        LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(offsetWeeks)

    fun summary(c: Context, offsetWeeks: Long = 0): Summary {
        val start = weekStart(offsetWeeks)
        val today = LocalDate.now()
        val dates = (0L..6L).map { start.plusDays(it) }.filter { !it.isAfter(today) }
        val days = dates.map { DayStore.get(c, it.toString()) }
        val stride = Prefs.strideCm(c)
        val goal = Prefs.goal(c)
        val counted = days.filter { it.steps > 0 }.size.coerceAtLeast(1)
        val sleepDays = days.filter { it.sleepMin() > 0 }
        val places = LinkedHashMap<String, Long>()
        days.forEach { d -> d.placeTimes().forEach { (n, ms) -> places[n] = (places[n] ?: 0) + ms } }
        val end = start.plusDays(6)
        return Summary(
            from = start.toString(), to = end.toString(), days = days,
            steps = days.sumOf { it.steps },
            avgSteps = days.sumOf { it.steps } / counted,
            best = days.maxByOrNull { it.steps }?.takeIf { it.steps > 0 },
            goalDays = days.count { it.steps >= goal },
            walkKm = days.sumOf { it.walkKm(stride) },
            vehSec = days.sumOf { it.vehSec },
            vehKm = days.sumOf { it.vehM } / 1000,
            workHours = Work.sessions(c, start.toString(), end.toString()).sumOf { it.hours },
            homeMs = days.sumOf { it.kindMs(Place.KIND_HOME) },
            avgSleepMin = if (sleepDays.isEmpty()) 0 else sleepDays.sumOf { it.sleepMin() } / sleepDays.size,
            places = places.entries.sortedByDescending { it.value }.take(6).map { it.key to it.value },
        )
    }
}
