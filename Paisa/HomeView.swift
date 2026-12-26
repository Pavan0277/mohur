import PaisaCore
import SwiftUI

/// One day at a time: the number, the week it sits in, and a bright card for each account that paid.
struct HomeView: View {
    @Environment(Book.self) private var book
    @Binding var screen: Screen
    @Binding var sheet: Sheet?
    @State private var day = Calendar.current.startOfDay(for: .now)
    /// Weeks back from the one that ends today.
    @State private var week: Int? = 0
    @State private var today = Calendar.current.startOfDay(for: .now)
    @State private var card: UUID?
    @State private var open: Txn?
    @Environment(\.scenePhase) private var phase

    private let cal = Calendar.current

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 26) {
                    if book.ledger.isSample { sampleNote }
                    headline
                    bars
                    dayCards
                    VStack(spacing: 12) {
                        if let m = book.months.first { monthRow(m) }
                        if !book.questions.isEmpty { questionRow }
                    }
                }
                .padding(.horizontal, 14).padding(.top, 6)
            }
            .scrollIndicators(.hidden).onBlack(bar: true)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Mark(size: 32).accessibilityElement().accessibilityLabel("Mohur") }.sharedBackgroundVisibility(.hidden)
                ToolbarItem(placement: .topBarTrailing) { Button("Settings", systemImage: "gearshape.fill") { sheet = .capture } }
                ToolbarSpacer(.fixed, placement: .topBarTrailing)
                ToolbarItem(placement: .topBarTrailing) { Button("Add a payment", systemImage: "plus") { sheet = .add } }
            }
            .toolbarTitleDisplayMode(.inline)
            .sheet(item: $open) { TxnDetail(id: $0.id) }
            // Left open overnight, "today" moves on by itself.
            .onChange(of: phase) { _, now in
                let real = cal.startOfDay(for: .now)
                guard now == .active, real != today else { return }
                if day == today { day = real }
                today = real; week = 0
            }
        }
    }

    // MARK: The day

    private var headline: some View {
        VStack(spacing: 4) {
            Text(day == today ? "Spent today" : cal.isDateInYesterday(day) ? "Yesterday" : day.formatted(.dateTime.weekday(.wide).day().month(.wide)))
                .font(.system(.title3, design: .rounded, weight: .semibold)).foregroundStyle(.secondary).contentTransition(.opacity)
            Rolling(paise: book.daily[day] ?? 0)
            HStack(spacing: 8) {
                verdict
                if day != today {
                    Button { withAnimation(.snap) { week = 0; day = today } } label: {
                        Text("Today").font(.system(.subheadline, design: .rounded, weight: .bold)).foregroundStyle(.black).padding(.horizontal, 14).padding(.vertical, 8).background(.white, in: .capsule)
                    }.buttonStyle(Press()).transition(.scale(scale: 0.6).combined(with: .opacity))
                }
            }
        }
        .frame(maxWidth: .infinity).animation(.snap, value: day)
    }

    /// Against the middle day of the four weeks before, so one rent payment doesn't move it.
    private var verdict: Verdict {
        let spent = (1...28).compactMap { book.daily[cal.date(byAdding: .day, value: -$0, to: day)!] }.filter { $0 > 0 }.sorted()
        guard !spent.isEmpty else { return Verdict(text: "No earlier days to compare", over: nil) }
        let off = (book.daily[day] ?? 0) - spent[spent.count / 2]
        if abs(off) < 100 { return Verdict(text: "Same as your usual", over: false) }
        return Verdict(text: "\(Money.rounded(abs(off))) \(off > 0 ? "over" : "under") your usual", over: off > 0)
    }

    private var bars: some View {
        let first = book.days.last?.id ?? today
        let weeks = max(1, (cal.dateComponents([.day], from: first, to: today).day ?? 0) / 7 + 1)
        return ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
                // Oldest first, so swiping right goes back in time.
                ForEach((0..<weeks).reversed(), id: \.self) { w in
                    WeekBars(days: (0..<7).reversed().map { cal.date(byAdding: .day, value: -(w * 7 + $0), to: today)! }, spent: book.daily, chosen: $day)
                        .padding(.horizontal, 6).containerRelativeFrame(.horizontal)
                }
            }.scrollTargetLayout()
        }
        .scrollTargetBehavior(.paging).scrollIndicators(.hidden).scrollPosition(id: $week).defaultScrollAnchor(.trailing).scrollClipDisabled()
        .frame(height: 170)
        .sensoryFeedback(.selection, trigger: day)
        // Swiping to another week keeps the weekday.
        .onChange(of: week) { _, w in
            guard let w else { return }
            let back = (cal.dateComponents([.day], from: day, to: today).day ?? 0) % 7
            day = cal.date(byAdding: .day, value: -(w * 7 + back), to: today)!
        }
    }

    // MARK: Cards

    /// What one account did that day.
    private struct Purse: Identifiable { let id: UUID; let name: String; let color: Color; let txns: [Txn] }
    private static let cash = UUID()

    private var purses: [Purse] {
        let rows = book.days.first { $0.id == day }?.txns ?? []
        return Dictionary(grouping: rows) { $0.accountID }.map { id, txns in
            Purse(id: id ?? Self.cash, name: id.flatMap(book.ledger.account)?.name ?? "Cash", color: id.map(book.color(of:)) ?? Tone.plain, txns: txns)
        }.sorted { a, b in
            let (x, y) = (a.txns.reduce(0) { $0 + $1.spent }, b.txns.reduce(0) { $0 + $1.spent })
            return x == y ? a.name < b.name : x > y
        }
    }

    @ViewBuilder private var dayCards: some View {
        let all = purses
        if all.isEmpty {
            VStack(spacing: 4) {
                Text(day == today ? "Nothing yet today" : "Nothing that day").font(.system(.headline, design: .rounded, weight: .bold))
                Text(day == today ? "New payments land here by themselves" : "Tap another bar to see its payments").font(.subheadline).foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.center).padding(.vertical, 34).frame(maxWidth: .infinity)
            .overlay { RoundedRectangle(cornerRadius: 30, style: .continuous).strokeBorder(Tone.raised, style: .init(lineWidth: 2, dash: [7, 7])) }
            .deal(0).id(day)
        } else {
            CardStack(items: all, color: \.color, open: .init(get: { all.contains { $0.id == card } ? card : all[0].id }, set: { card = $0 })) { p in
                HStack {
                    Text(p.name).font(.system(.title3, design: .rounded, weight: .heavy)).lineLimit(1).minimumScaleFactor(0.6)
                    Spacer(minLength: 10)
                    Text(total(p.txns)).font(.system(.title3, design: .rounded, weight: .heavy)).monospacedDigit()
                }
            } inside: { p in
                VStack(spacing: 14) {
                    ForEach(p.txns.prefix(5)) { t in Button { open = t } label: { TxnRow(txn: t, onCard: true) }.buttonStyle(Press()) }
                    if p.txns.count > 5 { Button("See all \(p.txns.count)") { screen = .payments }.font(.system(.subheadline, design: .rounded, weight: .bold)) }
                }
            }
            // A new day is a new hand of cards.
            .id(day)
        }
    }

    private func total(_ txns: [Txn]) -> String {
        let spent = txns.reduce(0) { $0 + $1.spent }
        if spent != 0 { return Money.rounded(spent) }
        let income = txns.filter { $0.kind == .income }.reduce(0) { $0 + $1.amount }
        return income > 0 ? "+" + Money.rounded(income) : "Not spent"
    }

    private func monthRow(_ m: MonthStats) -> some View {
        Button { withAnimation(.snap) { screen = .spending } } label: {
            HStack(spacing: 14) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(m.id.formatted(.dateTime.month(.wide))).font(.system(.subheadline, design: .rounded, weight: .semibold)).foregroundStyle(.secondary)
                    Text(Money.rounded(m.spent)).font(.system(.title2, design: .rounded, weight: .bold)).monospacedDigit().contentTransition(.numericText())
                }
                Spacer(minLength: 8)
                Trace(values: m.running).stroke(Tone.gilt, style: .init(lineWidth: 3.5, lineCap: .round, lineJoin: .round)).frame(width: 104, height: 38).accessibilityHidden(true)
                Image(systemName: "chevron.right").font(.footnote.weight(.bold)).foregroundStyle(.tertiary)
            }.padding(20).panel().contentShape(.rect)
        }
        .buttonStyle(Press()).accessibilityElement(children: .combine).accessibilityHint("Opens spending for the month")
    }

    private var questionRow: some View {
        Button { sheet = .review } label: {
            HStack(spacing: 14) {
                Dot(symbol: "sparkles", color: Tone.gold, size: 44)
                VStack(alignment: .leading, spacing: 1) {
                    Text("Answer ^[\(book.questions.count) question](inflect: true)").font(.system(.headline, design: .rounded, weight: .bold))
                    Text("One answer can sort many payments").font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").font(.footnote.weight(.bold)).foregroundStyle(.tertiary)
            }.padding(16).panel().contentShape(.rect)
        }.buttonStyle(Press())
    }

    private var sampleNote: some View {
        HStack {
            Text("Sample payments").font(.subheadline.weight(.medium)).foregroundStyle(.secondary)
            Spacer()
            Button("Use my messages") { sheet = .capture }.font(.system(.subheadline, design: .rounded, weight: .bold)).foregroundStyle(Tone.gold)
        }.padding(.horizontal, 20).padding(.vertical, 14).panel(24)
    }
}

/// Seven bars that spring up. The gold one is the day on show.
private struct WeekBars: View {
    let days: [Date]
    let spent: [Date: Int64]
    @Binding var chosen: Date
    @State private var up = false
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        let heights = DailySpend.heights(days.map { spent[$0] ?? 0 })
        HStack(alignment: .bottom, spacing: 9) {
            ForEach(Array(days.enumerated()), id: \.element) { i, d in
                let paise = max(spent[d] ?? 0, 0), on = d == chosen
                Button { withAnimation(.snap) { chosen = d } } label: {
                    VStack(spacing: 10) {
                        GeometryReader { g in
                            let full = paise == 0 ? 4 : max(8, g.size.height * heights[i])
                            RoundedRectangle(cornerRadius: min(15, full / 2), style: .continuous).fill(Tone.raised)
                                .overlay { RoundedRectangle(cornerRadius: min(15, full / 2), style: .continuous).fill(Tone.gilt).opacity(on ? 1 : 0) }
                                .shadow(color: Color(hex: 0xFFAA28).opacity(on ? 0.55 : 0), radius: 18)
                                .frame(height: up || still ? full : 4)
                                .scaleEffect(x: on ? 1.06 : 1, anchor: .bottom)
                                .frame(maxHeight: .infinity, alignment: .bottom)
                                .animation(still ? nil : .spring(duration: 0.7, bounce: 0.36).delay(Double(i) * 0.05), value: up)
                        }
                        Text(d.formatted(.dateTime.weekday(.narrow))).font(.system(.subheadline, design: .rounded, weight: .bold)).foregroundStyle(on ? .primary : .secondary)
                    }.contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(d.formatted(.dateTime.weekday(.wide).day().month(.wide))), \(Money.rounded(paise))")
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .onAppear { up = true }
    }
}

/// The month's running total as one small line.
struct Trace: Shape {
    let values: [Int64]
    func path(in r: CGRect) -> Path {
        let top = CGFloat(max(values.max() ?? 0, 1)), step = r.width / CGFloat(max(values.count - 1, 1))
        return Path { p in
            for (i, v) in values.enumerated() {
                let at = CGPoint(x: CGFloat(i) * step, y: r.maxY - r.height * CGFloat(max(v, 0)) / top)
                if i == 0 { p.move(to: at) } else { p.addLine(to: at) }
            }
        }
    }
}
