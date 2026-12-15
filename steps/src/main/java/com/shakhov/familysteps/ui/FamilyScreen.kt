package com.shakhov.familysteps.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shakhov.familysteps.data.DayData
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.sync.FamilySync
import com.shakhov.familysteps.sync.Member
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

@Composable
fun FamilyScreen() {
    val c = LocalContext.current
    var fid by remember { mutableStateOf(Prefs.familyId(c)) }
    var open by remember { mutableStateOf<Member?>(null) }

    val f = fid
    if (f == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ScreenTitle("Семья")
            FamilyJoin(onJoined = { fid = it })
        }
        return
    }

    val sel = open
    if (sel != null) {
        MemberDetail(f, sel, onBack = { open = null })
        return
    }

    val flow = remember(f) { runCatching { FamilySync.members(f) }.getOrElse { emptyFlow() } }
    val members by flow.collectAsState(initial = null)
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { ScreenTitle("Семья", "Код: $f") }
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Код нашей семьи в приложении «Шаги»: $f")
                c.startActivity(Intent.createChooser(send, "Отправить код"))
            }) { Text("Поделиться") }
        }
        val list = members
        when {
            list == null -> Hint("Загрузка…")
            list.isEmpty() -> Hint("Пока никого. Отправь код детям.")
            else -> {
                val today = DayStore.today()
                list.sortedByDescending { if (it.date == today) it.steps else -1 }.forEach { m ->
                    MemberCard(m, today, tick) { open = m }
                }
            }
        }
    }
}

@Composable
private fun MemberCard(m: Member, today: String, tick: Int, onClick: () -> Unit) {
    val isToday = m.date == today
    val me = m.uid == FamilySync.myUid()
    Section(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(m.name + if (me) " (я)" else "", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(if (isToday) Fmt.steps(m.steps) else "—", style = MaterialTheme.typography.titleLarge)
        }
        LinearProgressIndicator(
            progress = { if (isToday) (m.steps / m.goal.toFloat()).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.fillMaxWidth(),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            drawStopIndicator = {}
        )
        if (isToday) {
            Hint(buildString {
                append("пешком ${Fmt.km(m.walkKm)}")
                if (m.vehMin > 0) append(" · транспорт ${Fmt.durMin(m.vehMin)}")
                if (m.vehKm > 0.1) append(", ${Fmt.km(m.vehKm)}")
                if (m.sleepMin > 0) append(" · сон ${Fmt.durMin(m.sleepMin)}")
            })
        }
        if (isToday && m.places.isNotEmpty()) {
            Hint(m.places.take(4).joinToString(" · ") { (n, min) -> "$n ${Fmt.durMin(min)}" })
        }
        val now = when {
            !isToday -> "сегодня данных ещё нет"
            m.place != null -> "сейчас: ${m.place}" + (if (m.placeSince > 0) " с ${Fmt.time(m.placeSince)}" else "") +
                modeText(m.mode).let { if (it.isNotEmpty()) " · $it" else "" }
            else -> modeText(m.mode)
        }
        Hint("$now · обновлено ${Fmt.ago(m.updatedAt).also { tick.hashCode() }}")
    }
}

@Composable
private fun MemberDetail(fid: String, m: Member, onBack: () -> Unit) {
    var days by remember { mutableStateOf<List<DayData>?>(null) }
    var err by remember { mutableStateOf(false) }
    LaunchedEffect(m.uid) {
        runCatching { FamilySync.memberDays(fid, m.uid, 14) }
            .onSuccess { days = it }.onFailure { err = true }
    }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Назад") }
        ScreenTitle(m.name)
        val list = days
        when {
            err -> Hint("Не удалось загрузить. Проверь интернет.")
            list == null -> Hint("Загрузка…")
            list.isEmpty() -> Hint("Истории пока нет.")
            else -> {
                val week = list.take(7).reversed()
                Section("Неделя") {
                    DayBars(week.map { it.steps }, week.map { Fmt.dayShort(it.date) }, m.goal)
                }
                list.firstOrNull { it.date == DayStore.today() }?.let { d ->
                    Section("Сегодня по часам") { HourBars(d.hSteps) }
                    DayStats(d, 72, local = false)
                }
                if (m.date == DayStore.today() && m.places.isNotEmpty()) Section("Места сегодня") {
                    m.places.forEach { (n, min) -> StatRow(n, Fmt.durMin(min)) }
                }
                Section("По дням") {
                    list.forEach { d ->
                        StatRow(Fmt.dayTitle(d.date), Fmt.steps(d.steps),
                            buildString {
                                append(Fmt.km(d.walkKm(72)))
                                if (d.vehSec > 60) append(" · транспорт ${Fmt.dur(d.vehSec)}")
                                if (d.sleepMin() > 0) append(" · сон ${Fmt.durMin(d.sleepMin())}")
                            })
                    }
                }
            }
        }
    }
}

@Composable
fun FamilyJoin(onJoined: (String) -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    Section {
        Hint("Создай семью на своём телефоне и отправь код детям. Они вводят его у себя.")
        Button(
            onClick = {
                busy = true; msg = null
                scope.launch {
                    runCatching { FamilySync.createFamily(c) }
                        .onSuccess { onJoined(it) }
                        .onFailure { msg = "Ошибка: нет интернета?" }
                    busy = false
                }
            },
            enabled = !busy, modifier = Modifier.fillMaxWidth()
        ) { Text("Создать семью") }
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = code, onValueChange = { code = it.uppercase().take(6) },
            label = { Text("Код семьи") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(
            onClick = {
                busy = true; msg = null
                scope.launch {
                    runCatching { FamilySync.joinFamily(c, code) }
                        .onSuccess { ok -> if (ok) onJoined(code.trim().uppercase()) else msg = "Такого кода нет" }
                        .onFailure { msg = "Ошибка: нет интернета?" }
                    busy = false
                }
            },
            enabled = !busy && code.length == 6, modifier = Modifier.fillMaxWidth()
        ) { Text("Войти по коду") }
        msg?.let { Text(it, color = WorkColor) }
    }
}
