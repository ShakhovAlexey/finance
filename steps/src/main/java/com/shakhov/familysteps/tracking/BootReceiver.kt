package com.shakhov.familysteps.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.shakhov.familysteps.data.Prefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (!Prefs.setupDone(c)) return
        TrackerService.start(c)
        Watchdog.schedule(c)
    }
}
