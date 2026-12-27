import Foundation

public enum Outcome: Sendable, Equatable {
    case added(UUID), merged(UUID), alreadySeen, ignored(IgnoreReason), unreadable
}

public struct ImportSummary: Sendable, Equatable {
    public var read = 0, added = 0, merged = 0, alreadySeen = 0, ignored = 0, unreadable = 0
    public init() {}
}

/// A stretch where the bank's own balance moved by money we never saw.
public struct BalanceGap: Sendable, Equatable, Identifiable {
    public var id: Date { from }
    public let from: Date, to: Date
    /// Positive: money arrived unseen. Negative: money left unseen.
    public let amount: Int64
}

/// The whole book, as a value. One owner mutates it, so two alerts can never race past the duplicate check.
public struct Ledger: Codable, Sendable {
    public private(set) var txns: [Txn] = []
    public private(set) var accounts: [Account] = []
    public private(set) var rules: [String: Rule] = [:]
    public private(set) var log: [LogEntry] = []
    /// What the iPhone's AI made of each payee's name, so it is asked only once.
    private var looks: [String: Look] = [:]
    public var isSample = false
    /// The monthly limit, once one is set.
    public var budget: Budget?
    /// Ignore SMS from anyone but `MyBanks`. Off for the sample, which shows other banks.
    public var onlyMyBanks = false

    private var byReference: [String: [Int]] = [:]
    private var byAmount: [Int64: [Int]] = [:]
    private var seenIDs: Set<String> = []
    private var byPrint: [UInt64: [Int]] = [:]

    /// Raised whenever the parser learns something, so payments already saved are read again with it.
    private static let reader = 4
    private var readBy = Ledger.reader

    private enum CodingKeys: String, CodingKey { case txns, accounts, rules, log, looks, budget, isSample, readBy }

    public init() {}

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        txns = try c.decode([Txn].self, forKey: .txns)
        accounts = try c.decode([Account].self, forKey: .accounts)
        rules = try c.decode([String: Rule].self, forKey: .rules)
        log = try c.decode([LogEntry].self, forKey: .log)
        // Easily asked again, so never a reason to refuse the file.
        looks = (try? c.decodeIfPresent([String: Look].self, forKey: .looks)) ?? [:]
        budget = try c.decodeIfPresent(Budget.self, forKey: .budget)
        isSample = try c.decodeIfPresent(Bool.self, forKey: .isSample) ?? false
        readBy = try c.decodeIfPresent(Int.self, forKey: .readBy) ?? 1
        reindex()
    }

    // MARK: Reading alerts

    /// Oldest first, so a refund always finds the payment it belongs to.
    public mutating func ingest(_ alerts: [RawAlert]) -> ImportSummary { ingest(alerts, matching: true) }

    private mutating func ingest(_ alerts: [RawAlert], matching: Bool) -> ImportSummary {
        var sum = ImportSummary()
        for a in alerts.sorted(by: { ($0.receivedAt ?? .distantPast) < ($1.receivedAt ?? .distantPast) }) {
            sum.read += 1
            switch matching ? ingest(a) : take(a, now: .now) {
            case .added: sum.added += 1
            case .merged: sum.merged += 1
            case .alreadySeen: sum.alreadySeen += 1
            case .ignored: sum.ignored += 1
            case .unreadable: sum.unreadable += 1
            }
        }
        return sum
    }

    /// One line per import, so a run that found nothing can be told from one that never happened.
    public mutating func noteImport(_ sum: ImportSummary, of alerts: [RawAlert], now: Date = .now) {
        let untimed = alerts.count { $0.receivedAt == nil }, unsigned = alerts.count { $0.sender?.isEmpty != false }
        let blanks = [untimed > 0 ? "No time on \(untimed)." : nil, unsigned > 0 ? "No sender on \(unsigned)." : nil].compactMap { $0 }.joined(separator: " ")
        log.insert(LogEntry(id: UUID(), date: now, channel: .sms, sender: nil, outcome: "Import read \(sum.read), added \(sum.added)", text: blanks.isEmpty ? nil : blanks), at: 0)
        if log.count > 200 { log.removeLast(log.count - 200) }
    }

    @discardableResult
    public mutating func ingest(_ alert: RawAlert, now: Date = .now) -> Outcome {
        let outcome = take(alert, now: now)
        if case .added(let id) = outcome, let i = index(id) { matchShare(i) }
        return outcome
    }

    private mutating func take(_ alert: RawAlert, now: Date) -> Outcome {
        if alert.origin == .live, alert.text.allSatisfy(\.isWhitespace) { note(alert, "The shortcut sent no text", now); return .ignored(.notMoney) }
        let print = fingerprint(alert.text)
        if isRedelivery(alert, print, now) { return .alreadySeen }
        if !accepts(alert) { note(alert, IgnoreReason.otherSender.rawValue, now); return .ignored(.otherSender) }

        switch Parser.parse(alert) {
        case .ignored(let why):
            note(alert, why.rawValue, now); return .ignored(why)
        case .unreadable:
            // Without a sender it could be anyone's text, so its words are not kept.
            note(alert, "Could not read", now, keepText: !isAnonymous(alert)); return .unreadable
        case .money(let p):
            if isAnonymous(alert), !namesMyAccount(p) { note(alert, IgnoreReason.unknownAccount.rawValue, now); return .ignored(.unknownAccount) }
            let received = alert.receivedAt ?? p.date ?? now
            let source = Source(messageID: alert.id, fingerprint: print, channel: alert.channel, origin: alert.origin,
                                receivedAt: received, sender: alert.sender, text: alert.text)
            let account = resolveAccount(p)
            if let i = match(p, account: account, source: source) {
                merge(p, account: account, source: source, into: i)
                note(alert, "Matched a payment already saved", now)
                return .merged(txns[i].id)
            }
            let i = insert(p, account: account, source: source)
            if p.isRefund || txns[i].kind == .income { linkRefund(i) }
            linkOwnTransfer(i)
            note(alert, "Saved", now)
            return .added(txns[i].id)
        }
    }

    /// Text the user pasted without a sender is their own choice, so it is let through.
    private func accepts(_ a: RawAlert) -> Bool {
        guard a.channel == .sms, onlyMyBanks, a.sender?.isEmpty == false, !isAnonymous(a) else { return true }
        return MyBanks.accepts(a)
    }

    /// A live text whose sender is missing, or isn't written like a sender code, a phone number or an address. The sender can't be checked then.
    private func isAnonymous(_ a: RawAlert) -> Bool {
        guard a.channel == .sms, a.origin == .live, onlyMyBanks else { return false }
        guard let from = a.sender?.trimmingCharacters(in: .whitespaces), !from.isEmpty else { return true }
        return a.senderCode == nil && !from.contains("@") && from.filter(\.isNumber).count < 5
    }

    /// Fake bank alerts carry a made-up number. Wallet texts carry none; those wait for the copy from the Mac, which has the sender.
    private func namesMyAccount(_ p: Parsed) -> Bool {
        let said = [p.hint, p.alias].compactMap { $0 }.filter(\.isNumber)
        return accounts.contains { a in (p.bank == nil || a.bank == nil || a.bank == p.bank) && a.hints.contains { h in said.contains { $0.matches(h) } } }
    }

    /// The same message handed over twice: two automations firing, or an import covering a day already captured live.
    private mutating func isRedelivery(_ a: RawAlert, _ print: UInt64, _ now: Date) -> Bool {
        if let id = a.id, seenIDs.contains(id) {
            if a.sender?.isEmpty == false, let i = txns.firstIndex(where: { $0.sources.contains { $0.sender == nil && $0.messageID == id } }) {
                learnSender(a, i, txns[i].sources.firstIndex { $0.messageID == id }!)
            }
            return true
        }
        let when = a.receivedAt
        for i in byPrint[print] ?? [] {
            for j in txns[i].sources.indices where txns[i].sources[j].fingerprint == print {
                let s = txns[i].sources[j]
                if a.id != nil && s.messageID != nil { continue }
                // With no timestamp, identical text is the only evidence there is.
                let gap = when.map { abs($0.timeIntervalSince(s.receivedAt)) } ?? 0
                // Two routes can stamp one text minutes apart: the phone and the Mac, or live and import. Only the Mac gives message ids.
                let sameRoute = s.origin == a.origin && (s.messageID == nil) == (a.id == nil)
                guard gap <= (sameRoute ? 15 : 600) else { continue }
                // Claim it, so a second genuine message with the same words is not swallowed too.
                if let id = a.id { txns[i].sources[j].messageID = id; seenIDs.insert(id) }
                learnSender(a, i, j)
                return true
            }
        }
        return false
    }

    /// The import on the phone can lose who sent a text. When another route knows, keep it and read the payments again at the next launch.
    private mutating func learnSender(_ a: RawAlert, _ i: Int, _ j: Int) {
        guard txns[i].sources[j].sender == nil, let from = a.sender, !from.isEmpty else { return }
        txns[i].sources[j].sender = from; readBy = 0
    }

    /// Payments erased earlier come back; anything saved since then stays.
    public mutating func bringBack(_ erased: Ledger) {
        var all = erased; all.onlyMyBanks = onlyMyBanks
        for t in txns where t.sources.isEmpty { all.txns.append(t) }
        all.reindex()
        for t in txns { for s in t.sources { all.ingest(RawAlert(id: s.messageID, text: s.text, sender: s.sender, receivedAt: s.receivedAt, channel: s.channel, origin: s.origin)) } }
        if var budget {
            // The same account has a new identity after an erase, so it is found again by its number.
            let mine = budget.account.flatMap(account)
            budget.account = mine.flatMap { a in all.accounts.first { b in b.id == a.id || b.bank == a.bank && b.hints.contains { h in a.hints.contains { $0.matches(h) } } }?.id }
            if mine == nil || budget.account != nil { all.budget = budget }
        }
        all.log = Array((log + erased.log).prefix(200))
        self = all
    }

    /// Reads the saved texts again after the parser improved. What the user decided stays. True when there is something to save.
    public mutating func reread() -> Bool {
        guard readBy < Self.reader else { return false }
        var new = Ledger()
        new.isSample = isSample; new.rules = rules; new.looks = looks; new.budget = budget; new.accounts = accounts; new.onlyMyBanks = onlyMyBanks
        // A bank known only by its sender code until now.
        for i in new.accounts.indices {
            guard let code = new.accounts[i].bank, let bank = Banks.identify(sender: code, text: ""), bank != code else { continue }
            if new.accounts[i].name == code { new.accounts[i].name = bank }
            new.accounts[i].bank = bank
        }
        _ = new.ingest(txns.flatMap { t in
            t.sources.map { RawAlert(id: $0.messageID, text: $0.text, sender: $0.sender, receivedAt: $0.receivedAt, channel: $0.channel, origin: $0.origin) }
        }, matching: false)
        new.log = log.filter { accepts(RawAlert(text: $0.text ?? "", sender: $0.sender, receivedAt: nil, channel: $0.channel)) }
        func name(_ s: Source) -> String { s.messageID ?? "\(s.fingerprint)@\(s.receivedAt.timeIntervalSince1970)" }
        let old = Dictionary(txns.flatMap { t in t.sources.map { (name($0), t) } }, uniquingKeysWith: { a, _ in a })
        var now: [UUID: Int] = [:], links: [(Int, UUID)] = []
        for i in new.txns.indices {
            guard let was = new.txns[i].sources.lazy.compactMap({ old[name($0)] }).first else { continue }
            now[was.id] = i
            if was.edited {
                // The user says what a payback was for, so a link found again doesn't count.
                if new.txns[i].kind != was.kind || was.kind == .refund { new.unlink(i) }
                new.txns[i].kind = was.kind; new.txns[i].category = was.category; new.txns[i].edited = true
            }
            if was.kind == .refund, new.txns[i].kind == .refund, new.txns[i].linkedID == nil, let payment = was.linkedID { links.append((i, payment)) }
            // The user looked up the rupee figure of a foreign spend.
            if was.currency != new.txns[i].currency { new.txns[i].amount = was.amount; new.txns[i].currency = was.currency }
            new.txns[i].note = was.note
            if new.txns[i].accountID == nil { new.txns[i].accountID = was.accountID }
            // A transfer the user already confirmed is not asked about again.
            if was.review == nil, new.txns[i].review != .possibleTransfer || was.kind == .transfer { new.txns[i].review = nil }
        }
        for var t in txns where t.sources.isEmpty { t.refunded = 0; now[t.id] = new.txns.count; new.txns.append(t) }
        for (i, payment) in links { if let j = now[payment] { new.link(i, to: j) } }
        // Last, because what the user said about a sender decides whether to guess for them.
        for i in new.txns.indices.sorted(by: { new.txns[$0].date < new.txns[$1].date }) { new.matchShare(i) }
        let used = Set(new.txns.compactMap(\.accountID))
        new.accounts.removeAll { !used.contains($0.id) }
        new.reindex()
        self = new
        return true
    }

    // MARK: Accounts

    private mutating func resolveAccount(_ p: Parsed) -> UUID? {
        guard let hint = p.hint else {
            let sameBank = accounts.filter { $0.bank == p.bank && p.bank != nil }
            return sameBank.count == 1 ? sameBank[0].id : nil
        }
        let wanted = [hint, p.alias].compactMap { $0 }
        let found = accounts.indices.filter { i in
            (p.bank == nil || accounts[i].bank == nil || accounts[i].bank == p.bank)
                && accounts[i].hints.contains { h in wanted.contains { $0.matches(h) } }
        }
        if found.count > 1 { return nil }
        if let i = found.first {
            for w in wanted {
                if let j = accounts[i].hints.firstIndex(where: { $0.matches(w) }) {
                    if w.tail.count > accounts[i].hints[j].tail.count { accounts[i].hints[j] = w }
                } else { accounts[i].hints.append(w) }
            }
            if accounts[i].bank == nil { accounts[i].bank = p.bank }
            if p.isCreditCard, accounts[i].hints.allSatisfy(\.isCard) { accounts[i].style = .creditCard }
            return accounts[i].id
        }
        // A UPI app naming no bank is not enough to invent an account.
        guard let bank = p.bank else { return nil }
        // "Rs.50 cashback in your Shop wallet" is not a wallet the user keeps money in.
        if hint == .wallet, p.balance == nil, p.direction == .credit { return nil }
        let name = switch hint { case .prepaid: "\(bank) prepaid card"; case .wallet: "\(bank) wallet"; default: bank }
        let new = Account(id: UUID(), bank: bank, name: name, style: p.isCreditCard ? .creditCard : .bank, hints: wanted)
        accounts.append(new)
        return new.id
    }

    // MARK: Duplicates

    /// Reference + account + direction. Without a reference, only alerts from *different* channels may merge,
    /// so two ₹20 teas stay two teas, and both legs of an own transfer survive.
    private func match(_ p: Parsed, account: UUID?, source: Source) -> Int? {
        func compatible(_ t: Txn) -> Bool {
            t.direction == p.direction && t.currency == p.currency
                && (t.accountID == nil || account == nil || t.accountID == account)
        }
        if let r = p.reference, let i = (byReference[r] ?? []).first(where: { compatible(txns[$0]) && txns[$0].amount == p.amount }) { return i }

        let when = source.receivedAt
        return (byAmount[p.amount] ?? [])
            .filter { i in
                let t = txns[i]
                guard compatible(t), t.reference == nil || p.reference == nil,
                      !t.sources.isEmpty, !t.sources.contains(where: { $0.channel == source.channel }) else { return false }
                if t.accountID == nil && account == nil, let key = key(p), !t.merchantKey.isEmpty, key != t.merchantKey { return false }
                return t.sources.contains { abs($0.receivedAt.timeIntervalSince(when)) <= 45 * 60 }
            }
            .min { abs(txns[$0].date.timeIntervalSince(when)) < abs(txns[$1].date.timeIntervalSince(when)) }
    }

    private mutating func merge(_ p: Parsed, account: UUID?, source: Source, into i: Int) {
        if txns[i].accountID == nil, let account {
            txns[i].accountID = account
            if txns[i].review == .account { txns[i].review = nil }
        }
        if txns[i].reference == nil, let r = p.reference { txns[i].reference = r; byReference[r, default: []].append(i) }
        if txns[i].balanceAfter == nil { txns[i].balanceAfter = p.balance }
        let known = txns[i].merchantKey.hasPrefix("brand:")
        if !known, !txns[i].edited, let k = key(p), txns[i].merchantKey.isEmpty || k.hasPrefix("brand:") {
            let fresh = classify(p, account: txns[i].accountID)
            txns[i].merchant = fresh.merchant; txns[i].merchantKey = fresh.key
            if txns[i].kind == .spending { txns[i].kind = fresh.kind; txns[i].category = fresh.category }
            if txns[i].review == .category || txns[i].review == nil { txns[i].review = fresh.review }
        }
        txns[i].sources.append(source)
        remember(source, at: i)
    }

    private mutating func insert(_ p: Parsed, account: UUID?, source: Source) -> Int {
        let c = classify(p, account: account)
        var date = source.receivedAt
        if let d = p.date {
            let sameDay = Parser.calendar.isDate(d, inSameDayAs: source.receivedAt)
            if !sameDay || (p.dateHasTime && d < date) { date = d }
        }
        var t = Txn(id: UUID(), amount: p.amount, currency: p.currency, direction: p.direction, kind: c.kind, category: c.category,
                    merchant: c.merchant, merchantKey: c.key, reference: p.reference, date: date, accountID: account,
                    balanceAfter: p.balance, review: c.review, sources: [source])
        if t.currency != "INR" { t.review = .currency }
        else if account == nil && t.review == nil && source.channel == .sms { t.review = .account }
        if p.reference == nil, looksRepeated(t, source) { t.review = .possibleDuplicate }
        txns.append(t)
        let i = txns.count - 1
        if let r = t.reference { byReference[r, default: []].append(i) }
        byAmount[t.amount, default: []].append(i)
        remember(source, at: i)
        return i
    }

    /// Same channel, same everything, minutes apart and no reference to tell them apart: keep both, ask once.
    private func looksRepeated(_ t: Txn, _ s: Source) -> Bool {
        (byAmount[t.amount] ?? []).contains { i in
            let o = txns[i]
            return o.reference == nil && o.direction == t.direction && o.accountID == t.accountID && o.merchantKey == t.merchantKey
                && o.sources.contains { $0.channel == s.channel && abs($0.receivedAt.timeIntervalSince(s.receivedAt)) <= 600 }
        }
    }

    // MARK: Meaning

    private func key(_ p: Parsed) -> String? {
        if let b = [p.merchant, p.vpa].compactMap({ $0 }).lazy.compactMap(Merchants.lookup).first(where: { !$0.key.isEmpty }) { return b.key }
        if let v = p.vpa { return v }
        return p.merchant.map(Merchants.normalise).flatMap { $0.isEmpty ? nil : $0 }
    }

    private func classify(_ p: Parsed, account: UUID?) -> (merchant: String, key: String, kind: Kind, category: Category, review: Review?) {
        if p.isCash { return ("Cash withdrawal", "cash", .transfer, .other, nil) }
        if p.isWalletLoad { return ("UPI Lite top-up", "upi-lite", .transfer, .other, nil) }
        if p.isTopUp { return ("Top-up", "top-up", .transfer, .other, nil) }
        let brand = [p.merchant, p.vpa].compactMap { $0 }.lazy.compactMap(Merchants.lookup).first
        let key = key(p) ?? ""
        var name = p.merchant ?? p.vpa.map(Merchants.display(vpa:)) ?? (p.direction == .debit ? "Unknown payee" : "Money received")
        if let b = brand, !b.name.isEmpty { name = b.name }

        if p.isCardBill { return ("Card payment", "card-bill", .transfer, .other, nil) }
        let rule = key.isEmpty ? nil : rules[key]
        let category = rule?.category ?? brand?.category ?? .other
        if p.isRefund { return (p.merchant == nil && p.vpa == nil ? "Refund" : name, key, .refund, category, nil) }
        if p.direction == .credit { return (name, key, rule?.kind == .transfer ? .transfer : .income, .other, nil) }
        let kind = rule?.kind ?? brand?.kind ?? .spending
        return (name, key, kind, category, kind == .spending && rule == nil && brand == nil ? .category : nil)
    }

    /// A refund reduces the payment it came from instead of appearing as income.
    private mutating func linkRefund(_ i: Int) {
        let r = txns[i]
        guard r.direction == .credit, r.isRupees else { return }
        let match = txns.indices.filter { j in
            let t = txns[j]
            guard t.direction == .debit, t.isRupees, t.accountID == r.accountID, t.kind != .transfer,
                  t.amount - t.refunded >= r.amount, t.date <= r.date, r.date.timeIntervalSince(t.date) < 45 * 86_400 else { return false }
            if let ref = r.reference, ref == t.reference { return true }
            return r.kind == .refund && !r.merchantKey.isEmpty && r.merchantKey == t.merchantKey
        }.max { txns[$0].date < txns[$1].date }
        if let j = match { link(i, to: j) }
    }

    private mutating func link(_ i: Int, to j: Int) {
        txns[i].kind = .refund
        txns[i].category = txns[j].category
        txns[i].linkedID = txns[j].id
        txns[j].refunded += txns[i].amount
    }

    /// HDFC to SBI is two alerts and no spending.
    private mutating func linkOwnTransfer(_ i: Int) {
        let t = txns[i]
        guard t.isRupees, t.linkedID == nil, let mine = t.accountID, t.kind == .spending || t.kind == .income || t.kind == .transfer,
              t.merchantKey != "cash", t.merchantKey != "upi-lite" else { return }
        let others = (byAmount[t.amount] ?? []).filter { j in
            let o = txns[j]
            return o.direction != t.direction && (o.linkedID == nil || o.matched == true) && o.accountID != nil && o.accountID != mine
                && (o.kind == .spending || o.kind == .income || o.kind == .transfer || o.matched == true) && o.merchantKey != "cash" && o.merchantKey != "upi-lite"
        }
        let sure = others.first { txns[$0].reference != nil && txns[$0].reference == t.reference }
        let likely = others.filter { (txns[$0].reference == nil || t.reference == nil) && abs(txns[$0].date.timeIntervalSince(t.date)) <= 1800 }
            .min { abs(txns[$0].date.timeIntervalSince(t.date)) < abs(txns[$1].date.timeIntervalSince(t.date)) }
        guard let j = sure ?? likely else { return }
        // Taken for a friend's share until its other half arrived.
        if txns[j].matched == true { unlink(j); txns[j].matched = nil }
        for (a, b) in [(i, j), (j, i)] {
            txns[a].kind = .transfer
            txns[a].linkedID = txns[b].id
            txns[a].review = nil
        }
        // One question is enough for the pair, and none when the wallet itself says it was a top-up.
        if sure == nil, txns[i].merchantKey != "top-up", txns[j].merchantKey != "top-up" { txns[t.direction == .debit ? i : j].review = .possibleTransfer }
    }

    // MARK: Edits by the user

    public mutating func add(manual amount: Int64, merchant: String, category: Category, date: Date, note: String = "") -> UUID {
        let shown = merchant.trimmingCharacters(in: .whitespacesAndNewlines)
        let t = Txn(id: UUID(), amount: amount, currency: "INR", direction: .debit, kind: .spending, category: category,
                    merchant: shown.isEmpty ? "Cash" : shown, merchantKey: Merchants.normalise(shown), reference: nil, date: date,
                    accountID: nil, balanceAfter: nil, review: nil, note: note, edited: true, sources: [])
        txns.append(t); reindex()
        return t.id
    }

    /// One answer teaches every past and future payment to the same payee.
    public mutating func setCategory(_ category: Category, for id: UUID) {
        guard let i = index(id) else { return }
        let key = txns[i].merchantKey
        txns[i].category = category; txns[i].kind = .spending; txns[i].edited = true
        if txns[i].review == .category { txns[i].review = nil }
        guard !key.isEmpty else { return }
        rules[key] = Rule(category: category, kind: .spending)
        for j in txns.indices where txns[j].merchantKey == key && !txns[j].edited && txns[j].kind == .spending {
            txns[j].category = category
            if txns[j].review == .category { txns[j].review = nil }
        }
    }

    /// Many payees with one answer. `unsort` takes the whole answer back.
    public mutating func sort(_ keys: Set<String>, as category: Category) {
        for k in keys where !k.isEmpty { rules[k] = Rule(category: category, kind: .spending) }
        for i in txns.indices where rules[txns[i].merchantKey] != nil && keys.contains(txns[i].merchantKey) && !txns[i].edited && txns[i].kind == .spending {
            txns[i].category = category
            if txns[i].review == .category { txns[i].review = nil }
        }
    }

    public mutating func unsort(_ keys: Set<String>) {
        for k in keys { rules[k] = nil }
        for i in txns.indices where keys.contains(txns[i].merchantKey) && !txns[i].edited && txns[i].kind == .spending {
            txns[i].category = .other
            if txns[i].review == nil { txns[i].review = .category }
        }
    }

    /// A shop we know beats the AI's guess: six letters of Blinkit can read like a surname.
    public func look(_ key: String) -> Look? { Merchants.cutShort(key) ?? looks[key] }
    public mutating func remember(_ new: [String: Look]) { looks.merge(new) { $1 } }

    public mutating func setKind(_ kind: Kind, for id: UUID) {
        guard let i = index(id) else { return }
        unlink(i)
        txns[i].kind = kind; txns[i].edited = true; txns[i].matched = nil; txns[i].review = nil
    }

    /// Smaller amounts from people are taken for their share without asking. A larger one may be a loan or a gift.
    private static let small: Int64 = 200_000

    /// UPI money from a person. Salary, interest, cheques and cash come by other ways, so they stay money in.
    /// One "no" for a sender counts for everything they send later.
    private func couldBeShare(_ t: Txn) -> Bool {
        guard t.direction == .credit, t.isRupees, t.kind == .income, !t.edited, t.merchantKey != "cash", t.merchantKey != "upi-lite", t.merchantKey != "top-up",
              t.sources.contains(where: { $0.text.localizedCaseInsensitiveContains("UPI") || $0.text.localizedCaseInsensitiveContains("VPA") }) else { return false }
        guard !t.merchantKey.isEmpty else { return true }
        let told = txns.filter { $0.direction == .credit && $0.edited && $0.merchantKey == t.merchantKey }.max { $0.date < $1.date }
        return told?.kind != .income
    }

    /// Ties a friend's money to the bill it evenly splits. When no bill fits, it comes off the day it arrived.
    private mutating func matchShare(_ i: Int) {
        guard couldBeShare(txns[i]), txns[i].amount < Self.small else { return }
        let bill = payments(sharedBy: txns[i].id).first.flatMap { splitsEvenly($0, txns[i]) ? index($0.id) : nil }
        txns[i].kind = .refund; txns[i].category = rules[txns[i].merchantKey]?.category ?? .other; txns[i].matched = true
        if let bill { link(i, to: bill) }
    }

    /// Money received in the last month that is too large to take for a share without asking. Newest first.
    public func paybacks(now: Date = .now) -> [Txn] {
        txns.filter { t in
            t.date > now.addingTimeInterval(-31 * 86_400) && t.amount >= Self.small && !t.merchantKey.isEmpty && couldBeShare(t) && !payments(sharedBy: t.id).isEmpty
        }.sorted { $0.date > $1.date }
    }

    /// Friends round their share, so a rupee or 2% off is close enough. They take longer over larger amounts.
    /// One share is always the user's own, so a bill for two takes money from one friend only.
    private func splitsEvenly(_ bill: Txn, _ share: Txn) -> Bool {
        let off = max(100, share.amount / 50), open = bill.amount - bill.refunded + (share.linkedID == bill.id ? share.amount : 0)
        return share.date.timeIntervalSince(bill.date) < (share.amount < 50_000 ? 7 : 30) * 86_400
            && open - share.amount >= share.amount - off
            && (2...10 as ClosedRange<Int64>).contains { abs(bill.amount / $0 - share.amount) <= off }
    }

    /// The payments this money could be a share of: from the 45 days before, with that much still to come back.
    /// An even split of something recent comes first, then the newest.
    public func payments(sharedBy id: UUID) -> [Txn] {
        guard let c = txn(id), c.direction == .credit, c.isRupees else { return [] }
        return txns.filter { t in
            t.direction == .debit && t.isRupees && t.kind == .spending && t.date <= c.date && c.date.timeIntervalSince(t.date) < 45 * 86_400
                && t.amount - t.refunded + (c.linkedID == t.id ? c.amount : 0) >= c.amount
        }.map { (txn: $0, even: splitsEvenly($0, c)) }.sorted { $0.even == $1.even ? $0.txn.date > $1.txn.date : $0.even }.map(\.txn)
    }

    /// A friend sent their share. The payment it was for shrinks to the user's own part, in the month it was made.
    /// Without a payment it comes off the day it arrived.
    public mutating func payBack(_ id: UUID, for payment: UUID?) {
        guard let i = index(id), txns[i].direction == .credit else { return }
        let fits = payments(sharedBy: id)
        unlink(i)
        txns[i].kind = .refund; txns[i].category = rules[txns[i].merchantKey]?.category ?? .other; txns[i].edited = true; txns[i].matched = nil; txns[i].review = nil
        if let payment, fits.contains(where: { $0.id == payment }), let j = index(payment) { link(i, to: j) }
    }

    public mutating func setNote(_ note: String, for id: UUID) { if let i = index(id) { txns[i].note = note } }

    public mutating func setAccount(_ account: UUID, for id: UUID) {
        guard let i = index(id) else { return }
        txns[i].accountID = account
        if txns[i].review == .account { txns[i].review = nil }
    }

    /// Foreign spends only count once the user gives the rupee figure from their bank.
    public mutating func setRupees(_ paise: Int64, for id: UUID) {
        guard let i = index(id), paise > 0 else { return }
        txns[i].note = [Money.text(txns[i].amount, currency: txns[i].currency), txns[i].note].filter { !$0.isEmpty }.joined(separator: " · ")
        txns[i].amount = paise; txns[i].currency = "INR"
        txns[i].review = txns[i].kind == .spending && txns[i].category == .other ? .category : nil
        reindex()
    }

    /// "Yes, that's right" for a flagged duplicate or transfer.
    public mutating func confirm(_ id: UUID) { if let i = index(id) { txns[i].review = nil } }

    /// "No, these are two different payments."
    public mutating func rejectTransfer(_ id: UUID) {
        guard let i = index(id) else { return }
        let other = txns[i].linkedID.flatMap(index)
        unlink(i)
        for j in [i, other].compactMap({ $0 }) {
            txns[j].kind = txns[j].direction == .debit ? .spending : .income
            txns[j].review = txns[j].direction == .debit && txns[j].category == .other ? .category : nil
        }
    }

    public mutating func delete(_ id: UUID) {
        guard let i = index(id) else { return }
        unlink(i)
        txns.remove(at: i)
        reindex()
    }

    private mutating func unlink(_ i: Int) {
        guard let other = txns[i].linkedID, let j = index(other) else {
            for j in txns.indices where txns[j].linkedID == txns[i].id && txns[j].kind == .refund { txns[j].linkedID = nil }
            txns[i].refunded = 0
            return
        }
        if txns[i].kind == .refund { txns[j].refunded = max(0, txns[j].refunded - txns[i].amount) }
        if txns[j].linkedID == txns[i].id { txns[j].linkedID = nil }
        txns[i].linkedID = nil
    }

    public mutating func rename(account id: UUID, to name: String) {
        guard let i = accounts.firstIndex(where: { $0.id == id }) else { return }
        accounts[i].name = name
    }

    /// The debit card and the account behind it are one pot of money.
    public mutating func mergeAccount(_ from: UUID, into: UUID) {
        guard from != into, let a = accounts.firstIndex(where: { $0.id == from }), let b = accounts.firstIndex(where: { $0.id == into }) else { return }
        for h in accounts[a].hints where !accounts[b].hints.contains(h) { accounts[b].hints.append(h) }
        for i in txns.indices where txns[i].accountID == from { txns[i].accountID = into }
        accounts.remove(at: a)
        if budget?.account == from { budget?.account = into }
        // What looked like a transfer between them was one account all along.
        for i in txns.indices where txns[i].accountID == into && txns[i].kind == .transfer {
            guard let o = txns[i].linkedID, let j = index(o), txns[j].accountID == into else { continue }
            rejectTransfer(txns[i].id)
        }
        // The same payment may have been reported once per number.
        var kept: [String: Int] = [:], drop: Set<Int> = []
        for i in txns.indices where txns[i].accountID == into {
            guard let r = txns[i].reference else { continue }
            let k = "\(r)|\(txns[i].direction.rawValue)|\(txns[i].amount)"
            if let first = kept[k] { txns[first].sources += txns[i].sources; drop.insert(i) } else { kept[k] = i }
        }
        if !drop.isEmpty { txns = txns.indices.filter { !drop.contains($0) }.map { txns[$0] } }
        reindex()
    }

    // MARK: Questions

    public func txn(_ id: UUID) -> Txn? { index(id).map { txns[$0] } }
    public func account(_ id: UUID?) -> Account? { id.flatMap { id in accounts.first { $0.id == id } } }

    /// Latest balance the bank itself reported.
    public func balance(of account: UUID) -> (paise: Int64, at: Date)? {
        txns.filter { $0.accountID == account && $0.balanceAfter != nil }.max { $0.date < $1.date }.map { ($0.balanceAfter!, $0.date) }
    }

    /// Walks the balances the bank printed and reports where they disagree with the payments we have.
    public func gaps(in account: UUID) -> [BalanceGap] {
        let rows = txns.filter { $0.accountID == account && $0.isRupees }.sorted { $0.date < $1.date }
        var out: [BalanceGap] = [], last: (balance: Int64, date: Date)?, moved: Int64 = 0
        for t in rows {
            moved += t.direction == .credit ? t.amount : -t.amount
            guard let b = t.balanceAfter else { continue }
            if let l = last, b != l.balance + moved {
                var gap = BalanceGap(from: l.date, to: t.date, amount: b - l.balance - moved)
                // Alerts that arrived in the wrong order disagree several times in a row but add up to nothing.
                if let p = out.last, p.to == gap.from {
                    out.removeLast()
                    gap = BalanceGap(from: p.from, to: gap.to, amount: p.amount + gap.amount)
                }
                if gap.amount != 0 { out.append(gap) }
            }
            last = (b, t.date); moved = 0
        }
        return out
    }

    // MARK: Bookkeeping

    private func index(_ id: UUID) -> Int? { txns.firstIndex { $0.id == id } }

    private mutating func remember(_ s: Source, at i: Int) {
        if let id = s.messageID { seenIDs.insert(id) }
        byPrint[s.fingerprint, default: []].append(i)
    }

    private mutating func reindex() {
        byReference = [:]; byAmount = [:]; seenIDs = []; byPrint = [:]
        for i in txns.indices {
            if let r = txns[i].reference { byReference[r, default: []].append(i) }
            byAmount[txns[i].amount, default: []].append(i)
            for s in txns[i].sources { remember(s, at: i) }
        }
    }

    private mutating func note(_ a: RawAlert, _ outcome: String, _ now: Date, keepText: Bool = false) {
        // An import of thousands would bury the live log.
        guard a.origin == .live || keepText else { return }
        log.insert(LogEntry(id: UUID(), date: a.receivedAt ?? now, channel: a.channel, sender: a.sender, outcome: outcome, text: keepText ? a.text : nil), at: 0)
        if log.count > 200 { log.removeLast(log.count - 200) }
    }
}
