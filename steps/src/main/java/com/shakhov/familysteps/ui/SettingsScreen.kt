package com.shakhov.familysteps.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shakhov.familysteps.BuildConfigInfo
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.data.ShiftType
import com.shakhov.familysteps.sync.FamilySync
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var ver by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(Prefs.name(c)) }
    var goal by remember { mutableStateOf(Prefs.goal(c).toString()) }
    var stride by remember { mutableStateOf(Prefs.strideCm(c).toString()) }
    var confirmLeave by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf<String?>(null) }
    @Suppress("UNUSED_VARIABLE") val v = ver
    when (sub) {
        "places" -> { PlacesScreen(onBack = { sub = null }); return }
        "work" -> { WorkScreen(onBack = { sub = null }); return }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        ScreenTitle("Настройки")

        Section("Профиль") {
            OutlinedTextField(name, { name = it; Prefs.setName(c, it) }, label = { Text("Имя") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(goal, { s ->
                goal = s.filter { it.isDigit() }.take(5)
                goal.toIntOrNull()?.let { Prefs.setGoal(c, it) }
            }, label = { Text("Цель шагов в день") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(stride, { s ->
                stride = s.filter { it.isDigit() }.take(3)
                stride.toIntOrNull()?.let { Prefs.setStrideCm(c, it) }
            }, label = { Text("Длина шага, см") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            Hint("Взрослый ≈ 70–80 см, ребёнок 7 лет ≈ 45–50 см. Нужно для км пешком.")
        }

        val fid = Prefs.familyId(c)
        if (fid == null) {
            Label("Семья")
            FamilyJoin(onJoined = { ver++ })
        } else Section("Семья") {
            StatRow("Код семьи", fid)
            OutlinedButton(onClick = { confirmLeave = true }) { Text("Выйти из семьи") }
        }

        if (fid != null) Section("История из старых «Шагов»") {
            HistoryImportRow()
        }

        Section("Места и работа") {
            NavRow("Места", "Дом, Работа, школа… — на карте") { sub = "places" }
            NavRow("Часы на работе", "по геолокации, передача в калькулятор ЗП") { sub = "work" }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Уведомления о семье", style = MaterialTheme.typography.bodyLarge)
                    Hint("«Лиза пришла — Школа»")
                }
                Switch(Prefs.notifyFamily(c), { Prefs.setNotifyFamily(c, it); ver++ })
            }
        }

        Section("Смены") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Учёт смен", style = MaterialTheme.typography.bodyLarge)
                    Hint("Делит шаги на «работа» и «дома»")
                }
                Switch(Prefs.shiftsEnabled(c), { Prefs.setShiftsEnabled(c, it); ver++ })
            }
            if (Prefs.shiftsEnabled(c)) {
                ShiftType.entries.filter { it != ShiftType.OFF }.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${t.label}: начало", Modifier.weight(1f))
                        TextButton(onClick = { Prefs.setShiftStart(c, t, Prefs.shiftStart(c, t) - 1); ver++ }) { Text("−") }
                        Text(String.format("%02d:00", Prefs.shiftStart(c, t)), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { Prefs.setShiftStart(c, t, Prefs.shiftStart(c, t) + 1); ver++ }) { Text("+") }
                    }
                }
                Hint("Смена 8 часов, «+4 часа» включается на экране «Сегодня».")
            }
        }

        PermissionsBlock()

        var diag by remember { mutableStateOf<String?>(null) }
        Section {
            NavRow("Проверить часы", "что Mi Fitness передаёт в Health Connect") {
                diag = "Проверяю…"
                scope.launch { diag = runCatching { com.shakhov.familysteps.data.Band.diagnose(c) }.getOrElse { "Ошибка: ${it.message}" } }
            }
        }
        diag?.let { text ->
            AlertDialog(
                onDismissRequest = { diag = null },
                title = { Text("Часы → Health Connect") },
                text = { Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton(onClick = { diag = null }) { Text("Закрыть") } },
                dismissButton = {
                    TextButton(onClick = {
                        c.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("diag", text))
                        android.widget.Toast.makeText(c, "Скопировано", android.widget.Toast.LENGTH_SHORT).show()
                    }) { Text("Скопировать") }
                }
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Hint("Версия ${BuildConfigInfo.version(c)}")
            // обновления — общие, в «Финансы → Настройки»
        }
    }

    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("Выйти из семьи?") },
        text = { Text("Твои данные перестанут быть видны семье. Вернуться можно по коду.") },
        confirmButton = {
            TextButton(onClick = {
                confirmLeave = false
                scope.launch { runCatching { FamilySync.leave(c) }; ver++ }
            }) { Text("Выйти") }
        },
        dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Отмена") } }
    )
}

@Composable
fun NavRow(title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Hint(sub)
        }
        Text("›", style = MaterialTheme.typography.titleLarge)
    }
}

/** Кнопка переноса истории: выбрать в семье «себя» из старого приложения и забрать его дни. */
@Composable
private fun HistoryImportRow() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<com.shakhov.familysteps.sync.Member>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    Hint("Старое приложение каждый день отправляло историю в семью. Выбери себя из старых «Шагов» — дни перенесутся сюда. Сегодняшние свои шаги не пропадут.")
    OutlinedButton(enabled = !busy, onClick = {
        busy = true; msg = null
        scope.launch {
            val l = runCatching { com.shakhov.familysteps.sync.HistoryImport.candidates(c) }.getOrDefault(emptyList())
            busy = false
            if (l.isEmpty()) msg = "В семье больше никого нет. Войди здесь в ту же семью, что и в старых «Шагах» (код — в их настройках)."
            else list = l
        }
    }) { Text(if (busy) "Загружаю…" else "Перенести историю") }
    msg?.let { Hint(it) }
    list?.let { l ->
        AlertDialog(
            onDismissRequest = { list = null },
            title = { Text("Кто из них — старые «Шаги»?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    l.forEach { m ->
                        OutlinedButton(onClick = {
                            list = null; busy = true
                            scope.launch {
                                val n = runCatching { com.shakhov.familysteps.sync.HistoryImport.run(c, m.uid) }
                                busy = false
                                msg = n.fold({ "Готово: дополнено дней — $it." }, { "Не получилось: ${it.message}" })
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("${m.name} · ${m.date} · ${m.steps} шагов")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { list = null }) { Text("Отмена") } }
        )
    }
}
