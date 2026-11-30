package com.shakhov.finance

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.work.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlin.math.abs

fun fmtMoney(v: Double, cur: String = "ILS"): String {
    val s = String.format(Locale("ru"), "%,.2f", v).replace(",00", "")
    return when (cur) { "ILS" -> "$s ₪"; "USD" -> "$$s"; "EUR" -> "€$s"; else -> "$s $cur" }
}

val ruLocale = Locale("ru")
fun fmtDate(ts: Long, p: String = "d MMMM") = SimpleDateFormat(p, ruLocale).format(Date(ts))

fun monthStart(ts: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ts; set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun addMonths(ts: Long, n: Int): Long = Calendar.getInstance().apply { timeInMillis = ts; add(Calendar.MONTH, n) }.timeInMillis

fun dayStart(ts: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ts; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

object Prefs {
    fun get(ctx: Context): SharedPreferences = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** Shape of a message without numbers — to hide similar unrecognised messages. */
    fun signature(text: String) = Parsers.clean(text).replace(Regex("[\\d.,:/₪-]+"), "#").replace(Regex("\\s+"), " ").take(40)
    fun ignored(ctx: Context): Set<String> = get(ctx).getStringSet("ignoredSigs", emptySet())!!
    fun ignore(ctx: Context, text: String) { get(ctx).edit().putStringSet("ignoredSigs", ignored(ctx) + signature(text)).apply() }

    /** Apps (not yet enabled) that posted notifications with shekel amounts. */
    fun rememberPkg(ctx: Context, pkg: String, sample: String) {
        val p = get(ctx)
        val o = JSONObject(p.getString("seenPkgs", "{}")!!)
        o.put(pkg, sample.take(200))
        p.edit().putString("seenPkgs", o.toString()).apply()
    }

    /** Settings that must survive a restore from the Google Drive copy. */
    private val exported = listOf("cats_custom", "goals", "limits", "jointAccount", "calDay", "transfersAreAlimony")
    private val exportedSets = listOf("cats_hidden", "ignoredSigs", "pkgs")

    fun export(ctx: Context): JSONObject {
        val p = get(ctx); val o = JSONObject()
        exported.forEach { k -> p.all[k]?.let { o.put(k, it) } }
        exportedSets.forEach { k -> o.put(k, JSONArray(p.getStringSet(k, emptySet())!!.toList())) }
        return o
    }

    fun import(ctx: Context, o: JSONObject?) {
        if (o == null) return
        val e = get(ctx).edit()
        exported.forEach { k -> if (o.has(k)) { val v = o.get(k); when (v) { is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v); else -> e.putString(k, v.toString()) } } }
        exportedSets.forEach { k -> o.optJSONArray(k)?.let { a -> e.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) } }
        e.apply()
        Cats.load(ctx)
    }

    fun seenPkgs(ctx: Context): Map<String, String> {
        val o = JSONObject(get(ctx).getString("seenPkgs", "{}")!!)
        return o.keys().asSequence().associateWith { o.getString(it) }
    }
}

/** One-time fixes after updates. */
object Migrate {
    fun run(ctx: Context) {
        val p = Prefs.get(ctx)
        if (!p.getBoolean("fix_ads_v3", false)) {
            val db = Db.get(ctx)
            db.query("src=?", arrayOf(Src.SMS.toString())).filter { it.raw.isNotEmpty() && Parsers.parse(it.raw) == null }
                .forEach { db.delete(it.id) }
            p.edit().putBoolean("fix_ads_v3", true).apply()
            db.changed()
        }
        if (!p.getBoolean("fix_notif_v6", false)) {
            // remove "payments" that were really chat replies or promo pushes
            val db = Db.get(ctx)
            val notifOnly = listOf(Src.NOTIF_OTHER, Src.NOTIF_CAL)
            db.query("src IN (${Src.NOTIF_OTHER},${Src.NOTIF_CAL})").filter { it.src in notifOnly }.forEach { t ->
                val raw = Parsers.clean(t.raw)
                if (raw.contains("Claude") || t.merchant.contains("Claude") || Parsers.isAd(raw) || Parsers.isAd(Parsers.clean(t.merchant))) db.delete(t.id)
            }
            db.query("merchant LIKE 'בוצעה עסקה%'").forEach { it.merchant = ""; it.merchantRu = ""; db.update(it) }
            val enabled = p.getStringSet("pkgs", emptySet())!!.filterNot { NotifService.blocked(it) }.toSet()
            p.edit().putStringSet("pkgs", enabled).putBoolean("fix_notif_v6", true).apply()
            db.changed()
        }
        if (!p.getBoolean("repair_v7", false)) { Repair.run(ctx); p.edit().putBoolean("repair_v7", true).apply() }
        Transfers.link(ctx)
        if (!p.getBoolean("wallet_tokens_v15", false)) { Repair.walletTokens(ctx); p.edit().putBoolean("wallet_tokens_v15", true).apply() }
        if (!p.getBoolean("rent_alimony_v19", false)) {
            // user rules (30.11): checks are rent; mobile transfers from the main account are alimony
            val db = Db.get(ctx)
            listOf("שיק", "Check", "צ'ק").forEach { db.setRule(Parsers.merchantKey(it), "Аренда (чек)", "Аренда") }
            db.query("type=? AND card=''", arrayOf(Types.EXPENSE)).filter { t ->
                t.note.startsWith("чек") || Parsers.merchantKey(t.merchant) in listOf("שיק", "check", "צ ק")
            }.forEach { it.category = "Аренда"; it.merchantRu = "Аренда (чек)"; db.update(it) }
            p.edit().putBoolean("transfersAreAlimony", true).putBoolean("rent_alimony_v19", true).apply()
            Transfers.link(ctx); db.changed()
        }
        if (!p.getBoolean("bank_balance_v17", false)) {
            // bank lines from 1.0.16 and earlier where the running balance was read as the amount ("תמה גרופ 1", "Check 2")
            val db = Db.get(ctx)
            db.query("src=? AND card=''", arrayOf(Src.STATEMENT.toString())).filter { Regex("\\s[12]$").containsMatchIn(it.merchant) }.forEach { db.delete(it.id) }
            p.edit().putBoolean("bank_balance_v17", true).apply(); db.changed()
        }
        if (!p.getBoolean("seed_cards_v16", false)) {
            // the old table used the Google Wallet number of the card (8891) — put the real card
            val db = Db.get(ctx)
            val live = Src.SMS or Src.NOTIF_CAL or Src.NOTIF_WALLET or Src.NOTIF_OTHER
            val real = db.query("(src & ?)!=0 AND (src & ?)=0 AND card!=''", arrayOf(live.toString(), Src.SEED.toString())).groupingBy { it.card }.eachCount()
            real.maxByOrNull { it.value }?.key?.let { main ->
                db.query("(src & ?)!=0 AND card!=''", arrayOf(Src.SEED.toString())).filter { it.card !in real.keys }.forEach { it.card = main; db.update(it) }
            }
            p.edit().putBoolean("seed_cards_v16", true).apply(); db.changed()
        }
        if (!p.getBoolean("plan_dups_v12", false)) {
            // old statement imports left the full installment price as a normal expense next to the plan
            val db = Db.get(ctx)
            Plans.all(db).forEach { pl ->
                db.query("type=? AND grp='' AND src=?", arrayOf(Types.EXPENSE, Src.STATEMENT.toString()))
                    .filter { abs(it.amount - pl.total) < 0.005 && Parsers.merchantKey(it.merchant) == Parsers.merchantKey(pl.merchant) }
                    .forEach { db.delete(it.id) }
            }
            p.edit().putBoolean("plan_dups_v12", true).apply(); db.changed()
        }
        if (!p.getBoolean("names_v11", false)) {
            // replace machine transliterations («Аиис Нцрт») with known chain names
            val db = Db.get(ctx)
            db.query("merchant!=''").forEach { t ->
                val rule = db.rule(Parsers.merchantKey(t.merchant))?.first?.takeIf { it.isNotEmpty() }
                if (rule != null) return@forEach
                val auto = t.merchantRu.isEmpty() || t.merchantRu == Dict.translate(ctx, t.merchant) || t.merchantRu == Parsers.translit(t.merchant)
                if (!auto) return@forEach
                Dict.merchantName(ctx, t.merchant)?.let { t.merchantRu = it; db.update(t) }
            }
            p.edit().putBoolean("names_v11", true).apply(); db.changed()
        }
        if (!p.getBoolean("max_v8", false)) {
            val db = Db.get(ctx)
            db.query("type IN (?,?)", arrayOf(Types.TRANSFER, Types.EXPENSE)).filter { Max.isMax(it.merchant) || (it.card.isEmpty() && Max.isMax(it.raw)) }
                .forEach { Max.apply(it); db.update(it) }
            p.edit().putBoolean("max_v8", true).apply(); db.changed()
        }
        if (!p.getBoolean("plans_v5", false)) {
            Plans.migrate(ctx)
            p.edit().putBoolean("plans_v5", true).apply()
        }
        Plans.syncAll(ctx)
        if (!p.getBoolean("fix_seed_grp_v4", false)) {
            // Old table split the Merkaza receipt (538,68 ₪) into 4 categories without a group mark —
            // mark it so a later SMS/statement of 538,68 merges instead of adding a duplicate.
            val db = Db.get(ctx)
            db.query("src=? AND note LIKE '%538,68%'", arrayOf(Src.SEED.toString())).forEach {
                it.grp = "seed-merkaza-0811"; it.grpTotal = 538.68; db.update(it)
            }
            p.edit().putBoolean("fix_seed_grp_v4", true).apply()
            db.changed()
        }
    }
}

/** One-time import of the old «Мои траты» table. */
object Seed {
    fun run(ctx: Context) {
        val p = Prefs.get(ctx)
        if (p.getBoolean("seeded", false)) return
        val db = Db.get(ctx)
        // seed.json (old «Мои траты» table) is personal data: kept out of git, only in the first locally built APK
        val text = runCatching { ctx.assets.open("seed.json").bufferedReader().readText() }.getOrNull()
        if (text == null) { p.edit().putBoolean("seeded", true).apply(); return }
        val a = JSONArray(text)
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val items = o.optJSONArray("items")?.let { arr ->
                (0 until arr.length()).map { j ->
                    val it = arr.getJSONArray(j)
                    Item(it.getString(0), it.getString(1), it.getDouble(2), it.getString(3), o.getString("c"))
                }
            } ?: emptyList()
            val t = Tx(
                ts = df.parse(o.getString("d") + " 12:00")!!.time, amount = o.getDouble("a"), category = o.getString("c"),
                merchant = o.getString("m"), merchantRu = o.optString("mr"), note = o.optString("n"),
                card = o.optString("card"), src = Src.SEED, items = items
            )
            db.insert(t)
            val key = Parsers.merchantKey(t.merchant)
            if (key.isNotEmpty() && t.category !in listOf("Алкоголь", "Хозтовары", "Гигиена"))
                db.setRule(key, t.merchantRu.ifEmpty { null }, t.category)
        }
        p.edit().putBoolean("seeded", true).putLong("smsFrom", df.parse("2026-11-15 00:00")!!.time).apply()
        db.changed()
    }
}

/** Automatic copy of all data to a file the user picked once (e.g. in Google Drive). */
object Backup {
    fun uri(ctx: Context): Uri? = Prefs.get(ctx).getString("backupUri", null)?.let { Uri.parse(it) }

    private val lock = Any()

    /** Copy right away in a background thread (app closed, SMS recorded). */
    fun writeNowAsync(ctx: Context) { val c = ctx.applicationContext; Thread { write(c) }.start() }

    fun write(ctx: Context): Boolean = synchronized(lock) { writeLocked(ctx) }

    private fun writeLocked(ctx: Context): Boolean {
        val u = uri(ctx) ?: return false
        return runCatching {
            ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(full(ctx).toString().toByteArray()) }
            Prefs.get(ctx).edit().putLong("backupAt", System.currentTimeMillis()).apply()
            true
        }.getOrDefault(false)
    }

    fun full(ctx: Context): JSONObject = Db.get(ctx).exportJson().put("settings", Prefs.export(ctx))
        .put("lastCrash", CrashLog.last(ctx) ?: "")

    fun writeTo(ctx: Context, u: Uri): Boolean = runCatching {
        ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(full(ctx).toString().toByteArray()) }; true
    }.getOrDefault(false)

    fun restore(ctx: Context, u: Uri) {
        val s = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val o = JSONObject(s)
        Prefs.import(ctx, o.optJSONObject("settings"))
        Db.get(ctx).importJson(o)
        Prefs.get(ctx).edit().putBoolean("seeded", true).apply()
    }

    /** Debounced: copy 2 minutes after the last change; plus a daily safety copy. */
    fun schedule(ctx: Context) {
        if (uri(ctx) == null) return
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniqueWork("backup-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<BackupWorker>().setInitialDelay(2, TimeUnit.MINUTES).build())
        wm.enqueueUniquePeriodicWork("backup-daily", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build())
    }
}

class BackupWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result = if (Backup.write(applicationContext)) Result.success() else Result.retry()
}

/** Fixes data recorded by earlier versions (Cal pushes without shop, double pushes, wallet tokens, installment amounts). */
object Repair {
    /**
     * A Cal export put Google Wallet token numbers (8891, 3328…) in place of the card, so statement lines did not merge
     * with the purchases already known by SMS / push. Merge them back, drop rounded-SMS doubles, fix installment rows.
     */
    fun walletTokens(ctx: Context) {
        val db = Db.get(ctx)
        val live = Src.SMS or Src.NOTIF_CAL or Src.NOTIF_WALLET or Src.NOTIF_OTHER
        val realCards = db.query("(src & ?)!=0 AND card!=''", arrayOf(live.toString())).groupingBy { it.card }.eachCount()
        val main = realCards.maxByOrNull { it.value }?.key ?: return
        val gone = mutableSetOf<Long>()
        db.query("src=? AND card!='' AND card NOT IN (${realCards.keys.joinToString(",") { "'$it'" }})", arrayOf(Src.STATEMENT.toString()), "ts ASC").forEach { t ->
            val twin = db.query("id!=? AND type=? AND ts BETWEEN ? AND ? AND card IN ('$main','')", arrayOf(t.id.toString(), t.type,
                (t.ts - Db.DAY - Db.DAY / 2).toString(), (t.ts + Db.DAY + Db.DAY / 2).toString()))
                .filter { it.id !in gone && (abs(it.amount - t.amount) < 0.005 || (it.grp.isNotEmpty() && abs(it.grpTotal - t.amount) < 0.005)) && Parsers.sameMerchant(it.merchant, t.merchant) }
                .minByOrNull { (if (it.src and Src.STATEMENT != 0) 10 * Db.DAY else 0L) + abs(it.ts - t.ts) }
            if (twin != null) {
                val group = if (twin.grp.isNotEmpty() && !twin.grp.startsWith("plan:")) db.query("grp=?", arrayOf(twin.grp)) else listOf(twin)
                group.forEach { it.src = it.src or Src.STATEMENT; db.update(it) }
                db.delete(t.id); gone += t.id
            } else {
                // first payment of an installment purchase that is already a plan
                val plan = Plans.all(db).firstOrNull { Parsers.merchantKey(it.merchant) == Parsers.merchantKey(t.merchant) && abs(Plans.payment(it, 1) - t.amount) < 0.005 }
                if (plan != null && t.note.contains("תשלומים")) { db.delete(t.id); gone += t.id }
                else { t.card = main; db.update(t) }
            }
        }
        // rounded SMS (538) next to the exact amount (538,68)
        db.query("src=? AND type=?", arrayOf(Src.SMS.toString(), Types.EXPENSE)).filter { it.amount == Math.floor(it.amount) && it.grp.isEmpty() }.forEach { sms ->
            val twin = db.query("id!=? AND type=? AND ts BETWEEN ? AND ?", arrayOf(sms.id.toString(), Types.EXPENSE,
                (sms.ts - Db.DAY).toString(), (sms.ts + Db.DAY).toString()))
                .firstOrNull { o -> val amt = if (o.grp.isNotEmpty() && !o.grp.startsWith("plan:")) o.grpTotal else o.amount
                    abs(amt - sms.amount) in 0.005..0.999 && Parsers.sameMerchant(o.merchant, sms.merchant) && o.src and Src.SMS == 0 }
            if (twin != null) {
                val group = if (twin.grp.isNotEmpty() && !twin.grp.startsWith("plan:")) db.query("grp=?", arrayOf(twin.grp)) else listOf(twin)
                group.forEach { it.src = it.src or Src.SMS; db.update(it) }
                db.delete(sms.id)
            }
        }
        db.changed()
    }

    fun run(ctx: Context) {
        val db = Db.get(ctx)
        // 1) Cal pushes recorded without shop/card: read them again
        db.query("merchant='' AND raw LIKE '%בוצעה עסקה%'").forEach { t ->
            val text = t.raw.substringBefore("\n———").replace(Regex("^\\[[^]]*]\\s*"), "")
            (Parsers.parse(text) as? Parsers.Result.T)?.p?.let { pp ->
                t.merchant = pp.merchant; if (t.card.isEmpty()) t.card = pp.card
                if (t.category == "Другое") { val c = t.copy(merchantRu = ""); Dict.enrich(ctx, c, pp.kind); t.category = c.category; if (t.merchantRu.isEmpty()) t.merchantRu = c.merchantRu }
                db.update(t)
            }
        }
        // 2) same push twice within 5 minutes
        val notif = Src.NOTIF_CAL or Src.NOTIF_WALLET or Src.NOTIF_OTHER
        val all = db.query("(src & ?)!=0", arrayOf(notif.toString()), "ts ASC")
        val gone = mutableSetOf<Long>()
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = all[i]; val b = all[j]
            if (b.ts - a.ts > 300000) break
            if (a.id in gone || b.id in gone) continue
            if (abs(a.amount - b.amount) < 0.005 && Parsers.sameMerchant(a.merchant, b.merchant) && b.src and notif == b.src) { db.delete(b.id); gone += b.id }
        }
        // 3) a statement line equal to a split receipt (e.g. Merkaza 538,68) — keep the split, drop the line
        db.query("grp!='' AND grp NOT LIKE 'plan:%' AND grpTotal>0").groupBy { it.grp }.forEach { (_, g) ->
            val ts = g.first().ts; val total = g.first().grpTotal
            db.query("src=? AND grp='' AND ts BETWEEN ? AND ?", arrayOf(Src.STATEMENT.toString(), (ts - Db.DAY - Db.DAY / 2).toString(), (ts + Db.DAY + Db.DAY / 2).toString()))
                .firstOrNull { abs(it.amount - total) < 0.005 }?.let { line ->
                    db.delete(line.id); g.forEach { it.src = it.src or Src.STATEMENT; db.update(it) }
                }
        }
        // 4) installment payments that got the full purchase price
        Plans.all(db).forEach { pl ->
            db.query("grp LIKE ?", arrayOf("plan:${pl.id}:%")).forEach { t ->
                val n = t.grp.substringAfterLast(':').toIntOrNull() ?: 0
                if (n > 0 && pl.count > 1 && t.amount > Plans.total(pl) / 2) { t.amount = Plans.payment(pl, n); db.update(t) }
            }
        }
        db.changed()
    }
}

/** Keeps the last error so it reaches the Google Drive copy (Claude can read it there). */
object CrashLog {
    fun save(ctx: Context, e: Throwable, where: String) {
        val text = "${fmtDate(System.currentTimeMillis(), "dd.MM.yyyy HH:mm:ss")} [$where] v${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()}\n" +
            android.util.Log.getStackTraceString(e).take(6000)
        Prefs.get(ctx).edit().putString("lastCrash", text).commit()
    }
    fun last(ctx: Context): String? = Prefs.get(ctx).getString("lastCrash", null)

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, prev))
    }

    private class Handler(val ctx: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching { save(ctx, e, "сбой: ${t.name}"); Backup.write(ctx) }
            prev?.uncaughtException(t, e)
        }
    }
}
