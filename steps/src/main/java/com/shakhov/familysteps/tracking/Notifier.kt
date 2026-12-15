package com.shakhov.familysteps.tracking

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.shakhov.familysteps.R
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.data.Weekly
import com.shakhov.familysteps.sync.Member
import com.shakhov.familysteps.ui.Fmt
import com.shakhov.familysteps.ui.StepsNav
import java.time.DayOfWeek
import java.time.LocalDateTime

object Notifier {
    const val CH_FAMILY = "family"
    const val CH_INFO = "info"

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_FAMILY, "Семья: пришёл / ушёл", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_INFO, "Итоги недели и обновления", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun open(c: Context, tab: Int): PendingIntent = PendingIntent.getActivity(
        c, tab, StepsNav.open(c, tab),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun show(c: Context, id: Int, ch: String, title: String, text: String, tab: Int) {
        if (!Tracker.hasNotifications(c)) return
        val n = NotificationCompat.Builder(c, ch)
            .setSmallIcon(R.drawable.ic_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open(c, tab))
            .build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    // ---------- семья: пришёл / ушёл ----------

    private val lastPlace = HashMap<String, String?>()
    private var primed = false

    fun resetFamily() { lastPlace.clear(); primed = false }

    fun onFamily(c: Context, members: List<Member>, myUid: String?) {
        val fresh = System.currentTimeMillis() - 30 * 60_000
        for (m in members) {
            if (m.uid == myUid) continue
            val prev = lastPlace[m.uid]
            val known = lastPlace.containsKey(m.uid)
            lastPlace[m.uid] = m.place
            if (!primed || !known || prev == m.place || m.updatedAt < fresh) continue
            if (!Prefs.notifyFamily(c)) continue
            val text = when {
                m.place != null -> "${m.name}: ${verb(m.name, true)} — ${m.place}"
                prev != null -> "${m.name}: ${verb(m.name, false)} — $prev"
                else -> continue
            }
            show(c, 1000 + (m.uid.hashCode() and 0xfff), CH_FAMILY, m.name, text, 1)
        }
        primed = true
    }

    /** «пришёл/пришла», «ушёл/ушла» — угадываем по окончанию имени. */
    private fun verb(name: String, came: Boolean): String {
        val n = name.trim().lowercase().split(" ").first()
        val maleA = setOf("дима", "миша", "саша", "никита", "илья", "лёша", "леша", "паша", "гоша", "ваня", "петя", "коля", "толя", "женя", "вова", "митя", "костя", "серёжа", "сережа", "папа")
        val fem = (n.endsWith("а") || n.endsWith("я")) && n !in maleA
        return if (came) (if (fem) "пришла" else "пришёл") else (if (fem) "ушла" else "ушёл")
    }

    // ---------- итоги недели: воскресенье после 20:00 ----------

    fun maybeWeekly(c: Context) {
        val now = LocalDateTime.now()
        if (now.dayOfWeek != DayOfWeek.SUNDAY || now.hour < 20) return
        val s = Weekly.summary(c)
        if (Prefs.lastWeekNotified(c) == s.from) return
        Prefs.setLastWeekNotified(c, s.from)
        val text = buildString {
            append("${Fmt.steps(s.steps)} шагов, в среднем ${Fmt.steps(s.avgSteps)} в день. ")
            append("Пешком ${Fmt.km(s.walkKm)}.")
            if (s.workHours > 0) append(" На работе ${s.workHours} ч.")
            if (s.avgSleepMin > 0) append(" Сон в среднем ${Fmt.durMin(s.avgSleepMin)}.")
        }
        show(c, 900, CH_INFO, "Итоги недели", text, 2)
    }

    fun updateAvailable(c: Context, version: String) =
        show(c, 901, CH_INFO, "Доступно обновление $version", "Открой приложение и нажми «Обновить».", 0)
}
