package app.mohur

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony.Sms
import android.graphics.Bitmap
import android.util.Log
import app.mohur.core.Budget
import app.mohur.core.Channel
import app.mohur.core.DAY
import app.mohur.core.DailySpend
import app.mohur.core.Direction
import app.mohur.core.Kind
import app.mohur.core.Money
import app.mohur.core.Origin
import app.mohur.core.ParseResult
import app.mohur.core.Parser
import app.mohur.core.RawAlert
import app.mohur.core.localDate
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

/**
 * Checks on a virtual phone, all with made-up texts:
 *   adb shell appops set app.mohur WRITE_SMS allow
 *   adb shell am broadcast -n app.mohur/.TestDesk --es do fill --ei count 5000
 *   adb shell am broadcast -n app.mohur/.TestDesk --es do check    (the shared texts, read by Android itself)
 *   adb shell am broadcast -n app.mohur/.TestDesk --es do sum
 *   adb shell am broadcast -n app.mohur/.TestDesk --es do draw     (the widget at every size, as pictures in files/)
 *   adb shell am broadcast -n app.mohur/.TestDesk --es do pin      (the widget, with Mohur open)
 * The answers are in logcat under "Mohur".
 */
class TestDesk : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wait = goAsync()
        Thread {
            try {
                Log.i("Mohur", when (intent.getStringExtra("do")) { "fill" -> fill(context, intent.getIntExtra("count", 5000)); "check" -> check(context); "draw" -> draw(context); "pin" -> "asked to place the widget: " + context.getSystemService(AppWidgetManager::class.java).requestPinAppWidget(ComponentName(context, DailyWidget::class.java), null, null); else -> sum() })
            } catch (e: Exception) { Log.e("Mohur", "test desk", e) } finally { wait.finish() }
        }.start()
    }

    private fun shared(context: Context, name: String) = JSONArray(context.assets.open(name).reader().readText()).let { a -> List(a.length()) { a.getJSONObject(it) } }
    private fun JSONObject.text(key: String) = if (has(key)) getString(key) else null

    private fun fill(context: Context, count: Int): String {
        val dice = Random(7); val now = System.currentTimeMillis(); val spam = shared(context, "spam.json")
        val written = DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.ENGLISH); var paid = 0; var total = 0L
        val shops = listOf("SWIGGY", "BLINKIT", "UBER", "AMAZON", "RAJU TEA STALL", "ANJALI STORES", "BMRC METRO", "suresh.patil@ybl")
        val rows = List(count) { i ->
            // Newest first, about seven a day.
            val at = now - (i * (DAY / 7.0)).toLong() - dice.nextLong(DAY / 8)
            val roll = dice.nextInt(100); val sender: String; val body: String
            if (roll < 45) {
                val rs = 1000L + dice.nextLong(90_000); val sum = Money.text(rs, paiseAlways = true).drop(1); val on = at.localDate().format(written); val who = shops[dice.nextInt(shops.size)]; val ref = 640_000_000_000 + i
                paid++; total += rs
                when (dice.nextInt(5)) {
                    0 -> { sender = "AD-HDFCBK-S"; body = "Sent Rs.$sum\nFrom HDFC Bank A/C *4819\nTo $who\nOn $on\nRef $ref" }
                    1 -> { sender = "VK-SBIUPI-S"; body = "Dear UPI user A/C X1234 debited by $sum on date $on trf to $who Refno $ref. If not u? call 1800000000. -SBI" }
                    2 -> { sender = "JD-ICICIT-S"; body = "ICICI Bank Acct XX107 debited for Rs $sum on $on; $who credited. UPI:$ref. Call 18000000 for dispute." }
                    3 -> { sender = "JX-UNIONB-S"; body = "Union Bank of India A/c*7731 Dr Rs$sum on $on by MB $ref $who, Bal Rs91240.00 Not U?Call 1800000000" }
                    else -> { sender = "AX-AXISBK-S"; body = "INR $sum debited\nA/c no. XX5512\n$on\nUPI/P2M/$ref/$who\nNot you? SMS BLOCKUPI Cust ID to 919000000000\nAxis Bank" }
                }
            } else if (roll < 60) { val s = spam[dice.nextInt(spam.size)]; sender = s.getString("sender"); body = s.getString("text") }
            else if (roll < 80) { sender = "+9198000${10000 + dice.nextInt(400)}"; body = "Rs $i debited from your account, just kidding. See you at $i." }
            else { sender = listOf("AD-DELHVY-S", "VM-JIOINF-S", "AD-HDFCBK-P", "BZ-MYNTRA-S", "AD-XYZBNK-S")[dice.nextInt(5)]; body = "Rs $i.00 debited from A/c XX9999 to TEST SHOP. Ref ${700_000_000_000 + i}" }
            ContentValues().apply { put(Sms.ADDRESS, sender); put(Sms.BODY, body); put(Sms.DATE, at); put(Sms.READ, 1) }
        }
        val put = rows.chunked(500).sumOf { context.contentResolver.bulkInsert(Sms.Inbox.CONTENT_URI, it.toTypedArray()) }
        return "filled $put texts; $paid are payments worth ${Money.text(total)}"
    }

    /** Android has its own regex engine, so the rules are tried here as well as on the computer. */
    private fun check(context: Context): String {
        fun read(j: JSONObject) = Parser.parse(RawAlert(j.getString("text"), j.text("sender"), System.currentTimeMillis(), channel = Channel.Sms, origin = Origin.Live))
        val wrong = mutableListOf<String>(); var all = 0
        for (j in shared(context, "texts.json") + shared(context, "banks.json")) {
            all++; val r = read(j); val name = j.text("name") ?: j.getString("text").take(40)
            if (j.has("ignored")) { if (r !is ParseResult.Ignored) wrong += name; continue }
            val p = (r as? ParseResult.Money)?.parsed
            if (p == null || p.amount != j.optLong("amount", p.amount) || j.has("direction") && (p.direction == Direction.Debit) != (j.getString("direction") == "debit") || j.has("bank") && p.bank != j.getString("bank") ||
                j.has("reference") && p.reference != j.getString("reference") || j.has("balance") && p.balance != j.getLong("balance") || j.has("tail") && p.hint?.tail != j.getString("tail")) wrong += "$name: $p"
        }
        for (j in shared(context, "spam.json")) { all++; if (read(j) !is ParseResult.Ignored) wrong += "spam: " + j.getString("text").take(60) }
        return "checked $all shared texts on Android ${android.os.Build.VERSION.RELEASE}: ${wrong.size} wrong ${wrong.take(5)}"
    }

    /** Made-up numbers. "small" is also the preview Android shows before the widget is placed. */
    private fun draw(context: Context): String {
        val today = LocalDate.of(2026, 12, 25)
        val days = listOf(24L to 18_400_00L, 8L to 1_240_00L, 6L to 420_00L, 5L to 865_00L, 4L to 310_00L, 3L to 540_00L, 2L to 1_120_00L, 1L to 760_00L, 0L to 640_00L).map { (back, paise) -> DailySpend.Day(today.minusDays(back).toEpochDay(), paise) }
        val plain = DailySpend(days); val limit = DailySpend(days, Budget(20_000_00L, 5_000_00L), days.drop(1))
        val all = mapOf("small" to Triple(170, 170, plain), "tall" to Triple(150, 200, limit), "wide" to Triple(350, 170, plain), "widelimit" to Triple(350, 170, limit), "wideover" to Triple(350, 110, limit.copy(budget = Budget(6_000_00L, 5_000_00L))), "empty" to Triple(170, 170, null), "tiny" to Triple(110, 90, limit))
        for ((name, it) in all) context.openFileOutput("$name.png", Context.MODE_PRIVATE).use { f -> DailyWidget.picture(context, it.first, it.second, it.third, today).compress(Bitmap.CompressFormat.PNG, 100, f) }
        return "drew ${all.keys}"
    }

    private fun sum() = Store.book.value.let { b -> "saved ${b.ledger.txns.size} payments, ${b.ledger.accounts.size} accounts, spending ${Money.text(b.ledger.txns.filter { it.kind == Kind.Spending }.sumOf { it.amount })}, ${b.months.size} months, still reading ${Store.older.value}" }
}
