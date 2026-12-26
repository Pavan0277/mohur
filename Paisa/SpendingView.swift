import Charts
import PaisaCore
import SwiftUI

/// One month: how fast it went, and what on.
struct SpendingView: View {
    @Environment(Book.self) private var book
    @Binding var sheet: Sheet?
    @State private var chosen: Date?
    @State private var scrub: Int?
    @State private var drawn = false
    @Namespace private var zoom
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        NavigationStack {
            ScrollView {
                if let m = book.month(chosen) {
                    VStack(spacing: 24) {
                        headline(m)
                        chart(m)
                        tiles(m)
                        flows(m)
                    }.padding(.horizontal, 14).padding(.top, 6)
                }
            }
            .scrollIndicators(.hidden).onBlack(bar: true)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { monthMenu }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button("Month before", systemImage: "chevron.left") { step(1) }.disabled(!canStep(1))
                    Button("Month after", systemImage: "chevron.right") { step(-1) }.disabled(!canStep(-1))
                }
            }
            .toolbarTitleDisplayMode(.inline)
            .sensoryFeedback(.selection, trigger: chosen)
        }
    }

    /// Months are newest first, so going back is up the list.
    private var place: Int { book.months.firstIndex { $0.id == book.month(chosen)?.id } ?? 0 }
    private func canStep(_ by: Int) -> Bool { book.months.indices.contains(place + by) }
    private func step(_ by: Int) { show(book.months[place + by].id) }
    private func show(_ month: Date?) { withAnimation(.snap) { chosen = month; scrub = nil } }

    private var monthMenu: some View {
        Menu {
            Picker("Month", selection: .init(get: { book.month(chosen)?.id }, set: { show($0) })) {
                ForEach(book.months) { Text($0.id.formatted(.dateTime.month(.wide).year())).tag(Optional($0.id)) }
            }
        } label: {
            HStack(spacing: 6) {
                Text((book.month(chosen)?.id ?? .now).formatted(.dateTime.month(.wide).year())).font(.system(.headline, design: .rounded, weight: .bold)).contentTransition(.numericText())
                Image(systemName: "chevron.down").font(.caption2.weight(.heavy)).foregroundStyle(.secondary)
            }.padding(.horizontal, 4)
        }
    }

    // MARK: Header

    private func headline(_ m: MonthStats) -> some View {
        let day = scrub.map { min(max($0, 1), m.running.count) }
        return VStack(spacing: 4) {
            Text(day.map { "By \(Calendar.current.date(byAdding: .day, value: $0 - 1, to: m.id)!.formatted(.dateTime.day().month(.wide)))" } ?? "Spent this month")
                .font(.system(.title3, design: .rounded, weight: .semibold)).foregroundStyle(.secondary).contentTransition(.numericText())
            Rolling(paise: day.map { m.running[$0 - 1] } ?? m.spent)
            verdict(m, day)
        }
        .frame(maxWidth: .infinity).animation(.snap, value: day)
    }

    /// Compares like with like: the same day of last month, not its full total.
    private func verdict(_ m: MonthStats, _ day: Int?) -> Verdict {
        guard let p = book.month(before: m), !p.running.isEmpty, !m.running.isEmpty else { return Verdict(text: "Your first month in Mohur", over: nil) }
        let n = day ?? m.running.count
        let diff = m.running[n - 1] - p.running[min(n, p.running.count) - 1]
        let name = p.id.formatted(.dateTime.month(.wide))
        if abs(diff) < 100 { return Verdict(text: "Level with \(name)", over: false) }
        return Verdict(text: "\(Money.rounded(abs(diff))) \(diff > 0 ? "over" : "under") \(name) so far", over: diff > 0)
    }

    private func chart(_ m: MonthStats) -> some View {
        let last = book.month(before: m)?.running ?? []
        let mark = scrub.map { min(max($0, 1), m.running.count) } ?? m.running.count
        return Chart {
            ForEach(Array(last.enumerated()), id: \.offset) { i, v in
                LineMark(x: .value("Day", i + 1), y: .value("Rupees", Double(v) / 100), series: .value("Month", "last"))
                    .foregroundStyle(.white.opacity(0.28)).lineStyle(.init(lineWidth: 2, lineCap: .round, dash: [2, 6]))
            }
            ForEach(Array(m.running.enumerated()), id: \.offset) { i, v in
                AreaMark(x: .value("Day", i + 1), y: .value("Rupees", Double(v) / 100), series: .value("Month", "this"), stacking: .unstacked)
                    .foregroundStyle(LinearGradient(colors: [Tone.gold.opacity(0.3), Tone.gold.opacity(0)], startPoint: .top, endPoint: .bottom))
                LineMark(x: .value("Day", i + 1), y: .value("Rupees", Double(v) / 100), series: .value("Month", "this"))
                    .foregroundStyle(Tone.gilt).lineStyle(.init(lineWidth: 4, lineCap: .round, lineJoin: .round))
            }
            if !m.running.isEmpty {
                PointMark(x: .value("Day", mark), y: .value("Rupees", Double(m.running[mark - 1]) / 100))
                    .symbol { Circle().fill(.white).frame(width: 15, height: 15).padding(6).background(Tone.gold.opacity(0.4), in: .circle) }
            }
        }
        .chartXScale(domain: 1...31).chartYAxis(.hidden)
        .chartXAxis { AxisMarks(values: [1, 8, 15, 22, 29]) { AxisValueLabel().font(.system(.caption, design: .rounded, weight: .semibold)).foregroundStyle(.secondary) } }
        .chartXSelection(value: $scrub)
        .frame(height: 180).padding(.horizontal, 6)
        // The line draws itself from the 1st.
        .mask(alignment: .leading) { Rectangle().padding(-20).scaleEffect(x: drawn || still ? 1 : 0, anchor: .leading) }
        .id(m.id)
        .onAppear { drawn = false; withAnimation(.easeOut(duration: 1.1).delay(0.1)) { drawn = true } }
        .sensoryFeedback(.selection, trigger: scrub) { _, new in new != nil }
        .accessibilityLabel("Running total for the month")
        .accessibilityValue(verdict(m, nil).text)
    }

    // MARK: Cards

    private func tiles(_ m: MonthStats) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Where it went").font(.system(.title2, design: .rounded, weight: .heavy)).padding(.horizontal, 6).padding(.bottom, 4)
            if let first = m.categories.first { tile(first, m, wide: true).deal(0) }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: type.isAccessibilitySize ? 1 : 2), spacing: 10) {
                ForEach(Array(m.categories.dropFirst().enumerated()), id: \.element.category) { i, c in tile(c, m, wide: false).deal(i + 1) }
            }
            if m.categories.isEmpty { Text("Nothing spent this month").foregroundStyle(.secondary).padding(.horizontal, 6) }
            if !book.questions.isEmpty, m.categories.contains(where: { $0.category == .other }) {
                QuietButton(title: "Sort payees to shrink Other") { sheet = .review }.padding(.top, 4)
            }
        }
        .id(m.id)
    }

    private func tile(_ c: (category: PaisaCore.Category, spent: Int64), _ m: MonthStats, wide: Bool) -> some View {
        let share = Int((Double(c.spent) / Double(max(m.categories.reduce(0) { $0 + $1.spent }, 1)) * 100).rounded())
        return NavigationLink {
            CategoryView(category: c.category, month: m.id).navigationTransition(.zoom(sourceID: c.category, in: zoom))
        } label: {
            VStack(alignment: .leading, spacing: wide ? 26 : 20) {
                HStack {
                    Dot(symbol: c.category.symbol, color: .black, onCard: true)
                    Spacer()
                    Text(share < 1 ? "Under 1%" : "\(share)%").font(.system(.subheadline, design: .rounded, weight: .bold)).opacity(0.65)
                }
                VStack(alignment: .leading, spacing: 0) {
                    Text(c.category.title).font(.system(.headline, design: .rounded, weight: .bold))
                    Text(Money.rounded(c.spent)).font(.system(wide ? .largeTitle : .title2, design: .rounded, weight: .heavy)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6).contentTransition(.numericText())
                }
            }
            .foregroundStyle(.black).padding(18).frame(maxWidth: .infinity, alignment: .leading)
            .background(c.category.color, in: .rect(cornerRadius: 30, style: .continuous)).contentShape(.rect)
        }
        .buttonStyle(Press()).matchedTransitionSource(id: c.category, in: zoom).accessibilityElement(children: .combine)
    }

    private func flows(_ m: MonthStats) -> some View {
        let items: [(String, Int64, Kind)] = [("Money in", m.income, .income), ("Moved", m.moved, .transfer), ("Invested", m.invested, .investment)]
        let row = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 16)) : AnyLayout(HStackLayout(spacing: 8))
        return row {
            ForEach(items, id: \.0) { title, value, _ in
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.footnote.weight(.medium)).foregroundStyle(.secondary)
                    Text(Money.rounded(value)).font(.system(.callout, design: .rounded, weight: .bold)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.6)
                }.frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
            }
        }.padding(20).panel()
    }
}

struct CategoryView: View {
    @Environment(Book.self) private var book
    let category: PaisaCore.Category
    let month: Date
    @State private var open: Txn?

    var body: some View {
        let rows = book.txns(in: month).filter { $0.category == category && ($0.kind == .spending || $0.kind == .refund) }
        List {
            Section {
                VStack(alignment: .leading, spacing: 2) {
                    Text(month.formatted(.dateTime.month(.wide))).font(.system(.headline, design: .rounded, weight: .bold)).opacity(0.65)
                    Amount(paise: rows.reduce(0) { $0 + $1.spent }, size: 46)
                }
                .padding(20).frame(maxWidth: .infinity, alignment: .leading).background(category.color, in: .rect(cornerRadius: 30, style: .continuous))
                .foregroundStyle(.black).environment(\.colorScheme, .light)
                .listRowBackground(Color.clear).listRowInsets(.init())
            }
            Section { ForEach(rows) { t in Button { open = t } label: { TxnRow(txn: t, account: book.ledger.account(t.accountID), showsDate: true) }.buttonStyle(.plain) } }.panelRows()
        }
        .onBlack(bar: true)
        .navigationTitle(category.title).toolbarTitleDisplayMode(.inline)
        .sheet(item: $open) { TxnDetail(id: $0.id) }
    }
}
