import Foundation
import TraVerseDesignSystem

enum OfflineAtlasStyle {
    static let overviewResourceName = "world-overview-z0-z6"
    static let overviewResourceExtension = "pmtiles"

    static func bundledOverviewURL(bundle: Bundle = .main) -> URL? {
        bundle.url(forResource: overviewResourceName, withExtension: overviewResourceExtension)
    }

    static func overviewJson(
        theme: TvTheme,
        overviewBasemap: URL? = bundledOverviewURL()
    ) throws -> String {
        try json(
            basemap: nil,
            packBBox: nil,
            overviewBasemap: overviewBasemap,
            theme: theme,
            relief: false
        )
    }

    static func json(
        basemap: URL?,
        packBBox: RegionPackCatalogBBox? = nil,
        overviewBasemap: URL? = bundledOverviewURL(),
        theme: TvTheme,
        relief: Bool,
        cyclewaysVisible: Bool = true,
        contoursVisible: Bool = true,
        buildingsVisible: Bool = true
    ) throws -> String {
        let m = theme.mapFog
        let c = theme.rawColors

        func rgbHex(_ color: TvColorRGBA) -> String {
            color.hex.count == 9 ? String(color.hex.prefix(7)) : color.hex
        }

        func vectorLayer(
            _ id: String,
            _ type: String,
            sourceId: String,
            sourceLayer: String,
            paint: [String: Any],
            filter: [Any]? = nil,
            minZoom: Int? = nil,
            visible: Bool = true
        ) -> [String: Any] {
            var dict: [String: Any] = [
                "id": id,
                "type": type,
                "source": sourceId,
                "source-layer": sourceLayer,
                "paint": paint,
            ]
            if !visible {
                dict["layout"] = ["visibility": "none"]
            }
            if let minZoom {
                dict["minzoom"] = minZoom
            }
            if let filter {
                dict["filter"] = filter
            }
            return dict
        }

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
            // INVARIANT: no maxzoom cap on overview layers so MapLibre overzooms z6 everywhere outside a downloaded regional pack.
            layers.append(contentsOf: [
                vectorLayer("overview-landcover", "fill", sourceId: "overview", sourceLayer: "landcover", paint: ["fill-color": m.ground.hex, "fill-opacity": 0.65]),
                vectorLayer("overview-landuse", "fill", sourceId: "overview", sourceLayer: "landuse", paint: ["fill-color": m.ground.hex]),
                vectorLayer("overview-parks", "fill", sourceId: "overview", sourceLayer: "park", paint: ["fill-color": m.park.hex, "fill-opacity": 0.85]),
                vectorLayer("overview-water", "fill", sourceId: "overview", sourceLayer: "water", paint: ["fill-color": m.water.hex]),
                vectorLayer("overview-waterways", "line", sourceId: "overview", sourceLayer: "waterway", paint: ["line-color": m.waterStroke.hex, "line-width": 1.0]),
                vectorLayer("overview-boundaries", "line", sourceId: "overview", sourceLayer: "boundary", paint: [
                    "line-color": m.roadCasing.hex,
                    "line-width": 1.0,
                    "line-dasharray": [4, 3],
                ]),
                vectorLayer("overview-roads", "line", sourceId: "overview", sourceLayer: "transportation", paint: [
                    "line-color": m.roadFill.hex,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 2, 0.5, 6, 1.6, 10, 2.4] as [Any],
                ]),
                vectorLayer("overview-places", "circle", sourceId: "overview", sourceLayer: "place", paint: [
                    "circle-color": c.inkSecondary.hex,
                    "circle-radius": ["interpolate", ["linear"], ["zoom"], 1, 1.5, 6, 3.2] as [Any],
                ]),
            ])
        }

        if let basemap {
            if let packBBox {
                let ring: [[Double]] = [
                    [packBBox.minLon, packBBox.minLat],
                    [packBBox.maxLon, packBBox.minLat],
                    [packBBox.maxLon, packBBox.maxLat],
                    [packBBox.minLon, packBBox.maxLat],
                    [packBBox.minLon, packBBox.minLat],
                ]
                sources["regional-mask"] = [
                    "type": "geojson",
                    "data": [
                        "type": "Feature",
                        "geometry": [
                            "type": "Polygon",
                            "coordinates": [ring],
                        ],
                    ],
                ]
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
            let regionalMinZoom: Int? = overviewBasemap != nil ? 7 : nil

            layers.append(contentsOf: [
                vectorLayer("landcover", "fill", sourceId: "basemap", sourceLayer: "landcover", paint: ["fill-color": m.ground.hex, "fill-opacity": 0.65], minZoom: regionalMinZoom),
                vectorLayer("landuse", "fill", sourceId: "basemap", sourceLayer: "landuse", paint: ["fill-color": m.ground.hex], minZoom: regionalMinZoom),
                vectorLayer("parks", "fill", sourceId: "basemap", sourceLayer: "park", paint: ["fill-color": m.park.hex, "fill-opacity": 0.92], minZoom: regionalMinZoom),
                vectorLayer("water", "fill", sourceId: "basemap", sourceLayer: "water", paint: ["fill-color": m.water.hex], minZoom: regionalMinZoom),
                vectorLayer("water-stroke", "line", sourceId: "basemap", sourceLayer: "water", paint: ["line-color": m.waterStroke.hex, "line-width": 1.5], minZoom: regionalMinZoom),
                vectorLayer("waterways", "line", sourceId: "basemap", sourceLayer: "waterway", paint: ["line-color": m.waterStroke.hex, "line-width": 1.2], minZoom: regionalMinZoom),
                vectorLayer("contours", "line", sourceId: "basemap", sourceLayer: "contour", paint: [
                    "line-color": rgbHex(m.contour),
                    "line-opacity": m.contour.alpha,
                    "line-width": 1.0,
                ], minZoom: regionalMinZoom, visible: contoursVisible || relief),
                vectorLayer("roads-casing", "line", sourceId: "basemap", sourceLayer: "transportation", paint: [
                    "line-color": m.roadCasing.hex,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.0, 12, 2.0, 16, 6.2] as [Any],
                ], minZoom: regionalMinZoom),
                vectorLayer("roads", "line", sourceId: "basemap", sourceLayer: "transportation", paint: [
                    "line-color": m.roadFill.hex,
                    "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.5, 12, 1.2, 16, 4.0] as [Any],
                ], minZoom: regionalMinZoom),
                vectorLayer(
                    "cycleways",
                    "line",
                    sourceId: "basemap",
                    sourceLayer: "transportation",
                    paint: [
                        "line-color": m.cycleway.hex,
                        "line-width": 2.4,
                        "line-dasharray": [5, 4],
                    ],
                    filter: ["==", "class", "cycleway"],
                    minZoom: regionalMinZoom,
                    visible: cyclewaysVisible
                ),
                vectorLayer("buildings-3d", "fill-extrusion", sourceId: "basemap", sourceLayer: "building", paint: [
                    "fill-extrusion-color": m.building.hex,
                    "fill-extrusion-opacity": 0.72,
                    "fill-extrusion-height": (relief || buildingsVisible) ? ["coalesce", ["get", "render_height"], 6] as [Any] : 0 as Any,
                ], minZoom: regionalMinZoom, visible: buildingsVisible || relief),
                vectorLayer("places", "circle", sourceId: "basemap", sourceLayer: "place", paint: [
                    "circle-color": c.inkSecondary.hex,
                    "circle-radius": theme.metrics.spacingXs / 2,
                ], minZoom: regionalMinZoom),
            ])
        }

        let style: [String: Any] = ["version": 8, "sources": sources, "layers": layers]
        return String(
            decoding: try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys, .withoutEscapingSlashes]),
            as: UTF8.self
        )
    }
}
