import Foundation
import SQLite3
import TraVerseAppCore
import TraVerseAppUI
import TraVerseDesignSystem
import XCTest

final class MaintenanceIslandAndMilestonePostcardTests: XCTestCase {
    private func makeTempDir(_ label: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-pr6-\(label)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    func testSqliteMaintenanceSchedulesMigrationCascadeAndBackupV2AndV1Restore() throws {
        let dir1 = try makeTempDir("sqlite-maint-src")
        let dir2 = try makeTempDir("sqlite-maint-dst-v2")
        let dir3 = try makeTempDir("sqlite-maint-dst-v1")
        defer {
            try? FileManager.default.removeItem(at: dir1)
            try? FileManager.default.removeItem(at: dir2)
            try? FileManager.default.removeItem(at: dir3)
        }

        let db1URL = dir1.appendingPathComponent("main.sqlite")
        let store1 = try SqliteAtlasMainStore(mainSqliteURL: db1URL)
        defer { store1.close() }

        let bikeKeepId = TraVerseUuidV7Generator.generate()
        let bikeDeleteId = TraVerseUuidV7Generator.generate()
        try store1.saveBikeSync(PersistedBike(
            id: bikeKeepId,
            name: "Canyon Grizl CF 7",
            valhallaProfile: .lightGravel,
            chainKmOffset: -195.0,
            chainKmLimit: 300.0,
            padsKmOffset: -640.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_760_000_000_000
        ))
        try store1.saveBikeSync(PersistedBike(
            id: bikeDeleteId,
            name: "Commuter",
            valhallaProfile: .city,
            chainKmOffset: 10.0,
            chainKmLimit: 300.0,
            padsKmOffset: 20.0,
            padsKmLimit: 1500.0,
            isDefault: false,
            createdAtMs: 1_760_000_000_001
        ))

        // Verify maintenance_schedules rows are created in SQLite for both bikes
        let keepSchedules = try store1.listMaintenanceSchedulesSync(bikeId: bikeKeepId)
        XCTAssertEqual(keepSchedules.count, 2)
        let deleteSchedulesBefore = try store1.listMaintenanceSchedulesSync(bikeId: bikeDeleteId)
        XCTAssertEqual(deleteSchedulesBefore.count, 2)

        // Verify ON DELETE CASCADE removes bikeDeleteId schedules automatically
        XCTAssertTrue(try store1.deleteBikeSync(bikeId: bikeDeleteId))
        let deleteSchedulesAfter = try store1.listMaintenanceSchedulesSync(bikeId: bikeDeleteId)
        XCTAssertEqual(deleteSchedulesAfter.count, 0)

        // Export v2 backup entries and verify manifest formatVersion == 2 + maintenance_schedules.json
        let v2Entries = try store1.exportBackupEntriesSync(exportedAtMs: 1_760_000_100_000)
        XCTAssertNotNil(v2Entries["maintenance_schedules.json"])
        let manifestObj = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(XCTUnwrap(v2Entries["manifest.json"]).utf8)) as? [String: Any]
        )
        XCTAssertEqual(manifestObj["formatVersion"] as? Int, 2)
        XCTAssertEqual(manifestObj["maintenanceScheduleCount"] as? Int, 2)
        XCTAssertEqual(manifestObj["includesHealthKitData"] as? Bool, false)

        // Restore v2 backup into fresh DB and verify signed chain/pads wear survives 100%
        let store2 = try SqliteAtlasMainStore(mainSqliteURL: dir2.appendingPathComponent("main.sqlite"))
        defer { store2.close() }
        _ = try store2.restoreBackupEntriesSync(v2Entries)
        let restoredBikesV2 = try store2.listBikesSync()
        let restoredKeep = try XCTUnwrap(restoredBikesV2.first(where: { $0.id == bikeKeepId }))
        XCTAssertEqual(restoredKeep.chainKmOffset, -195.0, accuracy: 0.001)
        XCTAssertEqual(restoredKeep.padsKmOffset, -640.0, accuracy: 0.001)
        XCTAssertEqual(try store2.listMaintenanceSchedulesSync(bikeId: bikeKeepId).count, 2)

        // Restore legacy v1 backup (without maintenance_schedules.json) cleanly and verify automatic migration
        var v1Entries = v2Entries
        v1Entries.removeValue(forKey: "maintenance_schedules.json")
        var v1Manifest = manifestObj
        v1Manifest["formatVersion"] = 1
        v1Manifest.removeValue(forKey: "maintenanceScheduleCount")
        v1Entries["manifest.json"] = String(
            decoding: try JSONSerialization.data(withJSONObject: v1Manifest, options: [.sortedKeys]),
            as: UTF8.self
        )
        let store3 = try SqliteAtlasMainStore(mainSqliteURL: dir3.appendingPathComponent("main.sqlite"))
        defer { store3.close() }
        _ = try store3.restoreBackupEntriesSync(v1Entries)
        let restoredBikesV1 = try store3.listBikesSync()
        let migratedBike = try XCTUnwrap(restoredBikesV1.first(where: { $0.id == bikeKeepId }))
        XCTAssertEqual(migratedBike.chainKmOffset, -195.0, accuracy: 0.001)
        XCTAssertEqual(try store3.listMaintenanceSchedulesSync(bikeId: bikeKeepId).count, 2)
    }

    func testIterativeH3BfsTerritoryIslandAchievementsAndPrivacyMaskedMilestoneSpec() {
        // 1. Iterative BFS over a 2,000-hex chain + a separate 50-hex cluster
        let chainIds = Set((1...2000).map(UInt64.init))
        let secondCluster = Set((10_000...10_049).map(UInt64.init))
        let allHexes = chainIds.union(secondCluster)

        let stats = TerritoryMilestoneEvaluator.computeIslands(hexIds: allHexes) { cell in
            var neighbors: [UInt64] = [cell]
            if cell > 1 { neighbors.append(cell - 1) }
            neighbors.append(cell + 1)
            return neighbors
        }
        XCTAssertEqual(stats.largestIslandCount, 2000)
        XCTAssertEqual(stats.secondLargestIslandCount, 50)
        XCTAssertEqual(stats.totalIslandCount, 2)
        XCTAssertEqual(stats.description, "TerritoryIslandStats(<redacted>)")

        // 2. Dashboard & 25/50/75/90% milestone evaluation
        let c1: UInt64 = 101
        let c2: UInt64 = 102
        let c3: UInt64 = 103
        let smallSet: Set<UInt64> = [c1, c2, c3]
        let neighbors: (UInt64) -> [UInt64] = { cell in
            switch cell {
            case c1: return [c1, c2]
            case c2: return [c1, c2, c3]
            case c3: return [c2, c3]
            default: return [cell]
            }
        }
        let coords: [UInt64: RedactedGeoPoint] = [
            c1: RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6100), // inside home zone
            c2: RedactedGeoPoint(latDeg: 55.7700, lonDeg: 37.6300),
            c3: RedactedGeoPoint(latDeg: 55.7720, lonDeg: 37.6350),
        ]

        let dash = TerritoryMilestoneEvaluator.evaluateDashboard(
            shareableHexIds: smallSet,
            regionName: "Москва",
            activePackTotalRideableHexCount: 10,
            exploredPackCount: 1,
            completedQuestsCount: 2,
            neighborsOf: neighbors
        )
        XCTAssertEqual(dash.shareableHexCount, 3)
        XCTAssertEqual(dash.masteryPercentInt, 30)
        XCTAssertEqual(dash.reachedMilestonePercent, 25)
        XCTAssertEqual(dash.nextMilestonePercent, 50)
        XCTAssertEqual(dash.largestIslandCount, 3)
        XCTAssertEqual(dash.pillars.count, 4)

        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7500,
            centerLonDeg: 37.6100,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_000,
            active: true
        )

        let specWithZone = TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: dash,
            shareableHexIds: smallSet,
            activePrivacyZones: [homeZone],
            hexCenterResolver: { coords[$0] },
            neighborsOf: neighbors
        )
        XCTAssertEqual(specWithZone.headerBadgeText, "ДОМ СКРЫТ")
        XCTAssertTrue(specWithZone.showPrivacyZoneChip)
        XCTAssertEqual(specWithZone.attributionText, "© OpenStreetMap contributors")
        XCTAssertEqual(specWithZone.dots.count, 2)
        XCTAssertEqual(specWithZone.maskedOutHexCount, 1)
        XCTAssertTrue(specWithZone.headlineText.contains("25%"))
        XCTAssertEqual(specWithZone.description, "MilestonePostcardSpec(<redacted>)")

        let specWithoutZone = TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: dash,
            shareableHexIds: smallSet,
            activePrivacyZones: [],
            hexCenterResolver: { coords[$0] },
            neighborsOf: neighbors
        )
        XCTAssertEqual(specWithoutZone.headerBadgeText, "ЗОНА НЕ ЗАДАНА")
        XCTAssertFalse(specWithoutZone.showPrivacyZoneChip)
        XCTAssertEqual(specWithoutZone.dots.count, 3)
        XCTAssertEqual(specWithoutZone.maskedOutHexCount, 0)
    }

    @MainActor
    func testMilestonePostcardRendersExact1080x1920PngInLightAndDarkThemes() throws {
        let dash = TerritoryDashboardSnapshot(
            regionName: "Москва",
            shareableHexCount: 37,
            masteryPercentInt: 31,
            masteryProgressFraction: 0.31,
            reachedMilestonePercent: 25,
            nextMilestonePercent: 50,
            nextMilestoneText: "Следующая веха: 50% региона",
            largestIslandCount: 37,
            totalIslandCount: 1,
            unlockedAchievementsCount: 3,
            totalAchievementsCount: 21,
            pillars: TerritoryDashboardSnapshot.defaultEmptyPillars,
            islandStats: TerritoryIslandStats(
                largestIslandHexIds: [1, 2, 3],
                largestIslandCount: 3,
                totalIslandCount: 1,
                secondLargestIslandCount: 0
            )
        )
        let spec = MilestonePostcardSpec(
            regionName: "Москва",
            headlineText: "МОСКВА · ОСВОЕНО 25%",
            islandStatText: "ОСТРОВ · 37 ГЕКСОВ",
            unlockedHexesText: "37 ГЕКСОВ H3 · 1 ОСТР.",
            achievementBadgeText: "ВЕХА 25% · 3/21 ДОСТИЖЕНИЙ",
            headerBadgeText: "ДОМ СКРЫТ",
            privacyBadgeText: "Privacy Zone скрыта",
            privacySummaryText: "Зона «Дом» скрыта (+100 м буфер) · без данных Apple Health",
            showPrivacyZoneChip: true,
            attributionText: "© OpenStreetMap contributors",
            dots: [
                MilestoneHexDot(normalizedX: 0.45, normalizedY: 0.45, isLargestIsland: true, isFrontier: false),
                MilestoneHexDot(normalizedX: 0.55, normalizedY: 0.50, isLargestIsland: true, isFrontier: true),
            ],
            privacyZoneMarkers: [MilestoneNormalizedPoint(x: 0.28, y: 0.70)],
            maskedOutHexCount: 2
        )

        for mode in [TvThemeMode.atlasLight, TvThemeMode.atlasDark] {
            let url = try XCTUnwrap(
                DataMilestoneShareCardView.renderMilestonePostcardPng(spec: spec, theme: TvTheme.resolve(mode))
            )
            defer { try? FileManager.default.removeItem(at: url) }
            let data = try Data(contentsOf: url)
            XCTAssertGreaterThan(data.count, 1024)
            // PNG signature + IHDR width/height bytes (big-endian at offsets 16..23)
            let pngSig: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
            XCTAssertEqual(Array(data.prefix(8)), pngSig)
            let width = data.subdata(in: 16..<20).withUnsafeBytes { $0.load(as: UInt32.self).bigEndian }
            let height = data.subdata(in: 20..<24).withUnsafeBytes { $0.load(as: UInt32.self).bigEndian }
            XCTAssertEqual(width, 1080)
            XCTAssertEqual(height, 1920)
        }
        _ = dash
    }
}
