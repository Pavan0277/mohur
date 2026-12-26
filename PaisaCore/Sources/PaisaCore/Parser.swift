import Foundation

public enum IgnoreReason: String, Codable, Sendable {
    case otp = "One-time password"
    case failed = "Payment did not go through"
    case notYet = "Not charged yet"
    case request = "Money request"
    case bill = "Bill or statement"
    case promo = "Promotion"
    case untrusted = "Sent from a personal number"
    case notMoney = "Not about money"
    case otherSender = "Not from one of your banks"
    case unknownAccount = "No account number of yours"
}

struct Parsed: Sendable, Equatable {
    var amount: Int64
    var currency = "INR"
    var direction: Direction
    var bank: String?
    var hint: AccountHint?
    /// A second number for the same account, e.g. a debit card and the account behind it.
    var alias: AccountHint?
    var isCreditCard = false
    var merchant: String?
    var vpa: String?
    var reference: String?
    var balance: Int64?
    var date: Date?
    var dateHasTime = false
    var isRefund = false
    var isCash = false
    var isCardBill = false
    var isWalletLoad = false
    /// Money put into a wallet or prepaid card, as told by the wallet.
    var isTopUp = false
}

enum ParseResult: Sendable, Equatable { case money(Parsed), ignored(IgnoreReason), unreadable }

enum Parser {
    static let india = TimeZone(identifier: "Asia/Kolkata")!
    static let calendar: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = india; return c }()

    // MARK: Patterns

    private static let personalSender = Rx(#"^\+?[\d\s\-]{10,16}$"#)
    private static let promoSender = Rx(#"^(?:[A-Z]{2}-)?[A-Z0-9]{3,9}-P$"#)

    private static let done = Rx(#"(?<!be )(?<!be auto-)(?<!be auto )\b(?:debited|credited|spent|sent|withdrawn|paid|received|deducted|transferred|deposited|loaded to your)\b|\bused (?:for|at)\b|\b(?:txn|transaction|purchase|payment|debit) of\b"#)
    private static let future = Rx(#"\b(?:will|shall|would|to) be (?:auto[- ]?)?(?:debited|deducted|credited|charged|processed|refunded)\b|\b(?:is|are) due\b|\bdue (?:on|date|by)\b|\bmandate\b.{0,60}\b(?:created|registered|set ?up|approved)\b"#)
    private static let otp = Rx(#"\b(?:otp|one[- ]time (?:password|pin|passcode)|verification code|passcode)\b[^.\n]{0,40}?\b\d{4,8}\b|\b\d{4,8}\b[^.\n]{0,30}\b(?:is|as)\b[^.\n]{0,40}\b(?:otp|one[- ]time|code)\b"#)
    private static let failed = Rx(#"\b(?:failed|declined|unsuccessful|rejected|could not be|was not|not (?:been )?(?:processed|completed|successful)|insufficient (?:funds|balance))\b"#)
    private static let request = Rx(#"\brequest(?:ed|ing|s)? (?:money|payment|rs|inr|₹)|\b(?:collect|payment|money) request\b|\bhas requested\b"#)
    private static let bill = Rx(#"\bstatement\b.{0,60}\b(?:generated|ready|is|for)\b|\btotal (?:amt |amount )?due\b|\bmin(?:imum)?\.? (?:amt |amount )?due\b"#)
    private static let promo = Rx(#"\bpre-?approved\b|\bapply now\b|\bloan\b|\beligible\b|\boffer\b|% off|\bwin\b|\bupgrade\b|\bup ?to (?:rs|inr|₹)|\bt&c\b|\brecharge (?:now|with)\b"#)

    /// "Rs.5000* credited, claim here": a bank never puts a star on money that really arrived.
    private static let starred = Rx(#"(?:₹|\brs\.?|\binr\.?)\s*[0-9][0-9,]*(?:\.[0-9]+)?\s?\*"#)

    private static let refundWord = Rx(#"\brefund(?:ed)?\b|\brevers(?:ed|al)\b|\bcashback\b"#)
    private static let creditDone = Rx(#"(?<!be )\b(?:credited|received|reversed|refunded|processed)\b"#)
    private static let cardBill = Rx(#"\bpayment\b.{0,70}\b(?:received|credited)\b.{0,70}\bcard\b|\breceived\b.{0,40}\bpayment\b.{0,60}\bcredit card\b"#)
    private static let verbs: [(Rx, Direction)] = [
        (Rx(#"\b(?:debited|withdrawn|spent|sent|paid|deducted|charged)\b|\bused (?:for|at)\b|\b(?:txn|transaction|purchase|payment|debit) (?:of|for)\b|\btransferred (?:from|to (?!your))|\bwithdrawal\b"#), .debit),
        (Rx(#"\b(?:credited|received|deposited|loaded)\b|\btransferred to your\b|\bdeposit of\b"#), .credit),
    ]
    private static let anyVerb = Rx(#"\b(?:debited|credited|spent|sent|paid|withdrawn|received|deducted|txn|transaction|purchase|payment|refund|used|charged)\b"#)

    private static let rupees = Rx(#"(?:₹|\brs\.?|\binr\.?|\brupees)\s*:?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"#)
    /// "credited 5000 INR"
    private static let rupeesAfter = Rx(#"(?<![\d.,:/\-])([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s?inr\b"#)
    private static let bareAmount = Rx(#"\b(?:(?:debited|credited) (?:by|with|for)|amount of) ([0-9][0-9,]*(?:\.[0-9]{1,2})?)\b"#)
    private static let foreign = Rx(#"\b(USD|EUR|GBP|AED|SGD|THB|AUD|CAD|JPY|CHF|MYR|HKD|SAR|QAR|LKR|IDR|VND|NZD|KRW|CNY)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"#)
    private static let balanceWord = Rx(#"\bbal(?:ance)?\b|\blimit\b|\blmt\b|\boutstanding\b|\bo/s\b"#)
    /// "Wallet balance is debited for INR 20" states what moved, not what is left.
    private static let balance = Rx(#"\bbal(?:ance)?\b(?:(?!\b(?:debited|credited|deducted)\b)[^0-9₹\n]){0,24}?(?:₹|rs\.?|inr\.?)\s*:?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"#)

    private static let balanceBefore = Rx(#"\bbal(?:ance)?\b[^0-9₹\n]{0,12}([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s?inr\b"#)

    private static let account = Rx(#"\b(a/?cs?|acct?s?|account|card)\b\.?(?:\s*\b(?:no|number|ending|with|in|linked|is)\b\.?)*[\s:.\-#]*(?:\d{2,6}(?=[x*•]))?([x*•.]*)\s?(\d{3,6})\b(?![/\-]\d)"#)
    /// Only credit cards have a limit, so "Avl Limit" settles it when the text just says "Card".
    private static let creditCard = Rx(#"\bcredit card\b|\bsbi card\b|\bonecard\b|\b(?:avl|avbl|available|avail)\.? (?:credit )?(?:limit|lmt)\b"#)
    private static let vpa = Rx(#"\b([a-z0-9][a-z0-9._\-]{1,})@([a-z][a-z0-9]{1,})\b(?!\.[a-z])"#)

    private static let reference12 = Rx(#"\b(?:upi|ref|refno|rrn|utr|imps|reference|txn|transaction)\b[^\n]{0,30}?\b(\d{12})\b"#)
    private static let referenceAny = Rx(#"\b(?:utr|rrn|ref(?:erence)?)\b\.?\s*(?:no|number|id|is)?\b[\s:.#\-]*((?=[a-z0-9]*\d{6})[a-z0-9]{10,22})\b"#)
    private static let neft = Rx(#"\b([A-Z]{4}[A-Z0-9]?\d{11,17}|[A-Z]\d{15})\b"#)

    private static let end = #"(?=\s+(?:on|ref|refno|upi|via|using|from|by|to|a/c|avl|avbl|bal|txn|dated|info|not|if|thru|through|for|is|was|has|successful\w*|having|with|at \d|\d{1,2}[-/]\d)\b|\s*[\n;,(!]|\.(?:\s|$)|\s*$)"#
    private static let name = #"([a-z0-9][a-z0-9 .&'*_/\-]{1,48}?)"#
    private static let icici = Rx(#";\s*([^;\n]{2,40}?)\s+credited\b"#)
    private static let to = Rx(#"\b(?:to|towards|trf to|transfer to)\s+(?:vpa\s+)?(?!your\b|a/?c\b|acct\b|account\b|block\b|debit card transaction\b|\d{4,}|be\b|hdfc bank a/c|know|avoid|report|dispute)"# + name + end)
    private static let at = Rx(#"\b(?:at|@)\s+(?!\d)"# + name + end)
    private static let onAfterDate = Rx(#"\bon\s+\d{1,2}[-/ ]?(?:\w{3}|\d{1,2})[-/ ]?\d{2,4}\s+(?:on|at)\s+"# + name + end)
    private static let from = Rx(#"\b(?:from|by)\s+(?:vpa\s+)?(?!your\b|a/?c\b|acct\b|account\b|rs\b|inr\b|₹|\d|\w+ bank a/?c)"# + name + end)
    private static let neftName = Rx(#"\bneft[ \-]*(?:cr|dr)?[\-*/ ]+[a-z0-9]{6,}[\-*/ ]+([a-z][a-z .&]{2,40})"#)
    private static let info = Rx(#"\binfo\s*:?\s+(?:upi/(?:p2m|p2a|dr|cr)?/?\d*/)?([^.\n]{2,40})"#)
    private static let beforeBalance = #"(?=\s(?:(?:avl|avbl|avail|available|clr|clear|total|closing|a/c)\.?\s+)?bal(?:ance)?\b)"#
    /// UPI/DR/634512345678/RAJU TEA Clear bal INR 900
    private static let upiName = Rx(#"\bupi/[a-z0-9]{1,6}/\d{12}/\s*([^/\n]{2,50}?)[\s/.]*"# + beforeBalance)
    private static let upiNameOnly = Rx(#"\bupi/[a-z0-9]{1,6}/\d{12}/\s*([^/.\n]{2,50}?)\s*(?=[/.;,\n]|$)"#)
    /// by NEFT ABCDN12345678-RAJU TRADERS Clear bal INR 900
    private static let narration = Rx(#"\bby\s+(?!upi/|your\b|rs\b|inr\b|₹|\d)([^\n]{2,60}?)[\s/.]*"# + beforeBalance)
    private static let bankTransfer = Rx(#"^(?:neft|rtgs|imps)\b"#)
    private static let cheque = Rx(#"\b(?:chq|cheque)\b"#)
    private static let loaded = Rx(#"\bloaded to your\b"#)
    private static let prepaidCard = Rx(#"\bprepaid card\b"#)
    private static let prepaidUse = Rx(#"\bprepaid card on\s+(?:your\s+)?([^\n]{2,40}?)(?:\s+account)?"# + beforeBalance)
    private static let myWallet = Rx(#"\b(?:your|from(?! your))\s+([a-z0-9]{2,20}(?:\s+[a-z0-9]{2,20}){0,2})\s+wallet\b"#)
    private static let cash = Rx(#"\bwithdrawn\b|\batm\b|\bcash withdrawal\b"#)
    private static let walletLoad = Rx(#"\bupi lite\b.{0,60}\b(?:load|loaded|added|top.?up|topped)\b|\b(?:load|loaded|added|top.?up|topped)\b.{0,60}\bupi lite\b"#)

    private static let dmy = Rx(#"\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{4}|\d{2})\b"#)
    private static let ymd = Rx(#"\b(\d{4})-(\d{2})-(\d{2})(?=\b|T|:)"#)
    private static let dMMMy = Rx(#"\b(\d{1,2})[- ]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[-, ]*(\d{4}|\d{2})\b"#)
    private static let time = Rx(#"^[\s:,T]*(?:at\s+)?(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(am|pm)?"#)

    // MARK: Entry point

    static func parse(_ alert: RawAlert) -> ParseResult {
        let s = alert.text.replacingOccurrences(of: "\u{00a0}", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines) as NSString
        if alert.channel == .sms, let sender = alert.sender as NSString? {
            if personalSender.test(sender) { return .ignored(.untrusted) }
            if promoSender.test(sender) { return .ignored(.promo) }
        }

        let happened = done.first(s)
        if happened == nil || otpComesFirst(s, happened) , otp.test(s) { return .ignored(.otp) }
        let refund = refundWord.test(s) && creditDone.test(s)
        let bankBill = cardBill.test(s)
        if let f = future.first(s), happened == nil || f.start < happened!.start { return .ignored(.notYet) }
        if refund, let f = future.first(s), f.start < (creditDone.first(s)?.start ?? .max) { return .ignored(.notYet) }
        if failed.test(s), !refund { return .ignored(.failed) }
        if starred.test(s) { return .ignored(.promo) }
        if request.test(s) { return .ignored(.request) }
        if bill.test(s), !bankBill, happened == nil { return .ignored(.bill) }
        guard happened != nil || refund || bankBill else {
            if promo.test(s) { return .ignored(.promo) }
            return hasMoney(s) && anyVerb.test(s) ? .unreadable : .ignored(.notMoney)
        }

        guard let direction = direction(s, refund: refund, cardBill: bankBill), var p = amount(s, direction) else {
            return promo.test(s) ? .ignored(.promo) : hasMoney(s) ? .unreadable : .ignored(.notMoney)
        }
        p.isRefund = refund
        p.isCardBill = bankBill
        p.isWalletLoad = walletLoad.test(s)
        p.bank = Banks.identify(sender: alert.sender, text: Banks.withoutNarration(s))
        fillAccount(s, &p)
        fillReference(s, &p)
        if let b = (balance.first(s) ?? balanceBefore.first(s))?.group(1) { p.balance = paise(b) }
        // Only whoever holds the account knows its balance, so an unlisted sender that states one is the bank.
        if p.bank == nil, p.hint != nil, p.balance != nil { p.bank = Banks.code(alert.sender) }
        if p.hint == nil { fillUnnumbered(s, alert.senderCode, &p) }
        p.isTopUp = p.hint?.isNumber == false && loaded.test(s)
        fillDate(s, received: alert.receivedAt, &p)
        fillMerchant(s, &p)
        // Wallets rarely say where the money went. Under the wallet's name, one answer sorts them all.
        if p.merchant == nil || p.merchant?.lowercased() == "merchant", p.hint == .wallet, p.direction == .debit { p.merchant = p.bank.map { "\($0) wallet" } }
        // A name, an account or a bank is the least a real alert carries; "I paid ₹500" from a chat does not.
        guard p.hint != nil || p.reference != nil || p.bank != nil || alert.channel != .sms else { return .ignored(.notMoney) }
        return .money(p)
    }

    // MARK: Pieces

    /// "123456 is the OTP for your payment of Rs 500": the "payment of" is not a completed payment.
    private static func otpComesFirst(_ s: NSString, _ happened: Rx.Hit?) -> Bool {
        guard let o = otp.first(s), let h = happened else { return false }
        return o.start <= h.start || h.group(0)?.lowercased().hasSuffix(" of") == true
    }

    private static func hasMoney(_ s: NSString) -> Bool { rupees.test(s) || rupeesAfter.test(s) || foreign.test(s) || bareAmount.test(s) }

    private static func direction(_ s: NSString, refund: Bool, cardBill: Bool) -> Direction? {
        if refund || cardBill { return .credit }
        // The first verb governs: "A/c debited for Rs 1,199; AIRTEL credited" is a debit.
        return verbs.compactMap { rx, d in rx.first(s).map { ($0.start, d) } }.min { $0.0 < $1.0 }?.1
    }

    static func paise(_ s: String) -> Int64? {
        let parts = s.replacingOccurrences(of: ",", with: "").split(separator: ".", omittingEmptySubsequences: false)
        guard let whole = Int64(parts[0]), whole < 1_000_000_000_000 else { return nil }
        guard parts.count > 1, !parts[1].isEmpty else { return whole * 100 }
        let cents = String(parts[1].prefix(2)).padding(toLength: 2, withPad: "0", startingAt: 0)
        return whole * 100 + (Int64(cents) ?? 0)
    }

    private static func amount(_ s: NSString, _ direction: Direction) -> Parsed? {
        /// True when the figure is a balance or limit rather than what moved.
        func isBalance(_ hit: Rx.Hit, after previousEnd: Int) -> Bool {
            let from = max(previousEnd, hit.start - 44)
            let before = s.substring(with: NSRange(location: from, length: hit.start - from)) as NSString
            guard let word = balanceWord.all(before).last else { return false }
            return word.start > (anyVerb.all(before).last?.start ?? -1)
        }
        func pick(_ hits: [Rx.Hit]) -> Rx.Hit? {
            var previous = 0
            for h in hits { if !isBalance(h, after: previous) { return h }; previous = h.end }
            return nil
        }
        if let h = pick(rupees.all(s)), let v = paise(h.group(1)!), v > 0 { return Parsed(amount: v, direction: direction) }
        if let h = pick(rupeesAfter.all(s)), let v = paise(h.group(1)!), v > 0 { return Parsed(amount: v, direction: direction) }
        if let h = pick(foreign.all(s)), let v = paise(h.group(2)!), v > 0 {
            return Parsed(amount: v, currency: h.group(1)!.uppercased(), direction: direction)
        }
        if let h = bareAmount.first(s), let v = paise(h.group(1)!), v > 0 { return Parsed(amount: v, direction: direction) }
        return nil
    }

    private static func fillAccount(_ s: NSString, _ p: inout Parsed) {
        let hits = account.all(s)
        p.isCreditCard = creditCard.test(s) && !p.isWalletLoad
        guard let first = hits.first else { return }
        func hint(_ h: Rx.Hit) -> AccountHint { AccountHint(tail: h.group(3)!, isCard: h.group(1)!.lowercased() == "card") }
        p.hint = hint(first)
        if !p.hint!.isCard { p.isCreditCard = false }
        if let second = hits.dropFirst().first, hint(second).isCard != p.hint!.isCard, !p.isCreditCard {
            let between = s.substring(with: NSRange(location: first.end, length: second.start - first.end)).lowercased()
            if !between.contains(" to ") && !between.contains("credited") { p.alias = hint(second) }
        }
    }

    private static func fillUnnumbered(_ s: NSString, _ code: String?, _ p: inout Parsed) {
        let known = code.flatMap { MyBanks.wallets[$0] }
        if prepaidCard.test(s), p.bank != nil { p.hint = .prepaid }
        else if let known, MyBanks.isWallet(s) { p.hint = .wallet; p.bank = known }
        else if let name = myWallet.first(s)?.group(1) { p.hint = .wallet; p.bank = Merchants.display(name) }
    }

    private static func fillReference(_ s: NSString, _ p: inout Parsed) {
        p.reference = (reference12.first(s) ?? referenceAny.first(s) ?? neft.first(s))?.group(1)?.uppercased()
    }

    private static func fillMerchant(_ s: NSString, _ p: inout Parsed) {
        if let v = vpa.first(s) { p.vpa = v.group(0)!.lowercased() }
        if cash.test(s), p.direction == .debit { p.isCash = true; return }
        if var raw = narration.first(s)?.group(1) {
            if cheque.test(raw as NSString) { p.merchant = "Cheque"; return }
            // A transfer's name follows its code; other entries lead with what they are.
            let parts = raw.split(separator: "-").map(String.init).filter { $0.contains(where: \.isLetter) }
            if let part = bankTransfer.test(raw as NSString) ? parts.last : parts.first { raw = part }
            let shown = Merchants.display(raw)
            if shown.filter(\.isLetter).count >= 2 { p.merchant = shown; return }
        }
        let order: [Rx] = [upiName, upiNameOnly, prepaidUse] + (p.direction == .debit ? [icici, onAfterDate, to, at, info] : [neftName, from, info, at])
        for rx in order {
            guard let raw = rx.first(s)?.group(1) else { continue }
            if raw.contains("@") || p.vpa.map({ $0.hasPrefix(raw.lowercased()) }) == true { continue }
            let shown = Merchants.display(raw)
            if shown.filter(\.isLetter).count >= 2 { p.merchant = shown; return }
        }
    }

    private static func fillDate(_ s: NSString, received: Date?, _ p: inout Parsed) {
        let months = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"]
        var c = DateComponents(), stop = 0
        if let h = ymd.first(s) {
            c.year = Int(h.group(1)!); c.month = Int(h.group(2)!); c.day = Int(h.group(3)!); stop = h.end
        } else if let h = [dmy.first(s), dMMMy.first(s)].compactMap({ $0 }).min(by: { $0.start < $1.start }) {
            c.day = Int(h.group(1)!)
            c.month = Int(h.group(2)!) ?? (months.firstIndex(of: h.group(2)!.lowercased()).map { $0 + 1 })
            c.year = Int(h.group(3)!).map { $0 < 100 ? $0 + 2000 : $0 }
            stop = h.end
        } else { return }
        guard let m = c.month, (1...12).contains(m), let d = c.day, (1...31).contains(d) else { return }
        let rest = s.substring(from: stop) as NSString
        if let t = time.first(rest), var hour = Int(t.group(1)!), hour < 24 {
            if t.group(4)?.lowercased() == "pm", hour < 12 { hour += 12 }
            if t.group(4)?.lowercased() == "am", hour == 12 { hour = 0 }
            c.hour = hour; c.minute = Int(t.group(2)!); c.second = t.group(3).flatMap(Int.init) ?? 0
            p.dateHasTime = true
        } else { c.hour = 12 }
        guard let date = calendar.date(from: c) else { p.dateHasTime = false; return }
        guard let received else { p.date = date; return }
        // A late SMS keeps its real day. Anything further off is a misread, such as a card expiry.
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: date), to: calendar.startOfDay(for: received)).day ?? 99
        if (0...10).contains(days) { p.date = date } else { p.dateHasTime = false }
    }
}

public extension RawAlert {
    /// Money that moved, or a text that says it did but could not be read. Codes, bills, offers and everything else are not.
    var isPayment: Bool { ignoredBecause == nil }
    var ignoredBecause: IgnoreReason? { if case .ignored(let why) = Parser.parse(self) { why } else { nil } }
}
