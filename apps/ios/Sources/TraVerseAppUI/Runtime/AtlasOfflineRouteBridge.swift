import Foundation
import TraVerseAppCore

struct AtlasRouteInput: Sendable, Equatable, CustomStringConvertible {
    let start: RedactedGeoPoint
    let finish: RedactedGeoPoint?
    let meters: Double
    let bike: BikeValhallaProfile
    let road: TraVerseRoadPreference
    let gain: Int
    var description: String { "AtlasRouteInput(<redacted>)" }
}

struct AtlasPreviewOption: Sendable, CustomStringConvertible {
    let route: NativeRouteResult
    let waypoints: [RedactedGeoPoint]
    let gain: Double?
    let profile: [Double]
    let newCount: Int?
    let gaps: [String]
    let direction: String
    let forecastMarkers: [RedactedGeoPoint]
    let revalidate: @Sendable () -> Bool
    let stillCurrent: @Sendable () -> Bool
    var guidance: IosVerifiedGuidanceRoute? = nil
    var description: String { "AtlasPreviewOption(<redacted>)" }
}

enum AtlasPreviewResult: Sendable {
    case unavailable(String)
    case preview([AtlasPreviewOption])
}

#if canImport(TraVerseStorage)
import TraVerseStorage

private final class AtlasValhallaSource: AtlasRouteSource {
    let core: any NativeCoreBridging
    let input: AtlasRouteInput
    let pack: URL
    let routingLock: NSLock
    let active: () -> Bool
    let dem: NativeElevationProvider?
    let index: RideableHexSnapshot
    private(set) var actorRevision: Int?
    private var changedActor = false
    private var paths: [(AtlasRoutePath, NativeRouteResult, [RedactedGeoPoint])] = []

    init(core: any NativeCoreBridging, pack: URL, input: AtlasRouteInput, routingLock: NSLock,
         dem: NativeElevationProvider?, index: RideableHexSnapshot, active: @escaping () -> Bool) {
        self.core = core
        self.pack = pack
        self.input = input
        self.routingLock = routingLock
        self.dem = dem
        self.index = index
        self.active = active
    }

    func isCurrent() -> Bool { !changedActor && !Task.isCancelled && active() }

    func cell(lat: Double, lon: Double) -> Int64 {
        guard let id = try? core.latLngToCell(lat: lat, lon: lon, resolution: 10),
              index.containsCell(id) else { return 0 }
        return Int64(bitPattern: id)
    }

    func center(raw: Int64) -> AtlasRoutePoint? {
        guard let point = try? core.cellToLatLng(UInt64(bitPattern: raw)) else { return nil }
        return AtlasRoutePoint(lat: point.lat, lon: point.lon)
    }

    func elevation(lat: Double, lon: Double) -> Double { dem?(lat, lon) ?? .nan }

    func route(points: [AtlasRoutePoint], flat: Bool) -> AtlasRoutePath? {
        let pins = points.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
        let prefs = TraVerseRoutingPreferences(roadPreference: input.road, optimization: flat ? .flattest : .moreFog)
        let language: NativeRouteLanguage = VoiceLocale.currentSystemDefault() == .ru ? .ru : .en
        let nativePrefs = prefs.toNative(profile: input.bike, maxAlternates: 0)
        guard isCurrent(), let checked = try? routingLock.withLock({ () throws -> NativeCheckedBicycleRoute in
            if let live = core as? DlopenNativeCoreBridge {
                return try live.checkedBicycleRoute(packDirectory: pack, waypoints: pins, preferences: nativePrefs,
                                                    language: language)
            }
            return NativeCheckedBicycleRoute(route: try core.bicycleRouteWithManeuvers(
                packDirectory: pack, waypoints: pins, preferences: nativePrefs, language: language
            ))
        }), isCurrent() else { return nil }
        if let actorRevision, actorRevision != checked.actorRevision {
            changedActor = true
            return nil
        }
        actorRevision = checked.actorRevision
        let result = checked.route
        guard (2...16_000).contains(result.points.count), (2...16_000).contains(result.maneuvers.count),
              result.maneuvers.allSatisfy({ $0.endShapeIndex < result.points.count }) else { return nil }
        let path = AtlasRoutePath(
            points: result.points.map { AtlasRoutePoint(lat: $0.latDeg, lon: $0.lonDeg) },
            turns: result.maneuvers.map {
                AtlasRouteTurn(code: $0.type.rawValue, begin: Int32($0.beginShapeIndex), end: Int32($0.endShapeIndex))
            },
            meters: result.distanceMeters, version: checked.version, verdict: checked.verdict,
            reason: checked.reason, edgeCount: checked.edgeCount
        )
        paths.append((path, result, pins))
        return path
    }

    func option(_ value: AtlasRouteOption, revalidate: @escaping @Sendable () -> Bool,
                stillCurrent: @escaping @Sendable () -> Bool) -> AtlasPreviewOption? {
        guard let (_, native, pins) = paths.first(where: { $0.0 === value.path }) else { return nil }
        return AtlasPreviewOption(
            route: native, waypoints: pins, gain: value.gain?.doubleValue, profile: value.profile.map(\.doubleValue),
            newCount: value.newCount?.intValue, gaps: value.gaps, direction: value.direction,
            forecastMarkers: value.forecastMarkers.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) },
            revalidate: revalidate, stillCurrent: stillCurrent
        )
    }
}
#endif

enum AtlasOfflineRouteBridge {
    private struct Manifest: Decodable {
        let pack_id: String
        let pack_version: String
        let graph_epoch_id: String
        let bbox: RegionPackCatalogBBox
    }

    static func plan(
        _ input: AtlasRouteInput, pack: URL?, core: any NativeCoreBridging, routingLock: NSLock,
        dem: NativeElevationProvider?, provider: RegionPackDemProvider?, revision: Int64,
        permitted: @escaping @Sendable () throws -> [UInt64], current: @escaping @Sendable () -> Bool,
        rideCurrent: @escaping @Sendable () -> Bool = { false }
    ) -> AtlasPreviewResult {
        #if canImport(TraVerseStorage)
        guard let pack, FileManager.default.fileExists(atPath: pack.appendingPathComponent("basemap.pmtiles").path) else {
            return .unavailable("Нет установленной карты.")
        }
        let manifest = pack.appendingPathComponent("manifest.json")
        let graph = pack.appendingPathComponent("routing.tar")
        let demFile = pack.appendingPathComponent(RegionPackDemProvider.hexIndexFilename)
        @Sendable func fingerprint() -> [Date?] {
            [manifest, graph, graph.appendingPathExtension("tvba"), demFile].map { try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate }
        }
        let stamp = fingerprint()
        guard FileManager.default.fileExists(atPath: graph.path),
              let data = try? Data(contentsOf: manifest),
              let meta = try? JSONDecoder().decode(Manifest.self, from: data),
              meta.pack_id == pack.lastPathComponent, (try? meta.bbox.validate()) != nil else {
            return .unavailable("Карта есть, но велограф недоступен.")
        }
        guard let ids = try? Set(permitted()), current() else {
            return .unavailable("Не удалось проверить настройки приватности.")
        }
        let index = provider?.rideableHexSnapshot(packId: meta.pack_id) ?? .empty
        let source = AtlasValhallaSource(core: core, pack: pack, input: input, routingLock: routingLock,
                                         dem: dem, index: index, active: current)
        let count = min(index.count, 4096)
        let seeds = (0..<count).map { String(index.sortedH3Ids[$0 * index.count / count], radix: 16) }
        let box = meta.bbox
        guard let output = try? AtlasRouteInterop().preview(
            source: source, revision: revision, packId: meta.pack_id, version: meta.pack_version,
            epoch: meta.graph_epoch_id,
            lower: AtlasRoutePoint(lat: box.minLat, lon: box.minLon),
            upper: AtlasRoutePoint(lat: box.maxLat, lon: box.maxLon),
            permitted: ids.map { String($0, radix: 16) }, seeds: seeds,
            hasDem: dem != nil && !index.isEmpty, localPreviewAllowed: true,
            start: AtlasRoutePoint(lat: input.start.latDeg, lon: input.start.lonDeg),
            destination: input.finish.map { AtlasRoutePoint(lat: $0.latDeg, lon: $0.lonDeg) },
            meters: input.meters, bike: input.bike.rawValue, road: input.road.rawValue,
            minGain: input.gain == 2 ? 300 : 0, maxGain: input.gain == 1 ? 100 : .infinity
        ), source.isCurrent(), stamp == fingerprint(), data == (try? Data(contentsOf: manifest)),
           ids == (try? Set(permitted())), source.isCurrent() else {
            return .unavailable("Данные изменились. Постройте маршрут заново.")
        }
        let live = core as? DlopenNativeCoreBridge
        let actor = source.actorRevision ?? -1
        let requiresProof = output.options.first?.gaps.isEmpty == true
        let stillCurrent: @Sendable () -> Bool = {
            !Task.isCancelled && current() && stamp == fingerprint() &&
                (!requiresProof || live?.validateIndexedRoute(pack: pack, epoch: meta.graph_epoch_id,
                                                            revision: actor, verifyContents: false) == true) && current()
        }
        let revalidate: @Sendable () -> Bool = {
            guard requiresProof, !Task.isCancelled, current(), data == (try? Data(contentsOf: manifest)),
                  ids == (try? Set(permitted())),
                  live?.validateIndexedRoute(pack: pack, epoch: meta.graph_epoch_id,
                                             revision: actor, verifyContents: true) == true else { return false }
            return stillCurrent()
        }
        if requiresProof && !revalidate() {
            return .unavailable("Данные изменились. Постройте маршрут заново.")
        }
        switch output.failure {
        case "ACCESS_DENIED": return .unavailable("На маршруте запрещён проезд. Измените точки.")
        case "OUTSIDE_COVERAGE": return .unavailable("Точка вне активной карты.")
        case "NO_MATCH": return .unavailable("Измените дистанцию или набор высоты.")
        case "NO_GRAPH": return .unavailable("Велограф недоступен.")
        case "INVALID_REQUEST": return .unavailable("Проверьте точки и дистанцию.")
        case "STALE", "PRIVACY": return .unavailable("Настройки изменились. Повторите расчёт.")
        default: break
        }
        let options = output.options.compactMap { value -> AtlasPreviewOption? in
            guard var option = source.option(value, revalidate: revalidate, stillCurrent: stillCurrent) else { return nil }
            if requiresProof, value.gaps.isEmpty, actor >= 0, let live {
                let check: @Sendable (Bool) -> IndexedRouteState = { wait in
                    guard rideCurrent(), stamp == fingerprint() else { return .changed }
                    let state = live.indexedRouteState(
                        pack: pack, epoch: meta.graph_epoch_id, revision: actor, waitForActor: wait
                    )
                    guard rideCurrent(), stamp == fingerprint(),
                          !wait || data == (try? Data(contentsOf: manifest)) else { return .changed }
                    return state
                }
                option.guidance = IosVerifiedGuidanceRoute(
                    routeId: TraVerseUuidV7Generator.generate(),
                    path: option.route, waypoints: option.waypoints,
                    revision: revision, archive: graph.path, epoch: meta.graph_epoch_id,
                    actorGeneration: Int64(actor), profile: input.bike.rawValue, road: input.road.rawValue,
                    flat: input.gain == 1, check: check,
                    solve: { pins, flat in
                        let prefs = TraVerseRoutingPreferences(roadPreference: input.road, optimization: flat ? .flattest : .fastest)
                        let result = try? routingLock.withLock {
                            try live.checkedBicycleRoute(packDirectory: pack, waypoints: pins,
                                                         preferences: prefs.toNative(profile: input.bike), language: .ru)
                        }
                        guard let result, result.actorRevision == actor, result.version == 1,
                              result.verdict == 2, result.reason == 9, result.edgeCount > 0 else { return nil }
                        return result.route
                    }
                )
            }
            return option
        }
        return options.isEmpty ? .unavailable("Веломаршрут не найден. Измените точки.") : .preview(options)
        #else
        return .unavailable("Офлайн-планировщик недоступен в этой сборке.")
        #endif
    }
}
