package app.mohur.core

import kotlin.math.abs

object Money {
    /** "₹1,25,000.50". Whole rupees drop the paise. */
    fun text(paise: Long, currency: String = "INR", paiseAlways: Boolean = false): String {
        val (whole, part) = split(paise)
        val symbol = if (currency == "INR") "₹" else "$currency "
        return (if (paise < 0) "−" else "") + symbol + whole + if (part == "00" && !paiseAlways) "" else ".$part"
    }

    /** Indian grouping done on integers, so no rounding can creep in. */
    fun split(paise: Long): Pair<String, String> {
        val v = abs(paise)
        var digits = (v / 100).toString()
        var out = digits.takeLast(3)
        digits = digits.dropLast(3)
        while (digits.isNotEmpty()) { out = digits.takeLast(2) + "," + out; digits = digits.dropLast(2) }
        return out to (v % 100).toString().padStart(2, '0')
    }

    /** Whole rupees for headings. */
    fun rounded(paise: Long) = text((paise + if (paise < 0) -50 else 50) / 100 * 100)

    fun paise(typed: String) = Parser.paise(typed.trim())
}
