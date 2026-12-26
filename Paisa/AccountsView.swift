import PaisaCore
import SwiftUI

/// Every account and wallet as one stack of cards.
struct AccountsView: View {
    @Environment(Book.self) private var book
    @State private var open: UUID?
    @State private var path: [UUID] = []

    var body: some View {
        NavigationStack(path: $path) {
            ScrollView {
                VStack(spacing: 18) {
                    CardStack(items: book.accounts, color: { book.color(of: $0.id) }, open: .init(get: { open ?? book.accounts.first?.id }, set: { open = $0 })) { a in
                        HStack {
                            Text(a.name).font(.system(.title3, design: .rounded, weight: .heavy)).lineLimit(1).minimumScaleFactor(0.6)
                            Spacer(minLength: 10)
                            Text(Money.rounded(book.spentThisMonth(from: a.id))).font(.system(.title3, design: .rounded, weight: .heavy)).monospacedDigit()
                        }
                    } inside: { a in
                        VStack(alignment: .leading, spacing: 16) {
                            AccountFacts(account: a)
                            Button { path = [a.id] } label: {
                                Text("See payments").font(.system(.headline, design: .rounded, weight: .bold)).foregroundStyle(.white).frame(maxWidth: .infinity).padding(.vertical, 14).background(.black, in: .capsule)
                            }.buttonStyle(Press())
                        }
                    }
                    Text("Amounts are what you spent this month. Balances are the last ones your bank mentioned.").font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center).padding(.horizontal, 20)
                }.padding(.horizontal, 14).padding(.top, 8)
            }
            .scrollIndicators(.hidden).onBlack(bar: true)
            .navigationTitle("Accounts")
            .navigationDestination(for: UUID.self) { AccountDetail(id: $0) }
        }
    }
}

private extension Book {
    func spentThisMonth(from id: UUID) -> Int64 { txns(in: .now).filter { $0.accountID == id && $0.isRupees }.reduce(0) { $0 + $1.spent } }
}

/// What a card says once it is open.
struct AccountFacts: View {
    @Environment(Book.self) private var book
    let account: Account

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let bal = book.ledger.balance(of: account.id) {
                VStack(alignment: .leading, spacing: 0) {
                    Amount(paise: bal.paise, size: 40)
                    Text("Balance on \(bal.at.formatted(.dateTime.day().month(.wide)))").font(.subheadline.weight(.medium)).foregroundStyle(.secondary)
                }
            }
            let numbers = account.hints.filter(\.isNumber).map { "\($0.isCard ? "Card" : "Account") \($0.tail.suffix(4))" }
            let top = Dictionary(grouping: book.txns(in: .now).filter { $0.accountID == account.id && $0.spent > 0 }, by: \.category)
                .mapValues { $0.reduce(0) { $0 + $1.spent } }.sorted { $0.value > $1.value }.prefix(2).map { "\($0.key.title) \(Money.rounded($0.value))" }
            let chips = numbers + (account.style == .creditCard ? ["Credit card"] : []) + top
            if !chips.isEmpty { Wrap(spacing: 7) { ForEach(chips, id: \.self) { Text($0).font(.system(.footnote, design: .rounded, weight: .bold)).padding(.horizontal, 12).padding(.vertical, 7).background(.white.opacity(0.45), in: .capsule) } } }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Puts chips on as many lines as they need.
struct Wrap: Layout {
    var spacing: CGFloat = 8
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let spots = place(subviews, in: proposal.width ?? .infinity)
        return CGSize(width: proposal.width ?? spots.map(\.maxX).max() ?? 0, height: spots.map(\.maxY).max() ?? 0)
    }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (v, r) in zip(subviews, place(subviews, in: b.width)) { v.place(at: CGPoint(x: b.minX + r.minX, y: b.minY + r.minY), proposal: .init(r.size)) }
    }
    private func place(_ views: Subviews, in width: CGFloat) -> [CGRect] {
        var x: CGFloat = 0, y: CGFloat = 0, line: CGFloat = 0
        return views.map { v in
            let s = v.sizeThatFits(.init(width: width, height: nil))
            if x > 0, x + s.width > width { x = 0; y += line + spacing; line = 0 }
            defer { x += s.width + spacing; line = max(line, s.height) }
            return CGRect(origin: .init(x: x, y: y), size: s)
        }
    }
}

struct AccountDetail: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var open: Txn?
    @State private var merging: Account?
    @State private var renaming = false
    @State private var name = ""

    var body: some View {
        if let a = book.ledger.account(id) { content(a) } else { Color.clear.onAppear { dismiss() } }
    }

    private func content(_ a: Account) -> some View {
        let rows = book.days.flatMap(\.txns).filter { $0.accountID == id }
        let gaps = book.ledger.gaps(in: id).suffix(5).reversed()
        let others = book.ledger.accounts.filter { $0.id != id }
        return List {
            Section {
                VStack(alignment: .leading, spacing: 14) {
                    Text(a.name).font(.system(.title2, design: .rounded, weight: .heavy))
                    AccountFacts(account: a)
                }
                .padding(20).background(book.color(of: id), in: .rect(cornerRadius: 30, style: .continuous)).foregroundStyle(.black).environment(\.colorScheme, .light)
                .listRowInsets(.init()).listRowBackground(Color.clear)
            }
            if !gaps.isEmpty {
                Section {
                    ForEach(Array(gaps)) { g in
                        LabeledContent { Text(Money.text(abs(g.amount))).monospacedDigit() } label: {
                            Text(g.amount < 0 ? "Went out unseen" : "Came in unseen")
                            Text("\(g.from.formatted(.dateTime.day().month())) to \(g.to.formatted(.dateTime.day().month()))")
                        }
                    }
                } header: { Text("Missing messages") } footer: { Text("Your bank's balance moved by these amounts, but there is no message for them. It may have been deleted or never sent.") }.panelRows()
            }
            Section("Payments") {
                ForEach(rows.prefix(200)) { t in Button { open = t } label: { TxnRow(txn: t, showsDate: true) }.buttonStyle(.plain) }
                if rows.count > 200 { Text("Showing the latest 200 of \(rows.count). Filter by account in Payments to see them all.").font(.footnote).foregroundStyle(.secondary) }
            }.panelRows()
        }
        .onBlack(bar: true)
        .navigationTitle(a.name).toolbarTitleDisplayMode(.inline)
        .toolbar {
            Menu("Account options", systemImage: "ellipsis") {
                Button("Rename", systemImage: "pencil") { name = a.name; renaming = true }
                if !others.isEmpty {
                    Menu("Same as another account", systemImage: "arrow.triangle.merge") { ForEach(others) { o in Button(o.title) { merging = o } } }
                }
            }
        }
        .sheet(item: $open) { TxnDetail(id: $0.id) }
        .alert("Rename account", isPresented: $renaming) {
            TextField("Name", text: $name)
            Button("Cancel", role: .cancel) {}
            Button("Save") { let n = name.trimmingCharacters(in: .whitespaces); if !n.isEmpty { let id = id; book.edit { $0.rename(account: id, to: n) } } }
        }
        .confirmationDialog("Join with \(merging?.title ?? "")?", isPresented: .init(get: { merging != nil }, set: { if !$0 { merging = nil } }), titleVisibility: .visible, presenting: merging) { o in
            Button("Join accounts") { let from = id, into = o.id; book.edit { $0.mergeAccount(from, into: into) }; dismiss() }
        } message: { _ in Text("Use this for a debit card and the account behind it. This can't be undone.") }
    }
}
