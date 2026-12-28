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
        glyphsTemplate: String? = nil,
        demRelief: Cartography35DemReliefDescriptor? = nil,
        is3DMode: Bool = false
    ) throws -> String {
        let m = theme.mapFog
        let isSunlight = theme.mode == .sunlightHud
        let resolvedGlyphs = glyphsTemplate ?? bundledGlyphsURLTemplate()

        var sources: [String: Any] = [:]
        var layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": rgbHex(m.land)]]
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
                        "fill-color": rgbHex(m.land),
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

            layers.append(contentsOf: makeLandscapeLayers(m: m, isSunlight: isSunlight, floorMinZoom: floorMinZoom))
            if relief, !isSunlight, let demRelief {
                let demSources = makeDemReliefSources(demRelief: demRelief)
                for (key, value) in demSources {
                    sources[key] = value
                }
                layers.append(contentsOf: makeDemReliefLayers(m: m, contoursVisible: contoursVisible))
            }
            layers.append(contentsOf: makeWaterLayers(m: m, isSunlight: isSunlight, floorMinZoom: floorMinZoom))
            // INVARIANT: Canonical 3D Z-order — buildings-2d, all ground roads, cycleways, bridges, and building-shadow MUST sit strictly below buildings-3d so 2D lines never slice across 3D building roofs at pitch 50°.
            layers.append(makeGroundBuildingFootprintLayer(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeTunnelRailAndPathLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeSurfaceRoadLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeCyclewayAndBridgeLayers(
                m: m,
                isSunlight: isSunlight,
                cyclewaysVisible: cyclewaysVisible,
                floorMinZoom: floorMinZoom
            ))
            layers.append(contentsOf: makeElevated3DBuildingLayers(
                m: m,
                relief: relief,
                isSunlight: isSunlight,
                buildingsVisible: buildingsVisible,
                floorMinZoom: floorMinZoom
            ))
            layers.append(contentsOf: makeUnderFogLabelLayers(m: m, floorMinZoom: floorMinZoom))
            layers.append(contentsOf: makeAboveFogLabelLayers(m: m, floorMinZoom: floorMinZoom))
        }

        // INVARIANT: Unified 0.54 NW light intensity across 2D & 3D modes prevents cloud brightness shift on 2D<->3D toggle.
        let lightIntensity: Double = isSunlight ? 0.0 : 0.54
        let style: [String: Any] = [
            "version": 8,
            "glyphs": resolvedGlyphs,
            "light": [
                "anchor": "map",
                "color": rgbHex(m.lightSun),
                "intensity": lightIntensity,
                "position": [1.35, 315, 38] as [Any],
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
            "wood", rgbHex(m.forest),
            "grass", rgbHex(m.grass),
            "sand", rgbHex(m.sand),
            rgbHex(m.land),
        ]
        let roadWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 2, 0.6, 6, 1.8, 10, 2.6]
        let placeTextSize: [Any] = ["interpolate", ["linear"], ["zoom"], 1, 10.0, 4, 12.0, 6, 14.0]
        let placeFilter: [Any] = ["match", ["get", "class"], ["country", "state", "city", "town"], true, false]
        return [
            vectorLayer("overview-landcover", "fill", sourceId: "overview", sourceLayer: "landcover", paint: [
                "fill-color": landcoverColor,
                "fill-opacity": 0.82,
            ]),
            vectorLayer("overview-landuse", "fill", sourceId: "overview", sourceLayer: "landuse", paint: [
                "fill-color": rgbHex(m.landuseResidential),
                "fill-opacity": 0.65,
            ]),
            vectorLayer(
                "overview-parks",
                "fill",
                sourceId: "overview",
                sourceLayer: "park",
                paint: ["fill-color": rgbHex(m.park), "fill-opacity": 0.85],
                filter: ["all", ["==", ["geometry-type"], "Polygon"], ["!=", ["get", "class"], "protected_area"]]
            ),
            vectorLayer("overview-water", "fill", sourceId: "overview", sourceLayer: "water", paint: [
                "fill-color": rgbHex(m.water),
            ]),
            vectorLayer("overview-waterways", "line", sourceId: "overview", sourceLayer: "waterway", paint: [
                "line-color": rgbHex(m.waterStroke),
                "line-width": 1.0,
            ]),
            vectorLayer("overview-boundaries", "line", sourceId: "overview", sourceLayer: "boundary", paint: [
                "line-color": rgbHex(m.roadCasing),
                "line-width": 1.0,
                "line-dasharray": [4, 3],
            ]),
            vectorLayer(
                "overview-roads",
                "line",
                sourceId: "overview",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.roadMotorwayCasing), "line-width": roadWidth],
                layout: ["line-cap": "round", "line-join": "round"]
            ),
            vectorLayer(
                "overview-places",
                "symbol",
                sourceId: "overview",
                sourceLayer: "place",
                paint: [
                    "text-color": rgbHex(m.labelPrimary),
                    "text-halo-color": cssColor(m.labelHalo),
                    "text-halo-width": 1.8,
                    "text-halo-blur": 0.4,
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

    // MARK: - 2. Cartography 3.5 Botanical Landscape, 3D Maquette DEM Relief & Sunken Shoreline Water

    private static func makeLandscapeLayers(
        m: TvMapFogTokens,
        isSunlight: Bool,
        floorMinZoom: Double?
    ) -> [[String: Any]] {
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
            ["park", "recreation_ground", "cemetery", "pitch", "stadium", "playground", "leisure"], true,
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
        let parkPolygonFilter: [Any] = [
            "all",
            ["==", ["geometry-type"], "Polygon"],
            ["!=", ["get", "class"], "protected_area"],
            ["!=", ["get", "class"], "historic"],
        ]
        let woodFilter: [Any] = [
            "any",
            ["==", ["get", "class"], "wood"],
            ["match", ["get", "subclass"], ["wood", "forest"], true, false],
        ]
        let residentialOpacity: [Any] = ["interpolate", ["linear"], ["zoom"], 10.5, 0.0, 12.0, 0.78]
        let industrialOpacity: [Any] = ["interpolate", ["linear"], ["zoom"], 11.0, 0.0, 12.5, 0.74]

        return [
            vectorLayer(
                "landuse-residential",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landuse",
                paint: ["fill-color": rgbHex(m.landuseResidential), "fill-opacity": residentialOpacity],
                filter: residentialFilter,
                minZoom: effectiveMinZoom(10.5, floor: floorMinZoom)
            ),
            vectorLayer(
                "landuse-industrial",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landuse",
                paint: ["fill-color": rgbHex(m.landuseIndustrial), "fill-opacity": industrialOpacity],
                filter: industrialFilter,
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landuse-park",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landuse",
                paint: ["fill-color": rgbHex(m.park), "fill-opacity": 0.80],
                filter: parkLanduseFilter,
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landcover-grass",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: ["fill-color": rgbHex(m.grass), "fill-opacity": 0.88],
                filter: grassFilter,
                minZoom: effectiveMinZoom(9.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landcover-sand",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: ["fill-color": rgbHex(m.sand), "fill-opacity": 0.90],
                filter: sandFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "parks",
                "fill",
                sourceId: "basemap",
                sourceLayer: "park",
                paint: ["fill-color": rgbHex(m.park), "fill-opacity": 0.90],
                filter: parkPolygonFilter,
                minZoom: effectiveMinZoom(7.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "landcover-wood",
                "fill",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: ["fill-color": rgbHex(m.forest), "fill-opacity": 0.92],
                filter: woodFilter,
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "forest-outline",
                "line",
                sourceId: "basemap",
                sourceLayer: "landcover",
                paint: [
                    "line-color": rgbHex(m.forestOutline),
                    "line-opacity": isSunlight ? 0.0 : m.forestOutline.alpha,
                    "line-width": 0.85,
                ],
                filter: woodFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom),
                visible: !isSunlight && m.forestOutline.alpha > 0.0
            ),
            vectorLayer(
                "park-stipple",
                "fill",
                sourceId: "basemap",
                sourceLayer: "park",
                paint: [
                    "fill-pattern": Cartography35PatternAtlas.botanicalStippleImageId,
                    "fill-opacity": isSunlight ? 0.0 : 0.85,
                ],
                filter: parkPolygonFilter,
                minZoom: effectiveMinZoom(12.0, floor: floorMinZoom),
                visible: !isSunlight
            ),
        ]
    }

    private static func makeDemReliefSources(demRelief: Cartography35DemReliefDescriptor) -> [String: Any] {
        let b = demRelief.bbox
        return [
            Cartography35DemReliefCache.hillshadeSourceId: [
                "type": "image",
                "url": demRelief.hillshadeImageURL.absoluteString,
                "coordinates": [
                    [b.minLon, b.maxLat],
                    [b.maxLon, b.maxLat],
                    [b.maxLon, b.minLat],
                    [b.minLon, b.minLat],
                ],
            ],
            Cartography35DemReliefCache.terracesSourceId: [
                "type": "geojson",
                "data": demRelief.terracesGeoJsonURL.absoluteString,
            ],
            Cartography35DemReliefCache.contoursSourceId: [
                "type": "geojson",
                "data": demRelief.contoursGeoJsonURL.absoluteString,
            ],
        ]
    }

    private static func makeDemReliefLayers(
        m: TvMapFogTokens,
        contoursVisible: Bool
    ) -> [[String: Any]] {
        let terraceOpacity: [Any] = [
            "interpolate", ["linear"], ["zoom"],
            10.5, 0.0,
            11.5, 0.34,
            14.5, 0.24,
            15.5, 0.0,
        ]
        let contourWidth: [Any] = ["case", ["==", ["get", "major"], 1], 1.15, 0.65]
        let contourOpacity: [Any] = ["case", ["==", ["get", "major"], 1], 0.52, 0.28]
        let contourLabelText: [Any] = ["concat", ["to-string", ["get", "ele"]], " м"]

        var contoursLineLayout: [String: Any] = ["line-cap": "round", "line-join": "round"]
        var contoursLabelLayout: [String: Any] = [
            "symbol-placement": "line",
            "symbol-spacing": 320,
            "text-field": contourLabelText,
            "text-font": [fontRegular],
            "text-size": 10.0,
            "text-max-angle": 30,
        ]
        if !contoursVisible {
            contoursLineLayout["visibility"] = "none"
            contoursLabelLayout["visibility"] = "none"
        }

        return [
            [
                "id": Cartography35DemReliefCache.hillshadeLayerId,
                "type": "raster",
                "source": Cartography35DemReliefCache.hillshadeSourceId,
                "paint": [
                    "raster-opacity": 0.88,
                    "raster-opacity-transition": ["duration": 240, "delay": 0],
                    "raster-resampling": "linear",
                ],
            ],
            [
                "id": Cartography35DemReliefCache.terracesLayerId,
                "type": "fill-extrusion",
                "source": Cartography35DemReliefCache.terracesSourceId,
                "minzoom": 10.5,
                "maxzoom": 15.6,
                "paint": [
                    "fill-extrusion-color": rgbHex(m.reliefTerrace),
                    "fill-extrusion-base": ["get", "base_m"] as [Any],
                    "fill-extrusion-height": ["get", "height_m"] as [Any],
                    "fill-extrusion-vertical-gradient": true,
                    "fill-extrusion-opacity": terraceOpacity,
                    "fill-extrusion-opacity-transition": ["duration": 240, "delay": 0],
                ],
            ],
            [
                "id": Cartography35DemReliefCache.contoursLineLayerId,
                "type": "line",
                "source": Cartography35DemReliefCache.contoursSourceId,
                "minzoom": 11.0,
                "layout": contoursLineLayout,
                "paint": [
                    "line-color": rgbHex(m.contour),
                    "line-width": contourWidth,
                    "line-opacity": contourOpacity,
                    "line-opacity-transition": ["duration": 240, "delay": 0],
                ],
            ],
            [
                "id": Cartography35DemReliefCache.contoursLabelLayerId,
                "type": "symbol",
                "source": Cartography35DemReliefCache.contoursSourceId,
                "minzoom": 12.5,
                "filter": ["==", ["get", "major"], 1] as [Any],
                "layout": contoursLabelLayout,
                "paint": [
                    "text-color": rgbHex(m.contour),
                    "text-opacity": 0.82,
                    "text-opacity-transition": ["duration": 240, "delay": 0],
                    "text-halo-color": cssColor(m.labelHalo),
                    "text-halo-width": 1.4,
                    "text-halo-blur": 0.3,
                ],
            ],
        ]
    }

    private static func makeWaterLayers(
        m: TvMapFogTokens,
        isSunlight: Bool,
        floorMinZoom: Double?
    ) -> [[String: Any]] {
        let waterwayWidth: [Any] = [
            "interpolate", ["exponential", 1.5], ["zoom"],
            9, ["match", ["get", "class"], "river", 1.2, "canal", 0.9, 0.5],
            14, ["match", ["get", "class"], "river", 3.4, "canal", 2.3, 1.1],
            17, ["match", ["get", "class"], "river", 6.0, "canal", 4.0, 1.9],
        ]
        let shallowRimWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 12, 2.5, 16, 5.5]
        let innerGlowWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 10, 3.0, 16, 7.5]
        let innerGlowBlur: [Any] = ["interpolate", ["linear"], ["zoom"], 10, 2.2, 16, 5.0]
        let waterStrokeWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 8, 0.9, 14, 1.0, 17, 1.25]

        return [
            vectorLayer(
                "waterways",
                "line",
                sourceId: "basemap",
                sourceLayer: "waterway",
                paint: ["line-color": rgbHex(m.waterStroke), "line-width": waterwayWidth, "line-opacity": 0.92],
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
                    "line-color": rgbHex(m.waterStroke),
                    "line-opacity": 0.32,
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
                paint: ["fill-color": rgbHex(m.water)],
                minZoom: effectiveMinZoom(7.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "water-shallow-rim",
                "line",
                sourceId: "basemap",
                sourceLayer: "water",
                paint: [
                    "line-color": rgbHex(m.waterShallowRim),
                    "line-opacity": isSunlight ? 0.0 : m.waterShallowRim.alpha,
                    "line-width": shallowRimWidth,
                    "line-blur": 1.5,
                ],
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom),
                visible: !isSunlight && m.waterShallowRim.alpha > 0.0
            ),
            vectorLayer(
                "water-inner-glow",
                "line",
                sourceId: "basemap",
                sourceLayer: "water",
                paint: [
                    "line-color": rgbHex(m.waterDepthShadow),
                    "line-opacity": isSunlight ? 0.0 : m.waterDepthShadow.alpha,
                    "line-width": innerGlowWidth,
                    "line-blur": innerGlowBlur,
                ],
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom),
                visible: !isSunlight && m.waterDepthShadow.alpha > 0.0
            ),
            vectorLayer(
                "water-stroke",
                "line",
                sourceId: "basemap",
                sourceLayer: "water",
                paint: ["line-color": rgbHex(m.waterStroke), "line-width": waterStrokeWidth, "line-opacity": 0.90],
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 3. Sculpted 3-Tier 3D Buildings + Ground Shadows (Split Around Ground Roads)

    private static func makeGroundBuildingFootprintLayer(
        m: TvMapFogTokens,
        floorMinZoom: Double?
    ) -> [String: Any] {
        let opacity2d: [Any] = ["interpolate", ["linear"], ["zoom"], 13.0, 0.0, 13.8, 0.88, 15.0, 0.65]
        return vectorLayer(
            "buildings-2d",
            "fill",
            sourceId: "basemap",
            sourceLayer: "building",
            paint: [
                "fill-color": rgbHex(m.buildingMid),
                "fill-outline-color": cssColor(m.buildingOutline),
                "fill-opacity": opacity2d,
            ],
            minZoom: effectiveMinZoom(13.0, floor: floorMinZoom),
            visible: true
        )
    }

    private static func makeElevated3DBuildingLayers(
        m: TvMapFogTokens,
        relief: Bool,
        isSunlight: Bool,
        buildingsVisible: Bool,
        floorMinZoom: Double?
    ) -> [[String: Any]] {
        // INVARIANT: v2.2 — DEM Relief ("Рельеф и высоты") is 100% decoupled from 3D buildings and camera tilt.
        _ = relief
        let buildings3dVisible = buildingsVisible
        let baseHeight: [Any] = ["coalesce", ["get", "render_min_height"], 0]
        let rawHeight: [Any] = ["coalesce", ["get", "render_height"], 6]
        let clampedHeight: [Any] = ["min", rawHeight, 180]
        let buildingTierColor: [Any] = [
            "step",
            rawHeight,
            rgbHex(m.buildingLow),
            10.01, rgbHex(m.buildingMid),
            26.0, rgbHex(m.buildingHigh),
        ]
        let max3dOpacity: Double = isSunlight ? 0.72 : 0.86
        let opacity3d: [Any] = ["interpolate", ["linear"], ["zoom"], 13.8, 0.0, 14.8, max3dOpacity]
        return [
            vectorLayer(
                "building-shadow",
                "fill",
                sourceId: "basemap",
                sourceLayer: "building",
                paint: [
                    "fill-color": rgbHex(m.buildingShadow),
                    "fill-opacity": isSunlight ? 0.0 : m.buildingShadow.alpha,
                    "fill-translate": [2.2, 2.2] as [Any],
                    "fill-translate-anchor": "map",
                ],
                filter: ["!=", ["get", "hide_3d"], true],
                minZoom: effectiveMinZoom(14.0, floor: floorMinZoom),
                visible: buildings3dVisible && !isSunlight && m.buildingShadow.alpha > 0.0
            ),
            vectorLayer(
                "buildings-3d",
                "fill-extrusion",
                sourceId: "basemap",
                sourceLayer: "building",
                paint: [
                    "fill-extrusion-color": buildingTierColor,
                    "fill-extrusion-vertical-gradient": true,
                    "fill-extrusion-base": baseHeight,
                    "fill-extrusion-height": clampedHeight,
                    "fill-extrusion-opacity": opacity3d,
                ],
                filter: ["!=", ["get", "hide_3d"], true],
                minZoom: effectiveMinZoom(13.8, floor: floorMinZoom),
                visible: buildings3dVisible
            ),
        ]
    }

    // MARK: - 4. Tunnels, Rail & Park Footpaths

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
        let tunnelCasingWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 12, 3.0, 14, 5.8, 16, 10.5, 18, 16.5]
        let tunnelFillWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 12, 1.8, 14, 4.2, 16, 8.2, 18, 13.5]
        let railBaseWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 11, 0.7, 14, 1.2, 16, 1.8, 18, 2.4]
        let railDashWidth: [Any] = ["interpolate", ["linear"], ["zoom"], 12.5, 2.0, 14, 2.6, 16, 3.8, 18, 5.0]
        let pathWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 14, 0.9, 16, 1.5, 18, 2.2]

        return [
            vectorLayer(
                "tunnel-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": rgbHex(m.roadCasing),
                    "line-opacity": 0.38,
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
                    "line-color": rgbHex(m.roadMajor),
                    "line-opacity": 0.38,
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
                paint: ["line-color": rgbHex(m.rail), "line-width": railBaseWidth, "line-opacity": 0.85],
                filter: railFilter,
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "rail-dashes",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": rgbHex(m.rail),
                    "line-opacity": 0.72,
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
                    "line-color": rgbHex(m.path),
                    "line-opacity": 0.82,
                    "line-dasharray": [2.2, 2.2],
                    "line-width": pathWidth,
                ],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: pathFilter,
                minZoom: effectiveMinZoom(14.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 5. Laser-Etched Exponential 6-Tier Road Network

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

        let serviceWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 14.5, 1.2, 16, 2.2, 18, 4.2]
        let minorCasingWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 13.5, 2.4, 14, 2.9, 16, 5.6, 18, 9.0]
        let minorCasingOpacity: [Any] = ["interpolate", ["linear"], ["zoom"], 13.5, 0.0, 14.2, 1.0]
        let minorWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 12.5, 1.0, 14, 1.9, 16, 4.5, 18, 7.8]
        let minorOpacity: [Any] = ["interpolate", ["linear"], ["zoom"], 12.5, 0.0, 13.5, 1.0]

        let secondaryCasingWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 10, 1.8, 12, 3.0, 14, 5.0, 16, 8.4, 18, 12.8]
        let secondaryWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 10, 0.8, 12, 1.6, 14, 3.5, 16, 6.9, 18, 11.2]

        let primaryCasingWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 8, 1.8, 10, 2.6, 12, 4.4, 14, 6.8, 16, 11.4, 18, 16.8]
        let primaryWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 8, 0.8, 10, 1.2, 12, 2.5, 14, 4.9, 16, 9.4, 18, 14.8]

        let motorwayCasingWidth: [Any] = [
            "interpolate", ["exponential", 1.5], ["zoom"],
            6, ["case", ["==", ["get", "ramp"], 1], 1.4, 2.2],
            10, ["case", ["==", ["get", "ramp"], 1], 2.4, 3.8],
            12, ["case", ["==", ["get", "ramp"], 1], 3.4, 5.4],
            14, ["case", ["==", ["get", "ramp"], 1], 5.2, 8.4],
            16, ["case", ["==", ["get", "ramp"], 1], 8.6, 14.0],
            18, ["case", ["==", ["get", "ramp"], 1], 13.0, 20.8],
        ]
        let motorwayWidth: [Any] = [
            "interpolate", ["exponential", 1.5], ["zoom"],
            6, ["case", ["==", ["get", "ramp"], 1], 0.6, 1.0],
            10, ["case", ["==", ["get", "ramp"], 1], 1.1, 1.8],
            12, ["case", ["==", ["get", "ramp"], 1], 2.0, 3.4],
            14, ["case", ["==", ["get", "ramp"], 1], 3.8, 6.2],
            16, ["case", ["==", ["get", "ramp"], 1], 6.8, 11.8],
            18, ["case", ["==", ["get", "ramp"], 1], 11.0, 18.4],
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
                    "line-color": rgbHex(m.roadMinorCasing),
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
                    "line-color": rgbHex(m.roadMinor),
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
                paint: ["line-color": rgbHex(m.roadCasing), "line-width": secondaryCasingWidth],
                layout: roundLayout,
                filter: secondaryFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-secondary",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.roadMajor), "line-width": secondaryWidth],
                layout: roundLayout,
                filter: secondaryFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-primary-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.roadPrimaryCasing), "line-width": primaryCasingWidth],
                layout: roundLayout,
                filter: primaryFilter,
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-primary",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.roadPrimary), "line-width": primaryWidth],
                layout: roundLayout,
                filter: primaryFilter,
                minZoom: effectiveMinZoom(8.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-motorway-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.roadMotorwayCasing), "line-width": motorwayCasingWidth],
                layout: roundLayout,
                filter: motorwayFilter,
                minZoom: effectiveMinZoom(6.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-motorway",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.roadMotorway), "line-width": motorwayWidth],
                layout: roundLayout,
                filter: motorwayFilter,
                minZoom: effectiveMinZoom(6.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 6. Hero Cycleways (2.2 -> 4.0px Solid Emerald/Teal + Soft Casing) & Bridges Above Water

    private static func makeCyclewayAndBridgeLayers(
        m: TvMapFogTokens,
        isSunlight: Bool,
        cyclewaysVisible: Bool,
        floorMinZoom: Double?
    ) -> [[String: Any]] {
        let cyclewayFilter: [Any] = [
            "all",
            ["!=", ["get", "brunnel"], "tunnel"],
            ["!=", ["get", "subclass"], "subway"],
            ["!=", ["get", "indoor"], 1],
            ["any", ["==", ["get", "subclass"], "cycleway"], ["==", ["get", "bicycle"], "designated"]],
        ]
        let cyclewayCasingWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 11.5, 3.6, 14, 4.4, 16, 5.2, 18, 6.0]
        let cyclewayWidth: [Any] = ["interpolate", ["exponential", 1.5], ["zoom"], 11.5, 2.2, 14, 2.8, 16, 3.4, 18, 4.0]

        let bridgeFilter: [Any] = [
            "all",
            ["==", ["get", "brunnel"], "bridge"],
            ["!=", ["get", "subclass"], "subway"],
            ["!=", ["get", "indoor"], 1],
            ["match", ["get", "class"], ["motorway", "trunk", "primary", "secondary", "tertiary", "minor", "residential", "service"], true, false],
        ]
        let bridgeShadowWidth: [Any] = [
            "interpolate", ["exponential", 1.5], ["zoom"],
            10, ["match", ["get", "class"], ["motorway", "trunk"], 5.5, "primary", 4.4, ["secondary", "tertiary"], 3.2, 2.1],
            12, ["match", ["get", "class"], ["motorway", "trunk"], 7.4, "primary", 6.0, ["secondary", "tertiary"], 4.6, 3.0],
            14, ["match", ["get", "class"], ["motorway", "trunk"], 10.8, "primary", 8.8, ["secondary", "tertiary"], 6.9, 4.6],
            16, ["match", ["get", "class"], ["motorway", "trunk"], 17.2, "primary", 14.0, ["secondary", "tertiary"], 11.0, 7.8],
            18, ["match", ["get", "class"], ["motorway", "trunk"], 25.0, "primary", 20.2, ["secondary", "tertiary"], 16.1, 11.8],
        ]
        let bridgeCasingWidth: [Any] = [
            "interpolate", ["exponential", 1.5], ["zoom"],
            10, ["match", ["get", "class"], ["motorway", "trunk"], 4.8, "primary", 3.8, ["secondary", "tertiary"], 2.8, 1.8],
            12, ["match", ["get", "class"], ["motorway", "trunk"], 6.4, "primary", 5.2, ["secondary", "tertiary"], 4.0, 2.6],
            14, ["match", ["get", "class"], ["motorway", "trunk"], 9.4, "primary", 7.6, ["secondary", "tertiary"], 6.0, 4.0],
            16, ["match", ["get", "class"], ["motorway", "trunk"], 15.0, "primary", 12.2, ["secondary", "tertiary"], 9.6, 6.8],
            18, ["match", ["get", "class"], ["motorway", "trunk"], 21.8, "primary", 17.6, ["secondary", "tertiary"], 14.0, 10.2],
        ]
        let bridgeFillColor: [Any] = [
            "match", ["get", "class"],
            ["motorway", "trunk"], rgbHex(m.roadMotorway),
            "primary", rgbHex(m.roadPrimary),
            ["secondary", "tertiary"], rgbHex(m.roadMajor),
            rgbHex(m.roadMinor),
        ]
        let bridgeFillWidth: [Any] = [
            "interpolate", ["exponential", 1.5], ["zoom"],
            10, ["match", ["get", "class"], ["motorway", "trunk"], 1.8, "primary", 1.2, ["secondary", "tertiary"], 0.8, 0.5],
            12, ["match", ["get", "class"], ["motorway", "trunk"], 3.4, "primary", 2.5, ["secondary", "tertiary"], 1.6, 1.0],
            14, ["match", ["get", "class"], ["motorway", "trunk"], 6.2, "primary", 4.9, ["secondary", "tertiary"], 3.5, 1.9],
            16, ["match", ["get", "class"], ["motorway", "trunk"], 11.8, "primary", 9.4, ["secondary", "tertiary"], 6.9, 4.5],
            18, ["match", ["get", "class"], ["motorway", "trunk"], 18.4, "primary", 14.8, ["secondary", "tertiary"], 11.2, 7.8],
        ]

        return [
            vectorLayer(
                "cycleways-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": rgbHex(m.land),
                    "line-opacity": 0.68,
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
                    "line-color": rgbHex(m.cycleway),
                    "line-opacity": m.cycleway.alpha,
                    "line-width": cyclewayWidth,
                ],
                layout: ["line-cap": "round", "line-join": "round"],
                filter: cyclewayFilter,
                minZoom: effectiveMinZoom(11.5, floor: floorMinZoom),
                visible: cyclewaysVisible
            ),
            vectorLayer(
                "bridge-drop-shadow",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: [
                    "line-color": rgbHex(m.bridgeShadow),
                    "line-opacity": isSunlight ? 0.0 : m.bridgeShadow.alpha,
                    "line-width": bridgeShadowWidth,
                    "line-blur": 2.8,
                    "line-translate": [0.0, 2.2] as [Any],
                    "line-translate-anchor": "viewport",
                ],
                layout: ["line-cap": "butt", "line-join": "round"],
                filter: bridgeFilter,
                minZoom: effectiveMinZoom(10.0, floor: floorMinZoom),
                visible: !isSunlight && m.bridgeShadow.alpha > 0.0
            ),
            vectorLayer(
                "bridge-casing",
                "line",
                sourceId: "basemap",
                sourceLayer: "transportation",
                paint: ["line-color": rgbHex(m.bridgeCasing), "line-width": bridgeCasingWidth],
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

    // MARK: - 7. Anti-Slop Cyrillic Cartographic Typography Below Fog (100% Bundled Noto Sans PBF)

    private static func makeUnderFogLabelLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let halo = cssColor(m.labelHalo)
        let waterHalo = rgbHex(m.water)
        let waterLineSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11, 10.5, 15, 13.0]
        let waterPointSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11.5, 10.5, 15, 13.0]
        let parkSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11.5, 10.5, 15, 13.0]
        let transitSize: [Any] = ["interpolate", ["linear"], ["zoom"], 14, 10.0, 16, 11.5]
        let minorSize: [Any] = ["interpolate", ["linear"], ["zoom"], 15, 10.0, 17, 11.5]
        let secondarySize: [Any] = ["interpolate", ["linear"], ["zoom"], 13.5, 10.0, 16, 12.0]
        let primarySize: [Any] = ["interpolate", ["linear"], ["zoom"], 12, 10.5, 16, 13.0]

        return [
            vectorLayer(
                "water-name-line",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "waterway",
                paint: [
                    "text-color": rgbHex(m.labelWater),
                    "text-halo-color": waterHalo,
                    "text-halo-width": 1.8,
                    "text-halo-blur": 0.4,
                ],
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
                paint: [
                    "text-color": rgbHex(m.labelWater),
                    "text-halo-color": waterHalo,
                    "text-halo-width": 1.8,
                    "text-halo-blur": 0.4,
                ],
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
                paint: [
                    "text-color": rgbHex(m.labelPark),
                    "text-halo-color": halo,
                    "text-halo-width": 1.8,
                    "text-halo-blur": 0.4,
                ],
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
                "poi-transit",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "poi",
                paint: [
                    "text-color": rgbHex(m.labelTransit),
                    "text-halo-color": halo,
                    "text-halo-width": 1.7,
                    "text-halo-blur": 0.4,
                ],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": transitSize,
                    "text-max-width": 8,
                    "text-padding": 10,
                ],
                filter: ["match", ["get", "class"], ["railway", "subway", "transit"], true, false],
                minZoom: effectiveMinZoom(14.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-label-minor",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "transportation_name",
                paint: [
                    "text-color": rgbHex(m.labelSecondary),
                    "text-halo-color": halo,
                    "text-halo-width": 1.6,
                    "text-halo-blur": 0.4,
                ],
                layout: [
                    "symbol-placement": "line",
                    "symbol-spacing": 280,
                    "text-field": labelTextExpression(),
                    "text-font": [fontRegular],
                    "text-size": minorSize,
                    "text-max-angle": 28,
                    "text-padding": 6,
                ],
                filter: ["match", ["get", "class"], ["minor", "residential"], true, false],
                minZoom: effectiveMinZoom(15.0, floor: floorMinZoom)
            ),
            vectorLayer(
                "road-label-secondary",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "transportation_name",
                paint: [
                    "text-color": rgbHex(m.labelPrimary),
                    "text-halo-color": halo,
                    "text-halo-width": 1.8,
                    "text-halo-blur": 0.4,
                ],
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
                paint: [
                    "text-color": rgbHex(m.labelPrimary),
                    "text-halo-color": halo,
                    "text-halo-width": 2.0,
                    "text-halo-blur": 0.4,
                ],
                layout: [
                    "symbol-placement": "line",
                    "symbol-spacing": 340,
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-size": primarySize,
                    "text-letter-spacing": 0.02,
                    "text-max-angle": 30,
                    "text-padding": 8,
                ],
                filter: ["match", ["get", "class"], ["motorway", "trunk", "primary"], true, false],
                minZoom: effectiveMinZoom(12.0, floor: floorMinZoom)
            ),
        ]
    }

    // MARK: - 8. Macro-Orientation Labels Above Fog (FogLayerZOrderPolicy inserts Frontier Veil below place-neighbourhood)

    private static func makeAboveFogLabelLayers(m: TvMapFogTokens, floorMinZoom: Double?) -> [[String: Any]] {
        let halo = cssColor(m.labelHalo)
        let neighbourhoodSize: [Any] = ["interpolate", ["linear"], ["zoom"], 13, 10.5, 15, 12.0]
        let suburbSize: [Any] = ["interpolate", ["linear"], ["zoom"], 11, 11.0, 14, 13.5]
        let citySize: [Any] = ["interpolate", ["linear"], ["zoom"], 7, 13.0, 10, 16.0, 13, 18.0]

        return [
            vectorLayer(
                "place-neighbourhood",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "place",
                paint: [
                    "text-color": rgbHex(m.labelSecondary),
                    "text-opacity": 0.82,
                    "text-halo-color": halo,
                    "text-halo-width": 1.6,
                    "text-halo-blur": 0.4,
                ],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontRegular],
                    "text-size": neighbourhoodSize,
                    "text-letter-spacing": 0.06,
                    "text-max-width": 8,
                    "text-padding": 16,
                ],
                filter: ["==", ["get", "class"], "neighbourhood"],
                minZoom: effectiveMinZoom(13.0, floor: floorMinZoom),
                maxZoom: 16.0
            ),
            vectorLayer(
                "place-suburb",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "place",
                paint: [
                    "text-color": rgbHex(m.labelSecondary),
                    "text-opacity": 0.86,
                    "text-halo-color": halo,
                    "text-halo-width": 1.8,
                    "text-halo-blur": 0.4,
                ],
                layout: [
                    "text-field": labelTextExpression(),
                    "text-font": [fontMedium],
                    "text-transform": "uppercase",
                    "text-size": suburbSize,
                    "text-letter-spacing": 0.10,
                    "text-max-width": 8,
                    "text-padding": 18,
                ],
                filter: ["match", ["get", "class"], ["suburb", "quarter"], true, false],
                minZoom: effectiveMinZoom(11.0, floor: floorMinZoom),
                maxZoom: 15.5
            ),
            vectorLayer(
                "place-city",
                "symbol",
                sourceId: "basemap",
                sourceLayer: "place",
                paint: [
                    "text-color": rgbHex(m.labelPrimary),
                    "text-halo-color": halo,
                    "text-halo-width": 2.0,
                    "text-halo-blur": 0.4,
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
                minZoom: effectiveMinZoom(7.0, floor: floorMinZoom),
                maxZoom: 13.5
            ),
        ]
    }
}
