import SwiftUI

/// What Mohur reads and where it stays. Asked once before the first messages come in, and always in Settings.
struct PermissionView: View {
    /// Nil when there is nothing to ask: then it is only a page to read.
    var allow: (() -> Void)?
    @Environment(\.dismiss) private var dismiss

    // Every line here has to stay true. Check them when the app starts to do something new.
    private let points: [(symbol: String, color: Color, title: String, detail: String)] = [
        ("text.bubble.fill", Tone.cards[1], "Reads bank texts only", "A shortcut you add passes on texts with words like “debited”. Mohur can't open your Messages by itself. Offers and one-time codes are never saved."),
        ("lock.fill", Tone.gold, "Saves them on this iPhone", "Payments and their bank texts are stored in the app, with no account or server. If iCloud Backup is on, your iPhone's backup can include them, like any other app."),
        ("wifi.slash", Tone.cards[2], "Sends nothing", "Mohur never goes online: no ads, no tracking. Its AI runs on this iPhone too."),
        ("hand.raised.fill", Tone.cards[3], "Stops when you say so", "Switch off the shortcuts or erase everything in Settings, any time."),
    ]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Image(systemName: "lock.iphone").font(.system(size: 56, weight: .semibold)).foregroundStyle(Tone.gilt).accessibilityHidden(true).deal(0)
                Text("Your messages stay on this iPhone").font(.figure(34, .heavy)).tracking(-0.6).padding(.top, 18).accessibilityAddTraits(.isHeader).deal(1)
                VStack(alignment: .leading, spacing: 22) {
                    ForEach(Array(points.enumerated()), id: \.offset) { i, p in
                        HStack(alignment: .top, spacing: 14) {
                            Dot(symbol: p.symbol, color: p.color)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(p.title).font(.system(.headline, design: .rounded, weight: .bold))
                                Text(p.detail).font(.subheadline).foregroundStyle(.secondary)
                            }
                        }.accessibilityElement(children: .combine).deal(i + 2)
                    }
                }.padding(.top, 26)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 24).padding(.top, allow == nil ? 8 : 32).padding(.bottom, 24)
        }
        .background(Color.black)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let allow {
                VStack(spacing: 10) {
                    MainButton(title: "Allow and continue", action: allow)
                    QuietButton(title: "Not now") { dismiss() }
                }
                .padding(.horizontal, 24).padding(.top, 14).padding(.bottom, 8).background(Color.black)
            }
        }
    }
}
