package com.shakhov.familysteps.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shakhov.familysteps.tracking.Tracker
import com.shakhov.familysteps.data.Band
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import com.shakhov.familysteps.tracking.TrackerService

fun ignoresBattery(c: Context): Boolean =
    c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true

@SuppressLint("BatteryLife")
fun openBatterySettings(c: Context) {
    runCatching {
        c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
    }.onFailure { openAppSettings(c) }
}

fun openAppSettings(c: Context) {
    runCatching {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Экран автозапуска MIUI / HyperOS. */
fun openAutostart(c: Context) {
    val candidates = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.miui.securitycenter", "com.miui.powercenter.autostart.AutoStartManagementActivity"),
    )
    for (cn in candidates) {
        val ok = runCatching {
            c.startActivity(Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (ok) return
    }
    openAppSettings(c)
}

@Composable
fun PermissionsBlock() {
    val c = LocalContext.current
    var ver by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ver++ }
    val after: (Any) -> Unit = { ver++; TrackerService.start(c) }

    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions(), after)
    val locLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions(), after)
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), after)

    @Suppress("UNUSED_VARIABLE") val v = ver
    Section("Разрешения") {
        PermRow("Физическая активность и уведомления", "шаги, пешком/транспорт, сон",
            Tracker.hasActivity(c) && Tracker.hasNotifications(c)) {
            val list = buildList {
                if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (list.isEmpty()) openAppSettings(c) else activityLauncher.launch(list.toTypedArray())
        }
        PermRow("Геолокация", "км в транспорте", Tracker.hasLocation(c)) {
            locLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        if (Tracker.hasLocation(c) && Build.VERSION.SDK_INT >= 29) {
            PermRow("Геолокация «Разрешить всегда»", "чтобы км считались с выключенным экраном",
                Tracker.hasBgLocation(c)) {
                bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        }
        PermRow("Батарея без ограничений", "иначе Xiaomi усыпит подсчёт", ignoresBattery(c)) {
            openBatterySettings(c)
        }
        BandRow()
        PermRow("Автозапуск (Xiaomi)", "включи переключатель для «Шаги»", null) { openAutostart(c) }
        PermRow("Контроль активности (Xiaomi)", "Экономия батареи → «Нет ограничений»", null) { openAppSettings(c) }
    }
}

@Composable
private fun PermRow(title: String, sub: String, ok: Boolean?, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Hint(sub)
        }
        if (ok == true) Text("✓", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        else OutlinedButton(onClick = onClick) { Text(if (ok == null) "Открыть" else "Дать") }
    }
}

/** Часы: Mi Fitness → Health Connect → «Шаги» (шаги, сон, пульс). */
@Composable
fun BandRow() {
    val c = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var granted by remember { mutableStateOf<Boolean?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    androidx.compose.runtime.LaunchedEffect(refresh) { granted = Band.granted(c) }
    val launcher = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { refresh++; scope.launch { runCatching { Band.sync(c) } } }
    val status = Band.status(c)
    when {
        status == androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE ->
            PermRow("Часы: шаги, сон, пульс", "Mi Fitness → Health Connect", granted == true) {
                launcher.launch(Band.PERMISSIONS)
            }
        status == androidx.health.connect.client.HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
            PermRow("Часы: шаги, сон, пульс", "нужно обновить Health Connect", false) {
                runCatching {
                    c.startActivity(Intent(Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=com.google.android.apps.healthdata")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        else -> {}
    }
}
