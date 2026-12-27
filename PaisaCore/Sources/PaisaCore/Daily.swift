import Foundation

/// What the widget reads: a total per day and nothing else, so no payee or account leaves the app.
public struct DailySpend: Codable, Sendable, Equatable {
    public struct Day: Codable, Sendable, Equatable, Identifiable {
        public var date: Date, paise: Int64
        public var id: Date { date }
        public init(date: Date, paise: Int64) { self.date = date; self.paise = paise }
    }
    /// Days with spending, oldest first.
    public var days: [Day]
    public var budget: Budget?
    /// The same days with only what counts towards the limit. Nil without a limit.
    public var everyday: [Day]?
    public init(days: [Day] = [], budget: Budget? = nil, everyday: [Day]? = nil) { self.days = days; self.budget = budget; self.everyday = everyday }

    public func spent(on date: Date, _ cal: Calendar = .current) -> Int64 {
        days.first { cal.isDate($0.date, inSameDayAs: date) }?.paise ?? 0
    }

    /// The last `count` days up to `date`, with a zero for quiet days.
    public func last(_ count: Int, to date: Date, _ cal: Calendar = .current) -> [Day] {
        (0..<count).reversed().compactMap { cal.date(byAdding: .day, value: -$0, to: cal.startOfDay(for: date)) }.map { Day(date: $0, paise: spent(on: $0, cal)) }
    }

    public func month(of date: Date, _ cal: Calendar = .current) -> Int64 {
        days.filter { cal.isDate($0.date, equalTo: date, toGranularity: .month) }.reduce(0) { $0 + $1.paise }
    }

    /// Bar heights for a week, from 0 to 1. An ordinary week is true to scale.
    /// When one day dwarfs the rest, as on rent day, the scale is squeezed until the middle day stands near half height. A bigger day always has a taller bar.
    public static func heights(_ week: [Int64]) -> [Double] {
        let spent = week.filter { $0 > 0 }.sorted()
        guard let top = spent.last else { return week.map { _ in 0 } }
        let middle = Double(spent[spent.count / 2]) / Double(top)
        let power = middle >= 0.45 ? 1 : max(1.0 / 3, log(0.45) / log(middle))
        return week.map { $0 <= 0 ? 0 : pow(Double($0) / Double(top), power) }
    }

    // MARK: Shared with the widget

    private static var file: URL? {
        (Bundle.main.object(forInfoDictionaryKey: "PaisaGroup") as? String)
            .flatMap { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }?.appending(path: "Library/daily.json")
    }
    public static func load() -> DailySpend? { file.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode(Self.self, from: $0) } }
    public func save() -> Bool {
        guard let file = Self.file, let data = try? JSONEncoder().encode(self) else { return false }
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        return (try? data.write(to: file, options: .atomic)) != nil
    }
}

public extension Ledger {
    /// Two months is enough for a week of bars and the month so far.
    func daily(now: Date = .now, _ cal: Calendar = .current) -> DailySpend {
        let from = cal.date(byAdding: .day, value: -62, to: cal.startOfDay(for: now))!
        let recent = txns.filter { $0.date >= from && $0.spent != 0 }
        func perDay(_ rows: [Txn]) -> [DailySpend.Day] {
            Dictionary(grouping: rows) { cal.startOfDay(for: $0.date) }.map { .init(date: $0.key, paise: $0.value.reduce(0) { $0 + $1.spent }) }.sorted { $0.date < $1.date }
        }
        return DailySpend(days: perDay(recent), budget: budget, everyday: budget.map { b in perDay(recent.filter(b.counts)) })
    }
}
