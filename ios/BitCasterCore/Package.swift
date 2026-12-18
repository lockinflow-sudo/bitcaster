// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "BitCasterCore",
    platforms: [
        .iOS(.v16),
        .macOS(.v14),
    ],
    products: [
        .library(name: "CLibretro", targets: ["CLibretro"]),
        .library(name: "BitCasterCore", targets: ["BitCasterCore"]),
        .library(name: "BitCasterAV", targets: ["BitCasterAV"]),
        .library(name: "BitCasterUI", targets: ["BitCasterUI"]),
        .executable(name: "BitCasterMac", targets: ["BitCasterMac"]),
    ],
    targets: [
        .target(
            name: "CLibretro",
            path: "Sources/CLibretro",
            publicHeadersPath: "include"
        ),
        .target(
            name: "BitCasterCore",
            dependencies: ["CLibretro"],
            path: "Sources/BitCasterCore"
        ),
        .target(
            name: "BitCasterAV",
            dependencies: ["BitCasterCore"],
            path: "Sources/BitCasterAV"
        ),
        .target(
            name: "BitCasterUI",
            dependencies: ["BitCasterCore", "BitCasterAV"],
            path: "Sources/BitCasterUI"
        ),
        .executableTarget(
            name: "BitCasterMac",
            dependencies: ["BitCasterCore", "BitCasterAV", "BitCasterUI"],
            path: "Sources/BitCasterMac"
        ),
        .testTarget(
            name: "BitCasterCoreTests",
            dependencies: ["BitCasterCore", "BitCasterAV"],
            path: "Tests/BitCasterCoreTests"
        ),
    ]
)
