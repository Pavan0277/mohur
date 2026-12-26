import Foundation

/// Reads what the import shortcut sends, a JSON export, or messages pasted by hand.
public enum ImportFormat {
    /// Each message from the shortcut: this marker, then id, date and sender lines, then the message itself.
    public static let marker = "@@paisa"

    private struct Row: Decodable { var id: String?; var date: String?; var sender: String?; var text: String }

    public static func alerts(from payload: String) -> [RawAlert] {
        if payload.contains(marker) { return payload.components(separatedBy: marker).dropFirst().compactMap(record) }
        if payload.first(where: { !$0.isWhitespace }) == "[", let rows = try? JSONDecoder().decode([Row].self, from: Data(payload.utf8)) {
            return rows.map { alert(id: $0.id, date: $0.date.flatMap(date), sender: $0.sender, text: $0.text) }
        }
        return payload.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n\n")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            .map { alert(id: nil, date: nil, sender: nil, text: $0) }
    }

    private static func record(_ s: String) -> RawAlert? {
        var lines = s.trimmingCharacters(in: .newlines).components(separatedBy: "\n")
        var fields: [String: String] = [:]
        for name in ["id", "date", "from"] {
            guard let l = lines.first, l.hasPrefix(name + ":") else { continue }
            fields[name] = String(l.dropFirst(name.count + 1)).trimmingCharacters(in: .whitespaces)
            lines.removeFirst()
        }
        let body = lines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty else { return nil }
        return alert(id: fields["id"], date: fields["date"].flatMap(date), sender: fields["from"], text: body)
    }

    private static func alert(id: String?, date: Date?, sender: String?, text: String) -> RawAlert {
        func clean(_ s: String?) -> String? { s.flatMap { $0.isEmpty ? nil : $0 } }
        return RawAlert(id: clean(id), text: text, sender: clean(sender), receivedAt: date, channel: .sms, origin: .imported)
    }

    static func date(_ s: String) -> Date? {
        if let d = try? Date(s, strategy: .iso8601) { return d }
        if let d = try? Date(s, strategy: Date.ISO8601FormatStyle(includingFractionalSeconds: true)) { return d }
        guard let find = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.date.rawValue) else { return nil }
        return find.firstMatch(in: s, range: NSRange(s.startIndex..., in: s))?.date
    }
}
