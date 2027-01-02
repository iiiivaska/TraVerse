import CoreGraphics
import Foundation
import ImageIO
import SQLite3
import SwiftUI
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

        // Export v4 backup entries and verify manifest formatVersion == 4 + maintenance_schedules.json
        let v4Entries = try store1.exportBackupEntriesSync(exportedAtMs: 1_760_000_100_000)
        XCTAssertNotNil(v4Entries["maintenance_schedules.json"])
        let manifestObj = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(XCTUnwrap(v4Entries["manifest.json"]).utf8)) as? [String: Any]
        )
        XCTAssertEqual(manifestObj["formatVersion"] as? Int, 4)
        XCTAssertEqual(manifestObj["maintenanceScheduleCount"] as? Int, 2)
        XCTAssertEqual(manifestObj["includesHealthKitData"] as? Bool, false)

        // Restore legacy v2 backup into fresh DB and verify signed chain/pads wear survives 100%
        var v2Entries = v4Entries
        v2Entries.removeValue(forKey: "saved_routes.json")
        v2Entries.removeValue(forKey: "maintenance_schedule_meta.json")
        v2Entries.removeValue(forKey: "maintenance_history.json")
        var v2Manifest = manifestObj
        v2Manifest["formatVersion"] = 2
        v2Entries["manifest.json"] = String(
            decoding: try JSONSerialization.data(withJSONObject: v2Manifest, options: [.sortedKeys]),
            as: UTF8.self
        )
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

    func testSqliteSaveBikeAndScheduleUpsertPreservesV4MetaAndHistoryScheduleId() throws {
        let dir = try makeTempDir("sqlite-v4-fk-preserve")
        defer { try? FileManager.default.removeItem(at: dir) }

        let dbURL = dir.appendingPathComponent("main.sqlite")
        let store = try SqliteAtlasMainStore(mainSqliteURL: dbURL)
        defer { store.close() }

        let bikeId = TraVerseUuidV7Generator.generate()
        try store.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Canyon Grail",
            valhallaProfile: .lightGravel,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_766_000_000_000
        ))

        let schedulesBefore = try store.listMaintenanceSchedulesSync(bikeId: bikeId)
        let chainSchedule = try XCTUnwrap(schedulesBefore.first(where: { $0.componentName.lowercased().contains("цеп") }))

        // Apply exact SQLDelight v4 DDL and seed child meta + history rows referencing chainSchedule.id
        var rawDb: OpaquePointer?
        XCTAssertEqual(sqlite3_open(dbURL.path, &rawDb), SQLITE_OK)
        defer { sqlite3_close(rawDb) }
        let db = try XCTUnwrap(rawDb)
        let seedSql = """
            PRAGMA foreign_keys = ON;
            CREATE TABLE IF NOT EXISTS maintenance_schedule_meta (
                schedule_id TEXT NOT NULL PRIMARY KEY,
                preset_kind TEXT NOT NULL DEFAULT 'CUSTOM',
                notes TEXT,
                last_alerted_cycle_token TEXT,
                created_at_ms INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (schedule_id) REFERENCES maintenance_schedules(id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS maintenance_history (
                id TEXT NOT NULL PRIMARY KEY,
                bike_id TEXT NOT NULL,
                schedule_id TEXT,
                component_name TEXT NOT NULL,
                preset_kind TEXT NOT NULL DEFAULT 'CUSTOM',
                action_label TEXT NOT NULL,
                serviced_at_ms INTEGER NOT NULL,
                odometer_meters REAL NOT NULL,
                notes TEXT,
                FOREIGN KEY (bike_id) REFERENCES bikes(id) ON DELETE CASCADE,
                FOREIGN KEY (schedule_id) REFERENCES maintenance_schedules(id) ON DELETE SET NULL
            );
            INSERT INTO maintenance_schedule_meta(schedule_id, preset_kind, notes, last_alerted_cycle_token, created_at_ms)
            VALUES ('\(chainSchedule.id)', 'CHAIN', 'Squirt wax', 'tok-1', 1766000000100);
            INSERT INTO maintenance_history(id, bike_id, schedule_id, component_name, preset_kind, action_label, serviced_at_ms, odometer_meters, notes)
            VALUES ('hist-ios-1', '\(bikeId)', '\(chainSchedule.id)', 'Цепь', 'CHAIN', 'Смазал', 1766000000200, 12000.0, 'Before ride');
            """
        XCTAssertEqual(sqlite3_exec(db, seedSql, nil, nil, nil), SQLITE_OK)

        // Re-save the bike with updated chain limit (exercises SqliteAtlasMainStore.saveMaintenanceSchedule ON CONFLICT DO UPDATE)
        try store.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Canyon Grail Updated",
            valhallaProfile: .lightGravel,
            chainKmOffset: 15.0,
            chainKmLimit: 450.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_766_000_000_000
        ))

        let schedulesAfter = try store.listMaintenanceSchedulesSync(bikeId: bikeId)
        let updatedChain = try XCTUnwrap(schedulesAfter.first(where: { $0.id == chainSchedule.id }))
        XCTAssertEqual(updatedChain.intervalMeters ?? 0.0, 450_000.0, accuracy: 1e-6)

        // Verify maintenance_schedule_meta survived with preset_kind, notes, and last_alerted_cycle_token intact
        var metaStmt: OpaquePointer?
        defer { sqlite3_finalize(metaStmt) }
        XCTAssertEqual(
            sqlite3_prepare_v2(
                db,
                "SELECT preset_kind, notes, last_alerted_cycle_token FROM maintenance_schedule_meta WHERE schedule_id = '\(chainSchedule.id)';",
                -1,
                &metaStmt,
                nil
            ),
            SQLITE_OK
        )
        XCTAssertEqual(sqlite3_step(metaStmt), SQLITE_ROW)
        XCTAssertEqual(String(cString: sqlite3_column_text(metaStmt, 0)), "CHAIN")
        XCTAssertEqual(String(cString: sqlite3_column_text(metaStmt, 1)), "Squirt wax")
        XCTAssertEqual(String(cString: sqlite3_column_text(metaStmt, 2)), "tok-1")

        // Verify maintenance_history.schedule_id stayed linked (NOT nullified by ON DELETE SET NULL)
        var histStmt: OpaquePointer?
        defer { sqlite3_finalize(histStmt) }
        XCTAssertEqual(
            sqlite3_prepare_v2(
                db,
                "SELECT schedule_id FROM maintenance_history WHERE id = 'hist-ios-1';",
                -1,
                &histStmt,
                nil
            ),
            SQLITE_OK
        )
        XCTAssertEqual(sqlite3_step(histStmt), SQLITE_ROW)
        XCTAssertNotEqual(sqlite3_column_type(histStmt, 0), SQLITE_NULL)
        XCTAssertEqual(String(cString: sqlite3_column_text(histStmt, 0)), chainSchedule.id)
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
            maskedOutHexCount: 2
        )

        for mode in [TvThemeMode.atlasLight, TvThemeMode.atlasDark] {
            let url = try XCTUnwrap(
                DataMilestoneShareCardView.renderMilestonePostcardPng(spec: spec, theme: TvTheme.resolve(mode))
            )
            defer { TraVerseShareTempStorage.cleanupExportedFile(at: url) }
            XCTAssertTrue(url.lastPathComponent.hasPrefix("traverse-milestone-9x16-"))
            XCTAssertTrue(url.lastPathComponent.hasSuffix(".png"))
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
        // Repeated share taps generate unique UUID filenames inside Caches/TraVerseShareTemp (cleaned up post-share).
        let firstURL = try XCTUnwrap(
            DataMilestoneShareCardView.renderMilestonePostcardPng(spec: spec, theme: TvTheme.resolve(.atlasLight))
        )
        let secondURL = try XCTUnwrap(
            DataMilestoneShareCardView.renderMilestonePostcardPng(spec: spec, theme: TvTheme.resolve(.atlasDark))
        )
        defer {
            TraVerseShareTempStorage.cleanupExportedFile(at: firstURL)
            TraVerseShareTempStorage.cleanupExportedFile(at: secondURL)
        }
        XCTAssertNotEqual(firstURL, secondURL)
        XCTAssertTrue(secondURL.lastPathComponent.hasPrefix("traverse-milestone-9x16-"))
        XCTAssertTrue(secondURL.lastPathComponent.hasSuffix(".png"))
        _ = dash
    }

    @MainActor
    func testMilestonePostcardPreviewAndPngOmitPrivacyZoneMarkerWhenCenterInsideFrame() throws {
        let hexInsideRadius: UInt64 = 0x8a1f1d481707fff
        let hexInsideBuffer: UInt64 = 0x8a1f1d481717fff
        let hexNorth: UInt64 = 0x8a1f1d481727fff
        let hexSouth: UInt64 = 0x8a1f1d481737fff
        let hexWest: UInt64 = 0x8a1f1d481747fff
        let hexEast: UInt64 = 0x8a1f1d481757fff

        // Active HOME Privacy Zone with jittered effectiveCenter = (55.7505, 37.6105), radius 500m (+100m buffer = 600m).
        let homeZone = PersistedPrivacyZone(
            id: "0193a5b0-0000-7000-8000-000000000107",
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7500,
            centerLonDeg: 37.6100,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0005,
            jitterLonDeg: 0.0005,
            createdAtMs: 1_000,
            active: true
        )

        // Four allowed hexes surround effectiveCenter on N/S/W/E (~2 km away) so the zone center lies strictly inside the frame bbox.
        let coords: [UInt64: RedactedGeoPoint] = [
            hexInsideRadius: RedactedGeoPoint(latDeg: 55.7505, lonDeg: 37.6105), // 0 m from effectiveCenter (masked)
            hexInsideBuffer: RedactedGeoPoint(latDeg: 55.7554, lonDeg: 37.6105), // ~545 m from effectiveCenter (masked by +100m buffer)
            hexNorth: RedactedGeoPoint(latDeg: 55.7685, lonDeg: 37.6105),        // ~2.0 km N (allowed)
            hexSouth: RedactedGeoPoint(latDeg: 55.7325, lonDeg: 37.6105),        // ~2.0 km S (allowed)
            hexWest: RedactedGeoPoint(latDeg: 55.7505, lonDeg: 37.5785),         // ~2.0 km W (allowed)
            hexEast: RedactedGeoPoint(latDeg: 55.7505, lonDeg: 37.6425),         // ~2.0 km E (allowed)
        ]
        let allowedCoords = [hexNorth, hexSouth, hexWest, hexEast].compactMap { coords[$0] }
        XCTAssertTrue(
            homeZone.effectiveCenterLatDeg > (allowedCoords.map(\.latDeg).min() ?? .greatestFiniteMagnitude) &&
                homeZone.effectiveCenterLatDeg < (allowedCoords.map(\.latDeg).max() ?? -.greatestFiniteMagnitude) &&
                homeZone.effectiveCenterLonDeg > (allowedCoords.map(\.lonDeg).min() ?? .greatestFiniteMagnitude) &&
                homeZone.effectiveCenterLonDeg < (allowedCoords.map(\.lonDeg).max() ?? -.greatestFiniteMagnitude),
            "Fixture invariant: active privacy zone effectiveCenter must lie strictly inside the allowed hexes bbox"
        )

        let adjacency: [UInt64: [UInt64]] = [
            hexInsideRadius: [hexInsideRadius],
            hexInsideBuffer: [hexInsideBuffer],
            hexNorth: [hexNorth, hexEast],
            hexEast: [hexEast, hexNorth],
            hexSouth: [hexSouth],
            hexWest: [hexWest],
        ]
        let neighborsOf: (UInt64) -> [UInt64] = { adjacency[$0] ?? [] }
        let unlockedHexes = Set(coords.keys)

        let dashboard = TerritoryMilestoneEvaluator.evaluateDashboard(
            shareableHexIds: unlockedHexes,
            regionName: "Москва",
            activePackTotalRideableHexCount: 24,
            exploredPackCount: 1,
            completedQuestsCount: 1,
            neighborsOf: neighborsOf
        )

        let spec = TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: dashboard,
            shareableHexIds: unlockedHexes,
            activePrivacyZones: [homeZone],
            hexCenterResolver: { coords[$0] },
            neighborsOf: neighborsOf
        )

        // 1) Projection & filtering: both protected hexes excluded, all 4 surrounding allowed hexes kept,
        //    and no projected dot lands near the projected zone center (0.50, 0.45).
        XCTAssertTrue(spec.showPrivacyZoneChip)
        XCTAssertEqual(spec.headerBadgeText, "ДОМ СКРЫТ")
        XCTAssertEqual(spec.maskedOutHexCount, 2)
        XCTAssertEqual(spec.dots.count, 4)
        for dot in spec.dots {
            let distFromCenter = hypot(dot.normalizedX - 0.50, dot.normalizedY - 0.45)
            XCTAssertGreaterThan(
                distFromCenter,
                0.15,
                "All surviving allowed hexes must remain outside the central masked zone area"
            )
        }

        // 2) Model contract: MilestonePostcardSpec must not carry privacyZoneMarkers coordinates.
        let leakedMarkerField = Mirror(reflecting: spec).children.first { $0.label == "privacyZoneMarkers" }
        XCTAssertNil(
            leakedMarkerField,
            "MilestonePostcardSpec must not expose privacyZoneMarkers coordinates"
        )

        // 3) Real rendered 1080x1920 PNG pixel verification (shared MilestoneHexConstellationCanvas used by both
        //    SwiftUI preview and PNG export): central map area around projected zone center (0.50, 0.45) must have
        //    0 marker pixels compared to an identical constellation without showPrivacyZoneChip, while all 4 allowed
        //    hexes visibly render.
        let controlSpec = MilestonePostcardSpec(
            regionName: spec.regionName,
            headlineText: spec.headlineText,
            islandStatText: spec.islandStatText,
            unlockedHexesText: spec.unlockedHexesText,
            achievementBadgeText: spec.achievementBadgeText,
            headerBadgeText: spec.headerBadgeText,
            privacyBadgeText: spec.privacyBadgeText,
            privacySummaryText: spec.privacySummaryText,
            privacyRadiusMeters: spec.privacyRadiusMeters,
            showPrivacyZoneChip: false,
            attributionText: spec.attributionText,
            dots: spec.dots,
            maskedOutHexCount: spec.maskedOutHexCount
        )
        let emptyDotsSpec = MilestonePostcardSpec(
            regionName: spec.regionName,
            headlineText: spec.headlineText,
            islandStatText: spec.islandStatText,
            unlockedHexesText: spec.unlockedHexesText,
            achievementBadgeText: spec.achievementBadgeText,
            headerBadgeText: spec.headerBadgeText,
            privacyBadgeText: spec.privacyBadgeText,
            privacySummaryText: spec.privacySummaryText,
            privacyRadiusMeters: spec.privacyRadiusMeters,
            showPrivacyZoneChip: false,
            attributionText: spec.attributionText,
            dots: [],
            maskedOutHexCount: spec.maskedOutHexCount
        )

        for mode in [TvThemeMode.atlasLight, TvThemeMode.atlasDark] {
            let theme = TvTheme.resolve(mode)
            let zoneURL = try XCTUnwrap(DataMilestoneShareCardView.renderMilestonePostcardPng(spec: spec, theme: theme))
            let controlURL = try XCTUnwrap(DataMilestoneShareCardView.renderMilestonePostcardPng(spec: controlSpec, theme: theme))
            let emptyURL = try XCTUnwrap(DataMilestoneShareCardView.renderMilestonePostcardPng(spec: emptyDotsSpec, theme: theme))
            defer {
                TraVerseShareTempStorage.cleanupExportedFile(at: zoneURL)
                TraVerseShareTempStorage.cleanupExportedFile(at: controlURL)
                TraVerseShareTempStorage.cleanupExportedFile(at: emptyURL)
            }

            let zonePixels = try decodeRgba8(pngURL: zoneURL)
            let controlPixels = try decodeRgba8(pngURL: controlURL)
            let emptyPixels = try decodeRgba8(pngURL: emptyURL)
            XCTAssertEqual(zonePixels.width, 1080)
            XCTAssertEqual(zonePixels.height, 1920)
            XCTAssertEqual(controlPixels.width, 1080)
            XCTAssertEqual(controlPixels.height, 1920)

            // Central region around projected zone center (nx=0.50, ny=0.45 in ~1350px map canvas -> ~(540, 635))
            let centerDiffPixels = countDiffPixels(
                lhs: zonePixels,
                rhs: controlPixels,
                xRange: 360..<720,
                yRange: 440..<840
            )
            XCTAssertEqual(
                centerDiffPixels,
                0,
                "Privacy zone marker leaked \(centerDiffPixels) pixels into central map area of \(mode) 1080x1920 PNG"
            )

            // Confirm all 4 surrounding allowed hexes visibly rendered on the map canvas
            let renderedHexPixels = countDiffPixels(
                lhs: zonePixels,
                rhs: emptyPixels,
                xRange: 64..<1016,
                yRange: 100..<1150
            )
            XCTAssertGreaterThan(
                renderedHexPixels,
                1_000,
                "Allowed surrounding hexes must remain visibly rendered in \(mode) 1080x1920 PNG"
            )
        }
    }

    private struct DecodedRgbaImage {
        let width: Int
        let height: Int
        let bytes: [UInt8]
    }

    private func decodeRgba8(pngURL: URL) throws -> DecodedRgbaImage {
        let data = try Data(contentsOf: pngURL)
        let source = try XCTUnwrap(CGImageSourceCreateWithData(data as CFData, nil))
        let cgImage = try XCTUnwrap(CGImageSourceCreateImageAtIndex(source, 0, nil))
        let width = cgImage.width
        let height = cgImage.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        let ctx = try XCTUnwrap(
            CGContext(
                data: &bytes,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: bitmapInfo
            )
        )
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
        return DecodedRgbaImage(width: width, height: height, bytes: bytes)
    }

    private func countDiffPixels(
        lhs: DecodedRgbaImage,
        rhs: DecodedRgbaImage,
        xRange: Range<Int>,
        yRange: Range<Int>,
        channelTolerance: Int = 2
    ) -> Int {
        var diffs = 0
        for y in yRange {
            let rowOffset = y * lhs.width * 4
            for x in xRange {
                let idx = rowOffset + x * 4
                let dr = abs(Int(lhs.bytes[idx]) - Int(rhs.bytes[idx]))
                let dg = abs(Int(lhs.bytes[idx + 1]) - Int(rhs.bytes[idx + 1]))
                let db = abs(Int(lhs.bytes[idx + 2]) - Int(rhs.bytes[idx + 2]))
                if dr > channelTolerance || dg > channelTolerance || db > channelTolerance {
                    diffs += 1
                }
            }
        }
        return diffs
    }

    @MainActor
    func testQuestRidePersistsQuestIdUnlocksQuestsPillarAndRefreshesDashboardOnFinishAndImport() async throws {
        let dir = try makeTempDir("quest-pillar")
        let restoreDir = try makeTempDir("quest-pillar-restore")
        defer {
            try? FileManager.default.removeItem(at: dir)
            try? FileManager.default.removeItem(at: restoreDir)
        }

        let storeDb = try SqliteAtlasMainStore(mainSqliteURL: dir.appendingPathComponent("main.sqlite"))
        defer { storeDb.close() }

        let riderId = TraVerseUuidV7Generator.generate()
        let questId = TraVerseUuidV7Generator.generate()
        let freeRideId = TraVerseUuidV7Generator.generate()

        // Verify TraVerseUiStore forwards questId on startQuestRide and refreshes territoryDashboard on completion + import
        final class CapturingForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
            private let lock = NSLock()
            private var _capturedQuestId: String?
            var capturedQuestId: String? { lock.withLock { _capturedQuestId } }

            func startRide(title: String?) -> Bool { true }
            func startRide(title: String?, questId: String?) -> Bool {
                lock.withLock { _capturedQuestId = questId }
                return true
            }
            func loadPostRideSummary(rideId: String) {}
            func loadCompletedRideSummaryIfAvailable() {}
            func prepareExportPreview(seed: Int64, forSocialShare: Bool) {}
            func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool { true }
            func startActivityImport(fileURLs: [URL]) -> Bool { true }
            func overrideQuarantinedDescent() {}
            func selectPaywallSku(_ sku: TraVersePaywallSku) {}
            func purchaseSelectedSku() {}
            func continueFree() {}
        }
        struct StubImportPort: TraVerseActivityImportPort {
            func startImport(fileURLs: [URL]) async throws -> ActivityImportDispatchResult {
                ActivityImportDispatchResult(archiveName: "import.gpx", queuedFileCount: 1, completedHexCount: 2)
            }
        }
        final class StubLocationSession: LocationSessionPort, @unchecked Sendable {
            var authorizationStatus: LocationAuthorizationStatus = .authorizedAlways
            private var startedRideId: String?
            private let lock = NSLock()
            var rideId: String? { lock.withLock { startedRideId } }
            func startBackgroundSession(rideId: String) throws {
                lock.withLock { startedRideId = rideId }
            }
            func stopBackgroundSession() {}
        }
        final class StubNativeCore: NativeCoreBridging, @unchecked Sendable {
            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func close() {}
        }
        final class StubHealthKit: HealthKitPort, @unchecked Sendable {
            func purgeAllHealthKitData() {}
        }
        final class StubEntitlements: RevenueCatEntitlementPort, @unchecked Sendable {
            func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
        }

        let forwarder = CapturingForwarder()
        let locationSession = StubLocationSession()
        let screens = PresentationScreenBundle(
            atlasMap: TraVerseLiveScreenPort(id: "atlas"),
            activeRideHud: TraVerseLiveScreenPort(id: "hud"),
            postRideSummary: TraVerseLiveScreenPort(id: "summary"),
            bulkImport: TraVerseLiveScreenPort(id: "import"),
            privacyZone: TraVerseLiveScreenPort(id: "privacy"),
            bikeGarage: TraVerseLiveScreenPort(id: "garage"),
            paywall: TraVerseLiveScreenPort(id: "paywall")
        )
        let graph = try TraVerseAppGraph(
            storagePaths: try TraVerseStoragePaths.defaultContainer(baseDirectory: dir),
            nativeCore: StubNativeCore(),
            locationSession: locationSession,
            healthKit: StubHealthKit(),
            entitlements: StubEntitlements(),
            redactor: TraVerseProductionRedactor(),
            screens: screens
        )
        defer { graph.close() }
        let uiStore = TraVerseUiStore(
            appGraph: graph,
            activityImportPort: StubImportPort(),
            intentForwarder: forwarder
        )
        var questCount = 0
        var shareableCells: Set<UInt64> = []
        uiStore.onCompletedQuestsCount = { questCount }
        uiStore.onShareableUnlockedHexIds = { shareableCells }
        uiStore.setActiveQuestRoute(
            [RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.61), RedactedGeoPoint(latDeg: 55.76, lonDeg: 37.62)],
            totalDistanceMeters: 1_500,
            questId: questId
        )
        uiStore.startQuestRide(questTitle: "Квест: Центр")
        XCTAssertEqual(forwarder.capturedQuestId, questId)

        let questRideId = try XCTUnwrap(locationSession.rideId)
        uiStore.finishActiveRide()
        XCTAssertEqual(uiStore.activeRide.phase, .finalizing)

        try storeDb.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: freeRideId,
            riderId: riderId,
            questId: nil,
            title: "Свободный заезд",
            startedAtMs: 1_760_000_000_000,
            endedAtMs: 1_760_000_600_000,
            distanceMeters: 2_000,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            fixes: []
        ))
        XCTAssertEqual(try storeDb.completedQuestsCountSync(), 0)

        try storeDb.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: questRideId,
            riderId: riderId,
            questId: questId,
            title: "Квест: Центр",
            startedAtMs: 1_760_001_000_000,
            endedAtMs: 1_760_001_600_000,
            distanceMeters: 3_500,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481717fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            fixes: []
        ))
        XCTAssertEqual(try storeDb.completedQuestsCountSync(), 1)

        // Verify v2 backup round-trip preserves quest_id
        let backupEntries = try storeDb.exportBackupEntriesSync(exportedAtMs: 1_760_002_000_000)
        let restoredDb = try SqliteAtlasMainStore(mainSqliteURL: restoreDir.appendingPathComponent("main.sqlite"))
        defer { restoredDb.close() }
        _ = try restoredDb.restoreBackupEntriesSync(backupEntries)
        XCTAssertEqual(try restoredDb.completedQuestsCountSync(), 1)

        questCount = try storeDb.completedQuestsCountSync()
        shareableCells = [0x8a1f1d481717fff]
        uiStore.notifyCompletedRideAvailable(rideId: questRideId)
        let questsPillar = try XCTUnwrap(uiStore.territoryDashboard.pillars.first(where: { $0.pillar == .questsCompleted }))
        XCTAssertEqual(questsPillar.unlockedCount, 1)

        // Completing a bulk track import also refreshes territoryDashboard automatically
        shareableCells = [0x8a1f1d481717fff, 0x8a1f1d481727fff, 0x8a1f1d481737fff]
        await uiStore.handleImportedActivityFiles([dir.appendingPathComponent("ride.gpx")])
        XCTAssertEqual(uiStore.territoryDashboard.shareableHexCount, 3)
    }

    @MainActor
    func testCrossRegionHexesDoNotInflateActivePackMasteryAndNewChapterRequiresRealHexesInBothPacks() throws {
        let packsRoot = try makeTempDir("tvhx-multipack")
        defer { try? FileManager.default.removeItem(at: packsRoot) }

        final class MinimalNativeCore: NativeCoreBridging, @unchecked Sendable {
            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data { data }
            func close() {}
        }

        // Build real uncompressed TVHX v1 hex_index.bin.zst files for SPb (10 hexes) and Moscow (10 hexes)
        let spbPackHexes: [UInt64] = (1...10).map { 0x8a2200000000000 + UInt64($0) }
        let moscowPackHexes: [UInt64] = (1...10).map { 0x8a1100000000000 + UInt64($0) }
        try writeTvhxIndex(cells: spbPackHexes, to: packsRoot.appendingPathComponent("ru-spe-spb/hex_index.bin.zst"))
        try writeTvhxIndex(cells: moscowPackHexes, to: packsRoot.appendingPathComponent("ru-mow-moscow/hex_index.bin.zst"))

        let demProvider = RegionPackDemProvider(regionPacksDirectory: packsRoot, nativeCore: MinimalNativeCore())
        XCTAssertEqual(demProvider.totalRideableHexCount(packId: "ru-spe-spb"), 10)
        XCTAssertEqual(demProvider.totalRideableHexCount(packId: "ru-mow-moscow"), 10)

        let uiStore = TraVerseUiStore()
        uiStore.atlasMap.activePackName = "Санкт-Петербург"
        uiStore.activeRegionPackTotalHexCount = 10
        uiStore.regionPackManager = RegionPackManagerSnapshot(
            packs: [
                RegionPackManagerItemSnapshot(packId: "ru-spe-spb", displayName: "Санкт-Петербург", sizeBytes: 60_000_000, hexCount: 10, isDownloaded: true, isActive: true, isHomePack: true),
                RegionPackManagerItemSnapshot(packId: "ru-mow-moscow", displayName: "Москва", sizeBytes: 94_000_000, hexCount: 10, isDownloaded: true, isActive: false, isHomePack: false),
            ],
            activePackId: "ru-spe-spb",
            homePackId: "ru-spe-spb"
        )
        uiStore.onCountHexesInPack = { packId, ids in
            demProvider.countUnlockedHexesInPack(packId: packId, unlockedHexIds: ids)
        }
        uiStore.onInstalledRegionPacks = {
            [
                InstalledRegionPackDescriptor(packId: "ru-spe-spb", totalRideableHexCount: 10),
                InstalledRegionPackDescriptor(packId: "ru-mow-moscow", totalRideableHexCount: 10),
            ]
        }

        // Case A: 2 downloaded packs, but user only has 5 shareable Moscow hexes (0 in active SPb)
        var currentHexes = Set(moscowPackHexes.prefix(5))
        uiStore.onShareableUnlockedHexIds = { currentHexes }
        uiStore.refreshTerritoryDashboard()
        XCTAssertEqual(uiStore.territoryDashboard.masteryPercentInt, 0, "Moscow hexes must NOT inflate SPb mastery %")
        let masteryPillarA = try XCTUnwrap(uiStore.territoryDashboard.pillars.first(where: { $0.pillar == .regionMastery }))
        XCTAssertEqual(masteryPillarA.unlockedCount, 0, "NEW_CHAPTER must stay locked when 2nd pack has 0 unlocked hexes")

        // Case B: user unlocks 2 SPb hexes + 5 Moscow hexes -> SPb is 20% (NOT 70%), NEW_CHAPTER unlocks (1/5 in regionMastery)!
        currentHexes.formUnion(spbPackHexes.prefix(2))
        uiStore.refreshTerritoryDashboard()
        XCTAssertEqual(uiStore.territoryDashboard.masteryPercentInt, 20, "SPb mastery must be strictly 2/10 = 20%, not 7/10 = 70%")
        let masteryPillarB = try XCTUnwrap(uiStore.territoryDashboard.pillars.first(where: { $0.pillar == .regionMastery }))
        XCTAssertEqual(masteryPillarB.unlockedCount, 1, "NEW_CHAPTER must unlock when both installed packs have real shareable hexes")
    }

    private func writeTvhxIndex(cells: [UInt64], to fileURL: URL) throws {
        try FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        let sorted = cells.sorted()
        var records = Data()
        records.reserveCapacity(sorted.count * 12)
        for cell in sorted {
            var leCell = cell.littleEndian
            withUnsafeBytes(of: &leCell) { records.append(contentsOf: $0) }
            var elev = Int16(25).littleEndian
            withUnsafeBytes(of: &elev) { records.append(contentsOf: $0) }
            records.append(contentsOf: [0, 0])
        }
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in records {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                let mask = UInt32(bitPattern: -Int32(crc & 1))
                crc = (crc >> 1) ^ (0xEDB8_8320 & mask)
            }
        }
        crc = ~crc

        var payload = Data()
        payload.append(contentsOf: [0x54, 0x56, 0x48, 0x58]) // "TVHX"
        var version = UInt16(1).littleEndian
        withUnsafeBytes(of: &version) { payload.append(contentsOf: $0) }
        payload.append(contentsOf: [10, 0]) // res=10, flags=0
        var count = UInt32(sorted.count).littleEndian
        withUnsafeBytes(of: &count) { payload.append(contentsOf: $0) }
        payload.append(contentsOf: [UInt8](repeating: 0, count: 8)) // reserved
        var leCrc = crc.littleEndian
        withUnsafeBytes(of: &leCrc) { payload.append(contentsOf: $0) }
        payload.append(records)
        try payload.write(to: fileURL, options: .atomic)
    }
}
