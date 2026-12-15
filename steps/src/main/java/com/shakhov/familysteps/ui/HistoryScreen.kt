package com.shakhov.familysteps.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.data.Shifts
import com.shakhov.familysteps.data.Weekly
import com.shakhov.familysteps.data.DayData
import com.shakhov.familysteps.data.Work
import com.shakhov.familysteps.data.SleepEstimate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign

@Composable
fun HistoryScreen() {
    val c = LocalContext.current
    var open by remember { mutableStateOf<String?>(null) }
    val sel = open
    if (sel != null) {
        DayDetail(sel) { open = null }
        return
    }
    // дни до установки приложения не показываем
    val days = remember { DayStore.recent(c, 30).dropLastWhile { it.steps == 0 && it.visits.isEmpty() } }
    val goal = Prefs.goal(c)
    val stride = Prefs.strideCm(c)
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        ScreenTitle("История")
        WeekSummary(goal)
        DayList(days, goal, stride) { open = it }
    }
}

/** Список дней по неделям: дата, шаги, полоска до цели, короткие пометки. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayList(days: List<DayData>, goal: Int, stride: Int, onOpen: (String) -> Unit) {
    val c = LocalContext.current
    val thisWeek = Weekly.weekStart(0)
    days.groupBy { LocalDate.parse(it.date).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
        .forEach { (week, list) ->
            val counted = list.filter { it.steps > 0 }
            val avg = if (counted.isEmpty()) 0 else counted.sumOf { it.steps } / counted.size
            val title = when (week) {
                thisWeek -> "Эта неделя"
                thisWeek.minusWeeks(1) -> "Прошлая неделя"
                else -> "${Fmt.dayShortDate(week.toString())} – ${Fmt.dayShortDate(week.plusDays(6).toString())}"
            }
            Section(title + if (avg > 0) " · в среднем ${Fmt.steps(avg)}" else "") {
                list.forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    DayRow(d, goal, stride, c) { onOpen(d.date) }
                }
            }
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayRow(d: DayData, goal: Int, stride: Int, c: android.content.Context, onClick: () -> Unit) {
    val date = LocalDate.parse(d.date)
    val today = d.date == DayStore.today()
    val work = remember(d.date) { Work.sessions(c, d.date, d.date).sumOf { it.hours } }
    val sleepMin = remember(d.date, d.steps) {
        d.sleepMin().takeIf { it > 0 } ?: SleepEstimate.forDay(c, d.date)?.let { (it.end - it.start) / 60_000 } ?: 0L
    }
    val reached = d.steps >= goal
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // дата
        Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${date.dayOfMonth}", style = MaterialTheme.typography.titleLarge,
                color = if (today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (today) "сег." else Fmt.dayShort(d.date), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (d.steps > 0) Fmt.steps(d.steps) else "нет данных",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    color = if (d.steps > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (reached) Text("✓ цель", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            LinearProgressIndicator(
                progress = { (d.steps / goal.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).height(4.dp),
                color = if (reached) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                drawStopIndicator = {}
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (d.steps > 0) Tag("пешком ${Fmt.km(d.walkKm(stride))}")
                if (d.vehSec > 60) Tag("транспорт ${Fmt.dur(d.vehSec)}")
                if (work > 0) Tag("смена $work ч")
                if (sleepMin > 0) Tag("сон ${Fmt.durMin(sleepMin)}")
            }
        }
        Text("›", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tag(text: String) {
    Text(
        text,
        Modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1
    )
}

@Composable
private fun DayDetail(date: String, onBack: () -> Unit) {
    val c = LocalContext.current
    BackHandler(onBack = onBack)
    val d = DayStore.get(c, date)
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Назад") }
        ScreenTitle(Fmt.dayTitle(date), "${Fmt.steps(d.steps)} шагов")
        DayStats(d, Prefs.strideCm(c))
        PlacesBlock(d, null)
        if (Prefs.shiftsEnabled(c)) ShiftBlock(date, d, 0)
        Section("По часам") {
            HourBars(d.hSteps.copyOf(), if (Prefs.shiftsEnabled(c)) Shifts.workMask(c, date) else null, watch = d.watchHours())
            WatchInfo(d, today = date == com.shakhov.familysteps.data.DayStore.today())
        }
    }
}

@Composable
private fun WeekSummary(goal: Int) {
    val c = LocalContext.current
    var offset by remember { mutableLongStateOf(0L) }
    val w = remember(offset) { Weekly.summary(c, offset) }
    Section("Итоги недели") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { offset++ }) { Text("‹") }
            Text(
                "${Fmt.dayShortDate(w.from)} – ${Fmt.dayShortDate(w.to)}",
                Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium
            )
            TextButton(onClick = { if (offset > 0) offset-- }, enabled = offset > 0) { Text("›") }
        }
        val full = (0L..6L).map { java.time.LocalDate.parse(w.from).plusDays(it).toString() }
        val byDate = w.days.associateBy { it.date }
        DayBars(full.map { byDate[it]?.steps ?: 0 }, full.map { Fmt.dayShort(it) }, goal)
        StatRow("Шагов за неделю", Fmt.steps(w.steps), "в среднем ${Fmt.steps(w.avgSteps)} в день")
        StatRow("Цель выполнена", "${w.goalDays} из ${w.days.size} дн.")
        w.best?.let { StatRow("Лучший день", Fmt.steps(it.steps), Fmt.dayTitle(it.date)) }
        StatRow("Пешком", Fmt.km(w.walkKm))
        if (w.vehSec > 0) StatRow("Транспорт", Fmt.dur(w.vehSec), Fmt.km(w.vehKm))
        if (w.workHours > 0) StatRow("На работе", "${w.workHours} ч")
        if (w.homeMs > 0) StatRow("Дома", Fmt.dur(w.homeMs / 1000))
        if (w.avgSleepMin > 0) StatRow("Сон в среднем", Fmt.durMin(w.avgSleepMin))
        w.places.filter { it.first != "Дом" && it.first != "Работа" }.take(3).forEach { (n, ms) ->
            StatRow(n, Fmt.dur(ms / 1000))
        }
    }
}
