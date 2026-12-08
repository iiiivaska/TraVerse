import Foundation
import ZIPFoundation
import TraVerseAppCore

public struct ImportedActivity: Sendable {
    public let track: NativeParsedTrack
    public let cells: [UInt64]
    public let integrityFlag: NativeIntegrityFlag
    public let classifiedSegments: [NativeClassifiedSegment]

    public init(
        track: NativeParsedTrack,
        cells: [UInt64],
        integrityFlag: NativeIntegrityFlag = .clean,
        classifiedSegments: [NativeClassifiedSegment] = []
    ) {
        self.track = track
        self.cells = cells
        self.integrityFlag = integrityFlag
        self.classifiedSegments = classifiedSegments
    }
}

public struct NativeActivityImportAdapter: TraVerseActivityImportPort {
    private let nativeCore: any NativeCoreBridging
    private let elevationProvider: NativeElevationProvider?
    private let save: @Sendable ([ImportedActivity]) throws -> Void

    public init(nativeCore: any NativeCoreBridging, elevationProvider: NativeElevationProvider? = nil,
                save: @escaping @Sendable ([ImportedActivity]) throws -> Void) {
        self.nativeCore = nativeCore
        self.elevationProvider = elevationProvider
        self.save = save
    }

    public func overrideQuarantinedDescent(for activity: ImportedActivity) throws -> ImportedActivity {
        let restoredCells = try nativeCore.trackToCells(
            activity.track.points,
            resolution: 10,
            confirmedDescent: true,
            elevationProvider: elevationProvider
        )
        return ImportedActivity(
            track: activity.track,
            cells: restoredCells.sorted(),
            integrityFlag: .userOverriddenDescent,
            classifiedSegments: activity.classifiedSegments
        )
    }

    public func startImport(fileURLs: [URL]) async throws -> ActivityImportDispatchResult {
        guard let first = fileURLs.first else { throw CocoaError(.fileReadNoSuchFile) }
        return try await SecurityScopedFileAccess.withSecurityScopedAccess(to: fileURLs) { urls in
            try await Task.detached(priority: .userInitiated) {
                var activities: [ImportedActivity] = []
                for url in urls {
                    let handle = try FileHandle(forReadingFrom: url)
                    defer { try? handle.close() }
                    let tracks: [NativeParsedTrack]
                    switch url.pathExtension.lowercased() {
                    case "gz": tracks = try importGzip(url: url, handle: handle)
                    case "zip": tracks = try nativeCore.streamImportZip(fd: handle.fileDescriptor)
                    case "fit": tracks = [try nativeCore.parseImportTrack(fd: handle.fileDescriptor, format: .fit)]
                    case "gpx": tracks = [try nativeCore.parseImportTrack(fd: handle.fileDescriptor, format: .gpx)]
                    case "tcx": tracks = [try nativeCore.parseImportTrack(fd: handle.fileDescriptor, format: .tcx)]
                    default: throw CocoaError(.fileReadUnsupportedScheme)
                    }
                    for track in tracks {
                        let classification = try nativeCore.classifyTrack(track.points, elevationProvider: elevationProvider)
                        let cells = try nativeCore.trackToCells(
                            track.points,
                            resolution: 10,
                            confirmedDescent: false,
                            elevationProvider: elevationProvider
                        )
                        activities.append(
                            ImportedActivity(
                                track: track,
                                cells: cells.sorted(),
                                integrityFlag: classification.integrityFlag,
                                classifiedSegments: classification.segments
                            )
                        )
                    }
                }
                guard !activities.isEmpty else { throw CocoaError(.fileReadCorruptFile) }
                try save(activities)
                return ActivityImportDispatchResult(archiveName: first.lastPathComponent, queuedFileCount: activities.count,
                    completedHexCount: Set(activities.flatMap(\.cells)).count)
            }.value
        }
    }

    private func importGzip(url: URL, handle: FileHandle) throws -> [NativeParsedTrack] {
        let format = url.deletingPathExtension().pathExtension.lowercased()
        guard ["fit", "tcx", "gpx"].contains(format) else { throw CocoaError(.fileReadUnsupportedScheme) }
        let length = try handle.seekToEnd()
        guard length > 0, length <= 32 * 1024 * 1024 else { throw CocoaError(.fileReadTooLarge) }
        let archive = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: archive) }
        // The native FD archive parser owns bounded gzip inflation and validates the inner track.
        let writer = try Archive(url: archive, accessMode: .create)
        try writer.addEntry(with: "activity." + format + ".gz", type: .file, uncompressedSize: Int64(length)) { offset, count in
            try handle.seek(toOffset: UInt64(offset))
            return try handle.read(upToCount: count) ?? Data()
        }
        let input = try FileHandle(forReadingFrom: archive)
        defer { try? input.close() }
        return try nativeCore.streamImportZip(fd: input.fileDescriptor)
    }
}
