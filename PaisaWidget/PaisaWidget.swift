import PaisaCore
import SwiftUI
import WidgetKit

struct Entry: TimelineEntry {
    let date: Date
    /// Nil until the app has been opened once with real messages.
    let spend: DailySpend?

    var today: Int64 { spend?.spent(on: date) ?? 0 }
    var yesterday: Int64 { spend?.spent(on: Calendar.current.date(byAdding: .day, value: -1, to: date)!) ?? 0 }
    var month: Int64 { spend?.month(of: date) ?? 0 }
    /// Nil without a monthly limit.
    var allowance: Allowance? { spend?.allowance(on: date) }
    /// What is left for today with a limit, what was spent today without one.
    var headline: (title: String, spoken: String, paise: Int64) {
        guard let a = allowance else { return ("Today", "Spent today", today) }
        return a.left < 0 ? ("Over today", "Over for today", -a.left) : ("Left today", "Left for today", a.left)
    }
    var week: [DailySpend.Day] { (spend ?? DailySpend()).last(7, to: date) }

    static func sample(_ now: Date) -> Entry {
        let amounts: [Int64] = [42000, 18500, 96000, 31000, 64000, 22500, 48500]
        let days = amounts.enumerated().map { DailySpend.Day(date: Calendar.current.date(byAdding: .day, value: $0.offset - 6, to: Calendar.current.startOfDay(for: now))!, paise: $0.element) }
        return Entry(date: now, spend: DailySpend(days: days))
    }
}

struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> Entry { .sample(.now) }
    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        completion(context.isPreview ? .sample(.now) : Entry(date: .now, spend: DailySpend.load()))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let spend = DailySpend.load()
        // A second entry at midnight, so "Today" starts again from zero on time. The app reloads this whenever a payment is saved.
        let midnight = Calendar.current.date(byAdding: .day, value: 1, to: Calendar.current.startOfDay(for: .now))!
        completion(Timeline(entries: [Entry(date: .now, spend: spend), Entry(date: midnight, spend: spend)], policy: .after(midnight.addingTimeInterval(60))))
    }
}

/// The app's colours. The widget is its own program, so it keeps a small copy.
private enum Tone {
    static let bar = Color(red: 0.165, green: 0.165, blue: 0.176)
    static let over = Color(red: 1, green: 0.682, blue: 0.361)
    static let gilt = LinearGradient(colors: [Color(red: 1, green: 0.86, blue: 0.43), Color(red: 1, green: 0.635, blue: 0.12)], startPoint: .top, endPoint: .bottom)
}

/// Paise are noise at this size.
private func rupees(_ paise: Int64) -> String { Money.text(Int64((Double(paise) / 100).rounded()) * 100) }

private struct Bars: View {
    let week: [DailySpend.Day]
    var letters = true
    var gap: CGFloat = 6

    var body: some View {
        let heights = DailySpend.heights(week.map(\.paise))
        HStack(alignment: .bottom, spacing: gap) {
            ForEach(Array(week.enumerated()), id: \.element.id) { i, day in
                let isToday = day.id == week.last?.id
                VStack(spacing: 5) {
                    GeometryReader { g in
                        let full = day.paise <= 0 ? 3 : max(6, g.size.height * heights[i])
                        RoundedRectangle(cornerRadius: min(g.size.width * 0.36, full / 2), style: .continuous)
                            .fill(isToday ? AnyShapeStyle(Tone.gilt) : letters ? AnyShapeStyle(Tone.bar) : AnyShapeStyle(.primary.opacity(0.3)))
                            .frame(height: full).frame(maxHeight: .infinity, alignment: .bottom)
                            .widgetAccentable(isToday)
                    }
                    if letters {
                        Text(day.date.formatted(.dateTime.weekday(.narrow))).font(.system(size: 11, weight: .bold, design: .rounded)).foregroundStyle(isToday ? .primary : .secondary)
                    }
                }
            }
        }
        .accessibilityHidden(true)
    }
}

private struct Today: View {
    let entry: Entry
    var size: CGFloat = 38
    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(entry.headline.title).font(.system(.subheadline, design: .rounded, weight: .semibold)).foregroundStyle(.secondary)
            Text(rupees(entry.headline.paise)).font(.system(size: size, weight: .bold, design: .rounded)).tracking(-size * 0.02).monospacedDigit()
                .lineLimit(1).minimumScaleFactor(0.5).contentTransition(.numericText(value: Double(entry.headline.paise))).privacySensitive()
                .foregroundStyle((entry.allowance?.left ?? 0) < 0 ? Tone.over : .primary)
        }
        .accessibilityElement(children: .combine).accessibilityLabel("\(entry.headline.spoken), \(rupees(entry.headline.paise))")
    }
}

struct DailyView: View {
    @Environment(\.widgetFamily) private var family
    let entry: Entry

    var body: some View {
        switch family {
        case .accessoryInline: Text("\(rupees(entry.headline.paise)) \(entry.allowance == nil ? "spent today" : entry.headline.title.lowercased())").privacySensitive()
        case .accessoryRectangular:
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(entry.headline.title).font(.caption.weight(.medium)).foregroundStyle(.secondary)
                    Text(rupees(entry.headline.paise)).font(.title2.weight(.semibold)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.5).privacySensitive()
                }.frame(maxWidth: .infinity, alignment: .leading)
                Bars(week: entry.week, letters: false, gap: 3).frame(width: 56).privacySensitive()
            }
        case _ where entry.spend == nil:
            VStack(alignment: .leading, spacing: 4) {
                Text("Daily spending").font(.headline)
                Text("Open Mohur once to fill this in.").font(.footnote).foregroundStyle(.secondary)
            }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        case .systemMedium:
            HStack(spacing: 22) {
                VStack(alignment: .leading, spacing: 0) {
                    Today(entry: entry, size: 42)
                    Spacer(minLength: 8)
                    if let a = entry.allowance {
                        // Only what counts towards the limit, so it adds up with what is left.
                        line("Spent of \(rupees(a.share))", a.spent)
                        line(a.monthLeft < 0 ? "Over this month" : "Left this month", abs(a.monthLeft)).padding(.top, 3)
                    } else {
                        line("Yesterday", entry.yesterday)
                        line(entry.date.formatted(.dateTime.month(.wide)), entry.month).padding(.top, 3)
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
                Bars(week: entry.week).privacySensitive().frame(maxWidth: .infinity)
            }
        default:
            VStack(alignment: .leading, spacing: 10) {
                Today(entry: entry)
                Bars(week: entry.week).privacySensitive()
            }
        }
    }

    private func line(_ title: String, _ paise: Int64) -> some View {
        HStack(spacing: 6) {
            Text(title).foregroundStyle(.secondary)
            Spacer(minLength: 4)
            Text(rupees(paise)).fontWeight(.bold).fontDesign(.rounded).monospacedDigit().privacySensitive()
        }.font(.footnote).lineLimit(1).minimumScaleFactor(0.7)
    }
}

@main struct DailyWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "DailySpend", provider: Provider()) { entry in
            DailyView(entry: entry).containerBackground(.black, for: .widget).environment(\.colorScheme, .dark)
        }
        .configurationDisplayName("Daily spending")
        .description("What you spent today, or what is left of your limit, next to the last week.")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryInline])
    }
}
