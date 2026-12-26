import Foundation
import SyncKit

// Runs from launchd every few minutes and exits.
struct CopyFailed: Error, CustomStringConvertible { let description: String }

let info = Bundle.main.infoDictionary ?? [:]
guard let device = info["PaisaDevice"] as? String, let app = info["PaisaApp"] as? String else { fatalError("Install with tools/install-sync.sh") }

func devicectl(_ verb: String, _ noun: String, _ rest: String...) throws {
    let p = Process(), out = Pipe()
    p.executableURL = URL(filePath: "/usr/bin/xcrun")
    p.arguments = ["devicectl", "--timeout", "60", "device", verb, noun, "--device", device] + rest
    p.standardOutput = out; p.standardError = out
    try p.run()
    let said = String(decoding: out.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
    p.waitUntilExit()
    guard p.terminationStatus == 0 else { throw CopyFailed(description: said.split(separator: "\n").first { $0.contains("ERROR") }.map(String.init) ?? "devicectl \(p.terminationStatus)") }
}

let home = FileManager.default.homeDirectoryForCurrentUser
let store = MessagesStore(path: home.appending(path: "Library/Messages/chat.db").path), folder = home.appending(path: "Library/Application Support/Paisa Sync")
// "--explain" lists the masked wording of the bank texts that were left out. Nothing is sent.
if CommandLine.arguments.contains("--explain") {
    let lines = try store.payments(after: 0).ignored.sorted { $0.value > $1.value }.map { "\($0.value)\t\($0.key)" }
    try lines.joined(separator: "\n").write(to: folder.appending(path: "ignored.txt"), atomically: true, encoding: .utf8)
    exit(0)
}
let sync = Sync(store: store, folder: folder) { file in
    try devicectl("copy", "to", "--domain-type", "appDataContainer", "--domain-identifier", app,
                  "--source", file.path, "--destination", "Library/Application Support/Inbox/\(file.lastPathComponent)")
    // Lets Paisa read it now and update the widget, without coming to the front. If that fails, it reads it when next opened.
    try? devicectl("process", "launch", "--no-activate", "--background-content-fetching-enabled", app)
}
print(try sync.run().state.rawValue)
