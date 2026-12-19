import Foundation
import TraVerseDesignSystem

enum OfflineAtlasStyle {
    static func overviewJson(theme: TvTheme) throws -> String {
        let m = theme.mapFog
        let layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": m.ground.hex]]
        ]
        let style: [String: Any] = ["version": 8, "sources": [String: Any](), "layers": layers]
        return String(decoding: try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys, .withoutEscapingSlashes]), as: UTF8.self)
    }

    static func json(basemap: URL?, theme: TvTheme, relief: Bool) throws -> String {
        guard let basemap else {
            return try overviewJson(theme: theme)
        }
        let m = theme.mapFog
        let c = theme.rawColors

        func rgbHex(_ color: TvColorRGBA) -> String {
            color.hex.count == 9 ? String(color.hex.prefix(7)) : color.hex
        }

        func layer(
            _ id: String,
            _ type: String,
            _ source: String,
            _ paint: [String: Any],
            filter: [Any]? = nil
        ) -> [String: Any] {
            var dict: [String: Any] = [
                "id": id,
                "type": type,
                "source": "basemap",
                "source-layer": source,
                "paint": paint,
            ]
            if let filter {
                dict["filter"] = filter
            }
            return dict
        }

        let layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": m.ground.hex]],
            layer("landcover", "fill", "landcover", ["fill-color": m.ground.hex, "fill-opacity": 0.65]),
            layer("landuse", "fill", "landuse", ["fill-color": m.ground.hex]),
            layer("parks", "fill", "park", ["fill-color": m.park.hex, "fill-opacity": 0.92]),
            layer("water", "fill", "water", ["fill-color": m.water.hex]),
            layer("water-stroke", "line", "water", ["line-color": m.waterStroke.hex, "line-width": 1.5]),
            layer("waterways", "line", "waterway", ["line-color": m.waterStroke.hex, "line-width": 1.2]),
            layer("contours", "line", "contour", [
                "line-color": rgbHex(m.contour),
                "line-opacity": m.contour.alpha,
                "line-width": 1.0,
            ]),
            layer("roads-casing", "line", "transportation", [
                "line-color": m.roadCasing.hex,
                "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.0, 12, 2.0, 16, 6.2] as [Any],
            ]),
            layer("roads", "line", "transportation", [
                "line-color": m.roadFill.hex,
                "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.5, 12, 1.2, 16, 4.0] as [Any],
            ]),
            layer(
                "cycleways",
                "line",
                "transportation",
                [
                    "line-color": m.cycleway.hex,
                    "line-width": 2.8,
                    "line-dasharray": [6, 4],
                ],
                filter: ["==", "class", "cycleway"]
            ),
            layer("buildings-3d", "fill-extrusion", "building", [
                "fill-extrusion-color": m.roadCasing.hex,
                "fill-extrusion-opacity": 0.45,
                "fill-extrusion-height": relief ? ["coalesce", ["get", "render_height"], 6] as [Any] : 0 as Any,
            ]),
            layer("places", "circle", "place", [
                "circle-color": c.inkSecondary.hex,
                "circle-radius": theme.metrics.spacingXs / 2,
            ]),
        ]
        let source = ["type": "vector", "url": "pmtiles://" + basemap.absoluteString, "attribution": "© OpenStreetMap contributors"]
        let style: [String: Any] = ["version": 8, "sources": ["basemap": source], "layers": layers]
        return String(decoding: try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys, .withoutEscapingSlashes]), as: UTF8.self)
    }
}
