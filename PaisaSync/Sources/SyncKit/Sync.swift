import Foundation
import PaisaCore

/// Counts only, so this file can be read by anyone helping without showing a single message.
public struct Status: Codable, Equatable {
    public enum State: String, Codable { case needsAccess, phoneAway, sent, nothingNew, failed }
    public var state: State
    public var at: Date
    public var businessTexts = 0
    public var payments = 0
    public var banks: [String: [String: Int]] = [:]
    public var oldest: Date?
    public var newest: Date?
    public var detail: String?
}

/// One pass: find new payments, hand them to the phone, remember how far it got.
public struct Sync {
    let store: MessagesStore, folder: URL
    let deliver: (URL) throws -> Void

    public init(store: MessagesStore, folder: URL, deliver: @escaping (URL) throws -> Void) {
        self.store = store; self.folder = folder; self.deliver = deliver
    }

    private var bookmark: URL { folder.appending(path: "last-row.txt") }

    @discardableResult
    public func run(now: Date = .now) throws -> Status {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        let status = pass(now)
        let e = JSONEncoder(); e.dateEncodingStrategy = .iso8601; e.outputFormatting = [.prettyPrinted, .sortedKeys]
        try e.encode(status).write(to: folder.appending(path: "status.json"), options: .atomic)
        return status
    }

    private func pass(_ now: Date) -> Status {
        let from = (try? String(contentsOf: bookmark, encoding: .utf8)).flatMap { Int64($0) } ?? 0
        let scan: Scan
        do { scan = try store.payments(after: from) } catch {
            switch error {
            case .noAccess: return Status(state: .needsAccess, at: now)
            case .unreadable(let why): return Status(state: .failed, at: now, detail: why)
            }
        }
        var status = Status(state: .nothingNew, at: now, businessTexts: scan.fromBusinesses, payments: scan.payments.count, banks: scan.banks, oldest: scan.oldest, newest: scan.newest)
        do {
            if !scan.payments.isEmpty {
                let file = folder.appending(path: "\(Int(now.timeIntervalSince1970))-\(scan.lastRow).json")
                // The words are on this disk only while they are being copied.
                defer { try? FileManager.default.removeItem(at: file) }
                try JSONEncoder().encode(scan.payments).write(to: file, options: .atomic)
                do { try deliver(file) } catch { status.state = .phoneAway; status.detail = "\(error)"; return status }
                status.state = .sent
            }
            // Only after the phone has it, so a failed copy is tried again next time.
            try String(scan.lastRow).write(to: bookmark, atomically: true, encoding: .utf8)
        } catch { status.state = .failed; status.detail = "\(error)" }
        return status
    }
}
