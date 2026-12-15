package com.shakhov.familysteps.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shakhov.familysteps.data.Plan
import com.shakhov.familysteps.data.Work
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

const val SALARY_URL = "https://shakhovalexey.github.io/salary/"

/** Часы на работе: график из «Зарплаты» против факта по геолокации. */
@Composable
fun WorkScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    BackHandler(onBack = onBack)
    var offset by remember { mutableLongStateOf(0L) }
    var ver by remember { mutableIntStateOf(0) }
    val ym = YearMonth.now().minusMonths(offset)
    val from = ym.atDay(1).toString()
    val to = minOf(ym.atEndOfMonth(), LocalDate.now()).toString()
    val sessions = remember(offset, ver) { Work.sessions(c, from, to) }
    val diffs = sessions.filter { Plan.differs(c, it) }
    val factHours = sessions.sumOf { it.hours }
    val planHours = remember(offset, ver) { (1..ym.lengthOfMonth()).sumOf { Plan.forDate(c, ym.atDay(it).toString())?.hours ?: 0 } }
    val hasPlan = remember(ver) { Plan.hasAny(c) }

    fun export(list: List<Work.Session>): String {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("date", s.date); put("hours", s.hours)
                put("start", Fmt.time(s.start)); put("end", Fmt.time(s.end))
            })
        }
        return JSONObject().apply { put("source", "steps"); put("diff", true); put("sessions", arr) }.toString()
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TextButton(onClick = onBack) { Text("← Назад") }
        val title = ym.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale("ru")).replaceFirstChar { it.uppercase() } + " ${ym.year}"
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { offset++ }) { Text("‹") }
            Column(Modifier.weight(1f)) { ScreenTitle(title) }
            TextButton(onClick = { if (offset > 0) offset-- }, enabled = offset > 0) { Text("›") }
        }

        Section {
            StatRow("По факту", "$factHours ч", "из ${Work.MONTH_LIMIT} ч в месяц")
            LinearProgressIndicator(
                progress = { (factHours / Work.MONTH_LIMIT.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(), drawStopIndicator = {}
            )
            if (hasPlan) StatRow("По графику", "$planHours ч", "весь месяц")
        }

        if (!hasPlan) Section {
            Text("Нет графика из «Зарплаты»", style = MaterialTheme.typography.titleMedium)
            Hint("В «Зарплате»: Настройки → «График → «Шаги»» → выбери «Шаги». Или скопируй там и нажми «Вставить график» ниже.")
        }

        Section("Смены") {
            if (sessions.isEmpty()) Hint("Нет данных. Нужно место «Работа» и геолокация «Разрешить всегда».")
            sessions.forEach { s ->
                val plan = Plan.typeFor(c, s.date)
                val fact = Plan.classify(s)
                val bad = Plan.differs(c, s)
                StatRow(
                    (if (bad) "⚠ " else "") + Fmt.dayTitle(s.date),
                    "${s.hours} ч",
                    "${Fmt.time(s.start)}–${Fmt.time(s.end)} · " +
                        if (bad) "график: ${Plan.label(plan)}, факт: ${Plan.label(fact)}" else Plan.label(plan)
                )
            }
        }
        Hint("Часы целые: 8 ч 25 мин → 8, 8 ч 40 мин → 9. Смена по времени прихода — как в табеле.")

        Button(onClick = {
            val text = export(diffs)
            val app = StepsNav.salary(c)
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Смены", text))
            if (app != null) {
                Toast.makeText(c, "Скопировано. В «Зарплате»: Настройки → «Расхождения из «Шагов»»", Toast.LENGTH_LONG).show()
                runCatching { c.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            } else {
                runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SALARY_URL + "#import=" + Uri.encode(text)))) }
            }
        }, enabled = diffs.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text(if (diffs.isEmpty()) "Всё совпадает с графиком" else "Исправить в «Зарплате» (${diffs.size})")
        }

        OutlinedButton(onClick = {
            val clip = c.getSystemService(ClipboardManager::class.java).primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(c)?.toString() ?: ""
            val n = Plan.import(c, text)
            Toast.makeText(c, if (n < 0) "В буфере нет графика из «Зарплаты»" else "График принят: $n смен", Toast.LENGTH_LONG).show()
            ver++
        }, modifier = Modifier.fillMaxWidth()) { Text("Вставить график из буфера") }

        if (hasPlan) Hint("График обновлён ${Fmt.ago(Plan.importedAt(c))}. Поменял смены в «Зарплате» — передай график заново.")
    }
}
