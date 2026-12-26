import Foundation

/// Precompiled, case-insensitive pattern. NSRegularExpression is several times faster than
/// Swift Regex here, which matters when importing thousands of messages at once.
struct Rx: Sendable {
    let re: NSRegularExpression

    init(_ pattern: String) {
        // Patterns are literals in this module and covered by tests.
        re = try! NSRegularExpression(pattern: pattern, options: [.caseInsensitive])
    }

    struct Hit {
        let range: NSRange
        let groups: [String?]
        var start: Int { range.location }
        var end: Int { range.location + range.length }
        func group(_ i: Int) -> String? { i < groups.count ? groups[i] : nil }
    }

    func first(_ s: NSString, from: Int = 0) -> Hit? {
        guard from <= s.length else { return nil }
        return re.firstMatch(in: s as String, range: NSRange(location: from, length: s.length - from))
            .map { Self.hit($0, s) }
    }

    func all(_ s: NSString) -> [Hit] {
        re.matches(in: s as String, range: NSRange(location: 0, length: s.length)).map { Self.hit($0, s) }
    }

    func test(_ s: NSString) -> Bool { first(s) != nil }

    private static func hit(_ m: NSTextCheckingResult, _ s: NSString) -> Hit {
        Hit(range: m.range, groups: (0..<m.numberOfRanges).map {
            let r = m.range(at: $0)
            return r.location == NSNotFound ? nil : s.substring(with: r)
        })
    }
}

/// FNV-1a. `Hasher` is seeded per launch, so it cannot be stored.
func fingerprint(_ text: String) -> UInt64 {
    var h: UInt64 = 0xcbf2_9ce4_8422_2325
    for b in text.lowercased().split(whereSeparator: \.isWhitespace).joined(separator: " ").utf8 {
        h = (h ^ UInt64(b)) &* 0x100_0000_01b3
    }
    return h
}
