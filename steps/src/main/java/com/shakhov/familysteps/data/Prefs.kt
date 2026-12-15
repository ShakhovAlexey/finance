package com.shakhov.familysteps.data

import android.content.Context
import android.content.SharedPreferences

/** Настройки устройства. */
object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("fs", Context.MODE_PRIVATE)

    fun name(c: Context): String = sp(c).getString("name", "") ?: ""
    fun setName(c: Context, v: String) = sp(c).edit().putString("name", v.trim()).apply()

    fun goal(c: Context): Int = sp(c).getInt("goal", 10000)
    fun setGoal(c: Context, v: Int) = sp(c).edit().putInt("goal", v.coerceIn(1000, 50000)).apply()

    /** Длина шага в сантиметрах — для расчёта км пешком. */
    fun strideCm(c: Context): Int = sp(c).getInt("stride", 72)
    fun setStrideCm(c: Context, v: Int) = sp(c).edit().putInt("stride", v.coerceIn(30, 120)).apply()

    fun familyId(c: Context): String? = sp(c).getString("family", null)
    fun setFamilyId(c: Context, v: String?) = sp(c).edit().putString("family", v).apply()

    fun setupDone(c: Context): Boolean = sp(c).getBoolean("setup", false)
    fun setSetupDone(c: Context) = sp(c).edit().putBoolean("setup", true).apply()

    // --- датчик шагов ---
    fun lastRaw(c: Context): Long = sp(c).getLong("lastRaw", -1L)
    fun setLastRaw(c: Context, v: Long) = sp(c).edit().putLong("lastRaw", v).apply()

    fun lastMode(c: Context): String = sp(c).getString("mode", Mode.STILL.name) ?: Mode.STILL.name
    fun setLastMode(c: Context, m: Mode) = sp(c).edit().putString("mode", m.name).apply()

    // --- смены ---
    fun shiftsEnabled(c: Context): Boolean = sp(c).getBoolean("shifts", false)
    fun setShiftsEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("shifts", v).apply()

    fun shiftStart(c: Context, t: ShiftType): Int = sp(c).getInt("start_${t.name}", t.defStart)
    fun setShiftStart(c: Context, t: ShiftType, h: Int) =
        sp(c).edit().putInt("start_${t.name}", ((h % 24) + 24) % 24).apply()

    fun shiftFor(c: Context, date: String): ShiftType =
        sp(c).getString("sh_$date", null)?.let { runCatching { ShiftType.valueOf(it) }.getOrNull() }
            ?: ShiftType.OFF

    /** manual=true — выбрано руками, автоопределение по геолокации его не трогает. */
    fun setShiftFor(c: Context, date: String, t: ShiftType, manual: Boolean = true) =
        sp(c).edit().putString("sh_$date", t.name).apply {
            if (manual) putBoolean("shm_$date", true)
        }.apply()

    fun shiftManual(c: Context, date: String) = sp(c).getBoolean("shm_$date", false)

    /** +4 часа к смене в этот день. */
    fun extraFor(c: Context, date: String): Boolean = sp(c).getBoolean("ex_$date", false)
    fun setExtraFor(c: Context, date: String, v: Boolean, manual: Boolean = true) =
        sp(c).edit().putBoolean("ex_$date", v).apply { if (manual) putBoolean("shm_$date", true) }.apply()

    // --- удалённые места (чтобы не вернулись при синхронизации) ---
    fun deletedPlaces(c: Context): Set<String> = sp(c).getStringSet("delPlaces", emptySet()) ?: emptySet()
    fun addDeletedPlace(c: Context, id: String) =
        sp(c).edit().putStringSet("delPlaces", deletedPlaces(c) + id).apply()

    // --- уведомления ---
    fun notifyFamily(c: Context) = sp(c).getBoolean("notifyFamily", true)
    fun setNotifyFamily(c: Context, v: Boolean) = sp(c).edit().putBoolean("notifyFamily", v).apply()

    fun lastWeekNotified(c: Context) = sp(c).getString("weekNotified", "") ?: ""
    fun setLastWeekNotified(c: Context, v: String) = sp(c).edit().putString("weekNotified", v).apply()

    fun lastUpdateNotified(c: Context) = sp(c).getInt("updNotified", 0)
    fun setLastUpdateNotified(c: Context, v: Int) = sp(c).edit().putInt("updNotified", v).apply()
}

enum class Mode { STILL, WALK, BIKE, VEHICLE }

enum class ShiftType(val label: String, val defStart: Int) {
    MORNING("Утро", 6), DAY("День", 14), NIGHT("Ночь", 22), OFF("Выходной", -1)
}
