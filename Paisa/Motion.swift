import PaisaCore
import SwiftUI

extension Animation {
    /// The one spring everything uses, so the app moves like one object.
    static let snap = Animation.spring(duration: 0.5, bounce: 0.3)
}

/// Sinks a little under the finger.
struct Press: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.96 : 1).animation(.spring(duration: 0.3, bounce: 0.4), value: configuration.isPressed)
    }
}

/// Things arrive from below, one after another, like cards being dealt.
struct Deal: ViewModifier {
    let place: Int
    @State private var here = false
    @State private var solid = false
    @Environment(\.accessibilityReduceMotion) private var still
    func body(content: Content) -> some View {
        let wait = still ? 0 : Double(min(place, 8)) * 0.06
        content.offset(y: here || still ? 0 : 70 + CGFloat(place) * 24).scaleEffect(here || still ? 1 : 0.94, anchor: .top).opacity(solid ? 1 : 0)
            .onAppear {
                // Solid almost at once, so overlapping cards never show through each other.
                withAnimation(.easeOut(duration: 0.1).delay(wait)) { solid = true }
                withAnimation(.spring(duration: 0.65, bounce: 0.28).delay(wait)) { here = true }
            }
    }
}
extension View { func deal(_ place: Int) -> some View { modifier(Deal(place: place)) } }

/// Rupees on number wheels, like a counter. Paise would only be noise at this size.
struct Rolling: View {
    let paise: Int64
    var size: CGFloat = 92

    var body: some View {
        let text = Array(Money.split(Int64((Double(paise) / 100).rounded()) * 100).rupees)
        let s = size * (text.count <= 5 ? 1 : text.count == 6 ? 0.86 : text.count <= 8 ? 0.68 : 0.56)
        HStack(alignment: .top, spacing: -s * 0.02) {
            Text(paise < 0 ? "−₹" : "₹").font(.figure(s * 0.42, .semibold)).foregroundStyle(.secondary).padding(.top, s * 0.16).padding(.trailing, s * 0.08)
            // Counted from the right, so each wheel keeps its place when the number grows.
            ForEach(Array(text.enumerated().map { (place: text.count - $0.offset, sign: $0.element) }), id: \.place) { c in
                if let d = c.sign.wholeNumberValue { Wheel(digit: d, size: s, delay: Double(text.count - c.place) * 0.035) }
                else { Text(String(c.sign)).font(.figure(s)).frame(height: s * 1.14) }
            }
        }
        .frame(height: size * 1.14).clipped()
        // The wheels are ten digits tall; VoiceOver should only see the row on show.
        .accessibilityElement(children: .ignore).accessibilityLabel(Money.rounded(paise)).contentShape(.accessibility, .rect)
    }

    private struct Wheel: View {
        let digit: Int, size: CGFloat, delay: Double
        @State private var shown = 0
        @Environment(\.accessibilityReduceMotion) private var still
        var body: some View {
            let h = size * 1.14
            face(0).hidden()
                .overlay(alignment: .top) { VStack(spacing: 0) { ForEach(0..<10, id: \.self) { face($0) } }.fixedSize().offset(y: -CGFloat(shown) * h) }
                .mask { LinearGradient(stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.12), .init(color: .black, location: 0.88), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom) }
                .onAppear { roll(to: digit) }
                .onChange(of: digit) { _, d in roll(to: d) }
        }
        private func face(_ d: Int) -> some View { Text(verbatim: "\(d)").font(.figure(size)).monospacedDigit().frame(height: size * 1.14) }
        private func roll(to d: Int) { withAnimation(still ? nil : .spring(duration: 0.7, bounce: 0.18).delay(delay)) { shown = d } }
    }
}

/// Over or under, in one glance.
struct Verdict: View {
    let text: String
    /// Nil when there is nothing to judge.
    let over: Bool?
    var body: some View {
        let color = over == nil ? Tone.plain : over! ? Tone.over : Tone.under
        Text(text).font(.system(.subheadline, design: .rounded, weight: .bold)).foregroundStyle(color).multilineTextAlignment(.center).contentTransition(.numericText())
            .padding(.horizontal, 14).padding(.vertical, 8).background(color.opacity(0.17), in: .capsule).animation(.snap, value: text)
    }
}

/// Bright cards that overlap like a wallet. Tap one and it springs open.
struct CardStack<Item: Identifiable, Head: View, Inside: View>: View {
    let items: [Item]
    let color: (Item) -> Color
    @Binding var open: Item.ID?
    @ViewBuilder let head: (Item) -> Head
    @ViewBuilder let inside: (Item) -> Inside
    /// Deeper than the corner radius, so no corner of the card behind shows beside the one in front.
    private let lap: CGFloat = 50

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.element.id) { i, item in
                let last = i == items.count - 1, on = item.id == open
                VStack(alignment: .leading, spacing: 0) {
                    Button { withAnimation(.snap) { open = item.id } } label: { head(item).padding(.vertical, 18).contentShape(.rect) }
                        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
                    if on { inside(item).padding(.bottom, 18).transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.3).delay(0.12)), removal: .opacity.animation(.easeOut(duration: 0.1)))) }
                }
                .padding(.horizontal, 20).padding(.bottom, last ? 0 : lap).frame(maxWidth: .infinity, alignment: .leading)
                .background(color(item), in: .rect(cornerRadius: 30, style: .continuous))
                .foregroundStyle(.black).environment(\.colorScheme, .light)
                .shadow(color: .black.opacity(i == 0 ? 0 : 0.22), radius: 10, y: -3)
                .deal(i)
                .padding(.bottom, last ? 0 : -lap)
            }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: open) { old, _ in old != nil }
    }
}

/// Black pill at the bottom. The gold part slides to the open screen and says its name.
struct TabPill: View {
    @Binding var screen: Screen
    @Namespace private var pill
    private let items: [(Screen, String, String)] = [(.home, "Home", "house.fill"), (.spending, "Spending", "chart.bar.fill"), (.payments, "Payments", "list.bullet"), (.accounts, "Accounts", "creditcard.fill")]

    var body: some View {
        HStack(spacing: 2) {
            ForEach(items, id: \.0) { s, title, symbol in
                let on = s == screen
                Button { withAnimation(.snap) { screen = s } } label: {
                    HStack(spacing: 7) {
                        Image(systemName: symbol).font(.system(size: 18, weight: .bold))
                        if on { Text(title).font(.system(.subheadline, design: .rounded, weight: .bold)).fixedSize().transition(.opacity.combined(with: .scale(scale: 0.7, anchor: .leading))) }
                    }
                    .foregroundStyle(on ? .black : .white.opacity(0.62)).padding(.horizontal, on ? 19 : 17).frame(height: 52)
                    .background { if on { Capsule().fill(Tone.gold).matchedGeometryEffect(id: "pill", in: pill) } }
                    .contentShape(.capsule)
                }
                .buttonStyle(Press()).accessibilityLabel(title).accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(6).background(Color(hex: 0x222225), in: .capsule).overlay { Capsule().strokeBorder(.white.opacity(0.08)) }
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityElement(children: .contain).accessibilityAddTraits(.isTabBar)
        .sensoryFeedback(.selection, trigger: screen)
        .padding(.top, 34).padding(.bottom, 4).frame(maxWidth: .infinity)
        .background { LinearGradient(colors: [.clear, .black.opacity(0.9)], startPoint: .top, endPoint: .bottom).ignoresSafeArea().allowsHitTesting(false) }
    }
}
