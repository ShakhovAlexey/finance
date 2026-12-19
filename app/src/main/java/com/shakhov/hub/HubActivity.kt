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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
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
    // Тёмная тема, как в макете «Г · Месяц и день»
    val scheme = darkColorScheme(
        primary = Color(0xFF86EFAC), background = Bg, surface = Color(0xFF0F121B),
        surfaceContainer = Color(0xFF0F121B), onSurface = Ink, onBackground = Ink, outline = Muted
    )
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

private fun money(v: Double) = "%,.0f ₪".format(Locale("ru"), v).replace(',', ' ').replace('\u00a0', ' ')

private val Bg = Color(0xFF0B0D14)
private val Card = Color(0xFF151926)
private val Inner = Color(0xFF1C2132)
private val Ink = Color(0xFFEEF0F6)
private val Muted = Color(0xFF9AA0B4)
private val Gold = Color(0xFFFBBF24)
private val Green = Color(0xFF4ADE80)
private val Blue = Color(0xFF60A5FA)

/** «Нетто за декабрь: 11 142 ₪ · 192 ч» → (11142, 192). */
internal fun parseNet(s: String): Pair<Double?, Int?> {
    // разделитель тысяч в WebView бывает пробелом, неразрывным, узким неразрывным, запятой или точкой
    val m = Regex("""(\d[\d\s\u00a0\u202f,.]*)\s*₪\D*?(\d+)\s*ч""").find(s)
    val net = m?.groupValues?.get(1)?.filter { it.isDigit() }?.toDoubleOrNull()
    return net to m?.groupValues?.get(2)?.toIntOrNull()
}

/** Подсказка по бонусу работодателя: 200–220 ч → 500 ₪, 221–240 ч → 1000 ₪. */
private fun bonusHint(h: Int): String = when {
    h < 200 -> "До бонуса 500 ₪ — ${200 - h} ч"
    h < 221 -> "Бонус 500 ₪ есть · до 1000 ₪ — ${221 - h} ч"
    else -> "Бонус 1000 ₪ есть"
}

@Composable
fun HomeScreen(onTab: (Tab) -> Unit) {
    val c = LocalContext.current
    val tick = rememberResumeTick()
    val ru = Locale("ru")
    val shift = remember(tick) { SalaryApi.nextShift(c) }
    val hasSalary = remember(tick) { SalaryApi.hasData(c) }
    val (net, hours) = remember(tick) { parseNet(SalaryApi.net(c)) }
    val (income, expense) = remember(tick) { runCatching { FinanceHost.monthTotals(c) }.getOrDefault(0.0 to 0.0) }
    val (todaySpent, lastShop) = remember(tick) { runCatching { FinanceHost.today(c) }.getOrDefault(0.0 to "") }
    val stepsOn = remember(tick) { StepsHost.isSetUp(c) }
    val (steps, goal, _) = remember(tick) { runCatching { StepsHost.today(c) }.getOrDefault(Triple(0, 10000, 0.0)) }
    val avg = remember(tick) { runCatching { StepsHost.monthAvg(c) }.getOrDefault(0) }
    val sleep = remember(tick) { runCatching { StepsHost.sleepToday(c) }.getOrNull() }
    val cal = remember(tick) { java.util.Calendar.getInstance() }
    val today = SimpleDateFormat("EEEE, d MMMM", ru).format(cal.time).replaceFirstChar { it.uppercase() }
    val month = SimpleDateFormat("LLLL", ru).format(cal.time).uppercase(ru)
    val daysLeft = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH) - cal.get(java.util.Calendar.DAY_OF_MONTH)
    // «бюджет» месяца: пришедшие доходы, а пока зарплаты нет — нетто из калькулятора
    val budget = if (income > 0) income else net ?: 0.0
    val hm = SimpleDateFormat("HH:mm", ru)

    Column(Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text(today, fontSize = 13.sp, color = Muted)
            Text("Мой центр", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
        }
        com.shakhov.finance.UpdateBanner()

        // ── Месяц ──
        Block(onClick = { onTab(Tab.Salary) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(month, Modifier.weight(1f))
                Text(if (daysLeft == 0) "последний день" else "осталось $daysLeft дн.", fontSize = 12.sp, color = Muted)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Ring(Modifier.weight(1f), (hours ?: 0) / 240f, Gold, hours?.toString() ?: "—", "часов из 240") { onTab(Tab.Salary) }
                Ring(Modifier.weight(1f), if (budget > 0) (expense / budget).toFloat() else 0f, Green,
                    if (budget > 0) "${(expense * 100 / budget).toInt()}%" else "—", "потрачено") { onTab(Tab.Finance) }
                Ring(Modifier.weight(1f), if (stepsOn) avg / goal.coerceAtLeast(1).toFloat() else 0f, Blue,
                    if (!stepsOn || avg == 0) "—" else if (avg >= 1000) "%.1fк".format(ru, avg / 1000.0) else "$avg", "шагов в день") { onTab(Tab.Steps) }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Mini(Modifier.weight(1f), "Нетто", net?.let { money(it) } ?: "—", Ink)
                Mini(Modifier.weight(1f), "Остаток", if (budget > 0) money(budget - expense) else "—", Color(0xFF86EFAC))
            }
            if (hours != null) { Spacer(Modifier.height(10.dp)); Text(bonusHint(hours), fontSize = 12.sp, color = Color(0xFFD6C58F)) }
            if (!hasSalary) { Spacer(Modifier.height(8.dp)); Text("Открой «Зарплату» один раз — сюда придут часы и нетто.", fontSize = 12.sp, color = Muted) }
        }

        // ── Сегодня ──
        Block(onClick = { onTab(Tab.Steps) }) {
            Label("СЕГОДНЯ")
            Spacer(Modifier.height(10.dp))
            Line("Сон", sleep?.let { (min, a, b) -> "${min / 60} ч ${min % 60} м · ${hm.format(a)}–${hm.format(b)}" } ?: "нет данных")
            Spacer(Modifier.height(10.dp))
            Line("Шаги", if (stepsOn) "%,d / %,d".format(ru, steps, goal).replace('\u00a0', ' ') else "не настроены")
            if (stepsOn) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { (steps.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    Modifier.fillMaxWidth().height(6.dp), color = Blue, trackColor = Color(0xFF262C40), drawStopIndicator = {})
            }
            Spacer(Modifier.height(10.dp))
            Line("Траты", if (todaySpent > 0) "−${money(todaySpent)}" + (if (lastShop.isNotBlank()) " · $lastShop" else "") else "нет",
                onClick = { onTab(Tab.Finance) })
        }

        // ── Следующая смена ──
        if (shift != null) {
            val st = shift.optLong("start"); val en = shift.optLong("end")
            val label = shift.optString("label")
            val kind = label.substringAfter(" · ").substringBefore(" ").ifBlank { "Смена" }
            val name = label.substringAfter(" · ").substringBeforeLast(" ")   // «День 12ч»
            val dayFmt = SimpleDateFormat("EEE, d MMM", ru)
            val isTomorrow = dayStartOf(st) - dayStartOf(System.currentTimeMillis()) == 86_400_000L
            val isToday = dayStartOf(st) == dayStartOf(System.currentTimeMillis())
            val whenTxt = when { isToday -> "Сегодня"; isTomorrow -> "Завтра"; else -> dayFmt.format(st).replaceFirstChar { it.uppercase() } }
            val alarm = shift.optString("alarm").replace("⏰", "").trim()
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF2A2412))
                .border(1.dp, Color(0xFF4A3D14), RoundedCornerShape(22.dp)).clickable { onTab(Tab.Salary) }.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(whenTxt + if (alarm.isNotEmpty()) " · будильник $alarm" else "", fontSize = 12.sp, color = Color(0xFFFCD34D))
                Text("${name.ifBlank { kind }} · ${hm.format(st)}–${hm.format(en)}", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

private fun dayStartOf(ts: Long) = java.util.Calendar.getInstance().apply {
    timeInMillis = ts; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis

@Composable
private fun Block(onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Card).clickable(onClick = onClick).padding(16.dp), content = content)

@Composable
private fun Label(t: String, modifier: Modifier = Modifier) =
    Text(t, modifier, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Muted, letterSpacing = 0.6.sp)

@Composable
private fun Line(name: String, value: String, onClick: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 14.sp, color = Ink, modifier = Modifier.weight(1f))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
    }

@Composable
private fun Mini(modifier: Modifier, label: String, value: String, color: Color) =
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Inner).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Muted)
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = color, maxLines = 1)
    }

@Composable
private fun Ring(modifier: Modifier, fraction: Float, color: Color, center: String, caption: String, onClick: () -> Unit) =
    Column(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                val w = 8.dp.toPx()
                val st = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val inset = w / 2
                val sz = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                val tl = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(color.copy(alpha = 0.18f), 0f, 360f, false, tl, sz, style = st)
                drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, tl, sz, style = st)
            }
            Text(center, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
        }
        Spacer(Modifier.height(4.dp))
        Text(caption, fontSize = 12.sp, color = Muted)
    }
