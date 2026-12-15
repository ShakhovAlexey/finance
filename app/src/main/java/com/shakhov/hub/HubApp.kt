package com.shakhov.hub

import android.app.Application
import androidx.work.Configuration
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.shakhov.familysteps.ui.StepsHost

class HubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Семейная база «Шагов» (Firebase). Подключаем вручную: файл google-services.json
        // привязан к старому пакету «Шагов», а у общего приложения пакет «Финансов».
        if (FirebaseApp.getApps(this).isEmpty()) runCatching {
            FirebaseApp.initializeApp(
                this,
                FirebaseOptions.Builder()
                    .setProjectId("family-steps-dede6")
                    .setApplicationId("1:891319916035:android:b0c6c1bab9926a89dd2036")
                    .setApiKey("AIzaSyBiCQHcah8vog6D-hmwc_f4WaaTwfhz1tk")
                    .setGcmSenderId("891319916035")
                    .setStorageBucket("family-steps-dede6.firebasestorage.app")
                    .build()
            )
        }
        // На телефоне WorkManager запускается сам; на всякий случай (и в тестах) — вручную.
        if (!WorkManager.isInitialized()) WorkManager.initialize(this, Configuration.Builder().build())
        StepsHost.init(this)
    }
}
