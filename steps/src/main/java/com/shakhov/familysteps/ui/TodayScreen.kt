package com.shakhov.familysteps.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shakhov.familysteps.data.DayData
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Mode
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.data.ShiftType
import com.shakhov.familysteps.data.Shifts
import com.shakhov.familysteps.tracking.Tracker
import com.shakhov.familysteps.tracking.Presence
import com.shakhov.familysteps.data.Place
import com.shakhov.familysteps.data.Visit
import com.shakhov.familysteps.data.Work
import com.shakhov.familysteps.data.Plan
import com.shakhov.familysteps.data.SleepEstimate
import com.shakhov.familysteps.update.Updater
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
fun TodayScreen() {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    val mode by Tracker.mode.collectAsState()
    val running by Tracker.running.collectAsState()
    val date = DayStore.today()
    val d = DayStore.get(c, date).also { tick.hashCode() }
    var saveDraft by remember { mutableStateOf<PlaceDraft?>(null) }
    saveDraft?.let { dr ->
        PlacesScreen(onBack = { saveDraft = null }, initial = dr)
        return
    }
    val here = Presence.current(c)

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        ScreenTitle(
            Fmt.dayTitle(date),
            "Сейчас: " + (here?.let { "${it.name} с ${Fmt.time(it.since)} · " } ?: "") + modeText(mode, self = true)
        )

        UpdateBanner()
        Warnings(running)
        BandPrompt(tick)

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val goal = Prefs.goal(c)
            Ring(d.steps / goal.toFloat(), 240.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Fmt.steps(d.steps), style = MaterialTheme.typography.displayLarge)
                    Hint("из ${Fmt.steps(goal)}")
                }
            }
        }

        DayStats(d, Prefs.strideCm(c))

        PlacesBlock(d) { v ->
            saveDraft = PlaceDraft(null, v.name.takeIf { it != "Место" } ?: "", v.lat, v.lon, 100, Place.KIND_OTHER)
        }

        if (Prefs.shiftsEnabled(c)) ShiftBlock(date, d, tick)

        Section("По часам") {
            HourBars(d.hSteps.copyOf(), if (Prefs.shiftsEnabled(c)) Shifts.workMask(c, date) else null, watch = d.watchHours())
            WatchInfo(d, today = true)
        }
    }
}

@Composable
fun DayStats(d: DayData, stride: Int, local: Boolean = true) {
    val c = LocalContext.current
    // нет сна ни с часов, ни от Google — оценка по тишине шагов дома
    val est = remember(d.date, d.steps) { if (local && d.sleep.isEmpty()) SleepEstimate.forDay(c, d.date) else null }
    Section {
        StatRow("Пешком", Fmt.km(d.walkKm(stride)), if (d.walkSec > 0) Fmt.dur(d.walkSec) else null)
        StatRow(
            "Транспорт",
            if (d.vehSec > 0) Fmt.dur(d.vehSec) else "—",
            if (d.vehM > 100) Fmt.km(d.vehM / 1000) else null
        )
        if (d.bikeSec > 60) StatRow("Велосипед", Fmt.dur(d.bikeSec), Fmt.km(d.bikeM / 1000))
        val sl = d.sleepMin()
        val r = d.sleepRange()
        when {
            sl > 0 -> StatRow(if (d.sleepBand) "Сон ⌚" else "Сон", Fmt.durMin(sl),
                r?.let { "${Fmt.time(it.start)} – ${Fmt.time(it.end)}" })
            est != null -> StatRow("Сон", "≈ " + Fmt.dur((est.end - est.start) / 1000),
                "${Fmt.time(est.start)} – ${Fmt.time(est.end)} · оценка по телефону")
            else -> StatRow("Сон", "—")
        }
        d.hr?.let { h ->
            StatRow(
                "Пульс ⌚", "${h.avg} уд/мин",
                "от ${h.min} до ${h.max}" + (if (h.rest > 0) " · в покое ${h.rest}" else "")
            )
        }
    }
}

/** Откуда шаги: часы или телефон. */
@Composable
fun WatchInfo(d: DayData, today: Boolean) {
    if (d.hasWatch()) {
        Hint("⌚ с часов ${Fmt.steps(d.watchSteps())} · 📱 с телефона ${Fmt.steps(d.phoneSteps())}")
        Hint("Точка под столбиком — час, когда считали часы.")
        if (d.rejectedSteps() > 0) Hint("Отброшено ${Fmt.steps(d.rejectedSteps())} шагов — сбой: столько за 15 минут не пройти.")
    } else if (d.steps > 0) {
        Hint(if (today) "📱 Шаги с телефона. Данные с часов придут после синхронизации Mi Fitness."
             else "📱 Шаги с телефона — часы не были надеты.")
    }
}

/** Просьба дать доступ к часам, пока его нет. */
@Composable
private fun BandPrompt(tick: Int) {
    val c = LocalContext.current
    if (!com.shakhov.familysteps.data.Band.available(c)) return
    var ok by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(tick / 15) { ok = com.shakhov.familysteps.data.Band.granted(c) }
    if (ok == false) Section { BandRow() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShiftBlock(date: String, d: DayData, refresh: Int) {
    val c = LocalContext.current
    var ver by remember { mutableIntStateOf(0) }
    var manual by remember { mutableStateOf(false) }
    val geo = Shifts.hasGeo(d)
    val cur = remember(ver, date) { Prefs.shiftFor(c, date) }
    val extra = remember(ver, date) { Prefs.extraFor(c, date) }
    val split = remember(ver, refresh, date) { Shifts.split(c, d) }
    val planType = remember(refresh, date) { Plan.typeFor(c, date) }
    Section("Работа") {
        if (planType != null) {
            val sp = Plan.spec(planType)
            StatRow("По графику", Plan.label(planType),
                sp?.let { val h = it.start.toInt(); val m = ((it.start - h) * 60).toInt(); val e = (h + it.hours) % 24
                    "%02d:%02d–%02d:%02d".format(h, m, e, m) })
        }
        if (geo) {
            val dayStart = java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val now = System.currentTimeMillis()
            // смены, которые идут в этот день, включая ночную, начатую вчера
            val sess = remember(refresh, date) {
                Work.sessions(c, java.time.LocalDate.parse(date).minusDays(1).toString(), date)
                    .filter { it.end > dayStart }
            }
            sess.forEach { w ->
                val ongoing = date == DayStore.today() && now - w.end < 20 * 60_000
                val t = Prefs.shiftFor(c, w.date)
                StatRow(
                    "На заводе", Fmt.dur(w.ms / 1000),
                    "${Fmt.time(w.start)}–${if (ongoing) "сейчас" else Fmt.time(w.end)}" +
                        if (w.date != date) " · смена с ${Fmt.dayTitle(w.date).lowercase()}" else ""
                )
                StatRow(
                    "В калькулятор", "${w.hours} ч",
                    if (t != ShiftType.OFF) "смена: ${t.label}" + (if (Prefs.extraFor(c, w.date)) " +4" else "") else null
                )
            }
            StatRow("Шагов на работе", Fmt.steps(split.workSteps))
            StatRow("Шагов вне работы", Fmt.steps(split.homeSteps))
            StatRow("Часов за месяц", "${remember(refresh) { Work.monthHours(c) }} ч", "из ${Work.MONTH_LIMIT}")
            if (planType == null) Text(
                if (manual) "Скрыть ручной выбор" else "Изменить смену вручную",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { manual = !manual }
            )
        }
        if (planType != null && !geo) {
            StatRow("Шагов на работе", Fmt.steps(split.workSteps))
            StatRow("Шагов вне работы", Fmt.steps(split.homeSteps))
        }
        if (planType == null && (!geo || manual)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ShiftType.entries.forEach { t ->
                    FilterChip(
                        selected = cur == t,
                        onClick = { Prefs.setShiftFor(c, date, t); ver++ },
                        label = { Text(t.label, maxLines = 1, softWrap = false) }
                    )
                }
                if (cur != ShiftType.OFF) FilterChip(
                    selected = extra,
                    onClick = { Prefs.setExtraFor(c, date, !extra); ver++ },
                    label = { Text("+4 часа", maxLines = 1, softWrap = false) }
                )
            }
            Hint("Смена этого дня. Ночь — та, что начинается в ${"%02d".format(Prefs.shiftStart(c, ShiftType.NIGHT))}:00 этого дня.")
            if (!geo) {
                if (split.workHours > 0) {
                    StatRow("Шагов на работе", Fmt.steps(split.workSteps))
                    StatRow("Шагов вне работы", Fmt.steps(split.homeSteps))
                } else Hint("Добавь место «Работа» — время и шаги на заводе посчитаются сами.")
            }
        }
    }
}

/** Время по местам за день. Неизвестные можно сохранить. */
@Composable
fun PlacesBlock(d: DayData, onSave: ((Visit) -> Unit)?) {
    val times = d.placeTimes()
    if (times.isEmpty()) return
    Section("Места") {
        times.forEach { (name, ms) ->
            val unknown = d.visits.lastOrNull { it.name == name && it.placeId == null }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyLarge)
                    if (unknown != null && onSave != null) Text(
                        "Сохранить место", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onSave(unknown) }
                    )
                }
                Text(Fmt.dur(ms / 1000), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
fun UpdateBanner() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updater.state.collectAsState()
    when (val x = st) {
        is Updater.State.Available -> Section {
            Text("Доступно обновление ${x.info.name}", style = MaterialTheme.typography.titleMedium)
            Button(onClick = {
                if (!Updater.canInstall(c)) Updater.openInstallPermission(c)
                else scope.launch { Updater.downloadAndInstall(c, x.info) }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (Updater.canInstall(c)) "Обновить" else "Разрешить установку")
            }
        }
        is Updater.State.Downloading -> Section {
            Text("Скачиваю обновление… ${x.percent}%")
            LinearProgressIndicator(progress = { x.percent / 100f }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
        }
        is Updater.State.Error -> Section { Text(x.msg, color = WorkColor) }
        else -> {}
    }
}

@Composable
private fun Warnings(running: Boolean) {
    val c = LocalContext.current
    val msgs = buildList {
        if (!Tracker.hasStepSensor(c)) add("В телефоне нет датчика шагов.")
        if (!Tracker.hasActivity(c)) add("Нет разрешения «Физическая активность» — открой Настройки.")
        else if (!running) add("Подсчёт не запущен. Открой Настройки → Разрешения.")
        if (!Tracker.hasBgLocation(c)) add("Км в транспорте считаются только с геолокацией «Разрешить всегда».")
    }
    if (msgs.isNotEmpty()) Section {
        msgs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = WorkColor) }
    }
}

/** Движение: про других — «идёт», про себя (self) — «идёшь». */
fun modeText(m: Mode, self: Boolean = false) = when (m) {
    Mode.WALK -> if (self) "идёшь пешком" else "идёт пешком"
    Mode.VEHICLE -> if (self) "едешь в транспорте" else "едет в транспорте"
    Mode.BIKE -> "на велосипеде"
    Mode.STILL -> if (self) "не двигаешься" else "не двигается"
}

fun modeText(name: String) = runCatching { modeText(Mode.valueOf(name)) }.getOrDefault("")
