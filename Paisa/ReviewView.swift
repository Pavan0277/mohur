import PaisaCore
import SwiftUI

/// One question at a time, biggest amounts first.
struct ReviewView: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    @State private var skipped: Set<UUID> = []
    @State private var answered = 0
    @State private var rupees = ""
    /// The payees sorted together last, so that can be taken back.
    @State private var together: Set<String> = []
    @State private var showsPeople = false
    @Environment(\.accessibilityReduceMotion) private var still

    private var queue: [Question] { book.questions.filter { !skipped.contains($0.id) } }

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let q = queue.first {
                    // Fills the screen, and scrolls only when large text needs more than that.
                    GeometryReader { g in
                        ScrollView {
                            VStack(spacing: 16) {
                                // Sorting payees has nothing to do with money that came back.
                                if q.kind != .payback { shortcut.padding(.bottom, 14) }
                                Spacer(minLength: 0)
                                deck(q)
                                Spacer(minLength: 0)
                                answers(q)
                            }
                            .padding(.horizontal, 20).padding(.top, 14).padding(.bottom, 12).frame(minHeight: g.size.height)
                        }.scrollBounceBehavior(.basedOnSize).scrollIndicators(.hidden)
                    }
                } else {
                    ContentUnavailableView(skipped.isEmpty ? "All sorted" : "That's the rest", systemImage: "checkmark.circle",
                                           description: Text(skipped.isEmpty ? "New payees will show up here." : "Skipped ones will be here next time."))
                }
            }
            .animation(.spring(duration: 0.55, bounce: 0.26), value: queue.first?.id)
            .sensoryFeedback(.success, trigger: answered)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .principal) { if !queue.isEmpty { Text("\(queue.count) left").font(.subheadline.weight(.medium)).foregroundStyle(.secondary).monospacedDigit().contentTransition(.numericText()) } }
                ToolbarItem(placement: .confirmationAction) { if let q = queue.first { Button("Skip") { skipped.insert(q.id) }.font(.system(.body, design: .rounded, weight: .bold)) } }
            }
            .toolbarTitleDisplayMode(.inline)
            .navigationDestination(isPresented: $showsPeople) {
                PeopleView { keys in together = keys; answered += 1; showsPeople = false }
            }
        }
        .tint(.primary)
    }

    /// Sorts everyone who looks like a person in one go, or takes that back.
    @ViewBuilder private var shortcut: some View {
        if !together.isEmpty {
            HStack {
                Text("^[\(together.count) payee](inflect: true) put in People").font(.subheadline.weight(.medium)).foregroundStyle(.secondary)
                Spacer()
                Button("Undo") { let keys = together; together = []; book.edit { $0.unsort(keys) } }.font(.system(.subheadline, design: .rounded, weight: .bold)).foregroundStyle(Tone.gold)
            }.padding(.horizontal, 20).padding(.vertical, 14).panel(24)
        } else if book.people.count > 2 {
            Button { showsPeople = true } label: {
                HStack(spacing: 12) {
                    Image(systemName: PaisaCore.Category.people.symbol).font(.headline).foregroundStyle(PaisaCore.Category.people.color)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Sort \(book.people.count) people at once").font(.system(.headline, design: .rounded, weight: .bold))
                        if sorter.left > 0 { Text("Still reading \(sorter.left) names").font(.footnote).foregroundStyle(.secondary).monospacedDigit() }
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.footnote.weight(.bold)).foregroundStyle(.tertiary)
                }.padding(.horizontal, 20).padding(.vertical, 14).panel(24).contentShape(.rect)
            }.buttonStyle(Press())
        } else if sorter.isOff {
            Text("Turn on Apple Intelligence in Settings and Mohur can pick out people and shops for you.").font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
        }
    }
    private var sorter: Sorter { .shared }

    private func color(_ q: Question) -> Color { q.txn.accountID.map(book.color(of:)) ?? Tone.plain }

    /// The question on top, with the next two peeking out behind it.
    private func deck(_ q: Question) -> some View {
        ZStack {
            ForEach(Array(queue.dropFirst().prefix(2).enumerated()).reversed(), id: \.element.id) { i, next in
                RoundedRectangle(cornerRadius: 34, style: .continuous).fill(color(next)).opacity(0.75 - Double(i) * 0.3)
                    .scaleEffect(0.93 - CGFloat(i) * 0.07, anchor: .top).offset(y: -CGFloat(i + 1) * 15).accessibilityHidden(true)
            }
            card(q).id(q.id)
                .transition(.asymmetric(insertion: .scale(scale: 0.93).combined(with: .offset(y: -15)),
                                        removal: still ? .opacity : .modifier(active: Thrown(away: true), identity: Thrown(away: false))))
                // Counts down with the queue, so the card being thrown stays above the next one.
                .zIndex(Double(queue.count))
        }.fixedSize(horizontal: false, vertical: true)
    }

    private func card(_ q: Question) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(prompt(q)).font(.system(.headline, design: .rounded, weight: .bold)).foregroundStyle(.secondary)
            Text(q.txn.merchant).font(.figure(32, .heavy)).tracking(-0.4).lineLimit(2).minimumScaleFactor(0.7)
            Amount(paise: q.total, currency: q.txn.currency, size: 40)
            Text(q.count > 1 ? "\(q.count) payments, latest \(q.txn.date.formatted(.dateTime.day().month(.wide)))" : q.txn.date.formatted(date: .long, time: .shortened))
                .font(.subheadline).foregroundStyle(.secondary)
            if let h = q.habit { Label { Text(h.line) } icon: { Image(systemName: "clock") }.font(.subheadline.weight(.semibold)) }
            if let l = looks(q) { Label(l, systemImage: "sparkles").font(.subheadline.weight(.semibold)) }
            if let s = q.txn.sources.first {
                Divider()
                Text(s.text).font(.footnote).foregroundStyle(.secondary).lineLimit(q.look == nil && q.habit == nil && q.kind != .payback ? 6 : 2)
            }
        }
        .padding(24).frame(maxWidth: .infinity, alignment: .leading)
        .background(color(q), in: .rect(cornerRadius: 34, style: .continuous)).foregroundStyle(.black).environment(\.colorScheme, .light)
    }

    private func looks(_ q: Question) -> String? {
        switch q.look {
        case .person: "Looks like a person"
        case .shop(let c, let name): name.map { "Looks like \($0). \(c.title)?" } ?? "Looks like \(c.title)"
        case .unclear, nil: nil
        }
    }

    private func likely(_ q: Question) -> PaisaCore.Category? { if case .shop(let c, _) = q.look { c } else { nil } }

    private func prompt(_ q: Question) -> String {
        switch q.kind {
        case .category: "What is this for?"
        case .possibleDuplicate: "Paid twice, or told twice?"
        case .possibleTransfer: "Did you move this between your own accounts?"
        case .account: "Which account was this?"
        case .currency: "What did your bank charge in rupees?"
        case .payback: "Was this their share of something?"
        }
    }

    @ViewBuilder private func answers(_ q: Question) -> some View {
        let id = q.id
        switch q.kind {
        case .category:
            VStack(spacing: 12) {
                // The likely answer is lit up in the grid; it still takes a tap.
                CategoryPicker(chosen: likely(q)) { c in done { $0.setCategory(c, for: id) } }
                Menu("It wasn't spending") {
                    Button("Moved between my accounts", systemImage: Kind.transfer.symbol) { done { $0.setKind(.transfer, for: id) } }
                    Button("Invested", systemImage: Kind.investment.symbol) { done { $0.setKind(.investment, for: id) } }
                }.font(.subheadline.weight(.medium)).padding(.vertical, 6)
            }
        case .payback: shares(q.txn)
        case .possibleDuplicate:
            pair("I paid twice", { done { $0.confirm(id) } }, "Count it once", { done { $0.delete(id) } })
        case .possibleTransfer:
            pair("Yes, my own transfer", { done { $0.confirm(id) } }, "No, separate payments", { done { $0.rejectTransfer(id) } })
        case .account:
            VStack(spacing: 10) {
                ForEach(book.accounts) { a in
                    QuietButton(title: a.title) { done { $0.setAccount(a.id, for: id) } }
                }
                Button("I don't know") { done { $0.confirm(id) } }.font(.subheadline.weight(.medium)).padding(.top, 4)
            }
        case .currency:
            VStack(spacing: 12) {
                HStack { Text("₹").foregroundStyle(.secondary); TextField("Amount from your statement", text: $rupees).keyboardType(.decimalPad) }
                    .font(.title3.weight(.medium)).padding(.horizontal, 20).padding(.vertical, 15).background(Tone.raised, in: .capsule)
                MainButton(title: "Save") {
                    guard let p = Money.paise(from: rupees), p > 0 else { return }
                    done { $0.setRupees(p, for: id) }; rupees = ""
                }.disabled((Money.paise(from: rupees) ?? 0) <= 0)
            }
        }
    }

    /// The payments it could be a share of, likeliest first.
    private func shares(_ c: Txn) -> some View {
        let id = c.id, options = book.ledger.payments(sharedBy: id)
        return VStack(spacing: 10) {
            ForEach(options.prefix(3)) { t in
                Button { done { $0.payBack(id, for: t.id) } } label: {
                    HStack(spacing: 12) {
                        TxnIcon(txn: t)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(t.merchant).font(.system(.headline, design: .rounded, weight: .bold)).lineLimit(1)
                            Text("\(t.date.formatted(.dateTime.day().month())), your part \(Money.text(t.spent - c.amount))").font(.footnote).foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 8)
                        Text(Money.text(t.amount)).font(.system(.headline, design: .rounded, weight: .bold)).monospacedDigit()
                    }.multilineTextAlignment(.leading).padding(.horizontal, 16).padding(.vertical, 12).panel(24).contentShape(.rect)
                }.buttonStyle(Press())
            }
            QuietButton(title: "No, just money in") { done { $0.setKind(.income, for: id) } }
            Menu("It was for something else") {
                ForEach(options.dropFirst(3).prefix(15)) { t in
                    Button("\(t.merchant), \(Money.text(t.amount)), \(t.date.formatted(.dateTime.day().month()))") { done { $0.payBack(id, for: t.id) } }
                }
                Button("Several payments, or not listed", systemImage: Kind.refund.symbol) { done { $0.payBack(id, for: nil) } }
            }.font(.subheadline.weight(.medium)).padding(.vertical, 6)
        }
    }

    private func pair(_ yes: String, _ onYes: @escaping () -> Void, _ no: String, _ onNo: @escaping () -> Void) -> some View {
        VStack(spacing: 10) {
            MainButton(title: yes, action: onYes)
            QuietButton(title: no, action: onNo)
        }
    }

    private func done(_ change: @escaping @Sendable (inout Ledger) -> Void) { answered += 1; book.edit(change) }
}

private struct Thrown: ViewModifier {
    let away: Bool
    func body(content: Content) -> some View { content.offset(x: away ? -520 : 0, y: away ? 40 : 0).rotationEffect(.degrees(away ? -16 : 0)) }
}
