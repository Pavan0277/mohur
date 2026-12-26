// swift-tools-version: 6.2
import PackageDescription

let package = Package(
    name: "PaisaCore",
    platforms: [.iOS("27.0"), .macOS(.v15)],
    products: [.library(name: "PaisaCore", targets: ["PaisaCore"])],
    targets: [
        .target(name: "PaisaCore"),
        .testTarget(name: "PaisaCoreTests", dependencies: ["PaisaCore"]),
    ]
)
