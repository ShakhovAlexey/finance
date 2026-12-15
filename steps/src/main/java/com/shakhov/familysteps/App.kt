package com.shakhov.familysteps

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.shakhov.familysteps.tracking.Watchdog

/** Раньше — Application «Шагов»; теперь вызывается из общего приложения. */
object StepsInit {
    fun init(app: Application) {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(App.CHANNEL, "Подсчёт шагов", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                description = "Постоянное уведомление, пока приложение считает шаги"
            }
        )
        com.shakhov.familysteps.tracking.Notifier.createChannels(app)
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = "FamilySteps/1.0"
            osmdroidBasePath = java.io.File(app.cacheDir, "osm")
            osmdroidTileCache = java.io.File(app.cacheDir, "osm/tiles")
        }
        Watchdog.schedule(app)
    }

}

object App { const val CHANNEL = "tracking" }
