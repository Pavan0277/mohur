import Foundation

/// What a payee's name looks like. Only ever a suggestion: nothing is sorted until the user says so.
public enum Look: Codable, Sendable, Hashable {
    case person, unclear
    case shop(Category, name: String?)
}

/// How somebody is usually paid. Jogs the memory when the bank cut the name to a few letters.
public struct Habit: Sendable, Hashable {
    public enum Part: Sendable, Hashable { case morning, afternoon, evening, night }
    /// The middle amount, when most payments are close to it.
    public let usual: Int64?
    /// When most of the payments happen.
    public let part: Part?

    /// Nothing under three payments: that is not a habit yet.
    public init?(_ txns: [Txn], _ calendar: Calendar = .current) {
        let rows = txns.filter(\.isRupees)
        guard rows.count >= 3 else { return nil }
        func most(_ n: Int) -> Bool { n * 10 >= rows.count * 6 }
        let middle = rows.map(\.amount).sorted()[rows.count / 2]
        usual = most(rows.count { abs($0.amount - middle) * 10 <= middle * 4 }) ? middle : nil
        let parts = Dictionary(grouping: rows) { t -> Part in
            switch calendar.component(.hour, from: t.date) { case 5..<12: .morning; case 12..<17: .afternoon; case 17..<22: .evening; default: .night }
        }
        part = parts.first { most($0.value.count) }?.key
        if usual == nil, part == nil { return nil }
    }
}
