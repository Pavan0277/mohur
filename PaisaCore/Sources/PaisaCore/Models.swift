import Foundation

public enum Direction: String, Codable, Sendable { case debit, credit }

/// What a movement of money means for the month. Only `.spending` counts as spent.
public enum Kind: String, Codable, Sendable, CaseIterable {
    case spending, income, refund, transfer, investment
}

public enum Category: String, Codable, Sendable, CaseIterable {
    case food, groceries, travel, shopping, bills, health, entertainment, home, education, people, other
}

public enum Channel: String, Codable, Sendable { case sms, email, notification, manual }
public enum Origin: String, Codable, Sendable { case live, imported }

/// Why a transaction is waiting for the user.
public enum Review: String, Codable, Sendable {
    case category, possibleDuplicate, possibleTransfer, account, currency
    /// Money from someone that could be their share of a payment. Worked out from `paybacks()`, never saved.
    case payback
}

/// One alert exactly as it arrived.
public struct RawAlert: Codable, Sendable, Hashable {
    public var id: String?
    public var text: String
    public var sender: String?
    /// `nil` when the import had no timestamp; the date in the text is used instead.
    public var receivedAt: Date?
    public var channel: Channel
    public var origin: Origin

    public init(id: String? = nil, text: String, sender: String? = nil, receivedAt: Date?,
                channel: Channel = .sms, origin: Origin = .live) {
        self.id = id; self.text = text; self.sender = sender
        self.receivedAt = receivedAt; self.channel = channel; self.origin = origin
    }
}

/// An account number fragment as printed in an alert, e.g. "XX107" or "Card 8214".
public struct AccountHint: Codable, Sendable, Hashable {
    public var tail: String
    public var isCard: Bool
    public init(tail: String, isCard: Bool) { self.tail = tail; self.isCard = isCard }

    /// Prepaid cards and wallets print no number, so the kind stands in for one within the same bank.
    static let prepaid = AccountHint(tail: "prepaid", isCard: true)
    static let wallet = AccountHint(tail: "wallet", isCard: false)
    public var isNumber: Bool { tail.allSatisfy(\.isNumber) }

    /// Banks print 3, 4 or 6 digits of the same number, so compare by suffix.
    func matches(_ other: AccountHint) -> Bool {
        isCard == other.isCard && (tail.hasSuffix(other.tail) || other.tail.hasSuffix(tail))
    }
}

public struct Account: Identifiable, Codable, Sendable, Hashable {
    public enum Style: String, Codable, Sendable { case bank, creditCard }
    public let id: UUID
    public var bank: String?
    public var name: String
    public var style: Style
    /// Every number this account is known by: account number, debit card, old card.
    public var hints: [AccountHint]
}

public struct Source: Codable, Sendable, Hashable {
    public var messageID: String?
    public var fingerprint: UInt64
    public var channel: Channel
    public var origin: Origin
    public var receivedAt: Date
    public var sender: String?
    public var text: String
}

public struct Txn: Identifiable, Codable, Sendable, Hashable {
    public let id: UUID
    /// Hundredths of `currency`: paise for INR.
    public var amount: Int64
    public var currency: String
    public var direction: Direction
    public var kind: Kind
    public var category: Category
    public var merchant: String
    /// Stable identity used by rules. Empty when the alert named nobody.
    public var merchantKey: String
    public var reference: String?
    public var date: Date
    public var accountID: UUID?
    public var balanceAfter: Int64?
    /// Amount returned by linked refunds and by friends paying their share.
    public var refunded: Int64 = 0
    /// The other leg of an own transfer, or the payment a refund belongs to.
    public var linkedID: UUID?
    public var review: Review?
    public var note: String = ""
    /// The user changed kind or category by hand; never overwrite it.
    public var edited = false
    /// Taken for a friend's share without asking. Cleared once the user says what it was.
    public var matched: Bool?
    public var sources: [Source]

    public var isRupees: Bool { currency == "INR" }

    /// Contribution to "spent this month", in paise.
    public var spent: Int64 {
        guard isRupees else { return 0 }
        switch kind {
        case .spending: return amount - refunded
        case .refund: return linkedID == nil ? -amount : 0
        default: return 0
        }
    }
}

public struct Rule: Codable, Sendable, Hashable {
    public var category: Category
    public var kind: Kind
}

public struct LogEntry: Codable, Sendable, Hashable, Identifiable {
    public let id: UUID
    public var date: Date
    public var channel: Channel
    public var sender: String?
    public var outcome: String
    /// Only kept for alerts we could not read. Ignored texts can hold OTPs, so they are never stored.
    public var text: String?
}
