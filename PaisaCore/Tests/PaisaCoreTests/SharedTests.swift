import Foundation
import Testing
@testable import PaisaCore

/// The made-up texts in `shared/texts.json`, which the Android app is tested with too.
struct SharedText: Decodable, Sendable, CustomTestStringConvertible {
    let name: String?, sender: String?, text: String
    let ignored: String?
    let amount: Int64?, direction: String?, bank: String?, tail: String?, merchant: String?, reference: String?, balance: Int64?
    var testDescription: String { name ?? text }

    static let all: [SharedText] = {
        let repo = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../..")
        return try! JSONDecoder().decode([SharedText].self, from: Data(contentsOf: repo.appending(path: "shared/texts.json")))
    }()
}

@Test(arguments: SharedText.all) func readsLikeAndroid(_ t: SharedText) throws {
    if let why = t.ignored {
        guard case .ignored(let got) = Parser.parse(sms(t.text, t.sender)) else { Issue.record("Read as money: \(t.text)"); return }
        // A due notice counts as either "bill" or "not yet"; both keep it out of the totals.
        #expect("\(got)" == why || ["bill", "request"].contains(why) && got == .notYet)
        return
    }
    let p = try parsed(t.text, t.sender)
    #expect(p.amount == t.amount)
    #expect(p.currency == "INR")
    #expect(p.direction.rawValue == t.direction)
    if let b = t.bank { #expect(p.bank == b) }
    if let e = t.tail { #expect(p.hint?.tail == e) }
    if let m = t.merchant { #expect(p.merchant == m) }
    if let r = t.reference { #expect(p.reference == r) }
    if let b = t.balance { #expect(p.balance == b) }
}
