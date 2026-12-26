import PaisaCore
import SwiftUI

struct TxnDetail: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var note = ""
    @State private var confirming = false
    @FocusState private var writing: Bool

    var body: some View {
        NavigationStack {
            if let t = book.ledger.txn(id) { content(t) } else { Color.clear.onAppear { dismiss() } }
        }
        .tint(Tone.gold).presentationBackground(.black).presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
        .onAppear { note = book.ledger.txn(id)?.note ?? "" }
        .onDisappear(perform: saveNote)
    }

    private func saveNote() {
        guard let t = book.ledger.txn(id), t.note != note else { return }
        let id = id, note = note
        book.edit { $0.setNote(note, for: id) }
    }

    private func content(_ t: Txn) -> some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 20) {
                    HStack {
                        TxnIcon(txn: t, size: 48, onCard: true)
                        Spacer()
                        Text(t.date.formatted(.dateTime.day().month(.wide).year().hour().minute())).font(.system(.subheadline, design: .rounded, weight: .bold)).opacity(0.65)
                    }
                    VStack(alignment: .leading, spacing: 0) {
                        Text(t.merchant).font(.system(.title3, design: .rounded, weight: .bold)).lineLimit(2)
                        Amount(paise: t.amount, currency: t.currency, size: 48)
                    }
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading)
                .background(t.kind == .spending || t.kind == .refund ? t.category.color : t.kind == .income ? Tone.under : Tone.plain, in: .rect(cornerRadius: 30, style: .continuous))
                .foregroundStyle(.black).environment(\.colorScheme, .light).animation(.snap, value: t.category)
                .listRowBackground(Color.clear).listRowInsets(.init())
            }
            Section {
                if t.kind == .spending {
                    Picker("Category", selection: .init(get: { t.category }, set: { c in book.edit { $0.setCategory(c, for: id) } })) {
                        ForEach(PaisaCore.Category.allCases, id: \.self) { Label($0.title, systemImage: $0.symbol).tag($0) }
                    }
                }
                Picker("Counts as", selection: .init(get: { t.kind }, set: { k in book.edit { $0.setKind(k, for: id) } })) {
                    ForEach(Kind.allCases, id: \.self) { Text($0.title).tag($0) }
                }
                if !book.ledger.accounts.isEmpty, !t.sources.isEmpty {
                    Picker("Account", selection: .init(get: { t.accountID }, set: { a in if let a { book.edit { $0.setAccount(a, for: id) } } })) {
                        if t.accountID == nil { Text("Not known").tag(UUID?.none) }
                        ForEach(book.accounts) { Text($0.title).tag(Optional($0.id)) }
                    }
                }
                TextField("Add a note", text: $note).focused($writing).submitLabel(.done).onSubmit(saveNote)
            } footer: {
                if t.kind == .spending, !t.merchantKey.isEmpty { Text("A new category applies to every payment to \(t.merchant).") }
            }.panelRows()
            if let other = t.linkedID.flatMap(book.ledger.txn) {
                Section(t.kind == .refund ? "Refund for" : "Other side of this transfer") {
                    TxnRow(txn: other, account: book.ledger.account(other.accountID), showsDate: true)
                }.panelRows()
            }
            if !t.sources.isEmpty {
                Section(t.sources.count > 1 ? "Reported \(t.sources.count) times, counted once" : "Where this came from") {
                    ForEach(Array(t.sources.enumerated()), id: \.offset) { _, s in
                        VStack(alignment: .leading, spacing: 6) {
                            Text([s.channel.title, s.sender].compactMap { $0 }.joined(separator: " · ")).font(.footnote.weight(.medium)).foregroundStyle(.secondary)
                            Text(s.text).font(.footnote).textSelection(.enabled)
                        }.padding(.vertical, 2)
                    }
                    if let r = t.reference { LabeledContent("Reference") { Text(r).monospaced().textSelection(.enabled) }.font(.footnote) }
                }.panelRows()
            }
            Section { Button("Delete this payment", role: .destructive) { confirming = true } }.panelRows()
                .confirmationDialog("Delete this payment?", isPresented: $confirming, titleVisibility: .visible) {
                    Button("Delete", role: .destructive) { let id = id; book.edit { $0.delete(id) }; dismiss() }
                } message: { Text("It comes back if you import the same message again.") }
        }
        .onBlack()
        .toolbar { ToolbarItem(placement: .confirmationAction) { TickButton { dismiss() } } }
        .toolbarTitleDisplayMode(.inline)
    }
}
