import Foundation
import TraVerseDesignSystem

enum OfflineAtlasStyle {
    static func overviewJson(theme: TvTheme) throws -> String {
        let c = theme.rawColors
        let layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": c.surfaceBase.hex]]
        ]
        let style: [String: Any] = ["version": 8, "sources": [String: Any](), "layers": layers]
        return String(decoding: try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys, .withoutEscapingSlashes]), as: UTF8.self)
    }

    static func json(basemap: URL?, theme: TvTheme, relief: Bool) throws -> String {
        guard let basemap else {
            return try overviewJson(theme: theme)
        }
        let c = theme.rawColors
        func layer(_ id: String, _ type: String, _ source: String, _ paint: [String: Any]) -> [String: Any] {
            ["id": id, "type": type, "source": "basemap", "source-layer": source, "paint": paint]
        }
        let layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": c.surfaceBase.hex]],
            layer("landcover", "fill", "landcover", ["fill-color": c.surfaceCard.hex, "fill-opacity": 0.65]),
            layer("landuse", "fill", "landuse", ["fill-color": c.surfaceCard.hex]),
            layer("parks", "fill", "park", ["fill-color": c.accentRecordGreenTint.hex]),
            layer("water", "fill", "water", ["fill-color": c.mapCorridorStroke.hex, "fill-opacity": 0.42]),
            layer("waterways", "line", "waterway", ["line-color": c.accentCobaltTint.hex]),
            layer("roads", "line", "transportation", ["line-color": c.inkSecondary.hex, "line-width":
                ["interpolate", ["linear"], ["zoom"], 8, 0.5, 12, 1.0, 16, theme.metrics.spacingXs] as [Any]]),
            layer("buildings-3d", "fill-extrusion", "building", ["fill-extrusion-color": c.borderSubtle.hex,
                "fill-extrusion-height": relief ? ["coalesce", ["get", "render_height"], 6] as [Any] : 0 as Any]),
            layer("places", "circle", "place", ["circle-color": c.inkSecondary.hex, "circle-radius": theme.metrics.spacingXs / 2])
        ]
        let source = ["type": "vector", "url": "pmtiles://" + basemap.absoluteString, "attribution": "© OpenStreetMap contributors"]
        let style: [String: Any] = ["version": 8, "sources": ["basemap": source], "layers": layers]
        return String(decoding: try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys, .withoutEscapingSlashes]), as: UTF8.self)
    }
}
