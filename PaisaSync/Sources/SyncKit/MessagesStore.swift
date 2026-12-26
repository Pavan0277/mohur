import Foundation
import PaisaCore
import SQLite3

public enum StoreError: Error, Equatable { case noAccess, unreadable(String) }

/// What one pass over the Messages database found. Everything but the payments themselves is a count.
public struct Scan {
    public var payments: [RawAlert] = []
    public var fromBusinesses = 0
    /// Senders that look like one of the user's banks, with how many texts were payments and why the rest were not.
    public var banks: [String: [String: Int]] = [:]
    /// Wording of what was left out, with everything but banking words masked.
    public var ignored: [String: Int] = [:]
    /// Highest row looked at. Rows are numbered as they arrive on this Mac, so late iCloud history still counts as new.
    public var lastRow: Int64
    public var newest: Date?
    public var oldest: Date?
}

/// Reads the Mac's copy of Messages. Opens it read-only and never looks at chats with people.
public struct MessagesStore {
    let path: String
    public init(path: String) { self.path = path }
    private static let known = MyBanks.banks.union(MyBanks.wallets.keys)

    public func payments(after row: Int64) throws(StoreError) -> Scan {
        var db: OpaquePointer?
        defer { sqlite3_close(db) }
        let opened = sqlite3_open_v2(path, &db, SQLITE_OPEN_READONLY, nil)
        guard opened == SQLITE_OK else { throw problem(opened, db) }
        sqlite3_busy_timeout(db, 5000)

        // Banks text from names such as AD-HDFCBK-S. People have a number or an email address, and those rows are never selected.
        let sql = """
        SELECT m.ROWID, m.guid, m.text, m.attributedBody, m.date, h.id FROM message m JOIN handle h ON h.ROWID = m.handle_id
        WHERE m.ROWID > ? AND m.is_from_me = 0 AND h.id GLOB '*[A-Za-z]*' AND h.id NOT LIKE '%@%' ORDER BY m.ROWID
        """
        var q: OpaquePointer?
        defer { sqlite3_finalize(q) }
        let prepared = sqlite3_prepare_v2(db, sql, -1, &q, nil)
        guard prepared == SQLITE_OK else { throw problem(prepared, db) }
        sqlite3_bind_int64(q, 1, row)

        var scan = Scan(lastRow: row)
        var step = sqlite3_step(q)
        while step == SQLITE_ROW {
            defer { step = sqlite3_step(q) }
            scan.lastRow = sqlite3_column_int64(q, 0)
            scan.fromBusinesses += 1
            guard let body = string(q, 2).flatMap({ $0.isEmpty ? nil : $0 }) ?? blob(q, 3).flatMap(AttributedBody.text) else { continue }
            let alert = RawAlert(id: string(q, 1), text: body, sender: string(q, 5), receivedAt: Self.date(sqlite3_column_int64(q, 4)), origin: .imported)
            guard let code = alert.senderCode else { continue }
            guard Self.known.contains(where: { $0.prefix(4) == code.prefix(4) }) else {
                let why = alert.ignoredBecause
                if why == nil || body.contains(#/wallet|slice|amazon|apay|prepaid/#.ignoresCase()) || code.contains(#/SLICE|SLC|NESF|AMZ|AMAZ|APAY/#) {
                    scan.ignored["\(code) | Other sender, \(why?.rawValue ?? "payment") | \(Mask.apply(body))", default: 0] += 1
                }
                continue
            }
            let why = MyBanks.accepts(alert) ? alert.ignoredBecause : .otherSender
            scan.banks[code, default: [:]][why?.rawValue ?? "Payment", default: 0] += 1
            if let why { scan.ignored["\(code) | \(why.rawValue)\(why == .otherSender && alert.isPayment ? ", payment" : "") | \(Mask.apply(body))", default: 0] += 1 }
            guard why == nil else { continue }
            scan.payments.append(alert)
            if let d = alert.receivedAt { scan.oldest = min(scan.oldest ?? d, d); scan.newest = max(scan.newest ?? d, d) }
        }
        guard step == SQLITE_DONE else { throw problem(step, db) }
        return scan
    }

    /// Nanoseconds since 2001, or seconds in rows written before macOS High Sierra.
    static func date(_ raw: Int64) -> Date? {
        raw == 0 ? nil : Date(timeIntervalSinceReferenceDate: raw > 100_000_000_000 ? Double(raw) / 1e9 : Double(raw))
    }

    private func problem(_ code: Int32, _ db: OpaquePointer?) -> StoreError {
        // Without Full Disk Access, macOS refuses even though the file is there.
        if code == SQLITE_AUTH { return .noAccess }
        let file = open(path, O_RDONLY)
        if file < 0, errno == EPERM { return .noAccess }
        if file >= 0 { close(file) }
        return .unreadable(db.map { String(cString: sqlite3_errmsg($0)) } ?? "code \(code)")
    }

    private func string(_ q: OpaquePointer?, _ i: Int32) -> String? { sqlite3_column_text(q, i).map { String(cString: $0) } }
    private func blob(_ q: OpaquePointer?, _ i: Int32) -> Data? {
        sqlite3_column_blob(q, i).map { Data(bytes: $0, count: Int(sqlite3_column_bytes(q, i))) }
    }
}

/// Newer messages keep their words only inside an archived NSAttributedString.
/// The text is read straight out of the bytes: unarchiving would let a message choose which classes get created.
enum AttributedBody {
    static func text(_ d: Data) -> String? {
        let b = [UInt8](d)
        guard let name = d.range(of: Data("NSString".utf8)), let plus = b[name.upperBound...].prefix(12).firstIndex(of: 0x2B) else { return nil }
        var i = plus + 1
        func number(_ bytes: Int) -> Int? {
            guard i + bytes <= b.count else { return nil }
            defer { i += bytes }
            return (0..<bytes).reduce(0) { $0 | Int(b[i + $1]) << (8 * $1) }
        }
        guard let first = number(1) else { return nil }
        let count: Int? = switch first { case 0x81: number(2); case 0x82: number(4); default: first }
        guard let count, count >= 0, count <= b.count - i else { return nil }
        // U+FFFC stands where an attachment or link preview sat.
        let s = String(decoding: b[i..<i + count], as: UTF8.self).replacingOccurrences(of: "\u{FFFC}", with: "")
        return s.isEmpty ? nil : s
    }
}
