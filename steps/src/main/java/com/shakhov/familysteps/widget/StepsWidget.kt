package com.shakhov.familysteps.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.shakhov.familysteps.R
import com.shakhov.familysteps.data.DayStore
import com.shakhov.familysteps.data.Prefs
import com.shakhov.familysteps.tracking.Presence
import com.shakhov.familysteps.ui.Fmt
import com.shakhov.familysteps.ui.StepsNav

class StepsWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) = update(c)

    companion object {
        fun update(c: Context) {
            val mgr = AppWidgetManager.getInstance(c) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(c, StepsWidget::class.java))
            if (ids.isEmpty()) return
            val d = DayStore.get(c, DayStore.today())
            val goal = Prefs.goal(c)
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setTextViewText(R.id.w_steps, Fmt.steps(d.steps))
            v.setTextViewText(R.id.w_goal, "из ${Fmt.steps(goal)}")
            v.setProgressBar(R.id.w_progress, 100, (d.steps * 100 / goal.coerceAtLeast(1)).coerceAtMost(100), false)
            val line = buildString {
                append(Fmt.km(d.walkKm(Prefs.strideCm(c))))
                Presence.current(c)?.let { append(" · ${it.name}") }
            }
            v.setTextViewText(R.id.w_line, line)
            val pi = PendingIntent.getActivity(
                c, 50, StepsNav.open(c, 0),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            v.setOnClickPendingIntent(R.id.w_root, pi)
            runCatching { mgr.updateAppWidget(ids, v) }
        }
    }
}
