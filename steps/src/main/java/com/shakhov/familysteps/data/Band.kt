package com.shakhov.familysteps.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass

/**
 * Часы (Redmi Watch через Mi Fitness) → Health Connect → «Шаги».
 * Берём только записи от часов: телефонные шаги, которые Android сам пишет в Health Connect,
 * пропускаем, иначе был бы двойной счёт.
 */
object Band {
    private val STEPS = HealthPermission.getReadPermission(StepsRecord::class)
    private val SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)
    private val HEART = HealthPermission.getReadPermission(HeartRateRecord::class)
    private val REST = HealthPermission.getReadPermission(RestingHeartRateRecord::class)

    val PERMISSIONS = setOf(STEPS, SLEEP, HEART, REST, HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
    private val CORE = setOf(STEPS, SLEEP, HEART)

    /** Mi Fitness (глобальная и китайская версии) и Zepp Life. */
    private val ORIGINS = setOf("com.xiaomi.wearable", "com.mi.health", "com.xiaomi.hm.health")

    fun status(c: Context): Int = HealthConnectClient.getSdkStatus(c)
    fun available(c: Context) = status(c) == HealthConnectClient.SDK_AVAILABLE

    private suspend fun grantedSet(c: Context): Set<String> = runCatching {
        HealthConnectClient.getOrCreate(c).permissionController.getGrantedPermissions()
    }.getOrDefault(emptySet())

    suspend fun granted(c: Context): Boolean = grantedSet(c).containsAll(CORE)

    private fun fromWatch(r: Record): Boolean {
        val m = r.metadata
        if (m.dataOrigin.packageName in ORIGINS) return true
        val t = m.device?.type ?: return false
        return t == Device.TYPE_WATCH || t == Device.TYPE_FITNESS_BAND || t == Device.TYPE_RING
    }

    private suspend fun <T : Record> readAll(
        client: HealthConnectClient, type: KClass<T>, from: Instant, to: Instant
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val res = client.readRecords(
                ReadRecordsRequest(type, TimeRangeFilter.between(from, to), pageToken = token)
            )
            out += res.records.filter { fromWatch(it) }
            token = res.pageToken
        } while (token != null)
        return out
    }

    /** Забрать данные часов за вчера и сегодня. Возвращает число дней, где что-то нашлось. */
    suspend fun sync(c: Context): Int {
        if (!available(c)) return 0
        val g = grantedSet(c)
        if (g.isEmpty()) return 0
        val client = HealthConnectClient.getOrCreate(c)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = LocalDate.now()
        val days = listOf(today.minusDays(1), today)
        val from = days.first().atStartOfDay(zone).toInstant()
        var found = 0

        if (STEPS in g || HEART in g) {
            val steps = if (STEPS in g) readAll(client, StepsRecord::class, from, now) else emptyList()
            val hr = if (HEART in g) readAll(client, HeartRateRecord::class, from, now) else emptyList()
            val rest = if (REST in g) readAll(client, RestingHeartRateRecord::class, from, now) else emptyList()
            val q = days.associate { it.toString() to IntArray(96) }
            // шаги, которые Mi Fitness пишет с телефона, не нужны: свой датчик телефона у нас уже есть
            for (r in steps) if (r.metadata.device?.type != Device.TYPE_PHONE) spread(r.startTime, r.endTime, r.count, zone, q)
            // Mi Fitness без часов считает шаги телефона и пишет их под своим именем.
            // Часы на руке = есть пульс. Оставляем шаги только там, где рядом был пульс.
            maskByWorn(q, hr.flatMap { it.samples }.map { it.time }, zone)
            for (day in days) {
                val date = day.toString()
                val bpm = hr.flatMap { it.samples }
                    .filter { DayStore.dateOf(it.time.toEpochMilli()) == date }
                    .map { it.beatsPerMinute.toInt() }
                    .filter { it in 30..230 }
                val restBpm = rest.filter { DayStore.dateOf(it.time.toEpochMilli()) == date }
                    .maxByOrNull { it.time }?.beatsPerMinute?.toInt() ?: 0
                val h = if (bpm.isEmpty()) null else Hr(bpm.average().toInt(), bpm.min(), bpm.max(), restBpm)
                val arr = q.getValue(date)
                // только если разрешение есть — иначе не затираем
                if (STEPS in g) DayStore.setWatch(c, date, arr, h)
                else DayStore.edit(c, date) { it.hr = h }.also { DayStore.save(c, date) }
                if (arr.any { it > 0 } || h != null) found++
            }
        }

        if (SLEEP in g) {
            // неделя, а не двое суток: Mi Fitness часто отдаёт сон с опозданием (когда его откроют)
            val res = readAll(client, SleepSessionRecord::class, now.minusSeconds(7 * 24 * 3600), now)
            // по дню пробуждения; внутри сессии берём фазы «сон» (без «бодрствования»), если они есть
            val byDay = res.groupBy { DayStore.dateOf(it.endTime.toEpochMilli()) }
            for ((date, sessions) in byDay) {
                val segs = sessions.flatMap { s ->
                    val asleep = s.stages.filter {
                        it.stage != SleepSessionRecord.STAGE_TYPE_AWAKE &&
                            it.stage != SleepSessionRecord.STAGE_TYPE_OUT_OF_BED &&
                            it.stage != SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED
                    }
                    if (asleep.isEmpty()) listOf(Seg(s.startTime.toEpochMilli(), s.endTime.toEpochMilli()))
                    else asleep.map { Seg(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()) }
                }
                if (segs.isNotEmpty()) DayStore.setBandSleep(c, date, segs)
            }
        }
        return found
    }

    /** Что лежит в Health Connect за неделю: по типу и источнику (для проверки, почему нет сна). */
    suspend fun diagnose(c: Context): String {
        if (!available(c)) return "Health Connect недоступен на этом телефоне."
        val g = grantedSet(c)
        val client = HealthConnectClient.getOrCreate(c)
        val now = Instant.now(); val from = now.minusSeconds(7 * 24 * 3600)
        val sb = StringBuilder()
        sb.append("Доступ: шаги ${if (STEPS in g) "да" else "нет"}, сон ${if (SLEEP in g) "да" else "нет"}, пульс ${if (HEART in g) "да" else "нет"}\n\n")
        suspend fun <T : Record> line(name: String, type: KClass<T>, perm: String, extra: (T) -> String) {
            if (perm !in g) { sb.append("$name: нет доступа\n"); return }
            val all = runCatching {
                val out = mutableListOf<T>(); var token: String? = null
                do {
                    val r = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from, now), pageToken = token))
                    out += r.records; token = r.pageToken
                } while (token != null)
                out
            }.getOrElse { sb.append("$name: ошибка ${it.message}\n"); return }
            if (all.isEmpty()) { sb.append("$name: записей нет\n"); return }
            all.groupBy { it.metadata.dataOrigin.packageName }.forEach { (pkg, list) ->
                sb.append("$name: ${list.size} от $pkg${if (list.any { fromWatch(it) }) " (часы ✓)" else ""}\n")
                list.takeLast(2).forEach { sb.append("   ${extra(it)}\n") }
            }
        }
        val fmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault())
        line("Сон", SleepSessionRecord::class, SLEEP) { "${fmt.format(it.startTime)} – ${fmt.format(it.endTime)}, фаз ${it.stages.size}" }
        line("Шаги", StepsRecord::class, STEPS) { "${fmt.format(it.startTime)} – ${fmt.format(it.endTime)}: ${it.count}" }
        line("Пульс", HeartRateRecord::class, HEART) { "${fmt.format(it.startTime)}: ${it.samples.size} замеров" }
        return sb.toString().trim()
    }

    /** Обнулить корзины, где часы не мерили пульс (±35 минут) — значит, их не было на руке. */
    fun maskByWorn(q: Map<String, IntArray>, hrTimes: List<Instant>, zone: ZoneId) {
        val worn = q.mapValues { BooleanArray(96) }
        for (t in hrTimes) {
            var x = t.minusSeconds(35 * 60)
            val end = t.plusSeconds(35 * 60)
            while (x <= end) {
                val z = x.atZone(zone)
                worn[z.toLocalDate().toString()]?.let { it[z.hour * 4 + z.minute / 15] = true }
                x = x.plusSeconds(5 * 60)
            }
        }
        for ((date, arr) in q) {
            val w = worn.getValue(date)
            for (i in 0 until 96) if (!w[i]) arr[i] = 0
        }
    }

    /** Разложить запись шагов по 15-минутным корзинам пропорционально времени. */
    fun spread(start: Instant, end: Instant, count: Long, zone: ZoneId, q: Map<String, IntArray>) {
        if (count <= 0) return
        val total = (end.toEpochMilli() - start.toEpochMilli()).coerceAtLeast(1)
        var t = start
        var given = 0L
        while (t < end || t == start) {
            val z = t.atZone(zone)
            val qs = z.truncatedTo(ChronoUnit.HOURS).plusMinutes((z.minute / 15) * 15L)
            val next = minOf(qs.plusMinutes(15).toInstant(), end)
            val part = if (next >= end) count - given
            else count * (next.toEpochMilli() - t.toEpochMilli()) / total
            val arr = q[z.toLocalDate().toString()]
            val idx = z.hour * 4 + z.minute / 15
            if (arr != null) arr[idx] += part.toInt()
            given += part
            if (next <= t) break
            t = next
        }
    }
}
