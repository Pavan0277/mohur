import Foundation
import PaisaCore
import SQLite3
import Testing
@testable import SyncKit

/// Every message here is invented.
private struct Row { var from: String, text: String?, body: Data? = nil, mine = false }

private func fixture(_ rows: [Row]) throws -> (path: String, folder: URL) {
    let dir = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    let path = dir.appending(path: "chat.db").path
    try add(rows, to: path, create: true)
    return (path, dir.appending(path: "state"))
}

private func add(_ rows: [Row], to path: String, create: Bool = false) throws {
    var db: OpaquePointer?
    #expect(sqlite3_open(path, &db) == SQLITE_OK); defer { sqlite3_close(db) }
    if create {
        sqlite3_exec(db, "CREATE TABLE handle(ROWID INTEGER PRIMARY KEY, id TEXT); CREATE TABLE message(ROWID INTEGER PRIMARY KEY AUTOINCREMENT, guid TEXT, text TEXT, attributedBody BLOB, date INTEGER, is_from_me INTEGER, handle_id INTEGER);", nil, nil, nil)
    }
    let keep = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
    for r in rows {
        var q: OpaquePointer?
        sqlite3_prepare_v2(db, "INSERT INTO handle(id) VALUES(?)", -1, &q, nil); sqlite3_bind_text(q, 1, r.from, -1, keep); sqlite3_step(q); sqlite3_finalize(q)
        let handle = sqlite3_last_insert_rowid(db)
        sqlite3_prepare_v2(db, "INSERT INTO message(guid,text,attributedBody,date,is_from_me,handle_id) VALUES(?,?,?,?,?,?)", -1, &q, nil)
        sqlite3_bind_text(q, 1, UUID().uuidString, -1, keep)
        if let t = r.text { sqlite3_bind_text(q, 2, t, -1, keep) }
        if let b = r.body { _ = b.withUnsafeBytes { sqlite3_bind_blob(q, 3, $0.baseAddress, Int32(b.count), keep) } }
        sqlite3_bind_int64(q, 4, 820_000_000_000_000_000 + handle * 1_000_000_000); sqlite3_bind_int(q, 5, r.mine ? 1 : 0); sqlite3_bind_int64(q, 6, handle)
        #expect(sqlite3_step(q) == SQLITE_DONE); sqlite3_finalize(q)
    }
}

@available(macOS, deprecated: 10.13)
private func archived(_ s: String) -> Data { NSArchiver.archivedData(withRootObject: NSMutableAttributedString(string: s)) }

private let paid = "Rs.250.00 debited from A/C *4819 to SWIGGY on 26-12-26. UPI Ref 634512345678"

@available(macOS, deprecated: 10.13)
@Test func readsWordsKeptOnlyInTheArchive() {
    for s in ["Hi", paid, String(repeating: "₹ भुगतान ", count: 30), String(repeating: "x", count: 70_000)] { #expect(AttributedBody.text(archived(s)) == s) }
    #expect(AttributedBody.text(Data("NSString+".utf8) + [0x82, 0xFF, 0xFF, 0xFF, 0x7F]) == nil)
    #expect(AttributedBody.text(Data()) == nil)
}

@available(macOS, deprecated: 10.13)
@Test func onlyBankPaymentsAreTaken() throws {
    let f = try fixture([
        Row(from: "AD-BCCBNK-S", text: paid),
        Row(from: "ICICIT-S", text: nil, body: archived("ICICI Bank Acct XX107 debited for Rs 900.00 on 26-Dec-26; PRIYA S credited. UPI:634512345679. Call 18001234567 for dispute.")),
        Row(from: "+919800000000", text: "I sent Rs.500 to you, received?"),
        Row(from: "friend@example.com", text: "Rs.700 debited from my A/C 1234 today"),
        Row(from: "AD-BCCBNK-S", text: "123456 is your OTP for txn of Rs.500.00 at AMAZON. Do not share it."),
        Row(from: "JK-OFFERS-P", text: "Flat 50% off this weekend"),
        Row(from: "AD-YESBNK-S", text: paid),
        Row(from: "JD-ICICIT-P", text: "Get a pre-approved loan. Rs.50,000 credited in minutes. Apply now"),
        Row(from: "AD-BCCBNK-S", text: paid, mine: true),
    ])
    let scan = try MessagesStore(path: f.path).payments(after: 0)
    #expect(scan.payments.map(\.sender) == ["AD-BCCBNK-S", "ICICIT-S"])
    #expect(scan.banks["BCCBNK"] == ["Payment": 1, "One-time password": 1]); #expect(scan.banks["YESBNK"] == ["Not from one of your banks": 1])
    #expect(scan.payments.allSatisfy { $0.id != nil && $0.receivedAt != nil && $0.origin == .imported })
}

@Test func triesAgainWhenThePhoneIsAwayAndNeverSendsTwice() throws {
    struct Away: Error {}
    let f = try fixture([Row(from: "AD-BCCBNK-S", text: paid)])
    var sent: [[RawAlert]] = [], away = true
    let sync = Sync(store: MessagesStore(path: f.path), folder: f.folder) { url in
        if away { throw Away() }
        sent.append(try JSONDecoder().decode([RawAlert].self, from: Data(contentsOf: url)))
    }
    #expect(try sync.run().state == .phoneAway)
    away = false
    #expect(try sync.run().state == .sent)
    #expect(try sync.run().state == .nothingNew)
    try add([Row(from: "AD-BCCBNK-S", text: paid.replacingOccurrences(of: "250", with: "75"))], to: f.path)
    #expect(try sync.run().payments == 1)
    #expect(sent.map(\.count) == [1, 1])
    // No message text is left behind, only the bookmark and the counts.
    #expect(try FileManager.default.contentsOfDirectory(atPath: f.folder.path).sorted() == ["last-row.txt", "status.json"])
    #expect(try !String(contentsOf: f.folder.appending(path: "status.json"), encoding: .utf8).contains("SWIGGY"))
}

@Test func missingDatabaseIsAFailureNotAnEmptyResult() throws {
    let sync = Sync(store: MessagesStore(path: "/nonexistent/chat.db"), folder: FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)) { _ in }
    #expect(try sync.run().state == .failed)
}

@Test func maskHidesNamesAndNumbers() {
    #expect(Mask.apply("Rs 250.00 will be debited from A/c XX107 for RAJU TEA STALL on 26-Dec-26, UPI 634512345678") == "Rs 999.99 will be debited from A/c W999 for W+ on 99-W-99, UPI 999999999999")
}
