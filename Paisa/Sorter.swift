import FoundationModels
import PaisaCore
import SwiftUI

/// Asks the iPhone's own AI what each payee's name looks like. This model runs on the phone, so no name leaves it.
@MainActor @Observable final class Sorter {
    static let shared = Sorter()

    /// Names still to look at.
    private(set) var left = 0
    private var running = false
    private let model = SystemLanguageModel.default

    var isOff: Bool { model.availability == .unavailable(.appleIntelligenceNotEnabled) }

    /// Goes through payees it has not seen, biggest first. Stops when the app leaves the screen and carries on next time.
    func run() async {
        guard !running, model.isAvailable, model.supportsLocale() else { return }
        let todo = Book.shared.questions.filter { $0.kind == .category && !$0.txn.merchantKey.isEmpty && $0.look == nil }
        guard !todo.isEmpty else { return }
        running = true; left = todo.count
        defer { running = false; left = 0 }
        var found: [String: Look] = [:]
        for q in todo {
            guard !Task.isCancelled, let look = await look(at: q.txn.merchant) else { break }
            found[q.txn.merchantKey] = look
            left -= 1
            if found.count == 25 { await keep(found); found = [:] }
        }
        if !found.isEmpty { await keep(found) }
    }

    private func keep(_ looks: [String: Look]) async { await Vault.shared.edit { $0.remember(looks) } }

    /// `nil` when the model could not answer now and should be asked again later.
    private func look(at name: String) async -> Look? {
        do {
            let session = LanguageModelSession(model: model, instructions: Self.rules)
            // In capitals, as the bank prints it. "Vegeta" reads like a name, "VEGETA" like a cut vegetable shop.
            return try await session.respond(to: "Payee: \(name.uppercased())", generating: Answer.self, options: GenerationOptions(samplingMode: .greedy)).content.kind.look
        } catch LanguageModelError.guardrailViolation, LanguageModelError.refusal { return .unclear }
        catch { return nil }
    }

    @Generable fileprivate struct Answer { @Guide(description: "What the payee is") var kind: Kind }

    @Generable fileprivate enum Kind {
        case food, groceries, travel, shopping, bills, health, entertainment, home, education, person, unsure

        var look: Look {
            switch self {
            case .person: .person
            case .unsure: .unclear
            case .food: .shop(.food, name: nil); case .groceries: .shop(.groceries, name: nil); case .travel: .shop(.travel, name: nil)
            case .shopping: .shop(.shopping, name: nil); case .bills: .shop(.bills, name: nil); case .health: .shop(.health, name: nil)
            case .entertainment: .shop(.entertainment, name: nil); case .home: .shop(.home, name: nil); case .education: .shop(.education, name: nil)
            }
        }
    }

    private static let rules = """
    You sort payments made in India. You get the payee's name from a bank text. Banks often cut the name after 6 letters.
    Answer person when it reads like a person's first name or surname. Answer unsure when the letters could mean several things.
    Otherwise pick what the shop sells: food is restaurants, tea, snacks and sweets; groceries is dairy, milk, vegetables, fruit, general stores and supermarkets; \
    travel is transport and fuel; shopping is clothes, phones and other goods; bills is phone, internet, power, gas and insurance; health is medicine and doctors; \
    entertainment is films, games and streaming; home is rent, repairs and hardware; education is fees, courses and stationery.
    """
}
