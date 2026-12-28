package app.mohur.core

import java.time.format.DateTimeFormatter
import java.util.Locale

/** Invented bank messages, sent through the real parser so the sample shows what an import looks like. */
object SampleData {
    private class Line(val at: Long, val sender: String, val move: Long, val text: (String) -> String)

    fun alerts(end: Long): List<RawAlert> {
        var seed = 42uL
        fun roll(n: Int): Int { seed = seed * 6_364_136_223_846_793_005uL + 1uL; return ((seed shr 33) % n.toULong()).toInt() }
        val out = mutableListOf<RawAlert>()
        var ref = 640_000_000_000
        var balance = 84_210_50L
        val today = end.localDate(Parser.india)
        val written = DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.ENGLISH)

        // `move` is what the HDFC balance changes by; the text is written once the day is in order.
        val lines = mutableListOf<Line>()
        fun rs(paise: Long) = Money.text(paise, paiseAlways = true).drop(1)

        val daily = listOf(
            Triple("SWIGGY", 18000, 52000), Triple("RAJU TEA STALL", 2000, 4000), Triple("UBER", 9000, 38000), Triple("BLINKIT", 14000, 90000), Triple("NAMMA YATRI", 6000, 21000),
            Triple("ZOMATO", 21000, 64000), Triple("BMRC METRO", 3000, 6000), Triple("SHREE GANESH STORES", 4000, 32000), Triple("THIRD WAVE COFFEE", 22000, 41000), Triple("suresh.patil@ybl", 10000, 30000),
        )
        val cards = listOf(
            Triple("AMAZON", 49900, 320000), Triple("MYNTRA", 89900, 260000), Triple("BLUE TOKAI", 26000, 58000), Triple("DECATHLON", 69900, 240000), Triple("BOOKMYSHOW", 38000, 96000), Triple("APOLLO PHARMACY", 18000, 142000),
        )

        for (back in 85 downTo 0) {
            val d = today.minusDays(back.toLong())
            fun at(h: Int, m: Int) = d.startMillis(Parser.india) + (h * 3600L + m * 60L) * 1000
            val on = d.format(written)
            fun add(sender: String, at: Long, text: String) { lines += Line(at, sender, 0) { text } }
            fun hdfc(move: Long, at: Long, text: (String) -> String) { lines += Line(at, "AD-HDFCBK-S", move, text) }

            if (d.dayOfMonth == 1) hdfc(142_500_00, at(9, 4)) { "Update! INR 1,42,500.00 deposited in HDFC Bank A/c XX4819 on $on for NEFT Cr-CITI0000004-ACME TECHNOLOGIES PVT LTD-SALARY.Avl bal INR $it" }
            if (d.dayOfMonth == 3) {
                val r = ++ref
                hdfc(-32_000_00, at(10, 12)) { "Rs.32000.00 debited from HDFC Bank A/C *4819 on $on towards HOUSE RENT. UPI Ref $r. Avl bal Rs.$it" }
            }
            if (d.dayOfMonth == 5) {
                val r = ++ref
                hdfc(-15_000_00, at(20, 1)) { "Sent Rs.15000.00\nFrom HDFC Bank A/C *4819\nTo SELF\nOn $on\nRef $r" }
                add("VK-SBIUPI-S", at(20, 1) + 12_000, "Dear SBI User, your A/c X1234-credited by Rs.15000 on $on transfer from SELF Ref No $r -SBI")
            }
            if (d.dayOfMonth == 7) add("VK-SBIUPI-S", at(7, 30), "Dear UPI user A/C X1234 debited by 5000.0 on date $on trf to GROWW MUTUAL FUND Refno ${++ref}. -SBI")
            if (d.dayOfMonth == 12) {
                add("JD-ICICIT-S", at(11, 40), "ICICI Bank Acct XX107 debited for Rs 1,199.00 on $on; AIRTEL credited. UPI:${++ref}.")
                add("JD-ICICIT-S", at(6, 2), "INR 649.00 spent using ICICI Bank Card XX9005 on $on on NETFLIX. Avl Limit: INR 2,14,000.00")
            }
            repeat(1 + roll(3)) {
                val (who, low, high) = daily[roll(daily.size)]
                val amount = ((low + roll(high - low)) / 100 * 100).toLong()
                val t = at(8 + roll(14), roll(60)); val r = ++ref
                hdfc(-amount, t) { "Sent Rs.${rs(amount)}\nFrom HDFC Bank A/C *4819\nTo $who\nOn $on\nRef $r\nBal Rs.$it" }
            }
            if (roll(4) == 0) {
                val (who, low, high) = cards[roll(cards.size)]
                val price = rs(((low + roll(high - low)) / 100 * 100).toLong())
                add("JD-ICICIT-S", at(12 + roll(9), roll(60)), "INR $price spent using ICICI Bank Credit Card XX9005 on $on on $who. Avl Limit: INR 2,14,000.00")
            }
            if (back == 2) for (m in listOf(10, 13)) hdfc(-4000, at(16, m)) { "Rs.40.00 debited from HDFC Bank A/C *4819 to RAJU TEA STALL" }
            if (back == 4) add("JD-ICICIT-S", at(22, 5), "USD 20.00 spent using ICICI Bank Credit Card XX9005 on $on at GITHUB. Avl Limit: INR 2,14,000.00")
            if (back == 6) add("JD-ICICIT-S", at(13, 0), "Refund of Rs.899.00 from MYNTRA credited to ICICI Bank Credit Card XX9005 on $on")

            for (l in lines.sortedBy { it.at }) if (l.at <= end) {
                balance += l.move
                out += RawAlert(l.text(rs(balance)), l.sender, l.at, "sample-${out.size}", origin = Origin.Imported)
            }
            lines.clear()
            // One payment whose message "went missing", to show how Mohur notices.
            if (back == 15) balance -= 450_00
        }
        return out
    }
}
