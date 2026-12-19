package com.shakhov.hub

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.shakhov.finance.Db
import com.shakhov.finance.Src
import com.shakhov.finance.Tx
import com.shakhov.finance.Types
import com.shakhov.salary.SalaryApi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Общее приложение открывается, все четыре вкладки переключаются, главная собирает данные из модулей. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HubUiTest {
    @get:Rule val rule = createAndroidComposeRule<HubActivity>()

    private fun shot(name: String) {
        val dir = System.getenv("HUB_SHOTS") ?: return
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun tabsAndHome() {
        val ctx = rule.activity
        val now = System.currentTimeMillis()
        val h = 3_600_000L
        SalaryApi.sync(ctx, """{"on":false,"alarms":[],"shifts":[{"start":${now + 10 * h},"end":${now + 18 * h},"label":"вс 20.12 · День 12ч 09:30–21:30","alarm":"⏰ 08:00"}],"net":"Нетто за декабрь: 9 840 ₪ · 192 ч"}""")
        Db.get(ctx).insert(Tx(ts = now, amount = 12500.0, category = "Зарплата", type = Types.INCOME, src = Src.MANUAL))
        Db.get(ctx).insert(Tx(ts = now, amount = 3120.0, category = "Продукты", src = Src.MANUAL))
        rule.onNodeWithText("Финансы").performClick()
        rule.onNodeWithText("Главная").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("День 12ч ·", substring = true).assertExists()
        rule.onNodeWithText("будильник 08:00", substring = true).assertExists()
        rule.onNodeWithText("9 380 ₪").assertExists()          // остаток: пришло 12 500 − потрачено 3 120
        rule.onNodeWithText("Нетто").assertDoesNotExist()
        rule.onNodeWithText("192").assertExists()
        rule.onNodeWithText("До бонуса 500 ₪ — 8 ч").assertExists()
        rule.onNodeWithText("СЕГОДНЯ").assertExists()
        rule.onNodeWithText("−3 120 ₪ · Продукты", substring = true).assertExists()
        rule.onNodeWithText("За неделю", substring = true).assertExists()
        shot("1-home")
        rule.onNodeWithText("Финансы").performClick()
        rule.onNodeWithText("Лента").assertExists()
        shot("2-finance")
        rule.onAllNodesWithText("Шаги").onFirst().performClick()
        rule.waitForIdle()
        shot("3-steps")
        rule.onNodeWithText("Зарплата").performClick()
        rule.waitForIdle()
        shot("4-salary")
        // WebView зарплаты должен занимать всю вкладку (MATCH_PARENT), иначе страница неверно считает vh
        rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
        val w = rule.activity.salary.view
        val box = rule.activity.salary.container
        org.junit.Assert.assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, w.layoutParams.height)
        org.junit.Assert.assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, w.layoutParams.width)
        org.junit.Assert.assertTrue("высота вкладки ${box.height}", box.height > 1000)
    }
}
