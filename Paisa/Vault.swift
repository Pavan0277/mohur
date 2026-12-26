import Foundation
import PaisaCore
import WidgetKit

/// The only owner of the ledger. Being an actor, it handles alerts one at a time, so two arriving together cannot both be "new".
actor Vault {
    static let shared = Vault()

    private let file = URL.applicationSupportDirectory.appending(path: "ledger.json")
    private let erased = URL.applicationSupportDirectory.appending(path: "erased.json")
    private var loaded: Ledger?

    /// Reads from disk once. Throws while iOS keeps the file locked (after a restart, before the first unlock), so it is never mistaken for a broken one.
    private func current() async throws -> Ledger {
        if let loaded { return loaded }
        var ledger = Ledger()
        if FileManager.default.fileExists(atPath: file.path) {
            let data = try Data(contentsOf: file)
            do { ledger = try JSONDecoder().decode(Ledger.self, from: data) }
            catch {
                // Set aside, never overwritten. If even that fails, stop here.
                let aside = file.deletingLastPathComponent().appending(path: "ledger-unreadable-\(Int(Date.now.timeIntervalSince1970)).json")
                try FileManager.default.moveItem(at: file, to: aside)
                await Book.shared.report("Your saved data could not be opened. It was kept as \(aside.lastPathComponent) and Mohur started fresh.")
            }
        }
        // Another call may have loaded it while this one was waiting.
        if let loaded { return loaded }
        // The sample shows other banks; real messages come from my banks and wallets only.
        if !ledger.isSample { ledger.onlyMyBanks = true }
        if ledger.reread() { try write(ledger) }
        loaded = ledger
        return ledger
    }

    func open() async { await attempt { await publish(try await current()) }; _ = erasedAt() }

    func ingest(_ alerts: [RawAlert]) async throws -> ImportSummary {
        var l = try await current()
        guard !alerts.isEmpty else { return l.ingest([]) }
        // Real messages never mix with the sample.
        if l.isSample { l = Ledger() }
        l.onlyMyBanks = true
        let summary = l.ingest(alerts)
        if alerts.contains(where: { $0.origin == .imported }) { l.noteImport(summary, of: alerts) }
        try await commit(l)
        return summary
    }

    /// Payments Paisa Sync copied over from the Mac. Each file goes only once its payments are saved.
    func collect() async {
        // Launch, wake-up and the open screen can all ask at once; they share one pass, or they would race to remove the same file.
        if let collecting { return await collecting.value }
        let pass = Task { await readInbox() }
        collecting = pass
        await pass.value
        collecting = nil
    }
    private var collecting: Task<Void, Never>?

    private func readInbox() async {
        let inbox = URL.applicationSupportDirectory.appending(path: "Inbox")
        let files = ((try? FileManager.default.contentsOfDirectory(at: inbox, includingPropertiesForKeys: nil)) ?? []).filter { $0.pathExtension == "json" }
        guard !files.isEmpty else { return }
        await attempt {
            var done: [URL] = [], alerts: [RawAlert] = []
            for f in files {
                // One still being copied will not decode yet; it stays for next time.
                guard let batch = try? JSONDecoder().decode([RawAlert].self, from: Data(contentsOf: f)) else { continue }
                alerts += batch; done.append(f)
            }
            _ = try await ingest(alerts)
            for f in done { try FileManager.default.removeItem(at: f) }
        }
    }

    func edit(_ change: @Sendable (inout Ledger) -> Void) async {
        await attempt {
            var l = try await current()
            change(&l)
            try await commit(l)
        }
    }

    func showSample() async {
        var l = Ledger()
        _ = l.ingest(SampleData.alerts())
        l.isSample = true
        let sample = l
        await attempt { try await commit(sample) }
    }

    /// Real payments are set aside for a week first, so one wrong tap can be undone.
    func erase() async {
        await attempt {
            let l = try await current()
            if !l.isSample, !l.txns.isEmpty { try write(l, to: erased) }
            try await commit(Ledger())
        }
    }

    func undoErase() async {
        await attempt {
            var l = try await current()
            if l.isSample { l = Ledger() }
            l.onlyMyBanks = true
            l.bringBack(try JSONDecoder().decode(Ledger.self, from: Data(contentsOf: erased)))
            try await commit(l)
            try FileManager.default.removeItem(at: erased)
        }
    }

    /// When the payments were erased, while they can still be brought back. A copy older than a week is removed.
    func erasedAt() -> Date? {
        guard let made = try? erased.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate else { return nil }
        if made.timeIntervalSinceNow > -7 * 86_400 { return made }
        try? FileManager.default.removeItem(at: erased)
        return nil
    }

    /// Nothing counts as saved, on screen or to Shortcuts, until it is on disk.
    private func commit(_ l: Ledger) async throws {
        try write(l)
        loaded = l
        await publish(l)
    }

    private func write(_ l: Ledger, to url: URL? = nil) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        // Readable after the first unlock, so alerts are still saved while the phone is locked in a pocket.
        try JSONEncoder().encode(l).write(to: url ?? file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    private func attempt(_ work: () async throws -> Void) async {
        do { try await work() } catch { await Book.shared.report("Your data could not be opened or saved: \(error.localizedDescription)") }
    }

    private func publish(_ l: Ledger) async {
        let daily = l.isSample ? DailySpend() : l.daily()
        if daily != DailySpend.load(), daily.save() { WidgetCenter.shared.reloadAllTimelines() }
        await Book.shared.receive(l)
    }
}
