import PaisaCore
import SwiftUI

/// One question at a time, biggest amounts first.
struct ReviewView: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    @State private var skipped: Set<UUID> = []
    @State private var answered = 0
    @State private var rupees = ""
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
                            VStack(spacing: 24) {
                                Spacer(minLength: 0)
                                deck(q)
                                Spacer(minLength: 0)
                                answers(q)
                            }
                            .padding(.horizontal, 20).padding(.top, 34).padding(.bottom, 12).frame(minHeight: g.size.height)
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
        }
        .tint(.primary)
    }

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
            if let s = q.txn.sources.first {
                Divider()
                Text(s.text).font(.footnote).foregroundStyle(.secondary).lineLimit(6)
            }
        }
        .padding(24).frame(maxWidth: .infinity, alignment: .leading)
        .background(color(q), in: .rect(cornerRadius: 34, style: .continuous)).foregroundStyle(.black).environment(\.colorScheme, .light)
    }

    private func prompt(_ q: Question) -> String {
        switch q.kind {
        case .category: "What is this for?"
        case .possibleDuplicate: "Paid twice, or told twice?"
        case .possibleTransfer: "Did you move this between your own accounts?"
        case .account: "Which account was this?"
        case .currency: "What did your bank charge in rupees?"
        }
    }

    @ViewBuilder private func answers(_ q: Question) -> some View {
        let id = q.id
        switch q.kind {
        case .category:
            VStack(spacing: 12) {
                CategoryPicker { c in done { $0.setCategory(c, for: id) } }
                Menu("It wasn't spending") {
                    Button("Moved between my accounts", systemImage: Kind.transfer.symbol) { done { $0.setKind(.transfer, for: id) } }
                    Button("Invested", systemImage: Kind.investment.symbol) { done { $0.setKind(.investment, for: id) } }
                }.font(.subheadline.weight(.medium)).padding(.vertical, 6)
            }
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
