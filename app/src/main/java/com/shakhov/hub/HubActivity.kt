package com.shakhov.hub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shakhov.familysteps.ui.AppRoot as StepsRoot
import com.shakhov.familysteps.ui.AppTheme as StepsTheme
import com.shakhov.familysteps.ui.StepsHost
import com.shakhov.finance.App as FinanceRoot
import com.shakhov.finance.FinanceHost
import com.shakhov.salary.SalaryApi
import java.text.SimpleDateFormat
import java.util.Locale

/** Разделы нижней панели. */
enum class Tab(val key: String, val title: String, val icon: ImageVector) {
    Home("home", "Главная", Icons.Filled.Home),
    Salary("salary", "Зарплата", Icons.Filled.Work),
    Finance("finance", "Финансы", Icons.Filled.AccountBalanceWallet),
    Steps("steps", "Шаги", Icons.AutoMirrored.Filled.DirectionsWalk);

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

class HubActivity : ComponentActivity() {
    private val tab = mutableStateOf(Tab.Home)
    internal lateinit var salary: SalaryWeb

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        FinanceHost.init(this)
        salary = SalaryWeb(this)
        savedInstanceState?.getString("tab")?.let { Tab.of(it) }?.let { tab.value = it }
        handle(intent)

        // «Назад»: внутри страницы зарплаты — по её истории, в остальных вкладках — на Главную.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    tab.value == Tab.Salary && salary.back() -> Unit
                    tab.value != Tab.Home -> tab.value = Tab.Home
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
                }
            }
        })

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)

        setContent { Hub(tab.value, onTab = { tab.value = it }, salary = salary) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Уведомления и виджеты открывают нужную вкладку: extra "hub" = salary / finance / steps. */
    private fun handle(i: Intent?) {
        Tab.of(i?.getStringExtra("hub"))?.let { tab.value = it }
        StepsHost.handleIntent(i)
        sharedPdfs(i).takeIf { it.isNotEmpty() }?.let { uris ->
            tab.value = Tab.Salary
            salary.importPdfs(uris)
            i?.action = null   // чтобы при повороте экрана не загрузить второй раз
        }
    }

    /** «Поделиться» → «Мой центр» из Telegram, почты и т.п.: один или несколько PDF. */
    @Suppress("DEPRECATION")
    private fun sharedPdfs(i: Intent?): List<android.net.Uri> = when (i?.action) {
        Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM) as? android.net.Uri)
        Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> emptyList()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("tab", tab.value.key)
    }

    override fun onResume() {
        super.onResume()
        StepsHost.onResume(this)
        // обновления проверяем при каждом открытии, а не только при запуске
        lifecycleScope.launch { com.shakhov.finance.Updater.check(this@HubActivity) }
    }

    override fun onPause() {
        StepsHost.onPause(this)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        FinanceHost.onStop(this)
    }
}

@Composable
fun Hub(tab: Tab, onTab: (Tab) -> Unit, salary: SalaryWeb) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF81C784)) else lightColorScheme(primary = Color(0xFF2E7D32))
    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(selected = tab == t, onClick = { onTab(t) },
                            icon = { Icon(t.icon, t.title) }, label = { Text(t.title, maxLines = 1, fontSize = 11.sp) })
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    Tab.Home -> HomeScreen(onTab)
                    Tab.Salary -> AndroidView(
                        factory = {
                            salary.container.also {
                                (it.parent as? ViewGroup)?.removeView(it)
                                it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    Tab.Finance -> FinanceRoot()
                    Tab.Steps -> StepsTheme { StepsRoot() }
                }
            }
        }
    }
}

// ============================ Главная ============================

/** Перечитывать данные каждый раз, когда приложение снова на экране. */
@Composable
private fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return tick
}

private fun money(v: Double) = "%,.0f ₪".format(Locale("ru"), v).replace(',', ' ')

@Composable
fun HomeScreen(onTab: (Tab) -> Unit) {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val shift = remember(tick) { SalaryApi.nextShift(c) }
    val hasSalary = remember(tick) { SalaryApi.hasData(c) }
    val net = remember(tick) { SalaryApi.net(c) }
    val (income, expense) = remember(tick) { runCatching { FinanceHost.monthTotals(c) }.getOrDefault(0.0 to 0.0) }
    val stepsOn = remember(tick) { StepsHost.isSetUp(c) }
    val (steps, goal, km) = remember(tick) { runCatching { StepsHost.today(c) }.getOrDefault(Triple(0, 10000, 0.0)) }
    val today = remember(tick) { SimpleDateFormat("EEEE, d MMMM", Locale("ru")).format(System.currentTimeMillis()) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(today.replaceFirstChar { it.uppercase() }, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        com.shakhov.finance.UpdateBanner()

        HomeCard(Tab.Salary, "Работа", onTab) {
            if (!hasSalary) {
                Hint("Открой «Зарплату» один раз — сюда придут смены и сумма.")
            } else {
                Text(shift?.optString("label")?.ifEmpty { null } ?: "Смен впереди нет", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                shift?.optString("alarm")?.takeIf { it.isNotEmpty() }?.let { Hint(it) }
                if (net.isNotEmpty()) Text("Зарплата за месяц: $net", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
        }

        HomeCard(Tab.Finance, "Деньги в этом месяце", onTab) {
            Row { Text("Доходы", Modifier.weight(1f)); Text(money(income), fontWeight = FontWeight.SemiBold) }
            Row { Text("Расходы", Modifier.weight(1f)); Text(money(expense), fontWeight = FontWeight.SemiBold) }
            Row { Text("Остаток", Modifier.weight(1f)); Text(money(income - expense), fontWeight = FontWeight.Bold) }
        }

        HomeCard(Tab.Steps, "Шаги сегодня", onTab) {
            if (!stepsOn) Hint("Открой «Шаги», чтобы настроить подсчёт.")
            else {
                Text("$steps из $goal", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(progress = { (steps.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Hint("%.1f км пешком".format(Locale("ru"), km))
            }
        }
    }
}

@Composable
private fun HomeCard(tab: Tab, title: String, onTab: (Tab) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().clickable { onTab(tab) }) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(tab.icon, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("›", color = MaterialTheme.colorScheme.outline, fontSize = 20.sp)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun Hint(t: String) = Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
