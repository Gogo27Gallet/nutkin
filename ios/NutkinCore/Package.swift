// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "NutkinCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "NutkinCore", targets: ["NutkinCore"])],
    targets: [
        .target(name: "NutkinCore"),
        .testTarget(name: "NutkinCoreTests", dependencies: ["NutkinCore"]),
    ]
)
