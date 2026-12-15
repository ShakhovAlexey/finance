package com.shakhov.finance

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipInputStream
import kotlin.math.abs

data class ImportRow(
    var ts: Long,
    var amount: Double,
    var type: String,
    var merchant: String,
    var note: String,
    var include: Boolean = true,
    var reason: String = "",
    var card: String = "",
    var installments: Int = 0,
    var instN: Int = 0,
    var total: Double = 0.0,
    var branch: String = "",
    var kind: String = ""
)

object Importers {
    /** Charge day found in the last Cal file ("עסקאות לחיוב ב-02/12/2026"). */
    var lastChargeDay: Int? = null

    private val branchCat = mapOf(
        "מזון ומשקאות" to "Продукты", "מסעדות" to "Кафе и рестораны", "מזון מהיר" to "Кафе и рестораны",
        "רפואה ובריאות" to "Здоровье", "פארם" to "Здоровье", "ילדים" to "Дети", "אנרגיה" to "Транспорт и авто",
        "תחבורה" to "Транспорт и авто", "רכב" to "Транспорт и авто", "ריהוט ובית" to "Хозтовары", "ביגוד" to "Одежда",
        "אופנה" to "Одежда", "ביטוח" to "Дом и счета", "מוסדות" to "Дом и счета", "חשמל" to "Дом и счета"
    )

    fun categoryFor(r: ImportRow): String? {
        if (r.branch.contains("תקשורת") && r.kind.contains("הוראת קבע")) return "Подписки"
        return branchCat.entries.firstOrNull { r.branch.contains(it.key) }?.value
    }

    fun load(ctx: Context, uri: Uri, name: String): List<ImportRow> {
        val lower = name.lowercase()
        val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val isPdf = bytes.size > 4 && String(bytes, 0, 4) == "%PDF"
        val rows = when {
            isPdf || lower.endsWith(".pdf") -> pdf(ctx, bytes)
            isZip || lower.endsWith(".xlsx") -> table(xlsx(bytes.inputStream()))
            else -> table(csv(String(bytes, Charsets.UTF_8)))
        }
        markKnown(ctx, rows)
        lastChargeDay?.let { d ->
            if (d in 1..31 && d != Plans.chargeDay(ctx)) { Prefs.get(ctx).edit().putInt("calDay", d).apply(); Plans.onChargeDayChanged(ctx) }
        }
        return rows
    }

    // ---------------- XLSX (minimal reader: shared strings + all sheets) ----------------
    fun xlsx(input: InputStream): List<List<String>> {
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name.startsWith("xl/sharedStrings") || e.name.startsWith("xl/worksheets/sheet")) files[e.name] = z.readBytes()
                e = z.nextEntry
            }
        }
        val shared = mutableListOf<String>()
        files["xl/sharedStrings.xml"]?.let { b ->
            val p = Xml.newPullParser(); p.setInput(b.inputStream(), "UTF-8")
            var inSi = false; val sb = StringBuilder(); var inT = false
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> when (p.name) { "si" -> { inSi = true; sb.clear() }; "t" -> inT = true }
                    XmlPullParser.TEXT -> if (inSi && inT) sb.append(p.text)
                    XmlPullParser.END_TAG -> when (p.name) { "si" -> { shared += sb.toString(); inSi = false }; "t" -> inT = false }
                }
            }
        }
        val out = mutableListOf<List<String>>()
        files.keys.filter { it.startsWith("xl/worksheets/sheet") }.sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }.forEach { k ->
            val p = Xml.newPullParser(); p.setInput(files[k]!!.inputStream(), "UTF-8")
            var row = sortedMapOf<Int, String>(); var col = 0; var type = ""; var inV = false; val sb = StringBuilder()
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "row" -> row = sortedMapOf()
                        "c" -> { col = colIndex(p.getAttributeValue(null, "r") ?: ""); type = p.getAttributeValue(null, "t") ?: ""; sb.clear() }
                        "v", "t" -> inV = true
                    }
                    XmlPullParser.TEXT -> if (inV) sb.append(p.text)
                    XmlPullParser.END_TAG -> when (p.name) {
                        "v", "t" -> inV = false
                        "c" -> {
                            val v = sb.toString()
                            row[col] = if (type == "s") shared.getOrElse(v.toIntOrNull() ?: -1) { "" } else v
                        }
                        "row" -> if (row.isNotEmpty()) {
                            val max = row.lastKey()
                            out += (0..max).map { row[it] ?: "" }
                        }
                    }
                }
            }
        }
        return out
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break }
        return maxOf(0, n - 1)
    }

    fun csv(s: String): List<List<String>> {
        val sep = if (s.lineSequence().take(5).sumOf { it.count { c -> c == ';' } } > s.lineSequence().take(5).sumOf { it.count { c -> c == ',' } }) ';' else ','
        return s.lines().filter { it.isNotBlank() }.map { line ->
            val cells = mutableListOf<String>(); val sb = StringBuilder(); var q = false
            for (ch in line) {
                when {
                    ch == '"' -> q = !q
                    ch == sep && !q -> { cells += sb.toString().trim(); sb.clear() }
                    else -> sb.append(ch)
                }
            }
            cells += sb.toString().trim(); cells
        }
    }

    // ---------------- Generic table → rows (Cal export and similar) ----------------
    private val reInst = Regex("תשלום\\s*(\\d+)\\s*מתוך\\s*(\\d+)")

    fun table(rows0: List<List<String>>): List<ImportRow> {
        // Cal headers are split over two lines ("סכום\nחיוב") — normalise
        val rows = rows0.map { r -> r.map { it.replace('\n', ' ').replace(Regex("\\s+"), " ").trim() } }
        val out = mutableListOf<ImportRow>()
        lastChargeDay = null
        var dateC = -1; var merchC = -1; var amtC = -1; var noteC = -1; var cardC = -1; var totC = -1; var branchC = -1; var kindC = -1
        var card = ""
        for (r in rows) {
            val joined = r.joinToString(" ")
            Regex("(?:המסתיים ב|מסתיים ב|ending|\\*{2,})\\s*-?\\s*(\\d{4})").find(joined)?.let { card = it.groupValues[1] }
            Regex("לחיוב ב-?\\s*(\\d{1,2})/\\d{1,2}/\\d{2,4}").find(joined)?.let { lastChargeDay = it.groupValues[1].toIntOrNull() }
            val isHeader = r.any { it.contains("תאריך") } && r.any { it.contains("סכום") }
            if (isHeader) {
                fun find(vararg keys: String) = keys.firstNotNullOfOrNull { k -> r.indexOfFirst { it.contains(k) }.takeIf { it >= 0 } } ?: -1
                dateC = find("תאריך עסקה", "תאריך רכישה", "תאריך")
                merchC = find("שם בית", "בית עסק", "שם העסק", "תיאור", "פירוט")
                amtC = find("סכום חיוב", "סכום לחיוב", "סכום בש\"ח", "סכום")
                noteC = find("הערות", "פירוט נוסף")
                branchC = find("ענף")
                kindC = find("סוג עסקה", "סוג")
                cardC = find("4 ספרות", "כרטיס")
                totC = find("סכום עסקה", "סכום העסקה", "סכום מקורי").takeIf { it != amtC } ?: -1
                continue
            }
            if (dateC < 0 || amtC < 0) continue
            val ts = parseDate(r.getOrNull(dateC) ?: "") ?: continue
            val amt = parseAmount(r.getOrNull(amtC) ?: "") ?: continue
            if (amt == 0.0) continue
            val note = (if (noteC >= 0) r.getOrNull(noteC) ?: "" else "").trim()
            val inst = reInst.find(note)
            // "עסקה ב-10 תשלומים" without "מתוך" = the first payment of a new installment purchase
            val firstOf = if (inst == null) Regex("ב-?\\s*(\\d+)\\s*תשלומים").find(note)?.groupValues?.get(1)?.toIntOrNull() else null
            val merchant = (if (merchC >= 0) r.getOrNull(merchC) ?: "" else "").trim()
            out += ImportRow(
                ts = ts, amount = abs(amt), type = if (amt < 0) Types.INCOME else Types.EXPENSE,
                merchant = merchant,
                note = if (inst != null) "рассрочка: платёж ${inst.groupValues[1]} из ${inst.groupValues[2]}" else if (firstOf != null) "рассрочка: платёж 1 из $firstOf" else note,
                // the card in the file header is the real card; a per-row number is often the Google Wallet token (8891, 3328…)
                card = card.ifEmpty { (if (cardC >= 0) r.getOrNull(cardC)?.filter(Char::isDigit)?.takeLast(4) else null)?.takeIf { it.length == 4 } ?: "" },
                installments = inst?.groupValues?.get(2)?.toIntOrNull() ?: firstOf ?: 0,
                instN = inst?.groupValues?.get(1)?.toIntOrNull() ?: if (firstOf != null) 1 else 0,
                total = if (totC >= 0) abs(parseAmount(r.getOrNull(totC) ?: "") ?: 0.0) else 0.0,
                branch = if (branchC >= 0) r.getOrNull(branchC) ?: "" else "",
                kind = if (kindC >= 0) r.getOrNull(kindC) ?: "" else ""
            )
        }
        return out
    }

    fun parseAmount(s: String): Double? {
        val t = s.replace("₪", "").replace("ש\"ח", "").replace(" ", "").replace("‏", "").trim()
        if (t.isEmpty()) return null
        val neg = t.startsWith("-") || t.endsWith("-") || (t.startsWith("(") && t.endsWith(")"))
        val n = t.trim('-', '(', ')').replace(",", "").toDoubleOrNull() ?: return null
        return if (neg) -n else n
    }

    fun parseDate(s: String): Long? {
        val t = s.trim()
        t.toDoubleOrNull()?.let { serial ->
            if (serial in 30000.0..80000.0) {
                val c = Calendar.getInstance(); c.set(1899, 11, 30, 12, 0, 0); c.set(Calendar.MILLISECOND, 0)
                c.add(Calendar.DAY_OF_MONTH, serial.toInt()); return c.timeInMillis
            }
            return null
        }
        val m = Regex("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{2,4})").find(t) ?: return null
        var y = m.groupValues[3].toInt(); if (y < 100) y += 2000
        val c = Calendar.getInstance(); c.set(y, m.groupValues[2].toInt() - 1, m.groupValues[1].toInt(), 12, 0, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    // ---------------- Bank PDF (text-based; uses running balance to decide debit/credit) ----------------
    private val reD = Regex("(\\d{1,2}/\\d{1,2}/\\d{2,4})")
    private val reA = Regex("-?\\d{1,3}(?:,\\d{3})*\\.\\d{2}-?")
    private val reversedHints = listOf("תרוכשמ", "יאכ", "העברה".reversed(), "קיש", "בויח", "יוכיז")

    fun pdf(ctx: Context, bytes: ByteArray): List<ImportRow> {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val text = PDDocument.load(bytes).use { d -> PDFTextStripper().apply { sortByPosition = true }.getText(d) }
        return pdfText(text)
    }

    fun pdfText(text: String): List<ImportRow> {
        // one line = date, description, operation amount, running balance (column order differs between bank layouts)
        data class L(val ts: Long, val nums: List<Double>, val marked: Double?, val desc: String, val flag: Int)
        // "₪62,168.92" (₪ before the number) wins; "62,168.92 ₪" only if there is none — otherwise in
        // "200.00 ₪62,168.92" the ₪ would be glued to the amount instead of the balance
        val reBalBefore = Regex("₪\\s?(-?\\d{1,3}(?:,\\d{3})*\\.\\d{2})")
        val reBalAfter = Regex("(-?\\d{1,3}(?:,\\d{3})*\\.\\d{2})\\s?₪")
        val lines = text.lines().mapNotNull { raw ->
            val line = Parsers.clean(raw)
            val d = reD.find(line) ?: return@mapNotNull null
            val balM = reBalBefore.find(line) ?: reBalAfter.findAll(line).lastOrNull()
            val marked = balM?.let { it.groupValues[1].replace(",", "").toDouble() }
            var rest = line
            if (balM != null) rest = rest.replace(balM.value, " ")
            val nums = reA.findAll(rest).map { m ->
                val v = m.value; val neg = v.startsWith("-") || v.endsWith("-")
                v.trim('-').replace(",", "").toDouble() * if (neg) -1 else 1
            }.toList()
            if (nums.isEmpty() && marked == null) return@mapNotNull null
            var desc = rest
            reD.findAll(line).forEach { desc = desc.replace(it.value, " ") }
            reA.findAll(rest).forEach { desc = desc.replace(it.value, " ") }
            desc = desc.replace(Regex("##|₪"), " ").replace(Regex("\\b\\d{3,}\\b"), " ").replace(Regex("\\s+"), " ").trim()
            // Hapoalim marks the column: a lone 1 = credit (זכות), 2 = debit (חובה)
            var flag = 0
            Regex("(?:^|\\s)([12])$").find(desc)?.let { flag = it.groupValues[1].toInt(); desc = desc.substring(0, it.range.first).trim() }
            if (flag == 0) Regex("^([12])\\s").find(desc)?.let { flag = it.groupValues[1].toInt(); desc = desc.substring(it.range.last + 1).trim() }
            if (reversedHints.any { desc.contains(it) }) desc = desc.split(" ").reversed().joinToString(" ") { it.reversed() }
            L(Importers.parseDate(d.value) ?: return@mapNotNull null, nums, marked, desc, flag)
        }
        // which number is the balance? try both orders, keep the one where balances move by the amounts
        fun split(l: L, firstIsBalance: Boolean): Pair<Double, Double?> = when {
            l.marked != null -> abs(l.nums.firstOrNull() ?: 0.0) to l.marked
            l.nums.size >= 2 -> if (firstIsBalance) abs(l.nums.last()) to l.nums.first() else abs(l.nums.first()) to l.nums.last()
            else -> abs(l.nums.first()) to null
        }
        fun typeAt(i: Int, fb: Boolean): String? {
            val (amt, bal) = split(lines[i], fb); bal ?: return null
            val prev = lines.getOrNull(i - 1)?.let { split(it, fb).second }
            val next = lines.getOrNull(i + 1)?.let { split(it, fb).second }
            return when {
                prev != null && abs(bal - prev - amt) < 0.01 -> Types.INCOME
                prev != null && abs(prev - bal - amt) < 0.01 -> Types.EXPENSE
                next != null && abs(bal - next - amt) < 0.01 -> Types.INCOME
                next != null && abs(next - bal - amt) < 0.01 -> Types.EXPENSE
                else -> null
            }
        }
        val scoreLast = lines.indices.count { typeAt(it, false) != null }
        val scoreFirst = lines.indices.count { typeAt(it, true) != null }
        val firstIsBalance = scoreFirst > scoreLast
        val out = mutableListOf<ImportRow>()
        lines.forEachIndexed { i, l ->
            val (amt, _) = split(l, firstIsBalance)
            if (amt <= 0) return@forEachIndexed
            var type = typeAt(i, firstIsBalance)
                ?: when (l.flag) { 1 -> Types.INCOME; 2 -> Types.EXPENSE; else -> null }
                ?: if (listOf("משכורת", "זיכוי", "העברה מ", "הפקדה").any { l.desc.contains(it) }) Types.INCOME else Types.EXPENSE
            if (type == Types.EXPENSE && listOf("כאל", "ויזה", "ישראכרט", "כרטיסי אשראי", "אמריקן").any { l.desc.contains(it) } && !Max.isMax(l.desc)) type = Types.TRANSFER
            val row = ImportRow(l.ts, amt, type, l.desc, "")
            if (type == Types.TRANSFER) row.reason = "погашение карты — не расход"
            out += row
        }
        return out
    }

    /** Untick lines already known, and installment payments whose full purchase is already recorded. */
    private fun markKnown(ctx: Context, rows: List<ImportRow>) {
        val db = Db.get(ctx)
        rows.forEach { r ->
            if (r.installments > 0) { r.reason = "платёж рассрочки ${r.instN} из ${r.installments}"; return@forEach }
            if (r.card.isNotEmpty()) return@forEach  // card statement replaces the previous one of the same card on import
            val near = db.query("ts BETWEEN ? AND ? AND type=?", arrayOf((r.ts - Db.DAY - Db.DAY / 2).toString(), (r.ts + Db.DAY + Db.DAY / 2).toString(), r.type))
                .filter { abs(it.amount - r.amount) < 0.005 && Parsers.sameMerchant(it.merchant, r.merchant) }
            if (near.any { it.src and Src.STATEMENT != 0 }) { r.include = false; r.reason = "уже есть из выписки" }
            else if (near.isNotEmpty()) r.reason = "склеится с уже записанной"
        }
    }

    data class Recon(
        val card: String,
        val rows: Int,
        val statementSum: Double,
        val added: List<Tx>,
        val matched: Int,
        val onlyApp: List<Tx>,
        val chargeDay: Int?
    )

    /** Import + what differs between the statement and what the app already knew. */
    fun commitWithReport(ctx: Context, rows: List<ImportRow>): Recon {
        val newIds = mutableListOf<Long>()
        val db = Db.get(ctx)
        val before = db.query("src=?", arrayOf(Src.STATEMENT.toString())).map { "${dayStart(it.ts)}|${it.amount}|${Parsers.merchantKey(it.merchant)}" }.toSet()
        commit(ctx, rows, newIds)
        val inc = rows.filter { it.include }
        val reg = inc.filter { it.installments == 0 }
        val card = inc.firstOrNull { it.card.isNotEmpty() }?.card ?: ""
        val from = if (reg.isEmpty()) System.currentTimeMillis() else dayStart(reg.minOf { it.ts })
        val added = newIds.mapNotNull { db.byId(it) }.filter { it.src == Src.STATEMENT && "${dayStart(it.ts)}|${it.amount}|${Parsers.merchantKey(it.merchant)}" !in before }
        val onlyApp = db.query("ts>=? AND type=? AND (src & ?)=0 AND (src & ?)=0", arrayOf(from.toString(), Types.EXPENSE, Src.STATEMENT.toString(), Src.PLAN.toString()))
            .filter { t ->
                t.category != "Наличные" && t.category != Transfers.ALIMONY && t.grp.isEmpty() &&
                    (if (card.isNotEmpty()) t.card == card || (t.card.isEmpty() && t.account.isEmpty()) else t.card.isEmpty())
            }.sortedBy { it.ts }
        val sum = inc.filter { it.type == Types.EXPENSE }.sumOf { it.amount } - inc.filter { it.type == Types.INCOME }.sumOf { it.amount }
        return Recon(card, inc.size, Math.round(sum * 100) / 100.0, added, inc.size - added.size, onlyApp.filter { it.currency == "ILS" }, if (card.isNotEmpty()) lastChargeDay else null)
    }

    fun commit(ctx: Context, rows: List<ImportRow>, newIds: MutableList<Long>? = null): Int {
        var n = 0
        val db = Db.get(ctx)
        // Re-importing a card statement: forget what earlier statements of this card said for these dates
        rows.filter { it.card.isNotEmpty() && it.installments == 0 }.groupBy { it.card }.forEach { (card, rs) ->
            val from = dayStart(rs.minOf { it.ts }); val to = dayStart(rs.maxOf { it.ts }) + Db.DAY
            db.query("ts>=? AND ts<? AND (src & ?)!=0 AND (card=? OR card='' OR (grp!='' AND grp NOT LIKE 'plan:%'))", arrayOf(from.toString(), to.toString(), Src.STATEMENT.toString(), card))
                .forEach { t -> if (t.src == Src.STATEMENT) db.delete(t.id) else { t.src = t.src and Src.STATEMENT.inv(); db.update(t) } }
        }
        rows.filter { it.card.isEmpty() && it.include }.takeIf { it.isNotEmpty() }?.let { rs ->
            val from = dayStart(rs.minOf { it.ts }); val to = dayStart(rs.maxOf { it.ts }) + Db.DAY
            db.query("ts>=? AND ts<? AND (src & ?)!=0 AND card=''", arrayOf(from.toString(), to.toString(), Src.STATEMENT.toString()))
                .forEach { t -> if (t.src == Src.STATEMENT) db.delete(t.id) else { t.src = t.src and Src.STATEMENT.inv(); db.update(t) } }
        }
        rows.filter { it.card.isNotEmpty() && it.installments > 0 }.forEach { r ->
            db.query("grp LIKE 'plan:%' AND (src & ?)!=0 AND card=?", arrayOf(Src.STATEMENT.toString(), r.card))
                .forEach { t -> t.src = t.src and Src.STATEMENT.inv(); db.update(t) }
        }
        rows.filter { it.include }.forEach { r ->
            if (r.installments > 0 && r.type == Types.EXPENSE) { if (Plans.applyStatementRow(ctx, r)) n++; return@forEach }
            val t = Tx(ts = r.ts, amount = r.amount, type = r.type, merchant = r.merchant, note = r.note,
                card = r.card, src = Src.STATEMENT, installments = 0)
            Dict.enrich(ctx, t, if (r.type == Types.TRANSFER) Parsers.Kind.CARD_BILL else if (r.type == Types.INCOME) Parsers.Kind.CREDIT else null)
            if (t.category == "Другое" && r.type == Types.EXPENSE) categoryFor(r)?.let { t.category = it }
            Max.apply(t)
            if (r.type == Types.INCOME && r.merchant.contains("משכורת")) t.category = "Зарплата"
            val (saved, isNew) = Db.get(ctx).addOrMerge(t)
            if (isNew) { n++; newIds?.add(saved.id) }
            // the employer's name in the bank statement → «Зарплата» next time
            if (!isNew && saved.category == "Зарплата" && r.merchant.isNotBlank()) db.setRule(Parsers.merchantKey(r.merchant), null, "Зарплата")
        }
        Transfers.link(ctx)
        Backup.schedule(ctx)
        return n
    }
}

/**
 * Money moved between own accounts.
 * The joint account with the ex-wife (chosen in Settings) is special: money that lands there is alimony — an expense —
 * and the matching "העברה" debit from the main account is then just a transfer (counted once).
 */
object Transfers {
    const val ALIMONY = "Алименты"
    const val ALIMONY_RU = "Алименты (на общий счёт)"

    fun joint(ctx: Context) = Prefs.get(ctx).getString("jointAccount", "") ?: ""

    fun isCredit(t: Tx) = t.card.isEmpty() && (t.type == Types.INCOME || t.raw.contains("זוכה") || t.raw.contains("זיכוי") || t.category == ALIMONY)

    fun link(ctx: Context) {
        val db = Db.get(ctx)
        val joint = joint(ctx)
        val since = System.currentTimeMillis() - 400 * Db.DAY
        // 1) credits to the joint account → alimony expense
        if (joint.isNotEmpty()) db.query("account=? AND ts>? AND type IN (?,?,?)", arrayOf(joint, since.toString(), Types.INCOME, Types.TRANSFER, Types.EXPENSE))
            .filter { isCredit(it) && it.category != "Зарплата" }
            .forEach { it.type = Types.EXPENSE; it.category = ALIMONY; if (it.merchantRu.isEmpty() || it.merchantRu == "Перевод между счетами") it.merchantRu = ALIMONY_RU; db.update(it) }
        // 2) the debit side of a move between own accounts
        val outs = db.query("ts>? AND type IN (?,?)", arrayOf(since.toString(), Types.EXPENSE, Types.TRANSFER))
            .filter { it.card.isEmpty() && it.category != ALIMONY && (it.merchant.contains("העברה") || it.merchant.contains("Transfer", true) || it.raw.contains("הועבר מחשבונך")) }
        val credits = db.query("ts>? AND card='' AND account!='' AND (category=? OR (type=? AND category='Поступления') OR category='Перевод между счетами')",
            arrayOf(since.toString(), ALIMONY, Types.INCOME))
        credits.forEach { c ->
            val o = outs.firstOrNull { abs(it.amount - c.amount) < 0.005 && abs(it.ts - c.ts) <= Db.DAY + Db.DAY / 2 && it.id != c.id && (it.account.isEmpty() || it.account != c.account) }
                ?: return@forEach
            o.type = Types.TRANSFER; o.category = "Перевод между счетами"; db.update(o)
            if (c.category != ALIMONY) { c.type = Types.TRANSFER; c.category = "Перевод между счетами"; db.update(c) }
        }
        // 3) mobile transfers out of the main account with no matching credit = alimony (the user's rule), when a joint account is set
        if (joint.isNotEmpty() && Prefs.get(ctx).getBoolean("transfersAreAlimony", false)) {
            val linked = db.query("ts>? AND type=? AND category='Перевод между счетами'", arrayOf(since.toString(), Types.TRANSFER)).map { it.id }.toSet()
            outs.filter { it.type == Types.EXPENSE && it.id !in linked && it.account != joint }.forEach {
                it.category = ALIMONY; it.merchantRu = ALIMONY_RU; db.update(it)
            }
        }
        // 4) real bank charges replace the monthly payments shown on the 1st (rent, alimony…)
        Plans.absorbAll(ctx)
        db.changed()
    }

    /** Accounts seen in balances or operations — for the joint-account picker. */
    fun accounts(ctx: Context): List<String> {
        val db = Db.get(ctx)
        val l = db.balances().map { it.first }.toMutableSet()
        db.readableDatabase.rawQuery("SELECT DISTINCT account FROM tx WHERE account!=''", null).use { c -> while (c.moveToNext()) l += c.getString(0) }
        return l.filter { it != "Счёт" }.sorted()
    }
}
