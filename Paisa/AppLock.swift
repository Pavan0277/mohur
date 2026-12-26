import LocalAuthentication
import SwiftUI

/// Optional Face ID lock. Also hides figures in the app switcher while it is on.
@MainActor @Observable final class AppLock {
    var enabled = UserDefaults.standard.bool(forKey: "lock") { didSet { UserDefaults.standard.set(enabled, forKey: "lock") } }
    private(set) var locked = UserDefaults.standard.bool(forKey: "lock")
    private var asking = false

    func covers(_ phase: ScenePhase) -> Bool { enabled && (locked || phase != .active) }

    func sceneChanged(_ phase: ScenePhase) {
        if phase == .background, enabled { locked = true }
        if phase == .active, enabled, locked { Task { await unlock() } }
    }

    func unlock() async {
        guard !asking else { return }
        asking = true; defer { asking = false }
        if await prove("Unlock Mohur") { withAnimation(.smooth) { locked = false } }
    }

    /// Turning it on asks once first, so nobody gets locked out by a phone with no passcode.
    func set(_ on: Bool) async { if await prove(on ? "Turn on the lock" : "Turn off the lock") { enabled = on; locked = false } }

    private func prove(_ reason: String) async -> Bool {
        (try? await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)) ?? false
    }
}

struct LockView: View {
    @Environment(AppLock.self) private var lock
    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            VStack(spacing: 30) {
                Mark(size: 96)
                if lock.locked { MainButton(title: "Unlock") { Task { await lock.unlock() } }.frame(width: 180) }
            }
        }
    }
}
