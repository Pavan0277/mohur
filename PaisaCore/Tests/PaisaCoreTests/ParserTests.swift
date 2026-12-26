import Foundation
import Testing
@testable import PaisaCore

/// 26 Dec 2026, 18:00 IST. Every message below is invented; only the wording follows real bank templates.
let now = Parser.calendar.date(from: DateComponents(year: 2026, month: 12, day: 26, hour: 18))!

func sms(_ text: String, _ sender: String? = nil, at: Date = now, id: String? = nil, _ channel: Channel = .sms, _ origin: Origin = .live) -> RawAlert {
    RawAlert(id: id, text: text, sender: sender, receivedAt: at, channel: channel, origin: origin)
}
func parsed(_ text: String, _ sender: String? = nil, _ channel: Channel = .sms) throws -> Parsed {
    guard case .money(let p) = Parser.parse(sms(text, sender, channel)) else {
        Issue.record("Not read as money: \(text) -> \(Parser.parse(sms(text, sender, channel)))"); throw CancellationError()
    }
    return p
}

struct Case: Sendable, CustomTestStringConvertible {
    let name: String, sender: String?, text: String
    let amount: Int64, dir: Direction
    var bank: String?, tail: String?, merchant: String?, ref: String?, balance: Int64?
    var testDescription: String { name }
}

let cases: [Case] = [
    .init(name: "HDFC UPI sent", sender: "AD-HDFCBK-S", text: "Sent Rs.250.00\nFrom HDFC Bank A/C *4819\nTo SWIGGY\nOn 26/12/26\nRef 634512345678\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808",
          amount: 25000, dir: .debit, bank: "HDFC Bank", tail: "4819", merchant: "Swiggy", ref: "634512345678"),
    .init(name: "HDFC card", sender: "VM-HDFCBK-S", text: "Spent Rs.650 On HDFC Bank Card 8214 At BLUE TOKAI On 2026-12-26:14:32:10.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 8214 to 7308080808",
          amount: 65000, dir: .debit, bank: "HDFC Bank", tail: "8214", merchant: "Blue Tokai"),
    .init(name: "HDFC credit VPA", sender: "AD-HDFCBK-S", text: "Credit Alert!\nRs.600.00 credited to HDFC Bank A/c XX4819 on 26-12-26 from VPA rahul.kumar@okicici (UPI 634512345679)",
          amount: 60000, dir: .credit, bank: "HDFC Bank", tail: "4819", ref: "634512345679"),
    .init(name: "SBI UPI, no currency symbol", sender: "VK-SBIUPI-S", text: "Dear UPI user A/C X1234 debited by 120.0 on date 26Dec26 trf to RAJU TEA STALL Refno 634512345680. If not u? call 1800111109. -SBI",
          amount: 12000, dir: .debit, bank: "SBI", tail: "1234", merchant: "Raju Tea Stall", ref: "634512345680"),
    .init(name: "SBI credit", sender: "VK-SBIUPI-S", text: "Dear SBI User, your A/c X1234-credited by Rs.10000 on 26Dec26 transfer from PRIYA SHARMA Ref No 634512345681 -SBI",
          amount: 1000000, dir: .credit, bank: "SBI", tail: "1234", merchant: "Priya Sharma", ref: "634512345681"),
    .init(name: "ICICI dual verb, 3-digit tail", sender: "JD-ICICIT-S", text: "ICICI Bank Acct XX107 debited for Rs 1,199.00 on 26-Dec-26; AIRTEL credited. UPI:634512345682. Call 18002662 for dispute. SMS BLOCK 107 to 9215676766.",
          amount: 119900, dir: .debit, bank: "ICICI Bank", tail: "107", merchant: "Airtel", ref: "634512345682"),
    .init(name: "ICICI card", sender: "JD-ICICIT-S", text: "INR 1,25,000.50 spent using ICICI Bank Card XX9005 on 26-Dec-26 on CROMA. Avl Limit: INR 2,14,000.00. If not you, call 1800 2662/SMS BLOCK 9005 to 9215676766.",
          amount: 12500050, dir: .debit, bank: "ICICI Bank", tail: "9005", merchant: "Croma"),
    .init(name: "Axis", sender: "AX-AXISBK-S", text: "INR 385.00 debited\nA/c no. XX7788\n26-12-26, 13:05:22\nUPI/P2M/634512345683/ZOMATO\nNot you? SMS BLOCKUPI Cust ID to 919951860002\nAxis Bank",
          amount: 38500, dir: .debit, bank: "Axis Bank", tail: "7788", ref: "634512345683"),
    .init(name: "Kotak sent", sender: "VM-KOTAKB-S", text: "Sent Rs.799.00 from Kotak Bank AC X5521 to netflix@icici on 26-12-26.UPI Ref 634512345684. Not you, https://kotak.com/fraud",
          amount: 79900, dir: .debit, bank: "Kotak", tail: "5521", ref: "634512345684"),
    .init(name: "Kotak received", sender: "VM-KOTAKB-S", text: "Received Rs.500.00 in your Kotak Bank AC X5521 from anil@ybl on 26-12-26.UPI Ref:634512345685.",
          amount: 50000, dir: .credit, bank: "Kotak", tail: "5521", ref: "634512345685"),
    .init(name: "Balance before amount", sender: "CP-CANBNK-S", text: "Avl Bal Rs 9,000.00. An amount of INR 450.00 has been DEBITED to your account XXX901 on 26/12/2026 towards UBER. - Canara Bank",
          amount: 45000, dir: .debit, bank: "Canara Bank", tail: "901", merchant: "Uber", balance: 900000),
    .init(name: "Balance after amount", sender: "AD-BOBTXN-S", text: "Rs.75.00 Dr. from A/C XXXXXX3344 and debited to metro@sbi. Ref:634512345686. AvlBal:Rs1204.50(2026:12:26 09:10:11). Not you? Call 18005700-BOB",
          amount: 7500, dir: .debit, bank: "Bank of Baroda", tail: "3344", ref: "634512345686"),
    .init(name: "Salary NEFT", sender: "AD-HDFCBK-S", text: "Update! INR 1,42,500.00 deposited in HDFC Bank A/c XX4819 on 26-DEC-26 for NEFT Cr-CITI0000004-ACME TECHNOLOGIES PVT LTD-SALARY.Avl bal INR 1,60,210.25. Cheque deposits in A/C are subject to clearing",
          amount: 14250000, dir: .credit, bank: "HDFC Bank", tail: "4819", merchant: "Acme Technologies Pvt Ltd", balance: 16021025),
    .init(name: "ATM", sender: "AD-HDFCBK-S", text: "Withdrawn Rs.2000 From HDFC Bank Card x8214 At KORAMANGALA ATM On 2026-12-26:11:02:33 Bal Rs.18200.75 Not You? Call 18002586161",
          amount: 200000, dir: .debit, bank: "HDFC Bank", tail: "8214", balance: 1820075),
    .init(name: "Refund with debit words in it", sender: "AD-HDFCBK-S", text: "Refund of Rs. 799.00 for your payment to AMAZON has been credited to your HDFC Bank A/c XX4819 on 26-12-26.",
          amount: 79900, dir: .credit, bank: "HDFC Bank", tail: "4819"),
    .init(name: "Available credit limit is not a credit", sender: "VM-HSBCIN-S", text: "HSBC: Your Credit Card ending 6612 has been used for INR 2,340.00 at DECATHLON on 26-12-26. Available credit limit INR 1,00,000.00",
          amount: 234000, dir: .debit, bank: "HSBC", tail: "6612", merchant: "Decathlon"),
    .init(name: "Debit card and account in one SMS", sender: "VK-CBSSBI-S", text: "Dear Customer, transaction of Rs.540.00 at DMART using SBI Debit Card X9911 linked to A/c X1234 on 26Dec26. Ref 634512345687",
          amount: 54000, dir: .debit, bank: "SBI", tail: "9911", ref: "634512345687"),
    .init(name: "NEFT reference is not 12 digits", sender: "AD-AXISBK-S", text: "INR 25,000.00 debited from A/c no. XX7788 on 26-12-26 for NEFT to LANDLORD. UTR AXISN62636012345. Axis Bank",
          amount: 2500000, dir: .debit, bank: "Axis Bank", tail: "7788", merchant: "Landlord", ref: "AXISN62636012345"),
]

@Test(arguments: cases) func readsBankMessage(_ c: Case) throws {
    let p = try parsed(c.text, c.sender)
    #expect(p.amount == c.amount)
    #expect(p.currency == "INR")
    #expect(p.direction == c.dir)
    if let b = c.bank { #expect(p.bank == b) }
    if let t = c.tail { #expect(p.hint?.tail == t) }
    if let m = c.merchant { #expect(p.merchant == m) }
    if let r = c.ref { #expect(p.reference == r) }
    if let b = c.balance { #expect(p.balance == b) }
}

@Test(arguments: [
    ("481920 is the OTP for your transaction of Rs 500.00 at AMAZON on HDFC Bank Card ending 8214. Do not share it.", IgnoreReason.otp),
    ("Your OTP is 48213. Never share it with anyone.", .otp),
    ("OTP is 552211 for payment of INR 1,299 to FLIPKART. Valid for 10 mins. -ICICI Bank", .otp),
    ("Your A/c XX1234 will be debited with Rs. 649.00 on 30-12-26 towards NETFLIX mandate. -HDFC Bank", .notYet),
    ("Your UPI mandate for Rs.199 towards SPOTIFY is successfully created. -HDFC Bank", .notYet),
    ("Your UPI payment of Rs.500 to RAHUL from A/c XX4819 has failed. Any amount deducted will be reversed. -HDFC Bank", .failed),
    ("Txn of Rs 2,000 on your ICICI Bank Card XX9005 declined due to insufficient balance.", .failed),
    ("RAHUL has requested money from you on Google Pay. On approving, Rs 500 will be debited from your A/c.", .request),
    ("Your HDFC Bank Credit Card XX8214 statement is generated. Total due: Rs.12,400. Min due: Rs.620. Due on 05-01-27", .bill),
    ("Pre-approved loan of Rs 5,00,000 waiting for you! Apply now. T&C", .promo),
    ("Recharge now with Rs 299 and get 2GB/day. Vi", .promo),
    ("Hey, dinner at 8?", .notMoney),
    ("Refund of Rs 500 initiated by MYNTRA. It will be credited to your account in 5-7 days.", .notYet),
])
func ignoresWhatIsNotAPayment(_ text: String, _ why: IgnoreReason) {
    // A due notice counts as either "bill" or "not yet"; both keep it out of the totals.
    let got = Parser.parse(sms(text, "AD-HDFCBK-S"))
    if why == .bill || why == .request { #expect(got == .ignored(why) || got == .ignored(.notYet)) } else { #expect(got == .ignored(why)) }
}

@Test func rejectsPersonalNumbersAndPromoHeaders() {
    let text = "Rs 9,000 credited to your A/c XX4819. HDFC Bank"
    #expect(Parser.parse(sms(text, "+919876543210")) == .ignored(.untrusted))
    #expect(Parser.parse(sms(text, "AD-HDFCBK-P")) == .ignored(.promo))
    #expect(Parser.parse(sms(text, "HDFCBK-P")) == .ignored(.promo))
}

@Test func foreignSpendKeepsItsCurrency() throws {
    let p = try parsed("USD 12.00 spent on ICICI Bank Card XX9005 on 26-Dec-26 at OPENAI. Avl Limit: INR 2,14,000.00", "JD-ICICIT-S")
    #expect(p.currency == "USD"); #expect(p.amount == 1200)
}

@Test func lateMessageKeepsItsRealDay() throws {
    var l = Ledger()
    l.ingest(sms("Rs.90.00 debited from A/c XX4819 on 24-12-26 to UBER. HDFC Bank", "AD-HDFCBK-S"))
    #expect(Parser.calendar.component(.day, from: l.txns[0].date) == 24)
}

@Test func otherChannels() throws {
    let push = try parsed("You paid ₹385 to Swiggy", "com.google.paisa", .notification)
    #expect(push.amount == 38500); #expect(push.merchant == "Swiggy"); #expect(push.bank == nil)
    let mail = try parsed("Dear Customer, Rs.20.00 has been debited from account 4819 to VPA rajutea@ybl RAJU TEA on 26-12-26. Your UPI transaction reference number is 634512345688.", "alerts@hdfcbank.net", .email)
    #expect(mail.bank == "HDFC Bank"); #expect(mail.hint?.tail == "4819"); #expect(mail.reference == "634512345688"); #expect(mail.vpa == "rajutea@ybl")
}

@Test func moneyIsExact() {
    #expect(Money.text(12500050) == "₹1,25,000.50")
    #expect(Money.text(100) == "₹1"); #expect(Money.text(-34050) == "−₹340.50")
    #expect(Money.text(1234567890) == "₹1,23,45,678.90")
    #expect(Money.paise(from: "1,250.5") == 125050); #expect(Money.paise(from: "abc") == nil); #expect(Money.paise(from: "") == nil)
}

/// A bank missing from the table, with the payee inside the UPI entry.
@Test(arguments: [
    ("Your SB A/c X4321 is debited INR 250.00 On 26-DEC-2026 by UPI/DR/634512345678/RAJU TEA STALL Clear bal INR 9,750.00.", Direction.debit, "Raju Tea Stall"),
    ("Your SB A/c X4321 is debited INR 250.00 On 26-DEC-2026 by UPI/DR/634512345678/R K. SHARMA/. Clear bal INR 9,750.00.", .debit, "R K. Sharma"),
    ("SB A/c X4321 debited INR 250.00 on 26-DEC-2026 by UPI/DR/634512345678/ZEPTO . Bal INR 9,750.00. If not you, call 18001234567", .debit, "Zepto"),
    ("Your SB A/c X4321 is credited INR 250.00 On 26-DEC-2026 by UPI/CR/634512345678/AXIS BANK LTD Clear bal INR 9,750.00.", .credit, "Axis Bank Ltd"),
    ("Your SB A/c X4321 is credited INR 250.00 On 26-DEC-2026 by NEFT ABCDN1234567-MEERA TRADERS Clear bal INR 9,750.00.", .credit, "Meera Traders"),
    ("Your SB A/c X4321 is debited INR 250.00 On 26-DEC-2026 by CASH DEP CHARGES-DEC Clear bal INR 9,750.00.", .debit, "Cash Dep Charges"),
])
func readsPayeeFromAnUnlistedBank(_ text: String, _ dir: Direction, _ payee: String) throws {
    #expect(try parsed(text, "XYZBnK-S").bank == "XYZBNK")
    let p = try parsed(text, "AD-XYZBNK-S")
    #expect(p.merchant == payee); #expect(p.direction == dir); #expect(p.amount == 25000); #expect(p.balance == 975000)
    #expect(p.bank == "XYZBNK"); #expect(p.hint?.tail == "4321")
}

@Test func starredCreditIsBait() {
    #expect(Parser.parse(sms("Dear Customer, Rs. 5000* Bonus Cash is credited to your Ac. X123 Claim: http://x1.example/a1", "AD-GAMEZZ-S")) == .ignored(.promo))
}

@Test func walletSpendIsNotItsBalance() throws {
    let p = try parsed("Your Foodie Wallet balance is debited for INR 20.00. UTR Number is 634512345678. If not you? call 911234567890 - SMS via FOODIE", "AD-FOODIE-S")
    #expect(p.balance == nil); #expect(p.amount == 2000); #expect(p.hint == .wallet); #expect(p.bank == "Foodie")
}

@Test func debitCardTextWithoutRs() throws {
    let p = try parsed("Amount of 499.50 is Debited to your A/c 4321 towards Debit Card transaction done at METRO MART", "BCCBNK-S")
    #expect(p.amount == 49950); #expect(p.direction == .debit); #expect(p.hint?.tail == "4321"); #expect(p.merchant == "Metro Mart"); #expect(p.bank == "BCCB")
}

@Test(arguments: ["CHQ No:123456-MEERA TRADERS.", "CLG/INWARD CHQ No:123456 M.."])
func chequeDepositWithAmountBeforeInr(_ entry: String) throws {
    let p = try parsed("Your SB A/c X4321 is credited 15000 INR On 26/12/2026 by \(entry) Clear bal 24750.50 INR.", "AD-BCCBNK-S")
    #expect(p.amount == 1500000); #expect(p.direction == .credit); #expect(p.balance == 2475050); #expect(p.merchant == "Cheque"); #expect(p.hint?.tail == "4321")
}
