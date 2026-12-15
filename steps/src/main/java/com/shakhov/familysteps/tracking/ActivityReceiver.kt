package com.shakhov.familysteps.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.SleepSegmentEvent
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Mode
import com.shakhov.familysteps.data.Prefs

class ActivityReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (ActivityTransitionResult.hasResult(intent)) {
            val res = ActivityTransitionResult.extractResult(intent) ?: return
            val last = res.transitionEvents.lastOrNull() ?: return
            val m = when (last.activityType) {
                DetectedActivity.WALKING, DetectedActivity.RUNNING, DetectedActivity.ON_FOOT -> Mode.WALK
                DetectedActivity.ON_BICYCLE -> Mode.BIKE
                DetectedActivity.IN_VEHICLE -> Mode.VEHICLE
                else -> Mode.STILL
            }
            Prefs.setLastMode(c, m)
            Tracker.mode.value = m
            if (!Tracker.running.value) TrackerService.start(c)
        }
        if (SleepSegmentEvent.hasEvents(intent)) {
            SleepSegmentEvent.extractEvents(intent)
                .filter { it.status == SleepSegmentEvent.STATUS_SUCCESSFUL }
                .forEach { DayStore.addSleep(c, it.startTimeMillis, it.endTimeMillis) }
        }
    }

    companion object {
        const val ACTION_TRANSITION = "com.shakhov.familysteps.TRANSITION"
        const val ACTION_SLEEP = "com.shakhov.familysteps.SLEEP"
    }
}
