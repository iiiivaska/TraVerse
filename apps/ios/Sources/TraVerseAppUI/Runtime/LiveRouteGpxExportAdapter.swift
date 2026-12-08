import Foundation
import TraVerseAppCore

public struct LiveRouteGpxExportAdapter: TraVerseRouteGpxExportPort {
    private let nativeCore: any NativeCoreBridging
    private let routeAndActiveZones: @Sendable () throws -> ([NativeTrackPoint], [NativeCircle])

    public init(nativeCore: any NativeCoreBridging, routeAndActiveZones: @escaping @Sendable () throws -> ([NativeTrackPoint], [NativeCircle])) {
        self.nativeCore = nativeCore
        self.routeAndActiveZones = routeAndActiveZones
    }

    public func exportPlannedRouteGpx(routeTitle: String) async throws -> RouteGpxExportResult {
        let (route, zones) = try routeAndActiveZones()
        let visible = try nativeCore.clipCircles(route, circles: zones)
        guard !visible.isEmpty else { throw CocoaError(.fileWriteInvalidFileName) }
        let allowed = CharacterSet(charactersIn: "\t\n\r").union(CharacterSet(charactersIn: "\u{20}"..."\u{D7FF}"))
            .union(CharacterSet(charactersIn: "\u{E000}"..."\u{FFFD}")).union(CharacterSet(charactersIn: "\u{10000}"..."\u{10FFFF}"))
        let title = String(routeTitle.unicodeScalars.filter(allowed.contains))
            .replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
        var xml = #"<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1" creator="TraVerse"><trk><name>"# + title + "</name>"
        var segment: UInt32?
        for point in visible {
            guard (-90...90).contains(point.lat), (-180...180).contains(point.lon) else { throw CocoaError(.fileReadCorruptFile) }
            if segment != point.segment {
                if segment != nil { xml += "</trkseg>" }
                segment = point.segment
                xml += "<trkseg>"
            }
            xml += #"<trkpt lat="\#(point.lat)" lon="\#(point.lon)"/>"#
        }
        xml += "</trkseg></trk></gpx>"
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".gpx")
        let bytes = Data(xml.utf8)
        try bytes.write(to: file, options: .atomic)
        return RouteGpxExportResult(fileURL: file, byteCount: bytes.count)
    }
}
