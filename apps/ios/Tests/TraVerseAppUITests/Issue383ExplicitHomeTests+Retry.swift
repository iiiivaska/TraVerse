import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

private let moscow = "ru-mow-moscow"
private let area = "ru-mos-region"
private let t0: Int64 = 1_800_000_000_000
private let day: Int64 = 86_400_000

extension Issue383ExplicitHomeTests {
    @MainActor
    func testDownloadRetriesReadBeforeFreeDecisionAndHonorsThirtyDayBoundary() async throws {
        let saved = KeychainQuotaState(onboardingFirstQuestUsed: true, smartQuestUsageEpochMs: [t0],
                                       homeRegionPackId: area, lastHomePackSwitchEpochMs: t0,
                                       maxSeenWallClockMs: t0 + 2 * day)
        let io = try RetryBacking(saved)
        io.failReads = true
        let store = makeFreeStore(io)
        store.configureRegionPackCatalog(entries: [], installedPackIds: [], activePackId: nil)
        var starts: [String] = []
        store.onDownloadManagedRegionPack = { id, _ in starts.append(id); return true }
        for _ in 0..<2 {
            await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0)
            XCTAssertNotNil(store.regionPackManager.errorMessage)
            XCTAssertTrue(starts.isEmpty)
            XCTAssertEqual(try io.snapshot(), saved)
        }
        XCTAssertEqual(io.readAttempts, 3)
        io.failReads = false
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0)
        XCTAssertEqual(store.currentRoute, .paywallProOffer)
        XCTAssertEqual(store.regionPackManager.homePackId, area)
        XCTAssertEqual(store.regionPackManager.homePackCooldownDaysRemaining, 28)
        XCTAssertEqual(try io.snapshot(), saved)
        store.navigate(to: .mapHomeOffline)
        io.failReads = true
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0 + 40 * day)
        XCTAssertTrue(starts.isEmpty)
        XCTAssertNotNil(store.regionPackManager.errorMessage)
        XCTAssertEqual(store.regionPackManager.homePackId, area)
        XCTAssertEqual(store.regionPackManager.lastHomePackSwitchEpochMs, t0)
        XCTAssertEqual(store.regionPackManager.maxSeenWallClockMs, saved.maxSeenWallClockMs)
        XCTAssertEqual(try io.snapshot(), saved)
        io.failReads = false
        let boundary = t0 + 30 * day
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: boundary - 1)
        XCTAssertTrue(starts.isEmpty)
        XCTAssertEqual(store.regionPackManager.homePackCooldownDaysRemaining, 1)
        XCTAssertEqual(try io.snapshot()?.lastHomePackSwitchEpochMs, t0)
        store.navigate(to: .mapHomeOffline)
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: boundary)
        XCTAssertEqual(starts, [moscow])
        var expected = saved
        expected.homeRegionPackId = moscow
        expected.lastHomePackSwitchEpochMs = boundary
        expected.maxSeenWallClockMs = boundary
        XCTAssertEqual(try io.snapshot(), expected)
        XCTAssertNil(store.regionPackManager.errorMessage)
    }

    @MainActor
    func testRetryPublishesConfirmedHomeEvenWhenExplicitChangeIsDeniedOrWriteFails() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let entries = try installedEntries(root)
        for cooldown in [true, false] {
            let saved = KeychainQuotaState(homeRegionPackId: area, lastHomePackSwitchEpochMs: cooldown ? t0 : nil,
                                           maxSeenWallClockMs: t0)
            let io = try RetryBacking(saved)
            io.failReads = true
            let store = makeFreeStore(io, root: root)
            store.configureRegionPackCatalog(entries: entries, installedPackIds: [area, moscow], activePackId: moscow)
            XCTAssertFalse(store.regionPackManager.packs.contains(where: \.isHomePack))
            io.failReads = false
            io.failWrites = true
            store.setManagedHomeRegionPack(packId: moscow)
            XCTAssertNotNil(store.regionPackManager.errorMessage)
            XCTAssertEqual(store.regionPackManager.homePackId, area)
            XCTAssertEqual(store.regionPackManager.packs.filter(\.isHomePack).map(\.packId), [area])
            XCTAssertEqual(store.regionPackManager.activePackId, moscow)
            XCTAssertEqual(store.regionPackManager.homePackCooldownDaysRemaining, cooldown ? 30 : nil)
            XCTAssertNotNil(store.regionPackManager.freeLimitBannerMessage)
            XCTAssertEqual(io.writeAttempts, cooldown ? 0 : 1)
            XCTAssertEqual(try io.snapshot(), saved)
        }
    }

    @MainActor
    func testMigrationWriteFailureRetainsLegacyUntilDownloadRetryCommits() async throws {
        let saved = KeychainQuotaState(smartQuestUsageEpochMs: [t0], maxSeenWallClockMs: t0)
        let io = try RetryBacking(saved)
        let defaults = try XCTUnwrap(LegacyMemoryDefaults(suiteName: UUID().uuidString))
        let home = TraVerseUiStore.homePackQuotaIdDefaultsKey
        let date = TraVerseUiStore.homePackSwitchEpochDefaultsKey
        let maximum = TraVerseUiStore.homePackMaxWallClockDefaultsKey
        defaults.values = [home: area, date: NSNumber(value: t0), maximum: NSNumber(value: t0 + day)]
        io.failWrites = true
        let store = makeFreeStore(io, defaults: defaults)
        var starts = 0
        store.onDownloadManagedRegionPack = { _, _ in starts += 1; return true }
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0)
        XCTAssertEqual(starts, 0)
        XCTAssertEqual(io.writeAttempts, 2)
        XCTAssertEqual(try io.snapshot(), saved)
        XCTAssertEqual(defaults.values.count, 3)
        XCTAssertNil(store.regionPackManager.homePackId)
        io.failWrites = false
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0)
        XCTAssertEqual(starts, 0)
        XCTAssertEqual(store.regionPackManager.homePackCooldownDaysRemaining, 29)
        XCTAssertTrue(defaults.values.isEmpty)
        var migrated = saved
        migrated.homeRegionPackId = area
        migrated.lastHomePackSwitchEpochMs = t0
        migrated.maxSeenWallClockMs = t0 + day
        XCTAssertEqual(try io.snapshot(), migrated)
        // Simulate interruption after the atomic quota write and before legacy cleanup.
        defaults.values = [home: moscow, date: NSNumber(value: t0 - day)]
        io.failWrites = true
        let recovered = makeFreeStore(io, defaults: defaults)
        XCTAssertEqual(recovered.regionPackManager.homePackId, area)
        XCTAssertTrue(defaults.values.isEmpty)
        XCTAssertEqual(io.writeAttempts, 3)
        XCTAssertEqual(try io.snapshot(), migrated)
    }

    @MainActor
    func testDateWithoutHomeIsPreservedByFirstAssignmentThenLimitsSwitches() async throws {
        let partial = KeychainQuotaState(lastHomePackSwitchEpochMs: t0, maxSeenWallClockMs: t0 + day)
        let defaults = try XCTUnwrap(LegacyMemoryDefaults(suiteName: UUID().uuidString))
        defaults.values = [TraVerseUiStore.homePackSwitchEpochDefaultsKey: NSNumber(value: t0)]
        let io = try RetryBacking(KeychainQuotaState(maxSeenWallClockMs: t0 + day))
        let store = makeFreeStore(io, defaults: defaults)
        XCTAssertEqual(try io.snapshot(), partial)
        XCTAssertTrue(defaults.values.isEmpty)
        var starts: [String] = []
        store.onDownloadManagedRegionPack = { id, _ in starts.append(id); return true }
        await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0)
        XCTAssertEqual(starts, [moscow])
        var expected = partial
        expected.homeRegionPackId = moscow
        XCTAssertEqual(try io.snapshot(), expected)
        let quota = IosKeychainQuotaStore(backing: io, clock: { t0 })
        guard case .cooldownActive(let state, let remaining) = try quota.switchHomeRegionPack(
            accessState: .free, newPackId: area
        ) else { return XCTFail("The original switch date must still constrain Free") }
        XCTAssertEqual(state, expected)
        XCTAssertEqual(remaining, 29 * day)
        let before = IosKeychainQuotaStore(backing: io, clock: { t0 + 30 * day - 1 })
        XCTAssertEqual(try before.switchHomeRegionPack(accessState: .free, newPackId: area),
                       .cooldownActive(state: expected, remainingMs: 1))
        XCTAssertEqual(try io.snapshot(), expected)
        let exact = IosKeychainQuotaStore(backing: io, clock: { t0 + 30 * day })
        expected.homeRegionPackId = area
        expected.lastHomePackSwitchEpochMs = t0 + 30 * day
        expected.maxSeenWallClockMs = t0 + 30 * day
        XCTAssertEqual(try exact.switchHomeRegionPack(accessState: .free, newPackId: area), .switched(expected))
        XCTAssertEqual(try io.snapshot(), expected)
    }

    @MainActor
    func testInstalledMapSurvivesFinalHomeWriteFailureAndOrdinarySelectionDoesNotRetryIt() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let entries = try installedEntries(root)
        let previousHomes: [String?] = [area, nil]
        for previous in previousHomes {
            let saved = KeychainQuotaState(smartQuestUsageEpochMs: [t0], homeRegionPackId: previous,
                                           maxSeenWallClockMs: t0)
            let io = try RetryBacking(saved)
            let store = makeFreeStore(io, root: root)
            store.configureRegionPackCatalog(entries: entries, installedPackIds: [], activePackId: nil)
            var manual: String?
            store.onDownloadManagedRegionPack = { [weak store] id, _ in
                manual = id
                store?.configureRegionPackCatalog(entries: entries, installedPackIds: [id], activePackId: id)
                io.failWrites = true
                return true
            }
            await store.downloadManagedRegionPack(packId: moscow, nowEpochMs: t0 + day)
            XCTAssertEqual(manual, moscow)
            XCTAssertEqual(store.regionPackManager.activePackId, moscow)
            XCTAssertEqual(store.regionPackManager.downloadedPackCount, 1)
            XCTAssertEqual(store.regionPackManager.homePackId, previous)
            XCTAssertNotNil(store.regionPackManager.errorMessage)
            XCTAssertEqual(io.writeAttempts, 2)
            var expected = saved
            expected.maxSeenWallClockMs = t0 + day
            XCTAssertEqual(try io.snapshot(), expected)
            io.failWrites = false
            store.onActivateManagedRegionPack = { [weak store] id in
                store?.configureRegionPackCatalog(entries: entries, installedPackIds: [id], activePackId: id)
                return true
            }
            await store.activateManagedRegionPack(packId: moscow)
            XCTAssertEqual(try io.snapshot(), expected)
            let fresh = makeFreeStore(io, root: root)
            XCTAssertEqual(fresh.regionPackManager.homePackId, previous)
            fresh.configureRegionPackCatalog(entries: entries, installedPackIds: [moscow], activePackId: moscow)
            expected.homeRegionPackId = previous ?? moscow
            XCTAssertEqual(try io.snapshot(), expected)
        }
    }

    @MainActor
    private func makeFreeStore(_ io: RetryBacking, root: URL? = nil, defaults: UserDefaults? = nil) -> TraVerseUiStore {
        TraVerseUiStore(initialRoute: .mapHomeOffline, isDevProUnlockActive: false, userDefaults: defaults,
                        quotaStore: IosKeychainQuotaStore(backing: io, clock: { t0 }),
                        mapViewportProvider: root.map { LiveMapLibreViewportProvider(regionPacksRoot: $0) },
                        paywall: PaywallUiSnapshot(accessTier: .free))
    }

    private func installedEntries(_ root: URL) throws -> [RegionPackCatalogEntry] {
        let box = RegionPackCatalogBBox(minLon: 37, minLat: 55, maxLon: 39, maxLat: 57)
        return try [moscow, area].map { id in
            let dir = root.appendingPathComponent(id)
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try JSONEncoder().encode(["bbox": box]).write(to: dir.appendingPathComponent("manifest.json"))
            try Data([1]).write(to: dir.appendingPathComponent("basemap.pmtiles"))
            return RegionPackCatalogEntry(packId: id, displayName: id, bbox: box, totalBytes: 1, hexCount: 1,
                                          manifestPath: "packs/\(id)/v1/manifest.json",
                                          manifestSha256: String(repeating: "a", count: 64), epoch: "synthetic")
        }
    }
}

private final class LegacyMemoryDefaults: UserDefaults, @unchecked Sendable {
    var values: [String: Any] = [:]
    override func string(forKey key: String) -> String? { values[key] as? String }
    override func object(forKey key: String) -> Any? { values[key] }
    override func data(forKey key: String) -> Data? { values[key] as? Data }
    override func bool(forKey key: String) -> Bool { values[key] as? Bool ?? false }
    override func set(_ value: Any?, forKey key: String) { values[key] = value }
    override func removeObject(forKey key: String) { values.removeValue(forKey: key) }
}

private final class RetryBacking: KeychainBackingStore, @unchecked Sendable {
    private let memory = InMemoryKeychainBackingStore()
    private let lock = NSLock()
    private var reads = 0
    private var writes = 0
    private var unreadable = false
    private var unwritable = false
    var readAttempts: Int { lock.withLock { reads } }
    var writeAttempts: Int { lock.withLock { writes } }
    var failReads: Bool {
        get { lock.withLock { unreadable } }
        set { lock.withLock { unreadable = newValue } }
    }
    var failWrites: Bool {
        get { lock.withLock { unwritable } }
        set { lock.withLock { unwritable = newValue } }
    }

    init(_ state: KeychainQuotaState) throws {
        try memory.write(JSONEncoder().encode(state), service: IosKeychainQuotaStore.defaultService,
                         account: IosKeychainQuotaStore.quotaAccount)
    }

    func snapshot() throws -> KeychainQuotaState? {
        try IosKeychainQuotaStore(backing: memory).readQuotaState()
    }

    func read(service: String, account: String) -> Data? {
        try? readChecked(service: service, account: account)
    }

    func readChecked(service: String, account: String) throws -> Data? {
        try lock.withLock {
            reads += 1
            if unreadable { throw CocoaError(.fileReadNoPermission) }
            return memory.read(service: service, account: account)
        }
    }

    func write(_ data: Data, service: String, account: String) throws {
        try lock.withLock {
            writes += 1
            if unwritable { throw CocoaError(.fileWriteNoPermission) }
            try memory.write(data, service: service, account: account)
        }
    }

    func delete(service: String, account: String) throws {
        XCTFail("Quota must not be deleted")
    }
}
