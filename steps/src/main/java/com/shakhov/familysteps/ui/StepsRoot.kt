package com.shakhov.familysteps.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.sync.FamilySync
import com.shakhov.familysteps.tracking.TrackerService
import kotlinx.coroutines.launch

object MainNav { val tab = kotlinx.coroutines.flow.MutableStateFlow(0) }

/** Как открыть общее приложение на вкладке «Шаги» (или «Зарплата») — из уведомлений и виджета. */
object StepsNav {
    fun open(c: Context, tab: Int): Intent = hub(c, "steps").putExtra("tab", tab)
    fun salary(c: Context): Intent = hub(c, "salary")
    private fun hub(c: Context, where: String): Intent =
        (c.packageManager.getLaunchIntentForPackage(c.packageName) ?: Intent())
            .putExtra("hub", where)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

/** Жизненный цикл «Шагов» внутри общего приложения (раньше был в их собственной MainActivity). */
object StepsHost {
    fun init(app: Application) = com.shakhov.familysteps.StepsInit.init(app)

    /** Открыли приложение с вкладкой «Шаги» из уведомления/виджета. */
    fun handleIntent(intent: Intent?) {
        if (intent?.hasExtra("tab") == true) MainNav.tab.value = intent.getIntExtra("tab", 0)
    }

    /** График смен текстом (как из «Поделиться» в «Зарплате»). Возвращает число смен или -1. */
    fun importPlan(c: Context, text: String): Int =
        com.shakhov.familysteps.data.Plan.import(c, text).also { if (it >= 0) MainNav.tab.value = 0 }

    fun onResume(a: ComponentActivity) {
        if (!Prefs.setupDone(a)) return
        TrackerService.start(a, sampleNow = true)
        a.lifecycleScope.launch { runCatching { FamilySync.push(a) } }
        a.lifecycleScope.launch { runCatching { FamilySync.syncPlaces(a) } }
        a.lifecycleScope.launch { runCatching { com.shakhov.familysteps.data.Band.sync(a) } }
    }

    fun onPause(c: Context) = DayStore.saveAll(c)

    /** Для главной: шаги сегодня, цель, км. */
    fun today(c: Context): Triple<Int, Int, Double> {
        val d = DayStore.get(c, DayStore.today())
        return Triple(d.steps, Prefs.goal(c), d.walkKm(Prefs.strideCm(c)))
    }
    fun isSetUp(c: Context) = Prefs.setupDone(c)

    /** Для главной: в среднем шагов в день за этот месяц (дни, когда что-то посчитано). */
    fun monthAvg(c: Context): Int {
        val t = java.time.LocalDate.now()
        val days = (1..t.dayOfMonth).map { DayStore.get(c, t.withDayOfMonth(it).toString()).steps }.filter { it > 0 }
        return if (days.isEmpty()) 0 else days.average().toInt()
    }

    /** Для главной: сон сегодня — минуты и время «лёг–встал» (мс) или null. */
    fun sleepToday(c: Context): Triple<Long, Long, Long>? {
        val d = DayStore.get(c, DayStore.today())
        val r = d.sleepRange() ?: return null
        return Triple(d.sleepMin(), r.start, r.end)
    }
}

/** Весь интерфейс «Шагов». topTabs = вкладки сверху (в общем приложении нижняя панель — общая). */
@Composable
fun AppRoot() {
    val c = LocalContext.current
    var setup by remember { mutableStateOf(Prefs.setupDone(c)) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!setup) {
            SetupScreen(onDone = {
                Prefs.setSetupDone(c)
                TrackerService.start(c)
                setup = true
            })
        } else {
            MainTabs()
        }
    }
}

@Composable
private fun MainTabs() {
    val tab by MainNav.tab.collectAsState()
    val items = listOf(
        "Сегодня" to Icons.Filled.Home,
        "Семья" to Icons.Filled.Face,
        "История" to Icons.Filled.DateRange,
        "Настройки" to Icons.Filled.Settings,
    )
    // Нижняя панель теперь общая для всего приложения, поэтому разделы «Шагов» — вкладками сверху.
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
            items.forEachIndexed { i, (label, icon) ->
                Tab(selected = tab == i, onClick = { MainNav.tab.value = i },
                    text = { Text(label, maxLines = 1) }, icon = { Icon(icon, label) })
            }
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> TodayScreen()
                1 -> FamilyScreen()
                2 -> HistoryScreen()
                else -> SettingsScreen()
            }
        }
    }
}
