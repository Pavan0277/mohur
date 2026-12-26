// swift-tools-version: 6.2
import PackageDescription

let package = Package(
    name: "PaisaSync",
    platforms: [.macOS(.v15)],
    dependencies: [.package(path: "../PaisaCore")],
    targets: [
        .target(name: "SyncKit", dependencies: ["PaisaCore"]),
        .executableTarget(name: "PaisaSync", dependencies: ["SyncKit"]),
        .testTarget(name: "SyncKitTests", dependencies: ["SyncKit"]),
    ]
)
