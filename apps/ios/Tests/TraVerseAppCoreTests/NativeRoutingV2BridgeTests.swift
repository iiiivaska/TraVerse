import Foundation
import XCTest
@testable import TraVerseAppCore

final class NativeRoutingV2BridgeTests: XCTestCase {
    private final class MinimalV1OnlyBridge: NativeCoreBridging, @unchecked Sendable {
        private let lock = NSLock()
        private var recordedProfiles: [NativeBicycleRoutingProfile] = []

        var profiles: [NativeBicycleRoutingProfile] {
            lock.lock()
            defer { lock.unlock() }
            return recordedProfiles
        }

        func abiSnapshot() throws -> NativeCoreABISnapshot {
            NativeCoreABISnapshot(
                recAbiVersion: NativeCoreABISnapshot.expectedRecAbiVersion,
                recH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor,
                routeAbiVersion: NativeCoreABISnapshot.expectedRouteAbiVersion,
                fogAbiVersion: NativeCoreABISnapshot.expectedFogAbiVersion,
                fogH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor
            )
        }

        func bicycleRoute(
            packDirectory: URL,
            waypoints: [RedactedGeoPoint],
            profile: NativeBicycleRoutingProfile
        ) throws -> [RedactedGeoPoint] {
            lock.lock()
            recordedProfiles.append(profile)
            lock.unlock()
            return waypoints
        }

        func close() {}
    }

    func testNativeRoutingPreferencesDefaultsEnumRawValuesAndClamping() {
        XCTAssertEqual(NativeRoadPreference.bikePathsQuiet.rawValue, 0)
        XCTAssertEqual(NativeRoadPreference.fastRoads.rawValue, 1)
        XCTAssertEqual(NativeRoadPreference.mixedTrails.rawValue, 2)

        XCTAssertEqual(NativeRouteOptimization.fastest.rawValue, 0)
        XCTAssertEqual(NativeRouteOptimization.flattest.rawValue, 1)
        XCTAssertEqual(NativeRouteOptimization.moreFog.rawValue, 2)

        let def = NativeRoutingPreferences.default
        XCTAssertEqual(def.profile, .defaultBicycle)
        XCTAssertEqual(def.roadPreference, .bikePathsQuiet)
        XCTAssertEqual(def.optimization, .fastest)
        XCTAssertEqual(def.maxAlternates, 0)

        let neg = NativeRoutingPreferences(profile: .road, roadPreference: .fastRoads, optimization: .flattest, maxAlternates: -4)
        XCTAssertEqual(neg.maxAlternates, 0)

        let over = NativeRoutingPreferences(profile: .mtb, roadPreference: .mixedTrails, optimization: .moreFog, maxAlternates: 99)
        XCTAssertEqual(over.maxAlternates, 2)
    }

    func testRoutingActorCacheReusesAndInvalidatesOnPackFileOrEpochChange() throws {
        let fm = FileManager.default
        let base = fm.temporaryDirectory.appendingPathComponent("tv-actor-cache-\(UUID().uuidString)", isDirectory: true)
        defer { try? fm.removeItem(at: base) }

        let packA = base.appendingPathComponent("pack-a", isDirectory: true)
        let packB = base.appendingPathComponent("pack-b", isDirectory: true)
        try fm.createDirectory(at: packA, withIntermediateDirectories: true)
        try fm.createDirectory(at: packB, withIntermediateDirectories: true)

        let tarA = packA.appendingPathComponent("routing.tar")
        let tarB = packB.appendingPathComponent("routing.tar")
        try Data(repeating: 0x11, count: 1024).write(to: tarA)
        try Data(repeating: 0x22, count: 1024).write(to: tarB)

        var nextId = 100
        var closedIds: [Int] = []
        let cache = RoutingActorCache<Int>()

        let keyA1 = try RoutingActorCacheKey.make(packDirectory: packA, graphEpochId: "epoch-1")
        let handle1 = try cache.withActor(
            key: keyA1,
            open: { defer { nextId += 1 }; return nextId },
            close: { closedIds.append($0) },
            body: { $0 }
        )
        let handle2 = try cache.withActor(
            key: keyA1,
            open: { defer { nextId += 1 }; return nextId },
            close: { closedIds.append($0) },
            body: { $0 }
        )
        XCTAssertEqual(handle1, 100)
        XCTAssertEqual(handle2, 100)
        XCTAssertEqual(cache.stats.opens, 1)
        XCTAssertEqual(cache.stats.reuses, 1)
        XCTAssertEqual(cache.stats.closes, 0)

        // Updating routing.tar size changes cache key -> closes old handle and opens new handle.
        try Data(repeating: 0x33, count: 2048).write(to: tarA)
        let keyA2 = try RoutingActorCacheKey.make(packDirectory: packA, graphEpochId: "epoch-1")
        XCTAssertNotEqual(keyA1, keyA2)
        let handle3 = try cache.withActor(
            key: keyA2,
            open: { defer { nextId += 1 }; return nextId },
            close: { closedIds.append($0) },
            body: { $0 }
        )
        XCTAssertEqual(handle3, 101)
        XCTAssertEqual(closedIds, [100])
        XCTAssertEqual(cache.stats.opens, 2)
        XCTAssertEqual(cache.stats.closes, 1)

        // Switching pack directory invalidates old handle.
        let keyB = try RoutingActorCacheKey.make(packDirectory: packB, graphEpochId: "epoch-1")
        let handle4 = try cache.withActor(
            key: keyB,
            open: { defer { nextId += 1 }; return nextId },
            close: { closedIds.append($0) },
            body: { $0 }
        )
        XCTAssertEqual(handle4, 102)
        XCTAssertEqual(closedIds, [100, 101])

        // Changing graph epoch invalidates old handle.
        let keyBNewEpoch = try RoutingActorCacheKey.make(packDirectory: packB, graphEpochId: "epoch-2")
        let handle5 = try cache.withActor(
            key: keyBNewEpoch,
            open: { defer { nextId += 1 }; return nextId },
            close: { closedIds.append($0) },
            body: { $0 }
        )
        XCTAssertEqual(handle5, 103)
        XCTAssertEqual(closedIds, [100, 101, 102])

        cache.invalidate()
        cache.invalidate()
        XCTAssertEqual(closedIds, [100, 101, 102, 103])
        XCTAssertEqual(cache.stats.closes, 4)
    }

    func testRoutingActorCacheDeinitClosesActiveHandle() throws {
        let fm = FileManager.default
        let base = fm.temporaryDirectory.appendingPathComponent("tv-actor-deinit-\(UUID().uuidString)", isDirectory: true)
        defer { try? fm.removeItem(at: base) }
        try fm.createDirectory(at: base, withIntermediateDirectories: true)
        try Data(repeating: 0x01, count: 512).write(to: base.appendingPathComponent("routing.tar"))
        let key = try RoutingActorCacheKey.make(packDirectory: base, graphEpochId: "epoch-deinit")

        var closed = false
        do {
            let cache = RoutingActorCache<Int>()
            _ = try cache.withActor(
                key: key,
                open: { 7 },
                close: { _ in closed = true },
                body: { $0 }
            )
            XCTAssertFalse(closed)
        }
        XCTAssertTrue(closed)
    }

    func testRoutingActorCacheConcurrentReuseIsThreadSafe() throws {
        let fm = FileManager.default
        let base = fm.temporaryDirectory.appendingPathComponent("tv-actor-conc-\(UUID().uuidString)", isDirectory: true)
        defer { try? fm.removeItem(at: base) }
        try fm.createDirectory(at: base, withIntermediateDirectories: true)
        try Data(repeating: 0x55, count: 512).write(to: base.appendingPathComponent("routing.tar"))
        let key = try RoutingActorCacheKey.make(packDirectory: base, graphEpochId: "epoch-conc")

        let cache = RoutingActorCache<Int>()
        DispatchQueue.concurrentPerform(iterations: 32) { _ in
            let value = try? cache.withActor(key: key, open: { 99 }, close: { _ in }, body: { $0 })
            XCTAssertEqual(value, 99)
        }
        XCTAssertEqual(cache.stats.opens, 1)
        XCTAssertEqual(cache.stats.reuses, 31)
    }

    func testProtocolExtensionDefaultFallbackDelegatesToV1BicycleRoute() throws {
        let v1Bridge = MinimalV1OnlyBridge()
        let waypoints = [
            RedactedGeoPoint(latDeg: 55.7510, lonDeg: 37.6170),
            RedactedGeoPoint(latDeg: 55.7620, lonDeg: 37.6350),
        ]
        let prefs = NativeRoutingPreferences(
            profile: .gravel,
            roadPreference: .mixedTrails,
            optimization: .moreFog,
            maxAlternates: 2
        )
        let candidates = try v1Bridge.bicycleRouteCandidates(
            packDirectory: URL(fileURLWithPath: "/tmp/unused"),
            waypoints: waypoints,
            preferences: prefs
        )
        XCTAssertEqual(candidates.count, 1)
        XCTAssertEqual(candidates[0].count, 2)
        XCTAssertEqual(v1Bridge.profiles, [.gravel])
    }

    func testLiveDlopenBridgeRoutingV2ActorCachingAndFallbackWhenDylibProvided() throws {
        guard let dylibPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"], !dylibPath.isEmpty else {
            return
        }
        let fm = FileManager.default
        let packDir = fm.temporaryDirectory.appendingPathComponent("tv-live-route-v2-\(UUID().uuidString)", isDirectory: true)
        defer { try? fm.removeItem(at: packDir) }
        try fm.createDirectory(at: packDir, withIntermediateDirectories: true)

        try Data("{\"graph_epoch_id\":\"epoch-2026-12\"}".utf8)
            .write(to: packDir.appendingPathComponent("manifest.json"))
        let tarURL = packDir.appendingPathComponent("routing.tar")
        try Self.writeSyntheticPackTar(to: tarURL, tileSize: 4096)

        let bridge = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        defer { bridge.close() }

        let waypoints = [
            RedactedGeoPoint(latDeg: 52.49000, lonDeg: 13.35010),
            RedactedGeoPoint(latDeg: 52.51450, lonDeg: 13.35010),
        ]

        // 1. First v2 FLATTEST call opens actor and returns primary + 2 alternates.
        let flatPrefs = NativeRoutingPreferences(
            profile: .gravel,
            roadPreference: .bikePathsQuiet,
            optimization: .flattest,
            maxAlternates: 2
        )
        let first = try bridge.bicycleRouteCandidates(packDirectory: packDir, waypoints: waypoints, preferences: flatPrefs)
        XCTAssertEqual(first.count, 3)
        XCTAssertEqual(bridge.routeActorCacheStats.opens, 1)
        XCTAssertEqual(bridge.routeActorCacheStats.reuses, 0)

        // 2. Second call in same pack reuses cached actor (pin-drag hot path!).
        let second = try bridge.bicycleRouteCandidates(packDirectory: packDir, waypoints: waypoints, preferences: flatPrefs)
        XCTAssertEqual(second.count, 3)
        XCTAssertEqual(bridge.routeActorCacheStats.opens, 1)
        XCTAssertEqual(bridge.routeActorCacheStats.reuses, 1)

        // 3. FASTEST returns primary only (0 alternates) and reuses cached actor.
        let fastPrefs = NativeRoutingPreferences(
            profile: .road,
            roadPreference: .fastRoads,
            optimization: .fastest,
            maxAlternates: 2
        )
        let fast = try bridge.bicycleRouteCandidates(packDirectory: packDir, waypoints: waypoints, preferences: fastPrefs)
        XCTAssertEqual(fast.count, 1)
        XCTAssertEqual(bridge.routeActorCacheStats.reuses, 2)

        // 4. Simulated missing tv_route_actor_route_v2 symbol falls back gracefully to tv_route_actor_route.
        bridge.allowRouteV2Symbol = false
        let fallback = try bridge.bicycleRouteCandidates(packDirectory: packDir, waypoints: waypoints, preferences: flatPrefs)
        XCTAssertEqual(fallback.count, 1)
        XCTAssertGreaterThanOrEqual(fallback[0].count, 2)
        XCTAssertEqual(bridge.routeActorCacheStats.reuses, 3)
        bridge.allowRouteV2Symbol = true

        // 5. Updating routing.tar invalidates cached actor and reopens cleanly.
        try Self.writeSyntheticPackTar(to: tarURL, tileSize: 8192)
        let afterUpdate = try bridge.bicycleRouteCandidates(packDirectory: packDir, waypoints: waypoints, preferences: flatPrefs)
        XCTAssertEqual(afterUpdate.count, 3)
        XCTAssertEqual(bridge.routeActorCacheStats.opens, 2)
        XCTAssertEqual(bridge.routeActorCacheStats.closes, 1)

        // 6. close() closes cached actor cleanly before dlclose().
        bridge.close()
        XCTAssertEqual(bridge.routeActorCacheStats.closes, 2)
    }

    private static func writeSyntheticPackTar(to url: URL, tileSize: Int) throws {
        let payload = Data((0..<tileSize).map { UInt8(($0 * 29) & 0xFF) })
        let members = [
            "0/003/198.gph",
            "1/051/313.gph",
            "2/000/820/133.gph",
            "2/000/821/573.gph",
        ]
        var out = Data()
        for name in members {
            out.append(buildUstarHeader(name: name, size: payload.count))
            out.append(payload)
            let rem = payload.count % 512
            if rem != 0 {
                out.append(Data(repeating: 0, count: 512 - rem))
            }
        }
        out.append(Data(repeating: 0, count: 1024))
        try out.write(to: url)
    }

    private static func buildUstarHeader(name: String, size: Int) -> Data {
        var hdr = [UInt8](repeating: 0, count: 512)
        func writeAscii(_ str: String, at offset: Int) {
            for (i, b) in str.utf8.enumerated() where offset + i < 512 {
                hdr[offset + i] = b
            }
        }
        writeAscii(name, at: 0)
        writeAscii(String(format: "%07o", 0o644), at: 100)
        writeAscii(String(format: "%07o", 0), at: 108)
        writeAscii(String(format: "%07o", 0), at: 116)
        writeAscii(String(format: "%011o", size), at: 124)
        writeAscii(String(format: "%011o", 0), at: 136)
        for i in 148..<156 { hdr[i] = UInt8(ascii: " ") }
        hdr[156] = UInt8(ascii: "0")
        writeAscii("ustar", at: 257)
        hdr[262] = 0
        hdr[263] = UInt8(ascii: "0")
        hdr[264] = UInt8(ascii: "0")
        let checksum = hdr.reduce(0) { $0 + Int($1) }
        writeAscii(String(format: "%06o", checksum), at: 148)
        hdr[154] = 0
        hdr[155] = UInt8(ascii: " ")
        return Data(hdr)
    }
}
