import Foundation
import MapFogEngine
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class Cartography20IosTests: XCTestCase {
    private let sampleBasemap = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow/basemap.pmtiles")
    private let sampleOverview = URL(fileURLWithPath: "/tmp/world-overview-z0-z6.pmtiles")
    private let moscowBBox = RegionPackCatalogBBox(minLon: 37.32, minLat: 55.57, maxLon: 37.88, maxLat: 55.92)

    private func parseStyle(_ json: String) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
    }

    private func layersById(_ style: [String: Any]) throws -> (orderedIds: [String], map: [String: [String: Any]]) {
        let layers = try XCTUnwrap(style["layers"] as? [[String: Any]])
        var ordered: [String] = []
        var map: [String: [String: Any]] = [:]
        for layer in layers {
            if let id = layer["id"] as? String {
                ordered.append(id)
                map[id] = layer
            }
        }
        return (ordered, map)
    }

    func testOfflineGlyphsTemplateResolvesLocalFolderAndFallbackCleanly() throws {
        let fallback = OfflineAtlasStyle.bundledGlyphsURLTemplate(bundle: Bundle(for: Self.self))
        XCTAssertTrue(fallback.hasSuffix("/glyphs/{fontstack}/{range}.pbf") || fallback == "asset://glyphs/{fontstack}/{range}.pbf")
        XCTAssertFalse(fallback.hasPrefix("http"))

        let tmpBundleRoot = FileManager.default.temporaryDirectory.appendingPathComponent("glyphs-bundle-\(UUID().uuidString).bundle")
        let glyphsDir = tmpBundleRoot.appendingPathComponent("glyphs/Noto Sans Regular", isDirectory: true)
        try FileManager.default.createDirectory(at: glyphsDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpBundleRoot) }

        let tempBundle = try XCTUnwrap(Bundle(url: tmpBundleRoot))
        let resolved = OfflineAtlasStyle.bundledGlyphsURLTemplate(bundle: tempBundle)
        XCTAssertTrue(resolved.hasPrefix("file://"))
        XCTAssertTrue(resolved.hasSuffix("/glyphs/{fontstack}/{range}.pbf"))
    }

    func testAllSymbolLayersDeclareBundledNotoSansFontsAndRussianFirstCoalesce() throws {
        let allowedFonts: Set<String> = [
            OfflineAtlasStyle.fontRegular,
            OfflineAtlasStyle.fontMedium,
            OfflineAtlasStyle.fontItalic,
        ]
        let expectedTextField = ["coalesce", ["get", "name:ru"], ["get", "name"], ["get", "name:en"]] as NSArray

        let json = try OfflineAtlasStyle.json(
            basemap: sampleBasemap,
            packBBox: moscowBBox,
            overviewBasemap: sampleOverview,
            theme: .alabaster,
            relief: false
        )
        let style = try parseStyle(json)
        let glyphs = try XCTUnwrap(style["glyphs"] as? String)
        XCTAssertTrue(glyphs.contains("{fontstack}/{range}.pbf"))
        XCTAssertFalse(glyphs.hasPrefix("http"))

        let layers = try XCTUnwrap(style["layers"] as? [[String: Any]])
        let symbolLayers = layers.filter { ($0["type"] as? String) == "symbol" }
        XCTAssertGreaterThanOrEqual(symbolLayers.count, 10)

        let symbolIds = Set(symbolLayers.compactMap { $0["id"] as? String })
        XCTAssertTrue(symbolIds.contains("overview-places"))
        XCTAssertTrue(symbolIds.contains("water-name-line"))
        XCTAssertTrue(symbolIds.contains("water-name-point"))
        XCTAssertTrue(symbolIds.contains("park-label"))
        XCTAssertTrue(symbolIds.contains("poi-transit"))
        XCTAssertTrue(symbolIds.contains("road-label-minor"))
        XCTAssertTrue(symbolIds.contains("road-label-secondary"))
        XCTAssertTrue(symbolIds.contains("road-label-primary"))
        XCTAssertTrue(symbolIds.contains("place-neighbourhood"))
        XCTAssertTrue(symbolIds.contains("place-suburb"))
        XCTAssertTrue(symbolIds.contains("place-city"))

        for layer in symbolLayers {
            let id = layer["id"] as? String ?? "<unknown>"
            let layout = try XCTUnwrap(layer["layout"] as? [String: Any], "Missing layout on \(id)")
            let fonts = try XCTUnwrap(layout["text-font"] as? [String], "Missing text-font on \(id)")
            XCTAssertEqual(fonts.count, 1, "Layer \(id) must specify a bundled Noto Sans stack")
            XCTAssertTrue(allowedFonts.contains(fonts[0]), "Unexpected font \(fonts[0]) on \(id)")

            let textField = try XCTUnwrap(layout["text-field"] as? [Any], "Missing text-field on \(id)")
            XCTAssertEqual(textField as NSArray, expectedTextField, "Layer \(id) must use Russian-first coalesce expression")
        }
    }

    func testCartography20LayerCountZOrderAndDeadContourRemoval() throws {
        let json = try OfflineAtlasStyle.json(
            basemap: sampleBasemap,
            packBBox: moscowBBox,
            overviewBasemap: sampleOverview,
            theme: .horizon,
            relief: true
        )
        let style = try parseStyle(json)
        let (orderedIds, map) = try layersById(style)

        let regionalLayers = orderedIds.filter { (map[$0]?["source"] as? String) == "basemap" }
        XCTAssertGreaterThanOrEqual(regionalLayers.count, 32)

        // Dead source-layer "contour" is removed.
        XCTAssertFalse(orderedIds.contains("contours"))
        for (_, layer) in map {
            XCTAssertNotEqual(layer["source-layer"] as? String, "contour")
        }

        // Verify strict Cartography 2.0 Z-order sequence.
        let expectedOrder = [
            "background",
            "overview-water",
            "overview-places",
            "regional-ground",
            "landuse-residential",
            "landuse-industrial",
            "landuse-park",
            "landcover-grass",
            "landcover-sand",
            "parks",
            "landcover-wood",
            "waterways",
            "waterways-tunnel",
            "water",
            "water-stroke",
            "buildings-2d",
            "buildings-3d",
            "tunnel-casing",
            "tunnel-fill",
            "rail-base",
            "rail-dashes",
            "path-line",
            "road-service",
            "roads-casing",
            "roads",
            "road-secondary-casing",
            "road-secondary",
            "road-primary-casing",
            "road-primary",
            "road-motorway-casing",
            "road-motorway",
            "cycleways-casing",
            "cycleways",
            "bridge-casing",
            "bridge-fill",
            "water-name-line",
            "water-name-point",
            "park-label",
            "poi-transit",
            "road-label-minor",
            "road-label-secondary",
            "road-label-primary",
            "place-neighbourhood",
            "place-suburb",
            "place-city",
        ]
        var prevIndex = -1
        for id in expectedOrder {
            let idx = try XCTUnwrap(orderedIds.firstIndex(of: id), "Missing layer \(id)")
            XCTAssertGreaterThan(idx, prevIndex, "Layer \(id) out of Z-order")
            prevIndex = idx
        }

        // Fog Z-order inserts Union Fog strictly ABOVE road-label-primary and BELOW place-neighbourhood & place-city.
        XCTAssertEqual(FogLayerZOrderPolicy.lowestAnchorLayerId(in: orderedIds), "place-neighbourhood")
    }

    func testCyclewayFilterFixedSubwaysExcludedAnd3DBuildingsPreventZFighting() throws {
        let allFourModes: [TvTheme] = [.alabaster, .alpine, .obsidian, .sunlightHud]
        for theme in allFourModes {
            let json = try OfflineAtlasStyle.json(
                basemap: sampleBasemap,
                theme: theme,
                relief: false,
                cyclewaysVisible: true,
                buildingsVisible: true
            )
            let style = try parseStyle(json)
            let (_, map) = try layersById(style)

            // Cycleways must use OpenMapTiles subclass == "cycleway" / bicycle == "designated" (NOT broken class == "cycleway").
            let cyclewayLayer = try XCTUnwrap(map["cycleways"])
            let cyclewayFilterJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(cyclewayLayer["filter"])),
                as: UTF8.self
            )
            XCTAssertTrue(cyclewayFilterJson.contains("\"subclass\""))
            XCTAssertTrue(cyclewayFilterJson.contains("\"cycleway\""))
            XCTAssertTrue(cyclewayFilterJson.contains("\"bicycle\""))
            XCTAssertTrue(cyclewayFilterJson.contains("\"designated\""))
            XCTAssertTrue(cyclewayFilterJson.contains("\"tunnel\""))
            XCTAssertFalse(cyclewayFilterJson.contains("[\"==\",\"class\",\"cycleway\"]"))

            let cyclewayPaint = try XCTUnwrap(cyclewayLayer["paint"] as? [String: Any])
            XCTAssertNil(cyclewayPaint["line-dasharray"], "Cartography 3.0 hero cycleways use solid high-legibility emerald/teal strokes")
            let cyclewayWidthJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(cyclewayPaint["line-width"])),
                as: UTF8.self
            )
            XCTAssertTrue(cyclewayWidthJson.contains("exponential"))

            // Curved river labels use water-matched halo with 1.8pt width + 0.4pt blur
            let waterLinePaint = try XCTUnwrap(map["water-name-line"]?["paint"] as? [String: Any])
            XCTAssertEqual(waterLinePaint["text-halo-width"] as? Double, 1.8)
            XCTAssertEqual(waterLinePaint["text-halo-blur"] as? Double, 0.4)
            XCTAssertEqual(waterLinePaint["text-halo-color"] as? String, theme.mapFog.water.hex)

            // Subways and indoor corridors must be excluded from all surface road, tunnel, and bridge layers.
            for roadLayerId in [
                "tunnel-fill", "road-service", "roads", "road-secondary",
                "road-primary", "road-motorway", "bridge-fill",
            ] {
                let layer = try XCTUnwrap(map[roadLayerId])
                let filterJson = String(
                    decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(layer["filter"])),
                    as: UTF8.self
                )
                XCTAssertTrue(filterJson.contains("\"subway\""), "\(roadLayerId) must exclude subway")
                XCTAssertTrue(filterJson.contains("\"indoor\""), "\(roadLayerId) must exclude indoor")
            }

            // Urban heritage buffer zones (protected_area) must not turn historic city centers solid green
            // nor label UNESCO heritage sites in park-green ink.
            let parksLayer = try XCTUnwrap(map["parks"])
            let parksFilterJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(parksLayer["filter"])),
                as: UTF8.self
            )
            XCTAssertTrue(parksFilterJson.contains("\"Polygon\""))
            XCTAssertTrue(parksFilterJson.contains("\"protected_area\""))

            let parkLabelLayer = try XCTUnwrap(map["park-label"])
            let parkLabelFilterJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(parkLabelLayer["filter"])),
                as: UTF8.self
            )
            XCTAssertTrue(parkLabelFilterJson.contains("\"Point\""))
            XCTAssertTrue(parkLabelFilterJson.contains("\"protected_area\""))
            XCTAssertTrue(parkLabelFilterJson.contains("\"historic\""))

            // 3D buildings filter out hide_3d == true, clamp height <= 180m, use render_min_height & vertical gradient, plus style light.
            let b3d = try XCTUnwrap(map["buildings-3d"])
            let b3dFilterJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(b3d["filter"])),
                as: UTF8.self
            )
            XCTAssertTrue(b3dFilterJson.contains("\"hide_3d\""))
            let b3dPaint = try XCTUnwrap(b3d["paint"] as? [String: Any])
            XCTAssertEqual(b3dPaint["fill-extrusion-vertical-gradient"] as? Bool, true)
            let b3dBaseJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(b3dPaint["fill-extrusion-base"])),
                as: UTF8.self
            )
            XCTAssertTrue(b3dBaseJson.contains("render_min_height"))
            let b3dHeightJson = String(
                decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(b3dPaint["fill-extrusion-height"])),
                as: UTF8.self
            )
            XCTAssertTrue(b3dHeightJson.contains("180"))

            let light = try XCTUnwrap(style["light"] as? [String: Any])
            XCTAssertEqual(light["anchor"] as? String, "viewport")
            XCTAssertEqual(light["intensity"] as? Double, 0.34)

            // Disabling 3D buildings (buildingsVisible=false, relief=false) keeps 2D footprints visible while hiding buildings-3d.
            let flatJson = try OfflineAtlasStyle.json(
                basemap: sampleBasemap,
                theme: theme,
                relief: false,
                cyclewaysVisible: true,
                buildingsVisible: false
            )
            let flatStyle = try parseStyle(flatJson)
            let (_, flatMap) = try layersById(flatStyle)
            let b2dLayout = flatMap["buildings-2d"]?["layout"] as? [String: Any]
            XCTAssertNotEqual(b2dLayout?["visibility"] as? String, "none", "buildings-2d must remain visible when 3D buildings are toggled off")
            let b3dLayout = try XCTUnwrap(flatMap["buildings-3d"]?["layout"] as? [String: Any])
            XCTAssertEqual(b3dLayout["visibility"] as? String, "none", "buildings-3d must hide when buildingsVisible=false && relief=false")
        }
    }

    func testZeroHardcodedHexAcrossAllFourTraVerse30ModesAndZeroLegacyLeaks() throws {
        let hexRegex = try NSRegularExpression(pattern: "#[0-9A-Fa-f]{6,8}")
        let legacyForbiddenHexes: Set<String> = ["#D92D20", "#F5F4EF", "#F7F5EE", "#F3EFE6", "#D91B68", "#FF3B8B", "#D61F69"]
        let modeThemes: [(String, TvTheme)] = [
            ("Alabaster", .alabaster),
            ("Alpine", .alpine),
            ("Obsidian", .obsidian),
            ("SunlightHUD", .sunlightHud),
        ]
        var stylesByName: [String: String] = [:]

        for (name, theme) in modeThemes {
            let json = try OfflineAtlasStyle.json(
                basemap: sampleBasemap,
                packBBox: moscowBBox,
                overviewBasemap: sampleOverview,
                theme: theme,
                relief: false
            )
            stylesByName[name] = json

            let m = theme.mapFog
            let allowedHexes: Set<String> = Set([
                m.ground, m.landuseResidential, m.landuseIndustrial, m.forest, m.park,
                m.grass, m.sand, m.water, m.waterStroke, m.building, m.buildingOutline,
                m.roadMotorway, m.roadMotorwayCasing, m.roadPrimary, m.roadPrimaryCasing,
                m.roadFill, m.roadCasing, m.roadMinor, m.roadMinorCasing, m.roadService,
                m.path, m.cycleway, m.rail, m.bridgeCasing, m.contour,
                m.labelPrimary, m.labelSecondary, m.labelHalo, m.labelWater, m.labelPark, m.labelTransit,
            ].flatMap { color -> [String] in
                let full = color.hex.uppercased()
                let rgb = full.count == 9 ? String(full.prefix(7)) : full
                return [full, rgb]
            })

            let matches = hexRegex.matches(in: json, range: NSRange(json.startIndex..., in: json))
            XCTAssertGreaterThan(matches.count, 20)
            for match in matches {
                let found = String(json[Range(match.range, in: json)!]).uppercased()
                XCTAssertTrue(allowedHexes.contains(found), "Unexpected hardcoded hex \(found) in \(name) style")
                XCTAssertFalse(legacyForbiddenHexes.contains(found), "Forbidden legacy v2 hex \(found) leaked into \(name) style")
            }
        }

        // All 4 TraVerse 3.0 modes must produce distinctly different styles.
        XCTAssertEqual(Set(stylesByName.values).count, 4)
    }

    func testHarmonizedVectorFogFrontierMetricsAndThemeOpacities() {
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeWidthMinPt, 1.4)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeWidthMaxPt, 2.2)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloWidthMinPt, 4.0)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloWidthMaxPt, 7.0)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloBlurPt, 4.0)
        XCTAssertEqual(RouteLineLayerPolicy.routeWidthMinPt, 5.0)
        XCTAssertEqual(RouteLineLayerPolicy.routeWidthMaxPt, 6.5)
        XCTAssertEqual(RouteLineLayerPolicy.routeCasingWidthMinPt, 9.0)
        XCTAssertEqual(RouteLineLayerPolicy.routeCasingWidthMaxPt, 12.0)

        let alabaster = TvTheme.alabaster
        let alpine = TvTheme.alpine
        let obsidian = TvTheme.obsidian
        let sunlight = TvTheme.sunlightHud

        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: alabaster), 0.64, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: alpine), 0.66, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: obsidian), 0.76, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: sunlight), 0.58, accuracy: 0.01)

        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: alabaster), 0.92, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: alpine), 0.92, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: obsidian), 0.90, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: sunlight), 1.00, accuracy: 0.01)

        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: alabaster), 0.20, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: alpine), 0.22, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: obsidian), 0.24, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: sunlight), 0.18, accuracy: 0.01)
    }

    func testFogUnionContourProducesRazorSharpGeometricHexagonsWithZeroChaikinRounding() throws {
        XCTAssertEqual(VectorFogLayerPolicy.chaikinIterations, 0)
        XCTAssertEqual(VectorFogLayerPolicy.frontierLineJoin, "miter")

        // Single revealed cell must produce an exact 6-sided regular hexagon with 120° interior corners (60° turns).
        let singleCell = [FogCellInput(cellId: 42, parentBucketId: 1, centerLat: 55.7520, centerLon: 37.6180)]
        let singleGeo = FogUnionContourBuilder.build(cells: singleCell)
        XCTAssertEqual(singleGeo.revealedHoles.count, 1)
        let singleRing = try XCTUnwrap(singleGeo.revealedHoles.first)
        XCTAssertEqual(singleRing.count - 1, 6, "Single explored cell must be an exact 6-sided hexagon, never a circle")

        // L-shaped cluster of revealed cells must merge into a sharp hexagonal union with exact 60° exterior turns.
        let cells: [FogCellInput] = [
            FogCellInput(cellId: 1, parentBucketId: 1, centerLat: 55.7520, centerLon: 37.6180),
            FogCellInput(cellId: 2, parentBucketId: 1, centerLat: 55.7520, centerLon: 37.6194),
            FogCellInput(cellId: 3, parentBucketId: 1, centerLat: 55.7520, centerLon: 37.6208),
            FogCellInput(cellId: 4, parentBucketId: 1, centerLat: 55.7532, centerLon: 37.6208),
            FogCellInput(cellId: 5, parentBucketId: 1, centerLat: 55.7544, centerLon: 37.6208),
        ]
        let geo = FogUnionContourBuilder.build(cells: cells)
        XCTAssertEqual(geo.revealedHoles.count, 1)
        XCTAssertFalse(geo.internalFacetSegments.isEmpty, "Connected hex union must emit delicate internal facet hairlines")
        let ring = try XCTUnwrap(geo.revealedHoles.first)
        let openCount = ring.count - 1
        XCTAssertGreaterThanOrEqual(openCount, 12)

        // Every vertex in a sharp hexagonal union has an exact 60° exterior turn (120° or 240° geometric corner).
        let anchorLat = 56.0
        let metersPerDegLat = 111_320.0
        let metersPerDegLon = metersPerDegLat * cos(anchorLat * .pi / 180.0)
        for i in 0..<openCount {
            let prev = ring[(i + openCount - 1) % openCount]
            let curr = ring[i]
            let next = ring[(i + 1) % openCount]
            let v1x = (curr.lonDeg - prev.lonDeg) * metersPerDegLon
            let v1y = (curr.latDeg - prev.latDeg) * metersPerDegLat
            let v2x = (next.lonDeg - curr.lonDeg) * metersPerDegLon
            let v2y = (next.latDeg - curr.latDeg) * metersPerDegLat
            let n1 = hypot(v1x, v1y)
            let n2 = hypot(v2x, v2y)
            guard n1 > 1e-6, n2 > 1e-6 else { continue }
            let cosAngle = min(1.0, max(-1.0, (v1x * v2x + v1y * v2y) / (n1 * n2)))
            let turnDeg = acos(cosAngle) * 180.0 / .pi
            XCTAssertEqual(turnDeg, 60.0, accuracy: 0.5, "Every hex union corner must be an exact 120°/240° vertex (60° turn), got \(turnDeg)°")
        }

        // Every input cell center must remain strictly inside the revealed hexagonal union.
        for c in cells {
            XCTAssertTrue(
                FogUnionContourBuilder.contains(RedactedGeoPoint(latDeg: c.centerLat, lonDeg: c.centerLon), in: geo)
            )
        }
    }

    func testRussianHexPluralizationFollowsSlavicRulesIncludingTeens() {
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 0), "гексов")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 1), "гекс")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 2), "гекса")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 4), "гекса")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 5), "гексов")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 11), "гексов")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 12), "гексов")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 14), "гексов")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 21), "гекс")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 52), "гекса")
        XCTAssertEqual(TraVerseUiStore.russianHexWord(for: 112), "гексов")

        XCTAssertEqual(TraVerseUiStore.russianNewHexPhrase(for: 1), "новый гекс")
        XCTAssertEqual(TraVerseUiStore.russianNewHexPhrase(for: 3), "новых гекса")
        XCTAssertEqual(TraVerseUiStore.russianNewHexPhrase(for: 12), "новых гексов")
        XCTAssertEqual(TraVerseUiStore.russianNewHexPhrase(for: 52), "новых гекса")
    }
}
