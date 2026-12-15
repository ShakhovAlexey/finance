package com.shakhov.familysteps.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.SleepSegmentRequest
import com.shakhov.familysteps.data.Mode
import kotlinx.coroutines.flow.MutableStateFlow

/** Общее состояние в процессе приложения. */
object Tracker {
    val mode = MutableStateFlow(Mode.STILL)
    val running = MutableStateFlow(false)
    val gpsOn = MutableStateFlow(false)

    fun has(c: Context, p: String) =
        ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    fun hasActivity(c: Context) =
        Build.VERSION.SDK_INT < 29 || has(c, Manifest.permission.ACTIVITY_RECOGNITION)

    fun hasLocation(c: Context) = has(c, Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBgLocation(c: Context) =
        hasLocation(c) && (Build.VERSION.SDK_INT < 29 || has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    fun hasNotifications(c: Context) =
        Build.VERSION.SDK_INT < 33 || has(c, Manifest.permission.POST_NOTIFICATIONS)

    fun hasStepSensor(c: Context): Boolean {
        val sm = c.getSystemService(SensorManager::class.java)
        return sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
    }

    private fun pi(c: Context, code: Int, action: String): PendingIntent {
        val i = Intent(c, ActivityReceiver::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(c, code, i, flags)
    }

    /** Подписка Google на смену активности (пешком / транспорт / велосипед / на месте) и на сон. */
    @SuppressLint("MissingPermission")
    fun registerActivityUpdates(c: Context) {
        if (!hasActivity(c)) return
        val types = listOf(
            DetectedActivity.WALKING, DetectedActivity.RUNNING, DetectedActivity.ON_BICYCLE,
            DetectedActivity.IN_VEHICLE, DetectedActivity.STILL
        )
        val transitions = types.flatMap { t ->
            listOf(
                ActivityTransition.Builder().setActivityType(t)
                    .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build()
            )
        }
        val client = ActivityRecognition.getClient(c)
        runCatching {
            client.requestActivityTransitionUpdates(
                ActivityTransitionRequest(transitions), pi(c, 1, ActivityReceiver.ACTION_TRANSITION)
            )
        }
        runCatching {
            client.requestSleepSegmentUpdates(
                pi(c, 2, ActivityReceiver.ACTION_SLEEP),
                SleepSegmentRequest.getDefaultSleepSegmentRequest()
            )
        }
    }
}
