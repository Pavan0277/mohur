import PaisaCore
import SwiftUI

extension Color {
    init(hex: UInt32) { self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255) }
}

/// Black, one gold, and bright solid cards. Gold means "this one": the day on show, the open tab, the main button.
enum Tone {
    static let panel = Color(hex: 0x161618)
    static let raised = Color(hex: 0x2A2A2D)
    static let gold = Color(hex: 0xFFCF3F)
    static let gilt = LinearGradient(colors: [Color(hex: 0xFFDB6E), Color(hex: 0xFFA21F)], startPoint: .top, endPoint: .bottom)
    static let under = Color(hex: 0x4FE08D), over = Color(hex: 0xFFAE5C)
    /// Cash, and anything without an account.
    static let plain = Color(hex: 0xDCDCE2)
    static let cards = [0xB9A5FF, 0x8FD0FF, 0x7EE0AD, 0xFF9EC4, 0xFFB07A, 0xD8EE6A, 0xFFCF3F].map { Color(hex: $0) }
}

extension Font {
    static func figure(_ size: CGFloat, _ weight: Font.Weight = .bold) -> Font { .system(size: size, weight: weight, design: .rounded) }
}

/// Every category colour is light enough for black letters on it.
extension PaisaCore.Category {
    var title: String {
        switch self {
        case .food: "Food"; case .groceries: "Groceries"; case .travel: "Travel"; case .shopping: "Shopping"; case .bills: "Bills"; case .health: "Health"
        case .entertainment: "Fun"; case .home: "Home"; case .education: "Learning"; case .people: "People"; case .other: "Other"
        }
    }
    var symbol: String {
        switch self {
        case .food: "fork.knife"; case .groceries: "basket.fill"; case .travel: "car.fill"; case .shopping: "bag.fill"; case .bills: "bolt.fill"; case .health: "cross.fill"
        case .entertainment: "play.fill"; case .home: "house.fill"; case .education: "book.fill"; case .people: "person.2.fill"; case .other: "circle.grid.2x2.fill"
        }
    }
    var color: Color {
        let hex: UInt32 = switch self {
        case .food: 0xFFA25C; case .groceries: 0x7EE0AD; case .travel: 0x8FD0FF; case .shopping: 0xFF9EC4; case .bills: 0xB9A5FF; case .health: 0xFF8D8D
        case .entertainment: 0xD8EE6A; case .home: 0xE6BC92; case .education: 0x9FB6FF; case .people: 0x6FE0D2; case .other: 0xDCDCE2
        }
        return Color(hex: hex)
    }
}

extension Kind {
    var title: String {
        switch self {
        case .spending: "Spending"; case .income: "Money in"; case .refund: "Money back"; case .transfer: "Moved, not spent"; case .investment: "Invested"
        }
    }
    var symbol: String {
        switch self {
        case .spending: "arrow.up.right"; case .income: "arrow.down.left"; case .refund: "arrow.uturn.backward"; case .transfer: "arrow.left.arrow.right"; case .investment: "chart.line.uptrend.xyaxis"
        }
    }
}

extension Channel {
    var title: String { switch self { case .sms: "SMS"; case .email: "Email"; case .notification: "App alert"; case .manual: "Added by you" } }
}

extension Account {
    /// "HDFC Bank ··4819"
    var title: String { hints.first(where: \.isNumber).map { "\(name) ··\($0.tail.suffix(4))" } ?? name }
}

/// Large rupee figure that stands still. `Rolling` is the one that moves.
struct Amount: View {
    let paise: Int64
    var currency = "INR"
    @ScaledMetric var size: CGFloat = 52

    var body: some View {
        let parts = Money.split(paise)
        HStack(alignment: .firstTextBaseline, spacing: size * 0.03) {
            Text((paise < 0 ? "−" : "") + (currency == "INR" ? "₹" : currency)).font(.figure(size * 0.62, .semibold)).foregroundStyle(.secondary)
            Text(parts.rupees).font(.figure(size)).tracking(-size * 0.02).contentTransition(.numericText(value: Double(paise)))
            if parts.paise != "00" { Text("." + parts.paise).font(.figure(size * 0.5, .semibold)).foregroundStyle(.secondary) }
        }
        .monospacedDigit().lineLimit(1).minimumScaleFactor(0.5)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Money.text(paise, currency: currency))
    }
}

/// The logo: two arches that make an m.
struct Mark: View {
    var size: CGFloat = 28
    /// 0 is nothing, 1 is drawn.
    var drawn: CGFloat = 1
    private struct Arch: Shape {
        let from: CGFloat, to: CGFloat, legs: Bool
        func path(in r: CGRect) -> Path {
            // The icon's own geometry, on a 626 × 516 field.
            let u = r.width / 626, y = 191 * u, foot = 447 * u, mid = (from + to) / 2 * u
            return Path { p in
                p.move(to: .init(x: from * u, y: foot)); p.addLine(to: .init(x: from * u, y: y))
                p.addArc(center: .init(x: mid, y: y), radius: 122 * u, startAngle: .degrees(180), endAngle: .degrees(0), clockwise: false)
                if legs { p.addLine(to: .init(x: to * u, y: foot)) }
            }
        }
    }
    var body: some View {
        let pen = StrokeStyle(lineWidth: 138 * size / 626, lineCap: .round)
        ZStack {
            Arch(from: 69, to: 313, legs: false).trim(from: 0, to: drawn).stroke(Tone.cards[0], style: pen)
            Arch(from: 313, to: 557, legs: true).trim(from: 0, to: drawn).stroke(Tone.gilt, style: pen)
        }
        .opacity(drawn == 0 ? 0 : 1).frame(width: size, height: size * 516 / 626).accessibilityHidden(true)
    }
}

extension View {
    func panel(_ radius: CGFloat = 28) -> some View { background(Tone.panel, in: .rect(cornerRadius: radius, style: .continuous)) }
    /// Lists and scrolls on black, with room for the tab bar.
    func onBlack(bar: Bool = false) -> some View { scrollContentBackground(.hidden).background(Color.black).contentMargins(.bottom, bar ? 104 : 20, for: .scrollContent) }
    func panelRows() -> some View { listRowBackground(Tone.panel) }
}

/// Round symbol: tinted on black, dark on a coloured card.
struct Dot: View {
    let symbol: String
    let color: Color
    var size: CGFloat = 40
    var onCard = false
    var body: some View {
        Image(systemName: symbol).font(.system(size: size * 0.4, weight: .bold)).foregroundStyle(onCard ? .black : color)
            .frame(width: size, height: size).background(onCard ? .white.opacity(0.42) : color.opacity(0.18), in: .circle).accessibilityHidden(true)
    }
}

struct TxnIcon: View {
    let txn: Txn
    var size: CGFloat = 40
    var onCard = false
    var body: some View {
        let spending = txn.kind == .spending || txn.kind == .refund
        Dot(symbol: txn.kind == .spending ? txn.category.symbol : txn.kind.symbol, color: spending ? txn.category.color : txn.kind == .income ? Tone.under : Tone.plain, size: size, onCard: onCard)
    }
}

struct TxnRow: View {
    let txn: Txn
    /// What the second line says. Nil on an account's own card, where the account is already named.
    var account: Account?
    var showsDate = false
    var onCard = false
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        HStack(spacing: 12) {
            // Very large text needs the room for the name.
            if !type.isAccessibilitySize { TxnIcon(txn: txn, onCard: onCard) }
            VStack(alignment: .leading, spacing: 1) {
                Text(txn.merchant).font(.body.weight(.semibold)).lineLimit(type.isAccessibilitySize ? 2 : 1)
                Text(account?.title ?? (!onCard && txn.accountID == nil && txn.sources.isEmpty ? "Cash" : txn.kind == .spending ? txn.category.title : txn.kind.title)).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 1) {
                Text((txn.direction == .credit ? "+" : "") + Money.text(txn.amount, currency: txn.currency))
                    .font(.system(.body, design: .rounded, weight: .bold)).monospacedDigit().lineLimit(1)
                    .foregroundStyle(onCard ? .primary : txn.kind == .income || txn.kind == .refund ? Tone.under : txn.kind == .spending ? .primary : .secondary)
                if txn.refunded > 0 { Text("\(Money.text(txn.refunded)) back").foregroundStyle(onCard ? .primary : Tone.under) }
                else {
                    HStack(spacing: 5) {
                        if txn.review != nil { Circle().fill(onCard ? .black : Tone.gold).frame(width: 6, height: 6).accessibilityLabel("Needs sorting") }
                        Text(showsDate ? txn.date.formatted(.dateTime.day().month()) : txn.date.formatted(date: .omitted, time: .shortened)).foregroundStyle(.secondary)
                    }
                }
            }.font(.footnote)
        }
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

/// Main action: gold, one per screen.
struct MainButton: View {
    let title: String
    let action: () -> Void
    @Environment(\.isEnabled) private var on
    var body: some View {
        Button(action: action) {
            Text(title).font(.system(.headline, design: .rounded, weight: .bold)).foregroundStyle(on ? .black : .secondary).frame(maxWidth: .infinity).padding(.vertical, 17)
                .background(on ? Tone.gold : Tone.raised, in: .capsule)
        }.buttonStyle(Press())
    }
}

struct QuietButton: View {
    let title: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title).font(.system(.headline, design: .rounded, weight: .bold)).foregroundStyle(.white).frame(maxWidth: .infinity).padding(.vertical, 17).background(Tone.raised, in: .capsule)
        }.buttonStyle(Press())
    }
}

/// Round tick in the corner of a sheet.
struct TickButton: View {
    var title = "Done"
    let action: () -> Void
    @Environment(\.isEnabled) private var on
    var body: some View {
        Button(action: action) { Image(systemName: "checkmark").fontWeight(.bold).foregroundStyle(on ? .black : .secondary) }
            .buttonStyle(.glassProminent).tint(Tone.gold).accessibilityLabel(title)
    }
}
