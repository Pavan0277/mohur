import PaisaCore
import SwiftUI
import UniformTypeIdentifiers

/// Getting messages in, and settings.
struct CaptureView: View {
    @Environment(Book.self) private var book
    @Environment(AppLock.self) private var lock
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var picking = false
    @State private var erasing = false
    @State private var result: String?
    @State private var working = false
    @State private var erasedAt: Date?

    private let importShortcut = Bundle.main.url(forResource: "Import to Mohur", withExtension: "shortcut")
    private let liveShortcut = Bundle.main.url(forResource: "Catch new payments", withExtension: "shortcut")

    var body: some View {
        NavigationStack {
            List {
                if book.mayRead { messages } else {
                    Section {
                        NavigationLink { AskFirst() } label: { row("Bring in my messages", "See what Mohur reads, then decide", "text.bubble") }
                    }.panelRows()
                }

                Section("Privacy") {
                    NavigationLink("What Mohur can see") { PermissionView().toolbarTitleDisplayMode(.inline) }
                    Toggle("Lock with Face ID", isOn: .init(get: { lock.enabled }, set: { on in Task { await lock.set(on) } })).tint(.green)
                    ShareLink(item: CSVFile(text: book.csv()), preview: SharePreview("Mohur.csv")) { Text("Export to a spreadsheet") }.disabled(book.isEmpty)
                    Button(book.ledger.isSample ? "Clear the sample" : "Erase everything", role: .destructive) { erasing = true }.disabled(book.isEmpty)
                    if let erasedAt {
                        Button { Task { await Vault.shared.undoErase(); self.erasedAt = await Vault.shared.erasedAt() } } label: {
                            row("Bring back erased payments", "Erased \(erasedAt.formatted(.relative(presentation: .named))), kept for 7 days", "arrow.uturn.backward")
                        }
                    }
                }.panelRows()
            }
            .onBlack()
            .tint(Tone.gold)
            .navigationTitle("Settings").toolbarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { TickButton { dismiss() } } }
            .task { erasedAt = await Vault.shared.erasedAt() }
            .fileImporter(isPresented: $picking, allowedContentTypes: [.plainText, .json, .commaSeparatedText]) { open($0) }
            .confirmationDialog(book.ledger.isSample ? "Clear the sample?" : "Erase every payment, account and rule?", isPresented: $erasing, titleVisibility: .visible) {
                Button(book.ledger.isSample ? "Clear" : "Erase", role: .destructive) { Task { await Vault.shared.erase() }; dismiss() }
            } message: { if !book.ledger.isSample { Text("You can bring them back from Settings for 7 days. After that they are gone. Your messages stay in the Messages app.") } }
        }
    }

    /// Everything that brings messages in. Hidden until the user has said yes.
    @ViewBuilder private var messages: some View {
        Section {
            if let importShortcut {
                ShareLink(item: importShortcut) { row("Get the import shortcut", "Choose Shortcuts, add it, then run it once", "square.and.arrow.down") }
            }
            HStack {
                row("Paste messages", "Copy them first, with a blank line between", "doc.on.clipboard")
                Spacer()
                PasteButton(payloadType: String.self) { read($0.joined(separator: "\n\n")) }.labelStyle(.titleOnly).buttonBorderShape(.capsule).tint(Color(.systemGray))
            }
            Button { picking = true } label: { row("Choose a file", "Text or JSON, one message per block", "doc") }
            if working { HStack(spacing: 10) { ProgressView(); Text("Reading messages").foregroundStyle(Color.secondary) } }
            if let result { Label(result, systemImage: "checkmark.circle.fill").font(.subheadline).foregroundStyle(Color.secondary) }
        } header: { Text("Old messages") } footer: { Text("Keep your iPhone unlocked while it runs. 4,000 messages take a minute or two. Run it again any time: messages already here are skipped.") }.panelRows()

        Section {
            if let liveShortcut {
                ShareLink(item: liveShortcut) { row("Get the live shortcut", "Choose Shortcuts, add it, then switch on all six automations", "bolt.fill") }
            }
            NavigationLink { LiveSetup() } label: { row("Set it up by hand", "For other words, email or app notifications", "slider.horizontal.3") }
            NavigationLink { CaptureLog() } label: { row("What arrived", lastSeen, "clock") }
        } header: { Text("New messages") } footer: { Text("The six switches are in Shortcuts, under Automation. If Shortcuts refuses to add one, turn on Private Sharing in Settings, Apps, Shortcuts.") }.panelRows()
    }

    private func row(_ title: String, _ detail: String, _ symbol: String) -> some View {
        Label { VStack(alignment: .leading, spacing: 2) { Text(title).foregroundStyle(.primary); Text(detail).font(.footnote).foregroundStyle(Color.secondary) } } icon: { Image(systemName: symbol).foregroundStyle(.primary) }
    }

    private var lastSeen: String {
        book.ledger.log.first.map { "Last one \($0.date.formatted(.relative(presentation: .named)))" } ?? "Nothing yet"
    }

    private func open(_ r: Result<URL, any Error>) {
        do {
            let url = try r.get()
            guard url.startAccessingSecurityScopedResource() else { result = "Mohur was not allowed to open that file."; return }
            defer { url.stopAccessingSecurityScopedResource() }
            read(try String(contentsOf: url, encoding: .utf8))
        } catch { result = "That file could not be read: \(error.localizedDescription)" }
    }

    private func read(_ text: String) {
        working = true; result = nil
        Task {
            let line: String
            do { line = try await Vault.shared.ingest(ImportFormat.alerts(from: text)).line } catch { line = "Nothing was saved: \(error.localizedDescription)" }
            withAnimation { working = false; result = line }
        }
    }
}

/// The permission page, reached from Settings before it was answered.
private struct AskFirst: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    var body: some View { PermissionView { book.allowed = true; dismiss() }.toolbarTitleDisplayMode(.inline) }
}

struct CSVFile: Transferable {
    let text: String
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .commaSeparatedText) { Data($0.text.utf8) }.suggestedFileName("Mohur.csv")
    }
}

struct LiveSetup: View {
    @Environment(\.openURL) private var openURL
    @State private var tested: String?
    private let steps: [(String, String)] = [
        ("Start a shortcut", "In Shortcuts, tap +, then Edit, then Automation. Choose Message, Email or Notification."),
        ("Say which ones", "For a message, change Sender to Message and type a word your bank uses, such as debited."),
        ("Add Mohur", "Search for Log Payment Alert. It should read Log Message. Tap the arrow, then Sender, and pick Message. Tap it again and choose Sender."),
        ("Match the type", "Leave SMS for messages. Choose Email or App notification for the others."),
    ]

    var body: some View {
        List {
            Section {
                ForEach(Array(steps.enumerated()), id: \.offset) { i, s in
                    HStack(alignment: .firstTextBaseline, spacing: 14) {
                        Text("\(i + 1)").font(.headline).monospacedDigit().foregroundStyle(Color.secondary).frame(width: 18)
                        VStack(alignment: .leading, spacing: 3) { Text(s.0).font(.body.weight(.medium)); Text(s.1).font(.subheadline).foregroundStyle(Color.secondary) }
                    }.padding(.vertical, 4)
                }
            }.panelRows()
            Section {
                MainButton(title: "Open Shortcuts") { openURL(URL(string: "shortcuts://")!) }.listRowInsets(.init()).listRowBackground(Color.clear)
            } footer: {
                Text("From January 2027 your bank may stop sending SMS for ₹500 or less. For those, add an Email automation for your bank's address and set Type to Email.")
            }
        }
        .onBlack()
        .navigationTitle("Set it up by hand").toolbarTitleDisplayMode(.inline)
    }
}

struct CaptureLog: View {
    @Environment(Book.self) private var book
    var body: some View {
        List(book.ledger.log) { e in
            VStack(alignment: .leading, spacing: 4) {
                HStack { Text(e.outcome).font(.body.weight(.medium)); Spacer(); Text(e.date.formatted(.dateTime.day().month().hour().minute())).font(.footnote).foregroundStyle(Color.secondary) }
                Text([e.channel.title, e.sender].compactMap { $0 }.joined(separator: " · ")).font(.footnote).foregroundStyle(Color.secondary)
                if let t = e.text { Text(t).font(.footnote).textSelection(.enabled).padding(.top, 2) }
            }.padding(.vertical, 2).panelRows()
        }
        .onBlack()
        .overlay { if book.ledger.log.isEmpty { ContentUnavailableView("Nothing yet", systemImage: "tray", description: Text("Each message your automation sends will be listed here, with what Mohur did.")) } }
        .navigationTitle("What arrived").toolbarTitleDisplayMode(.inline)
    }
}
