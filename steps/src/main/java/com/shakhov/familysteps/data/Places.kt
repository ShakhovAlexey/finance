package com.shakhov.familysteps.data

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Сохранённое место. kind: home / work / other. Места общие для всей семьи. */
data class Place(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val lat: Double,
    val lon: Double,
    val radius: Int,
    val kind: String = KIND_OTHER,
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("lat", lat); put("lon", lon); put("r", radius); put("k", kind)
    }

    fun toMap() = mapOf("name" to name, "lat" to lat, "lon" to lon, "r" to radius, "k" to kind)

    companion object {
        const val KIND_HOME = "home"
        const val KIND_WORK = "work"
        const val KIND_OTHER = "other"

        fun fromJson(o: JSONObject) = Place(
            o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"),
            o.optInt("r", 100), o.optString("k", KIND_OTHER)
        )

        fun defaultRadius(kind: String) = when (kind) {
            KIND_WORK -> 300
            else -> 100
        }

        fun kindLabel(kind: String) = when (kind) {
            KIND_HOME -> "Дом"
            KIND_WORK -> "Работа"
            else -> "Другое"
        }
    }
}

object PlaceStore {
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("places", Context.MODE_PRIVATE)

    @Synchronized
    fun all(c: Context): List<Place> = runCatching {
        val a = JSONArray(sp(c).getString("list", "[]"))
        (0 until a.length()).map { Place.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    fun replaceAll(c: Context, list: List<Place>) {
        sp(c).edit().putString("list", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    @Synchronized
    fun upsert(c: Context, p: Place) = replaceAll(c, all(c).filter { it.id != p.id } + p)

    @Synchronized
    fun delete(c: Context, id: String) = replaceAll(c, all(c).filter { it.id != id })

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val r = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, r)
        return r[0]
    }

    /** Ближайшее место, в зону которого попадает точка. */
    fun match(c: Context, lat: Double, lon: Double, accuracy: Float): Place? =
        all(c).map { it to distance(lat, lon, it.lat, it.lon) }
            .filter { (p, d) -> d <= p.radius + accuracy.coerceAtMost(75f) }
            .minByOrNull { it.second }?.first
}
