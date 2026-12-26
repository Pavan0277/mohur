import PaisaCore
import SwiftUI

/// Everyone who looks like a person, sorted with one tap. Untick the ones that are really a shop.
struct PeopleView: View {
    let done: (Set<String>) -> Void
    @Environment(Book.self) private var book
    /// Ticks changed by hand.
    @State private var flipped: Set<String> = []

    /// A regular is often a stall paid under its owner's name, so it starts unticked.
    private func startsOn(_ q: Question) -> Bool { q.count < 5 }
    private func isOn(_ q: Question) -> Bool { startsOn(q) != flipped.contains(q.txn.merchantKey) }
    private var chosen: Set<String> { Set(book.people.filter(isOn).map(\.txn.merchantKey)) }

    var body: some View {
        List {
            Section {
                ForEach(book.people) { row($0) }
            } header: { Text("Untick any that are really a shop") } footer: {
                Text("Anyone you paid 5 times or more starts unticked, because that is often a stall under its owner's name. Your 10 biggest payees are not here: they are asked one by one.")
            }.panelRows()
        }
        .scrollContentBackground(.hidden).background(Color.black)
        .safeAreaInset(edge: .bottom) {
            MainButton(title: "Put \(chosen.count) in People") {
                let keys = chosen
                book.edit { $0.sort(keys, as: .people) }
                done(keys)
            }.disabled(chosen.isEmpty).padding(.horizontal, 20).padding(.vertical, 10).background(.black)
        }
        .navigationTitle("Looks like people").toolbarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(chosen.isEmpty ? "Tick all" : "Untick all") {
                    let on = chosen.isEmpty
                    flipped = Set(book.people.filter { startsOn($0) != on }.map(\.txn.merchantKey))
                }
            }
        }
    }

    private func row(_ q: Question) -> some View {
        let key = q.txn.merchantKey, on = isOn(q)
        return Button { flipped.formSymmetricDifference([key]) } label: {
            HStack(spacing: 14) {
                Image(systemName: on ? "checkmark.circle.fill" : "circle").font(.title2).foregroundStyle(on ? AnyShapeStyle(Tone.gold) : AnyShapeStyle(.tertiary))
                VStack(alignment: .leading, spacing: 2) {
                    Text(q.txn.merchant).font(.system(.headline, design: .rounded, weight: .semibold))
                    Text(q.habit?.line ?? "^[\(q.count) payment](inflect: true)").font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                Text(Money.rounded(q.total)).font(.system(.body, design: .rounded, weight: .semibold)).monospacedDigit()
            }.contentShape(.rect)
        }.buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

extension Habit {
    /// "Usually ₹20, mostly mornings"
    var line: LocalizedStringKey {
        let when = switch part { case .morning: "mornings"; case .afternoon: "afternoons"; case .evening: "evenings"; case .night: "nights"; case nil: "" }
        guard let usual else { return "Mostly \(when)" }
        return part == nil ? "Usually \(Money.rounded(usual))" : "Usually \(Money.rounded(usual)), mostly \(when)"
    }
}
