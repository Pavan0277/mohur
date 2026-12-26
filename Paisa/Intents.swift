import AppIntents
import PaisaCore

enum AlertSource: String, AppEnum {
    case sms, email, notification
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Alert type"
    static let caseDisplayRepresentations: [AlertSource: DisplayRepresentation] = [.sms: "SMS", .email: "Email", .notification: "App notification"]
}

/// Runs from an automation whenever a bank message arrives. Never opens the app.
struct LogPaymentAlert: AppIntent {
    static let title: LocalizedStringResource = "Log Payment Alert"
    static let description = IntentDescription("Reads one bank SMS, email or app notification and saves the payment in Mohur. Anything that isn't a payment is ignored.")
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Text", inputConnectionBehavior: .connectToPreviousIntentResult) var text: String
    @Parameter(title: "Type", default: .sms) var source: AlertSource
    @Parameter(title: "Sender") var sender: String?
    @Parameter(title: "Received") var received: Date?

    static var parameterSummary: some ParameterSummary {
        Summary("Log \(\.$text) as \(\.$source)") { \.$sender; \.$received }
    }

    func perform() async throws -> some IntentResult {
        let channel: Channel = switch source { case .sms: .sms; case .email: .email; case .notification: .notification }
        _ = try await Vault.shared.ingest([RawAlert(text: text, sender: sender, receivedAt: received ?? .now, channel: channel, origin: .live)])
        return .result()
    }
}

/// Takes thousands of messages in one go from the import shortcut.
struct ImportMessages: AppIntent {
    static let title: LocalizedStringResource = "Import Messages"
    static let description = IntentDescription("Adds old bank messages to Mohur. Safe to run again: messages already imported are skipped.")
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Messages", inputConnectionBehavior: .connectToPreviousIntentResult) var messages: [String]

    static var parameterSummary: some ParameterSummary { Summary("Import \(\.$messages)") }

    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let alerts = messages.flatMap(ImportFormat.alerts(from:))
        let s = try await Vault.shared.ingest(alerts)
        if alerts.isEmpty { await Vault.shared.edit { $0.noteImport(s, of: []) } }
        let line = s.line
        return .result(value: line, dialog: "\(line)")
    }
}

extension ImportSummary {
    var line: String {
        guard read > 0 else { return "No messages came through." }
        func n(_ count: Int, _ word: String) -> String { "\(count.formatted()) \(word)\(count == 1 ? "" : "s")" }
        var parts = ["Read \(n(read, "message")) and found \(n(added, "new payment"))."]
        if merged > 0 { parts.append("Repeats of a saved payment: \(merged.formatted()).") }
        if alreadySeen > 0 { parts.append("Already imported: \(alreadySeen.formatted()).") }
        if unreadable > 0 { parts.append("Looked like payments but could not be read: \(unreadable.formatted()).") }
        return parts.joined(separator: " ")
    }
}
