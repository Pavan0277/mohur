import Foundation

/// A monthly limit for everyday spending.
public struct Budget: Codable, Sendable, Hashable {
    /// Paise a month.
    public var limit: Int64
    /// Payments of this much or more are left out, like rent: one of them would use up every day after it. Nil counts everything.
    public var big: Int64?
    /// Only payments from this account count. Nil counts every account and cash.
    public var account: UUID?
    public init(limit: Int64, big: Int64?, account: UUID? = nil) { self.limit = limit; self.big = big; self.account = account }

    /// After what came back, so a dinner that friends paid their share of counts for the user's own part.
    func counts(_ t: Txn) -> Bool { (account == nil || t.accountID == account) && (big.map { abs(t.spent) < $0 } ?? true) }
}

/// Where the limit stands on one day.
public struct Allowance: Sendable, Equatable {
    /// This day's share: what was left in the morning, split evenly over the days still to come.
    public let share: Int64
    public let spent: Int64
    /// For the rest of the month, after today's spending. Negative once the limit is passed.
    public let monthLeft: Int64
    /// Negative when more than the share is spent. Tomorrow's share is smaller then, so the month still adds up.
    public var left: Int64 { share - spent }
}

public extension DailySpend {
    /// Nil without a limit.
    func allowance(on date: Date, _ cal: Calendar = .current) -> Allowance? {
        guard let budget, let month = cal.dateInterval(of: .month, for: date) else { return nil }
        let today = cal.startOfDay(for: date)
        let before = (everyday ?? []).filter { $0.date >= month.start && $0.date < today }.reduce(0) { $0 + $1.paise }
        let spent = (everyday ?? []).first { cal.isDate($0.date, inSameDayAs: date) }?.paise ?? 0
        let days = max(1, cal.dateComponents([.day], from: today, to: month.end).day ?? 1)
        // Whole rupees, rounded down, so the shares never add up to more than the limit.
        let share = max(0, budget.limit - before) / Int64(days) / 100 * 100
        return Allowance(share: share, spent: spent, monthLeft: budget.limit - before - spent)
    }
}

public extension Ledger {
    /// The middle one of the last three full months, for suggesting a limit. Nil when none of them had spending.
    func usualMonth(for rule: Budget, now: Date = .now, _ cal: Calendar = .current) -> Int64? {
        let this = cal.dateInterval(of: .month, for: now)!.start
        let totals = (1...3).compactMap { back -> Int64? in
            let m = cal.dateInterval(of: .month, for: cal.date(byAdding: .month, value: -back, to: this)!)!
            let sum = txns.filter { $0.date >= m.start && $0.date < m.end && rule.counts($0) }.reduce(0) { $0 + $1.spent }
            return sum > 0 ? sum : nil
        }.sorted()
        return totals.isEmpty ? nil : totals[totals.count / 2]
    }
}
