import Foundation

/// Invented bank messages, sent through the real parser so the sample shows what an import looks like.
public enum SampleData {
    public static func alerts(endingAt end: Date = .now) -> [RawAlert] {
        var seed: UInt64 = 42
        func roll(_ n: Int) -> Int { seed = seed &* 6_364_136_223_846_793_005 &+ 1; return Int((seed >> 33) % UInt64(n)) }
        var out: [RawAlert] = [], ref = 640_000_000_000, balance = 84_210_50
        let cal = Parser.calendar, today = cal.startOfDay(for: end)
        let day = Date.FormatStyle(date: .omitted, time: .omitted, locale: Locale(identifier: "en_IN"), timeZone: Parser.india)
            .day(.twoDigits).month(.abbreviated).year(.twoDigits)

        /// `move` is what the HDFC balance changes by; the text is written once the day is in order.
        var day0: [(at: Date, sender: String, move: Int, text: (String) -> String)] = []
        func add(_ text: @escaping @autoclosure () -> String, _ sender: String, _ at: Date) { day0.append((at, sender, 0, { _ in text() })) }
        func hdfc(_ move: Int, _ at: Date, _ text: @escaping (String) -> String) { day0.append((at, "AD-HDFCBK-S", move, text)) }
        func rs(_ paise: Int) -> String { String(Money.text(Int64(paise), paiseAlways: true).dropFirst()) }

        let daily = [("SWIGGY", 18000, 52000), ("RAJU TEA STALL", 2000, 4000), ("UBER", 9000, 38000), ("BLINKIT", 14000, 90000), ("NAMMA YATRI", 6000, 21000),
                     ("ZOMATO", 21000, 64000), ("BMRC METRO", 3000, 6000), ("SHREE GANESH STORES", 4000, 32000), ("THIRD WAVE COFFEE", 22000, 41000), ("suresh.patil@ybl", 10000, 30000)]
        let cards = [("AMAZON", 49900, 320000), ("MYNTRA", 89900, 260000), ("BLUE TOKAI", 26000, 58000), ("DECATHLON", 69900, 240000), ("BOOKMYSHOW", 38000, 96000), ("APOLLO PHARMACY", 18000, 142000)]

        for back in stride(from: 85, through: 0, by: -1) {
            let d = cal.date(byAdding: .day, value: -back, to: today)!
            func at(_ h: Int, _ m: Int) -> Date { d.addingTimeInterval(Double(h * 3600 + m * 60)) }
            let on = d.formatted(day).replacingOccurrences(of: " ", with: "-"), dom = cal.component(.day, from: d)

            if dom == 1 {
                hdfc(142_500_00, at(9, 4)) { "Update! INR 1,42,500.00 deposited in HDFC Bank A/c XX4819 on \(on) for NEFT Cr-CITI0000004-ACME TECHNOLOGIES PVT LTD-SALARY.Avl bal INR \($0)" }
            }
            if dom == 3 {
                ref += 1; let r = ref
                hdfc(-32_000_00, at(10, 12)) { "Rs.32000.00 debited from HDFC Bank A/C *4819 on \(on) towards HOUSE RENT. UPI Ref \(r). Avl bal Rs.\($0)" }
            }
            if dom == 5 {
                ref += 1; let r = ref
                hdfc(-15_000_00, at(20, 1)) { _ in "Sent Rs.15000.00\nFrom HDFC Bank A/C *4819\nTo SELF\nOn \(on)\nRef \(r)" }
                add("Dear SBI User, your A/c X1234-credited by Rs.15000 on \(on) transfer from SELF Ref No \(r) -SBI", "VK-SBIUPI-S", at(20, 1).addingTimeInterval(12))
            }
            if dom == 7 {
                ref += 1; let r = ref
                add("Dear UPI user A/C X1234 debited by 5000.0 on date \(on) trf to GROWW MUTUAL FUND Refno \(r). -SBI", "VK-SBIUPI-S", at(7, 30))
            }
            if dom == 12 {
                ref += 1; let r = ref
                add("ICICI Bank Acct XX107 debited for Rs 1,199.00 on \(on); AIRTEL credited. UPI:\(r).", "JD-ICICIT-S", at(11, 40))
                add("INR 649.00 spent using ICICI Bank Card XX9005 on \(on) on NETFLIX. Avl Limit: INR 2,14,000.00", "JD-ICICIT-S", at(6, 2))
            }
            for _ in 0..<(1 + roll(3)) {
                let (who, low, high) = daily[roll(daily.count)]
                let amount = (low + roll(high - low)) / 100 * 100, t = at(8 + roll(14), roll(60))
                ref += 1; let r = ref
                hdfc(-amount, t) { "Sent Rs.\(rs(amount))\nFrom HDFC Bank A/C *4819\nTo \(who)\nOn \(on)\nRef \(r)\nBal Rs.\($0)" }
            }
            if roll(4) == 0 {
                let (who, low, high) = cards[roll(cards.count)]
                let price = rs((low + roll(high - low)) / 100 * 100)
                add("INR \(price) spent using ICICI Bank Credit Card XX9005 on \(on) on \(who). Avl Limit: INR 2,14,000.00", "JD-ICICIT-S", at(12 + roll(9), roll(60)))
            }
            if back == 2 {
                for m in [10, 13] { hdfc(-4000, at(16, m)) { _ in "Rs.40.00 debited from HDFC Bank A/C *4819 to RAJU TEA STALL" } }
            }
            if back == 4 { add("USD 20.00 spent using ICICI Bank Credit Card XX9005 on \(on) at GITHUB. Avl Limit: INR 2,14,000.00", "JD-ICICIT-S", at(22, 5)) }
            if back == 6 { add("Refund of Rs.899.00 from MYNTRA credited to ICICI Bank Credit Card XX9005 on \(on)", "JD-ICICIT-S", at(13, 0)) }

            for e in day0.sorted(by: { $0.at < $1.at }) where e.at <= end {
                balance += e.move
                out.append(RawAlert(id: "sample-\(out.count)", text: e.text(rs(balance)), sender: e.sender, receivedAt: e.at, origin: .imported))
            }
            day0 = []
            // One payment whose message "went missing", to show how Paisa notices.
            if back == 15 { balance -= 450_00 }
        }
        return out
    }
}
