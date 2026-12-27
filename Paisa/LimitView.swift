import PaisaCore
import SwiftUI

/// Sets the monthly limit. Starts from what everyday spending usually comes to.
struct LimitView: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    @State private var typed = ""
    @State private var big: Int64 = 200_000
    /// Nil is every account.
    @State private var account: UUID?
    @FocusState private var typing: Bool
    @ScaledMetric private var size: CGFloat = 70

    private var paise: Int64 { Money.paise(from: typed) ?? 0 }
    private var budget: Budget { Budget(limit: paise, big: big == 0 ? nil : big, account: account) }
    private var usual: Int64? { book.ledger.usualMonth(for: budget) }

    var body: some View {
        NavigationStack {
            ScrollView { VStack(spacing: 18) {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text("₹").font(.figure(size * 0.5, .semibold)).foregroundStyle(.secondary)
                    TextField("0", text: $typed).font(.figure(size)).monospacedDigit()
                        .keyboardType(.numberPad).focused($typing).fixedSize().accessibilityLabel("Monthly limit in rupees")
                }
                .frame(maxWidth: .infinity).contentShape(.rect).onTapGesture { typing = true }

                if let a = preview {
                    Verdict(text: a.monthLeft < 0 ? "Already \(Money.rounded(-a.monthLeft)) over this" : "\(Money.rounded(a.share)) a day for the rest of the month", over: a.monthLeft < 0)
                }

                VStack(spacing: 0) {
                    if book.accounts.count > 1 {
                        HStack {
                            Text("Count payments from")
                            Spacer(minLength: 4)
                            Picker("Count payments from", selection: $account) {
                                Text("All accounts").tag(UUID?.none)
                                ForEach(book.accounts) { Text($0.title).tag(Optional($0.id)) }
                            }.labelsHidden()
                        }.padding(.leading, 16).padding(.trailing, 4).padding(.vertical, 8)
                        Divider().padding(.leading, 16)
                    }
                    if let usual {
                        Button { typed = plain(usual) } label: {
                            HStack { Text("You usually spend"); Spacer(); Text("\(Money.rounded(usual)) a month").foregroundStyle(Tone.gold).fontWeight(.semibold).monospacedDigit() }.padding(16).contentShape(.rect)
                        }.buttonStyle(.plain).accessibilityHint("Uses this as the limit")
                        Divider().padding(.leading, 16)
                    }
                    HStack {
                        Text("Leave out payments of")
                        Spacer(minLength: 4)
                        Picker("Leave out payments of", selection: $big) {
                            ForEach([100_000, 200_000, 500_000, 1_000_000] as [Int64], id: \.self) { Text("\(Money.rounded($0)) or more").tag($0) }
                            Text("Nothing, count all").tag(Int64(0))
                        }.labelsHidden()
                    }.padding(.leading, 16).padding(.trailing, 4).padding(.vertical, 8)
                }.panel(26)

                Text("Rent and other big payments would use up every day after them, so they don't count towards the limit. When friends pay you back, only your own part counts.")
                    .font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16).frame(maxWidth: .infinity, alignment: .leading)

                if book.ledger.budget != nil {
                    Button("Remove the limit", role: .destructive) { book.edit { $0.budget = nil }; dismiss() }.font(.system(.body, design: .rounded, weight: .semibold)).padding(.top, 6)
                }
            }
            .padding(.horizontal, 20).padding(.top, 8) }
            .scrollBounceBehavior(.basedOnSize).scrollDismissesKeyboard(.interactively)
            .background(Color.black)
            .navigationTitle("Monthly limit").toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    TickButton(title: "Save") { let b = budget; book.edit { $0.budget = b }; dismiss() }.disabled(paise <= 0)
                }
            }
        }
        .tint(Tone.gold)
        // "15000" becomes "15,000" while typing.
        .onChange(of: typed) { _, now in
            let digits = String(now.filter { $0.isASCII && $0.isNumber }.prefix(8))
            typed = digits.isEmpty ? "" : Money.split((Int64(digits) ?? 0) * 100).rupees
        }
        // A suggestion nobody has changed yet follows the choices below it.
        .onChange(of: usual) { old, now in
            if book.ledger.budget == nil, let old, let now, String(paise / 100) == plain(old) { typed = plain(now) }
        }
        .onAppear {
            if let b = book.ledger.budget { typed = String(b.limit / 100); big = b.big ?? 0; account = b.account.flatMap(book.ledger.account)?.id }
            else if let usual { typed = plain(usual) }
            else { typing = true }
        }
    }

    /// What today would look like with this limit.
    private var preview: Allowance? {
        guard paise > 0 else { return nil }
        var l = book.ledger; l.budget = budget
        return l.daily().allowance(on: .now)
    }

    /// To the nearest hundred rupees, which is easier to remember.
    private func plain(_ paise: Int64) -> String { String(max(1, (paise + 5_000) / 10_000) * 100) }
}
