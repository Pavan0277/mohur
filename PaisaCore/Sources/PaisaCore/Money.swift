import Foundation

public enum Money {
    /// "₹1,25,000.50". Whole rupees drop the paise.
    public static func text(_ paise: Int64, currency: String = "INR", paiseAlways: Bool = false) -> String {
        let (whole, part) = split(paise)
        let symbol = currency == "INR" ? "₹" : currency + " "
        return (paise < 0 ? "−" : "") + symbol + whole + (part == "00" && !paiseAlways ? "" : "." + part)
    }

    /// Indian grouping done on integers, so no rounding can creep in.
    public static func split(_ paise: Int64) -> (rupees: String, paise: String) {
        let v = paise.magnitude
        var digits = String(v / 100)
        var out = String(digits.suffix(3)); digits = String(digits.dropLast(3))
        while !digits.isEmpty { out = digits.suffix(2) + "," + out; digits = String(digits.dropLast(2)) }
        return (out, String(format: "%02d", Int(v % 100)))
    }

    /// Whole rupees for headings.
    public static func rounded(_ paise: Int64) -> String { text((paise + (paise < 0 ? -50 : 50)) / 100 * 100) }

    public static func paise(from typed: String) -> Int64? { Parser.paise(typed.trimmingCharacters(in: .whitespaces)) }
}
