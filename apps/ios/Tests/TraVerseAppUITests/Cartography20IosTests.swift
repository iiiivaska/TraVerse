import CFogPrep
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

        // Verify strict Cartography 3.5++ canonical 3D Z-order sequence (all ground roads/bridges/shadows strictly below buildings-3d).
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
            "bridge-drop-shadow",
            "bridge-casing",
            "bridge-fill",
            "building-shadow",
            "buildings-3d",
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
            XCTAssertEqual(light["anchor"] as? String, "map")
            XCTAssertEqual(light["intensity"] as? Double, theme.mode == .sunlightHud ? 0.0 : 0.54)
            XCTAssertEqual(light["color"] as? String, theme.mapFog.lightSun.hex)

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
                m.ground, m.landuseResidential, m.landuseIndustrial, m.forest, m.forestOutline, m.park,
                m.grass, m.sand, m.water, m.waterShallowRim, m.waterDepthShadow, m.waterStroke,
                m.building, m.buildingLow, m.buildingMid, m.buildingHigh, m.buildingShadow, m.buildingOutline,
                m.roadMotorway, m.roadMotorwayCasing, m.roadPrimary, m.roadPrimaryCasing,
                m.roadFill, m.roadCasing, m.roadMinor, m.roadMinorCasing, m.roadService,
                m.path, m.cycleway, m.rail, m.bridgeCasing, m.bridgeShadow, m.lightSun, m.reliefTerrace, m.contour,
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
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeWidthMinPt, 0.70)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeWidthMaxPt, 1.40)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloWidthMinPt, 2.0)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloWidthMaxPt, 5.2)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloBlurPt, 3.0)
        XCTAssertEqual(VectorFogLayerPolicy.frontierMiterLimit, 2.05)
        XCTAssertEqual(RouteLineLayerPolicy.routeWidthMinPt, 5.0)
        XCTAssertEqual(RouteLineLayerPolicy.routeWidthMaxPt, 6.5)
        XCTAssertEqual(RouteLineLayerPolicy.routeCasingWidthMinPt, 9.0)
        XCTAssertEqual(RouteLineLayerPolicy.routeCasingWidthMaxPt, 12.0)

        let alabaster = TvTheme.alabaster
        let alpine = TvTheme.alpine
        let obsidian = TvTheme.obsidian
        let sunlight = TvTheme.sunlightHud

        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: alabaster), alabaster.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: alpine), alpine.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: obsidian), obsidian.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: sunlight), sunlight.mapFog.fog.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: alabaster), 0.220, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: alpine), 0.212, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: obsidian), 0.361, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.fogFillOpacity(for: sunlight), 0.58, accuracy: 0.01)

        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: alabaster), alabaster.mapFog.frontierStroke.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: alpine), alpine.mapFog.frontierStroke.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: obsidian), obsidian.mapFog.frontierStroke.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: sunlight), sunlight.mapFog.frontierStroke.alpha, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: alabaster), 0.86, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: alpine), 0.88, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: obsidian), 0.88, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierStrokeOpacity(for: sunlight), 1.00, accuracy: 0.01)

        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: alabaster), 0.14, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: alpine), 0.16, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: obsidian), 0.20, accuracy: 0.01)
        XCTAssertEqual(VectorFogLayerPolicy.frontierHaloOpacity(for: sunlight), 0.0, accuracy: 0.001)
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

        // Every vertex in a sharp real H3 v4 hexagonal union has a sharp ~60° exterior turn (~120°/240° geometric corner on gnomonic projection, never Chaikin-rounded ~10°).
        let metersPerDegLat = 111_320.0
        for i in 0..<openCount {
            let prev = ring[(i + openCount - 1) % openCount]
            let curr = ring[i]
            let next = ring[(i + 1) % openCount]
            let metersPerDegLon = metersPerDegLat * cos(curr.latDeg * .pi / 180.0)
            let v1x = (curr.lonDeg - prev.lonDeg) * metersPerDegLon
            let v1y = (curr.latDeg - prev.latDeg) * metersPerDegLat
            let v2x = (next.lonDeg - curr.lonDeg) * metersPerDegLon
            let v2y = (next.latDeg - curr.latDeg) * metersPerDegLat
            let n1 = hypot(v1x, v1y)
            let n2 = hypot(v2x, v2y)
            guard n1 > 1e-6, n2 > 1e-6 else { continue }
            let cosAngle = min(1.0, max(-1.0, (v1x * v2x + v1y * v2y) / (n1 * n2)))
            let turnDeg = acos(cosAngle) * 180.0 / .pi
            XCTAssertEqual(turnDeg, 60.0, accuracy: 5.0, "Every H3 hex union corner must be a sharp ~120°/240° vertex (~60° turn), got \(turnDeg)°")
        }

        // Every input cell center must remain strictly inside the revealed hexagonal union.
        for c in cells {
            XCTAssertTrue(
                FogUnionContourBuilder.contains(RedactedGeoPoint(latDeg: c.centerLat, lonDeg: c.centerLon), in: geo)
            )
        }
    }

    func testRealAdjacentMoscowH3Res10CellsRemainDistinctWithSharedInternalFacet() throws {
        let cellA: UInt64 = 0x8a11aa7abc37fff
        let cellB: UInt64 = 0x8a11aa7abc07fff
        XCTAssertTrue(H3CellGeometry.isValidCell(cellA))
        XCTAssertTrue(H3CellGeometry.isValidCell(cellB))
        let centerA = try XCTUnwrap(H3CellGeometry.cellToLatLng(cellA))
        let centerB = try XCTUnwrap(H3CellGeometry.cellToLatLng(cellB))

        let inputA = FogCellInput(cellId: cellA, parentBucketId: 1, centerLat: centerA.latDeg, centerLon: centerA.lonDeg)
        let inputB = FogCellInput(cellId: cellB, parentBucketId: 1, centerLat: centerB.latDeg, centerLon: centerB.lonDeg)

        let singleGeo = FogUnionContourBuilder.build(cells: [inputA])
        let mergedGeo = FogUnionContourBuilder.build(cells: [inputA, inputB])

        // 1 cell -> 6 outer edges, 0 internal facets.
        XCTAssertEqual(singleGeo.revealedHoles.count, 1)
        XCTAssertEqual(try XCTUnwrap(singleGeo.revealedHoles.first).count - 1, 6)
        XCTAssertEqual(singleGeo.internalFacetSegments.count, 0)

        // 2 distinct adjacent H3 Res 10 cells MUST NOT collapse into 1 hex: 6 + 6 - 2 = 10 outer edges + 1 shared internal facet.
        XCTAssertNotEqual(singleGeo, mergedGeo)
        XCTAssertEqual(mergedGeo.revealedHoles.count, 1)
        XCTAssertTrue(mergedGeo.enclosedFogIslands.isEmpty)
        XCTAssertEqual(try XCTUnwrap(mergedGeo.revealedHoles.first).count - 1, 10)
        XCTAssertEqual(mergedGeo.internalFacetSegments.count, 1)
        XCTAssertTrue(FogUnionContourBuilder.contains(centerA, in: mergedGeo))
        XCTAssertTrue(FogUnionContourBuilder.contains(centerB, in: mergedGeo))
        XCTAssertFalse(FogUnionContourBuilder.contains(centerB, in: singleGeo))
    }

    func testRealH3UnionMonotonicityAcross55Point5LatitudeWithZeroShift() throws {
        let southCell = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.4995, lon: 37.618, resolution: 10))
        let northCell = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.5007, lon: 37.618, resolution: 10))
        let southCenter = try XCTUnwrap(H3CellGeometry.cellToLatLng(southCell))
        let northCenter = try XCTUnwrap(H3CellGeometry.cellToLatLng(northCell))

        let southInput = FogCellInput(cellId: southCell, parentBucketId: 1, centerLat: southCenter.latDeg, centerLon: southCenter.lonDeg)
        let northInput = FogCellInput(cellId: northCell, parentBucketId: 1, centerLat: northCenter.latDeg, centerLon: northCenter.lonDeg)

        let beforeGeo = FogUnionContourBuilder.build(cells: [southInput])
        let afterGeo = FogUnionContourBuilder.build(cells: [southInput, northInput])
        let liveOnlyGeo = FogUnionContourBuilder.build(cells: [northInput])

        // Previously revealed interior point near southern boundary MUST remain strictly revealed after adding cell across 55.5°N.
        let southProbe = RedactedGeoPoint(latDeg: 55.4993, lonDeg: 37.6179)
        XCTAssertTrue(FogUnionContourBuilder.contains(southProbe, in: beforeGeo))
        XCTAssertTrue(FogUnionContourBuilder.contains(southProbe, in: afterGeo))
        XCTAssertTrue(FogUnionContourBuilder.contains(southCenter, in: afterGeo))
        XCTAssertTrue(FogUnionContourBuilder.contains(northCenter, in: afterGeo))

        // Exact boundary coordinates of the south hex MUST NOT shift by even 0.001 mm when north hex is added.
        let beforeBoundary = try XCTUnwrap(H3CellGeometry.cellToBoundary(southCell))
        let afterAllVertices = afterGeo.revealedHoles.flatMap { $0 }
        for vertex in beforeBoundary {
            let minDistDeg = afterAllVertices
                .map { max(abs($0.latDeg - vertex.latDeg), abs($0.lonDeg - vertex.lonDeg)) }
                .min() ?? .infinity
            XCTAssertLessThan(minDistDeg, 1e-10, "Previously unlocked H3 vertex shifted across 55.5°N boundary")
        }

        // Separate liveUnionGeo and unionGeo share exact H3 coordinates (zero anchor mismatch).
        let liveBoundary = try XCTUnwrap(H3CellGeometry.cellToBoundary(northCell))
        let liveRing = try XCTUnwrap(liveOnlyGeo.revealedHoles.first)
        for vertex in liveBoundary {
            let minDistDeg = liveRing
                .map { max(abs($0.latDeg - vertex.latDeg), abs($0.lonDeg - vertex.lonDeg)) }
                .min() ?? .infinity
            XCTAssertLessThan(minDistDeg, 1e-10, "liveUnionGeo must align identically with unionGeo H3 vertices")
        }
    }

    func testRealH3SixCellRingCreatesEnclosedFogIslandAndAntimeridianIsContinuous() throws {
        // 1. Enclosed courtyard: 6 k=1 neighbors around a missing Moscow H3 Res 10 center cell.
        let centerCell: UInt64 = 0x8a11aa7abc37fff
        let centerCoord = try XCTUnwrap(H3CellGeometry.cellToLatLng(centerCell))
        let ringCellIds = H3CellGeometry.gridDiskK1(centerCell).filter { $0 != centerCell }
        XCTAssertEqual(ringCellIds.count, 6)

        let ringInputs: [FogCellInput] = try ringCellIds.map { id in
            let pt = try XCTUnwrap(H3CellGeometry.cellToLatLng(id))
            return FogCellInput(cellId: id, parentBucketId: 1, centerLat: pt.latDeg, centerLon: pt.lonDeg)
        }
        let courtyardGeo = FogUnionContourBuilder.build(cells: ringInputs)
        XCTAssertEqual(courtyardGeo.revealedHoles.count, 1)
        XCTAssertEqual(courtyardGeo.enclosedFogIslands.count, 1, "6 surrounding H3 neighbors must enclose 1 inner fog courtyard")
        XCTAssertEqual(try XCTUnwrap(courtyardGeo.enclosedFogIslands.first).count - 1, 6)
        XCTAssertFalse(FogUnionContourBuilder.contains(centerCoord, in: courtyardGeo))
        for input in ringInputs {
            XCTAssertTrue(FogUnionContourBuilder.contains(RedactedGeoPoint(latDeg: input.centerLat, lonDeg: input.centerLon), in: courtyardGeo))
        }

        // 2. Antimeridian ±180° continuity: two adjacent H3 Res 10 cells straddling 180° longitude.
        let westSide = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 16.8, lon: 179.9999, resolution: 10))
        let neighbors = H3CellGeometry.gridDiskK1(westSide)
        let antiInputs: [FogCellInput] = try neighbors.map { id in
            let pt = try XCTUnwrap(H3CellGeometry.cellToLatLng(id))
            return FogCellInput(cellId: id, parentBucketId: 1, centerLat: pt.latDeg, centerLon: pt.lonDeg)
        }
        let antiGeo = FogUnionContourBuilder.build(cells: antiInputs)
        XCTAssertEqual(antiGeo.revealedHoles.count, 1)
        let antiRing = try XCTUnwrap(antiGeo.revealedHoles.first)
        for i in 0..<(antiRing.count - 1) {
            XCTAssertLessThan(
                abs(antiRing[i + 1].lonDeg - antiRing[i].lonDeg),
                1.0,
                "Antimeridian H3 ring must unwrap smoothly without a 360° tear"
            )
        }
        for input in antiInputs {
            XCTAssertTrue(FogUnionContourBuilder.contains(RedactedGeoPoint(latDeg: input.centerLat, lonDeg: input.centerLon), in: antiGeo))
        }
    }

    @MainActor
    func testActiveRideHudRainLockAndFreeRideControlsAvailableWithoutManeuver() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        store.startQuestRide(questTitle: "Свободный заезд")
        store.activeRide.hasActivePlannedRoute = false
        store.activeRide.maneuverDistanceText = nil

        let freeRideControls = ActiveRideHudControlPolicy.quickControls(
            hasManeuver: store.activeRide.hasActivePlannedRoute,
            isScreenLocked: store.activeRide.isScreenLocked
        )
        XCTAssertTrue(freeRideControls.showsRainLockButton)
        XCTAssertTrue(freeRideControls.showsSunlightToggle)
        XCTAssertTrue(freeRideControls.showsVoiceToggle)
        XCTAssertTrue(freeRideControls.controlsEnabled)

        store.setRideScreenLocked(true)
        XCTAssertTrue(store.activeRide.isScreenLocked)
        let lockedControls = ActiveRideHudControlPolicy.quickControls(
            hasManeuver: false,
            isScreenLocked: store.activeRide.isScreenLocked
        )
        XCTAssertFalse(lockedControls.controlsEnabled)

        store.setRideScreenLocked(false)
        XCTAssertFalse(store.activeRide.isScreenLocked)
    }

    @MainActor
    func testPostRideCelebrationHeroMapMasksPrivacyZoneAndHidesUserLocation() {
        let home = NativeCircle(lat: 55.7520, lon: 37.6180, radiusMeters: 1_200.0)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        store.atlasMap.locationAuthorization = .authorizedWhenInUse
        store.atlasMap.privacyZoneMasked = true
        store.postRide.activePrivacyZoneCount = 1
        store.postRide.privacyZoneName = "Дом"
        store.postRide.privacyZoneRadiusMeters = 1_200

        let ctx = store.makeMapViewportContext(for: .postRideCelebration, bottomInsetOverride: 0)
        XCTAssertTrue(ctx.privacyZoneMasked)
        XCTAssertTrue(LiveMapLibreViewportProvider.shouldMaskPrivacyZones(style: ctx.style, privacyZoneMasked: ctx.privacyZoneMasked))
        XCTAssertFalse(
            LiveMapLibreViewportProvider.shouldShowUserLocation(
                style: ctx.style,
                isLocationAuthorized: ctx.isLocationAuthorized,
                privacyZoneMasked: ctx.privacyZoneMasked
            )
        )

        let badge = PostRidePrivacyBadgePolicy.resolve(
            atlasPrivacyZoneMasked: store.atlasMap.privacyZoneMasked,
            activePrivacyZoneCount: store.postRide.activePrivacyZoneCount,
            postRideZoneName: store.postRide.privacyZoneName,
            postRideRadiusMeters: store.postRide.privacyZoneRadiusMeters,
            providerFirstZoneRadiusMeters: 1_200,
            fallbackEditorRadiusMeters: 500
        )
        XCTAssertTrue(badge.isMaskedOnHeroMap)
        XCTAssertEqual(badge.effectiveRadiusMeters, 1_200)
        XCTAssertEqual(badge.shieldLabel, "Дом скрыт · 1,2 км")

        // When no Privacy Zones are active, shield MUST NOT claim masking and map is unmasked.
        let unmaskedBadge = PostRidePrivacyBadgePolicy.resolve(
            atlasPrivacyZoneMasked: false,
            activePrivacyZoneCount: 0,
            postRideZoneName: "Дом",
            postRideRadiusMeters: nil,
            providerFirstZoneRadiusMeters: nil,
            fallbackEditorRadiusMeters: 500
        )
        XCTAssertFalse(unmaskedBadge.isMaskedOnHeroMap)
        XCTAssertNil(unmaskedBadge.shieldLabel)

        // Verify home hexes and home track segments are genuinely filtered out by Privacy Zone radius.
        let homeCell = FogCellInput(cellId: 0x8a11aa7abc37fff, parentBucketId: 1, centerLat: home.lat, centerLon: home.lon)
        let farCell = FogCellInput(cellId: 0x8a11aa7abc07fff, parentBucketId: 1, centerLat: 55.7800, centerLon: 37.6500)
        let filteredCells = LiveMapLibreViewportProvider.filterCells([homeCell, farCell], excluding: [home], extraTrimMeters: 100.0)
        XCTAssertEqual(filteredCells.count, 1)
        XCTAssertEqual(filteredCells.first?.cellId, farCell.cellId)

        let track = [
            RedactedGeoPoint(latDeg: home.lat, lonDeg: home.lon),
            RedactedGeoPoint(latDeg: 55.7800, lonDeg: 37.6500),
        ]
        let clipped = LiveMapLibreViewportProvider.filterRouteSegments(track, excluding: [home], extraTrimMeters: 100.0)
        XCTAssertEqual(clipped.count, 1)
        for pt in clipped.flatMap({ $0 }) {
            XCTAssertFalse(LiveMapLibreViewportProvider.isCoordinate(pt, insideAny: [home], extraRadiusMeters: 90.0))
        }
    }

    @MainActor
    func testFreePanReentryRestoresSelected3DOnlyOnTheNewMap() throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, mapViewportProvider: provider, atlasMap: .liveEmpty)
        store.handleUserMapCameraGesture(bearingDeg: 45)
        let flat = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(flat.cameraTrackingMode, .freePan)
        XCTAssertEqual(flat.cameraPitchDeg, 0)
        let original = NSObject()
        XCTAssertNil(provider.beginAtlasPitch(on: original, settings: flat))

        store.toggleMap3DPitch()
        let revision = provider.cameraTrackingRevision
        store.selectTab(.data)
        store.selectTab(.atlas)
        store.updateReduceMotion(false)
        let selected = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(selected.cameraTrackingMode, .freePan)
        XCTAssertEqual(selected.cameraPitchDeg, 50)
        XCTAssertEqual(provider.cameraTrackingRevision, revision)
        XCTAssertNil(provider.beginAtlasPitch(on: original, settings: selected))

        let map = NSObject()
        let id = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: selected))
        let size = CGSize(width: 402, height: 874)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: id, settings: selected, size: .zero, actual: 0))
        XCTAssertNil(provider.takeAtlasPitch(on: original, generation: id, settings: selected, size: size, actual: 0))
        XCTAssertEqual(provider.takeAtlasPitch(on: map, generation: id, settings: selected, size: size, actual: 0), 50)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: id, settings: selected, size: size, actual: 0))
        XCTAssertNil(provider.beginAtlasPitch(on: map, settings: selected))
    }

    @MainActor
    func testFreePanReentryRejectsStaleAndInterruptedRestores() throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, mapViewportProvider: provider, atlasMap: .liveEmpty)
        store.handleUserMapCameraGesture(bearingDeg: 45)
        store.toggleMap3DPitch()
        let selected = store.makeMapViewportContext(for: .atlasCorridor)
        let old = NSObject(), map = NSObject()
        let size = CGSize(width: 402, height: 874)
        let stale = try XCTUnwrap(provider.beginAtlasPitch(on: old, settings: selected))
        let current = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: selected))
        provider.cancelAtlasPitch(stale)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: stale, settings: selected, size: size, actual: 0))
        XCTAssertEqual(provider.takeAtlasPitch(on: map, generation: current, settings: selected, size: size, actual: 0), 50)

        let tilted = NSObject()
        let tiltedID = try XCTUnwrap(provider.beginAtlasPitch(on: tilted, settings: selected))
        XCTAssertNil(provider.takeAtlasPitch(on: tilted, generation: tiltedID, settings: selected, size: size, actual: 18))
        XCTAssertNil(provider.takeAtlasPitch(on: tilted, generation: tiltedID, settings: selected, size: size, actual: 0))

        let next = NSObject()
        let pending = try XCTUnwrap(provider.beginAtlasPitch(on: next, settings: selected))
        provider.cancelAtlasPitch(pending)
        provider.onUserCameraGesture?(90)
        let manual = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(manual.cameraBearingDeg, 90)
        XCTAssertEqual(manual.cameraPitchDeg, 50)
        XCTAssertNil(provider.takeAtlasPitch(on: next, generation: pending, settings: manual, size: size, actual: 0))
        XCTAssertNil(provider.beginAtlasPitch(on: next, settings: manual))
        store.toggleMap3DPitch()
        let flat = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(flat.cameraPitchDeg, 0)
        XCTAssertNil(provider.beginAtlasPitch(on: NSObject(), settings: flat))
    }

    @MainActor
    func testHeadingUpReentryRestoresPitchOnceAfterLayout() throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, mapViewportProvider: provider, atlasMap: .liveEmpty)
        let first = NSObject()
        XCTAssertNil(provider.beginAtlasPitch(on: first, settings: store.makeMapViewportContext(for: .atlasCorridor)))

        store.cycleMapCameraTrackingMode()
        store.selectTab(.data)
        store.selectTab(.atlas)
        let settings = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(settings.cameraTrackingMode, .followHeadingUp)
        XCTAssertEqual(settings.cameraPitchDeg, 50)
        let map = NSObject()
        let id = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
        let size = CGSize(width: 402, height: 874)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: id, settings: settings, size: .zero, actual: 0))
        provider.setDynamicBottomInset(242)
        XCTAssertEqual(provider.takeAtlasPitch(on: map, generation: id, settings: settings, size: size, actual: 0), 50)
        XCTAssertEqual(provider.dynamicBottomInset, 242)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: id, settings: settings, size: size, actual: 0))
    }

    @MainActor
    func testHeadingUpReentryRejectsStaleMapAndSupersedingCameraCommands() throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, mapViewportProvider: provider, atlasMap: .liveEmpty)
        store.cycleMapCameraTrackingMode()
        let settings = store.makeMapViewportContext(for: .atlasCorridor)
        let old = NSObject(), map = NSObject()
        let size = CGSize(width: 402, height: 874)
        let stale = try XCTUnwrap(provider.beginAtlasPitch(on: old, settings: settings))
        let current = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
        provider.cancelAtlasPitch(stale)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: stale, settings: settings, size: size, actual: 0))
        XCTAssertNil(provider.takeAtlasPitch(on: old, generation: current, settings: settings, size: size, actual: 0))
        XCTAssertEqual(provider.takeAtlasPitch(on: map, generation: current, settings: settings, size: size, actual: 0), 50)

        let superseded = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
        provider.requestFlyTo(coordinate: .init(latDeg: 55.71, lonDeg: 37.54), zoom: 13)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: superseded, settings: settings, size: size, actual: 0))
        XCTAssertEqual(provider.flyToTarget?.zoom, 13)
    }

    @MainActor
    func testHeadingUpReentryRespectsManualCameraAndChangedIntent() throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, mapViewportProvider: provider, atlasMap: .liveEmpty)
        store.cycleMapCameraTrackingMode()
        let settings = store.makeMapViewportContext(for: .atlasCorridor)
        let map = NSObject()
        let size = CGSize(width: 402, height: 874)
        XCTAssertNil(provider.beginAtlasPitch(on: map, settings: store.makeMapViewportContext(for: .sharePostcard)))
        XCTAssertNil(provider.beginAtlasPitch(on: map, settings: store.makeMapViewportContext(for: .privacyZoneEditor)))
        let interrupted = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
        provider.cancelAtlasPitch(interrupted)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: interrupted, settings: settings, size: size, actual: 0))

        for pitch in [18.0, 50.0] {
            let id = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
            XCTAssertNil(provider.takeAtlasPitch(on: map, generation: id, settings: settings, size: size, actual: pitch))
            XCTAssertNil(provider.takeAtlasPitch(on: map, generation: id, settings: settings, size: size, actual: 0))
        }
        let pending = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
        store.toggleMap3DPitch()
        let flat = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(flat.cameraTrackingMode, .followHeadingUp)
        XCTAssertEqual(flat.cameraPitchDeg, 0)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: pending, settings: settings, size: size, actual: 0))
        XCTAssertNil(provider.beginAtlasPitch(on: map, settings: flat))
        store.toggleMap3DPitch()
        let manualID = try XCTUnwrap(provider.beginAtlasPitch(on: map, settings: settings))
        store.handleUserMapCameraGesture(bearingDeg: 45)
        let manual = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(manual.cameraTrackingMode, .freePan)
        XCTAssertNil(provider.takeAtlasPitch(on: map, generation: manualID, settings: manual, size: size, actual: 0))
        XCTAssertNil(provider.beginAtlasPitch(on: map, settings: manual))
    }

    @MainActor
    func testToggleMap3DPitchPersistsAcrossSubsequentCameraTrackingUpdates() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 0.0, accuracy: 0.1)

        // Toggle 2D -> 3D (50°)
        store.toggleMap3DPitch()
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 50.0, accuracy: 0.1)

        // Subsequent 1Hz GPS and compass updates MUST NOT reset user-chosen 3D pitch.
        store.handleLiveLocationTelemetryUpdate(
            LiveLocationTelemetry(
                point: RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6180),
                horizontalAccuracyMeters: 5.0,
                speedMps: 4.5,
                courseDeg: 45.0,
                altitudeMeters: 150.0,
                timestampMs: 1_000
            )
        )
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 50.0, accuracy: 0.1)

        store.handleLiveHeadingUpdate(LiveHeadingSample(headingDeg: 60.0, accuracyDeg: 10.0, timestampMs: 2_000))
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 50.0, accuracy: 0.1)

        // Toggle 3D -> 2D (0°) and verify it also sticks even in heading-up mode.
        store.cycleMapCameraTrackingMode() // enters followHeadingUp (50°)
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 50.0, accuracy: 0.1)
        store.toggleMap3DPitch()
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 0.0, accuracy: 0.1)
        store.handleLiveLocationTelemetryUpdate(
            LiveLocationTelemetry(
                point: RedactedGeoPoint(latDeg: 55.7525, lonDeg: 37.6185),
                horizontalAccuracyMeters: 5.0,
                speedMps: 5.0,
                courseDeg: 75.0,
                altitudeMeters: 152.0,
                timestampMs: 3_000
            )
        )
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 0.0, accuracy: 0.1)
    }

    func testDirectionalBearingGuardAndElevationPeakBadgeFallback() {
        XCTAssertEqual(
            LiveMapLibreViewportProvider.resolvedActiveRideBearingDegrees(
                liveTrack: [],
                plannedRoute: [],
                fallbackHeading: .nan
            ),
            0.0
        )
        XCTAssertEqual(
            LiveMapLibreViewportProvider.resolvedActiveRideBearingDegrees(
                liveTrack: [],
                plannedRoute: [],
                fallbackHeading: .infinity
            ),
            0.0
        )
        XCTAssertEqual(
            LiveMapLibreViewportProvider.resolvedActiveRideBearingDegrees(
                liveTrack: [],
                plannedRoute: [],
                fallbackHeading: -90.0
            ),
            270.0,
            accuracy: 0.01
        )

        XCTAssertEqual(TraVerseElevationProfileChart.resolvePeakBadgeLabel(peakLabel: "—", elevationSamples: [110.0, 184.6]), "185 м")
        XCTAssertEqual(TraVerseElevationProfileChart.resolvePeakBadgeLabel(peakLabel: "—", elevationSamples: [-42.0, -18.2]), "-18 м")
        XCTAssertEqual(TraVerseElevationProfileChart.resolvePeakBadgeLabel(peakLabel: "-30 м", elevationSamples: [-42.0, -12.4]), "-12 м")
        XCTAssertEqual(TraVerseElevationProfileChart.resolvePeakBadgeLabel(peakLabel: "-10 м", elevationSamples: [-42.0, -12.4]), "-10 м")
        XCTAssertEqual(TraVerseElevationProfileChart.resolvePeakBadgeLabel(peakLabel: "—", elevationSamples: []), "—")
    }

    func testCombinedHistoricalAndLiveFogUnionNeverReFogsCenterInEitherDirection() throws {
        let centerCell: UInt64 = 0x8a11aa7abc37fff
        let centerCoord = try XCTUnwrap(H3CellGeometry.cellToLatLng(centerCell))
        let centerInput = FogCellInput(
            cellId: centerCell,
            parentBucketId: 1,
            centerLat: centerCoord.latDeg,
            centerLon: centerCoord.lonDeg
        )
        let ringIds = H3CellGeometry.gridDiskK1(centerCell).filter { $0 != centerCell }
        XCTAssertEqual(ringIds.count, 6)
        let ringInputs: [FogCellInput] = try ringIds.map { id in
            let pt = try XCTUnwrap(H3CellGeometry.cellToLatLng(id))
            return FogCellInput(cellId: id, parentBucketId: 1, centerLat: pt.latDeg, centerLon: pt.lonDeg)
        }

        // Direction 1: 6 new live neighbors surround 1 historical center cell C -> 0 enclosed fog islands, C stays revealed!
        let liveRingAroundHistoricalCenter = LiveMapLibreViewportProvider.buildCombinedFogUnionGeometry(
            historicalCells: [centerInput],
            liveSessionCells: ringInputs
        )
        XCTAssertEqual(liveRingAroundHistoricalCenter.revealedHoles.count, 1)
        XCTAssertTrue(
            liveRingAroundHistoricalCenter.enclosedFogIslands.isEmpty,
            "6 live cells around historical center C must NOT produce an enclosed fog island covering C"
        )
        XCTAssertTrue(FogUnionContourBuilder.contains(centerCoord, in: liveRingAroundHistoricalCenter))
        for cell in ringInputs {
            XCTAssertTrue(
                FogUnionContourBuilder.contains(
                    RedactedGeoPoint(latDeg: cell.centerLat, lonDeg: cell.centerLon),
                    in: liveRingAroundHistoricalCenter
                )
            )
        }

        // Direction 2: 1 new live center cell C fills the courtyard of 6 historical neighbors -> 0 enclosed fog islands, C is revealed!
        let liveCenterInsideHistoricalRing = LiveMapLibreViewportProvider.buildCombinedFogUnionGeometry(
            historicalCells: ringInputs,
            liveSessionCells: [centerInput]
        )
        XCTAssertEqual(liveCenterInsideHistoricalRing.revealedHoles.count, 1)
        XCTAssertTrue(
            liveCenterInsideHistoricalRing.enclosedFogIslands.isEmpty,
            "1 live center cell C inside 6 historical neighbors must clear the enclosed fog island"
        )
        XCTAssertTrue(FogUnionContourBuilder.contains(centerCoord, in: liveCenterInsideHistoricalRing))
        for cell in ringInputs {
            XCTAssertTrue(
                FogUnionContourBuilder.contains(
                    RedactedGeoPoint(latDeg: cell.centerLat, lonDeg: cell.centerLon),
                    in: liveCenterInsideHistoricalRing
                )
            )
        }
    }

    func testActiveRideHudUserLocationPuckPrioritizesLiveGpsOverPausedTrackTail() {
        let staleTrackTail = RedactedGeoPoint(latDeg: 55.7510, lonDeg: 37.6170)
        let livePausedGps = RedactedGeoPoint(latDeg: 55.7545, lonDeg: 37.6215)
        let liveMapGps = RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6220)

        // When live GPS is available during pause/auto-pause, it MUST win over stale liveSessionTrack.last.
        let withLatestUserLocation = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
            isActiveRideHud: true,
            mapUserLocation: nil,
            latestUserLocation: livePausedGps,
            liveSessionTrackLast: staleTrackTail
        )
        XCTAssertEqual(withLatestUserLocation, livePausedGps)

        // Live mapUserLocation has highest priority over both latestUserLocation and liveSessionTrack.last.
        let withMapLocation = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
            isActiveRideHud: true,
            mapUserLocation: liveMapGps,
            latestUserLocation: livePausedGps,
            liveSessionTrackLast: staleTrackTail
        )
        XCTAssertEqual(withMapLocation, liveMapGps)

        // Invalid mapUserLocation (NaN or null-island (0, 0)) MUST fall back to valid latestUserLocation.
        let withNanMapLocation = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
            isActiveRideHud: true,
            mapUserLocation: RedactedGeoPoint(latDeg: .nan, lonDeg: 37.62),
            latestUserLocation: livePausedGps,
            liveSessionTrackLast: staleTrackTail
        )
        XCTAssertEqual(withNanMapLocation, livePausedGps)

        let withZeroMapLocation = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
            isActiveRideHud: true,
            mapUserLocation: RedactedGeoPoint(latDeg: 0.0, lonDeg: 0.0),
            latestUserLocation: livePausedGps,
            liveSessionTrackLast: staleTrackTail
        )
        XCTAssertEqual(withZeroMapLocation, livePausedGps)

        // Without live GPS (e.g. deterministic simulator snapshot / tests), Active Ride HUD falls back to liveSessionTrack.last.
        let fallbackToTrack = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
            isActiveRideHud: true,
            mapUserLocation: nil,
            latestUserLocation: nil,
            liveSessionTrackLast: staleTrackTail
        )
        XCTAssertEqual(fallbackToTrack, staleTrackTail)

        // Outside Active Ride HUD, liveSessionTrack.last is never used as a fallback when live GPS is absent.
        let nonHudWithoutGps = LiveMapLibreViewportProvider.resolveUserLocationPuckCoordinate(
            isActiveRideHud: false,
            mapUserLocation: nil,
            latestUserLocation: nil,
            liveSessionTrackLast: staleTrackTail
        )
        XCTAssertNil(nonHudWithoutGps)
    }

    @MainActor
    func testCombinedLiveFogPrecomputesOffMainActorPreservesPreviousCacheAndCancelsStaleTask() async throws {
        let centerCell: UInt64 = 0x8a11aa7abc37fff
        let centerCoord = try XCTUnwrap(H3CellGeometry.cellToLatLng(centerCell))
        let centerInput = FogCellInput(
            cellId: centerCell,
            parentBucketId: 1,
            centerLat: centerCoord.latDeg,
            centerLon: centerCoord.lonDeg
        )
        let ringIds = H3CellGeometry.gridDiskK1(centerCell).filter { $0 != centerCell }
        let ringInputs: [FogCellInput] = try ringIds.map { id in
            let pt = try XCTUnwrap(H3CellGeometry.cellToLatLng(id))
            return FogCellInput(cellId: id, parentBucketId: 1, centerLat: pt.latDeg, centerLon: pt.lonDeg)
        }
        let firstLive = try XCTUnwrap(ringInputs.first)
        let firstLiveCoord = RedactedGeoPoint(latDeg: firstLive.centerLat, lonDeg: firstLive.centerLon)
        let lastLive = try XCTUnwrap(ringInputs.last)
        let lastLiveCoord = RedactedGeoPoint(latDeg: lastLive.centerLat, lonDeg: lastLive.centerLon)

        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("combined-live-fog-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempRoot, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempRoot) }

        let provider = LiveMapLibreViewportProvider(
            regionPacksRoot: tempRoot,
            route: [],
            cells: [centerInput],
            center: centerCoord
        )
        // Warm historical unmasked cache once before live ride updates.
        let historicalOnly = provider.cachedOrBuildFogUnionGeometry(maskPrivacyZones: false, includeLiveSessionCells: false)
        XCTAssertEqual(historicalOnly.revealedHoles.count, 1)
        XCTAssertTrue(FogUnionContourBuilder.contains(centerCoord, in: historicalOnly))

        // First live cell update schedules async precompute and returns historical cache without synchronous MainActor rebuild.
        provider.updateLiveRideOverlay(sessionCells: [firstLive], liveTrack: [centerCoord, firstLiveCoord])
        let revBeforeFirstReady = provider.liveOverlayRevision
        let immediateWhilePrecomputing = provider.cachedOrBuildFogUnionGeometry(
            maskPrivacyZones: false,
            includeLiveSessionCells: true
        )
        XCTAssertEqual(immediateWhilePrecomputing, historicalOnly)

        await provider.waitForCombinedLiveFogPrecompute()
        XCTAssertGreaterThan(provider.liveOverlayRevision, revBeforeFirstReady)
        let firstCombined = provider.cachedOrBuildFogUnionGeometry(maskPrivacyZones: false, includeLiveSessionCells: true)
        XCTAssertTrue(FogUnionContourBuilder.contains(centerCoord, in: firstCombined))
        XCTAssertTrue(FogUnionContourBuilder.contains(firstLiveCoord, in: firstCombined))
        let firstSnapshot = try XCTUnwrap(provider.cachedCombinedLiveFogUnionSnapshot)

        // Rapid back-to-back updates cancel the stale task while keeping the previous ready cache intact (never nil/flicker).
        provider.updateLiveRideOverlay(sessionCells: Array(ringInputs.prefix(3)), liveTrack: [centerCoord, firstLiveCoord])
        provider.updateLiveRideOverlay(sessionCells: ringInputs, liveTrack: [centerCoord, lastLiveCoord])
        let preservedWhileRecomputing = provider.cachedOrBuildFogUnionGeometry(
            maskPrivacyZones: false,
            includeLiveSessionCells: true
        )
        XCTAssertEqual(preservedWhileRecomputing, firstCombined, "Previous ready combined cache must remain intact while new live batch computes off-main-thread")

        await provider.waitForCombinedLiveFogPrecompute()
        let finalSnapshot = try XCTUnwrap(provider.cachedCombinedLiveFogUnionSnapshot)
        XCTAssertGreaterThan(finalSnapshot.liveCellsRevision, firstSnapshot.liveCellsRevision)
        let finalCombined = provider.cachedOrBuildFogUnionGeometry(maskPrivacyZones: false, includeLiveSessionCells: true)
        XCTAssertTrue(finalCombined.enclosedFogIslands.isEmpty)
        XCTAssertTrue(FogUnionContourBuilder.contains(centerCoord, in: finalCombined))
        XCTAssertTrue(FogUnionContourBuilder.contains(lastLiveCoord, in: finalCombined))

        // Clearing live ride overlay cancels any in-flight task and resets the combined cache cleanly.
        provider.clearLiveRideOverlay()
        XCTAssertNil(provider.cachedCombinedLiveFogUnionSnapshot)
    }

    func testHudDangerHoldFinishCancelsOnDragOutsideBoundsAndSystemCancellation() {
        let buttonSize = CGSize(width: 180.0, height: 48.0)

        // Finger inside bounds while enabled -> starts hold.
        let insidePhase = TvHoldActionMath.resolveGesturePhase(
            isGestureActive: true,
            location: CGPoint(x: 90.0, y: 24.0),
            boundsSize: buttonSize
        )
        XCTAssertEqual(insidePhase, .insideBounds)
        XCTAssertEqual(
            HudDangerHoldFinishPolicy.resolveTransition(
                phase: insidePhase,
                enabled: true,
                hasConfirmedCurrentGesture: false
            ),
            .startHold
        )

        // Finger dragged outside button bounds without lifting -> cancels hold immediately.
        let outsidePhase = TvHoldActionMath.resolveGesturePhase(
            isGestureActive: true,
            location: CGPoint(x: 220.0, y: -12.0),
            boundsSize: buttonSize
        )
        XCTAssertEqual(outsidePhase, .outsideBounds)
        XCTAssertEqual(
            HudDangerHoldFinishPolicy.resolveTransition(
                phase: outsidePhase,
                enabled: true,
                hasConfirmedCurrentGesture: false
            ),
            .cancelHold
        )

        // System gesture cancellation resets @GestureState to .idle -> resets confirmation flag and cancels hold.
        let systemCancelledPhase = TvHoldActionMath.resolveGesturePhase(
            isGestureActive: false,
            location: CGPoint(x: 90.0, y: 24.0),
            boundsSize: buttonSize
        )
        XCTAssertEqual(systemCancelledPhase, .idle)
        XCTAssertEqual(
            HudDangerHoldFinishPolicy.resolveTransition(
                phase: systemCancelledPhase,
                enabled: true,
                hasConfirmedCurrentGesture: true
            ),
            .resetAndCancel
        )

        // Disabled button or already-confirmed gesture inside bounds -> never re-triggers hold.
        XCTAssertEqual(
            HudDangerHoldFinishPolicy.resolveTransition(
                phase: .insideBounds,
                enabled: false,
                hasConfirmedCurrentGesture: false
            ),
            .cancelHold
        )
        XCTAssertEqual(
            HudDangerHoldFinishPolicy.resolveTransition(
                phase: .insideBounds,
                enabled: true,
                hasConfirmedCurrentGesture: true
            ),
            .cancelHold
        )
    }

    @MainActor
    func testMapLayersReliefAndContoursTogglesTriggerStyleReload() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        let baseline = store.makeMapViewportContext(for: .atlasCorridor)

        // v2.2: Toggling relief mode MUST update DEM layers dynamically (syncDemRelief == true) WITHOUT reloading styleJSON.
        store.setReliefModeEnabled(!baseline.isReliefMode)
        let afterRelief = store.makeMapViewportContext(for: .atlasCorridor)
        let reliefPlan = MapOverlaySyncPlan.compute(
            themeModeChanged: false,
            reliefModeChanged: baseline.isReliefMode != afterRelief.isReliefMode,
            providerChanged: false,
            basemapChanged: false,
            fogVisibilityChanged: baseline.isFogOverlayVisible != afterRelief.isFogOverlayVisible,
            revisionChanged: false,
            styleChanged: false,
            privacyZoneMaskedChanged: false,
            privacyPreviewChanged: false,
            privacyRadiusChanged: false,
            userLocationChanged: false,
            locationAuthorizedChanged: false,
            layersVisibilityChanged: MapOverlaySyncPlan.layersVisibilityChanged(previous: baseline, current: afterRelief),
            contoursVisibilityChanged: MapOverlaySyncPlan.contoursVisibilityChanged(previous: baseline, current: afterRelief)
        )
        XCTAssertFalse(reliefPlan.reloadStyle)
        XCTAssertTrue(reliefPlan.syncDemRelief)

        // v2.2: Toggling contours alone also updates DEM contour layers dynamically WITHOUT forcing full style reload.
        let beforeContours = store.makeMapViewportContext(for: .atlasCorridor)
        store.setContoursLayerVisible(!beforeContours.isContoursVisible)
        let afterContours = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertTrue(MapOverlaySyncPlan.contoursVisibilityChanged(previous: beforeContours, current: afterContours))
        let contoursPlan = MapOverlaySyncPlan.compute(
            themeModeChanged: false,
            reliefModeChanged: beforeContours.isReliefMode != afterContours.isReliefMode,
            providerChanged: false,
            basemapChanged: false,
            fogVisibilityChanged: false,
            revisionChanged: false,
            styleChanged: false,
            privacyZoneMaskedChanged: false,
            privacyPreviewChanged: false,
            privacyRadiusChanged: false,
            userLocationChanged: false,
            locationAuthorizedChanged: false,
            layersVisibilityChanged: MapOverlaySyncPlan.layersVisibilityChanged(previous: beforeContours, current: afterContours),
            contoursVisibilityChanged: MapOverlaySyncPlan.contoursVisibilityChanged(previous: beforeContours, current: afterContours)
        )
        XCTAssertFalse(contoursPlan.reloadStyle)
        XCTAssertTrue(contoursPlan.syncDemRelief)

        // Toggling Fog of War updates fog overlay without forcing full style reload.
        let beforeFog = store.makeMapViewportContext(for: .atlasCorridor)
        store.setFogOverlayVisible(!beforeFog.isFogOverlayVisible)
        let afterFog = store.makeMapViewportContext(for: .atlasCorridor)
        let fogPlan = MapOverlaySyncPlan.compute(
            themeModeChanged: false,
            reliefModeChanged: beforeFog.isReliefMode != afterFog.isReliefMode,
            providerChanged: false,
            basemapChanged: false,
            fogVisibilityChanged: beforeFog.isFogOverlayVisible != afterFog.isFogOverlayVisible,
            revisionChanged: false,
            styleChanged: false,
            privacyZoneMaskedChanged: false,
            privacyPreviewChanged: false,
            privacyRadiusChanged: false,
            userLocationChanged: false,
            locationAuthorizedChanged: false,
            layersVisibilityChanged: MapOverlaySyncPlan.layersVisibilityChanged(previous: beforeFog, current: afterFog)
        )
        XCTAssertFalse(fogPlan.reloadStyle)
        XCTAssertTrue(fogPlan.syncFog)
    }

    func testPostRideAvgSpeedFallbackParsesTwoPartMinutesSecondsAndThreePartHoursMinutesSeconds() {
        // Sub-1h ride formatted by TraVerseUiFormatters.formatElapsed as MM:SS ("30:00" -> 0.5 h -> 20,0 км/ч).
        XCTAssertEqual(
            PostRideSpeedFormatter.resolvedAvgSpeedLabel(
                activeAvgSpeedRaw: "0.0",
                acceptedDistanceKmRaw: "10.0",
                durationFormatted: "30:00"
            ),
            "20,0 км/ч"
        )

        // Multi-hour ride formatted as H:MM:SS ("1:12:00" -> 1.2 h -> 20,5 км/ч).
        XCTAssertEqual(
            PostRideSpeedFormatter.resolvedAvgSpeedLabel(
                activeAvgSpeedRaw: "0.0",
                acceptedDistanceKmRaw: "24.6",
                durationFormatted: "1:12:00"
            ),
            "20,5 км/ч"
        )

        // Very short ride (< 1 min, totalHours = 30/3600 < 0.01) still computes real speed without zeroing out.
        XCTAssertEqual(
            PostRideSpeedFormatter.resolvedAvgSpeedLabel(
                activeAvgSpeedRaw: "0.0",
                acceptedDistanceKmRaw: "0.2",
                durationFormatted: "00:30"
            ),
            "24,0 км/ч"
        )

        // When live active speed is present, preserve it directly.
        XCTAssertEqual(
            PostRideSpeedFormatter.resolvedAvgSpeedLabel(
                activeAvgSpeedRaw: "22.4",
                acceptedDistanceKmRaw: "10.0",
                durationFormatted: "30:00"
            ),
            "22,4 км/ч"
        )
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

    // MARK: - Cartography 3.5 Tests

    func testCartography35StyleZOrderDirectional315LightBuildingsWaterBridgeAndSunlightSuppression() throws {
        // 1. Alabaster 3D/Relief style: NW 315° light @ 0.54, 3-tier buildings, sunken water, bridge shadow, botanical stipple.
        let alabasterJson = try OfflineAtlasStyle.json(
            basemap: sampleBasemap,
            packBBox: moscowBBox,
            overviewBasemap: sampleOverview,
            theme: .alabaster,
            relief: true,
            is3DMode: true
        )
        let alabasterStyle = try parseStyle(alabasterJson)
        let (orderedIds, map) = try layersById(alabasterStyle)

        let light = try XCTUnwrap(alabasterStyle["light"] as? [String: Any])
        XCTAssertEqual(light["anchor"] as? String, "map")
        XCTAssertEqual(light["intensity"] as? Double, 0.54)
        XCTAssertEqual(light["color"] as? String, TvTheme.alabaster.mapFog.lightSun.hex)
        let position = try XCTUnwrap(light["position"] as? [Double])
        XCTAssertEqual(position, [1.35, 315.0, 38.0])

        let expectedSubsequence = [
            "landcover-wood",
            "forest-outline",
            "park-stipple",
            "water",
            "water-shallow-rim",
            "water-inner-glow",
            "water-stroke",
            "buildings-2d",
            "bridge-drop-shadow",
            "bridge-casing",
            "bridge-fill",
            "building-shadow",
            "buildings-3d",
        ]
        var prevIdx = -1
        for id in expectedSubsequence {
            let idx = try XCTUnwrap(orderedIds.firstIndex(of: id), "Missing Cartography 3.5 layer \(id)")
            XCTAssertGreaterThan(idx, prevIdx, "Cartography 3.5 layer \(id) out of Z-order")
            prevIdx = idx
        }

        let parkStipple = try XCTUnwrap(map["park-stipple"])
        let parkStipplePaint = try XCTUnwrap(parkStipple["paint"] as? [String: Any])
        XCTAssertEqual(parkStipplePaint["fill-pattern"] as? String, Cartography35PatternAtlas.botanicalStippleImageId)
        XCTAssertEqual(parkStipple["minzoom"] as? Double, 12.0)

        let b3dPaint = try XCTUnwrap(map["buildings-3d"]?["paint"] as? [String: Any])
        let b3dColorJson = String(
            decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(b3dPaint["fill-extrusion-color"])),
            as: UTF8.self
        )
        XCTAssertTrue(b3dColorJson.contains("\"step\""))
        XCTAssertTrue(b3dColorJson.contains(TvTheme.alabaster.mapFog.buildingLow.hex))
        XCTAssertTrue(b3dColorJson.contains(TvTheme.alabaster.mapFog.buildingMid.hex))
        XCTAssertTrue(b3dColorJson.contains(TvTheme.alabaster.mapFog.buildingHigh.hex))
        XCTAssertEqual(b3dPaint["fill-extrusion-vertical-gradient"] as? Bool, true)

        let bridgeShadowPaint = try XCTUnwrap(map["bridge-drop-shadow"]?["paint"] as? [String: Any])
        XCTAssertEqual(bridgeShadowPaint["line-blur"] as? Double, 2.8)
        XCTAssertEqual(bridgeShadowPaint["line-translate"] as? [Double], [0.0, 2.2])

        // 2. Sunlight HUD zero-noise suppression: light intensity 0.0, all decorative/shadow/stipple layers visibility == none.
        let sunlightJson = try OfflineAtlasStyle.json(
            basemap: sampleBasemap,
            packBBox: moscowBBox,
            overviewBasemap: sampleOverview,
            theme: .sunlightHud,
            relief: true,
            is3DMode: true
        )
        let sunlightStyle = try parseStyle(sunlightJson)
        let sunlightLight = try XCTUnwrap(sunlightStyle["light"] as? [String: Any])
        XCTAssertEqual(sunlightLight["intensity"] as? Double, 0.0)
        let (_, sunMap) = try layersById(sunlightStyle)
        for suppressedId in [
            "forest-outline",
            "park-stipple",
            "water-shallow-rim",
            "water-inner-glow",
            "building-shadow",
            "bridge-drop-shadow",
        ] {
            let layout = try XCTUnwrap(sunMap[suppressedId]?["layout"] as? [String: Any], "Missing layout on \(suppressedId)")
            XCTAssertEqual(layout["visibility"] as? String, "none", "Sunlight HUD must hide \(suppressedId)")
        }
    }

    func testCartography35DemReliefBuildMigratesV2AndSkipsSunlight() throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("c35-dem-test-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let bbox = RegionPackCatalogBBox(minLon: 37.50, minLat: 55.68, maxLon: 37.70, maxLat: 55.82)
        // Build synthetic hilly terrain (Vorobyovy Gory style ~115m -> 225m)
        var samples: [tv_fog_dem_sample_t] = []
        for r in 0..<24 {
            let lat = bbox.minLat + (bbox.maxLat - bbox.minLat) * (Double(r) / 23.0)
            for c in 0..<24 {
                let lon = bbox.minLon + (bbox.maxLon - bbox.minLon) * (Double(c) / 23.0)
                let hill = sin(Double(r) / 23.0 * .pi) * sin(Double(c) / 23.0 * .pi)
                let elev = Int16(115.0 + hill * 110.0)
                samples.append(tv_fog_dem_sample_t(lat_deg: lat, lon_deg: lon, elevation_m: elev, reserved: 0))
            }
        }

        let stale = ["dem_relief_v2_alpine.png", "dem_contours_v2.geojson", "dem_terraces_v2.geojson", ".dem_relief_v2_obsidian.meta.json"]
        for file in stale + ["rider_v2.json"] {
            try Data("stale".utf8).write(to: tmpDir.appendingPathComponent(file))
        }
        let built = try XCTUnwrap(
            Cartography35DemReliefCache.buildAndCacheFromSamples(
                samples: samples,
                packDirectory: tmpDir,
                packBBox: bbox,
                theme: .alpine, deferPersistence: true
            )
        )
        XCTAssertEqual(built.presetKey, "alpine")
        XCTAssertFalse(built.contours.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: built.hillshadeImageURL.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: built.contoursGeoJsonURL.path))
        Cartography35DemReliefCache.persist(built)
        XCTAssertTrue(FileManager.default.fileExists(atPath: built.hillshadeImageURL.path))
        XCTAssertEqual(built.hillshadeImageURL.lastPathComponent, "dem_relief_v3_alpine.png")
        XCTAssertEqual(built.contoursGeoJsonURL.lastPathComponent, "dem_contours_v3.geojson")
        for file in stale {
            XCTAssertFalse(FileManager.default.fileExists(atPath: tmpDir.appendingPathComponent(file).path))
        }
        XCTAssertTrue(FileManager.default.fileExists(atPath: tmpDir.appendingPathComponent("rider_v2.json").path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: tmpDir.appendingPathComponent("dem_terraces_v3.geojson").path))
        XCTAssertEqual(max(built.image.width, built.image.height), 1024)
        XCTAssertEqual(try Data(contentsOf: built.contoursGeoJsonURL), built.contours)
        XCTAssertTrue(Cartography35DemReliefCache.isValidPngFile(at: built.hillshadeImageURL))
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: built.contours) as? [String: Any])
        let features = try XCTUnwrap(json["features"] as? [[String: Any]])
        XCTAssertFalse(features.isEmpty)
        for feature in features {
            let properties = try XCTUnwrap(feature["properties"] as? [String: Any])
            let elevation = try XCTUnwrap(properties["ele"] as? Int)
            XCTAssertTrue(elevation.isMultiple(of: 10))
            XCTAssertEqual(properties["major"] as? Int, elevation.isMultiple(of: 20) ? 1 : 0)
        }

        let style = try OfflineAtlasStyle.json(
            basemap: sampleBasemap, packBBox: bbox, theme: .alpine, relief: true, is3DMode: true
        )
        XCTAssertFalse(style.contains("dem-terraces"))
        XCTAssertFalse(style.contains("dem_relief_v"))
        XCTAssertFalse(style.contains("dem_contours_v"))

        // Empty samples & Sunlight HUD builder return nil gracefully with 0 crash.
        XCTAssertNil(Cartography35DemReliefCache.buildAndCacheFromSamples(
            samples: [],
            packDirectory: tmpDir,
            packBBox: bbox,
            theme: .alabaster
        ))
        XCTAssertNil(Cartography35DemReliefCache.buildAndCacheFromSamples(
            samples: samples,
            packDirectory: tmpDir,
            packBBox: bbox,
            theme: .sunlightHud
        ))
    }

    func testDemCacheRejectsStaleVersionAndChangedIndexEvenWithValidPNG() throws {
        guard let path = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"] else {
            throw XCTSkip("Set TRAVERSE_NATIVE_CORE_DYLIB for the DEM cache integration test")
        }
        let core = try DlopenNativeCoreBridge(libraryPath: path)
        defer { core.close() }
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let pack = root.appendingPathComponent("ru-mow-moscow")
        try FileManager.default.createDirectory(at: pack, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let index = pack.appendingPathComponent(RegionPackDemProvider.hexIndexFilename)
        try Data([1]).write(to: index)
        let provider = RegionPackDemProvider(regionPacksDirectory: root, nativeCore: core)
        var samples: [tv_fog_dem_sample_t] = []
        for i in 0..<100 {
            let lat = 55.65 + Double(i / 10) / 50
            let lon = 37.4 + Double(i % 10) / 25
            samples.append(tv_fog_dem_sample_t(lat_deg: lat, lon_deg: lon, elevation_m: Int16(110 + i), reserved: 0))
        }
        let built = try XCTUnwrap(Cartography35DemReliefCache.buildAndCacheFromSamples(
            samples: samples, packDirectory: pack, packBBox: moscowBBox, theme: .alabaster
        ))
        func readCache() -> Cartography35DemReliefDescriptor? {
            Cartography35DemReliefCache.loadOrBuild(
                packDirectory: pack, packBBox: moscowBBox, theme: .alabaster, demProvider: provider
            )
        }
        XCTAssertEqual(readCache()?.contours, built.contours)
        XCTAssertEqual(provider.fileReadCount, 0)
        let header = pack.appendingPathComponent(".dem_relief_v3_alabaster.meta.json")
        let current = try Data(contentsOf: header)
        var stale = try XCTUnwrap(JSONSerialization.jsonObject(with: current) as? [String: Any])
        XCTAssertEqual(stale["version"] as? Int, 3)
        stale["version"] = 2
        try JSONSerialization.data(withJSONObject: stale).write(to: header)
        XCTAssertNil(readCache())
        try current.write(to: header)
        try Data([2]).write(to: index, options: .atomic)
        Cartography35DemReliefCache.persist(built)
        XCTAssertEqual(try Data(contentsOf: header), current)
        XCTAssertNil(readCache())
    }

    func testCartography35StraightToPremultipliedRgbaAndCloudStippleTileGeneration() throws {
        // Straight RGBA -> Premultiplied RGBA exact rounding check
        let straight: [UInt8] = [
            255, 255, 255, 128, // half-alpha white cloud -> 128, 128, 128, 128
            255, 100, 50, 0,    // transparent pixel -> 0, 0, 0, 0
            120, 200, 50, 255,  // opaque pixel -> unchanged
        ]
        let premul = Cartography35RgbaConverter.premultiplyStraightRgba(straight)
        XCTAssertEqual(premul, [
            128, 128, 128, 128,
            0, 0, 0, 0,
            120, 200, 50, 255,
        ])

        // Verify coprime 704 / 448 cloud atlas dimensions (11:7 ratio -> LCM = 4928 px) and size validator parity with C++20
        func gcd(_ a: Int, _ b: Int) -> Int {
            var x = abs(a)
            var y = abs(b)
            while y != 0 {
                let r = x % y
                x = y
                y = r
            }
            return x
        }
        XCTAssertEqual(Cartography35PatternAtlas.cloudMacroSizePx, 704)
        XCTAssertEqual(Cartography35PatternAtlas.cloudMicroSizePx, 448)
        XCTAssertEqual(Cartography35PatternAtlas.botanicalStippleSizePx, 64)
        XCTAssertEqual(Cartography35PatternAtlas.cloudMacroSizePx % 64, 0)
        XCTAssertEqual(Cartography35PatternAtlas.cloudMicroSizePx % 64, 0)
        let macroUnits = Cartography35PatternAtlas.cloudMacroSizePx / 64
        let microUnits = Cartography35PatternAtlas.cloudMicroSizePx / 64
        XCTAssertEqual(gcd(macroUnits, microUnits), 1, "Cloud macro/micro tile units must be coprime to prevent harmonic tiling lock")
        let superPeriodPx = (Cartography35PatternAtlas.cloudMacroSizePx / gcd(Cartography35PatternAtlas.cloudMacroSizePx, Cartography35PatternAtlas.cloudMicroSizePx)) * Cartography35PatternAtlas.cloudMicroSizePx
        XCTAssertEqual(superPeriodPx, 4_928)

        for validSize in [16, 64, 192, 256, 448, 512, 704, 1024] {
            XCTAssertTrue(Cartography35PatternAtlas.isValidCloudTileSize(validSize), "Expected valid cloud size \(validSize)")
        }
        for invalidSize in [0, 15, 17, 100, 128 + 32, 300, 513, 1088, 2048] {
            XCTAssertFalse(Cartography35PatternAtlas.isValidCloudTileSize(invalidSize), "Expected invalid cloud size \(invalidSize)")
            XCTAssertNil(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: invalidSize,
                seed: Cartography35PatternAtlas.cloudMacroSeed,
                preset: TV_FOG_CLOUD_PRESET_MACRO_ALABASTER
            ))
        }

        // Verify C++20 periodic volumetric cloud (704 / 448) & stipple (64) tile generation and premultiplied invariants across all 4 themes
        for theme in [TvTheme.alabaster, .alpine, .obsidian, .sunlightHud] {
            let macro = try XCTUnwrap(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: Cartography35PatternAtlas.cloudMacroSizePx,
                seed: Cartography35PatternAtlas.cloudMacroSeed,
                preset: Cartography35PatternAtlas.cloudMacroPreset(for: theme)
            ))
            let micro = try XCTUnwrap(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: Cartography35PatternAtlas.cloudMicroSizePx,
                seed: Cartography35PatternAtlas.cloudMicroSeed,
                preset: Cartography35PatternAtlas.cloudMicroPreset(for: theme)
            ))
            let stipple = try XCTUnwrap(Cartography35PatternAtlas.generateStippleTileStraightRgba(
                sizePx: 64,
                seed: Cartography35PatternAtlas.botanicalStippleSeed,
                palette: Cartography35PatternAtlas.themePalette(for: theme)
            ))
            XCTAssertEqual(macro.count, 704 * 704 * 4)
            XCTAssertEqual(micro.count, 448 * 448 * 4)
            XCTAssertEqual(stipple.count, 64 * 64 * 4)

            let premulMacro = Cartography35RgbaConverter.premultiplyStraightRgba(macro)
            XCTAssertEqual(premulMacro.count, 704 * 704 * 4)
            for idx in stride(from: 0, to: premulMacro.count, by: 4) {
                let a = premulMacro[idx + 3]
                XCTAssertLessThanOrEqual(premulMacro[idx], a, "Premultiplied macro R exceeded A at pixel \(idx / 4)")
                XCTAssertLessThanOrEqual(premulMacro[idx + 1], a, "Premultiplied macro G exceeded A at pixel \(idx / 4)")
                XCTAssertLessThanOrEqual(premulMacro[idx + 2], a, "Premultiplied macro B exceeded A at pixel \(idx / 4)")
            }

            let premulMicro = Cartography35RgbaConverter.premultiplyStraightRgba(micro)
            XCTAssertEqual(premulMicro.count, 448 * 448 * 4)
            for idx in stride(from: 0, to: premulMicro.count, by: 4) {
                let a = premulMicro[idx + 3]
                XCTAssertLessThanOrEqual(premulMicro[idx], a, "Premultiplied micro R exceeded A at pixel \(idx / 4)")
                XCTAssertLessThanOrEqual(premulMicro[idx + 1], a, "Premultiplied micro G exceeded A at pixel \(idx / 4)")
                XCTAssertLessThanOrEqual(premulMicro[idx + 2], a, "Premultiplied micro B exceeded A at pixel \(idx / 4)")
            }

            let maxMacroAlpha = stride(from: 3, to: macro.count, by: 4).map { macro[$0] }.max() ?? 0
            let maxStippleAlpha = stride(from: 3, to: stipple.count, by: 4).map { stipple[$0] }.max() ?? 0
            if theme.mode == .sunlightHud {
                XCTAssertEqual(maxMacroAlpha, 0, "Sunlight HUD cloud tile must be fully transparent")
                XCTAssertEqual(maxStippleAlpha, 0, "Sunlight HUD stipple tile must be fully transparent")
            } else {
                XCTAssertGreaterThan(maxMacroAlpha, 20, "Cloud macro tile must contain visible mist crests")
                XCTAssertGreaterThan(maxStippleAlpha, 4, "Botanical stipple tile must contain subtle felt grain")
            }
            XCTAssertNotNil(Cartography35RgbaConverter.makeCGImageFromStraightRgba(macro, width: 704, height: 704))
            XCTAssertNotNil(Cartography35RgbaConverter.makeCGImageFromStraightRgba(micro, width: 448, height: 448))
            XCTAssertNotNil(Cartography35RgbaConverter.makeCGImageFromStraightRgba(stipple, width: 64, height: 64))
        }
    }

    func testCartography35ThinH3FrontierCloudAnd3DHorizonPolicies() {
        let alabasterStops = VectorFogLayerPolicy.frontierWidthStops(for: .alabaster)
        XCTAssertEqual(alabasterStops[10], 0.70)
        XCTAssertEqual(alabasterStops[12], 0.90)
        XCTAssertEqual(alabasterStops[14], 1.10)
        XCTAssertEqual(alabasterStops[15], 1.25)
        XCTAssertEqual(alabasterStops[17], 1.40)

        let sunlightStops = VectorFogLayerPolicy.frontierWidthStops(for: .sunlightHud)
        XCTAssertEqual(sunlightStops[10], 1.35)
        XCTAssertEqual(sunlightStops[17], 1.75)

        XCTAssertEqual(VectorFogLayerPolicy.hexFacetOpacity(for: .alabaster), 0.075, accuracy: 0.001)
        XCTAssertEqual(VectorFogLayerPolicy.hexFacetOpacity(for: .sunlightHud), 0.0)
        for theme in [
            TvTheme.alabaster, .alpine, .obsidian,
            .alabasterLight, .alpineLight, .obsidianLight,
            .alabasterDark, .alpineDark, .obsidianDark,
        ] {
            XCTAssertEqual(
                VectorFogLayerPolicy.cloudMacroOpacity(for: theme),
                theme.mapFog.fogCloudMacro.alpha,
                accuracy: 0.0001,
                "cloudMacroOpacity must derive directly from map.fog-cloud-macro token alpha"
            )
            XCTAssertEqual(
                VectorFogLayerPolicy.cloudMicroMaxOpacity(for: theme),
                theme.mapFog.fogCloudWisp.alpha,
                accuracy: 0.0001,
                "cloudMicroMaxOpacity must derive directly from map.fog-cloud-wisp token alpha"
            )
            XCTAssertGreaterThan(VectorFogLayerPolicy.cloudMacroOpacity(for: theme), 0.85)
            XCTAssertGreaterThan(VectorFogLayerPolicy.cloudMicroMaxOpacity(for: theme), 0.60)
        }
        for sunTheme in [TvTheme.sunlightHud, .alabasterSunlightHud, .alpineSunlightHud, .obsidianSunlightHud] {
            XCTAssertEqual(VectorFogLayerPolicy.cloudMacroOpacity(for: sunTheme), 0.0)
            XCTAssertEqual(VectorFogLayerPolicy.cloudMicroMaxOpacity(for: sunTheme), 0.0)
        }
        XCTAssertGreaterThan(VectorFogLayerPolicy.frontierMistOuterOpacity(for: .alabaster), 0.15)
        XCTAssertEqual(VectorFogLayerPolicy.frontierMistOuterOpacity(for: .sunlightHud), 0.0)

        // 3D Atmospheric Horizon Mist clamping and pitch curve
        XCTAssertEqual(Cartography35HorizonPolicy.clampedPitch(72.0), 55.0)
        XCTAssertEqual(Cartography35HorizonPolicy.clampedPitch(-5.0), 0.0)
        XCTAssertEqual(Cartography35HorizonPolicy.opacity(pitchDeg: 0.0, theme: .alabaster), 0.0)
        XCTAssertEqual(Cartography35HorizonPolicy.opacity(pitchDeg: 25.0, theme: .alabaster), 0.0)
        XCTAssertEqual(Cartography35HorizonPolicy.opacity(pitchDeg: 37.5, theme: .alabaster), 0.5, accuracy: 0.001)
        XCTAssertEqual(Cartography35HorizonPolicy.opacity(pitchDeg: 50.0, theme: .obsidian), 1.0, accuracy: 0.001)
        XCTAssertEqual(Cartography35HorizonPolicy.opacity(pitchDeg: 50.0, theme: .sunlightHud), 0.0)
        XCTAssertEqual(Cartography35HorizonPolicy.opacity(pitchDeg: 50.0, theme: .alabaster, style: .sharePostcard), 0.0)

        // Micro cloud layer MUST NOT shift revealedHoles polygon geometry via fill-translate.
        XCTAssertEqual(VectorFogLayerPolicy.cloudMicroTranslateX, 0.0)
        XCTAssertEqual(VectorFogLayerPolicy.cloudMicroTranslateY, 0.0)
    }

    func testCartography35PatternAtlasRespectsDarkLightAndSunlightModesAcrossAllThemeVariants() {
        // Dark appearance overrides daylight presets (e.g. Night Ride HUD on Alabaster/Alpine uses Obsidian clouds & DEM).
        for darkTheme in [TvTheme.alabasterDark, TvTheme.alpineDark, TvTheme.obsidianDark] {
            XCTAssertEqual(Cartography35PatternAtlas.themeCacheKey(for: darkTheme), "obsidian")
            XCTAssertEqual(Cartography35PatternAtlas.themePalette(for: darkTheme), TV_FOG_THEME_OBSIDIAN)
            XCTAssertEqual(Cartography35PatternAtlas.demPalette(for: darkTheme), TV_FOG_DEM_PALETTE_OBSIDIAN)
            XCTAssertEqual(Cartography35PatternAtlas.cloudMacroPreset(for: darkTheme), TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN)
            XCTAssertEqual(Cartography35PatternAtlas.cloudMicroPreset(for: darkTheme), TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN)
        }

        // Light mode on Obsidian preset resolves light Alabaster atmosphere instead of dark clouds on a light map.
        XCTAssertEqual(Cartography35PatternAtlas.themeCacheKey(for: .obsidianLight), "alabaster")
        XCTAssertEqual(Cartography35PatternAtlas.themePalette(for: .obsidianLight), TV_FOG_THEME_ALABASTER)
        XCTAssertEqual(Cartography35PatternAtlas.demPalette(for: .obsidianLight), TV_FOG_DEM_PALETTE_ALABASTER)
        XCTAssertEqual(Cartography35PatternAtlas.cloudMacroPreset(for: .obsidianLight), TV_FOG_CLOUD_PRESET_MACRO_ALABASTER)
        XCTAssertEqual(Cartography35PatternAtlas.cloudMicroPreset(for: .obsidianLight), TV_FOG_CLOUD_PRESET_MICRO_ALABASTER)

        // Daylight Alabaster & Alpine preserve their distinct palettes.
        XCTAssertEqual(Cartography35PatternAtlas.themeCacheKey(for: .alabasterLight), "alabaster")
        XCTAssertEqual(Cartography35PatternAtlas.themeCacheKey(for: .alpineLight), "alpine")
        XCTAssertEqual(Cartography35PatternAtlas.demPalette(for: .alpineLight), TV_FOG_DEM_PALETTE_ALPINE)

        // Every Sunlight HUD variant resolves strictly to zero-noise Sunlight palette.
        for sunTheme in [TvTheme.sunlightHud, .alabasterSunlightHud, .alpineSunlightHud, .obsidianSunlightHud] {
            XCTAssertEqual(Cartography35PatternAtlas.themeCacheKey(for: sunTheme), "sunlight")
            XCTAssertEqual(Cartography35PatternAtlas.themePalette(for: sunTheme), TV_FOG_THEME_SUNLIGHT)
            XCTAssertEqual(Cartography35PatternAtlas.demPalette(for: sunTheme), TV_FOG_DEM_PALETTE_SUNLIGHT)
            XCTAssertEqual(Cartography35PatternAtlas.cloudMacroPreset(for: sunTheme), TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT)
            XCTAssertEqual(Cartography35PatternAtlas.cloudMicroPreset(for: sunTheme), TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT)
        }
    }

    @MainActor
    func testCartography35LiveCameraPitchHidesHorizonWhenUserTiltsBackTo2DAndValidatesDemCacheFiles() throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("c35-qa-fix-test-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        // 1. Live horizon pitch follows settings before first MapLibre callback, then respects live 2D return (0°).
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: tmpDir)
        XCTAssertFalse(provider.hasObservedLiveCameraPitch)
        XCTAssertEqual(provider.effectiveHorizonPitchDeg(settingsPitchDeg: 50.0), 50.0)
        provider.updateLiveCameraPitch(50.0)
        XCTAssertTrue(provider.hasObservedLiveCameraPitch)
        XCTAssertEqual(provider.effectiveHorizonPitchDeg(settingsPitchDeg: 50.0), 50.0)
        provider.updateLiveCameraPitch(0.0)
        XCTAssertEqual(provider.effectiveHorizonPitchDeg(settingsPitchDeg: 50.0), 0.0)
        XCTAssertEqual(
            Cartography35HorizonPolicy.opacity(
                pitchDeg: provider.effectiveHorizonPitchDeg(settingsPitchDeg: 50.0),
                theme: .alabaster
            ),
            0.0
        )

        let url = Cartography35DemReliefCache.hillshadeURL(in: tmpDir, presetKey: "alabaster")
        for bytes in [Data(), Data("not PNG".utf8), Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])] {
            try bytes.write(to: url)
            XCTAssertFalse(Cartography35DemReliefCache.isValidPngFile(at: url))
        }
        for theme in [TvTheme.alabaster, .alpine, .obsidian] {
            XCTAssertEqual(theme.mapFog.contour.alpha, 1)
            XCTAssertEqual(DemPresentation(theme: theme, reduceMotion: true).duration, 0)
            XCTAssertEqual(DemPresentation(theme: theme, reduceMotion: false).duration, 0.24)
        }
    }

    // MARK: - Cartography 3.5++ Canonical 3D Z-Order, Dual-Pass Peek-Through Route & Tomographic 3D Clouds

    func testCartography35PlusPlusCanonical3DZOrderAndDualPassPeekThroughRoutePolicy() throws {
        // 1. Every ground road, cycleway, bridge, and building-shadow layer sits strictly BELOW buildings-3d across all 4 themes
        // and lightIntensity is unified at 0.54 across 2D and 3D (0.0 in Sunlight HUD).
        let groundLayersBelowBuildings3D = [
            "buildings-2d",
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
            "bridge-drop-shadow",
            "bridge-casing",
            "bridge-fill",
            "building-shadow",
        ]
        for theme in [TvTheme.alabaster, .alpine, .obsidian, .sunlightHud] {
            for is3D in [false, true] {
                let json = try OfflineAtlasStyle.json(
                    basemap: sampleBasemap,
                    packBBox: moscowBBox,
                    overviewBasemap: sampleOverview,
                    theme: theme,
                    relief: is3D,
                    is3DMode: is3D
                )
                let style = try parseStyle(json)
                let (orderedIds, _) = try layersById(style)
                let b3dIdx = try XCTUnwrap(orderedIds.firstIndex(of: FogLayerZOrderPolicy.buildings3DLayerId))
                for layerId in groundLayersBelowBuildings3D {
                    let idx = try XCTUnwrap(orderedIds.firstIndex(of: layerId), "Missing layer \(layerId)")
                    XCTAssertLessThan(idx, b3dIdx, "\(layerId) MUST sit strictly below buildings-3d")
                }
                let waterLabelIdx = try XCTUnwrap(orderedIds.firstIndex(of: "water-name-line"))
                let placeCityIdx = try XCTUnwrap(orderedIds.firstIndex(of: FogLayerZOrderPolicy.placeCityLayerId))
                XCTAssertGreaterThan(waterLabelIdx, b3dIdx)
                XCTAssertGreaterThan(placeCityIdx, waterLabelIdx)

                let light = try XCTUnwrap(style["light"] as? [String: Any])
                let expectedIntensity = theme.mode == .sunlightHud ? 0.0 : 0.54
                XCTAssertEqual(light["intensity"] as? Double, expectedIntensity)
            }
        }

        // 2. Dynamic Pass-1 grounded overlays & fog-union-hex-facets anchor strictly BELOW buildings-3d;
        // fog & 3D cloud stack anchors below place-neighbourhood; privacy-zone sits above place-city & below X-ray routes;
        // Pass-2 X-ray routes sit above buildings-3d / 3D clouds / place-city / privacy-zone and below scrub/pins/user-location.
        let simulatedCanonicalStack = [
            "bridge-fill",
            "building-shadow",
            "manual-hex-fill",
            "manual-hex-stroke",
            RouteLineLayerPolicy.routeCasingLayerId,
            RouteLineLayerPolicy.routeLayerId,
            RouteLineLayerPolicy.liveTrackCasingLayerId,
            RouteLineLayerPolicy.liveTrackLayerId,
            VectorFogLayerPolicy.fogHexFacetLayerId,
            FogLayerZOrderPolicy.buildings3DLayerId,
            "water-name-line",
            "road-label-primary",
            VectorFogLayerPolicy.fogFillLayerId,
            VectorFogLayerPolicy.fogCloudMacroLayerId,
            VectorFogLayerPolicy.fogCloudCrownLayerId,
            VectorFogLayerPolicy.fogCloudMicroLayerId,
            VectorFogLayerPolicy.fogFrontierMistOuterLayerId,
            VectorFogLayerPolicy.fogFrontierHaloLayerId,
            VectorFogLayerPolicy.fogFrontierStrokeLayerId,
            "place-neighbourhood",
            "place-suburb",
            "place-city",
            "privacy-zone-fill",
            "privacy-zone-stroke",
            "privacy-zone-center",
            RouteLineLayerPolicy.routeCasingHudTopLayerId,
            RouteLineLayerPolicy.routeXrayLayerId,
            RouteLineLayerPolicy.liveTrackCasingHudTopLayerId,
            RouteLineLayerPolicy.liveTrackXrayLayerId,
            "elevation-scrub-cursor",
            "manual-hex-pins",
            "exact-waypoint-pins",
            "user-location-halo",
            "user-location-dot",
        ]
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestGroundedAnchorLayerId(in: simulatedCanonicalStack),
            FogLayerZOrderPolicy.buildings3DLayerId
        )
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: simulatedCanonicalStack),
            "place-neighbourhood"
        )
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestPrivacyZoneUpperAnchorLayerId(in: simulatedCanonicalStack),
            RouteLineLayerPolicy.routeCasingHudTopLayerId
        )
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestXrayRouteUpperAnchorLayerId(in: simulatedCanonicalStack),
            "elevation-scrub-cursor"
        )
        for groundedId in [
            "manual-hex-fill",
            "manual-hex-stroke",
            RouteLineLayerPolicy.routeCasingLayerId,
            RouteLineLayerPolicy.routeLayerId,
            RouteLineLayerPolicy.liveTrackCasingLayerId,
            RouteLineLayerPolicy.liveTrackLayerId,
            VectorFogLayerPolicy.fogHexFacetLayerId,
        ] {
            XCTAssertTrue(FogLayerZOrderPolicy.groundedBelowBuildings3DLayerIds.contains(groundedId))
            XCTAssertFalse(FogLayerZOrderPolicy.aboveFogLayerIds.contains(groundedId))
        }
        for topPass2Id in [
            RouteLineLayerPolicy.routeCasingHudTopLayerId,
            RouteLineLayerPolicy.routeXrayLayerId,
            RouteLineLayerPolicy.liveTrackCasingHudTopLayerId,
            RouteLineLayerPolicy.liveTrackXrayLayerId,
            RideDetailTrackGeometry.casingHudTopLayerIdentifier,
            RideDetailTrackGeometry.cleanXrayLayerIdentifier,
            RideDetailTrackGeometry.motorizedXrayLayerIdentifier,
        ] {
            XCTAssertTrue(FogLayerZOrderPolicy.aboveFogLayerIds.contains(topPass2Id))
            XCTAssertTrue(FogLayerZOrderPolicy.abovePrivacyZoneLayerIds.contains(topPass2Id))
            XCTAssertFalse(FogLayerZOrderPolicy.aboveXrayRouteLayerIds.contains(topPass2Id))
        }

        // 3. Dual-pass translucent peek-through route opacity & Sunlight HUD top casing contract
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .alabaster), 0.38, accuracy: 0.0001)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .alpine), 0.38, accuracy: 0.0001)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .obsidian), 0.42, accuracy: 0.0001)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .alabasterDark), 0.42, accuracy: 0.0001)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .alpineDark), 0.42, accuracy: 0.0001)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .sunlightHud), 1.00, accuracy: 0.0001)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .alabasterSunlightHud), 1.00, accuracy: 0.0001)

        XCTAssertFalse(RouteLineLayerPolicy.showsHudTopCasing(for: .alabaster))
        XCTAssertFalse(RouteLineLayerPolicy.showsHudTopCasing(for: .alpine))
        XCTAssertFalse(RouteLineLayerPolicy.showsHudTopCasing(for: .obsidian))
        XCTAssertTrue(RouteLineLayerPolicy.showsHudTopCasing(for: .sunlightHud))
        XCTAssertTrue(RouteLineLayerPolicy.showsHudTopCasing(for: .alpineSunlightHud))
    }

    func testCartography35PlusPlusTomographicCloudTuningAltitudesAndFourPlaneTileGeneration() throws {
        // 1. Verify developer CloudTuning SSOT wiring into 64-byte C11 tv_fog_cloud_tuning_t
        XCTAssertEqual(MemoryLayout<tv_fog_cloud_tuning_t>.size, 64)

        let alabasterTuning = Cartography35CloudTuning.resolve(for: .alabaster)
        let cAlabaster = alabasterTuning.toCTuning()
        XCTAssertEqual(cAlabaster.struct_size, 64)
        XCTAssertEqual(cAlabaster.parallax_layers, 3)
        XCTAssertEqual(Double(cAlabaster.clearing_threshold), TvTheme.alabaster.mapFog.cloudClearingThreshold, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.clearing_softness), TvTheme.alabaster.mapFog.cloudClearingSoftness, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.coverage_bias), TvTheme.alabaster.mapFog.cloudCoverageBias, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.trough_alpha_floor), TvTheme.alabaster.mapFog.cloudTroughAlphaFloor, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.puff_radius_scale), TvTheme.alabaster.mapFog.cloudPuffRadiusScale, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.canopy_saturation_h), TvTheme.alabaster.mapFog.cloudCanopySaturationH, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.puff_contrast), TvTheme.alabaster.mapFog.cloudPuffContrast, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.underbelly_strength), TvTheme.alabaster.mapFog.cloudUnderbellyStrength, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.lighting_gain), TvTheme.alabaster.mapFog.cloudLightingGain, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.shadow_opacity_scale), TvTheme.alabaster.mapFog.cloudShadowOpacityScale, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.shadow_offset_cells), TvTheme.alabaster.mapFog.cloudShadowOffsetCells, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.crown_height_threshold), TvTheme.alabaster.mapFog.cloudCrownHeightThreshold, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.deck_base_height_m), 58.0, accuracy: 1e-5)
        XCTAssertEqual(Double(cAlabaster.deck_thickness_m), 24.0, accuracy: 1e-5)
        XCTAssertTrue(alabasterTuning.is3DCloudStackEnabled)
        XCTAssertTrue(alabasterTuning.isCrownDeckEnabled)
        XCTAssertEqual(VectorFogLayerPolicy.cloudCrownOpacity(for: .alabaster), 0.90, accuracy: 0.0001)
        XCTAssertTrue(VectorFogLayerPolicy.usesGroundShadowPattern(for: .alabaster))

        // Cache key changes deterministically when any tuning parameter changes
        var tweaked = alabasterTuning
        tweaked.clearingThreshold += 0.05
        XCTAssertNotEqual(
            Cartography35PatternAtlas.tileCacheKey(for: .alabaster, tuning: alabasterTuning),
            Cartography35PatternAtlas.tileCacheKey(for: .alabaster, tuning: tweaked)
        )

        // 2. Verify zoom-adaptive 3D cloud deck altitudes and exact base == 0.996 * height thin-cap invariant
        XCTAssertEqual(alabasterTuning.macroHeightAtZ13M, 58.0, accuracy: 0.0001)
        XCTAssertEqual(alabasterTuning.crownHeightAtZ13M, 58.0 + 0.52 * 24.0, accuracy: 0.0001)
        XCTAssertEqual(alabasterTuning.microHeightAtZ13M, 82.0, accuracy: 0.0001)
        XCTAssertLessThan(alabasterTuning.macroHeightAtZ13M, alabasterTuning.crownHeightAtZ13M)
        XCTAssertLessThan(alabasterTuning.crownHeightAtZ13M, alabasterTuning.microHeightAtZ13M)

        for z13 in [alabasterTuning.macroHeightAtZ13M, alabasterTuning.crownHeightAtZ13M, alabasterTuning.microHeightAtZ13M] {
            let hStops = alabasterTuning.heightStops(forZ13Meters: z13)
            let bStops = alabasterTuning.baseStops(forZ13Meters: z13)
            XCTAssertEqual(Set(hStops.keys), Set([9, 11, 13, 15, 17]))
            XCTAssertEqual(try XCTUnwrap(hStops[9]), z13 * 13.5, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(hStops[11]), z13 * 3.8, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(hStops[13]), z13 * 1.0, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(hStops[15]), z13 * 0.30, accuracy: 0.001)
            XCTAssertEqual(try XCTUnwrap(hStops[17]), z13 * 0.11, accuracy: 0.001)
            for zoom in [9, 11, 13, 15, 17] {
                let h = try XCTUnwrap(hStops[zoom])
                let b = try XCTUnwrap(bStops[zoom])
                XCTAssertEqual(b, h * 0.996, accuracy: 0.0001, "FillExtrusion base must equal 0.996 * height at z\(zoom)")
                XCTAssertGreaterThan(h, b)
                XCTAssertGreaterThan(b, 0.0)
            }
        }

        // 3. Sunlight HUD strictly disables 3D clouds (0 parallax layers, 0m height, 0% crown/macro/micro/groundShadow)
        let sunlightTuning = Cartography35CloudTuning.resolve(for: .sunlightHud)
        XCTAssertEqual(sunlightTuning.parallaxLayers, 0)
        XCTAssertEqual(sunlightTuning.deckBaseHeightM, 0.0)
        XCTAssertEqual(sunlightTuning.deckThicknessM, 0.0)
        XCTAssertEqual(sunlightTuning.crownOpacity, 0.0)
        XCTAssertFalse(sunlightTuning.is3DCloudStackEnabled)
        XCTAssertFalse(sunlightTuning.isCrownDeckEnabled)
        XCTAssertFalse(VectorFogLayerPolicy.usesGroundShadowPattern(for: .sunlightHud))
        XCTAssertEqual(VectorFogLayerPolicy.cloudCrownOpacity(for: .sunlightHud), 0.0)
        XCTAssertEqual(sunlightTuning.macroHeightAtZ13M, 0.0)
        XCTAssertEqual(sunlightTuning.crownHeightAtZ13M, 0.0)
        XCTAssertEqual(sunlightTuning.microHeightAtZ13M, 0.0)

        // 4. Verify all 4 tomographic cloud planes (groundShadow 704, macro 704, crown 704, micro 448) via v2 C++20 builder across all 4 themes
        XCTAssertEqual(Cartography35PatternAtlas.cloudGroundShadowImageId, "fog-ground-shadow-704")
        XCTAssertEqual(Cartography35PatternAtlas.cloudCrownImageId, "fog-cloud-crown-704")
        XCTAssertEqual(Cartography35PatternAtlas.cloudGroundShadowSizePx, 704)
        XCTAssertEqual(Cartography35PatternAtlas.cloudCrownSizePx, 704)
        XCTAssertEqual(Cartography35PatternAtlas.cloudGroundShadowSeed, Cartography35PatternAtlas.cloudMacroSeed)
        XCTAssertEqual(Cartography35PatternAtlas.cloudCrownSeed, Cartography35PatternAtlas.cloudMacroSeed)

        for theme in [TvTheme.alabaster, .alpine, .obsidian, .sunlightHud] {
            let tuning = Cartography35CloudTuning.resolve(for: theme)
            let groundShadow = try XCTUnwrap(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: Cartography35PatternAtlas.cloudGroundShadowSizePx,
                seed: Cartography35PatternAtlas.cloudGroundShadowSeed,
                preset: Cartography35PatternAtlas.cloudGroundShadowPreset(for: theme),
                tuning: tuning
            ))
            let macro = try XCTUnwrap(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: Cartography35PatternAtlas.cloudMacroSizePx,
                seed: Cartography35PatternAtlas.cloudMacroSeed,
                preset: Cartography35PatternAtlas.cloudMacroPreset(for: theme),
                tuning: tuning
            ))
            let crown = try XCTUnwrap(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: Cartography35PatternAtlas.cloudCrownSizePx,
                seed: Cartography35PatternAtlas.cloudCrownSeed,
                preset: Cartography35PatternAtlas.cloudCrownPreset(for: theme),
                tuning: tuning
            ))
            let micro = try XCTUnwrap(Cartography35PatternAtlas.generateCloudTileStraightRgba(
                sizePx: Cartography35PatternAtlas.cloudMicroSizePx,
                seed: Cartography35PatternAtlas.cloudMicroSeed,
                preset: Cartography35PatternAtlas.cloudMicroPreset(for: theme),
                tuning: tuning
            ))
            XCTAssertEqual(groundShadow.count, 704 * 704 * 4)
            XCTAssertEqual(macro.count, 704 * 704 * 4)
            XCTAssertEqual(crown.count, 704 * 704 * 4)
            XCTAssertEqual(micro.count, 448 * 448 * 4)

            let maxShadowA = stride(from: 3, to: groundShadow.count, by: 4).map { groundShadow[$0] }.max() ?? 0
            let maxMacroA = stride(from: 3, to: macro.count, by: 4).map { macro[$0] }.max() ?? 0
            let maxCrownA = stride(from: 3, to: crown.count, by: 4).map { crown[$0] }.max() ?? 0
            let maxMicroA = stride(from: 3, to: micro.count, by: 4).map { micro[$0] }.max() ?? 0

            if theme.mode == .sunlightHud {
                XCTAssertEqual(maxShadowA, 0)
                XCTAssertEqual(maxMacroA, 0)
                XCTAssertEqual(maxCrownA, 0)
                XCTAssertEqual(maxMicroA, 0)
            } else {
                XCTAssertGreaterThan(maxShadowA, 20)
                XCTAssertGreaterThan(maxMacroA, 40)
                XCTAssertGreaterThan(maxCrownA, 40)
                XCTAssertGreaterThan(maxMicroA, 20)
            }

            XCTAssertNotNil(Cartography35RgbaConverter.makeCGImageFromStraightRgba(groundShadow, width: 704, height: 704))
            XCTAssertNotNil(Cartography35RgbaConverter.makeCGImageFromStraightRgba(crown, width: 704, height: 704))
        }
    }
}

extension Cartography20IosTests {
    func testElevationLabelsRemainLegibleWhenFogIsReinstalled() {
        let label = Cartography35DemReliefCache.contoursLabelLayerId
        let stack = ["water", "buildings-3d", "road-label", label, "route-stroke-xray"]
        XCTAssertEqual(FogLayerZOrderPolicy.lowestAnchorLayerId(in: stack), label)
        XCTAssertFalse(FogLayerZOrderPolicy.aboveFogLayerIds.contains(Cartography35DemReliefCache.hillshadeLayerId))
        XCTAssertFalse(FogLayerZOrderPolicy.aboveFogLayerIds.contains(Cartography35DemReliefCache.contoursLineLayerId))
    }
}

extension Cartography20IosTests {
    func testTerrainEnhancementPreservesFlatTintsAndMissingCoverage() {
        for (preset, valley, shadow) in [
            ("alpine", [126, 178, 150], [28, 46, 42]),
            ("alabaster", [140, 184, 174], [34, 46, 66]),
            ("obsidian", [20, 56, 82], [2, 5, 14])
        ] {
            var pixels = (valley + [40] + shadow + [90, 255, 250, 230, 80, 10, 4, 8, 0]).map { UInt8($0) }
            let original = pixels
            Cartography35DemReliefCache.enhanceShading(&pixels, presetKey: preset)
            XCTAssertEqual(pixels[3], 40)
            XCTAssertGreaterThan(pixels[7], 90)
            XCTAssertGreaterThan(pixels[11], 80)
            XCTAssertEqual(pixels[15], 0)
            for i in pixels.indices where i % 4 != 3 { XCTAssertEqual(pixels[i], original[i]) }
        }
    }
}
