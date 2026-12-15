package com.shakhov.familysteps.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Seg(val start: Long, val end: Long)

/** Пульс за день с часов. rest = 0, если часы не дали пульс покоя. */
data class Hr(val avg: Int, val min: Int, val max: Int, val rest: Int)

/** Пребывание в месте. placeId = null — неизвестное место (имя из карты). */
class Visit(
    var placeId: String?,
    var name: String,
    val lat: Double,
    val lon: Double,
    val start: Long,
    var end: Long,
    var kind: String = "",
    var named: Boolean = false,
) {
    val durMs get() = end - start
}

/** Больше 2700 шагов за 15 минут (180 в минуту — бег) — это сбой датчика или часов, не шаги. */
const val MAX_Q = 2700
private fun ok(v: Int) = if (v > MAX_Q) 0 else v

/** Данные одного дня. Почасовые корзины нужны для графика и деления «смена / дома». */
class DayData(val date: String) {
    var steps = 0
    val hSteps = IntArray(24)
    /** Шаги по 15 минут: телефон и часы отдельно. Итог — больший из двух, не сумма. */
    val qPhone = IntArray(96)
    val qWatch = IntArray(96)
    var hr: Hr? = null
    var walkSec = 0L
    var vehSec = 0L
    var vehM = 0.0
    var bikeSec = 0L
    var bikeM = 0.0
    val hVehM = DoubleArray(24)
    val sleep = mutableListOf<Seg>()
    /** true — сон пришёл из браслета, оценку телефона не смешиваем. */
    var sleepBand = false
    val visits = mutableListOf<Visit>()

    /** Пересчитать шаги дня из 15-минутных корзин: в каждой берём больший источник. */
    fun recompute() {
        var tot = 0
        for (h in 0 until 24) {
            var s = 0
            for (k in 0 until 4) { val q = h * 4 + k; s += maxOf(ok(qPhone[q]), ok(qWatch[q])) }
            hSteps[h] = s; tot += s
        }
        steps = tot
    }

    private fun watchWins(q: Int) = ok(qWatch[q]) > 0 && ok(qWatch[q]) >= ok(qPhone[q])

    fun hasWatch() = qWatch.any { ok(it) > 0 }
    fun watchSteps() = (0 until 96).sumOf { if (watchWins(it)) ok(qWatch[it]) else 0 }
    fun phoneSteps() = (0 until 96).sumOf { if (watchWins(it)) 0 else ok(qPhone[it]) }

    /** Шаги, отброшенные как сбой (больше, чем человек может пройти за 15 минут). */
    fun rejectedSteps() = (0 until 96).sumOf { q ->
        maxOf(if (qPhone[q] > MAX_Q) qPhone[q] else 0, if (qWatch[q] > MAX_Q) qWatch[q] else 0)
    }

    /** Часы, где считали в основном часы (для значков на графике). */
    fun watchHours() = BooleanArray(24) { h ->
        var w = 0; var p = 0
        for (k in 0 until 4) { val q = h * 4 + k; if (watchWins(q)) w += ok(qWatch[q]) else p += ok(qPhone[q]) }
        w > 0 && w >= p
    }

    /** Время по местам за день: имя → мс. Неизвестные короче 15 мин не считаем. */
    fun placeTimes(): List<Pair<String, Long>> {
        val m = LinkedHashMap<String, Long>()
        for (v in visits) {
            if (v.placeId == null && v.durMs < 15 * 60_000) continue
            m[v.name] = (m[v.name] ?: 0) + v.durMs
        }
        return m.entries.filter { it.value >= 5 * 60_000 }.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun kindMs(kind: String): Long = visits.filter { it.kind == kind }.sumOf { it.durMs }

    /** Для чужих дней из облака: км уже посчитаны на их телефоне. */
    var walkKmFixed: Double? = null

    fun walkKm(strideCm: Int) = walkKmFixed ?: (steps * strideCm / 100_000.0)

    /** Минуты сна (пересекающиеся куски сливаются). */
    fun sleepMin(): Long {
        if (sleep.isEmpty()) return 0
        val s = sleep.sortedBy { it.start }
        var total = 0L
        var cs = s[0].start
        var ce = s[0].end
        for (x in s.drop(1)) {
            if (x.start <= ce) ce = maxOf(ce, x.end) else {
                total += ce - cs; cs = x.start; ce = x.end
            }
        }
        total += ce - cs
        return total / 60_000
    }

    fun sleepRange(): Seg? =
        if (sleep.isEmpty()) null else Seg(sleep.minOf { it.start }, sleep.maxOf { it.end })

    fun toJson(): JSONObject = JSONObject().apply {
        put("date", date); put("steps", steps)
        put("hSteps", JSONArray(hSteps.toList()))
        put("walkSec", walkSec); put("vehSec", vehSec); put("vehM", vehM)
        put("bikeSec", bikeSec); put("bikeM", bikeM)
        put("hVehM", JSONArray(hVehM.toList()))
        put("sleep", JSONArray(sleep.map { JSONArray(listOf(it.start, it.end)) }))
        put("sleepBand", sleepBand)
        put("qP", JSONArray(qPhone.toList())); put("qW", JSONArray(qWatch.toList()))
        hr?.let { put("hr", JSONArray(listOf(it.avg, it.min, it.max, it.rest))) }
        put("visits", JSONArray(visits.map { v ->
            JSONObject().apply {
                put("id", v.placeId ?: JSONObject.NULL); put("name", v.name); put("lat", v.lat); put("lon", v.lon)
                put("s", v.start); put("e", v.end); put("k", v.kind); put("n", v.named)
            }
        }))
    }

    companion object {
        fun fromJson(o: JSONObject): DayData = DayData(o.getString("date")).apply {
            steps = o.optInt("steps")
            o.optJSONArray("hSteps")?.let { a -> for (i in 0 until minOf(24, a.length())) hSteps[i] = a.optInt(i) }
            walkSec = o.optLong("walkSec"); vehSec = o.optLong("vehSec"); vehM = o.optDouble("vehM", 0.0)
            bikeSec = o.optLong("bikeSec"); bikeM = o.optDouble("bikeM", 0.0)
            o.optJSONArray("hVehM")?.let { a -> for (i in 0 until minOf(24, a.length())) hVehM[i] = a.optDouble(i, 0.0) }
            o.optJSONArray("sleep")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.getJSONArray(i); sleep.add(Seg(p.getLong(0), p.getLong(1)))
                }
            }
            sleepBand = o.optBoolean("sleepBand")
            val qp = o.optJSONArray("qP")
            if (qp != null) for (i in 0 until minOf(96, qp.length())) qPhone[i] = qp.optInt(i)
            else for (h in 0 until 24) for (k in 0 until 4) {
                // старый формат: час поровну на четыре четверти
                qPhone[h * 4 + k] = hSteps[h] / 4 + if (k == 0) hSteps[h] % 4 else 0
            }
            o.optJSONArray("qW")?.let { a -> for (i in 0 until minOf(96, a.length())) qWatch[i] = a.optInt(i) }
            o.optJSONArray("hr")?.let { a -> if (a.length() >= 4) hr = Hr(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3)) }
            o.optJSONArray("visits")?.let { a ->
                for (i in 0 until a.length()) {
                    val v = a.getJSONObject(i)
                    visits.add(Visit(
                        if (v.isNull("id")) null else v.getString("id"), v.optString("name"),
                        v.optDouble("lat"), v.optDouble("lon"), v.getLong("s"), v.getLong("e"),
                        v.optString("k"), v.optBoolean("n")
                    ))
                }
            }
        }
    }
}

/** Локальное хранилище: один JSON-файл на день. */
object DayStore {
    private val cache = HashMap<String, DayData>()
    private val zone get() = ZoneId.systemDefault()

    fun today(): String = LocalDate.now().toString()
    fun dateOf(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
    fun hourOf(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(zone).hour
    fun quarterOf(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(zone).let { it.hour * 4 + it.minute / 15 }

    private fun dir(c: Context) = File(c.filesDir, "days").apply { mkdirs() }

    @Synchronized
    fun get(c: Context, date: String): DayData = cache.getOrPut(date) {
        val f = File(dir(c), "$date.json")
        if (f.exists()) runCatching { DayData.fromJson(JSONObject(f.readText())).also { it.recompute() } }.getOrNull() ?: DayData(date)
        else DayData(date)
    }

    @Synchronized
    fun <T> edit(c: Context, date: String, block: (DayData) -> T): T = block(get(c, date))

    @Synchronized
    fun save(c: Context, date: String) {
        val d = cache[date] ?: return
        val f = File(dir(c), "$date.json")
        val tmp = File(dir(c), "$date.tmp")
        tmp.writeText(d.toJson().toString())
        tmp.renameTo(f)
    }

    @Synchronized
    fun saveAll(c: Context) {
        cache.keys.toList().forEach { save(c, it) }
        // держим в памяти только последние дни
        val keep = (0..2).map { LocalDate.now().minusDays(it.toLong()).toString() }.toSet()
        cache.keys.retainAll(keep)
    }

    /** Последние n дней, от сегодняшнего назад. */
    fun recent(c: Context, n: Int): List<DayData> =
        (0 until n).map { get(c, LocalDate.now().minusDays(it.toLong()).toString()) }

    /** Шаги и пульс с часов за день: заменяют прошлые данные часов, телефонные не трогаем. */
    fun setWatch(c: Context, date: String, q: IntArray, hr: Hr?) {
        edit(c, date) { d ->
            q.copyInto(d.qWatch); d.hr = hr; d.recompute()
        }
        save(c, date)
    }

    /** Сон из браслета: заменяет оценку телефона за этот день. */
    fun setBandSleep(c: Context, date: String, segs: List<Seg>) {
        edit(c, date) { d ->
            d.sleep.clear(); d.sleep.addAll(segs); d.sleepBand = true
        }
        save(c, date)
    }

    /** Кусок сна относим ко дню пробуждения. */
    fun addSleep(c: Context, start: Long, end: Long) {
        if (end <= start) return
        val date = dateOf(end)
        edit(c, date) { d ->
            if (d.sleepBand) return@edit  // есть данные браслета — они точнее
            if (d.sleep.none { it.start == start && it.end == end }) d.sleep.add(Seg(start, end))
        }
        save(c, date)
    }
}
