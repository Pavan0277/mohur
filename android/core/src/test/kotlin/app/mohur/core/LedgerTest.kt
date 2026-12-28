package app.mohur.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val H = "AD-HDFCBK-S"
private const val S = "VK-SBIUPI-S"
private val zone = Parser.india
private val today: LocalDate = now.localDate(zone)

private fun mine() = Ledger().also { it.onlyBanks = true }
private fun spent(l: Ledger) = l.txns.sumOf { it.spent }
private fun chai(day: Int = 0, sec: Long = 0) = sms("Rs.20.00 debited from HDFC Bank A/C *4819 to RAJU TEA", H, now - day * DAY + sec * SECOND)
private fun bccb(name: String, n: Int, rupees: String = "20.00", at: Long = now) =
    sms("Your SB A/c X4321 is debited INR $rupees On 26-DEC-2026 by UPI/DR/6345${10_000_000 + n}/$name. Clear bal INR 900.00.", "BCCBNK-S", at)
private fun received(name: String, n: Int, rupees: String, at: Long = now) =
    sms("Your SB A/c X4321 is credited $rupees INR On 26/12/2026 by UPI/CR/6346${10_000_000 + n}/$name Clear bal 24750.50 INR.", "BCCBNK-S", at)
private fun saved(l: Ledger) = Ledger(Ledger.json.decodeFromString<LedgerFile>(Ledger.json.encodeToString(l.file()))).also { it.onlyBanks = l.onlyBanks }
private fun Ledger.of(id: String) = assertNotNull(txn(id))

class LedgerTest {
    @Test fun dailyChaiIsThirtyPayments() {
        val l = Ledger()
        assertEquals(30, l.ingest((0 until 30).map { chai(it) }).added); assertEquals(30 * 2000, spent(l))
    }

    @Test fun twoTeasNinetySecondsApartBothCountAndAskOnce() {
        val l = Ledger()
        l.ingest(chai()); l.ingest(chai(0, 90))
        assertEquals(2, l.txns.size); assertEquals(1, l.txns.count { it.review == Review.PossibleDuplicate })
    }

    @Test fun oneMessageHandedOverTwice() {
        val l = Ledger()
        l.ingest(chai()); assertEquals(Outcome.AlreadySeen, l.ingest(chai(0, 3))); assertEquals(1, l.txns.size)
    }

    @Test fun ownTransferIsNotSpendingOrIncome() {
        val l = Ledger()
        l.ingest(sms("Sent Rs.10000.00\nFrom HDFC Bank A/C *4819\nTo PAVAN R\nOn 26/12/26\nRef 612345678901", H))
        l.ingest(sms("Dear SBI User, your A/c X1234-credited by Rs.10000 on 26Dec26 transfer from PAVAN R Ref No 612345678901 -SBI", S, now + 20 * SECOND))
        assertEquals(2, l.txns.size); assertEquals(2, l.accounts.size)
        assertTrue(l.txns.all { it.kind == Kind.Transfer && it.review == null && it.linkedId != null }); assertEquals(0, spent(l))
    }

    @Test fun ownTransferWithoutReferenceAsksAndCanBeRejected() {
        val l = Ledger()
        l.ingest(sms("Rs.3000.00 debited from HDFC Bank A/C *4819 to PAVAN R", H))
        l.ingest(sms("Your A/c X1234 credited by Rs.3000 on 26Dec26 -SBI", S, now + 60 * SECOND))
        val flagged = l.txns.filter { it.review == Review.PossibleTransfer }
        assertEquals(1, flagged.size); assertEquals(0, spent(l))
        l.rejectTransfer(flagged[0].id)
        assertEquals(300000, spent(l)); assertTrue(l.txns.all { it.linkedId == null })
    }

    @Test fun reversalOnTheSameReferenceNetsToZero() {
        val l = Ledger()
        l.ingest(sms("Rs.799.00 debited from HDFC Bank A/C *4819 to AMAZON. UPI Ref 612345678902", H))
        l.ingest(sms("Rs.799.00 reversed and credited to HDFC Bank A/C *4819. UPI Ref 612345678902", H, now + 5 * HOUR))
        assertEquals(2, l.txns.size); assertEquals(0, spent(l)); assertTrue(l.txns.any { it.kind == Kind.Refund && it.linkedId != null })
    }

    @Test fun partialRefundReducesThePurchase() {
        val l = Ledger()
        l.ingest(sms("Rs.2000.00 debited from HDFC Bank A/C *4819 to MYNTRA. UPI Ref 612345678903", H, now - 5 * DAY))
        l.ingest(sms("Refund of Rs.450.00 from MYNTRA credited to HDFC Bank A/C *4819", H))
        assertEquals(155000, spent(l))
        l.delete(l.txns.first { it.kind == Kind.Refund }.id); assertEquals(200000, spent(l))
    }

    @Test fun pushThenLateEmailIsOnePayment() {
        val l = Ledger()
        l.ingest(sms("You paid ₹385 to Swiggy", "com.google.paisa", channel = Channel.Notification))
        l.ingest(sms("Rs.385.00 has been debited from account 4819 to VPA swiggy@axb on 26-12-26. UPI reference number is 612345678904.", "alerts@hdfcbank.net", now + 22 * 60 * SECOND, channel = Channel.Email))
        assertEquals(1, l.txns.size); assertEquals("612345678904", l.txns[0].reference); assertNotNull(l.txns[0].accountId); assertEquals(Category.Food, l.txns[0].category)
    }

    @Test fun threeChannelsOnePaymentTwoPaymentsStayTwo() {
        val l = Ledger()
        for (k in 0..1) {
            val t = now + k * 240 * SECOND
            l.ingest(sms("You paid ₹600 to Zomato", "com.google.paisa", t, channel = Channel.Notification))
            l.ingest(sms("Rs.600.00 debited from HDFC Bank A/C *4819 to ZOMATO. UPI Ref 61234567891$k", H, t + 5 * SECOND))
            l.ingest(sms("Rs.600.00 has been debited from account 4819 to VPA zomato@hdfcbank. UPI reference number is 61234567891$k.", "alerts@hdfcbank.net", t + 30 * SECOND, channel = Channel.Email))
        }
        assertEquals(listOf(3, 3), l.txns.map { it.sources.size })
    }

    @Test fun readingTheInboxAfterALiveTextAddsNothing() {
        val l = Ledger()
        val text = "Rs.310.00 debited from HDFC Bank A/C *4819 to RAPIDO"
        l.ingest(sms(text, H))
        val batch = listOf(sms(text, H, now - 4 * SECOND, "guid-1", origin = Origin.Imported))
        assertEquals(1, l.ingest(batch).alreadySeen); assertEquals(1, l.ingest(batch).alreadySeen)
        // A second real ride with identical words, missed live, must still come in.
        assertEquals(1, l.ingest(listOf(sms(text, H, now + 300 * SECOND, "guid-2", origin = Origin.Imported))).added)
    }

    @Test fun threeAndFourDigitTailsAreOneAccountCardJoinsWhenMerged() {
        val l = Ledger()
        l.ingest(sms("ICICI Bank Acct XX107 debited for Rs 50.00 on 26-Dec-26; AIRTEL credited. UPI:634512345001.", "JD-ICICIT-S"))
        l.ingest(sms("Rs 60.00 debited from ICICI Bank A/c XX8107 to UBER. UPI:634512345002.", "JD-ICICIT-S"))
        assertEquals(1, l.accounts.size); assertEquals(listOf(AccountHint("8107", false)), l.accounts[0].hints)
        l.ingest(sms("Rs 70.00 spent using ICICI Bank Debit Card XX4444 at DMART on 26-Dec-26", "JD-ICICIT-S"))
        assertEquals(2, l.accounts.size)
        val card = l.accounts[1].id; val main = l.accounts[0].id
        l.mergeAccount(card, main)
        assertEquals(1, l.accounts.size); assertTrue(l.txns.all { it.accountId == main })
        l.ingest(sms("Rs 80.00 spent using ICICI Bank Debit Card XX4444 at DMART on 26-Dec-26", "JD-ICICIT-S", now + 9000 * SECOND))
        assertEquals(1, l.accounts.size)
    }

    @Test fun sameDigitsAtTwoBanksAreTwoAccounts() {
        val l = Ledger()
        l.ingest(sms("Rs 50.00 debited from HDFC Bank A/c XX1234 to UBER", H)); l.ingest(sms("Rs 60.00 debited from SBI A/c XX1234 to UBER", S))
        assertEquals(2, l.accounts.size)
    }

    @Test fun aLimitMeansCreditCard() {
        val l = Ledger()
        l.ingest(sms("INR 649.00 spent using ICICI Bank Card XX9005 on 26-Dec-26 on NETFLIX", "JD-ICICIT-S"))
        assertEquals(false, l.accounts[0].isCreditCard)
        l.ingest(sms("INR 99.00 spent using ICICI Bank Card XX9005 on 26-Dec-26 on SPOTIFY. Avl Limit: INR 2,14,000.00", "JD-ICICIT-S"))
        assertEquals(1, l.accounts.size); assertTrue(l.accounts[0].isCreditCard)
    }

    @Test fun cardBillIsNotSpendingTwice() {
        val l = Ledger()
        l.ingest(sms("Spent Rs.5000 On HDFC Bank Credit Card 8214 At CROMA On 2026-12-20:14:32:10", H, now - 6 * DAY))
        l.ingest(sms("Rs.5000.00 debited from ICICI Bank A/c XX8107 to cred.club@axisb. UPI:634512345010", "JD-ICICIT-S"))
        l.ingest(sms("Payment of Rs.5000.00 received towards your HDFC Bank Credit Card ending 8214 on 26-12-26", H, now + 100 * SECOND))
        assertEquals(500000, spent(l))
    }

    @Test fun cashAndInvestmentsAreNotSpending() {
        val l = Ledger()
        l.ingest(sms("Withdrawn Rs.2000 From HDFC Bank Card x8214 At KORAMANGALA ATM On 2026-12-26:11:02:33", H))
        l.ingest(sms("Rs.5000.00 debited from HDFC Bank A/C *4819 to ZERODHA BROKING. UPI Ref 612345678990", H))
        assertEquals(listOf(Kind.Transfer, Kind.Investment), l.txns.map { it.kind }); assertEquals(0, spent(l))
    }

    @Test fun foreignSpendWaitsForRupees() {
        val l = Ledger()
        l.ingest(sms("USD 12.00 spent on ICICI Bank Card XX9005 on 26-Dec-26 at OPENAI", "JD-ICICIT-S"))
        assertEquals(0, spent(l)); assertEquals(Review.Currency, l.txns[0].review)
        l.setRupees(111500, l.txns[0].id); assertEquals(111500, spent(l))
    }

    @Test fun oneAnswerTeachesEveryPaymentToThatPayee() {
        val l = Ledger()
        l.ingest((0 until 5).map { chai(it) }); assertTrue(l.txns.all { it.review == Review.Category })
        l.setCategory(Category.Food, l.txns[2].id); assertTrue(l.txns.all { it.category == Category.Food && it.review == null })
        l.ingest(chai(-1)); assertTrue(l.txns.last().category == Category.Food && l.txns.last().review == null)
    }

    private fun uber(a: String, bal: String, minutes: Long) = sms("Rs.$a debited from HDFC Bank A/C *4819 to UBER. Avl bal Rs.$bal", H, now + minutes * 60 * SECOND)

    @Test fun balancesRevealDeletedMessages() {
        val l = Ledger()
        l.ingest(listOf(uber("100.00", "5000.00", 0), uber("200.00", "4800.00", 60), uber("50.00", "4170.00", 120)))
        assertEquals(listOf(-58000L), l.gaps(l.accounts[0].id).map { it.amount }); assertEquals(417000, l.balance(l.accounts[0].id)?.first)
    }

    @Test fun alertsInTheWrongOrderAreNotMissingMoney() {
        val l = Ledger()
        // Really happened as 100, 200, 50, 70; the middle two arrived swapped.
        l.ingest(listOf(uber("100.00", "5000.00", 0), uber("50.00", "4750.00", 1), uber("200.00", "4800.00", 2), uber("70.00", "4680.00", 3)))
        assertTrue(l.gaps(l.accounts[0].id).isEmpty())
    }

    @Test fun sampleShowsExactlyOneGap() {
        val l = Ledger()
        val sum = l.ingest(SampleData.alerts(now))
        assertTrue(sum.unreadable == 0 && sum.ignored == 0, "$sum")
        assertEquals(listOf(-45000L), l.gaps(l.accounts.first { it.bank == "HDFC Bank" }.id).map { it.amount })
        assertTrue(l.txns.mapNotNull { it.review }.toSet().containsAll(setOf(Review.Category, Review.PossibleDuplicate, Review.Currency)))
    }

    @Test fun otpTextIsNeverStored() {
        val l = Ledger()
        l.ingest(sms("481920 is the OTP for your transaction of Rs 500.00 at AMAZON", H))
        assertEquals(1, l.log.size); assertTrue("481920" !in Ledger.json.encodeToString(l.file()))
    }

    @Test fun survivesSavingAndLoading() {
        val l = Ledger(); val text = "Rs.799.00 debited from HDFC Bank A/C *4819 to AMAZON. UPI Ref 612345678902"
        l.ingest(sms(text, H, id = "g1"))
        val back = saved(l)
        assertEquals(l.txns, back.txns); assertEquals(Outcome.AlreadySeen, back.ingest(sms(text, H, id = "g1")))
    }

    @Test fun fourThousandMessagesQuickly() {
        val batch = (0 until 4200).map { i ->
            val ref = 600_000_000_000 + i; val place = "SHOP NUMBER ${i % 300} STORES"
            val text = when (i % 5) {
                0 -> "Rs.${i % 900 + 10}.00 debited from A/c XX4819 to $place. UPI Ref $ref. Avl bal Rs.10,000.00 -HDFC Bank"
                1 -> "ICICI Bank Acct XX107 debited for Rs ${i % 700 + 5}.50; $place credited. UPI:$ref."
                2 -> "${100000 + i} is the OTP for your transaction of Rs 500.00"
                3 -> "Dear SBI User, your A/c X1234-credited by Rs.${i % 800 + 1} transfer from PRIYA Ref No $ref -SBI"
                else -> "Pre-approved loan of Rs 5,00,000 waiting for you! Apply now"
            }
            sms(text, when (i % 5) { 1 -> "JD-ICICIT-S"; 3 -> S; else -> H }, now - i * 2 * HOUR, "m$i", origin = Origin.Imported)
        }
        val l = Ledger(); val start = System.nanoTime()
        val sum = l.ingest(batch)
        val took = (System.nanoTime() - start) / 1_000_000
        println("4,200 messages in $took ms: $sum")
        assertEquals(2520, sum.added); assertEquals(1680, sum.ignored); assertEquals(3, l.accounts.size); assertTrue(took < 20_000)
    }

    @Test fun accountsWithoutANumberStaySeparate() {
        val l = Ledger()
        l.ingest(sms("INR 20 debited from your YES BANK prepaid card on METRO ACCOUNT Bal: INR 180.00. Not you, call 18001234567", "AD-YESBNK-S"))
        l.ingest(sms("INR 30 debited from your YES BANK prepaid card on METRO ACCOUNT Bal: INR 150.00. Not you, call 18001234567", "AD-YESBNK-S", now + HOUR))
        l.ingest(sms("Rs.500.00 debited from YES BANK A/c X9911 to ZEPTO. UPI Ref 634512345670", "AD-YESBNK-S", now + 2 * HOUR))
        l.ingest(sms("Your Foodie Wallet balance is debited for INR 20.00. UTR Number is 634512345678.", "AD-FOODIE-S", now + 9000 * SECOND))
        l.ingest(sms("Rs.50 cashback credited to your Shoply wallet", "AD-SHOPLY-S", now + 9500 * SECOND))
        assertEquals(listOf("Yes Bank prepaid card", "Yes Bank", "Foodie wallet"), l.accounts.map { it.name })
        assertEquals(listOf("Metro", "Metro"), l.txns.filter { it.accountId == l.accounts[0].id }.map { it.merchant }); assertTrue(l.gaps(l.accounts[0].id).isEmpty())
    }

    /** Read again after the parser learned something. */
    @Test fun rereadsOldPaymentsAndKeepsWhatTheUserDecided() {
        val l = Ledger()
        fun upi(who: String, n: Int, bal: String) =
            sms("Your SB A/c X4321 is debited INR 100.00 On 26-DEC-2026 by UPI/DR/63451234567$n/$who Clear bal INR $bal.", "AD-XYZBNK-S", now + n * 60 * SECOND, "m$n", origin = Origin.Imported)
        l.ingest(listOf(upi("RAJU TEA", 1, "900.00"), upi("MEERA STORES", 2, "800.00"), upi("ZEPTO", 3, "700.00")))
        val cash = l.add(5000, "Auto", Category.Travel, now)
        l.setKind(Kind.Investment, l.txns[1].id); l.setNote("for mum", l.txns[1].id)

        val f = l.file()
        val old = Ledger(f.copy(readBy = 0, accounts = emptyList(), txns = f.txns.map { if (it.sources.isEmpty()) it else it.copy(accountId = null, merchant = "Unknown payee", merchantKey = "") }))
        assertTrue(old.isStale)
        val new = old.reread()
        assertEquals(listOf("Raju Tea", "Meera Stores", "Zepto", "Auto"), new.txns.map { it.merchant })
        assertEquals(listOf("XYZBNK"), new.accounts.map { it.name }); assertTrue(new.txns.take(3).all { it.accountId == new.accounts[0].id })
        assertEquals(Kind.Investment, new.txns[1].kind); assertEquals("for mum", new.txns[1].note); assertEquals(5000, new.of(cash).amount)
        assertTrue(!new.isStale); assertEquals(Outcome.AlreadySeen, new.ingest(upi("RAJU TEA", 1, "900.00")))
    }

    @Test fun onlyBanksAndWalletsAreAccepted() {
        val l = mine()
        fun tea(n: Int) = "Your SB A/c X4321 is debited INR 100.00 On 26-DEC-2026 by UPI/DR/63451234567$n/RAJU TEA Clear bal INR 900.00."
        val icici = "ICICI Bank Acct XX107 debited for Rs 2472.00 on 26-Dec-26; MEERA STORES credited. UPI:634512345672. Call 18001234567 for dispute. SMS BLOCK 107 to 9200000000"
        l.ingest(sms(tea(1), "AD-BCCBNK-S")); l.ingest(sms(tea(3), "BCCBnK")); l.ingest(sms(icici, "ICICIT-S"))
        assertEquals(listOf("Raju Tea", "Raju Tea", "Meera Stores"), l.txns.map { it.merchant }); assertEquals(247200, l.txns[2].amount); assertEquals(listOf("BCCB", "ICICI Bank"), l.accounts.map { it.name })
        for (s in listOf("GAMEZZ-S", "+919800000000", "9800000000", "bank@example.com", "Maybe: Bank", "BCCBNX-S", "AD-ICIClT-S", "1CICIT", "AD-ICICIT-P", "XICICIT", "ICICITX-S", "", null))
            assertEquals(Outcome.Ignored(IgnoreReason.OtherSender), l.ingest(sms(tea(9), s, now + 9000 * SECOND)), "$s")
        // Nothing is noted about anyone else's texts.
        assertEquals(3, l.log.size)
        assertEquals(Outcome.Ignored(IgnoreReason.Promo), l.ingest(sms("Pre-approved loan of Rs 5,00,000 waiting for you! Apply now", "ICICIT-S")))
        assertEquals(Outcome.Ignored(IgnoreReason.Otp), l.ingest(sms("482913 is your OTP for txn of Rs.500.00", "BCCBNK-S")))
    }

    @Test fun aBankTheUserPicked() {
        val l = mine(); val text = "Your A/c XX2045 is debited for Rs.310.00 on 26-12-26 to HDFC BANK LTD. UPI Ref 634512340010. Avl Bal Rs.900.00"
        assertEquals(Outcome.Ignored(IgnoreReason.OtherSender), l.ingest(sms(text, "AD-XYZBNK-S")))
        l.picked = setOf("XYZBNK")
        assertIs<Outcome.Added>(l.ingest(sms(text, "AD-XYZBNK-S")))
        // The payee's bank in the text isn't the user's.
        assertEquals("XYZBNK", l.accounts.single().bank); assertEquals(setOf("XYZBNK"), saved(l).picked)
    }

    @Test fun oneTextThroughTwoRoutesIsOnePayment() {
        // No reference number, so only the words and the time can tell that it is the same payment.
        val card = "INR 20 debited from your YES BANK prepaid card on METRO ACCOUNT Bal: INR 180.00. Not you, call 18001234567"
        val l = mine()
        l.ingest(sms(card, "AD-YESBNK-S", id = "in-1", origin = Origin.Imported)); assertEquals(1, l.txns.size)
        for (late in listOf(0L, 20, 300)) assertEquals(Outcome.AlreadySeen, l.ingest(sms(card, "YESBNK-S", now + late * SECOND)))
        // Within one route, the same words a minute apart are still two payments.
        l.ingest(sms(card, "AD-YESBNK-S", now + 60 * SECOND, "in-2", origin = Origin.Imported)); assertEquals(2, l.txns.size)
    }

    @Test fun aDeletedPaymentStaysDeleted() {
        val l = mine(); val tea = bccb("RAJUTE", 1)
        l.ingest(tea); l.delete(l.txns[0].id)
        val inbox = tea.copy(id = "in-1", receivedAt = now + 2 * SECOND, origin = Origin.Imported)
        for (book in listOf(l, saved(l))) { assertEquals(Outcome.AlreadySeen, book.ingest(inbox)); assertEquals(Outcome.AlreadySeen, book.ingest(inbox)); assertTrue(book.txns.isEmpty()) }
        assertTrue(l.reread(listOf(inbox)).txns.isEmpty())
        // The same words another day are another payment.
        assertIs<Outcome.Added>(l.ingest(tea.copy(receivedAt = now + DAY)))
    }

    /** The first look shows this month at once. The older texts join later, and nothing the user did in between is lost. */
    @Test fun olderTextsJoinWhatIsAlreadyThere() {
        fun inbox(a: RawAlert, n: Int) = a.copy(id = "in-$n", origin = Origin.Imported)
        val old = listOf(bccb("HOTELS", 1, "900.00", now - 60 * DAY), bccb("RAJUTE", 2, at = now - 50 * DAY), received("RAHULK", 3, "300", now - 59 * DAY)).mapIndexed { i, a -> inbox(a, i) }
        val recent = listOf(bccb("RAJUTE", 4, at = now - DAY), bccb("KIRANA", 5, "100.00")).mapIndexed { i, a -> inbox(a, 10 + i) }
        val quick = mine(); quick.ingest(recent)
        quick.setCategory(Category.Food, quick.txns[0].id); quick.delete(quick.txns[1].id); val cash = quick.add(5000, "Auto", Category.Travel, now)
        val all = quick.reread(old)
        assertEquals(5, all.txns.size); assertEquals(1, all.accounts.size); assertEquals(5000, all.of(cash).amount)
        assertTrue(all.txns.filter { it.merchantKey == "rajute" }.let { t -> t.size == 2 && t.all { it.category == Category.Food && it.review == null } })
        assertEquals(60_000, all.txns.first { it.merchantKey == "hotels" }.spent)
        assertEquals(3, all.ingest(old).alreadySeen); assertEquals(2, all.ingest(recent).alreadySeen)
    }

    @Test fun erasedPaymentsComeBackBesideNewOnes() {
        fun bank(n: Int) = sms("Your SB A/c X4321 is debited INR $n.00 On 26-DEC-2026 by UPI/DR/6345123456$n/RAJU TEA Clear bal INR 900.00.", "AD-BCCBNK-S", now + n * SECOND, "m$n", origin = Origin.Imported)
        val old = mine(); for (n in 11..13) old.ingest(bank(n))
        old.setCategory(Category.Food, old.txns[0].id); val first = old.txns[0].id
        var l = mine(); for (n in 13..14) l.ingest(bank(n))
        l = l.bringBack(old)
        assertEquals(4, l.txns.size); assertEquals(1, l.accounts.size); assertEquals(Category.Food, l.of(first).category)
    }

    @Test fun barsAreTrueToScaleInAnOrdinaryWeek() {
        assertEquals(listOf(0.5, 1.0, 0.0, 0.25, 0.6, 0.0), DailySpend.heights(listOf(50_000, 100_000, 0, 25_000, 60_000, -500)))
        assertEquals(listOf(0.0, 0.0), DailySpend.heights(listOf(0, 0))); assertEquals(listOf(1.0), DailySpend.heights(listOf(700)))
    }

    @Test fun barsStayReadableNextToARentDay() {
        val h = DailySpend.heights(listOf(25_000, 0, 27_000, 24_000, 50_000, 2_500_000, 200_000))
        assertTrue(h[5] == 1.0 && h[1] == 0.0); assertTrue(h[3] < h[0] && h[0] < h[2] && h[2] < h[4] && h[4] < h[6] && h[6] < h[5]); assertTrue(h[3] > 0.2 && h[6] > 0.4)
    }

    @Test fun dailyTotalsForTheWidget() {
        val l = Ledger()
        l.ingest(chai()); l.ingest(chai(0, 3600)); l.ingest(chai(2)); l.ingest(chai(100))
        val d = l.daily(now, zone)
        assertEquals(2, d.days.size); assertEquals(listOf(0L, 2000L, 0L, 4000L), d.last(4, today).map { it.paise }); assertEquals(0, d.spent(today.plusDays(1))); assertEquals(6000, d.month(today))
    }

    @Test fun walletsCountOnceWithTheirTopUps() {
        val l = mine()
        l.ingest(sms("Your SB A/c X4321 is debited INR 200.00 On 26-DEC-2026 by UPI/DR/634512345671/RIDER MOBILITY Clear bal INR 900.00.", "BCCBNK-S"))
        l.ingest(sms("INR 200 loaded to your YES BANK prepaid card on RIDER MOBILITY Pvt Ltd Wallet. If not done by you, SMS 9200000000.", "YESBNK-S", now + 60 * SECOND))
        l.ingest(sms("INR 20 debited from your YES BANK prepaid card on RIDER ACCOUNT Bal: INR 180.0. Not you, SMS 9200000000", "YESBNK-S", now + 3600 * SECOND))
        l.ingest(sms("Your Apay Wallet balance is debited for INR 99.00. UTR Number is 634512345672. If not you? call 911234567890 - SMS via JUSPAY", "JUSPAY-S", now + 4000 * SECOND))
        l.ingest(sms("Payment of Rs 150.00 using Apay Balance successful at merchant. Updated Balance is Rs 9.50 - SMS by JUSPAY", "JUSPAY-S", now + 5000 * SECOND))
        l.ingest(sms("Payment of Rs 80.00 using Apay balance is successful at SWIGGY. Your balance is Rs 9.50. If not you? call 91123456789 - SMS via Pine Labs", "QCAMZN-S", now + 6000 * SECOND))
        l.ingest(sms("Rs.50.5 has been debited from your MobiKwik wallet. Available balance: Rs.9.50. Not you? Please report on help@mobikwik.com -MobiKwik", "MOBIKW-S", now + 7000 * SECOND))
        assertEquals(2000 + 9900 + 15000 + 8000 + 5050, spent(l))
        assertTrue(l.txns.take(2).all { it.kind == Kind.Transfer && it.review == null })
        assertEquals(listOf("BCCB", "Yes Bank prepaid card", "Amazon Pay wallet", "MobiKwik wallet"), l.accounts.map { it.name })
        assertEquals(listOf("Amazon Pay wallet", "Amazon Pay wallet", "Swiggy", "MobiKwik wallet"), l.txns.takeLast(4).map { it.merchant })
        assertEquals(950, l.txns[4].balanceAfter); assertEquals(950, l.txns[6].balanceAfter)
        // The same senders on other subjects, and wallet bait from strangers.
        for ((text, who) in listOf(
            "Dear Customer, a limit of Rs. 4,000 is ready for you. A UPI PIN is used for payments, YES BANK" to "YESBNK-S", "Dear Customer, Rs.25,000 has been credited to your Wallet A/c http://x1.in/a" to "GMSCLK-S",
            "Load wallet via credit card at 1.99%* fee and get Rs.50 cashback -MobiKwik" to "MOBIKW-S",
        )) assertIs<Outcome.Ignored>(l.ingest(sms(text, who, now + 8000 * SECOND)), text)
    }

    @Test fun cutNamesPointToShopsWeKnow() {
        val l = Ledger()
        assertEquals(ShopGuess(Category.Groceries, "Blinkit"), l.guess("blinki")); assertEquals(ShopGuess(Category.Health, null), l.guess("pharma"))
        // Reliance is a grocer, a phone company and an electronics shop. The rest are the whole name, too short to mean anything, and a person.
        for (key in listOf("relian", "blinkit stores", "bli", "ramesh", "")) assertNull(l.guess(key), key)
    }

    @Test fun habitsJogTheMemory() {
        fun habit(vararg rows: Pair<String, Int>): Habit? {
            val l = mine()
            l.ingest(rows.mapIndexed { i, r -> bccb("RAJUTE", i, r.first, today.startMillis(zone) + r.second * HOUR - i * DAY) })
            return Habit.of(l.txns, zone)
        }
        val tea = habit("20.00" to 13, "20.00" to 14, "25.00" to 13, "300.00" to 20)
        assertEquals(2500, tea?.usual); assertEquals(Habit.Part.Afternoon, tea?.part)
        assertNull(habit("20.00" to 13, "20.00" to 13)); assertNull(habit("20.00" to 8, "500.00" to 14, "9000.00" to 20))
    }

    private fun Ledger.left(on: LocalDate = today) = daily(now, zone).allowance(on)

    @Test fun whatIsLeftForToday() {
        assertEquals(26, today.dayOfMonth)
        val l = mine()
        l.ingest(listOf(bccb("RENTAL", 1, "18000.00", now - 10 * DAY), bccb("KIRANA", 2, "600.00", now - 9 * DAY), bccb("RAJUTE", 3, "50.00")))
        assertNull(l.left())

        // Rent is left out: 3,000 less 600 is 2,400 for the 26th to the 31st.
        l.budget = Budget(300_000, 200_000)
        assertEquals(Allowance(40_000, 5_000, 235_000), l.left()); assertEquals(35_000, l.left()?.left)
        // The widget shows midnight from the same file: what was not spent is shared out again, and a new month starts full.
        assertEquals(47_000, l.left(today.plusDays(1))?.left); assertEquals(9_600, l.left(today.plusDays(6))?.left)

        // Over for today, but not for the month: tomorrow pays for it.
        l.ingest(bccb("DINNER", 4, "450.00", now + 60 * SECOND))
        assertEquals(-10_000, l.left()?.left); assertEquals(190_000, l.left()?.monthLeft); assertEquals(38_000, l.left(today.plusDays(1))?.share)

        // Limit passed: nothing left, never a negative share.
        l.budget = Budget(50_000, 200_000)
        assertEquals(0, l.left()?.share); assertEquals(-50_000, l.left()?.left); assertEquals(-60_000, l.left()?.monthLeft)
        // Counting everything lets the rent in.
        l.budget = Budget(3_000_000); assertEquals(1_090_000, l.left()?.monthLeft)
    }

    @Test fun theLimitIsKept() {
        val l = mine()
        l.ingest(bccb("RAJUTE", 1)); l.budget = Budget(300_000, 200_000); assertEquals(l.budget, saved(l).budget)
        // Erased and brought back, unless a new one was set since.
        assertEquals(l.budget, mine().bringBack(l).budget)
        assertEquals(100, Ledger().also { it.budget = Budget(100) }.bringBack(l).budget?.limit)
    }

    @Test fun aSuggestedLimitIgnoresRentAndThisMonth() {
        val l = mine(); val rule = Budget(0, 200_000)
        assertNull(l.usualMonth(rule, now, zone))
        l.ingest(listOf(bccb("RENTAL", 1, "18000.00", now - 35 * DAY), bccb("KIRANA", 2, "900.00", now - 36 * DAY), bccb("KIRANA", 3, "500.00", now - 66 * DAY), bccb("KIRANA", 4, "700.00", now - 97 * DAY), bccb("KIRANA", 5, "1999.00")))
        assertEquals(70_000, l.usualMonth(rule, now, zone))
    }

    /** As after an update of the app: everything is read again from the saved texts. */
    private fun again(l: Ledger) = Ledger(l.file().copy(readBy = 0)).also { it.onlyBanks = true; assertTrue(it.isStale) }.reread()

    @Test fun aFriendsShareComesOffTheBill() {
        val l = mine()
        l.ingest(listOf(bccb("HOTELS", 1, "900.00", now - 2 * DAY), bccb("KIRANA", 2, "700.00", now - DAY), received("RAHULK", 3, "300"), received("SNEHAP", 4, "299", now + 60 * SECOND)))
        l.budget = Budget(300_000, 200_000)
        val dinner = l.txns[0].id; val rahul = l.txns[2].id; val sneha = l.txns[3].id
        // Nobody is asked: a third of the dinner is a better guess than the newest payment.
        assertTrue(l.of(rahul).matched); assertEquals(dinner, l.of(rahul).linkedId); assertEquals(dinner, l.of(sneha).linkedId)
        assertEquals(listOf(dinner, l.txns[1].id), l.payments(rahul).map { it.id })
        assertEquals(30_100, l.of(dinner).spent); assertEquals(0, l.of(rahul).spent); assertTrue(l.paybacks(now + 90 * SECOND).isEmpty())
        assertEquals(199_900, l.left()?.monthLeft); assertEquals(0, l.left()?.spent)

        // Kept when the texts are read again, once each.
        val again = again(l)
        assertEquals(listOf(30_100L, 70_000L, 0L, 0L), again.txns.map { it.spent }); assertEquals(again.txns[0].id, again.txns[2].linkedId)

        // Changing your mind puts the bill back.
        l.setKind(Kind.Income, rahul); assertEquals(60_100, l.of(dinner).spent); assertTrue(!l.of(rahul).matched)
        l.payBack(rahul, dinner); l.payBack(rahul, dinner); assertEquals(30_100, l.of(dinner).spent)
        l.delete(rahul); assertEquals(60_100, l.of(dinner).spent)
    }

    @Test fun aBigBillCountsForMyPartOnly() {
        val l = mine()
        l.ingest(listOf(bccb("HOTELS", 1, "3000.00", now - 2 * DAY), received("RAHULK", 2, "1000"), received("SNEHAP", 3, "1000", now + 60 * SECOND)))
        l.budget = Budget(500_000, 200_000)
        // Both matched by themselves, and my third counts.
        assertEquals(400_000, l.left()?.monthLeft)
        // Left out while most of it is mine, so money back for it must not raise the limit.
        l.setKind(Kind.Income, l.txns[2].id); assertEquals(500_000, l.left()?.monthLeft)
    }

    @Test fun moneyBackBelongsToTheMonthOfTheBill() {
        val l = mine()
        l.ingest(listOf(bccb("HOTELS", 1, "900.00", now - 28 * DAY), bccb("KIRANA", 2, "100.00"), received("RAHULK", 3, "450", now + 60 * SECOND), received("SALARY", 4, "50000", now + 90 * SECOND)))
        l.budget = Budget(300_000, 200_000)
        // Too long ago to guess the bill, so it comes off the day it arrived. Nothing the size of a salary was paid, so that is never asked about.
        assertTrue(l.txns[2].matched && l.txns[2].linkedId == null); assertEquals(335_000, l.left()?.monthLeft)
        assertTrue(l.paybacks(now + 120 * SECOND).isEmpty()); assertEquals(Kind.Income, l.txns[3].kind)
        l.payBack(l.txns[2].id, l.txns[0].id); assertEquals(290_000, l.left()?.monthLeft); assertEquals(45_000, l.txns[0].spent)
        // Not tied to one bill, it comes off the day it arrived.
        l.payBack(l.txns[2].id, null); assertEquals(335_000, l.left()?.monthLeft); assertEquals(90_000, l.txns[0].spent)
    }

    @Test fun aShareOfACashBillSurvivesReadingAgain() {
        val l = mine()
        val cash = l.add(80_000, "Dinner", Category.Food, now - HOUR)
        l.ingest(received("RAHULK", 1, "400")); l.payBack(l.txns[1].id, cash)
        assertEquals(40_000, l.of(cash).spent); assertEquals(40_000, again(l).of(cash).spent)
    }

    @Test fun aLimitOnOneAccount() {
        val l = mine()
        l.ingest(listOf(
            bccb("KIRANA", 1, "200.00", now - HOUR), sms("ICICI Bank Acct XX107 debited for Rs 700.00 on 26-Dec-26; MEERA STORES credited. UPI:634512345672.", "JD-ICICIT-S", now - 60 * SECOND),
            bccb("KIRANA", 2, "300.00", now - 40 * DAY),
        ))
        l.add(5_000, "Auto", Category.Travel, now)
        val mine = l.accounts.first { it.bank == "BCCB" }.id; val other = l.accounts.first { it.bank != "BCCB" }.id
        l.budget = Budget(300_000, 200_000); assertEquals(205_000, l.left()?.monthLeft)
        l.budget = Budget(300_000, 200_000, mine); assertEquals(280_000, l.left()?.monthLeft); assertEquals(30_000, l.usualMonth(l.budget!!, now, zone))
        // The day's total still shows every account.
        assertEquals(95_000, l.daily(now, zone).spent(today))
        // A share of a BCCB bill lowers it even when the money lands in ICICI.
        l.ingest(sms("Dear Customer, Acct XX107 is credited with Rs 100.00 on 26-Dec-26 from RAHUL K. UPI:634512345999-ICICI Bank.", "JD-ICICIT-S", now + 60 * SECOND))
        val share = l.txns.last(); assertTrue(share.accountId == other && share.direction == Direction.Credit)
        l.payBack(share.id, null); assertEquals(280_000, l.left()?.monthLeft)
        l.payBack(share.id, l.txns.first { it.amount == 20_000L }.id); assertEquals(290_000, l.left()?.monthLeft)

        // Kept through saving, reading the texts again, and an erase that is undone.
        assertEquals(290_000, again(l).left()?.monthLeft)
        var fresh = mine(); fresh.ingest(bccb("KIRANA", 9, "50.00", now + 120 * SECOND))
        val renewed = fresh.accounts.first().id; assertNotEquals(mine, renewed)
        fresh.budget = Budget(100_000, null, renewed); fresh = fresh.bringBack(l)
        assertEquals(Budget(100_000, null, mine), fresh.budget); assertEquals(85_000, fresh.left()?.monthLeft)

        // Two accounts made one: the limit follows.
        l.mergeAccount(mine, other); assertEquals(other, l.budget?.account)
    }

    @Test fun onlyMoneyFromPeopleIsTakenForAShare() {
        val l = mine()
        fun other(how: String, rupees: String, sec: Long) = sms("Your SB A/c X4321 is credited $rupees INR On 26/12/2026 by $how Clear bal 24750.50 INR.", "BCCBNK-S", now + sec * SECOND)
        l.ingest(listOf(
            bccb("HOTELS", 1, "9000.00", now - HOUR), other("INTEREST PAID", "90", 1), other("CHQ No:123456-MEERA TRADERS.", "900", 2), other("NEFT-ACME PVT LTD", "1000", 3),
            received("RAHULK", 5, "4500", now + 4 * SECOND), received("RAHULK", 6, "100", now + 5 * SECOND),
        ))
        assertEquals(listOf(Kind.Spending, Kind.Income, Kind.Income, Kind.Income, Kind.Income, Kind.Refund), l.txns.map { it.kind })
        // Large money from a person is asked about, never assumed.
        assertEquals(listOf(450_000L), l.paybacks(now + 60 * SECOND).map { it.amount })

        // One "no" is enough for that sender, for later money and when the texts are read again.
        l.setKind(Kind.Income, l.txns[5].id); l.ingest(received("RAHULK", 7, "300", now + 6 * SECOND)); l.ingest(received("SNEHAP", 8, "300", now + 7 * SECOND))
        assertEquals(Kind.Income, l.txns[6].kind); assertTrue(l.txns[7].matched); assertTrue(l.paybacks(now + 60 * SECOND).isEmpty())
        val again = again(l)
        assertEquals(l.txns.map { it.kind to it.spent }, again.txns.map { it.kind to it.spent })
    }

    @Test fun aMatchedShareCanTurnOutToBeMyOwnTransfer() {
        val l = mine()
        l.ingest(listOf(bccb("KIRANA", 1, "1000.00", now - HOUR), received("MEERAK", 2, "500")))
        assertTrue(l.txns[1].matched); assertEquals(50_000, l.txns[0].spent)
        // The other bank's text comes late.
        l.ingest(sms("ICICI Bank Acct XX107 debited for Rs 500.00 on 26-Dec-26; MEERA K credited. UPI:634610000002.", "JD-ICICIT-S", now + 30 * SECOND))
        assertEquals(listOf(Kind.Spending, Kind.Transfer, Kind.Transfer), l.txns.map { it.kind }); assertEquals(listOf(100_000L, 0L, 0L), l.txns.map { it.spent }); assertTrue(!l.txns[1].matched)
    }

    @Test fun aBillForTwoTakesMoneyFromOneFriend() {
        val l = mine()
        l.ingest(listOf(bccb("HOTELS", 1, "900.00", now - 2 * HOUR), bccb("KIRANA", 2, "600.00", now - HOUR), received("RAHULK", 3, "300"), received("SNEHAP", 4, "300", now + 60 * SECOND)))
        // Half of the newer bill, then a third of the older one, because half of the first is mine.
        assertEquals(listOf(60_000L, 30_000L, 0L, 0L), l.txns.map { it.spent }); assertTrue(abs(spent(l)) == 90_000L)
    }
}
