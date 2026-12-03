package com.shakhov.finance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeaturesTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun names() {
        assertEquals("Эйс (товары для дома), Назарет", Dict.merchantName(ctx, "אייס נצרת"))
        assertTrue(Dict.merchantName(ctx, "להב נצרת עילית")!!.startsWith("Лахав"))
        assertNull(Dict.merchantName(ctx, "דקטרי"))
        // short key matches only a whole word
        assertNull(Dict.merchantName(ctx, "פזורה"))
    }

    @Test fun unparsedBackupAndIgnore() {
        val db = Db.get(ctx)
        db.importJson(org.json.JSONObject().put("tx", org.json.JSONArray()))
        assertNull(Ingest.handle(ctx, "יתרה בכרטיס: 120.50 ₪ נכון ל-01/12", 1000, Src.SMS, "X"))
        assertEquals(1, db.unparsed().size)
        db.importJson(db.exportJson())
        assertEquals(1, db.unparsed().size)
        Prefs.ignore(ctx, db.unparsed().first().text)
        db.deleteUnparsed(db.unparsed().first().id)
        Ingest.handle(ctx, "יתרה בכרטיס: 77.00 ₪ נכון ל-02/12", 2000, Src.SMS, "X")
        assertEquals(0, db.unparsed().size)
    }

    @Test fun recon() {
        val db = Db.get(ctx)
        db.importJson(org.json.JSONObject().put("tx", org.json.JSONArray()))
        val now = System.currentTimeMillis()
        val d = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)
        val mo = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) + 1
        val y = dayStart(now) - Db.DAY  // yesterday, fixed hours — independent of the time the test runs
        Ingest.handle(ctx, "בוצעה עסקה\nב-סטופ בסך ₪55 בכרטיס ויזה 1234, פרטים", y + 10 * 3600000L, Src.NOTIF_CAL, "cal", "")
        Ingest.handle(ctx, "בוצעה עסקה\nב-טסט פיקס בסך ₪80 בכרטיס ויזה 1234, פרטים", y + 11 * 3600000L, Src.NOTIF_CAL, "cal", "")
        val day = y + 12 * 3600000L
        val r = Importers.commitWithReport(ctx, listOf(
            ImportRow(day, 55.0, Types.EXPENSE, "סטופ", "", card = "1234"),
            ImportRow(day, 30.0, Types.EXPENSE, "FACEBK *X", "", card = "1234")
        ))
        assertEquals(2, r.rows); assertEquals(85.0, r.statementSum, 0.001)
        assertEquals(1, r.added.size); assertEquals("FACEBK *X", r.added.single().merchant)
        assertEquals(listOf(80.0), r.onlyApp.map { it.amount })
        assertTrue(d > 0 && mo > 0)
    }

    private fun reset() { Db.get(ctx).importJson(org.json.JSONObject().put("tx", org.json.JSONArray())); Prefs.get(ctx).edit().clear().apply(); Cats.load(ctx) }

    @Test fun splitAndStatementMerge() {
        reset(); val db = Db.get(ctx)
        val y = dayStart(System.currentTimeMillis()) - Db.DAY
        Ingest.handle(ctx, "בוצעה עסקה\nב-שופרסל בסך ₪200 בכרטיס ויזה 1234, פרטים", y + 10 * 3600000L, Src.NOTIF_CAL, "cal", "")
        val t = db.query("amount=200").single()
        assertTrue(Split.split(ctx, t, 50.0, "Алкоголь"))
        assertEquals(listOf(50.0, 150.0), db.query("merchant='שופרסל'").map { it.amount }.sorted())
        // the statement line of 200 merges into the split, no new 200
        Importers.commit(ctx, listOf(ImportRow(y + 12 * 3600000L, 200.0, Types.EXPENSE, "שופרסל", "", card = "1234")))
        assertEquals(0, db.query("amount=200").size)
        assertTrue(db.query("merchant='שופרסל'").all { it.src and Src.STATEMENT != 0 })
        // deleting the piece gives the amount back
        Split.delete(ctx, db.query("amount=50").single())
        assertEquals(200.0, db.query("merchant='שופרסל'").single().amount, 0.001)
    }

    @Test fun categoriesAndGoals() {
        reset(); val db = Db.get(ctx)
        assertTrue(Cats.add(ctx, "3D-печать", "🖨️"))
        assertTrue("3D-печать" in Cats.expense); assertEquals("🖨️", Cats.icon("3D-печать"))
        val now = System.currentTimeMillis()
        db.insert(Tx(ts = now, amount = 100.0, category = "3D-печать", src = Src.MANUAL))
        Cats.rename(ctx, "3D-печать", "Принтер", "🖨️")
        assertEquals("Принтер", db.query("amount=100").single().category)
        Cats.delete(ctx, "Принтер")
        assertEquals("Другое", db.query("amount=100").single().category)
        assertFalse("Принтер" in Cats.expense)
        // goal: 10% of income
        db.insert(Tx(ts = now, amount = 10000.0, type = Types.INCOME, category = "Зарплата", src = Src.MANUAL))
        Budget.putGoal(ctx, Budget.Goal("Отпуск", "✈️", 5000.0, 10.0, 0.0))
        assertTrue("Отпуск" in Cats.expense)
        val m = monthStart(now)
        assertEquals(1000.0, Budget.reserved(ctx, m, 10000.0), 0.001)
        Budget.deposit(ctx, Budget.goals(ctx).single(), 1000.0)
        db.insert(Tx(ts = now, amount = 300.0, category = "Отпуск", src = Src.MANUAL))
        assertEquals(700.0, Budget.balance(ctx, "Отпуск"), 0.001)
        assertEquals(1000.0, Budget.reserved(ctx, m, 10000.0), 0.001)
        // settings survive backup/restore
        val full = Backup.full(ctx)
        Prefs.get(ctx).edit().clear().apply(); Cats.load(ctx)
        Prefs.import(ctx, full.getJSONObject("settings"))
        assertEquals("Отпуск", Budget.goals(ctx).single().name)
        assertTrue("Отпуск" in Cats.expense)
    }

    @Test fun limitsRecurringForecast() {
        reset(); val db = Db.get(ctx)
        val m = monthStart(System.currentTimeMillis())
        // HOT 99.9 each of the last 3 months on the 26th, not yet this month
        for (i in 1..3) db.insert(Tx(ts = addMonths(m, -i) + 25 * Db.DAY, amount = 99.9, merchant = "HOT", category = "Подписки", src = Src.STATEMENT))
        // supermarket several times a month — not "recurring"
        for (i in 1..3) for (d in listOf(2, 9)) db.insert(Tx(ts = addMonths(m, -i) + d * Db.DAY, amount = 50.0, merchant = "סטופ", category = "Продукты", src = Src.STATEMENT))
        val rec = Budget.recurring(ctx, m)
        assertEquals(listOf("HOT"), rec.map { it.name }); assertNull(rec.single().paidTs)
        assertEquals(99.9, Budget.forecast(ctx, m).expectedRecurring, 0.001)
        Budget.setLimit(ctx, "Продукты", 100.0)
        val a = Tx(ts = m + Db.DAY, amount = 85.0, category = "Продукты", src = Src.MANUAL); db.insert(a)
        assertNotNull(Budget.limitAlert(ctx, a))
        val b = Tx(ts = m + Db.DAY, amount = 30.0, category = "Продукты", src = Src.MANUAL); db.insert(b)
        assertTrue(Budget.limitAlert(ctx, b)!!.contains("превышен"))
    }

    @Test fun walletTokenColumnAndRoundedSms() {
        reset(); val db = Db.get(ctx)
        val y = dayStart(System.currentTimeMillis()) - 2 * Db.DAY
        val d = java.util.Calendar.getInstance().apply { timeInMillis = y }
        val date = "%02d/%02d/%d".format(d.get(java.util.Calendar.DAY_OF_MONTH), d.get(java.util.Calendar.MONTH) + 1, d.get(java.util.Calendar.YEAR))
        Ingest.handle(ctx, "בוצעה עסקה\nב-סטופ בסך ₪47 בכרטיס ויזה 1234, פרטים", y + 10 * 3600000L, Src.NOTIF_CAL, "cal", "")
        // Cal SMS with a rounded amount for a 538,68 purchase
        Ingest.handle(ctx, "היי, בכרטיס ויזה H&O המסתיים ב-1234 קיבלנו בקשה לעסקה ב-$date במרכזה בסך 538 שח.", y + 11 * 3600000L, Src.SMS, "CAL")
        val rows = Importers.table(listOf(
            listOf("פירוט עסקאות לכרטיס ויזה המסתיים ב-1234"),
            listOf("תאריך עסקה", "שם בית עסק", "סכום עסקה", "סכום חיוב", "סוג עסקה", "ענף", "הערות", "4 ספרות אחרונות של כרטיס דיגיטלי"),
            listOf(date, "סטופ", "47", "47", "רגילה", "מזון ומשקאות", "", "8891"),
            listOf(date, "מרכזה", "538.68", "538.68", "רגילה", "מזון ומשקאות", "", "3328"),
            listOf(date, "KSP נצרת", "2579", "266", "תשלומים", "", "עסקה ב-10 תשלומים", "8891")
        ))
        assertTrue(rows.all { it.card == "1234" })
        assertEquals(10, rows[2].installments); assertEquals(1, rows[2].instN)
        Importers.commit(ctx, rows)
        assertEquals(1, db.query("amount=47").size)
        assertEquals(0, db.query("amount=538").size); assertEquals(1, db.query("amount=538.68").size)
        assertEquals(1, Plans.all(db).size)
    }

    @Test fun bankSmsAndStatementMerge() {
        reset(); val db = Db.get(ctx)
        val y = dayStart(System.currentTimeMillis()) - 2 * Db.DAY
        Ingest.handle(ctx, "♦️ 12-345:\nנפרע שיק בסך\n2,500.00 שח\nשמספרו 55501", y + 20 * 3600000L, Src.SMS, "Poalim")
        Importers.commit(ctx, listOf(ImportRow(y + 12 * 3600000L, 2500.0, Types.EXPENSE, "Check", "")))
        assertEquals(1, db.query("amount=2500").size)
    }

    @Test fun pushThenInstallmentSms() {
        reset(); val db = Db.get(ctx)
        val now = System.currentTimeMillis()
        val c = java.util.Calendar.getInstance(); val d = c.get(java.util.Calendar.DAY_OF_MONTH); val mo = c.get(java.util.Calendar.MONTH) + 1
        Ingest.handle(ctx, "בוצעה עסקה\nב-KSP נצרת בסך ₪3490 בכרטיס ויזה 1234, פרטים", now - 3600000, Src.NOTIF_CAL, "cal", "")
        assertEquals(1, db.query("type=? AND amount=3490", arrayOf(Types.EXPENSE)).size)
        Ingest.handle(ctx, "היי, בכרטיס ויזה H&O המסתיים ב-1234 קיבלנו בקשה לעסקת תשלומים ב-$d/$mo בKSP נצרת ב-10 תשלומים בסך 3490 שח.", now - 3000000, Src.SMS, "CAL")
        assertEquals(0, db.query("type=? AND amount=3490", arrayOf(Types.EXPENSE)).size)
        assertEquals(10, Plans.all(db).single().count)
        // manual conversion
        reset()
        Ingest.handle(ctx, "בוצעה עסקה\nב-KSP נצרת בסך ₪3490 בכרטיס ויזה 1234, פרטים", now - 3600000, Src.NOTIF_CAL, "cal", "")
        val t = db.query("amount=3490").single()
        Plans.fromPurchase(ctx, t, 12)
        assertEquals(Types.PLAN, db.byId(t.id)!!.type)
        // statement with "ב-12 תשלומים" later lands on the same plan
        Importers.commit(ctx, listOf(ImportRow(t.ts, 291.0, Types.EXPENSE, "KSP נצרת", "", card = "1234", installments = 12, instN = 1, total = 3490.0)))
        assertEquals(1, Plans.all(db).size)
    }

    @Test fun monthlyRecurring() {
        reset(); val db = Db.get(ctx)
        val now = System.currentTimeMillis(); val m = monthStart(now)
        val prev = addMonths(m, -1) + 15 * Db.DAY + 10 * 3600000L
        val merchant = "מרכז קהילתי בנצרת עלית ע\"ש גורדון וברקוב"
        db.insert(Tx(ts = prev, amount = 380.0, category = "Дети", merchant = merchant, card = "1234", src = Src.SMS))
        val t = db.query("amount=380").single()
        val plan = Plans.fromRecurring(ctx, t, addMonths(m, 7), "Гимнастика")
        assertEquals(8, plan.count)
        val planned = db.query("grp=?", arrayOf("plan:${plan.id}:1")).single()
        assertEquals(m, monthStart(planned.ts)); assertEquals(1, java.util.Calendar.getInstance().apply { timeInMillis = planned.ts }.get(java.util.Calendar.DAY_OF_MONTH))
        assertEquals(760.0, db.query("amount=380").sumOf { it.amount }, 0.001)
        // the real Cal charge later this month merges into the planned payment
        val real = Tx(ts = maxOf(now, m + 3600000L), amount = 380.0, category = "Другое", merchant = merchant, card = "1234", src = Src.NOTIF_CAL)
        assertFalse(db.addOrMerge(real).second)
        assertEquals(2, db.query("amount=380").size)
        // and the statement line too
        Importers.commit(ctx, listOf(ImportRow(dayStart(maxOf(now, m + 3600000L)) + 12 * 3600000L, 380.0, Types.EXPENSE, merchant, "", card = "1234")))
        assertEquals(2, db.query("amount=380").size)
    }

    @Test fun monthlyBankPlans() {
        reset(); val db = Db.get(ctx)
        val now = System.currentTimeMillis(); val m = monthStart(now)
        Prefs.get(ctx).edit().putString("jointAccount", "12-999").putBoolean("transfersAreAlimony", true).apply()
        listOf("שיק", "Check").forEach { db.setRule(Parsers.merchantKey(it), "Аренда (чек)", "Аренда") }
        // last month: rent cheque + alimony on the joint account
        val prev = addMonths(m, -1) + 9 * Db.DAY
        Ingest.handle(ctx, "♦️ 12-345:\nנפרע שיק בסך\n2,500.00 שח\nשמספרו 1", prev, Src.SMS, "Poalim")
        Ingest.handle(ctx, "♦️ 12-999:\nחשבונך זוכה בסך\n3,200.00 ש\"ח.", prev, Src.SMS, "Poalim")
        val rent = db.query("amount=2500").single(); val al = db.query("amount=3200").single()
        assertEquals("Аренда", rent.category); assertEquals(Transfers.ALIMONY, al.category)
        Plans.fromRecurring(ctx, rent, addMonths(m, 3), "Аренда"); Plans.fromRecurring(ctx, al, addMonths(m, 3), "Алименты")
        fun monthExp() = db.between(m, addMonths(m, 1)).filter { it.type == Types.EXPENSE }.sumOf { it.amount }
        assertEquals(5700.0, monthExp(), 0.001)
        // this month: the same SMS + the bank statement lines → still counted once
        val day = maxOf(now, m + 3600000L)
        Ingest.handle(ctx, "♦️ 12-345:\nנפרע שיק בסך\n2,500.00 שח\nשמספרו 2", day, Src.SMS, "Poalim")
        Ingest.handle(ctx, "♦️ 12-999:\nחשבונך זוכה בסך\n3,200.00 ש\"ח.", day, Src.SMS, "Poalim")
        assertEquals(5700.0, monthExp(), 0.001)
        Importers.commit(ctx, listOf(ImportRow(dayStart(day) + 12 * 3600000L, 2500.0, Types.EXPENSE, "Check", ""),
            ImportRow(dayStart(day) + 12 * 3600000L, 3200.0, Types.EXPENSE, "Transfer - mobile", "")))
        assertEquals(5700.0, monthExp(), 0.001)
    }
}
