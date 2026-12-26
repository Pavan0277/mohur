import PaisaCore
import SwiftUI

struct AddView: View {
    @Environment(Book.self) private var book
    @Environment(\.dismiss) private var dismiss
    @State private var typed = ""
    @State private var name = ""
    @State private var category = PaisaCore.Category.food
    @State private var date = Date.now
    @FocusState private var focus: Field?
    @ScaledMetric private var size: CGFloat = 76
    private enum Field { case amount, name }

    private var paise: Int64 { Money.paise(from: typed) ?? 0 }

    var body: some View {
        NavigationStack {
            ScrollView { VStack(spacing: 18) {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text("₹").font(.figure(size * 0.5, .semibold)).foregroundStyle(.secondary)
                    TextField("0", text: $typed).font(.figure(size)).monospacedDigit()
                        .keyboardType(.decimalPad).focused($focus, equals: .amount).fixedSize().accessibilityLabel("Amount in rupees")
                }
                .frame(maxWidth: .infinity).contentShape(.rect).onTapGesture { focus = .amount }

                CategoryPicker(chosen: category) { category = $0 }

                VStack(spacing: 0) {
                    TextField("What was it?", text: $name).focused($focus, equals: .name).submitLabel(.done).padding(16)
                    Divider().padding(.leading, 16)
                    DatePicker("When", selection: $date, in: ...Date.now).padding(.horizontal, 16).padding(.vertical, 10)
                }.panel(26)
            }
            .padding(.horizontal, 20) }
            .scrollBounceBehavior(.basedOnSize)
            .background(Color.black)
            .navigationTitle("Cash or anything else").toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { TickButton(title: "Save", action: save).disabled(paise <= 0) }
            }
        }
        .tint(Tone.gold)
        .onAppear { focus = .amount }
        .sensoryFeedback(.selection, trigger: category)
    }

    private func save() {
        let (p, n, c, d) = (paise, name, category, date)
        book.edit { l in
            // A payment typed by hand is real, so it must not join the sample.
            if l.isSample { l = Ledger() }
            _ = l.add(manual: p, merchant: n, category: c, date: d)
        }
        dismiss()
    }
}

/// Category tiles shared by Add and Review. The chosen one fills with its colour.
struct CategoryPicker: View {
    var chosen: PaisaCore.Category?
    let pick: (PaisaCore.Category) -> Void

    var body: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 4), spacing: 8) {
            ForEach(PaisaCore.Category.allCases, id: \.self) { c in
                let on = chosen == c
                Button { pick(c) } label: {
                    VStack(spacing: 6) {
                        Image(systemName: c.symbol).font(.system(size: 18, weight: .bold)).foregroundStyle(on ? .black : c.color).frame(height: 21).scaleEffect(on ? 1.15 : 1)
                        Text(c.title).font(.system(.caption, design: .rounded, weight: .bold)).foregroundStyle(on ? .black : .white).lineLimit(1).minimumScaleFactor(0.7)
                    }
                    .frame(maxWidth: .infinity).frame(minHeight: 66).padding(.vertical, 2)
                    .background(on ? c.color : Tone.raised, in: .rect(cornerRadius: 22, style: .continuous)).contentShape(.rect)
                }
                .buttonStyle(Press()).accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .animation(.snap, value: chosen)
    }
}
