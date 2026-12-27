import Foundation
import Testing
@testable import PaisaCore

private let H = "AD-HDFCBK-S", S = "VK-SBIUPI-S"
private func spent(_ l: Ledger) -> Int64 { l.txns.reduce(0) { $0 + $1.spent } }
private func chai(_ day: Int = 0, _ sec: Double = 0) -> RawAlert {
    sms("Rs.20.00 debited from HDFC Bank A/C *4819 to RAJU TEA", H, at: now.addingTimeInterval(Double(-day) * 86_400 + sec))
}

@Test func dailyChaiIsThirtyPayments() {
    var l = Ledger()
    #expect(l.ingest((0..<30).map { chai($0) }).added == 30)
    #expect(spent(l) == 30 * 2000)
}

@Test func twoTeasNinetySecondsApartBothCountAndAskOnce() {
    var l = Ledger()
    l.ingest(chai()); l.ingest(chai(0, 90))
    #expect(l.txns.count == 2)
    #expect(l.txns.filter { $0.review == .possibleDuplicate }.count == 1)
}

@Test func twoAutomationsFiringForOneMessage() {
    var l = Ledger()
    l.ingest(chai()); #expect(l.ingest(chai(0, 3)) == .alreadySeen)
    #expect(l.txns.count == 1)
}

@Test func ownTransferIsNotSpendingOrIncome() {
    var l = Ledger()
    l.ingest(sms("Sent Rs.10000.00\nFrom HDFC Bank A/C *4819\nTo PAVAN R\nOn 26/12/26\nRef 612345678901", H))
    l.ingest(sms("Dear SBI User, your A/c X1234-credited by Rs.10000 on 26Dec26 transfer from PAVAN R Ref No 612345678901 -SBI", S, at: now + 20))
    #expect(l.txns.count == 2); #expect(l.accounts.count == 2)
    #expect(l.txns.allSatisfy { $0.kind == .transfer && $0.review == nil && $0.linkedID != nil })
    #expect(spent(l) == 0)
}

@Test func ownTransferWithoutReferenceAsks_andCanBeRejected() {
    var l = Ledger()
    l.ingest(sms("Rs.3000.00 debited from HDFC Bank A/C *4819 to PAVAN R", H))
    l.ingest(sms("Your A/c X1234 credited by Rs.3000 on 26Dec26 -SBI", S, at: now + 60))
    let flagged = l.txns.filter { $0.review == .possibleTransfer }
    #expect(flagged.count == 1); #expect(spent(l) == 0)
    l.rejectTransfer(flagged[0].id)
    #expect(spent(l) == 300000)
    #expect(l.txns.allSatisfy { $0.linkedID == nil })
}

@Test func reversalOnTheSameReferenceNetsToZero() {
    var l = Ledger()
    l.ingest(sms("Rs.799.00 debited from HDFC Bank A/C *4819 to AMAZON. UPI Ref 612345678902", H))
    l.ingest(sms("Rs.799.00 reversed and credited to HDFC Bank A/C *4819. UPI Ref 612345678902", H, at: now + 18_000))
    #expect(l.txns.count == 2); #expect(spent(l) == 0)
    #expect(l.txns.contains { $0.kind == .refund && $0.linkedID != nil })
}

@Test func partialRefundReducesThePurchase() {
    var l = Ledger()
    l.ingest(sms("Rs.2000.00 debited from HDFC Bank A/C *4819 to MYNTRA. UPI Ref 612345678903", H, at: now - 86_400 * 5))
    l.ingest(sms("Refund of Rs.450.00 from MYNTRA credited to HDFC Bank A/C *4819", H))
    #expect(spent(l) == 155000)
    l.delete(l.txns.first { $0.kind == .refund }!.id)
    #expect(spent(l) == 200000)
}

@Test func pushThenLateEmailIsOnePayment() {
    var l = Ledger()
    l.ingest(sms("You paid ₹385 to Swiggy", "com.google.paisa", .notification))
    l.ingest(sms("Rs.385.00 has been debited from account 4819 to VPA swiggy@axb on 26-12-26. UPI reference number is 612345678904.", "alerts@hdfcbank.net", at: now + 22 * 60, .email))
    #expect(l.txns.count == 1)
    #expect(l.txns[0].reference == "612345678904"); #expect(l.txns[0].accountID != nil); #expect(l.txns[0].category == .food)
}

@Test func threeChannelsOnePayment_twoPaymentsStayTwo() {
    var l = Ledger()
    for k in 0..<2 {
        let t = now + Double(k) * 240
        l.ingest(sms("You paid ₹600 to Zomato", "com.google.paisa", at: t, .notification))
        l.ingest(sms("Rs.600.00 debited from HDFC Bank A/C *4819 to ZOMATO. UPI Ref 61234567891\(k)", H, at: t + 5))
        l.ingest(sms("Rs.600.00 has been debited from account 4819 to VPA zomato@hdfcbank. UPI reference number is 61234567891\(k).", "alerts@hdfcbank.net", at: t + 30, .email))
    }
    #expect(l.txns.count == 2); #expect(l.txns.allSatisfy { $0.sources.count == 3 })
}

@Test func importOverlappingLiveCaptureAddsNothing() {
    var l = Ledger()
    let text = "Rs.310.00 debited from HDFC Bank A/C *4819 to RAPIDO"
    l.ingest(sms(text, H))
    let batch = [sms(text, H, at: now - 4, id: "guid-1", .sms, .imported)]
    #expect(l.ingest(batch).alreadySeen == 1)
    #expect(l.ingest(batch).alreadySeen == 1)
    // A second real ride with identical words, missed live, must still come in.
    #expect(l.ingest([sms(text, H, at: now + 300, id: "guid-2", .sms, .imported)]).added == 1)
}

@Test func threeAndFourDigitTailsAreOneAccount_cardJoinsWhenMerged() {
    var l = Ledger()
    l.ingest(sms("ICICI Bank Acct XX107 debited for Rs 50.00 on 26-Dec-26; AIRTEL credited. UPI:634512345001.", "JD-ICICIT-S"))
    l.ingest(sms("Rs 60.00 debited from ICICI Bank A/c XX8107 to UBER. UPI:634512345002.", "JD-ICICIT-S"))
    #expect(l.accounts.count == 1); #expect(l.accounts[0].hints == [AccountHint(tail: "8107", isCard: false)])
    l.ingest(sms("Rs 70.00 spent using ICICI Bank Debit Card XX4444 at DMART on 26-Dec-26", "JD-ICICIT-S"))
    #expect(l.accounts.count == 2)
    let card = l.accounts[1].id, main = l.accounts[0].id
    l.mergeAccount(card, into: main)
    #expect(l.accounts.count == 1); #expect(l.txns.allSatisfy { $0.accountID == main })
    l.ingest(sms("Rs 80.00 spent using ICICI Bank Debit Card XX4444 at DMART on 26-Dec-26", "JD-ICICIT-S", at: now + 9000))
    #expect(l.accounts.count == 1)
}

@Test func sameDigitsAtTwoBanksAreTwoAccounts() {
    var l = Ledger()
    l.ingest(sms("Rs 50.00 debited from HDFC Bank A/c XX1234 to UBER", H))
    l.ingest(sms("Rs 60.00 debited from SBI A/c XX1234 to UBER", S))
    #expect(l.accounts.count == 2)
}

@Test func aLimitMeansCreditCard() {
    var l = Ledger()
    l.ingest(sms("INR 649.00 spent using ICICI Bank Card XX9005 on 26-Dec-26 on NETFLIX", "JD-ICICIT-S"))
    #expect(l.accounts[0].style == .bank)
    l.ingest(sms("INR 99.00 spent using ICICI Bank Card XX9005 on 26-Dec-26 on SPOTIFY. Avl Limit: INR 2,14,000.00", "JD-ICICIT-S"))
    #expect(l.accounts.count == 1); #expect(l.accounts[0].style == .creditCard)
}

@Test func cardBillIsNotSpendingTwice() {
    var l = Ledger()
    l.ingest(sms("Spent Rs.5000 On HDFC Bank Credit Card 8214 At CROMA On 2026-12-20:14:32:10", H, at: now - 6 * 86_400))
    l.ingest(sms("Rs.5000.00 debited from ICICI Bank A/c XX8107 to cred.club@axisb. UPI:634512345010", "JD-ICICIT-S"))
    l.ingest(sms("Payment of Rs.5000.00 received towards your HDFC Bank Credit Card ending 8214 on 26-12-26", H, at: now + 100))
    #expect(spent(l) == 500000)
}

@Test func cashAndInvestmentsAreNotSpending() {
    var l = Ledger()
    l.ingest(sms("Withdrawn Rs.2000 From HDFC Bank Card x8214 At KORAMANGALA ATM On 2026-12-26:11:02:33", H))
    l.ingest(sms("Rs.5000.00 debited from HDFC Bank A/C *4819 to ZERODHA BROKING. UPI Ref 612345678990", H))
    #expect(l.txns.map(\.kind) == [.transfer, .investment]); #expect(spent(l) == 0)
}

@Test func foreignSpendWaitsForRupees() {
    var l = Ledger()
    l.ingest(sms("USD 12.00 spent on ICICI Bank Card XX9005 on 26-Dec-26 at OPENAI", "JD-ICICIT-S"))
    #expect(spent(l) == 0); #expect(l.txns[0].review == .currency)
    l.setRupees(111500, for: l.txns[0].id)
    #expect(spent(l) == 111500)
}

@Test func oneAnswerTeachesEveryPaymentToThatPayee() {
    var l = Ledger()
    l.ingest((0..<5).map { chai($0) })
    #expect(l.txns.allSatisfy { $0.review == .category })
    l.setCategory(.food, for: l.txns[2].id)
    #expect(l.txns.allSatisfy { $0.category == .food && $0.review == nil })
    l.ingest(chai(-1)); #expect(l.txns.last?.category == .food && l.txns.last?.review == nil)
}

@Test func balancesRevealDeletedMessages() {
    var l = Ledger()
    func m(_ a: String, _ bal: String, _ h: Double) -> RawAlert { sms("Rs.\(a) debited from HDFC Bank A/C *4819 to UBER. Avl bal Rs.\(bal)", H, at: now + h * 3600) }
    l.ingest([m("100.00", "5000.00", 0), m("200.00", "4800.00", 1), m("50.00", "4170.00", 2)])
    #expect(l.gaps(in: l.accounts[0].id).map(\.amount) == [-58000])
    #expect(l.balance(of: l.accounts[0].id)?.paise == 417000)
}

@Test func alertsInTheWrongOrderAreNotMissingMoney() {
    var l = Ledger()
    func m(_ a: String, _ bal: String, _ minute: Double) -> RawAlert { sms("Rs.\(a) debited from HDFC Bank A/C *4819 to UBER. Avl bal Rs.\(bal)", H, at: now + minute * 60) }
    // Really happened as 100, 200, 50, 70; the middle two arrived swapped.
    l.ingest([m("100.00", "5000.00", 0), m("50.00", "4750.00", 1), m("200.00", "4800.00", 2), m("70.00", "4680.00", 3)])
    #expect(l.gaps(in: l.accounts[0].id).isEmpty)
}

@Test func sampleShowsExactlyOneGap() {
    var l = Ledger()
    let sum = l.ingest(SampleData.alerts(endingAt: now))
    #expect(sum.unreadable == 0 && sum.ignored == 0)
    let hdfc = l.accounts.first { $0.bank == "HDFC Bank" }!
    #expect(l.gaps(in: hdfc.id).map(\.amount) == [-45000])
    #expect(Set(l.txns.compactMap(\.review)).isSuperset(of: [.category, .possibleDuplicate, .currency]))
}

@Test func otpTextIsNeverStored() throws {
    var l = Ledger()
    l.ingest(sms("481920 is the OTP for your transaction of Rs 500.00 at AMAZON", H))
    #expect(l.log.count == 1)
    #expect(!String(decoding: try JSONEncoder().encode(l), as: UTF8.self).contains("481920"))
}

@Test func survivesSavingAndLoading() throws {
    var l = Ledger()
    l.ingest(sms("Rs.799.00 debited from HDFC Bank A/C *4819 to AMAZON. UPI Ref 612345678902", H, id: "g1"))
    var back = try JSONDecoder().decode(Ledger.self, from: JSONEncoder().encode(l))
    #expect(back.txns == l.txns)
    #expect(back.ingest(sms("Rs.799.00 debited from HDFC Bank A/C *4819 to AMAZON. UPI Ref 612345678902", H, id: "g1")) == .alreadySeen)
}

@Test func shortcutPayload() {
    let p = "@@paisa\nid: A1\ndate: 2026-12-26T12:30:00Z\nfrom: AD-HDFCBK-S\nSent Rs.250.00\nFrom HDFC Bank A/C *4819\nTo SWIGGY\n\n@@paisa\nid: A2\ndate: 25 Dec 2026 at 5:48 PM\nfrom: \nHello\n"
    let a = ImportFormat.alerts(from: p)
    #expect(a.count == 2); #expect(a[0].id == "A1"); #expect(a[0].sender == "AD-HDFCBK-S"); #expect(a[0].text.hasSuffix("To SWIGGY"))
    #expect(a[1].sender == nil); #expect(a[1].receivedAt != nil)
}

@Test func importsFourThousandMessagesQuickly() {
    let places = (0..<300).map { "SHOP NUMBER \($0) STORES" }
    let batch: [RawAlert] = (0..<4200).map { i in
        let at = now - Double(i) * 7200, ref = 600_000_000_000 + i
        let text = switch i % 5 {
        case 0: "Rs.\(i % 900 + 10).00 debited from A/c XX4819 to \(places[i % 300]). UPI Ref \(ref). Avl bal Rs.10,000.00 -HDFC Bank"
        case 1: "ICICI Bank Acct XX107 debited for Rs \(i % 700 + 5).50; \(places[i % 300]) credited. UPI:\(ref)."
        case 2: "\(100000 + i) is the OTP for your transaction of Rs 500.00"
        case 3: "Dear SBI User, your A/c X1234-credited by Rs.\(i % 800 + 1) transfer from PRIYA Ref No \(ref) -SBI"
        default: "Pre-approved loan of Rs 5,00,000 waiting for you! Apply now"
        }
        return sms(text, i % 5 == 1 ? "JD-ICICIT-S" : i % 5 == 3 ? S : H, at: at, id: "m\(i)", .sms, .imported)
    }
    var l = Ledger()
    let clock = ContinuousClock(), start = clock.now
    let sum = l.ingest(batch)
    let took = clock.now - start
    print("4,200 messages in \(took):", sum)
    #expect(sum.added == 2520); #expect(sum.ignored == 1680); #expect(l.accounts.count == 3)
    #expect(took < .seconds(20))
}

@Test func accountsWithoutANumberStaySeparate() {
    var l = Ledger()
    l.ingest(sms("INR 20 debited from your YES BANK prepaid card on METRO ACCOUNT Bal: INR 180.00. Not you, call 18001234567", "AD-YESBNK-S"))
    l.ingest(sms("INR 30 debited from your YES BANK prepaid card on METRO ACCOUNT Bal: INR 150.00. Not you, call 18001234567", "AD-YESBNK-S", at: now + 3600))
    l.ingest(sms("Rs.500.00 debited from YES BANK A/c X9911 to ZEPTO. UPI Ref 634512345670", "AD-YESBNK-S", at: now + 7200))
    l.ingest(sms("Your Foodie Wallet balance is debited for INR 20.00. UTR Number is 634512345678.", "AD-FOODIE-S", at: now + 9000))
    l.ingest(sms("Rs.50 cashback credited to your Shoply wallet", "AD-SHOPLY-S", at: now + 9500))
    #expect(l.accounts.map(\.name) == ["Yes Bank prepaid card", "Yes Bank", "Foodie wallet"])
    #expect(l.txns.filter { $0.accountID == l.accounts[0].id }.map(\.merchant) == ["Metro", "Metro"])
    #expect(l.gaps(in: l.accounts[0].id).isEmpty)
}

/// Saved by the first version of the parser, which knew neither the bank nor the payee.
@Test func rereadsOldPaymentsAndKeepsWhatTheUserDecided() throws {
    var l = Ledger()
    func upi(_ who: String, _ n: Int, _ bal: String) -> RawAlert {
        sms("Your SB A/c X4321 is debited INR 100.00 On 26-DEC-2026 by UPI/DR/63451234567\(n)/\(who) Clear bal INR \(bal).", "AD-XYZBNK-S", at: now + Double(n) * 60, id: "m\(n)", .sms, .imported)
    }
    _ = l.ingest([upi("RAJU TEA", 1, "900.00"), upi("MEERA STORES", 2, "800.00"), upi("ZEPTO", 3, "700.00")])
    let cash = l.add(manual: 5000, merchant: "Auto", category: .travel, date: now)
    l.setKind(.investment, for: l.txns[1].id); l.setNote("for mum", for: l.txns[1].id)

    var saved = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(l)) as? [String: Any])
    saved["readBy"] = nil; saved["accounts"] = []
    saved["txns"] = (saved["txns"] as? [[String: Any]])?.map { var t = $0; t["accountID"] = nil
        if !((t["sources"] as? [Any])?.isEmpty ?? true) { t["merchant"] = "Unknown payee"; t["merchantKey"] = "" }; return t }
    var old = try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: saved))
    #expect(old.accounts.isEmpty)
    let changed = old.reread()
    #expect(changed)
    #expect(old.txns.map(\.merchant) == ["Raju Tea", "Meera Stores", "Zepto", "Auto"])
    #expect(old.accounts.map(\.name) == ["XYZBNK"]); #expect(old.txns.prefix(3).allSatisfy { $0.accountID == old.accounts[0].id })
    #expect(old.txns[1].kind == .investment); #expect(old.txns[1].note == "for mum"); #expect(old.txn(cash)?.amount == 5000)
    let again = old.reread()
    #expect(!again)
    #expect(old.ingest(upi("RAJU TEA", 1, "900.00")) == .alreadySeen)
}

@Test func onlyMyBanksAreAccepted() {
    var l = Ledger(); l.onlyMyBanks = true
    let bccb = "Your SB A/c X4321 is debited INR 100.00 On 26-DEC-2026 by UPI/DR/634512345671/RAJU TEA Clear bal INR 900.00."
    let icici = "ICICI Bank Acct XX107 debited for Rs 2472.00 on 26-Dec-26; MEERA STORES credited. UPI:634512345672. Call 18001234567 for dispute. SMS BLOCK 107 to 9200000000"
    for s in ["AD-BCCBNK-S", "BCCBnK"] { l.ingest(sms(bccb.replacingOccurrences(of: "5671", with: s == "BCCBnK" ? "5673" : "5671"), s)) }
    #expect(l.ingest(sms(icici, "ICICIT-S")) != .ignored(.otherSender))
    #expect(l.txns.map(\.merchant) == ["Raju Tea", "Raju Tea", "Meera Stores"]); #expect(l.txns[2].amount == 247200)
    #expect(l.accounts.map(\.name) == ["BCCB", "ICICI Bank"])
    for s in ["AD-HDFCBK-S", "AD-YESBNK-S", "GAMEZZ-S", "+919800000000", "bank@example.com"] { #expect(l.ingest(sms(bccb, s, at: now + 9000)) == .ignored(.otherSender)) }
    #expect(l.ingest(sms("Pre-approved loan of Rs 5,00,000 waiting for you! Apply now", "ICICIT-S")) == .ignored(.promo))
    #expect(l.ingest(sms("482913 is your OTP for txn of Rs.500.00", "BCCBNK-S")) == .ignored(.otp))
}

@Test func liveTextsWithoutASenderNeedOneOfMyAccounts() {
    let tea = "Your SB A/c X4321 is debited INR 100.00 On 26-DEC-2026 by UPI/DR/634512345671/RAJU TEA Clear bal INR 900.00."
    let wallet = "Your Apay Wallet balance is debited for INR 340.00. UTR Number is 634600000055. If not you? call 911234567890 - SMS via JUSPAY"
    func live(_ text: String, _ at: Date = now) -> RawAlert { RawAlert(text: text, sender: nil, receivedAt: at, channel: .sms, origin: .live) }
    var l = Ledger(); l.onlyMyBanks = true
    l.ingest(sms(tea.replacingOccurrences(of: "5671", with: "5670"), "AD-BCCBNK-S", at: now - 90_000))
    #expect(l.txns.count == 1)
    for s in ["Your A/c XX9911 is credited with Rs 25,000.00 on 26-12-26. Call 9000000000 if not done by you",
              "Rs.2,000 debited from your a/c XX7788. If not you, call 9000000000 immediately",
              "ICICI Bank Acct XX4321 debited for Rs 900.00 on 26-Dec-26; MEERA STORES credited. UPI:634512345672.",
              "Dear customer, Rs.99,999 credited to your wallet. Claim now http://bit.ly/x1",
              "Rs 5000 has been credited to your account. Tap http://rummy.win/a to withdraw",
              "Congratulations! Get 50% off, up to Rs 500 on your next order. T&C apply",
              "Pre-approved loan of Rs 5,00,000. Apply now", "482913 is the OTP for your payment of Rs 500 at Amazon", wallet] { l.ingest(live(s)) }
    #expect(l.txns.count == 1); #expect(l.log.allSatisfy { $0.text == nil })
    // The real one is saved at once, and the Mac's copy a few minutes later is not a second payment.
    #expect({ if case .added = l.ingest(live(tea)) { true } else { false } }())
    func mac(_ text: String, _ from: String, _ id: String) -> RawAlert { RawAlert(id: id, text: text, sender: from, receivedAt: now - 4, channel: .sms, origin: .imported) }
    #expect(l.ingest(mac(tea, "AD-BCCBNK-S", "m1")) == .alreadySeen); #expect(l.txns.count == 2)
    // Even with a clock far apart, the same reference is the same payment.
    l.ingest(RawAlert(id: "m2", text: tea, sender: "AD-BCCBNK-S", receivedAt: now + 3600, channel: .sms, origin: .imported)); #expect(l.txns.count == 2)
    // A wallet text skipped live still arrives through the Mac.
    l.ingest(mac(wallet, "AD-JUSPAY-S", "m3")); #expect(l.txns.count == 3)
}

@Test func liveTextsWithASenderAreCheckedByIt() {
    let tea = "Your SB A/c X4321 is debited INR 10.00 On 26-DEC-2026 by UPI/DR/634512345671/RAJU TEA Clear bal INR 900.00."
    let wallet = "Your Apay Wallet balance is debited for INR 340.00. UTR Number is 634600000055. If not you? call 911234567890 - SMS via JUSPAY"
    func live(_ text: String, _ from: String?) -> RawAlert { RawAlert(text: text, sender: from, receivedAt: now, channel: .sms, origin: .live) }
    var l = Ledger(); l.onlyMyBanks = true
    // One text with both "debited" and "credited" sets off two automations.
    l.ingest(live(tea, "AD-BCCBNK-S")); #expect(l.ingest(live(tea, "AD-BCCBNK-S")) == .alreadySeen); #expect(l.txns.count == 1)
    l.ingest(live(wallet, "AD-JUSPAY-S")); #expect(l.txns.count == 2)
    let fake = tea.replacingOccurrences(of: "5671", with: "5999")
    for s in ["AD-HDFCBK-S", "GAMEZZ-S", "+919800000000", "9800000000", "bank@example.com"] { l.ingest(live(fake, s)) }
    #expect(l.txns.count == 2)
    // A sender iOS words in some other way must not lose a real payment, nor let a stranger's number in.
    l.ingest(live(fake, "Maybe: Bank")); #expect(l.txns.count == 3)
    l.ingest(live(fake.replacingOccurrences(of: "X4321", with: "X9911"), "Maybe: Bank")); #expect(l.txns.count == 3)
    #expect(l.ingest(live(" ", nil)) == .ignored(.notMoney)); #expect(l.log.first?.outcome == "The shortcut sent no text")
}

@Test func importOnThePhoneSkipsWhatTheMacAlreadySent() {
    // No reference number, so only the words and the time can tell that it is the same payment.
    let card = "INR 20 debited from your YES BANK prepaid card on METRO ACCOUNT Bal: INR 180.00. Not you, call 18001234567"
    var l = Ledger(); l.onlyMyBanks = true
    l.ingest(RawAlert(id: "mac-1", text: card, sender: "AD-YESBNK-S", receivedAt: now, channel: .sms, origin: .imported)); #expect(l.txns.count == 1)
    for late in [0.0, 20, 300] {
        #expect(l.ingest(RawAlert(text: card, sender: "YESBNK-S", receivedAt: now + late, channel: .sms, origin: .imported)) == .alreadySeen)
    }
    // Within one route, the same words a minute apart are still two payments.
    l.ingest(RawAlert(id: "mac-2", text: card, sender: "AD-YESBNK-S", receivedAt: now + 60, channel: .sms, origin: .imported)); #expect(l.txns.count == 2)

    let run = [RawAlert(text: card, sender: "YESBNK-S", receivedAt: now, channel: .sms, origin: .imported), RawAlert(text: card, sender: nil, receivedAt: nil, channel: .sms, origin: .imported)]
    let sum = l.ingest(run); l.noteImport(sum, of: run)
    #expect(l.log.first?.outcome == "Import read 2, added 0"); #expect(l.log.first?.text == "No time on 1. No sender on 1.")
}

@Test func sendersMissingFromAnImportAreLearnedFromTheMac() throws {
    let wallet = "Your Apay Wallet balance is debited for INR 340.00. UTR Number is 634600000055. If not you? call 911234567890 - SMS via JUSPAY"
    func phone(_ text: String) -> RawAlert { RawAlert(text: text, sender: nil, receivedAt: now, channel: .sms, origin: .imported) }
    var l = Ledger(); l.onlyMyBanks = true
    l.ingest(phone(wallet))
    #expect(l.txns.count == 1); #expect(l.accounts.first?.name != "Amazon Pay wallet")
    // Claimed by its words first; the second time it is known by its id.
    #expect(l.ingest(RawAlert(id: "m1", text: wallet, sender: "AD-JUSPAY-S", receivedAt: now + 5, channel: .sms, origin: .imported)) == .alreadySeen)
    l = try JSONDecoder().decode(Ledger.self, from: JSONEncoder().encode(l)); l.onlyMyBanks = true
    let changed = l.reread(), again = l.reread()
    #expect(changed); #expect(!again); #expect(l.txns.count == 1); #expect(l.accounts.map(\.name) == ["Amazon Pay wallet"])
}

@Test func erasedPaymentsComeBackBesideNewOnes() {
    func bank(_ n: Int, _ id: String) -> RawAlert { RawAlert(id: id, text: "Your SB A/c X4321 is debited INR \(n).00 On 26-DEC-2026 by UPI/DR/6345123456\(n)/RAJU TEA Clear bal INR 900.00.", sender: "AD-BCCBNK-S", receivedAt: now + Double(n), channel: .sms, origin: .imported) }
    var old = Ledger(); old.onlyMyBanks = true
    for n in [11, 12, 13] { old.ingest(bank(n, "m\(n)")) }
    old.setCategory(.food, for: old.txns[0].id); let first = old.txns[0]
    var l = Ledger(); l.onlyMyBanks = true
    for n in [13, 14] { l.ingest(bank(n, "m\(n)")) }
    l.bringBack(old)
    #expect(l.txns.count == 4); #expect(l.accounts.count == 1)
    #expect(l.txns.first { $0.id == first.id }?.category == .food)
}

@Test func rereadDropsOtherSendersAndNamesTheBank() throws {
    var l = Ledger()
    l.ingest(sms("Your SB A/c X4321 is debited INR 100.00 On 26-DEC-2026 by UPI/DR/634512345671/RAJU TEA Clear bal INR 900.00.", "AD-BCCBNK-S"))
    l.ingest(sms("Rs.500.00 debited from HDFC Bank A/C *4819 to BADSHOP. UPI Ref 634512345699", "AD-HDFCBK-S"))
    let mine = l.add(manual: 5000, merchant: "Auto", category: .travel, date: now)
    let text = String(decoding: try JSONEncoder().encode(l), as: UTF8.self).replacingOccurrences(of: "\"BCCB\"", with: "\"BCCBNK\"").replacingOccurrences(of: "\"readBy\":4", with: "\"readBy\":2")
    var old = try JSONDecoder().decode(Ledger.self, from: Data(text.utf8)); old.onlyMyBanks = true
    #expect(old.accounts.first?.name == "BCCBNK")
    let changed = old.reread()
    #expect(changed); #expect(old.accounts.map(\.name) == ["BCCB"]); #expect(old.txns.map(\.merchant) == ["Raju Tea", "Auto"]); #expect(old.txn(mine) != nil)
}

@Test func barsAreTrueToScaleInAnOrdinaryWeek() {
    #expect(DailySpend.heights([50_000, 100_000, 0, 25_000, 60_000, -500]) == [0.5, 1, 0, 0.25, 0.6, 0])
    #expect(DailySpend.heights([0, 0]) == [0, 0] && DailySpend.heights([700]) == [1])
}

@Test func barsStayReadableNextToARentDay() {
    let h = DailySpend.heights([25_000, 0, 27_000, 24_000, 50_000, 2_500_000, 200_000])
    #expect(h[5] == 1 && h[1] == 0)
    #expect(h[3] < h[0] && h[0] < h[2] && h[2] < h[4] && h[4] < h[6] && h[6] < h[5])
    #expect(h[3] > 0.2 && h[6] > 0.4)
}

@Test func dailyTotalsForTheWidget() {
    var l = Ledger()
    l.ingest(chai()); l.ingest(chai(0, 3600)); l.ingest(chai(2)); l.ingest(chai(100))
    let d = l.daily(now: now, Parser.calendar)
    #expect(d.days.count == 2)
    #expect(d.last(4, to: now, Parser.calendar).map(\.paise) == [0, 2000, 0, 4000])
    #expect(d.spent(on: now + 86_400, Parser.calendar) == 0); #expect(d.month(of: now, Parser.calendar) == 6000)
}

@Test func walletsCountOnceWithTheirTopUps() {
    var l = Ledger(); l.onlyMyBanks = true
    let load = "INR 200 loaded to your YES BANK prepaid card on RIDER MOBILITY Pvt Ltd Wallet. If not done by you, SMS 9200000000."
    l.ingest(sms("Your SB A/c X4321 is debited INR 200.00 On 26-DEC-2026 by UPI/DR/634512345671/RIDER MOBILITY Clear bal INR 900.00.", "BCCBNK-S"))
    l.ingest(sms(load, "YESBNK-S", at: now + 60))
    l.ingest(sms("INR 20 debited from your YES BANK prepaid card on RIDER ACCOUNT Bal: INR 180.0. Not you, SMS 9200000000", "YESBNK-S", at: now + 3600))
    l.ingest(sms("Your Apay Wallet balance is debited for INR 99.00. UTR Number is 634512345672. If not you? call 911234567890 - SMS via JUSPAY", "JUSPAY-S", at: now + 4000))
    l.ingest(sms("Payment of Rs 150.00 using Apay Balance successful at merchant. Updated Balance is Rs 9.50 - SMS by JUSPAY", "JUSPAY-S", at: now + 5000))
    l.ingest(sms("Payment of Rs 80.00 using Apay balance is successful at SWIGGY. Your balance is Rs 9.50. If not you? call 91123456789 - SMS via Pine Labs", "QCAMZN-S", at: now + 6000))
    l.ingest(sms("Rs.50.5 has been debited from your MobiKwik wallet. Available balance: Rs.9.50. Not you? Please report on help@mobikwik.com -MobiKwik", "MOBIKW-S", at: now + 7000))
    #expect(spent(l) == 2000 + 9900 + 15000 + 8000 + 5050)
    #expect(l.txns.prefix(2).allSatisfy { $0.kind == .transfer && $0.review == nil })
    #expect(l.accounts.map(\.name) == ["BCCB", "Yes Bank prepaid card", "Amazon Pay wallet", "MobiKwik wallet"])
    #expect(l.txns.suffix(4).map(\.merchant) == ["Amazon Pay wallet", "Amazon Pay wallet", "Swiggy", "MobiKwik wallet"])
    #expect(l.txns[4].balanceAfter == 950); #expect(l.txns[6].balanceAfter == 950)
    // The same senders on other subjects, and wallet bait from strangers.
    for (text, who) in [("Dear Customer, a limit of Rs. 4,000 is ready for you. A UPI PIN is used for payments, YES BANK", "YESBNK-S"), ("Dear Customer, Rs.25,000 has been credited to your Wallet A/c http://x1.in/a", "GMSCLK-S"),
                        ("Load wallet via credit card at 1.99%* fee and get Rs.50 cashback -MobiKwik", "MOBIKW-S")] {
        let got = l.ingest(sms(text, who, at: now + 8000)); if case .ignored = got {} else { Issue.record("\(who): \(got)") }
    }
}

private func bccb(_ name: String, _ n: Int, _ rupees: String = "20.00", at: Date = now) -> RawAlert {
    sms("Your SB A/c X4321 is debited INR \(rupees) On 26-DEC-2026 by UPI/DR/6345\(10_000_000 + n)/\(name). Clear bal INR 900.00.", "BCCBNK-S", at: at)
}

@Test func manyPeopleSortedAtOnceAndTakenBack() {
    var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("RAMESH", 1), bccb("RAMESH", 2, "35.00"), bccb("SUNITA", 3), bccb("KIRANR", 4)])
    let own = l.txns.first { $0.merchantKey == "kiranr" }!.id
    l.setCategory(.food, for: own)
    l.sort(["ramesh", "sunita"], as: .people)
    #expect(l.txns.count { $0.category == .people && $0.review == nil } == 3)
    #expect(l.txns.first { $0.id == own }?.category == .food)
    // The answer also covers the next payment, and survives being saved and read again.
    l.ingest(bccb("RAMESH", 5)); #expect(l.txns.last?.category == .people)
    let saved = try! JSONDecoder().decode(Ledger.self, from: JSONEncoder().encode(l))
    #expect(saved.rules == l.rules)
    l.unsort(["ramesh", "sunita"])
    #expect(l.txns.count { $0.category == .other && $0.review == .category } == 4)
    #expect(l.rules.keys.sorted() == ["kiranr"]); #expect(l.txns.first { $0.id == own }?.category == .food)
}

@Test func cutNamesPointToShopsWeKnow() {
    let l = Ledger()
    #expect(l.look("blinki") == .shop(.groceries, name: "Blinkit"))
    #expect(l.look("pharma") == .shop(.health, name: nil))
    // Reliance is a grocer, a phone company and an electronics shop.
    #expect(l.look("relian") == nil)
    // Long enough to be the whole name, too short to mean anything, and a person.
    for key in ["blinkit stores", "bli", "ramesh", ""] { #expect(l.look(key) == nil, "\(key)") }
}

@Test func guessesAreKeptButNeverSortAnything() throws {
    var l = Ledger(); l.onlyMyBanks = true
    l.ingest(bccb("RAMESH", 1)); l.ingest(bccb("BLINKI", 2))
    l.remember(["ramesh": .person, "blinki": .person])
    #expect(l.txns.allSatisfy { $0.category == .other && $0.review == .category })
    let saved = try JSONDecoder().decode(Ledger.self, from: JSONEncoder().encode(l))
    #expect(saved.look("ramesh") == .person); #expect(saved.look("blinki") == .shop(.groceries, name: "Blinkit"))
    // A file from before this existed, or with guesses this version cannot read, still opens.
    var old = try JSONSerialization.jsonObject(with: JSONEncoder().encode(l)) as! [String: Any]
    old["looks"] = ["ramesh": ["alien": [:]]]
    #expect(try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: old)).txns.count == 2)
    old["looks"] = nil
    #expect(try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: old)).look("ramesh") == nil)
}

@Test func habitsJogTheMemory() {
    func paid(_ rows: [(String, Int)]) -> [Txn] {
        var l = Ledger(); l.onlyMyBanks = true
        let day = Parser.calendar.startOfDay(for: now)
        _ = l.ingest(rows.enumerated().map { i, r in bccb("RAJUTE", i, r.0, at: day.addingTimeInterval(Double(r.1 * 3600 - i * 86_400))) })
        return l.txns
    }
    let tea = Habit(paid([("20.00", 13), ("20.00", 14), ("25.00", 13), ("300.00", 20)]), Parser.calendar)
    #expect(tea?.usual == 2500); #expect(tea?.part == .afternoon)
    #expect(Habit(paid([("20.00", 13), ("20.00", 13)]), Parser.calendar) == nil)
    #expect(Habit(paid([("20.00", 8), ("500.00", 14), ("9000.00", 20)]), Parser.calendar) == nil)
}

@Test func whatIsLeftForToday() throws {
    let cal = Parser.calendar, day = 86_400.0
    #expect(cal.component(.day, from: now) == 26)
    var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("RENTAL", 1, "18000.00", at: now - 10 * day), bccb("KIRANA", 2, "600.00", at: now - 9 * day), bccb("RAJUTE", 3, "50.00")])
    #expect(l.daily(now: now, cal).allowance(on: now, cal) == nil)

    // Rent is left out: 3,000 less 600 is 2,400 for the 26th to the 31st.
    l.budget = Budget(limit: 300_000, big: 200_000)
    let a = try #require(l.daily(now: now, cal).allowance(on: now, cal))
    #expect(a.share == 40_000); #expect(a.left == 35_000); #expect(a.monthLeft == 235_000)
    // The widget shows midnight from the same file: what was not spent is shared out again, and a new month starts full.
    #expect(l.daily(now: now, cal).allowance(on: now + day, cal)?.left == 47_000)
    #expect(l.daily(now: now, cal).allowance(on: now + 6 * day, cal)?.left == 9_600)

    // Over for today, but not for the month: tomorrow pays for it.
    l.ingest(bccb("DINNER", 4, "450.00", at: now + 60))
    let over = try #require(l.daily(now: now, cal).allowance(on: now, cal))
    #expect(over.left == -10_000); #expect(over.monthLeft == 190_000)
    #expect(l.daily(now: now, cal).allowance(on: now + day, cal)?.share == 38_000)

    // Limit passed: nothing left, never a negative share.
    l.budget = Budget(limit: 50_000, big: 200_000)
    let gone = try #require(l.daily(now: now, cal).allowance(on: now, cal))
    #expect(gone.share == 0); #expect(gone.left == -50_000); #expect(gone.monthLeft == -60_000)
    // Counting everything lets the rent in.
    l.budget = Budget(limit: 3_000_000, big: nil)
    #expect(l.daily(now: now, cal).allowance(on: now, cal)?.monthLeft == 1_090_000)
}

@Test func theLimitIsKept() throws {
    var l = Ledger(); l.onlyMyBanks = true
    l.ingest(bccb("RAJUTE", 1)); l.budget = Budget(limit: 300_000, big: 200_000)
    #expect(try JSONDecoder().decode(Ledger.self, from: JSONEncoder().encode(l)).budget == l.budget)
    // Erased and brought back, unless a new one was set since.
    var fresh = Ledger(); fresh.onlyMyBanks = true; fresh.bringBack(l); #expect(fresh.budget == l.budget)
    var newer = Ledger(); newer.budget = Budget(limit: 100, big: nil); newer.bringBack(l); #expect(newer.budget?.limit == 100)
    // A widget file from before limits existed still opens.
    let old = try JSONDecoder().decode(DailySpend.self, from: Data(#"{"days":[{"date":0,"paise":500}]}"#.utf8))
    #expect(old.days.count == 1 && old.allowance(on: now) == nil)
}

@Test func aSuggestedLimitIgnoresRentAndThisMonth() {
    let day = 86_400.0; var l = Ledger(); l.onlyMyBanks = true
    #expect(l.usualMonth(for: Budget(limit: 0, big: 200_000), now: now, Parser.calendar) == nil)
    _ = l.ingest([bccb("RENTAL", 1, "18000.00", at: now - 35 * day), bccb("KIRANA", 2, "900.00", at: now - 36 * day), bccb("KIRANA", 3, "500.00", at: now - 66 * day),
                  bccb("KIRANA", 4, "700.00", at: now - 97 * day), bccb("KIRANA", 5, "1999.00")])
    #expect(l.usualMonth(for: Budget(limit: 0, big: 200_000), now: now, Parser.calendar) == 70_000)
}

private func received(_ name: String, _ n: Int, _ rupees: String, at: Date = now) -> RawAlert {
    sms("Your SB A/c X4321 is credited \(rupees) INR On 26/12/2026 by UPI/CR/6346\(10_000_000 + n)/\(name) Clear bal 24750.50 INR.", "BCCBNK-S", at: at)
}

@Test func aFriendsShareComesOffTheBill() throws {
    let cal = Parser.calendar, day = 86_400.0; var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("HOTELS", 1, "900.00", at: now - 2 * day), bccb("KIRANA", 2, "700.00", at: now - day), received("RAHULK", 3, "300"), received("SNEHAP", 4, "299", at: now + 60)])
    l.budget = Budget(limit: 300_000, big: 200_000)
    let (dinner, rahul, sneha) = (l.txns[0].id, l.txns[2].id, l.txns[3].id)
    // Nobody is asked: a third of the dinner is a better guess than the newest payment.
    #expect(l.txn(rahul)?.matched == true); #expect(l.txn(rahul)?.linkedID == dinner); #expect(l.txn(sneha)?.linkedID == dinner)
    #expect(l.payments(sharedBy: rahul).map(\.id) == [dinner, l.txns[1].id])
    #expect(l.txn(dinner)?.spent == 30_100); #expect(l.txn(rahul)?.spent == 0); #expect(l.paybacks(now: now + 90).isEmpty)
    let a = try #require(l.daily(now: now, cal).allowance(on: now, cal))
    #expect(a.monthLeft == 199_900); #expect(a.spent == 0)

    // Kept when the texts are read again, once each.
    var saved = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(l)) as? [String: Any]); saved["readBy"] = nil
    var again = try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: saved)); again.onlyMyBanks = true
    let changed = again.reread(); #expect(changed)
    #expect(again.txns.map(\.spent) == [30_100, 70_000, 0, 0]); #expect(again.txns[2].linkedID == again.txns[0].id)

    // Changing your mind puts the bill back.
    l.setKind(.income, for: rahul); #expect(l.txn(dinner)?.spent == 60_100); #expect(l.txn(rahul)?.matched == nil)
    l.payBack(rahul, for: dinner); l.payBack(rahul, for: dinner); #expect(l.txn(dinner)?.spent == 30_100)
    l.delete(rahul); #expect(l.txn(dinner)?.spent == 60_100)
}

@Test func aBigBillCountsForMyPartOnly() {
    let cal = Parser.calendar, day = 86_400.0; var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("HOTELS", 1, "3000.00", at: now - 2 * day), received("RAHULK", 2, "1000"), received("SNEHAP", 3, "1000", at: now + 60)])
    l.budget = Budget(limit: 500_000, big: 200_000)
    func left() -> Int64? { l.daily(now: now, cal).allowance(on: now, cal)?.monthLeft }
    // Both matched by themselves, and my third counts.
    #expect(left() == 400_000)
    // Left out while most of it is mine, so money back for it must not raise the limit.
    l.setKind(.income, for: l.txns[2].id); #expect(left() == 500_000)
}

@Test func moneyBackBelongsToTheMonthOfTheBill() {
    let cal = Parser.calendar, day = 86_400.0; var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("HOTELS", 1, "900.00", at: now - 28 * day), bccb("KIRANA", 2, "100.00"), received("RAHULK", 3, "450", at: now + 60), received("SALARY", 4, "50000", at: now + 90)])
    l.budget = Budget(limit: 300_000, big: 200_000)
    func left() -> Int64? { l.daily(now: now, cal).allowance(on: now, cal)?.monthLeft }
    // Too long ago to guess the bill, so it comes off the day it arrived. Nothing the size of a salary was paid, so that is never asked about.
    #expect(l.txns[2].matched == true && l.txns[2].linkedID == nil); #expect(left() == 335_000)
    #expect(l.paybacks(now: now + 120).isEmpty); #expect(l.txns[3].kind == .income)
    l.payBack(l.txns[2].id, for: l.txns[0].id)
    #expect(left() == 290_000); #expect(l.txns[0].spent == 45_000)
    // Not tied to one bill, it comes off the day it arrived.
    l.payBack(l.txns[2].id, for: nil); #expect(left() == 335_000); #expect(l.txns[0].spent == 90_000)
}

@Test func aShareOfACashBillSurvivesReadingAgain() throws {
    var l = Ledger(); l.onlyMyBanks = true
    let cash = l.add(manual: 80_000, merchant: "Dinner", category: .food, date: now - 3600)
    l.ingest(received("RAHULK", 1, "400")); l.payBack(l.txns[1].id, for: cash)
    #expect(l.txn(cash)?.spent == 40_000)
    var saved = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(l)) as? [String: Any]); saved["readBy"] = nil
    var again = try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: saved)); again.onlyMyBanks = true
    let changed = again.reread(); #expect(changed); #expect(again.txn(cash)?.spent == 40_000)
}

@Test func aLimitOnOneAccount() throws {
    let cal = Parser.calendar; var l = Ledger(); l.onlyMyBanks = true
    let icici = sms("ICICI Bank Acct XX107 debited for Rs 700.00 on 26-Dec-26; MEERA STORES credited. UPI:634512345672.", "JD-ICICIT-S", at: now - 60)
    _ = l.ingest([bccb("KIRANA", 1, "200.00", at: now - 3600), icici, bccb("KIRANA", 2, "300.00", at: now - 40 * 86_400)])
    _ = l.add(manual: 5_000, merchant: "Auto", category: .travel, date: now)
    let mine = try #require(l.accounts.first { $0.bank == "BCCB" }).id, other = try #require(l.accounts.first { $0.bank != "BCCB" }).id
    func left(_ l: Ledger) -> Int64? { l.daily(now: now, cal).allowance(on: now, cal)?.monthLeft }

    l.budget = Budget(limit: 300_000, big: 200_000); #expect(left(l) == 205_000)
    l.budget?.account = mine; #expect(left(l) == 280_000)
    #expect(l.usualMonth(for: l.budget!, now: now, cal) == 30_000)
    // The day's total still shows every account.
    #expect(l.daily(now: now, cal).spent(on: now, cal) == 95_000)
    // A share of a BCCB bill lowers it even when the money lands in ICICI.
    l.ingest(sms("Dear Customer, Acct XX107 is credited with Rs 100.00 on 26-Dec-26 from RAHUL K. UPI:634512345999-ICICI Bank.", "JD-ICICIT-S", at: now + 60))
    let share = try #require(l.txns.last); #expect(share.accountID == other && share.direction == .credit)
    let bill = try #require(l.txns.first { $0.amount == 20_000 }).id
    l.payBack(share.id, for: nil); #expect(left(l) == 280_000)
    l.payBack(share.id, for: bill); #expect(left(l) == 290_000)

    // Kept through saving, reading the texts again, and an erase that is undone.
    var saved = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(l)) as? [String: Any]); saved["readBy"] = nil
    var again = try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: saved)); again.onlyMyBanks = true
    let changed = again.reread(); #expect(changed); #expect(left(again) == 290_000)
    var fresh = Ledger(); fresh.onlyMyBanks = true; fresh.ingest(bccb("KIRANA", 9, "50.00", at: now + 120))
    let renewed = try #require(fresh.accounts.first).id; #expect(renewed != mine)
    fresh.budget = Budget(limit: 100_000, big: nil, account: renewed); fresh.bringBack(l)
    #expect(fresh.budget == Budget(limit: 100_000, big: nil, account: mine)); #expect(left(fresh) == 85_000)

    // Two accounts made one: the limit follows.
    l.mergeAccount(mine, into: other); #expect(l.budget?.account == other)
}

@Test func onlyMoneyFromPeopleIsTakenForAShare() throws {
    var l = Ledger(); l.onlyMyBanks = true
    func other(_ how: String, _ rupees: String, _ sec: Double) -> RawAlert { sms("Your SB A/c X4321 is credited \(rupees) INR On 26/12/2026 by \(how) Clear bal 24750.50 INR.", "BCCBNK-S", at: now + sec) }
    _ = l.ingest([bccb("HOTELS", 1, "9000.00", at: now - 3600), other("INTEREST PAID", "90", 1), other("CHQ No:123456-MEERA TRADERS.", "900", 2), other("NEFT-ACME PVT LTD", "1000", 3),
                  received("RAHULK", 5, "4500", at: now + 4), received("RAHULK", 6, "100", at: now + 5)])
    #expect(l.txns.map(\.kind) == [.spending, .income, .income, .income, .income, .refund])
    // Large money from a person is asked about, never assumed.
    #expect(l.paybacks(now: now + 60).map(\.amount) == [450_000])

    // One "no" is enough for that sender, for later money and when the texts are read again.
    l.setKind(.income, for: l.txns[5].id); l.ingest(received("RAHULK", 7, "300", at: now + 6)); l.ingest(received("SNEHAP", 8, "300", at: now + 7))
    #expect(l.txns[6].kind == .income); #expect(l.txns[7].matched == true); #expect(l.paybacks(now: now + 60).isEmpty)
    var saved = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(l)) as? [String: Any]); saved["readBy"] = nil
    var again = try JSONDecoder().decode(Ledger.self, from: JSONSerialization.data(withJSONObject: saved)); again.onlyMyBanks = true
    let changed = again.reread(); #expect(changed)
    #expect(again.txns.map(\.kind) == l.txns.map(\.kind)); #expect(again.txns.map(\.spent) == l.txns.map(\.spent))
}

@Test func aMatchedShareCanTurnOutToBeMyOwnTransfer() throws {
    var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("KIRANA", 1, "1000.00", at: now - 3600), received("MEERAK", 2, "500")])
    #expect(l.txns[1].matched == true); #expect(l.txns[0].spent == 50_000)
    // The other bank's text comes late.
    l.ingest(sms("ICICI Bank Acct XX107 debited for Rs 500.00 on 26-Dec-26; MEERA K credited. UPI:634610000002.", "JD-ICICIT-S", at: now + 30))
    #expect(l.txns.map(\.kind) == [.spending, .transfer, .transfer]); #expect(l.txns.map(\.spent) == [100_000, 0, 0]); #expect(l.txns[1].matched == nil)
}

@Test func aBillForTwoTakesMoneyFromOneFriend() {
    var l = Ledger(); l.onlyMyBanks = true
    _ = l.ingest([bccb("HOTELS", 1, "900.00", at: now - 7200), bccb("KIRANA", 2, "600.00", at: now - 3600), received("RAHULK", 3, "300"), received("SNEHAP", 4, "300", at: now + 60)])
    // Half of the newer bill, then a third of the older one, because half of the first is mine.
    #expect(l.txns.map(\.spent) == [60_000, 30_000, 0, 0])
}
