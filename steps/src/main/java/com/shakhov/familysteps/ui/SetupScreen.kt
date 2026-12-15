package com.shakhov.familysteps.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shakhov.familysteps.data.Prefs

/** Первый запуск: имя → семья → разрешения. */
@Composable
fun SetupScreen(onDone: () -> Unit) {
    val c = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf(Prefs.name(c)) }
    var kid by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Шаги", style = MaterialTheme.typography.displayLarge)
        when (step) {
            0 -> {
                Hint("Считает шаги, время пешком и в транспорте, сон. Семья видит друг друга.")
                OutlinedTextField(name, { name = it }, label = { Text("Как тебя зовут?") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                FilterChip(selected = kid, onClick = { kid = !kid }, label = { Text("Это телефон ребёнка") })
                Button(
                    onClick = {
                        Prefs.setName(c, name)
                        if (kid) { Prefs.setStrideCm(c, 50); Prefs.setGoal(c, 12000) }
                        step = 1
                    },
                    enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth()
                ) { Text("Далее") }
            }
            1 -> {
                ScreenTitle("Семья")
                if (Prefs.familyId(c) != null) {
                    Hint("Готово, код семьи: ${Prefs.familyId(c)}")
                    Button(onClick = { step = 2 }, modifier = Modifier.fillMaxWidth()) { Text("Далее") }
                } else {
                    FamilyJoin(onJoined = { step = 2 })
                    TextButton(onClick = { step = 2 }) { Text("Пропустить, сделаю позже") }
                }
            }
            else -> {
                ScreenTitle("Разрешения", "Дай всё по порядку — иначе Xiaomi будет останавливать подсчёт.")
                PermissionsBlock()
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Готово") }
            }
        }
    }
}
