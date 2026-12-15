package com.shakhov.familysteps.tracking

import android.content.Context
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Place
import com.shakhov.familysteps.data.PlaceStore
import com.shakhov.familysteps.data.Visit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId

/**
 * Где человек сейчас. Раз в 5 минут — точка геолокации (экономный режим),
 * из точек складываются «пребывания» в местах.
 */
object Presence {
    private const val CONTINUE_GAP = 40 * 60_000L     // пропуск замеров, при котором пребывание ещё продолжается
    private const val SAME_UNKNOWN_M = 150f
    const val UNKNOWN_MIN = 15 * 60_000L

    data class Now(val name: String, val since: Long, val kind: String)

    /** Текущее место (если человек в нём прямо сейчас). */
    fun current(c: Context): Now? {
        val now = System.currentTimeMillis()
        val v = DayStore.get(c, DayStore.today()).visits.lastOrNull() ?: return null
        if (now - v.end > CONTINUE_GAP) return null
        if (v.placeId == null && v.durMs < UNKNOWN_MIN) return null
        // если пребывание началось в полночь — ищем настоящее начало во вчерашнем дне
        var since = v.start
        val y = DayStore.get(c, LocalDate.now().minusDays(1).toString()).visits.lastOrNull()
        if (y != null && v.start == midnight(now) && y.name == v.name && y.end >= v.start - 60_000) since = y.start
        return Now(v.name, since, v.kind)
    }

    private fun midnight(ms: Long): Long =
        LocalDate.parse(DayStore.dateOf(ms)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /**
     * Новый замер. moving — человек едет (неизвестные места не создаём).
     * Возвращает true, если поменялось текущее место.
     */
    fun onSample(c: Context, lat: Double, lon: Double, acc: Float, now: Long, moving: Boolean): Boolean {
        val before = current(c)?.name
        val place = PlaceStore.match(c, lat, lon, acc)
        val today = DayStore.dateOf(now)
        val mid = midnight(now)

        // переход через полночь: закрываем вчерашнее в 00:00 и продолжаем сегодня
        val yDate = LocalDate.parse(today).minusDays(1).toString()
        val todayVisits = DayStore.get(c, today).visits
        if (todayVisits.isEmpty()) {
            val y = DayStore.get(c, yDate).visits.lastOrNull()
            if (y != null && now - y.end <= CONTINUE_GAP && same(y, place, lat, lon)) {
                DayStore.edit(c, yDate) { y.end = mid }
                DayStore.save(c, yDate)
                DayStore.edit(c, today) { d ->
                    d.visits.add(Visit(y.placeId, y.name, y.lat, y.lon, mid, now, y.kind, y.named))
                }
                return current(c)?.name != before
            }
        }

        DayStore.edit(c, today) { d ->
            val last = d.visits.lastOrNull()
            if (last != null && now - last.end <= CONTINUE_GAP && same(last, place, lat, lon)) {
                last.end = now
            } else if (place != null) {
                val start = if (last != null && now - last.end <= CONTINUE_GAP) (last.end + now) / 2 else now
                d.visits.add(Visit(place.id, place.name, place.lat, place.lon, maxOf(start, mid), now, place.kind, true))
            } else if (!moving) {
                d.visits.add(Visit(null, "Место", lat, lon, now, now, "", false))
            }
            // мусор: неизвестные «пребывания» короче 15 мин, которые уже закончились
            d.visits.removeAll { it.placeId == null && it.durMs < UNKNOWN_MIN && now - it.end > CONTINUE_GAP }
        }
        return current(c)?.name != before
    }

    private fun same(v: Visit, place: Place?, lat: Double, lon: Double): Boolean =
        if (place != null) v.placeId == place.id
        else v.placeId == null && PlaceStore.distance(v.lat, v.lon, lat, lon) <= SAME_UNKNOWN_M

    /** Неизвестным местам дольше 15 минут подставляем название из OpenStreetMap. */
    suspend fun nameUnknown(c: Context) {
        val today = DayStore.today()
        val v = DayStore.get(c, today).visits.lastOrNull { it.placeId == null && !it.named && it.durMs >= UNKNOWN_MIN }
            ?: return
        val name = reverseGeocode(v.lat, v.lon) ?: return
        DayStore.edit(c, today) { v.name = name; v.named = true }
        DayStore.save(c, today)
    }

    /** Название места по координатам (Nominatim). */
    suspend fun reverseGeocode(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1" +
                "&lat=$lat&lon=$lon&accept-language=" + URLEncoder.encode("ru,he,en", "UTF-8")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000; readTimeout = 10_000
                setRequestProperty("User-Agent", "FamilySteps/1.0 (family app, Android)")
            }
            val o = JSONObject(conn.inputStream.bufferedReader().readText())
            val name = o.optString("name").trim()
            if (name.isNotEmpty()) return@runCatching name
            val a = o.optJSONObject("address") ?: return@runCatching null
            val road = a.optString("road")
            val house = a.optString("house_number")
            listOf(road, house).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
        }.getOrNull()
    }
}
