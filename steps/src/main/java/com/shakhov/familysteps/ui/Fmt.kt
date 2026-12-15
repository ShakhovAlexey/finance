package com.shakhov.familysteps.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

object Fmt {
    private val ru = Locale("ru")

    fun steps(n: Int): String = String.format(ru, "%,d", n).replace(',', ' ').replace(' ', ' ')

    fun km(v: Double): String = String.format(ru, "%.1f км", v)

    fun dur(sec: Long): String {
        val m = sec / 60
        val h = m / 60
        val mm = m % 60
        return when {
            h > 0 && mm > 0 -> "$h ч $mm мин"
            h > 0 -> "$h ч"
            else -> "$mm мин"
        }
    }

    fun durMin(min: Long) = dur(min * 60)

    fun time(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    fun ago(ms: Long): String {
        if (ms <= 0) return "нет данных"
        val min = (System.currentTimeMillis() - ms) / 60_000
        return when {
            min < 1 -> "только что"
            min < 60 -> "$min мин назад"
            min < 24 * 60 -> "${min / 60} ч назад"
            else -> "${min / 1440} дн назад"
        }
    }

    fun dayTitle(date: String): String {
        val d = LocalDate.parse(date)
        val today = LocalDate.now()
        return when (d) {
            today -> "Сегодня"
            today.minusDays(1) -> "Вчера"
            else -> "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.FULL, ru)}, " +
                d.dayOfWeek.getDisplayName(TextStyle.SHORT, ru)
        }
    }

    fun dayShortDate(date: String): String {
        val d = LocalDate.parse(date)
        return "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, ru).trimEnd('.')}"
    }

    fun dayShort(date: String): String {
        val d = LocalDate.parse(date)
        return d.dayOfWeek.getDisplayName(TextStyle.SHORT, ru)
    }
}
