import Foundation
import TraVerseDesignSystem

enum OfflineAtlasStyle {
    static let overviewResourceName = "world-overview-z0-z6"
    static let overviewResourceExtension = "pmtiles"
    static let glyphsFolderName = "glyphs"
    static let fontRegular = "Noto Sans Regular"
    static let fontMedium = "Noto Sans Medium"
    static let fontItalic = "Noto Sans Italic"

    static func bundledOverviewURL(bundle: Bundle = .main) -> URL? {
        bundle.url(forResource: overviewResourceName, withExtension: overviewResourceExtension)
    }

    static func bundledGlyphsURLTemplate(bundle: Bundle = .main) -> String {
        if let resourceURL = bundle.resourceURL {
            let glyphsDir = resourceURL.appendingPathComponent(glyphsFolderName, isDirectory: true)
            var isDir: ObjCBool = false
            if FileManager.default.fileExists(atPath: glyphsDir.path, isDirectory: &isDir), isDir.boolValue {
                let base = glyphsDir.absoluteString.hasSuffix("/")
                    ? String(glyphsDir.absoluteString.dropLast())
                    : glyphsDir.absoluteString
                return "\(base)/{fontstack}/{range}.pbf"
            }
        }
        return "asset://\(glyphsFolderName)/{fontstack}/{range}.pbf"
    }

    static func overviewJson(
        theme: TvTheme,
        overviewBasemap: URL? = bundledOverviewURL(),
        glyphsTemplate: String? = nil
    ) throws -> String {
        try json(
            basemap: nil,
            packBBox: nil,
            overviewBasemap: overviewBasemap,
            theme: theme,
            relief: false,
            glyphsTemplate: glyphsTemplate
        )
    }

    // INVARIANT: Layer builders are split into small helpers so arm64 Debug stack frames stay well below 32 KB.
    static func json(
        basemap: URL?,
        packBBox: RegionPackCatalogBBox? = nil,
        overviewBasemap: URL? = bundledOverviewURL(),
        theme: TvTheme,
        relief: Bool,
        cyclewaysVisible: Bool = true,
        contoursVisible: Bool = true,
        buildingsVisible: Bool = true,
        glyphsTemplate: String? = nil
    ) throws -> String {
        _ = contoursVisible
        let m = theme.mapFog
        let resolvedGlyphs = glyphsTemplate ?? bundledGlyphsURLTemplate()

        var sources: [String: Any] = [:]
        var layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": m.ground.hex]]
        ]

        if let overviewBasemap {
            sources["overview"] = [
                "type": "vector",
                "url": "pmtiles://" + overviewBasemap.absoluteString,
                "attribution": "© OpenStreetMap contributors",
            ]
            layers.append(contentsOf: makeOverviewLayers(m: m))
        }

        if let basemap {
            if let packBBox {
                sources["regional-mask"] = makeRegionalMaskSource(packBBox: packBBox)
                // INVARIANT: cover coarse z6 overview vectors strictly inside packBBox at street zooms z7+.
                layers.append([
                    "id": "regional-ground",
                    "type": "fill",
                    "source": "regional-mask",
                    "minzoom": 7,
                    "paint": [
                        "fill-color": m.ground.hex,
                        "fill-opacity": 1.0,
                    ],
                ])
            }

            sources["basemap"] = [
                "type": "vector",
                "url": "pmtiles://" + basemap.absoluteString,
                "attribution": "© OpenStreetMap contributors",
            ]
            let floorMinZoom: Double? = overviewBasemap != nil ? 7.0 : nil

            layers.append(contentsOf: makeLandscapeAndWaterLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeBuildingLayers(m: m, relief: relief, buildingsVisible: buildingsVisible, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeTunnelRailAndPathLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeSurfaceRoadLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeCyclewayAndBridgeLayers(
                m: m,
                isHorizon: theme.preset == .horizon,
                cyclewaysVisible: cyclewaysVisible,
                floorMinZoom: floorMinZoom
            ))
            layers.append(contentsOf: makeUnderFogLabelLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeAboveFogLabelLayers(m: m, floorMinZoom: floorMinZoom))
        }

        let lightColor = theme.isDarkAppearance ? rgbHex(m.labelPrimary) : rgbHex(m.roadFill)
        let style: [String: Any] = [
            "version": 8,
            "glyphs": resolvedGlyphs,
            "light": [
                "anchor": "viewport",
                "color": lightColor,
                "intensity": relief ? 0.42 : 0.32,
                "position": [1.2, 210, 45] as [Any],
            ],
            "sources": sources,
            "layers": layers,
        ]
        return String(
            decoding: try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys, .withoutEscapingSlashes]),
            as: UTF8.self
        )
    }

    // MARK: - Color & Layer Primitives

    private static func rgbHex(_ color: TvColorRGBA) -> String {
        color.hex.count == 9 ? String(color.hex.prefix(7)) : color.hex
    }

    private static func cssColor(_ color: TvColorRGBA) -> String {
        guard color.hex.count == 9 else { return color.hex }
        let r = Int((color.red * 255.0).rounded())
        let g = Int((color.green * 255.0).rounded())
        let b = Int((color.blue * 255.0).rounded())
        return String(format: "rgba(%d,%d,%d,%.3f)", r, g, b, color.alpha)
    }

    private static func labelTextExpression() -> [Any] {
        ["coalesce", ["get", "name:ru"], ["get", "name"], ["get", "name:en"]]
    }

    private static func effectiveMinZoom(_ target: Double?, floor: Double?) -> Double? {
        switch (target, floor) {
        case (let t?, let f?): return max(t, f)
        case (let t?, nil): return t
        case (nil, let f?): return f
        case (nil, nil): return nil
        }
    }

    private static func vectorLayer(
        _ id: String,
        _ type: String,
        sourceId: String,
        sourceLayer: String,
        paint: [String: Any],
        layout: [String: Any]? = nil,
        filter: [Any]? = nil,
        minZoom: Double? = nil,
        maxZoom: Double? = nil,
        visible: Bool = true
    ) -> [String: Any] {
        var dict: [String: Any] = [
            "id": id,
            "type": type,
            "source": sourceId,
            "source-layer": sourceLayer,
            "paint": paint,
        ]
        var resolvedLayout = layout ?? [:]
        if !visible {
            resolvedLayout["visibility"] = "none"
        }
        if !resolvedLayout.isEmpty {
            dict["layout"] = resolvedLayout
        }
        if let minZoom {
            dict["minzoom"] = minZoom
        }
        if let maxZoom {
            dict["maxzoom"] = maxZoom
        }
        if let filter {
            dict["filter"] = filter
        }
        return dict
    }

    private static func makeRegionalMaskSource(packBBox: RegionPackCatalogBBox) -> [String: Any] {
        let ring: [[Double]] = [
            [packBBox.minLon, packBBox.minLat],
            [packBBox.maxLon, packBBox.minLat],
            [packBBox.maxLon, packBBox.maxLat],
            [packBBox.minLon, packBBox.maxLat],
            [packBBox.minLon, packBBox.minLat],
        ]
        return [
            "type": "geojson",
            "data": [
                "type": "Feature",
                "geometry": [
                    "type": "Polygon",
                    "coordinates": [ring],
                ],
            ],
        ]
    }

    // MARK: - 1. World Overview Layers (z0..z6, no maxzoom cap for overzoom outside packBBox)

    private static func makeOverviewLayers(m: TvMapFogTokens) -> [[String: Any]] {
        // INVARIANT: no maxzoom cap on overview layers so MapLibre overzooms z6 everywhere outside a downloaded regional pack.
        let landcoverColor: [Any] = [
            "match", ["get", "class"],
            "wood", m.forest.hex,
            "grass", m.grass.hex,
            "sand", m.sand.hex,
            m.ground.hex,
        ]
        let roadWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 2, 0.6, 6, 1.8, 10, 2.6]
        let placeTextSize: [Any] = ["interpolate", ["linear"], ["zoom"], 1, 10.0, 4, 12.0, 6, 14.0]
        let placeFilter: [Any] = ["match", ["get", "class"], ["country", "state", "city", "town"], true, false]
        return [
            vectorLayer("overview-landcover", "fill", sourceId: "overview", sourceLayer: "landcover", paint: [
                "fill-color": landcoverColor,
                "fill-opacity": 0.80,
            ]),
            vectorLayer("overview-landuse", "fill", sourceId: "overview", sourceLayer: "landuse", paint: [
                "fill-color": m.landuseResidential.hex,
                "fill-opacity": 0.65,
            ]),
            vectorLayer(
                "overview-parks",
                "fill",
                sourceId: "overview",
                sourceLayer: "park",
                paint: ["fill-color": m.park.hex, "fill-opacity": 0.85],
                filter: ["all", ["==", ["geometry-type"], "Polygon"], ["!=", ["get", "class"], "protected_area"]]
            ),
            vectorLayer("overview-water", "fill", sourceId: "overview", sourceLayer: "water", paint: [
                "fill-color": m.water.hex,
            ]),
            vectorLayer("overview-waterways", "line", sourceId: "overview", sourceLayer: "waterway", paint: [
                "line-color": m.waterStroke.hex,
                "line-width": 1.0,
            ]),
            vectorLayer("overview-boundaries", "line", sourceId: "overview", sourceLayer: "boundary", paint: [
                "line-color": m.roadCasing.hex,
                "line-width": 1.0,
                "line-dasharray": [4, 3],
            ]),
            vectorLayer(
                "overview-roads",
                "line",
                sourceId: "overview",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadMotorway.hex, "line-width": roadWidth],
                layout: ["line-cap": "round", "line-join": "round"]
            ),
            vectorLayer(
                "overview-places",
                "symbol",
                sourceId: "overview",
                sourceLayer: "place",
                paint: [
                    "text-color": m.labelPrimary.hex,
                    "text-halo-color": cssColor(m.labelHalo),
                    "text-halo-width": 1.6,
                ],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": placeTextSize,
                    "text-letter-spacing": 0.04,
                    "text-max-width": 8,
                    "text-padding": 10,
                ],
                filter: placeFilter
            ),
        ]
    }

    // MARK: - 2. Landscape & Water Layers

    private static func makeLandscapeAndWaterLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let residentialFilter: [Any] = [
            "match", ["get", "class"],
            ["residential", "suburb", "quarter", "neighbourhood"], true,
            false,
        ]
        let industrialFilter: [Any] = [
            "match", ["get", "class"],
            ["industrial", "commercial", "retail", "railway", "garages"], true,
            false,
        ]
        let parkLanduseFilter: [Any] = [
            "match", ["get", "class"],
            ["park", "recreation_ground", "cemetery", "pitch", "stadium", "playground"], true,
            false,
        ]
        let grassFilter: [Any] = [
            "any",
            ["==", ["get", "class"], "grass"],
            ["match", ["get", "subclass"], ["grass", "meadow", "park", "garden", "recreation_ground", "village_green"], true, false],
        ]
        let sandFilter: [Any] = [
            "any",
            ["==", ["get", "class"], "sand"],
            ["match", ["get", "subclass"], ["sand", "beach"], true, false],
        ]
        let woodFilter: [Any] = [
            "any",
            ["==", ["get", "class"], "wood"],
            ["match", ["get", "subclass"], ["wood", "forest"], true, false],
        ]
        let waterwayWidth: [Any] = [
            "interpolate", ["linear"], ["zoom"],
            9, ["match", ["get", "class"], "river", 1.2, "canal", 0.9, 0.5],
            14, ["match", ["get", "class"], "river", 3.2, "canal", 2.2, 1.1],
            17, ["match", ["get", "class"], "river", 5.5, "canal", 3.8, 1.8],
        ]
        let waterStrokeWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 8, 0.8, 14, 1.1, 17, 1.3]

        return [
            vectorLayer(
                "landuse-residential",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landuse",
                paint: ["fill-color": m.landuseResidential.hex, "fill-opacity": 0.85],
                filter: residentialFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landuse-industrial",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landuse",
                paint: ["fill-color": m.landuseIndustrial.hex, "fill-opacity": 0.80],
                filter: industrialFilter,
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landuse-park",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landuse",
                paint: ["fill-color": m.park.hex, "fill-opacity": 0.78],
                filter: parkLanduseFilter,
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landcover-grass",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: ["fill-color": m.grass.hex, "fill-opacity": 0.88],
                filter: grassFilter,
                minZoom: effectiveMinZoom(9.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landcover-sand",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: ["fill-color": m.sand.hex, "fill-opacity": 0.90],
                filter: sandFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "parks",
                "fill",
                sourceId: "basemap",
                sourceLayer: "park",
                paint: ["fill-color": m.park.hex, "fill-opacity": 0.88],
                filter: [
                    "all",
                    ["==", ["geometry-type"], "Polygon"],
                    ["!=", ["get", "class"], "protected_area"],
                    ["!=", ["get", "class"], "historic"],
                ],
                minZoom: effectiveMinZoom(7.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landcover-wood",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: ["fill-color": m.forest.hex, "fill-opacity": 0.92],
                filter: woodFilter,
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "waterways",
                "line",
                sourceId: "basemap",
                sourceLayer: "waterway",
                paint: ["line-color": m.waterStroke.hex, "line-width": waterwayWidth],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: ["!=", ["get", "brunnel"], "tunnel"],
                minZoom: effectiveMinZoom(9.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "waterways-tunnel",
                "line",
                sourceId: "basemap",
                sourceLayer: "waterway",
                paint: [
                    "line-color": m.waterStroke.hex,
                    "line-opacity": 0.35,
                    "line-width": 1.0,
                    "line-dasharray": [3, 3],
                ],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: ["==", ["get", "brunnel"], "tunnel"],
                minZoom: effectiveMinZoom(13.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "water",
                "fill",
                sourceId: "basemap",
                sourceLayer: "water",
                paint: ["fill-color": m.water.hex],
                minZoom: effectiveMinZoom(7.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "water-stroke",
                "line",
                sourceId: "basemap",
                sourceLayer: "water",
                paint: ["line-color": m.waterStroke.hex, "line-width": waterStrokeWidth],
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 3. Architectural 2D + 3D Buildings

    private static func makeBuildingLayers(
        m: TvMapFogTokens,
        relief: Bool,
        buildingsVisible: Bool,
        floorMinZoom: Double?
    ) -> [[String: Any]] {
        let visible = buildingsVisible || relief
        let opacity2d: [Any] = ["interpolate", ["linear"], ["zoom"], 13.0, 0.55, 14.2, 0.88]
        let baseHeight: [Any] = ["coalesce", ["get", "render_min_height"], 0]
        let rawHeight: [Any] = ["coalesce", ["get", "render_height"], 6]
        let extrusionHeight: Any = relief ? (["*", rawHeight, 1.35] as [Any]) : rawHeight
        let opacity3d: [Any] = ["interpolate", ["linear"], ["zoom"], 14.5, 0.0, 15.2, relief ? 0.90 : 0.84]
        return [
            vectorLayer(
                "buildings-2d",
                "fill",
                sourceId: "basemap",
                sourceLayer: "building",
                paint: [
                    "fill-color": m.building.hex,
                    "fill-outline-color": cssColor(m.buildingOutline),
                    "fill-opacity": opacity2d,
                ],
                minZoom: effectiveMinZoom(13.0, floor: floorMinZoom),
                visible: visible
            ),
            vectorLayer(
                "buildings-3d",
                "fill-extrusion",
                sourceId: "basemap",
                sourceLayer: "building",
                paint: [
                    "fill-extrusion-color": m.building.hex,
                    "fill-extrusion-vertical-gradient": true,
                    "fill-extrusion-base": baseHeight,
                    "fill-extrusion-height": extrusionHeight,
                    "fill-extrusion-opacity": opacity3d,
                ],
                filter: ["!=", ["get", "hide_3d"], true],
                minZoom: effectiveMinZoom(14.5, floor: floorMinZoom),
                visible: visible
            ),
        ]
    }

    // MARK: - 4. Tunnels, Rail & Footpaths

    private static func makeTunnelRailAndPathLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let tunnelFilter: [Any] = [
            "all",
            ["==", ["get", "brunnel"], "tunnel"],
            ["!=", ["get", "subclass"], "subway"],
            ["!=", ["get", "indoor"], 1],
            ["match", ["get", "class"], ["motorway", "trunk", "primary", "secondary", "tertiary", "minor", "residential"], true, false],
        ]
        let railFilter: [Any] = [
            "all",
            ["!=", ["get", "brunnel"], "tunnel"],
            ["!=", ["get", "subclass"], "subway"],
            ["any", ["==", ["get", "class"], "rail"], ["==", ["get", "subclass"], "tram"]],
        ]
        let pathFilter: [Any] = [
            "all",
            ["!=", ["get", "brunnel"], "bridge"],
            ["!=", ["get", "brunnel"], "tunnel"],
            ["!=", ["get", "indoor"], 1],
            ["==", ["get", "class"], "path"],
            ["match", ["get", "subclass"], ["footway", "pedestrian", "path", "steps"], true, false],
            ["!=", ["get", "bicycle"], "designated"],
        ]
        let tunnelCasingWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 12, 3.0, 14, 5.8, 16, 10.5, 18, 16.5]
        let tunnelFillWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 12, 1.8, 14, 4.2, 16, 8.2, 18, 13.5]
        let railBaseWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 11, 0.7, 14, 1.2, 16, 1.8, 18, 2.4]
        let railDashWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 12.5, 2.0, 14, 2.6, 16, 3.8, 18, 5.0]
        let pathWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 14, 0.9, 16, 1.5, 18, 2.2]

        return [
            vectorLayer(
                "tunnel-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.roadCasing.hex,
                    "line-opacity": 0.42,
                    "line-dasharray": [3, 3],
                    "line-width": tunnelCasingWidth,
                ],
                layout: ["line-cap": "butt", "line-join": "round"],
                filter: tunnelFilter,
                minZoom: effectiveMinZoom(12.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "tunnel-fill",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.roadFill.hex,
                    "line-opacity": 0.42,
                    "line-width": tunnelFillWidth,
                ],
                layout: ["line-cap": "butt", "line-join": "round"],
                filter: tunnelFilter,
                minZoom: effectiveMinZoom(12.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "rail-base",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.rail.hex, "line-width": railBaseWidth],
                filter: railFilter,
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "rail-dashes",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.rail.hex,
                    "line-opacity": 0.75,
                    "line-dasharray": [1.5, 5.5],
                    "line-width": railDashWidth,
                ],
                filter: railFilter,
                minZoom: effectiveMinZoom(12.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "path-line",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.path.hex,
                    "line-opacity": 0.85,
                    "line-dasharray": [2, 2.2],
                    "line-width": pathWidth,
                ],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: pathFilter,
                minZoom: effectiveMinZoom(14.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 5. Surface 6-Tier Road Hierarchy (Excludes Subways, Indoor, Bridges & Tunnels)

    private static func surfaceRoadFilter(classes: [String]) -> [Any] {
        [
            "all",
            ["!=", ["get", "brunnel"], "bridge"],
            ["!=", ["get", "brunnel"], "tunnel"],
            ["!=", ["get", "subclass"], "subway"],
            ["!=", ["get", "indoor"], 1],
            ["match", ["get", "class"], classes, true, false],
        ]
    }

    private static func makeSurfaceRoadLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let roundLayout: [String: Any] = ["line-cap": "round", "line-join": "round"]
        let serviceFilter = surfaceRoadFilter(classes: ["service", "track"])
        let minorFilter = surfaceRoadFilter(classes: ["minor", "residential"])
        let secondaryFilter = surfaceRoadFilter(classes: ["secondary", "tertiary"])
        let primaryFilter = surfaceRoadFilter(classes: ["primary"])
        let motorwayFilter = surfaceRoadFilter(classes: ["motorway", "trunk"])

        let serviceWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 14.5, 1.2, 16, 2.2, 18, 4.2]
        let minorCasingWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 13.5, 2.4, 14, 2.8, 16, 5.4, 18, 8.8]
        let minorCasingOpacity: [Any] = ["interpolate", ["linear"], ["zoom"], 13.5, 0.0, 14.2, 1.0]
        let minorWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 12.5, 1.0, 14, 1.8, 16, 4.4, 18, 7.8]
        let minorOpacity: [Any] = ["interpolate", ["linear"], ["zoom"], 12.5, 0.0, 13.5, 1.0]

        let secondaryCasingWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 10, 1.8, 12, 3.0, 14, 4.8, 16, 8.2, 18, 12.4]
        let secondaryWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 10, 0.8, 12, 1.6, 14, 3.4, 16, 6.8, 18, 11.0]

        let primaryCasingWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 8, 1.8, 10, 2.6, 12, 4.2, 14, 6.6, 16, 11.0, 18, 16.3]
        let primaryWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 8, 0.8, 10, 1.2, 12, 2.4, 14, 4.8, 16, 9.2, 18, 14.5]

        let motorwayCasingWidth: [Any] = [
            "interpolate", ["linear"], ["zoom"],
            6, ["case", ["==", ["get", "ramp"], 1], 1.4, 2.2],
            10, ["case", ["==", ["get", "ramp"], 1], 2.4, 3.8],
            12, ["case", ["==", ["get", "ramp"], 1], 3.4, 5.2],
            14, ["case", ["==", ["get", "ramp"], 1], 5.2, 8.0],
            16, ["case", ["==", ["get", "ramp"], 1], 8.6, 13.5],
            18, ["case", ["==", ["get", "ramp"], 1], 13.0, 20.0],
        ]
        let motorwayWidth: [Any] = [
            "interpolate", ["linear"], ["zoom"],
            6, ["case", ["==", ["get", "ramp"], 1], 0.6, 1.0],
            10, ["case", ["==", ["get", "ramp"], 1], 1.1, 1.8],
            12, ["case", ["==", ["get", "ramp"], 1], 2.0, 3.2],
            14, ["case", ["==", ["get", "ramp"], 1], 3.8, 6.0],
            16, ["case", ["==", ["get", "ramp"], 1], 6.8, 11.5],
            18, ["case", ["==", ["get", "ramp"], 1], 11.0, 18.0],
        ]

        return [
            vectorLayer(
                "road-service",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": rgbHex(m.roadService),
                    "line-opacity": min(m.roadService.alpha, 0.72),
                    "line-width": serviceWidth,
                ],
                layout: roundLayout,
                filter: serviceFilter,
                minZoom: effectiveMinZoom(14.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "roads-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.roadMinorCasing.hex,
                    "line-opacity": minorCasingOpacity,
                    "line-width": minorCasingWidth,
                ],
                layout: roundLayout,
                filter: minorFilter,
                minZoom: effectiveMinZoom(13.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "roads",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.roadMinor.hex,
                    "line-opacity": minorOpacity,
                    "line-width": minorWidth,
                ],
                layout: roundLayout,
                filter: minorFilter,
                minZoom: effectiveMinZoom(12.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-secondary-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadCasing.hex, "line-width": secondaryCasingWidth],
                layout: roundLayout,
                filter: secondaryFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-secondary",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadFill.hex, "line-width": secondaryWidth],
                layout: roundLayout,
                filter: secondaryFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-primary-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadPrimaryCasing.hex, "line-width": primaryCasingWidth],
                layout: roundLayout,
                filter: primaryFilter,
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-primary",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadPrimary.hex, "line-width": primaryWidth],
                layout: roundLayout,
                filter: primaryFilter,
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-motorway-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadMotorwayCasing.hex, "line-width": motorwayCasingWidth],
                layout: roundLayout,
                filter: motorwayFilter,
                minZoom: effectiveMinZoom(6.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-motorway",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.roadMotorway.hex, "line-width": motorwayWidth],
                layout: roundLayout,
                filter: motorwayFilter,
                minZoom: effectiveMinZoom(6.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 6. Cycleways (OpenMapTiles subclass/bicycle Filter) & Bridges Above Water

    private static func makeCyclewayAndBridgeLayers(
        m: TvMapFogTokens,
        isHorizon: Bool,
        cyclewaysVisible: Bool,
        floorMinZoom: Double?
    ) -> [[String: Any]] {
        let cyclewayFilter: [Any] = [
            "all",
            ["!=", ["get", "brunnel"], "tunnel"],
            ["!=", ["get", "indoor"], 1],
            ["any", ["==", ["get", "subclass"], "cycleway"], ["==", ["get", "bicycle"], "designated"]],
        ]
        let cyclewayCasingWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 11.5, 2.6, 14, 3.4, 16, 4.4, 18, 5.4]
        let cyclewayWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 11.5, 1.4, 14, 2.0, 16, 2.8, 18, 3.6]
        let cyclewayDash: [Double] = isHorizon ? [5.0, 2.5] : [4.0, 3.0]

        let bridgeFilter: [Any] = [
            "all",
            ["==", ["get", "brunnel"], "bridge"],
            ["!=", ["get", "subclass"], "subway"],
            ["!=", ["get", "indoor"], 1],
            ["match", ["get", "class"], ["motorway", "trunk", "primary", "secondary", "tertiary", "minor", "residential", "service"], true, false],
        ]
        let bridgeCasingWidth: [Any] = [
            "interpolate", ["linear"], ["zoom"],
            10, ["match", ["get", "class"], ["motorway", "trunk"], 4.8, "primary", 3.8, ["secondary", "tertiary"], 2.8, 1.8],
            12, ["match", ["get", "class"], ["motorway", "trunk"], 6.2, "primary", 5.0, ["secondary", "tertiary"], 4.0, 2.6],
            14, ["match", ["get", "class"], ["motorway", "trunk"], 9.0, "primary", 7.4, ["secondary", "tertiary"], 5.8, 4.0],
            16, ["match", ["get", "class"], ["motorway", "trunk"], 14.5, "primary", 11.8, ["secondary", "tertiary"], 9.4, 6.6],
            18, ["match", ["get", "class"], ["motorway", "trunk"], 21.0, "primary", 17.1, ["secondary", "tertiary"], 13.6, 10.0],
        ]
        let bridgeFillColor: [Any] = [
            "match", ["get", "class"],
            ["motorway", "trunk"], m.roadMotorway.hex,
            "primary", m.roadPrimary.hex,
            ["secondary", "tertiary"], m.roadFill.hex,
            m.roadMinor.hex,
        ]
        let bridgeFillWidth: [Any] = [
            "interpolate", ["linear"], ["zoom"],
            10, ["match", ["get", "class"], ["motorway", "trunk"], 1.8, "primary", 1.2, ["secondary", "tertiary"], 0.8, 0.5],
            12, ["match", ["get", "class"], ["motorway", "trunk"], 3.2, "primary", 2.4, ["secondary", "tertiary"], 1.6, 1.0],
            14, ["match", ["get", "class"], ["motorway", "trunk"], 6.0, "primary", 4.8, ["secondary", "tertiary"], 3.4, 1.8],
            16, ["match", ["get", "class"], ["motorway", "trunk"], 11.5, "primary", 9.2, ["secondary", "tertiary"], 6.8, 4.4],
            18, ["match", ["get", "class"], ["motorway", "trunk"], 18.0, "primary", 14.5, ["secondary", "tertiary"], 11.0, 7.8],
        ]

        return [
            vectorLayer(
                "cycleways-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.ground.hex,
                    "line-opacity": 0.60,
                    "line-width": cyclewayCasingWidth,
                ],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: cyclewayFilter,
                minZoom: effectiveMinZoom(11.5, floor: floorMinZoom),
                visible: cyclewaysVisible
            ),
            vectorLayer(
                "cycleways",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": m.cycleway.hex,
                    "line-width": cyclewayWidth,
                    "line-dasharray": cyclewayDash,
                ],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: cyclewayFilter,
                minZoom: effectiveMinZoom(11.5, floor: floorMinZoom),
                visible: cyclewaysVisible
            ),
            vectorLayer(
                "bridge-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": m.bridgeCasing.hex, "line-width": bridgeCasingWidth],
                layout: ["line-cap": "butt", "line-join": "round"],
                filter: bridgeFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "bridge-fill",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": bridgeFillColor, "line-width": bridgeFillWidth],
                layout: ["line-cap": "butt", "line-join": "round"],
                filter: bridgeFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 7. Offline Cyrillic Labels Below Fog (Bloom When Unlocked)

    private static func makeUnderFogLabelLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let halo = cssColor(m.labelHalo)
        let waterLineSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11, 10.5, 15, 13.0]
        let waterPointSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11.5, 10.5, 15, 13.0]
        let parkSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11.5, 10.5, 15, 13.0]
        let minorSize: [Any] = ["interpolate", ["linear"], ["zoom"], 15, 10.0, 17, 11.5]
        let secondarySize: [Any] = ["interpolate", ["linear"], ["zoom"], 13.5, 10.0, 16, 12.0]
        let primarySize: [Any] = ["interpolate", ["linear"], ["zoom"], 12, 10.5, 16, 13.0]

        return [
            vectorLayer(
                "water-name-line",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "waterway",
                paint: ["text-color": m.labelWater.hex, "text-halo-color": halo, "text-halo-width": 1.6],
                layout: [
                    "symbol-placement": "line",
                    "symbol-spacing": 380,
                    "text-field": labelTextExpression(),
                    "text-font": [fontItalic],
                    "text-size": waterLineSize,
                    "text-letter-spacing": 0.08,
                    "text-max-angle": 30,
                ],
                filter: ["all", ["==", ["geometry-type"], "LineString"], ["!=", ["get", "brunnel"], "tunnel"]],
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "water-name-point",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "water_name",
                paint: ["text-color": m.labelWater.hex, "text-halo-color": halo, "text-halo-width": 1.6],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontItalic],
                    "text-size": waterPointSize,
                    "text-letter-spacing": 0.06,
                    "text-max-width": 7,
                    "text-padding": 10,
                ],
                minZoom: effectiveMinZoom(11.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "park-label",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "park",
                paint: ["text-color": m.labelPark.hex, "text-halo-color": halo, "text-halo-width": 1.6],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": parkSize,
                    "text-letter-spacing": 0.03,
                    "text-max-width": 7,
                    "text-padding": 12,
                ],
                filter: [
                    "all",
                    ["==", ["geometry-type"], "Point"],
                    ["!=", ["get", "class"], "protected_area"],
                    ["!=", ["get", "class"], "historic"],
                ],
                minZoom: effectiveMinZoom(11.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-label-minor",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "transportation_name",
                paint: ["text-color": m.labelSecondary.hex, "text-halo-color": halo, "text-halo-width": 1.5],
                layout: [
                    "symbol-placement": "line",
                    "symbol-spacing": 280,
                    "text-field": labelTextExpression(),
                    "text-font": [fontRegular],
                    "text-size": minorSize,
                    "text-max-angle": 28,
                    "text-padding": 5,
                ],
                filter: ["match", ["get", "class"], ["minor", "residential"], true, false],
                minZoom: effectiveMinZoom(15.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-label-secondary",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "transportation_name",
                paint: ["text-color": m.labelPrimary.hex, "text-halo-color": halo, "text-halo-width": 1.6],
                layout: [
                    "symbol-placement": "line",
                    "symbol-spacing": 300,
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": secondarySize,
                    "text-letter-spacing": 0.01,
                    "text-max-angle": 30,
                    "text-padding": 6,
                ],
                filter: ["match", ["get", "class"], ["secondary", "tertiary"], true, false],
                minZoom: effectiveMinZoom(13.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-label-primary",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "transportation_name",
                paint: ["text-color": m.labelPrimary.hex, "text-halo-color": halo, "text-halo-width": 1.8],
                layout: [
                    "symbol-placement": "line",
                    "symbol-spacing": 340,
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": primarySize,
                    "text-letter-spacing": 0.02,
                    "text-max-angle": 30,
                    "text-padding": 6,
                ],
                filter: ["match", ["get", "class"], ["motorway", "trunk", "primary"], true, false],
                minZoom: effectiveMinZoom(12.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 8. Macro-Orientation Labels Above Fog (FogLayerZOrderPolicy inserts Fog below place-neighbourhood)

    private static func makeAboveFogLabelLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let halo = cssColor(m.labelHalo)
        let neighbourhoodSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11, 10.5, 14, 13.0]
        let citySize: [Any] = ["interpolate", ["linear"], ["zoom"], 5, 12.0, 10, 15.5, 13, 17.5]

        return [
            vectorLayer(
                "place-neighbourhood",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "place",
                paint: [
                    "text-color": m.labelSecondary.hex,
                    "text-opacity": 0.85,
                    "text-halo-color": halo,
                    "text-halo-width": 1.6,
                ],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-transform": "uppercase",
                    "text-size": neighbourhoodSize,
                    "text-letter-spacing": 0.10,
                    "text-max-width": 8,
                    "text-padding": 18,
                ],
                filter: ["match", ["get", "class"], ["suburb", "quarter", "neighbourhood"], true, false],
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom),
                maxZoom: 15.5
            ),
            vectorLayer(
                "place-city",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "place",
                paint: [
                    "text-color": m.labelPrimary.hex,
                    "text-halo-color": halo,
                    "text-halo-width": 1.8,
                ],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": citySize,
                    "text-letter-spacing": 0.04,
                    "text-max-width": 8,
                    "text-padding": 12,
                ],
                filter: ["match", ["get", "class"], ["city", "town", "village"], true, false],
                minZoom: effectiveMinZoom(5.0, floor: floorMinZoom),
                maxZoom: 13.5
            ),
        ]
    }
}
