import Foundation
import PaisaCore
import SwiftUI

struct MonthStats: Identifiable, Equatable {
    let id: Date
    var spent: Int64 = 0, income: Int64 = 0, moved: Int64 = 0, invested: Int64 = 0
    var categories: [(category: PaisaCore.Category, spent: Int64)] = []
    /// Running total at the end of each day, index 0 is the 1st.
    var running: [Int64] = []

    static func == (a: Self, b: Self) -> Bool { a.id == b.id && a.spent == b.spent && a.running == b.running && a.income == b.income }
}

struct DayGroup: Identifiable { let id: Date; let txns: [Txn]; var spent: Int64 { txns.reduce(0) { $0 + $1.spent } } }

/// One thing to ask the user. Payments to the same payee are asked about once.
struct Question: Identifiable, Equatable {
    let id: UUID
    let kind: Review
    let txn: Txn
    let count: Int
    let total: Int64
    /// Only for payees still to be sorted.
    var look: Look?
    var habit: Habit?
}

/// What the screens read. Rebuilt from the ledger whenever it changes.
@MainActor @Observable final class Book {
    static let shared = Book()

    private(set) var ledger = Ledger()
    private(set) var ready = false
    /// The user has seen what Mohur reads and said yes.
    var allowed = UserDefaults.standard.bool(forKey: "allowed") { didSet { UserDefaults.standard.set(allowed, forKey: "allowed") } }
    /// Someone with real payments already chose this, before there was a page for it.
    var mayRead: Bool { allowed || !(isEmpty || ledger.isSample) }
    private(set) var months: [MonthStats] = []
    private(set) var days: [DayGroup] = []
    /// What was spent on each day that had a payment.
    private(set) var daily: [Date: Int64] = [:]
    /// The same file the widget reads, so both always show the same number.
    private(set) var spend = DailySpend()
    private(set) var questions: [Question] = []
    /// Payees that look like people, for sorting together.
    private(set) var people: [Question] = []
    /// Accounts, busiest first. The place in this list picks the card colour, so it is the same on every screen.
    private(set) var accounts: [Account] = []

    func color(of id: UUID) -> Color { Tone.cards[(accounts.firstIndex { $0.id == id } ?? 0) % Tone.cards.count] }
    var problem: String?

    var isEmpty: Bool { ledger.txns.isEmpty }

    func receive(_ l: Ledger) {
        withAnimation(ready ? .smooth(duration: 0.35) : nil) {
            ledger = l
            rebuild()
            ready = true
        }
    }

    func report(_ text: String) { problem = text }

    func edit(_ change: @escaping @Sendable (inout Ledger) -> Void) { Task { await Vault.shared.edit(change) } }

    func month(_ id: Date?) -> MonthStats? { months.first { $0.id == id } ?? months.first }
    func month(before m: MonthStats) -> MonthStats? {
        months.firstIndex { $0.id == m.id }.flatMap { $0 + 1 < months.count ? months[$0 + 1] : nil }
    }
    func txns(in month: Date) -> [Txn] {
        days.filter { Calendar.current.isDate($0.id, equalTo: month, toGranularity: .month) }.flatMap(\.txns)
    }

    private func rebuild() {
        let cal = Calendar.current
        let sorted = ledger.txns.sorted { $0.date > $1.date }
        days = Dictionary(grouping: sorted) { cal.startOfDay(for: $0.date) }
            .map { DayGroup(id: $0.key, txns: $0.value) }.sorted { $0.id > $1.id }
        daily = Dictionary(uniqueKeysWithValues: days.map { ($0.id, $0.txns.reduce(0) { $0 + ($1.isRupees ? $1.spent : 0) }) })

        spend = ledger.daily()

        let uses = Dictionary(grouping: sorted) { $0.accountID }.mapValues(\.count)
        accounts = ledger.accounts.enumerated().sorted { a, b in
            let (x, y) = (uses[a.element.id] ?? 0, uses[b.element.id] ?? 0)
            return x == y ? a.offset < b.offset : x > y
        }.map(\.element)

        let grouped = Dictionary(grouping: sorted) { cal.dateInterval(of: .month, for: $0.date)!.start }
        months = grouped.map { start, rows in
            var m = MonthStats(id: start), by: [PaisaCore.Category: Int64] = [:]
            let length = cal.range(of: .day, in: .month, for: start)!.count
            let last = cal.isDate(start, equalTo: .now, toGranularity: .month) ? cal.component(.day, from: .now) : length
            var daily = [Int64](repeating: 0, count: length)
            for t in rows where t.isRupees {
                m.spent += t.spent
                daily[cal.component(.day, from: t.date) - 1] += t.spent
                if t.spent != 0 { by[t.category, default: 0] += t.spent }
                switch t.kind {
                case .income: m.income += t.amount
                case .transfer where t.direction == .debit: m.moved += t.amount
                case .investment where t.direction == .debit: m.invested += t.amount
                default: break
                }
            }
            var sum: Int64 = 0
            m.running = daily.prefix(max(last, 1)).map { sum += $0; return sum }
            m.categories = by.filter { $0.value > 0 }.map { (category: $0.key, spent: $0.value) }.sorted { $0.spent > $1.spent }
            return m
        }.sorted { $0.id > $1.id }

        var asked: [String: Int] = [:], groups: [(why: Review, txns: [Txn])] = []
        for t in sorted {
            guard let why = t.review else { continue }
            if why == .category, !t.merchantKey.isEmpty {
                if let i = asked[t.merchantKey] { groups[i].txns.append(t); continue }
                asked[t.merchantKey] = groups.count
            }
            groups.append((why, [t]))
        }
        // The answers that change the most money come first.
        questions = groups.map { g in
            let t = g.txns[0], sorting = g.why == .category
            return Question(id: t.id, kind: g.why, txn: t, count: g.txns.count, total: g.txns.reduce(0) { $0 + $1.amount },
                            look: sorting ? ledger.look(t.merchantKey) : nil, habit: sorting ? Habit(g.txns) : nil)
        }.sorted { $0.total > $1.total }
        // These change what is left for today, so they come before the rest.
        questions = ledger.paybacks().map { Question(id: $0.id, kind: .payback, txn: $0, count: 1, total: $0.amount) } + questions
        // Ten answers settle most of the money, so those are always asked one by one.
        people = questions.filter { $0.kind == .category && !$0.txn.merchantKey.isEmpty }.dropFirst(10).filter { $0.look == .person }
    }

    /// Everything, in a file any spreadsheet opens.
    func csv() -> String {
        func q(_ s: String) -> String {
            // A leading = + - @ would run as a formula in a spreadsheet.
            let safe = s.first.map { "=+-@".contains($0) } == true ? "'" + s : s
            return "\"" + safe.replacingOccurrences(of: "\"", with: "\"\"") + "\""
        }
        let rows = days.flatMap(\.txns).map { t in
            [t.date.formatted(.iso8601), q(t.merchant), (t.direction == .debit ? "-" : "") + "\(t.amount / 100)." + String(format: "%02d", Int(t.amount % 100)),
             t.currency, t.kind.rawValue, t.kind == .spending ? t.category.rawValue : "", q(ledger.account(t.accountID)?.title ?? ""), t.reference ?? "", q(t.note)].joined(separator: ",")
        }
        return (["Date,Payee,Amount,Currency,Type,Category,Account,Reference,Note"] + rows).joined(separator: "\n")
    }
}
