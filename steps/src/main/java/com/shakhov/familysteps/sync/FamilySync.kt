package com.shakhov.familysteps.sync

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.shakhov.familysteps.data.DayData
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Place
import com.shakhov.familysteps.data.PlaceStore
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.tracking.Presence
import com.shakhov.familysteps.data.Seg
import com.shakhov.familysteps.tracking.Tracker
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/** Сводка участника семьи (документ families/{код}/members/{uid}). */
data class Member(
    val uid: String,
    val name: String,
    val date: String,
    val steps: Int,
    val goal: Int,
    val walkKm: Double,
    val walkMin: Long,
    val vehMin: Long,
    val vehKm: Double,
    val sleepMin: Long,
    val mode: String,
    val updatedAt: Long,
    val place: String?,
    val placeSince: Long,
    val places: List<Pair<String, Long>>,   // место → минуты сегодня
)

object FamilySync {
    private val db get() = FirebaseFirestore.getInstance()
    private val auth get() = FirebaseAuth.getInstance()

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    suspend fun uid(): String =
        auth.currentUser?.uid ?: auth.signInAnonymously().await().user!!.uid

    fun myUid(): String? = auth.currentUser?.uid

    private fun fam(fid: String) = db.collection("families").document(fid)

    /** Создать семью, вернуть код из 6 символов. */
    suspend fun createFamily(c: Context): String {
        val u = uid()
        repeat(5) {
            val code = (1..6).map { ALPHABET.random() }.joinToString("")
            val ref = fam(code)
            val exists = runCatching { ref.get().await().exists() }.getOrDefault(false)
            if (!exists) {
                ref.set(mapOf("createdBy" to u, "createdAt" to System.currentTimeMillis())).await()
                Prefs.setFamilyId(c, code)
                push(c)
                runCatching { syncPlaces(c) }
                return code
            }
        }
        error("Не удалось создать код")
    }

    /** Войти в семью по коду. */
    suspend fun joinFamily(c: Context, rawCode: String): Boolean {
        uid()
        val code = rawCode.trim().uppercase()
        if (code.length != 6) return false
        val ok = fam(code).get().await().exists()
        if (!ok) return false
        Prefs.setFamilyId(c, code)
        push(c)
        runCatching { syncPlaces(c) }
        return true
    }

    suspend fun leave(c: Context) {
        val fid = Prefs.familyId(c) ?: return
        val u = myUid()
        Prefs.setFamilyId(c, null)
        if (u != null) runCatching { fam(fid).collection("members").document(u).delete().await() }
    }

    /** Отправить сегодняшнюю сводку и почасовые данные. */
    suspend fun push(c: Context) {
        val fid = Prefs.familyId(c) ?: return
        val u = uid()
        val stride = Prefs.strideCm(c)
        val today = DayStore.today()
        val d = DayStore.get(c, today)
        val member = fam(fid).collection("members").document(u)
        member.set(
            mapOf(
                "name" to Prefs.name(c),
                "date" to today,
                "steps" to d.steps,
                "goal" to Prefs.goal(c),
                "walkKm" to d.walkKm(stride),
                "walkMin" to d.walkSec / 60,
                "vehMin" to d.vehSec / 60,
                "vehKm" to d.vehM / 1000.0,
                "bikeMin" to d.bikeSec / 60,
                "bikeKm" to d.bikeM / 1000.0,
                "sleepMin" to (d.sleepMin().takeIf { it > 0 }
                    ?: com.shakhov.familysteps.data.SleepEstimate.forDay(c, today)?.let { (it.end - it.start) / 60_000 } ?: 0L),
                "mode" to Tracker.mode.value.name,
                "updatedAt" to System.currentTimeMillis(),
                "place" to Presence.current(c)?.name,
                "placeSince" to (Presence.current(c)?.since ?: 0L),
                "places" to d.placeTimes().take(6).associate { it.first to it.second / 60_000 },
                "workMin" to d.kindMs(Place.KIND_WORK) / 60_000,
                "homeMin" to d.kindMs(Place.KIND_HOME) / 60_000,
            ),
            SetOptions.merge()
        ).await()
        // история: сегодня и вчера (вчера мог дописаться сон или поздние шаги)
        for (day in listOf(d, DayStore.get(c, java.time.LocalDate.now().minusDays(1).toString()))) {
            member.collection("days").document(day.date).set(dayMap(day, stride)).await()
        }
    }

    private fun dayMap(d: DayData, stride: Int) = mapOf(
        "date" to d.date,
        "steps" to d.steps,
        "hSteps" to d.hSteps.toList(),
        "walkKm" to d.walkKm(stride),
        "walkSec" to d.walkSec,
        "vehSec" to d.vehSec,
        "vehM" to d.vehM,
        "bikeSec" to d.bikeSec,
        "bikeM" to d.bikeM,
        "sleepMin" to d.sleepMin(),
        "sleep" to d.sleep.map { mapOf("s" to it.start, "e" to it.end) },
        "places" to d.placeTimes().take(8).associate { it.first to it.second / 60_000 },
        "workMin" to d.kindMs(Place.KIND_WORK) / 60_000,
    )

    // ---------- общие места семьи ----------

    private fun placesRef(fid: String) = fam(fid).collection("places")

    /** Забрать места семьи (и отправить свои, которых там нет). */
    suspend fun syncPlaces(c: Context) {
        val fid = Prefs.familyId(c) ?: return
        uid()
        val snap = placesRef(fid).get().await()
        val remote = snap.documents.map { s ->
            Place(
                s.id, s.getString("name") ?: "Место", s.getDouble("lat") ?: 0.0, s.getDouble("lon") ?: 0.0,
                (s.getLong("r") ?: 100).toInt(), s.getString("k") ?: Place.KIND_OTHER
            )
        }
        val remoteIds = remote.map { it.id }.toSet()
        val deleted = Prefs.deletedPlaces(c)
        val localOnly = PlaceStore.all(c).filter { it.id !in remoteIds && it.id !in deleted }
        for (p in localOnly) placesRef(fid).document(p.id).set(p.toMap()).await()
        PlaceStore.replaceAll(c, remote + localOnly)
    }

    suspend fun savePlace(c: Context, p: Place) {
        PlaceStore.upsert(c, p)
        relabelToday(c)
        val fid = Prefs.familyId(c) ?: return
        uid()
        placesRef(fid).document(p.id).set(p.toMap()).await()
    }

    suspend fun deletePlace(c: Context, id: String) {
        PlaceStore.delete(c, id)
        Prefs.addDeletedPlace(c, id)
        val fid = Prefs.familyId(c) ?: return
        uid()
        runCatching { placesRef(fid).document(id).delete().await() }
    }

    /** После переименования места — обновить имена в сегодняшних пребываниях. */
    private fun relabelToday(c: Context) {
        val map = PlaceStore.all(c).associateBy { it.id }
        val today = DayStore.today()
        DayStore.edit(c, today) { d ->
            d.visits.forEach { v -> map[v.placeId]?.let { v.name = it.name; v.kind = it.kind } }
        }
        DayStore.save(c, today)
    }

    /** Живой список участников семьи. */
    fun members(fid: String): Flow<List<Member>> = callbackFlow {
        runCatching { uid() }
        val reg = fam(fid).collection("members").addSnapshotListener { snap, _ ->
            if (snap == null) return@addSnapshotListener
            val list = snap.documents.map { s ->
                Member(
                    uid = s.id,
                    name = s.getString("name") ?: "?",
                    date = s.getString("date") ?: "",
                    steps = (s.getLong("steps") ?: 0).toInt(),
                    goal = (s.getLong("goal") ?: 10000).toInt(),
                    walkKm = s.getDouble("walkKm") ?: 0.0,
                    walkMin = s.getLong("walkMin") ?: 0,
                    vehMin = s.getLong("vehMin") ?: 0,
                    vehKm = s.getDouble("vehKm") ?: 0.0,
                    sleepMin = s.getLong("sleepMin") ?: 0,
                    mode = s.getString("mode") ?: "",
                    updatedAt = s.getLong("updatedAt") ?: 0,
                    place = s.getString("place"),
                    placeSince = s.getLong("placeSince") ?: 0,
                    places = ((s.get("places") as? Map<*, *>) ?: emptyMap<Any, Any>()).mapNotNull { (k, v) ->
                        val n = (v as? Number)?.toLong() ?: return@mapNotNull null
                        (k as? String ?: return@mapNotNull null) to n
                    }.sortedByDescending { it.second },
                )
            }
            trySend(list)
        }
        awaitClose { reg.remove() }
    }

    /** История участника за последние n дней. */
    suspend fun memberDays(fid: String, uid: String, n: Int): List<DayData> {
        val snap = fam(fid).collection("members").document(uid).collection("days")
            .orderBy("date", Query.Direction.DESCENDING).limit(n.toLong()).get().await()
        return snap.documents.map { s ->
            DayData(s.getString("date") ?: s.id).apply {
                steps = (s.getLong("steps") ?: 0).toInt()
                (s.get("hSteps") as? List<*>)?.forEachIndexed { i, v ->
                    if (i < 24) hSteps[i] = (v as? Number)?.toInt() ?: 0
                }
                walkKmFixed = s.getDouble("walkKm")
                walkSec = s.getLong("walkSec") ?: 0
                vehSec = s.getLong("vehSec") ?: 0
                vehM = s.getDouble("vehM") ?: 0.0
                bikeSec = s.getLong("bikeSec") ?: 0
                bikeM = s.getDouble("bikeM") ?: 0.0
                (s.get("sleep") as? List<*>)?.forEach { x ->
                    val m = x as? Map<*, *> ?: return@forEach
                    val st = (m["s"] as? Number)?.toLong(); val en = (m["e"] as? Number)?.toLong()
                    if (st != null && en != null) sleep.add(Seg(st, en))
                }
            }
        }
    }
}
