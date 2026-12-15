package com.shakhov.familysteps.sync

import android.content.Context
import com.shakhov.familysteps.data.DayData
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.MAX_Q
import com.shakhov.familysteps.data.Prefs
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/**
 * Перенос истории из старого приложения «Шаги».
 * Старое приложение каждый день отправляло свои дни в семейную базу (members/{uid}/days),
 * поэтому, если «Мой центр» вошёл в ту же семью, историю можно забрать оттуда.
 */
object HistoryImport {
    /** Кто ещё есть в семье — среди них старые «Шаги» (обычно с тем же именем). */
    suspend fun candidates(c: Context): List<Member> {
        val fid = Prefs.familyId(c) ?: return emptyList()
        val me = runCatching { FamilySync.uid() }.getOrNull()
        return FamilySync.members(fid).first().filter { it.uid != me }
    }

    /** Забрать до года истории участника uid в свою. Возвращает, сколько дней дополнено. */
    suspend fun run(c: Context, uid: String): Int {
        val fid = Prefs.familyId(c) ?: return 0
        val today = LocalDate.now().toString()
        var n = 0
        for (r in FamilySync.memberDays(fid, uid, 400)) {
            if (r.date.isEmpty() || r.date > today) continue
            val changed = DayStore.edit(c, r.date) { merge(it, r) }
            if (changed) { DayStore.save(c, r.date); n++ }
        }
        return n
    }

    /**
     * Дополнить свой день данными старого приложения. Свои шаги не трогаем:
     * переносим только те часы, где у нас пока ноль (до установки «Мой центр»).
     * Часы раскладываем по 15-минутным корзинам телефона — из них день пересчитывается при загрузке.
     */
    fun merge(local: DayData, remote: DayData): Boolean {
        var changed = false
        val hours = remote.hSteps.copyOf()
        if (hours.sum() == 0 && remote.steps > 0) hours[12] = remote.steps  // старые записи без разбивки по часам
        for (h in 0 until 24) {
            val v = hours[h]
            if (v <= 0) continue
            val qs = (h * 4 until h * 4 + 4)
            if (qs.any { local.qPhone[it] > 0 || local.qWatch[it] > 0 }) continue
            var left = v
            for ((k, q) in qs.withIndex()) {
                val part = if (k == 3) left else v / 4
                local.qPhone[q] = minOf(part, MAX_Q)
                left -= part
            }
            changed = true
        }
        if (changed) local.recompute()
        if (remote.walkSec > local.walkSec) { local.walkSec = remote.walkSec; changed = true }
        if (remote.vehSec > local.vehSec) { local.vehSec = remote.vehSec; changed = true }
        if (remote.vehM > local.vehM) { local.vehM = remote.vehM; changed = true }
        if (remote.bikeSec > local.bikeSec) { local.bikeSec = remote.bikeSec; changed = true }
        if (remote.bikeM > local.bikeM) { local.bikeM = remote.bikeM; changed = true }
        if (local.sleep.isEmpty() && remote.sleep.isNotEmpty()) { local.sleep.addAll(remote.sleep); changed = true }
        return changed
    }
}
