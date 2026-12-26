import Foundation

/// The only SMS senders Paisa listens to. Everyone else, spam included, is ignored.
public enum MyBanks {
    /// BCCB (Bassein Catholic Co-operative Bank) and ICICI Bank, as in "AD-BCCBNK-S" and "ICICIT-S".
    public static let banks: Set<String> = ["BCCBNK", "ICICIT"]
    /// Sender code to wallet. These also text about other things, so only their wallet or prepaid card messages count.
    public static let wallets = ["JUSPAY": "Amazon Pay", "QCAMZN": "Amazon Pay", "MOBIKW": "MobiKwik", "PAYZAP": "PayZapp", "IPAYTM": "Paytm", "PYTMBK": "Paytm", "YESBNK": "Yes Bank"]

    private static let walletWords = Rx(#"\bwallet\b|\bprepaid card\b|\bapay balance\b"#)
    static func isWallet(_ text: NSString) -> Bool { walletWords.test(text) }

    public static func accepts(_ a: RawAlert) -> Bool {
        guard let code = a.senderCode else { return false }
        return banks.contains(code) || (wallets[code] != nil && isWallet(a.text as NSString))
    }
}

public extension RawAlert {
    /// "JD-ICICIT-S" is ICICIT. Nil for people and email addresses.
    var senderCode: String? { Banks.code(sender) }
}

enum Banks {
    /// (display name, fragment of the SMS header / email domain / bundle ID, name as written in the text)
    private static let table: [(name: String, code: String, text: String)] = [
        ("BCCB", "bccb", "bassein catholic|\\bbccb\\b"), ("SBI Card", "sbicrd|sbicard", "sbi (?:credit )?card"),
        ("HDFC Bank", "hdfc", "hdfc"), ("ICICI Bank", "icici", "icici"), ("Axis Bank", "axis", "axis bank"),
        ("Kotak", "kotak", "kotak"), ("SBI", "sbi", "\\bsbi\\b|state bank"), ("Canara Bank", "canbnk|canara", "canara"),
        ("PNB", "pnb", "\\bpnb\\b|punjab national"), ("Bank of Baroda", "bobtxn|bobsms|bobcrd|bobfin|barod|bobone", "bank of baroda|\\bbob\\b"),
        ("Union Bank", "union", "union bank"), ("IDFC FIRST", "idfc", "idfc"), ("IndusInd", "indus", "indusind"),
        ("Yes Bank", "yesb", "yes bank"), ("Federal Bank", "fedbnk|federal", "federal bank"), ("IDBI Bank", "idbi", "idbi"),
        ("Bank of India", "boiind|bankofindia", "bank of india|\\bboi\\b"), ("Central Bank", "centbk|cbin", "central bank"),
        ("Indian Bank", "indbnk|indianbank", "indian bank"), ("RBL Bank", "rbl", "\\brbl\\b"), ("AU Bank", "aubank|aubnk", "au (?:small finance )?bank"),
        ("Indian Overseas", "iobchn|iob", "indian overseas|\\biob\\b"), ("Standard Chartered", "scbank|scbl|stanc", "standard chartered|stanchart"),
        ("HSBC", "hsbc", "\\bhsbc\\b"), ("Amex", "amex|americanexpress", "american express|\\bamex\\b"), ("DBS", "dbs", "\\bdbs\\b|digibank"),
        ("Bandhan Bank", "bandhn|bandhan", "bandhan"), ("UCO Bank", "ucobnk|ucobk", "\\buco\\b"), ("Karnataka Bank", "karbnk|ktkbnk", "karnataka bank"),
        ("KVB", "kvbank|kvb", "karur vysya|\\bkvb\\b"), ("South Indian Bank", "sibsms|sibl", "south indian bank"),
        ("Airtel Bank", "airbnk", "airtel payments bank"), ("India Post Bank", "ippb", "\\bippb\\b"), ("OneCard", "onecrd|onecard", "onecard"),
        ("Jupiter", "jupitr|jupiter", "jupiter"), ("slice", "slice", "\\bslice\\b"),
    ]
    private static let compiled = table.map { (name: $0.name, code: Rx($0.code), text: Rx($0.text)) }

    /// Some phones show the header without its two-letter operator prefix.
    private static let header = Rx(#"^(?:[A-Z]{2}-)?((?=[0-9]*[A-Z])[A-Z0-9]{3,9})(?:-[A-Z])?$"#)
    /// "by UPI/DR/634512345678/AXIS BANK LTD Clear bal": a name in there is the payee's, not this bank's.
    private static let narration = Rx(#"\bby\s+(?!rs\b|inr\b|₹|\d)[^\n]+?(?=\s(?:\w+\s+)?bal(?:ance)?\b)"#)

    /// The sender's own code, for a bank not in the table: "AD-XYZBNK-S" is XYZBNK until the user renames it.
    static func code(_ sender: String?) -> String? { sender.flatMap { header.first($0 as NSString)?.group(1)?.uppercased() } }

    static func withoutNarration(_ s: NSString) -> NSString {
        guard let n = narration.first(s) else { return s }
        return s.replacingCharacters(in: NSRange(location: n.start, length: n.end - n.start), with: "") as NSString
    }

    /// Trust the sender first: the text often names the *other* person's bank too.
    static func identify(sender: String?, text: NSString) -> String? {
        if let s = sender as NSString?, s.length > 0, let hit = compiled.first(where: { $0.code.test(s) }) { return hit.name }
        return compiled.compactMap { b in b.text.first(text).map { (b.name, $0.start) } }.min { $0.1 < $1.1 }?.0
    }
}
