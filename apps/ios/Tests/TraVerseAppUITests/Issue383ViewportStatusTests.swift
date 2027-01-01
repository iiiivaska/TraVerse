import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class Issue383ViewportStatusTests: XCTestCase {
    func testViewedRegionRoundTripAndUnavailableProgress() {
        let city = AtlasViewportStatus(title: "Москва", fraction: 120.0 / 80_547)
        let area = AtlasViewportStatus(title: "Москва и Подмосковье", fraction: 123.0 / 80_550)
        let readings = [city, area, city]
        XCTAssertEqual(readings.map(\.title), ["Москва", "Москва и Подмосковье", "Москва"])
        XCTAssertEqual(readings.map(\.progress), ["0,1%", "0,2%", "0,1%"])
        XCTAssertEqual(readings.map(\.accessibilityValue), ["Открыто 0,1%", "Открыто 0,2%", "Открыто 0,1%"])
        XCTAssertEqual(area.label(hint: "Доступ к GPS отключён"), "Москва и Подмосковье. Доступ к GPS отключён. Офлайн-поиск")
        XCTAssertEqual(city.label(hint: "Вне загруженной карты города"), "Москва. Вне загруженной карты города. Офлайн-поиск")
        let empty = AtlasViewportStatus(title: "Москва", fraction: 0)
        XCTAssertEqual(empty.progress, "0,0%")
        XCTAssertEqual(empty.accessibilityValue, "Открыто 0,0%")
        for value in [nil, Double.nan, -0.1, 1.1] {
            let unknown = AtlasViewportStatus(title: area.title, fraction: value)
            XCTAssertEqual(unknown.progress, "—")
            XCTAssertEqual(unknown.accessibilityValue, "Прогресс недоступен")
            XCTAssertEqual(unknown.label(hint: nil), "Москва и Подмосковье. Офлайн-поиск")
        }
    }

    @MainActor
    func testViewportWaitsForMountedSourceThenFollowsPan() async throws {
        final class Frame: AtlasTitleRenderSource {
            let isAtlasMapVisible = true
            var atlasBasemapURL: URL?
        }
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: nil)
        let frame = Frame()
        _ = provider.beginAtlasPitch(on: frame, settings: store.makeMapViewportContext(for: .atlasCorridor))
        func mount(_ name: String) throws -> URL {
            let dir = root.appendingPathComponent(name)
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try Data([1]).write(to: dir.appendingPathComponent("basemap.pmtiles"))
            try provider.mountInstalledPack(dir)
            let file = try XCTUnwrap(provider.basemap)
            return try XCTUnwrap(URL(string: "pmtiles://" + file.absoluteString))
        }
        func sample(_ longitude: Double) -> LiveMapLibreViewportProvider.AtlasViewport {
            let revision = provider.revision
            return .init(center: .init(latDeg: 55, lonDeg: longitude), zoom: 12) { provider.revision == revision }
        }
        var centers: [Double] = []
        provider.onAtlasViewport = { if let value = $0 { centers.append(value.center.lonDeg) } }
        frame.atlasBasemapURL = try mount("qa-a")
        _ = provider.confirmAtlasSource(on: frame)
        provider.submitAtlasViewport(sample(38), on: frame)
        let b = try mount("qa-b")
        var titles: [String] = []
        provider.presentAtlasTitle("B") { titles.append($0) }
        provider.resetAtlasViewport()
        let early = sample(37)
        provider.submitAtlasViewport(early, on: frame)
        XCTAssertNil(provider.confirmAtlasSource(on: frame))
        provider.submitAtlasViewport(early, on: frame)
        XCTAssertEqual(centers, [38])
        XCTAssertEqual(titles, ["Офлайн-карта"])
        provider.updateRoute([])
        provider.resetAtlasViewport()
        frame.atlasBasemapURL = b
        let confirmed = try XCTUnwrap(provider.confirmAtlasSource(on: frame))
        provider.submitAtlasViewport(early, on: frame)
        XCTAssertTrue(provider.needsAtlasViewportFrame)
        XCTAssertEqual(centers, [38])
        provider.submitAtlasViewport(sample(37), on: frame)
        await confirmed.value
        XCTAssertEqual(titles, ["Офлайн-карта", "B"])
        XCTAssertFalse(provider.needsAtlasViewportFrame)
        provider.submitAtlasViewport(sample(38), on: frame)
        XCTAssertEqual(centers, [38, 37, 38])
        XCTAssertEqual(provider.basemap?.deletingLastPathComponent().lastPathComponent, "qa-b")
    }
}
