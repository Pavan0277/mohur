import PaisaCore
import SwiftUI

/// Paisa Sync wakes the app after a delivery, so the widget is right without opening it.
final class Background: NSObject, UIApplicationDelegate {
    func application(_ app: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        Task { await Vault.shared.collect() }
        return true
    }
    func application(_ app: UIApplication, performFetchWithCompletionHandler done: @escaping (UIBackgroundFetchResult) -> Void) {
        Task { await Vault.shared.collect(); done(.newData) }
    }
}

@main struct PaisaApp: App {
    @UIApplicationDelegateAdaptor private var background: Background
    @State private var book = Book.shared
    @State private var lock = AppLock()

    init() {
        // Large titles in the same round letters as the figures.
        let plain = UIFont.systemFont(ofSize: 34, weight: .heavy)
        let round = plain.fontDescriptor.withDesign(.rounded).map { UIFont(descriptor: $0, size: 34) } ?? plain
        UINavigationBar.appearance().largeTitleTextAttributes = [.font: UIFontMetrics(forTextStyle: .largeTitle).scaledFont(for: round, maximumPointSize: 52)]
    }

    var body: some Scene {
        WindowGroup { RootView().environment(book).environment(lock).preferredColorScheme(.dark).tint(.white) }
    }
}

enum Screen: Hashable { case home, spending, payments, accounts }
enum Sheet: String, Identifiable { case add, permission, capture, review, limit; var id: String { rawValue } }

struct RootView: View {
    @Environment(Book.self) private var book
    @Environment(AppLock.self) private var lock
    @Environment(\.scenePhase) private var phase
    @State private var screen = Screen.home
    @State private var sheet: Sheet?

    var body: some View {
        @Bindable var book = book
        Group {
            if !book.ready { Color.black.ignoresSafeArea() }
            else if book.isEmpty || Self.asks("-welcome") { WelcomeView(sheet: $sheet) }
            else { tabs }
        }
        .sheet(item: $sheet) { which in
            switch which {
            case .add: AddView()
            case .permission: PermissionView { book.allowed = true; sheet = .capture }
            case .capture: CaptureView()
            case .review: ReviewView()
            case .limit: LimitView()
            }
        }
        .alert("Something went wrong", isPresented: .init(get: { book.problem != nil }, set: { if !$0 { book.problem = nil } })) {
            Button("OK") {}
        } message: { Text(book.problem ?? "") }
        .overlay { if lock.covers(phase) || Self.asks("-lock") { LockView() } }
        .task {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("-sample") { await Vault.shared.showSample() }
            #endif
            await Vault.shared.open()
            #if DEBUG
            debugJump()
            #endif
        }
        .onChange(of: phase, initial: true) { _, now in lock.sceneChanged(now) }
        // Paisa Sync can deliver while the app is already on screen, so keep looking.
        .task(id: phase) {
            while phase == .active, !Task.isCancelled {
                await Vault.shared.collect()
                try? await Task.sleep(for: .seconds(5))
            }
        }
        // The AI only runs while the app is on screen. It has nothing to do once every payee has been looked at.
        .task(id: phase) {
            while phase == .active, !Task.isCancelled {
                await Sorter.shared.run()
                try? await Task.sleep(for: .seconds(10))
            }
        }
    }

    /// Debug builds can be told to show a screen that is hard to reach.
    private static func asks(_ screen: String) -> Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains(screen)
        #else
        false
        #endif
    }

    private var tabs: some View {
        ZStack(alignment: .bottom) {
            TabView(selection: $screen) {
                Tab(value: Screen.home) { HomeView(screen: $screen, sheet: $sheet).toolbarVisibility(.hidden, for: .tabBar) }
                Tab(value: Screen.spending) { SpendingView(sheet: $sheet).toolbarVisibility(.hidden, for: .tabBar) }
                Tab(value: Screen.payments) { PaymentsView(sheet: $sheet).toolbarVisibility(.hidden, for: .tabBar) }
                Tab(value: Screen.accounts) { AccountsView().toolbarVisibility(.hidden, for: .tabBar) }
            }
            // Stays put when the keyboard comes up for search.
            VStack { Spacer(); TabPill(screen: $screen) }.ignoresSafeArea(.keyboard, edges: .bottom)
        }
    }

    #if DEBUG
    /// Opens a given screen at launch so each one can be checked on a real phone.
    private func debugJump() {
        let a = ProcessInfo.processInfo.arguments
        if a.contains("-spending") { screen = .spending }
        if a.contains("-payments") { screen = .payments }
        if a.contains("-accounts") { screen = .accounts }
        for s in [Sheet.add, .permission, .capture, .review, .limit] where a.contains("-" + s.rawValue) { sheet = s }
    }
    #endif
}

struct WelcomeView: View {
    @Environment(Book.self) private var book
    @Binding var sheet: Sheet?
    @State private var drawn: CGFloat = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer()
            Mark(size: 190, drawn: drawn).frame(maxWidth: .infinity)
            Spacer()
            Text("See where your\nmoney goes").font(.figure(40, .heavy)).tracking(-0.8).deal(1)
            Text("Mohur reads the messages your bank already sends you. Nothing leaves this iPhone.")
                .font(.body).foregroundStyle(.secondary).padding(.top, 10).deal(2)
            MainButton(title: "Bring in my messages") { sheet = book.mayRead ? .capture : .permission }.padding(.top, 28).deal(3)
            QuietButton(title: "Try it with made-up payments") { Task { await Vault.shared.showSample() } }.padding(.top, 10).deal(4)
        }
        .padding(.horizontal, 24).padding(.bottom, 12)
        .background(Color.black)
        .onAppear { withAnimation(.easeInOut(duration: 1.1).delay(0.15)) { drawn = 1 } }
    }
}
