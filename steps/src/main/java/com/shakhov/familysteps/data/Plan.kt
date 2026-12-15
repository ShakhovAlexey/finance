package com.shakhov.familysteps.data

import android.content.Context
import org.json.JSONObject

/** График смен из приложения «Зарплата» (типы смен — как там). */
object Plan {
    data class Spec(val label: String, val start: Double, val hours: Int)

    private val SPEC = mapOf(
        "morning" to Spec("Утро 8ч", 6.0, 8),
        "morning12" to Spec("Утро 12ч", 6.0, 12),
        "day" to Spec("День 8ч", 14.0, 8),
        "day12" to Spec("День 12ч", 9.5, 12),
        "night8" to Spec("Ночь 8ч", 22.0, 8),
        "night12" to Spec("Ночь 12ч", 22.0, 12),
        "night12e" to Spec("Ночь 12ч с 18", 18.0, 12),
    )

    fun base(type: String) = type.removePrefix("tor_")

    /** Смена по графику на дату или null (выходной/отпуск/нет данных). */
    fun spec(type: String?): Spec? = type?.let { SPEC[base(it)] }

    fun label(type: String?): String = when {
        type == null -> "нет в графике"
        type == "off" -> "выходной"
        type == "vac" -> "отпуск"
        else -> (if (type.startsWith("tor_")) "Тор. " else "") + (SPEC[base(type)]?.label ?: type)
    }

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("plan", Context.MODE_PRIVATE)

    fun typeFor(c: Context, date: String): String? = sp(c).getString(date, null)
    fun forDate(c: Context, date: String): Spec? = spec(typeFor(c, date))
    fun hasAny(c: Context) = sp(c).all.isNotEmpty()
    fun importedAt(c: Context): Long = c.getSharedPreferences("fs", Context.MODE_PRIVATE).getLong("planAt", 0)

    /** Принять JSON из «Зарплаты». Возвращает число рабочих смен или -1, если это не график. */
    fun import(c: Context, text: String): Int {
        val o = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return -1
        if (o.optString("source") != "salary") return -1
        val shifts = o.optJSONObject("shifts") ?: return -1
        val from = o.optString("from"); val to = o.optString("to")
        val e = sp(c).edit()
        // в пределах периода график из «Зарплаты» главный: старое стираем
        if (from.isNotEmpty() && to.isNotEmpty()) sp(c).all.keys.filter { it in from..to }.forEach { e.remove(it) }
        var n = 0
        shifts.keys().forEach { k -> val t = shifts.getString(k); e.putString(k, t); if (spec(t) != null) n++ }
        e.apply()
        c.getSharedPreferences("fs", Context.MODE_PRIVATE).edit().putLong("planAt", System.currentTimeMillis()).apply()
        return n
    }

    /** Тип смены по времени прихода и часам — так же, как считает «Зарплата» (и табель). */
    fun classify(startHour: Double, hours: Int): String? = when {
        startHour >= 4.5 && startHour < 7 -> if (hours >= 11) "morning12" else "morning"
        startHour >= 8.5 && startHour < 11.5 -> "day12"
        startHour >= 11.5 && startHour < 16 -> if (hours >= 11) "day12" else "day"
        startHour >= 16 && startHour < 20 -> "night12e"
        startHour >= 20 && startHour < 23.5 -> if (hours >= 11) "night12" else "night8"
        else -> null
    }

    fun classify(s: Work.Session): String? {
        val z = java.time.Instant.ofEpochMilli(s.start).atZone(java.time.ZoneId.systemDefault())
        return classify(z.hour + z.minute / 60.0, s.hours)
    }

    /** Факт расходится с графиком? */
    fun differs(c: Context, s: Work.Session): Boolean {
        val fact = classify(s) ?: return false
        val plan = typeFor(c, s.date)
        return plan == null || base(plan) != fact
    }
}
