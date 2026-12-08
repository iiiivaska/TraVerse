import Foundation
import TraVerseAppCore

public struct LiveRouteGpxExportAdapter: TraVerseRouteGpxExportPort {
    private let nativeCore: any NativeCoreBridging
    private let plannedRoute: @Sendable () throws -> [NativeTrackPoint]
    private let activeZones: @Sendable () throws -> [NativeCircle]

    public init(nativeCore: any NativeCoreBridging, plannedRoute: @escaping @Sendable () throws -> [NativeTrackPoint],
                activeZones: @escaping @Sendable () throws -> [NativeCircle]) {
        self.nativeCore = nativeCore
        self.plannedRoute = plannedRoute
        self.activeZones = activeZones
    }

    public func exportPlannedRouteGpx(routeTitle: String) async throws -> RouteGpxExportResult {
        try writeGpx(points: plannedRoute(), title: routeTitle)
    }

    public func exportSharedGpx(title: String, source: SharedGpxSource) async throws -> RouteGpxExportResult {
        let points: [NativeTrackPoint]
        switch source {
        case .plannedRoute: points = try plannedRoute()
        case .completedRide(let track): points = track
        }
        let visible = try nativeCore.clipCircles(points, circles: activeZones())
        return try writeGpx(points: visible, title: title)
    }

    private func writeGpx(points visible: [NativeTrackPoint], title routeTitle: String) throws -> RouteGpxExportResult {
        guard !visible.isEmpty else { throw CocoaError(.fileWriteInvalidFileName) }
        let allowed = CharacterSet(charactersIn: "\t\n\r").union(CharacterSet(charactersIn: "\u{20}"..."\u{D7FF}"))
            .union(CharacterSet(charactersIn: "\u{E000}"..."\u{FFFD}")).union(CharacterSet(charactersIn: "\u{10000}"..."\u{10FFFF}"))
        let title = String(routeTitle.unicodeScalars.filter(allowed.contains))
            .replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
        var xml = #"<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1" creator="TraVerse"><trk><name>"# + title + "</name>"
        let locale = Locale(identifier: "en_US_POSIX")
        var segment: UInt32?
        for point in visible {
            guard (-90...90).contains(point.lat), (-180...180).contains(point.lon) else { throw CocoaError(.fileReadCorruptFile) }
            if segment != point.segment {
                if segment != nil { xml += "</trkseg>" }
                segment = point.segment
                xml += "<trkseg>"
            }
            let latitude = String(format: "%.7f", locale: locale, point.lat)
            let longitude = String(format: "%.7f", locale: locale, point.lon)
            xml += #"<trkpt lat="\#(latitude)" lon="\#(longitude)"/>"#
        }
        xml += "</trkseg></trk></gpx>"
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".gpx")
        let bytes = Data(xml.utf8)
        try bytes.write(to: file, options: .atomic)
        return RouteGpxExportResult(fileURL: file, byteCount: bytes.count)
    }
}
