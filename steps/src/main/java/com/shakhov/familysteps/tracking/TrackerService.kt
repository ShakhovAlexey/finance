package com.shakhov.familysteps.tracking

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.shakhov.familysteps.App
import com.shakhov.familysteps.R
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Mode
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.sync.FamilySync
import com.shakhov.familysteps.ui.StepsNav
import com.shakhov.familysteps.ui.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.tasks.await
import com.google.android.gms.location.CurrentLocationRequest
import com.shakhov.familysteps.data.Band
import com.shakhov.familysteps.data.Work
import com.shakhov.familysteps.widget.StepsWidget

/**
 * Фоновый сервис: шаги с датчика, время пешком/в транспорте, километры по GPS в транспорте.
 */
class TrackerService : Service(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var sm: SensorManager
    private var mode = Mode.STILL
    private var lastAccrue = System.currentTimeMillis()
    private var lastLoc: Location? = null
    private var lastSync = 0L
    private var dirty = true
    private var withLocation = false
    private var familyJob: Job? = null
    private var familyId: String? = null
    private var lastBand = 0L

    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val locCb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            r.locations.forEach { onLocation(it) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        Tracker.running.value = true
        sm = getSystemService(SensorManager::class.java)
        sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
            // батчинг до 60 с: экономит батарею, шаги не теряются
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, 60_000_000)
        }
        mode = runCatching { Mode.valueOf(Prefs.lastMode(this)) }.getOrDefault(Mode.STILL)
        Tracker.mode.value = mode
        Tracker.registerActivityUpdates(this)

        scope.launch {
            Tracker.mode.collect { m -> if (m != mode) switchMode(m) }
        }
        scope.launch {
            while (true) {
                delay(60_000)
                tick()
            }
        }
        // где человек: замер раз в 5 минут
        scope.launch {
            delay(5_000)
            while (true) {
                runCatching { samplePresence() }
                delay(5 * 60_000)
            }
        }
        updateGps()
        watchFamily()
    }

    @SuppressLint("MissingPermission")
    private var lastSample = 0L

    private suspend fun samplePresence(force: Boolean = false) {
        val t0 = System.currentTimeMillis()
        if (force && t0 - lastSample < 60_000) return
        lastSample = t0
        if (!Tracker.hasLocation(this)) return
        val req = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_BALANCED_POWER_ACCURACY)
            .setMaxUpdateAgeMillis(2 * 60_000)
            .build()
        val loc = runCatching { fused.getCurrentLocation(req, null).await() }.getOrNull() ?: return
        val moving = mode == Mode.VEHICLE || mode == Mode.BIKE || (loc.hasSpeed() && loc.speed > 3f)
        val changed = Presence.onSample(this, loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis(), moving)
        runCatching { Presence.nameUnknown(this) }
        Work.autoShift(this)
        DayStore.save(this, DayStore.today())
        if (changed) {
            dirty = false
            lastSync = System.currentTimeMillis()
            runCatching { FamilySync.push(this) }
            updateNotification()
            StepsWidget.update(this)
        }
    }

    /** Слушаем семью, чтобы показать «пришла в школу». */
    private fun watchFamily() {
        val fid = Prefs.familyId(this)
        if (fid == familyId && familyJob != null) return
        familyJob?.cancel()
        familyId = fid
        Notifier.resetFamily()
        if (fid == null) return
        familyJob = scope.launch {
            runCatching {
                FamilySync.members(fid).collect { list ->
                    Notifier.onFamily(this@TrackerService, list, FamilySync.myUid())
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // разрешения могли появиться — обновим тип сервиса и подписки
        if (!withLocation && Tracker.hasLocation(this)) goForeground()
        Tracker.registerActivityUpdates(this)
        updateGps()
        watchFamily()
        // приложение открыли — свежий замер места, не дожидаясь 5 минут
        if (intent?.action == ACTION_SAMPLE) scope.launch { runCatching { samplePresence(force = true) } }
        return START_STICKY
    }

    override fun onDestroy() {
        tick()
        Tracker.running.value = false
        Tracker.gpsOn.value = false
        runCatching { sm.unregisterListener(this) }
        runCatching { fused.removeLocationUpdates(locCb) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        DayStore.saveAll(this)
        super.onTaskRemoved(rootIntent)
    }

    // ---------- шаги ----------

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type != Sensor.TYPE_STEP_COUNTER) return
        val raw = e.values[0].toLong()
        val last = Prefs.lastRaw(this)
        val delta = when {
            last < 0 -> 0L                  // первый запуск: точка отсчёта
            raw >= last -> raw - last
            else -> raw                     // телефон перезагружался — счётчик обнулился
        }
        Prefs.setLastRaw(this, raw)
        if (delta <= 0 || delta > 30_000) return
        // реальное время события (при выключенном экране события приходят пачкой позже)
        val now = System.currentTimeMillis()
        val ageMs = ((android.os.SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000)
            .coerceIn(0, 6 * 3600_000L)
        val at = now - ageMs
        val date = DayStore.dateOf(at)
        val q = DayStore.quarterOf(at)
        DayStore.edit(this, date) { d ->
            d.qPhone[q] += delta.toInt()
            d.recompute()
        }
        dirty = true
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---------- режим движения ----------

    private fun switchMode(m: Mode) {
        accrue()
        mode = m
        lastLoc = null
        updateGps()
        dirty = true
    }

    /** Добавить прошедшее время к текущему режиму. */
    private fun accrue() {
        val now = System.currentTimeMillis()
        val sec = ((now - lastAccrue) / 1000).coerceAtLeast(0)
        lastAccrue = now
        if (sec == 0L) return
        val date = DayStore.dateOf(now)
        DayStore.edit(this, date) { d ->
            when (mode) {
                Mode.WALK -> d.walkSec += sec
                Mode.VEHICLE -> d.vehSec += sec
                Mode.BIKE -> d.bikeSec += sec
                Mode.STILL -> {}
            }
        }
    }

    // ---------- GPS: только когда едем ----------

    @SuppressLint("MissingPermission")
    private fun updateGps() {
        val need = (mode == Mode.VEHICLE || mode == Mode.BIKE) && Tracker.hasLocation(this)
        if (need && !Tracker.gpsOn.value) {
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000)
                .setMinUpdateDistanceMeters(20f)
                .build()
            runCatching {
                fused.requestLocationUpdates(req, locCb, Looper.getMainLooper())
                Tracker.gpsOn.value = true
            }
        } else if (!need && Tracker.gpsOn.value) {
            runCatching { fused.removeLocationUpdates(locCb) }
            Tracker.gpsOn.value = false
            lastLoc = null
        }
    }

    private fun onLocation(l: Location) {
        if (l.accuracy > 50f) return
        val prev = lastLoc
        lastLoc = l
        if (prev == null) return
        val dist = prev.distanceTo(l).toDouble()
        val dt = (l.time - prev.time) / 1000.0
        if (dt <= 0 || dist / dt > 70.0) return  // > 250 км/ч — скачок GPS
        val date = DayStore.dateOf(l.time)
        val hour = DayStore.hourOf(l.time)
        DayStore.edit(this, date) { d ->
            when (mode) {
                Mode.VEHICLE -> { d.vehM += dist; d.hVehM[hour] += dist }
                Mode.BIKE -> d.bikeM += dist
                else -> {}
            }
        }
        dirty = true
    }

    // ---------- раз в минуту ----------

    private fun tick() {
        accrue()
        DayStore.saveAll(this)
        updateNotification()
        StepsWidget.update(this)
        val t = System.currentTimeMillis()
        if (t - lastBand > 15 * 60_000) {
            lastBand = t
            scope.launch { runCatching { Band.sync(this@TrackerService) } }
        }
        val now = System.currentTimeMillis()
        if (dirty && now - lastSync > 5 * 60_000) {
            lastSync = now
            dirty = false
            scope.launch { runCatching { FamilySync.push(this@TrackerService) } }
        }
    }

    // ---------- уведомление ----------

    private fun buildNotification(): Notification {
        val d = DayStore.get(this, DayStore.today())
        val km = d.walkKm(Prefs.strideCm(this))
        val text = buildString {
            Presence.current(this@TrackerService)?.let { append("${it.name} · ") }
            append("пешком ${Fmt.km(km)}")
            if (d.vehSec > 60) append(" · транспорт ${Fmt.dur(d.vehSec)}")
        }
        val open = PendingIntent.getActivity(
            this, 0, StepsNav.open(this, 0),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, App.CHANNEL)
            .setSmallIcon(R.drawable.ic_foreground)
            .setContentTitle("${Fmt.steps(d.steps)} шагов")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private fun updateNotification() {
        runCatching {
            getSystemService(android.app.NotificationManager::class.java)
                .notify(NOTIF_ID, buildNotification())
        }
    }

    private fun goForeground() {
        var type = 0
        if (Build.VERSION.SDK_INT >= 29) {
            if (Build.VERSION.SDK_INT >= 34) {
                if (Tracker.hasActivity(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            }
            if (Tracker.hasLocation(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        val n = buildNotification()
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, n, type)
            withLocation = type and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0
        } catch (e: Exception) {
            // запуск из фона без разрешения «геолокация всегда» — работаем без GPS
            val noLoc = type and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION.inv()
            runCatching { ServiceCompat.startForeground(this, NOTIF_ID, n, noLoc) }
            withLocation = false
        }
    }

    companion object {
        private const val NOTIF_ID = 7

        const val ACTION_SAMPLE = "com.shakhov.familysteps.SAMPLE"

        fun start(c: Context, sampleNow: Boolean = false) {
            if (!Tracker.hasActivity(c)) return
            runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    c, Intent(c, TrackerService::class.java).apply { if (sampleNow) action = ACTION_SAMPLE }
                )
            }
        }
    }
}
