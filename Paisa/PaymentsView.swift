import PaisaCore
import SwiftUI

struct PaymentsView: View {
    @Environment(Book.self) private var book
    @Binding var sheet: Sheet?
    @State private var query = ""
    @State private var kind: Kind?
    @State private var account: UUID?
    @State private var open: Txn?
    @Namespace private var slide

    var body: some View {
        let groups = filtered
        NavigationStack {
            List {
                Section { chips.listRowInsets(.init()).listRowBackground(Color.clear).listRowSeparator(.hidden) }
                ForEach(groups) { day in
                    Section {
                        ForEach(day.txns) { t in
                            Button { open = t } label: { TxnRow(txn: t, account: book.ledger.account(t.accountID)) }.buttonStyle(.plain)
                                .swipeActions {
                                    Button("Delete", systemImage: "trash", role: .destructive) { let id = t.id; book.edit { $0.delete(id) } }
                                }
                        }
                    } header: {
                        HStack {
                            Text(title(day.id))
                            Spacer()
                            if day.spent != 0 { Text(Money.text(day.spent)).monospacedDigit() }
                        }.font(.system(.subheadline, design: .rounded, weight: .bold)).textCase(nil)
                    }.panelRows()
                }
            }
            .listSectionSpacing(14).onBlack(bar: true)
            .overlay { if groups.isEmpty { ContentUnavailableView("Nothing here", systemImage: "magnifyingglass", description: Text("Try another word, or clear the filter.")) } }
            .navigationTitle("Payments").toolbarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Payee, amount, note")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) { accountMenu }
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
                ToolbarItem(placement: .topBarTrailing) { Button("Add a payment", systemImage: "plus") { sheet = .add } }
            }
            .sheet(item: $open) { TxnDetail(id: $0.id) }
        }
    }

    private var chips: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                chip("All", nil)
                ForEach(Kind.allCases, id: \.self) { chip($0 == .transfer ? "Moved" : $0 == .refund ? "Refunds" : $0.title, $0) }
            }.padding(.vertical, 4)
        }.scrollIndicators(.hidden).scrollClipDisabled().sensoryFeedback(.selection, trigger: kind)
    }

    private func chip(_ title: String, _ value: Kind?) -> some View {
        let on = kind == value
        return Button { withAnimation(.snap) { kind = value } } label: {
            Text(title).font(.system(.subheadline, design: .rounded, weight: .bold)).foregroundStyle(on ? .black : .white).padding(.horizontal, 16).padding(.vertical, 10)
                .background { Capsule().fill(Tone.raised); if on { Capsule().fill(Tone.gold).matchedGeometryEffect(id: "chip", in: slide) } }.contentShape(.capsule)
        }
        .buttonStyle(Press()).accessibilityAddTraits(on ? .isSelected : [])
    }

    private var accountMenu: some View {
        Menu {
            Picker("Account", selection: $account) {
                Text("All accounts").tag(UUID?.none)
                ForEach(book.accounts) { Text($0.title).tag(Optional($0.id)) }
            }
        } label: { Label("Account", systemImage: account == nil ? "creditcard" : "creditcard.fill") }
    }

    private var filtered: [DayGroup] {
        let q = query.trimmingCharacters(in: .whitespaces).lowercased()
        guard !q.isEmpty || kind != nil || account != nil else { return book.days }
        let digits = q.replacingOccurrences(of: ",", with: "").replacingOccurrences(of: "₹", with: "")
        return book.days.compactMap { d in
            let rows = d.txns.filter { t in
                (kind == nil || t.kind == kind) && (account == nil || t.accountID == account)
                    && (q.isEmpty || t.merchant.lowercased().contains(q) || t.note.lowercased().contains(q) || t.category.title.lowercased().contains(q)
                        || (Int64(digits) != nil && String(t.amount / 100).hasPrefix(digits)) || t.reference?.lowercased() == q)
            }
            return rows.isEmpty ? nil : DayGroup(id: d.id, txns: rows)
        }
    }

    private func title(_ d: Date) -> String {
        if Calendar.current.isDateInToday(d) { return "Today" }
        if Calendar.current.isDateInYesterday(d) { return "Yesterday" }
        let thisYear = Calendar.current.isDate(d, equalTo: .now, toGranularity: .year)
        return d.formatted(thisYear ? .dateTime.weekday(.wide).day().month(.wide) : .dateTime.day().month(.wide).year())
    }
}
