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

    /// Whether money received was someone's share, and of what.
    private enum Share: Hashable { case no, unknown, payment(UUID) }

    private func sharePicker(_ t: Txn) -> some View {
        var options = Array(book.ledger.payments(sharedBy: id).prefix(20))
        if let mine = t.linkedID.flatMap(book.ledger.txn), !options.contains(where: { $0.id == mine.id }) { options.insert(mine, at: 0) }
        return Picker("Their share of", selection: .init(get: { t.kind == .income ? Share.no : t.linkedID.map(Share.payment) ?? .unknown }, set: { s in
            book.edit { l in
                switch s {
                case .no: l.setKind(.income, for: id)
                case .unknown: l.payBack(id, for: nil)
                case .payment(let p): l.payBack(id, for: p)
                }
            }
        })) {
            Text("Nothing").tag(Share.no)
            Text("Several, or not listed").tag(Share.unknown)
            ForEach(options) { Text("\($0.merchant), \(Money.text($0.amount)), \($0.date.formatted(.dateTime.day().month()))").tag(Share.payment($0.id)) }
        }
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
                if t.direction == .credit, t.isRupees, t.kind == .income || t.kind == .refund { sharePicker(t) }
                if !book.ledger.accounts.isEmpty, !t.sources.isEmpty {
                    Picker("Account", selection: .init(get: { t.accountID }, set: { a in if let a { book.edit { $0.setAccount(a, for: id) } } })) {
                        if t.accountID == nil { Text("Not known").tag(UUID?.none) }
                        ForEach(book.accounts) { Text($0.title).tag(Optional($0.id)) }
                    }
                }
                TextField("Add a note", text: $note).focused($writing).submitLabel(.done).onSubmit(saveNote)
            } footer: {
                if t.kind == .spending, !t.merchantKey.isEmpty { Text("A new category applies to every payment to \(t.merchant).") }
                if t.matched == true { Text("Mohur took this for a friend's share. If it wasn't, choose Nothing, and it stops guessing for \(t.merchant).") }
            }.panelRows()
            if let other = t.linkedID.flatMap(book.ledger.txn) {
                Section(t.kind == .refund ? "Money back for" : "Other side of this transfer") {
                    TxnRow(txn: other, account: book.ledger.account(other.accountID), showsDate: true)
                }.panelRows()
            }
            let back = t.refunded > 0 ? book.ledger.txns.filter { $0.linkedID == t.id && $0.kind == .refund } : []
            if !back.isEmpty {
                Section("Money back") {
                    ForEach(back) { TxnRow(txn: $0, account: book.ledger.account($0.accountID), showsDate: true) }
                    LabeledContent("Your part") { Text(Money.text(t.spent)).font(.system(.body, design: .rounded, weight: .bold)).monospacedDigit().foregroundStyle(.primary) }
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
