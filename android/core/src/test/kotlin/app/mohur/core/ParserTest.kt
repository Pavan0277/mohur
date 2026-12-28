package app.mohur.core

import java.io.File
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 26 Dec 2026, 18:00 IST. Every message here is invented; only the wording follows real bank templates. */
val now = LocalDateTime.of(2026, 12, 26, 18, 0).atZone(Parser.india).toInstant().toEpochMilli()
const val SECOND = 1000L
const val HOUR = 3_600_000L

fun sms(text: String, sender: String? = null, at: Long = now, id: String? = null, channel: Channel = Channel.Sms, origin: Origin = Origin.Live) = RawAlert(text, sender, at, id, channel, origin)
fun parsed(text: String, sender: String? = null, channel: Channel = Channel.Sms): Parsed {
    val got = Parser.parse(sms(text, sender, channel = channel))
    return (got as? ParseResult.Money)?.parsed ?: fail("Not read as money: $text -> $got")
}

@Serializable
class Text(
    val name: String? = null, val sender: String, val text: String, val amount: Long? = null, val direction: String? = null, val bank: String? = null, val tail: String? = null,
    val merchant: String? = null, val reference: String? = null, val balance: Long? = null, val ignored: String? = null,
)
fun texts(file: File) = Json.decodeFromString<List<Text>>(file.readText())

class ParserTest {
    private fun shared(name: String) = texts(File(System.getProperty("shared"), name))

    /** The file both apps are tested with, so they can't drift apart. */
    @Test fun readsTheTextsBothAppsShare() {
        val all = shared("texts.json")
        assertTrue(all.size >= 31)
        for (t in all) check(t)
    }

    /** Invented texts in the wording of banks all over India. */
    @Test fun readsManyBanks() {
        val all = shared("banks.json")
        assertTrue(all.size >= 34)
        for (t in all) check(t)
    }

    /** Every one of these comes from a genuine bank sender, so only the words can give it away. */
    @Test fun spamAndScamsNeverCount() {
        val all = shared("spam.json")
        assertTrue(all.size >= 75)
        val through = all.filter { Parser.parse(sms(it.text, it.sender)) !is ParseResult.Ignored }.map { it.text }
        assertTrue(through.isEmpty(), through.joinToString("\n"))
    }

    @Test fun onlyRegisteredSendersAreKnown() {
        assertTrue(Senders.banks.size > 1300)
        for (s in listOf("AD-HDFCBK-S", "VK-SBIUPI-S", "SBIINB", "JD-ICICIT-S", "AX-AXISBK-T", "KOTAKB", "AD-BCCBNK-S", "BCCBnK-S", "JX-UNIONB-S", "CP-CANBNK", "AD-PNBSMS-S", "VM-MOBIKW-S")) assertTrue(Senders.knows(s), s)
        // Offers senders, phone numbers, look-alikes, and codes that only contain a bank's name.
        for (s in listOf("AD-HDFCBK-P", "+919800000000", "9800000000", "567676", "HDFCBKX", "XHDFCBK", "AD-HDFCBKS-S", "AD-SB1INB-S", "AD-ICIClT-S", "HDFC-BANK", "VM-HDFCLN-S", "bank@example.com", "HDFC Bank", "", null)) assertTrue(!Senders.knows(s), "$s")
        // A bank that isn't on the list yet, picked by the user. Its offers still stay out.
        assertTrue(Senders.knows("AD-XYZBNK-S", setOf("XYZBNK"))); assertTrue(!Senders.knows("AD-XYZBNK-P", setOf("XYZBNK")))
    }

    private fun check(t: Text) {
        val label = t.name ?: t.text
        if (t.ignored != null) {
            // A due notice counts as either "bill" or "not yet"; both keep it out of the totals.
            val why = assertIs<ParseResult.Ignored>(Parser.parse(sms(t.text, t.sender)), label).why
            val fine = if (t.ignored == "bill" || t.ignored == "request") setOf(t.ignored, "notYet") else setOf(t.ignored)
            return assertTrue(why.name.replaceFirstChar { it.lowercase() } in fine, "$label -> $why")
        }
        val p = parsed(t.text, t.sender)
        assertEquals(t.amount, p.amount, label); assertEquals("INR", p.currency, label); assertEquals(t.direction, p.direction.name.lowercase(), label)
        t.bank?.let { assertEquals(it, p.bank, label) }; t.tail?.let { assertEquals(it, p.hint?.tail, label) }; t.merchant?.let { assertEquals(it, p.merchant, label) }
        t.reference?.let { assertEquals(it, p.reference, label) }; t.balance?.let { assertEquals(it, p.balance, label) }
    }

    private fun ignored(why: IgnoreReason, text: String, sender: String?) = assertEquals(ParseResult.Ignored(why), Parser.parse(sms(text, sender)), text)

    @Test fun rejectsPersonalNumbersAndPromoHeaders() {
        val text = "Rs 9,000 credited to your A/c XX4819. HDFC Bank"
        ignored(IgnoreReason.Untrusted, text, "+919876543210")
        ignored(IgnoreReason.Promo, text, "AD-HDFCBK-P")
        ignored(IgnoreReason.Promo, text, "HDFCBK-P")
    }

    @Test fun foreignSpendKeepsItsCurrency() {
        val p = parsed("USD 12.00 spent on ICICI Bank Card XX9005 on 26-Dec-26 at OPENAI. Avl Limit: INR 2,14,000.00", "JD-ICICIT-S")
        assertEquals("USD", p.currency); assertEquals(1200, p.amount)
    }

    @Test fun lateMessageKeepsItsRealDay() {
        val l = Ledger()
        l.ingest(sms("Rs.90.00 debited from A/c XX4819 on 24-12-26 to UBER. HDFC Bank", "AD-HDFCBK-S"))
        assertEquals(24, l.txns[0].date.localDate(Parser.india).dayOfMonth)
    }

    @Test fun otherChannels() {
        val push = parsed("You paid ₹385 to Swiggy", "com.google.paisa", Channel.Notification)
        assertEquals(38500, push.amount); assertEquals("Swiggy", push.merchant); assertNull(push.bank)
        val mail = parsed("Dear Customer, Rs.20.00 has been debited from account 4819 to VPA rajutea@ybl RAJU TEA on 26-12-26. Your UPI transaction reference number is 634512345688.", "alerts@hdfcbank.net", Channel.Email)
        assertEquals("HDFC Bank", mail.bank); assertEquals("4819", mail.hint?.tail); assertEquals("634512345688", mail.reference); assertEquals("rajutea@ybl", mail.vpa)
    }

    @Test fun moneyIsExact() {
        assertEquals("₹1,25,000.50", Money.text(12500050))
        assertEquals("₹1", Money.text(100)); assertEquals("−₹340.50", Money.text(-34050))
        assertEquals("₹1,23,45,678.90", Money.text(1234567890))
        assertEquals(125050, Money.paise("1,250.5")); assertNull(Money.paise("abc")); assertNull(Money.paise(""))
    }

    /** A bank missing from the table, with the payee inside the UPI entry. */
    @Test fun readsPayeeFromAnUnlistedBank() {
        for ((text, dir, payee) in listOf(
            Triple("Your SB A/c X4321 is debited INR 250.00 On 26-DEC-2026 by UPI/DR/634512345678/RAJU TEA STALL Clear bal INR 9,750.00.", Direction.Debit, "Raju Tea Stall"),
            Triple("Your SB A/c X4321 is debited INR 250.00 On 26-DEC-2026 by UPI/DR/634512345678/R K. SHARMA/. Clear bal INR 9,750.00.", Direction.Debit, "R K. Sharma"),
            Triple("SB A/c X4321 debited INR 250.00 on 26-DEC-2026 by UPI/DR/634512345678/ZEPTO . Bal INR 9,750.00. If not you, call 18001234567", Direction.Debit, "Zepto"),
            Triple("Your SB A/c X4321 is credited INR 250.00 On 26-DEC-2026 by UPI/CR/634512345678/AXIS BANK LTD Clear bal INR 9,750.00.", Direction.Credit, "Axis Bank Ltd"),
            Triple("Your SB A/c X4321 is credited INR 250.00 On 26-DEC-2026 by NEFT ABCDN1234567-MEERA TRADERS Clear bal INR 9,750.00.", Direction.Credit, "Meera Traders"),
            Triple("Your SB A/c X4321 is debited INR 250.00 On 26-DEC-2026 by CASH DEP CHARGES-DEC Clear bal INR 9,750.00.", Direction.Debit, "Cash Dep Charges"),
        )) {
            assertEquals("XYZBNK", parsed(text, "XYZBnK-S").bank)
            val p = parsed(text, "AD-XYZBNK-S")
            assertEquals(payee, p.merchant); assertEquals(dir, p.direction); assertEquals(25000, p.amount); assertEquals(975000, p.balance)
            assertEquals("XYZBNK", p.bank); assertEquals("4321", p.hint?.tail)
        }
    }

    @Test fun starredCreditIsBait() = ignored(IgnoreReason.Promo, "Dear Customer, Rs. 5000* Bonus Cash is credited to your Ac. X123 Claim: http://x1.example/a1", "AD-GAMEZZ-S")

    @Test fun walletSpendIsNotItsBalance() {
        val p = parsed("Your Foodie Wallet balance is debited for INR 20.00. UTR Number is 634512345678. If not you? call 911234567890 - SMS via FOODIE", "AD-FOODIE-S")
        assertNull(p.balance); assertEquals(2000, p.amount); assertEquals(AccountHint.wallet, p.hint); assertEquals("Foodie", p.bank)
    }

    @Test fun debitCardTextWithoutRs() {
        val p = parsed("Amount of 499.50 is Debited to your A/c 4321 towards Debit Card transaction done at METRO MART", "BCCBNK-S")
        assertEquals(49950, p.amount); assertEquals(Direction.Debit, p.direction); assertEquals("4321", p.hint?.tail); assertEquals("Metro Mart", p.merchant); assertEquals("BCCB", p.bank)
    }

    @Test fun chequeDepositWithAmountBeforeInr() {
        for (entry in listOf("CHQ No:123456-MEERA TRADERS.", "CLG/INWARD CHQ No:123456 M..")) {
            val p = parsed("Your SB A/c X4321 is credited 15000 INR On 26/12/2026 by $entry Clear bal 24750.50 INR.", "AD-BCCBNK-S")
            assertEquals(1500000, p.amount); assertEquals(Direction.Credit, p.direction); assertEquals(2475050, p.balance); assertEquals("Cheque", p.merchant); assertEquals("4321", p.hint?.tail)
        }
    }
}
