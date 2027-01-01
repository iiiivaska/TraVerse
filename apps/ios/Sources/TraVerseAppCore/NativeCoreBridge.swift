import Foundation
#if canImport(RecABI)
import RecABI
#endif
#if canImport(UIKit)
import UIKit
#endif
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif

public struct NativeCoreABISnapshot: Equatable, Sendable {
    public let recAbiVersion: UInt32
    public let recH3PinMajor: UInt32
    public let routeAbiVersion: UInt32
    public let fogAbiVersion: UInt32
    public let fogH3PinMajor: UInt32

    public static let expectedRecAbiVersion: UInt32 = 1
    public static let expectedRouteAbiVersion: UInt32 = 1
    public static let expectedFogAbiVersion: UInt32 = 1
    public static let expectedH3PinMajor: UInt32 = 4

    public init(
        recAbiVersion: UInt32,
        recH3PinMajor: UInt32,
        routeAbiVersion: UInt32,
        fogAbiVersion: UInt32,
        fogH3PinMajor: UInt32
    ) {
        self.recAbiVersion = recAbiVersion
        self.recH3PinMajor = recH3PinMajor
        self.routeAbiVersion = routeAbiVersion
        self.fogAbiVersion = fogAbiVersion
        self.fogH3PinMajor = fogH3PinMajor
    }

    public var isCompatible: Bool {
        recAbiVersion == Self.expectedRecAbiVersion &&
            routeAbiVersion == Self.expectedRouteAbiVersion &&
            fogAbiVersion == Self.expectedFogAbiVersion &&
            recH3PinMajor == Self.expectedH3PinMajor &&
            fogH3PinMajor == Self.expectedH3PinMajor
    }
}

public struct NativeTrackPoint: Sendable, CustomStringConvertible {
    public var description: String { "NativeTrackPoint(<redacted>)" }
    public var timestampMs: Int64
    public var lat, lon: Double
    public var altitude, accuracy, speed: Float
    public var segment, flags: UInt32

    public init(timestampMs: Int64, lat: Double, lon: Double, altitude: Float = .nan,
                accuracy: Float = 0, speed: Float = .nan, segment: UInt32 = 0, flags: UInt32 = 0) {
        self.timestampMs = timestampMs
        self.lat = lat
        self.lon = lon
        self.altitude = altitude
        self.accuracy = accuracy
        self.speed = speed
        self.segment = segment
        self.flags = flags
    }

    fileprivate func appendWords(to words: inout [Int64]) {
        words.append(contentsOf: [timestampMs, Int64(bitPattern: lat.bitPattern), Int64(bitPattern: lon.bitPattern),
            Int64(altitude.bitPattern), Int64(accuracy.bitPattern), Int64(speed.bitPattern), Int64(segment), Int64(flags)])
    }
}

public struct NativeCircle: Sendable {
    public let lat: Double
    public let lon: Double
    public let radiusMeters: Double

    public init(lat: Double, lon: Double, radiusMeters: Double) {
        self.lat = lat
        self.lon = lon
        self.radiusMeters = radiusMeters
    }
}

public enum NativeImportFormat: Int32, Sendable {
    case fit = 1, gpx, tcx
}

public struct NativeParsedTrack: Sendable {
    public let format: NativeImportFormat
    public let points: [NativeTrackPoint]
}

public enum NativeCoreBridgeError: Error, Equatable, Sendable {
    case libraryOpenFailed(String)
    case missingSymbol(String)
    case incompatibleABI(NativeCoreABISnapshot)
    case nativeStatus(Int32)
    case unavailable
    case bridgeClosed
}

public typealias NativeElevationProvider = @Sendable (_ latitude: Double, _ longitude: Double) -> Double?

public enum NativeIntegrityFlag: String, Equatable, Sendable {
    case clean = "CLEAN"
    case trimmedMotorized = "TRIMMED_MOTORIZED"
    case userOverriddenDescent = "USER_OVERRIDDEN_DESCENT"
}

public enum NativeSegmentClass: Int32, Equatable, Sendable {
    case clean = 0
    case suspectedMotorized = 1
    case interpolatedGap = 2
    case breakTeleport = 3
    case driftFiltered = 4
    case unverifiedNoTimestamp = 5
}

public struct NativeClassifiedSegment: Equatable, Sendable {
    public let startIndex: Int
    public let endIndex: Int
    public let classification: NativeSegmentClass
    public let maxSpeedKmh: Double
    public let avgGradePct: Double
    public let distanceMeters: Double

    public init(
        startIndex: Int,
        endIndex: Int,
        classification: NativeSegmentClass,
        maxSpeedKmh: Double,
        avgGradePct: Double,
        distanceMeters: Double
    ) {
        self.startIndex = startIndex
        self.endIndex = endIndex
        self.classification = classification
        self.maxSpeedKmh = maxSpeedKmh
        self.avgGradePct = avgGradePct
        self.distanceMeters = distanceMeters
    }
}

public struct NativeTrackClassification: Equatable, Sendable {
    public let integrityFlag: NativeIntegrityFlag
    public let segments: [NativeClassifiedSegment]
    public let pointDiscarded: [Bool]
    public let suspectedMotorizedCount: Int
    public let teleportBreakCount: Int
    public let unverifiedNoTimestampCount: Int

    public init(
        integrityFlag: NativeIntegrityFlag,
        segments: [NativeClassifiedSegment],
        pointDiscarded: [Bool],
        suspectedMotorizedCount: Int,
        teleportBreakCount: Int,
        unverifiedNoTimestampCount: Int
    ) {
        self.integrityFlag = integrityFlag
        self.segments = segments
        self.pointDiscarded = pointDiscarded
        self.suspectedMotorizedCount = suspectedMotorizedCount
        self.teleportBreakCount = teleportBreakCount
        self.unverifiedNoTimestampCount = unverifiedNoTimestampCount
    }
}

public struct NativeWalRecoveryResult: Sendable {
    public let fixes: [NativeTrackPoint]
    public let formatVersion: UInt8
    public let droppedCorruptTail: Bool
    public let segmentCount: UInt32
    public let gapBreakCount: UInt32
    public let truncatedTailBytes: Int

    public init(
        fixes: [NativeTrackPoint],
        formatVersion: UInt8 = 1,
        droppedCorruptTail: Bool = false,
        segmentCount: UInt32 = 0,
        gapBreakCount: UInt32 = 0,
        truncatedTailBytes: Int = 0
    ) {
        self.fixes = fixes
        self.formatVersion = formatVersion
        self.droppedCorruptTail = droppedCorruptTail
        self.segmentCount = segmentCount
        self.gapBreakCount = gapBreakCount
        self.truncatedTailBytes = truncatedTailBytes
    }
}

public enum NativeBicycleRoutingProfile: Int32, Sendable, Equatable, Hashable {
    case defaultBicycle = 0
    case road = 1
    case gravel = 2
    case mtb = 3
    case city = 4

    #if canImport(RecABI)
    internal var cCosting: tv_route_costing_t {
        tv_route_costing_t(rawValue: UInt32(rawValue))
    }
    #endif
}

public enum NativeRoadPreference: Int32, Sendable, Equatable, Hashable {
    case bikePathsQuiet = 0
    case fastRoads = 1
    case mixedTrails = 2

    #if canImport(RecABI)
    internal var cRoadPref: tv_route_road_pref_t {
        tv_route_road_pref_t(rawValue: UInt32(rawValue))
    }
    #endif
}

public enum NativeRouteOptimization: Int32, Sendable, Equatable, Hashable {
    case fastest = 0
    case flattest = 1
    case moreFog = 2

    #if canImport(RecABI)
    internal var cOptMode: tv_route_opt_mode_t {
        tv_route_opt_mode_t(rawValue: UInt32(rawValue))
    }
    #endif
}

public enum NativeRouteLanguage: UInt32, Sendable, Equatable, Hashable {
    case ru = 0
    case en = 1
}

public enum NativeOdinManeuverType: Int32, Sendable, Equatable, Hashable {
    case none = 0
    case start = 1
    case startRight = 2
    case startLeft = 3
    case destination = 4
    case destinationRight = 5
    case destinationLeft = 6
    case becomes = 7
    case `continue` = 8
    case slightRight = 9
    case right = 10
    case sharpRight = 11
    case uTurnRight = 12
    case uTurnLeft = 13
    case sharpLeft = 14
    case left = 15
    case slightLeft = 16
    case rampStraight = 17
    case rampRight = 18
    case rampLeft = 19
    case exitRight = 20
    case exitLeft = 21
    case stayStraight = 22
    case stayRight = 23
    case stayLeft = 24
    case merge = 25
    case roundaboutEnter = 26
    case roundaboutExit = 27
    case ferryEnter = 28
    case ferryExit = 29
    case transit = 30
    case transitTransfer = 31
    case transitRemainOn = 32
    case transitConnectionStart = 33
    case transitConnectionTransfer = 34
    case transitConnectionDestination = 35
    case postTransitConnectionDestination = 36
    case mergeRight = 37
    case mergeLeft = 38
    case elevatorEnter = 39
    case stepsEnter = 40
    case escalatorEnter = 41
    case buildingEnter = 42
    case buildingExit = 43

    public var isDestination: Bool {
        self == .destination || self == .destinationRight || self == .destinationLeft
    }

    public var isStart: Bool {
        self == .start || self == .startRight || self == .startLeft
    }

    public var isRoundaboutEnter: Bool {
        self == .roundaboutEnter
    }

    public static func fromValhallaCode(_ code: UInt32) -> NativeOdinManeuverType {
        NativeOdinManeuverType(rawValue: Int32(code)) ?? .none
    }
}

public struct NativeOdinManeuver: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let type: NativeOdinManeuverType
    public let beginShapeIndex: Int
    public let endShapeIndex: Int
    public let roundaboutExitCount: Int
    public let lengthMeters: Double
    public let timeSeconds: Double
    public let streetName: String?
    public let instruction: String?

    public init(
        type: NativeOdinManeuverType,
        beginShapeIndex: Int,
        endShapeIndex: Int,
        roundaboutExitCount: Int = 0,
        lengthMeters: Double = 0.0,
        timeSeconds: Double = 0.0,
        streetName: String? = nil,
        instruction: String? = nil
    ) {
        self.type = type
        self.beginShapeIndex = max(0, beginShapeIndex)
        self.endShapeIndex = max(max(0, beginShapeIndex), endShapeIndex)
        self.roundaboutExitCount = max(0, roundaboutExitCount)
        self.lengthMeters = lengthMeters.isFinite ? max(0.0, lengthMeters) : 0.0
        self.timeSeconds = timeSeconds.isFinite ? max(0.0, timeSeconds) : 0.0
        let cleanedStreet = streetName?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.streetName = (cleanedStreet?.isEmpty == false) ? cleanedStreet : nil
        let cleanedInstruction = instruction?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.instruction = (cleanedInstruction?.isEmpty == false) ? cleanedInstruction : nil
    }

    // INVARIANT: ADR-006 §5.2 — never leak street names or navigation instructions into logs/breadcrumbs.
    public var description: String { "NativeOdinManeuver(<redacted>)" }
    public var debugDescription: String { "NativeOdinManeuver(<redacted>)" }
}

public struct NativeCheckedBicycleRoute: Sendable, CustomStringConvertible {
    public let route: NativeRouteResult
    public let version: Int32
    public let verdict: Int32
    public let reason: Int32
    public let edgeCount: Int32
    public let actorRevision: Int

    public init(route: NativeRouteResult, version: Int32 = 0, verdict: Int32 = 0, reason: Int32 = 0, edgeCount: Int32 = 0,
                actorRevision: Int = -1) {
        self.route = route
        self.version = version
        self.verdict = verdict
        self.reason = reason
        self.edgeCount = edgeCount
        self.actorRevision = actorRevision
    }

    public var description: String { "NativeCheckedBicycleRoute(<redacted>)" }
}

public struct NativeRouteResult: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let points: [RedactedGeoPoint]
    public let maneuvers: [NativeOdinManeuver]
    public let distanceMeters: Double
    public let durationSeconds: Double

    public init(
        points: [RedactedGeoPoint],
        maneuvers: [NativeOdinManeuver] = [],
        distanceMeters: Double = 0.0,
        durationSeconds: Double = 0.0
    ) {
        self.points = points
        self.maneuvers = maneuvers
        self.distanceMeters = distanceMeters.isFinite ? max(0.0, distanceMeters) : 0.0
        self.durationSeconds = durationSeconds.isFinite ? max(0.0, durationSeconds) : 0.0
    }

    public var description: String { "NativeRouteResult(points=\(points.count), maneuvers=\(maneuvers.count))" }
    public var debugDescription: String { description }
}

public struct NativeGazetteerBuildStats: Sendable, Equatable {
    public let tilesScanned: UInt32
    public let entriesWritten: UInt32
    public let elapsedMs: UInt32

    public init(tilesScanned: UInt32, entriesWritten: UInt32, elapsedMs: UInt32) {
        self.tilesScanned = tilesScanned
        self.entriesWritten = entriesWritten
        self.elapsedMs = elapsedMs
    }
}

public struct NativeRoutingPreferences: Sendable, Equatable, Hashable {
    public static let maxSupportedAlternates: Int = 2
    public static let `default` = NativeRoutingPreferences()

    public let profile: NativeBicycleRoutingProfile
    public let roadPreference: NativeRoadPreference
    public let optimization: NativeRouteOptimization
    public let maxAlternates: Int

    public init(
        profile: NativeBicycleRoutingProfile = .defaultBicycle,
        roadPreference: NativeRoadPreference = .bikePathsQuiet,
        optimization: NativeRouteOptimization = .fastest,
        maxAlternates: Int = 0
    ) {
        self.profile = profile
        self.roadPreference = roadPreference
        self.optimization = optimization
        self.maxAlternates = min(max(maxAlternates, 0), Self.maxSupportedAlternates)
    }
}

public struct FogCellResolved: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let cellId: UInt64
    public let res7Parent: UInt64
    public let res8Parent: UInt64
    public let centerLat: Double
    public let centerLon: Double

    public init(
        cellId: UInt64,
        res7Parent: UInt64,
        res8Parent: UInt64,
        centerLat: Double,
        centerLon: Double
    ) {
        self.cellId = cellId
        self.res7Parent = res7Parent
        self.res8Parent = res8Parent
        self.centerLat = centerLat
        self.centerLon = centerLon
    }

    // INVARIANT: ADR-006 §5.2 — never leak explored cell IDs or coordinates into logs/breadcrumbs.
    public var description: String { "FogCellResolved(<redacted>)" }
    public var debugDescription: String { description }
}

public enum NativeFogUnionStyle: UInt32, Sendable, Equatable, Hashable {
    case chaikinSmooth = 0
    // INVARIANT: Founder geometry rule — sharp 120-deg 6-sided hexagons (CHAIKIN = 0) are the mandatory default.
    case sharpHex = 1
}

public enum NativeFogUnionLod: UInt32, Sendable, Equatable, Hashable {
    case auto = 0
    case res7 = 1
    case res8 = 2
    case res10 = 3
}

public enum NativeFogRingKind: UInt8, Sendable, Equatable, Hashable {
    case revealedHole = 0
    case enclosedFogIsland = 1
}

public struct NativeFogPrivacyCircle: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let effectiveLatDeg: Double
    public let effectiveLonDeg: Double
    public let effectiveRadiusMeters: Double

    public init(effectiveLatDeg: Double, effectiveLonDeg: Double, effectiveRadiusMeters: Double) {
        self.effectiveLatDeg = effectiveLatDeg
        self.effectiveLonDeg = effectiveLonDeg
        self.effectiveRadiusMeters = effectiveRadiusMeters
    }

    public var description: String { "NativeFogPrivacyCircle(<redacted>)" }
    public var debugDescription: String { description }
}

public struct NativeFogViewportBBox: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let minLat: Double
    public let maxLat: Double
    public let minLon: Double
    public let maxLon: Double

    public init(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) {
        self.minLat = minLat
        self.maxLat = maxLat
        self.minLon = minLon
        self.maxLon = maxLon
    }

    public var description: String { "NativeFogViewportBBox(<redacted>)" }
    public var debugDescription: String { description }
}

public struct NativeFogUnionQuery: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let minLat: Double
    public let maxLat: Double
    public let minLon: Double
    public let maxLon: Double
    public let zoom: Double
    public let lodOverride: NativeFogUnionLod
    public let emitGeoJson: Bool

    public init(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        lodOverride: NativeFogUnionLod = .auto,
        emitGeoJson: Bool = false
    ) {
        self.minLat = minLat
        self.maxLat = maxLat
        self.minLon = minLon
        self.maxLon = maxLon
        self.zoom = zoom
        self.lodOverride = lodOverride
        self.emitGeoJson = emitGeoJson
    }

    public var description: String { "NativeFogUnionQuery(lod=\(lodOverride.rawValue), emitGeoJson=\(emitGeoJson))" }
    public var debugDescription: String { description }
}

public struct NativeFogFacetSegment: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latA: Double
    public let lonA: Double
    public let latB: Double
    public let lonB: Double

    public init(latA: Double, lonA: Double, latB: Double, lonB: Double) {
        self.latA = latA
        self.lonA = lonA
        self.latB = latB
        self.lonB = lonB
    }

    public var description: String { "NativeFogFacetSegment(<redacted>)" }
    public var debugDescription: String { description }
}

public struct NativeFogUnionResult: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let rings: [[(lat: Double, lon: Double)]]
    public let ringKinds: [NativeFogRingKind]
    public let resolvedLod: NativeFogUnionLod
    public let buildTimeUs: UInt64
    public let interiorFacets: [NativeFogFacetSegment]
    public let maskGeoJson: String?
    public let frontierGeoJson: String?
    public let facetsGeoJson: String?

    public init(
        rings: [[(lat: Double, lon: Double)]],
        ringKinds: [NativeFogRingKind],
        resolvedLod: NativeFogUnionLod,
        buildTimeUs: UInt64,
        interiorFacets: [NativeFogFacetSegment] = [],
        maskGeoJson: String? = nil,
        frontierGeoJson: String? = nil,
        facetsGeoJson: String? = nil
    ) {
        self.rings = rings
        self.ringKinds = ringKinds
        self.resolvedLod = resolvedLod
        self.buildTimeUs = buildTimeUs
        self.interiorFacets = interiorFacets
        self.maskGeoJson = maskGeoJson
        self.frontierGeoJson = frontierGeoJson
        self.facetsGeoJson = facetsGeoJson
    }

    public var description: String {
        "NativeFogUnionResult(rings=\(rings.count), facets=\(interiorFacets.count), lod=\(resolvedLod.rawValue), us=\(buildTimeUs))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogAmphitheaterQuery: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let base: NativeFogUnionQuery
    public let insetMacroMeters: Double
    public let insetUpperMeters: Double

    public init(
        base: NativeFogUnionQuery,
        insetMacroMeters: Double = 68.0,
        insetUpperMeters: Double = 96.0
    ) {
        self.base = base
        self.insetMacroMeters = insetMacroMeters
        self.insetUpperMeters = insetUpperMeters
    }

    public init(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        lodOverride: NativeFogUnionLod = .auto,
        emitGeoJson: Bool = false,
        insetMacroMeters: Double = 68.0,
        insetUpperMeters: Double = 96.0
    ) {
        self.base = NativeFogUnionQuery(
            minLat: minLat,
            maxLat: maxLat,
            minLon: minLon,
            maxLon: maxLon,
            zoom: zoom,
            lodOverride: lodOverride,
            emitGeoJson: emitGeoJson
        )
        self.insetMacroMeters = insetMacroMeters
        self.insetUpperMeters = insetUpperMeters
    }

    // INVARIANT: ADR-006 §5.2 — never leak camera query coordinates in logs.
    public var description: String {
        "NativeFogAmphitheaterQuery(lod=\(base.lodOverride.rawValue), emitGeoJson=\(base.emitGeoJson), b1=\(insetMacroMeters), b2=\(insetUpperMeters))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogRingLayer: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let rings: [[(lat: Double, lon: Double)]]
    public let ringKinds: [NativeFogRingKind]

    public init(
        rings: [[(lat: Double, lon: Double)]],
        ringKinds: [NativeFogRingKind]
    ) {
        self.rings = rings
        self.ringKinds = ringKinds
    }

    public var description: String { "NativeFogRingLayer(rings=\(rings.count))" }
    public var debugDescription: String { description }
}

public struct NativeFogAmphitheaterResult: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let baseMask: NativeFogRingLayer
    public let collarMask: NativeFogRingLayer
    public let macroMask: NativeFogRingLayer
    public let upperMask: NativeFogRingLayer
    public let interiorFacets: [NativeFogFacetSegment]
    public let resolvedLod: NativeFogUnionLod
    public let buildTimeUs: UInt64
    public let maskGeoJson: String?
    public let frontierGeoJson: String?
    public let collarGeoJson: String?
    public let macroGeoJson: String?
    public let upperGeoJson: String?
    public let facetsGeoJson: String?

    public init(
        baseMask: NativeFogRingLayer,
        collarMask: NativeFogRingLayer,
        macroMask: NativeFogRingLayer,
        upperMask: NativeFogRingLayer,
        interiorFacets: [NativeFogFacetSegment] = [],
        resolvedLod: NativeFogUnionLod,
        buildTimeUs: UInt64,
        maskGeoJson: String? = nil,
        frontierGeoJson: String? = nil,
        collarGeoJson: String? = nil,
        macroGeoJson: String? = nil,
        upperGeoJson: String? = nil,
        facetsGeoJson: String? = nil
    ) {
        self.baseMask = baseMask
        self.collarMask = collarMask
        self.macroMask = macroMask
        self.upperMask = upperMask
        self.interiorFacets = interiorFacets
        self.resolvedLod = resolvedLod
        self.buildTimeUs = buildTimeUs
        self.maskGeoJson = maskGeoJson
        self.frontierGeoJson = frontierGeoJson
        self.collarGeoJson = collarGeoJson
        self.macroGeoJson = macroGeoJson
        self.upperGeoJson = upperGeoJson
        self.facetsGeoJson = facetsGeoJson
    }

    // INVARIANT: ADR-006 §5.2 — redact GeoJSON and coordinates from logs.
    public var description: String {
        "NativeFogAmphitheaterResult(m0=\(baseMask.rings.count), collar=\(collarMask.rings.count), m1=\(macroMask.rings.count), m2=\(upperMask.rings.count), facets=\(interiorFacets.count), lod=\(resolvedLod.rawValue), us=\(buildTimeUs))"
    }
    public var debugDescription: String { description }
}

public enum NativeDemPalette: UInt32, Sendable, Equatable, Hashable {
    case neutral = 0
    case alabaster = 1
    case alpine = 2
    case obsidian = 3
    case sunlight = 4
}

public struct NativeDemSample: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latDeg: Double
    public let lonDeg: Double
    public let elevationMeters: Int16

    public init(latDeg: Double, lonDeg: Double, elevationMeters: Int16) {
        self.latDeg = latDeg
        self.lonDeg = lonDeg
        self.elevationMeters = elevationMeters
    }

    public var description: String { "NativeDemSample(<redacted>)" }
    public var debugDescription: String { description }
}

public struct NativeDemReliefV2Options: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let minLat: Double
    public let maxLat: Double
    public let minLon: Double
    public let maxLon: Double
    public let maxDimensionPx: UInt32
    public let minorStepMeters: UInt32
    public let majorStepMeters: UInt32
    public let palette: NativeDemPalette
    public let terraceBandCount: UInt32
    public let terraceMaxDimensionPx: UInt32
    public let terraceStepHeightMeters: Float
    public let minElevationStepMeters: Float

    public init(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        maxDimensionPx: UInt32 = 512,
        minorStepMeters: UInt32 = 10,
        majorStepMeters: UInt32 = 50,
        palette: NativeDemPalette = .alabaster,
        terraceBandCount: UInt32 = 0,
        terraceMaxDimensionPx: UInt32 = 0,
        terraceStepHeightMeters: Float = 0.0,
        minElevationStepMeters: Float = 0.0
    ) {
        self.minLat = minLat
        self.maxLat = maxLat
        self.minLon = minLon
        self.maxLon = maxLon
        self.maxDimensionPx = maxDimensionPx
        self.minorStepMeters = minorStepMeters
        self.majorStepMeters = majorStepMeters
        self.palette = palette
        self.terraceBandCount = terraceBandCount
        self.terraceMaxDimensionPx = terraceMaxDimensionPx
        self.terraceStepHeightMeters = terraceStepHeightMeters
        self.minElevationStepMeters = minElevationStepMeters
    }

    public var description: String {
        "NativeDemReliefV2Options(palette=\(palette.rawValue), maxDim=\(maxDimensionPx))"
    }
    public var debugDescription: String { description }
}

public struct NativeDemReliefV2Output: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let rgbaPixels: Data
    public let width: Int
    public let height: Int
    public let contoursGeoJson: String
    public let terracesGeoJson: String
    public let terraceBandCount: Int

    public init(
        rgbaPixels: Data,
        width: Int,
        height: Int,
        contoursGeoJson: String,
        terracesGeoJson: String,
        terraceBandCount: Int
    ) {
        self.rgbaPixels = rgbaPixels
        self.width = width
        self.height = height
        self.contoursGeoJson = contoursGeoJson
        self.terracesGeoJson = terracesGeoJson
        self.terraceBandCount = terraceBandCount
    }

    public var description: String {
        "NativeDemReliefV2Output(size=\(width)x\(height), bands=\(terraceBandCount))"
    }
    public var debugDescription: String { description }
}

internal final class FogUnionHandleBox: @unchecked Sendable {
    let id: UInt64
    let lock = NSLock()
    var rawHandle: OpaquePointer?
    var style: NativeFogUnionStyle
    var revision: UInt64 = 0
    var cellsReady = true
    var exactReady = true
    var maskReady = true
    var maskConfigured = false
    var sdfReady: Bool { cellsReady && exactReady && maskReady && maskConfigured }

    init(id: UInt64, rawHandle: OpaquePointer, style: NativeFogUnionStyle) {
        self.id = id
        self.rawHandle = rawHandle
        self.style = style
    }
}

public final class NativeFogUnionSession: @unchecked Sendable {
    private let bridge: DlopenNativeCoreBridge
    private let box: FogUnionHandleBox

    internal init(bridge: DlopenNativeCoreBridge, box: FogUnionHandleBox) {
        self.bridge = bridge
        self.box = box
    }

    deinit {
        close()
    }

    public var isClosed: Bool {
        box.lock.lock()
        defer { box.lock.unlock() }
        return box.rawHandle == nil
    }

    public var currentStyle: NativeFogUnionStyle {
        box.lock.lock()
        defer { box.lock.unlock() }
        return box.style
    }

    public func setStyle(_ style: NativeFogUnionStyle) throws {
        try bridge.fogUnionSessionSetStyle(box: box, style: style)
    }

    public func setMaxFacets(_ maxFacets: UInt32) throws {
        try bridge.fogUnionSessionSetMaxFacets(box: box, maxFacets: maxFacets)
    }

    public func setCells(_ cells: [FogCellResolved]) throws {
        try bridge.fogUnionSessionSetCells(box: box, cells: cells)
    }

    public func setExactH3Cells(_ cells: [UInt64]) throws {
        try bridge.fogUnionSessionSetExactH3Cells(box: box, cells: cells)
    }

    public func setPrivacyCircles(_ circles: [NativeFogPrivacyCircle]) throws {
        try bridge.fogUnionSessionSetPrivacyCircles(box: box, circles: circles)
    }

    public func build(query: NativeFogUnionQuery) throws -> NativeFogUnionResult {
        try bridge.fogUnionSessionBuild(box: box, query: query)
    }

    public func buildAmphitheater(query: NativeFogAmphitheaterQuery) throws -> NativeFogAmphitheaterResult {
        try bridge.fogUnionSessionBuildAmphitheater(box: box, query: query)
    }

    public func buildExactSharpHexPolygons(
        vertexLatsDeg: [Double],
        vertexLonsDeg: [Double],
        cellVertexOffsets: [UInt32],
        viewport: NativeFogViewportBBox? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        try bridge.fogUnionSessionBuildExactPolygons(
            box: box,
            buffers: { (vertexLatsDeg, vertexLonsDeg, cellVertexOffsets) },
            viewport: viewport,
            emitGeoJson: emitGeoJson
        )
    }

    public func buildExactSharpHexPolygons(
        cellBoundaries: [[(lat: Double, lon: Double)]],
        viewport: NativeFogViewportBBox? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        try bridge.fogUnionSessionBuildExactPolygons(
            box: box,
            buffers: { try DlopenNativeCoreBridge.flattenCellBoundaries(cellBoundaries) },
            viewport: viewport,
            emitGeoJson: emitGeoJson
        )
    }

    public func close() {
        bridge.fogUnionSessionClose(box: box)
    }

    internal var handleBox: FogUnionHandleBox {
        box
    }
}

public enum NativeFogSdfStatus: Int32, Equatable, Sendable {
    case ok = 0
    case noOp = 1
    case needsFullRebuild = 2
    case invalidArg = 3
    case outOfMemory = 4
    case needsExactM0 = 5
}

public enum NativeFogThemePalette: UInt32, Equatable, Hashable, Sendable {
    case alabaster = 0
    case alpine = 1
    case obsidian = 2
    case sunlight = 3
}

public struct NativeFogSdfViewportParams: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let defaultMapLibreFovRad: Double = 0.6435011087932844

    public let centerLatDeg: Double
    public let centerLonDeg: Double
    public let zoom: Double
    public let pitchRad: Double
    public let bearingRad: Double
    public let fovRad: Double
    public let viewportWidthPt: Double
    public let viewportHeightPt: Double
    public let overscanFactor: Double
    public let nearClippedProjColMajor: [Double]?
    public let gridSizePx: UInt32
    public let lodOverride: NativeFogUnionLod
    public let explicitFrustumBBox: NativeFogViewportBBox?

    public init(
        centerLatDeg: Double,
        centerLonDeg: Double,
        zoom: Double,
        pitchRad: Double,
        bearingRad: Double = 0.0,
        fovRad: Double = Self.defaultMapLibreFovRad,
        viewportWidthPt: Double,
        viewportHeightPt: Double,
        overscanFactor: Double = 1.6,
        nearClippedProjColMajor: [Double]? = nil,
        gridSizePx: UInt32 = 0,
        lodOverride: NativeFogUnionLod = .auto,
        explicitFrustumBBox: NativeFogViewportBBox? = nil
    ) {
        self.centerLatDeg = centerLatDeg
        self.centerLonDeg = centerLonDeg
        self.zoom = zoom
        self.pitchRad = pitchRad
        self.bearingRad = bearingRad
        self.fovRad = fovRad
        self.viewportWidthPt = viewportWidthPt
        self.viewportHeightPt = viewportHeightPt
        self.overscanFactor = overscanFactor
        self.nearClippedProjColMajor = nearClippedProjColMajor
        self.gridSizePx = gridSizePx
        self.lodOverride = lodOverride
        self.explicitFrustumBBox = explicitFrustumBBox
    }

    // INVARIANT: ADR-006 §5.2 — redact camera coordinates from logs.
    public var description: String {
        "NativeFogSdfViewportParams(grid=\(gridSizePx), lod=\(lodOverride.rawValue), overscan=\(overscanFactor))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogSdfGridMeta: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let anchorLatDeg: Double
    public let anchorLonDeg: Double
    public let widthMeters: Double
    public let heightMeters: Double
    public let metersPerTexel: Double
    public let dissolveWidthMeters: Double
    public let subtexelGuardMeters: Double
    public let minLatDeg: Double
    public let maxLatDeg: Double
    public let minLonDeg: Double
    public let maxLonDeg: Double
    public let widthPx: UInt32
    public let heightPx: UInt32
    public let resolvedLod: NativeFogUnionLod
    public let sourceRingCount: UInt32
    public let generationId: UInt64
    public let buildTimeUs: UInt64

    public init(
        anchorLatDeg: Double,
        anchorLonDeg: Double,
        widthMeters: Double,
        heightMeters: Double,
        metersPerTexel: Double,
        dissolveWidthMeters: Double,
        subtexelGuardMeters: Double,
        minLatDeg: Double,
        maxLatDeg: Double,
        minLonDeg: Double,
        maxLonDeg: Double,
        widthPx: UInt32,
        heightPx: UInt32,
        resolvedLod: NativeFogUnionLod,
        sourceRingCount: UInt32,
        generationId: UInt64,
        buildTimeUs: UInt64
    ) {
        self.anchorLatDeg = anchorLatDeg
        self.anchorLonDeg = anchorLonDeg
        self.widthMeters = widthMeters
        self.heightMeters = heightMeters
        self.metersPerTexel = metersPerTexel
        self.dissolveWidthMeters = dissolveWidthMeters
        self.subtexelGuardMeters = subtexelGuardMeters
        self.minLatDeg = minLatDeg
        self.maxLatDeg = maxLatDeg
        self.minLonDeg = minLonDeg
        self.maxLonDeg = maxLonDeg
        self.widthPx = widthPx
        self.heightPx = heightPx
        self.resolvedLod = resolvedLod
        self.sourceRingCount = sourceRingCount
        self.generationId = generationId
        self.buildTimeUs = buildTimeUs
    }

    public var description: String {
        "NativeFogSdfGridMeta(size=\(widthPx)x\(heightPx), lod=\(resolvedLod.rawValue), rings=\(sourceRingCount), gen=\(generationId), us=\(buildTimeUs))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogSdfBuildResult: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let r16fData: Data
    public let meta: NativeFogSdfGridMeta

    public init(r16fData: Data, meta: NativeFogSdfGridMeta) {
        self.r16fData = r16fData
        self.meta = meta
    }

    public var description: String {
        "NativeFogSdfBuildResult(bytes=\(r16fData.count), meta=\(meta))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogSdfDirtyRect: Equatable, Sendable {
    public let x0: UInt32
    public let y0: UInt32
    public let width: UInt32
    public let height: UInt32
    public let patchTimeUs: UInt64

    public init(x0: UInt32 = 0, y0: UInt32 = 0, width: UInt32 = 0, height: UInt32 = 0, patchTimeUs: UInt64 = 0) {
        self.x0 = x0
        self.y0 = y0
        self.width = width
        self.height = height
        self.patchTimeUs = patchTimeUs
    }
}

public struct NativeFogSdfPatchResult: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let status: NativeFogSdfStatus
    public let dirtyRect: NativeFogSdfDirtyRect
    public let dirtySubRectR16fData: Data
    public let meta: NativeFogSdfGridMeta?

    public init(
        status: NativeFogSdfStatus,
        dirtyRect: NativeFogSdfDirtyRect = NativeFogSdfDirtyRect(),
        dirtySubRectR16fData: Data = Data(),
        meta: NativeFogSdfGridMeta? = nil
    ) {
        self.status = status
        self.dirtyRect = dirtyRect
        self.dirtySubRectR16fData = dirtySubRectR16fData
        self.meta = meta
    }

    public var description: String {
        "NativeFogSdfPatchResult(status=\(status), dirty=\(dirtyRect.width)x\(dirtyRect.height), bytes=\(dirtySubRectR16fData.count))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogUnlockAnimInput: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latDeg: Double
    public let lonDeg: Double
    public let radiusMeters: Float
    public let elapsedMs: Float

    public init(latDeg: Double, lonDeg: Double, radiusMeters: Float = 140.0, elapsedMs: Float) {
        self.latDeg = latDeg
        self.lonDeg = lonDeg
        self.radiusMeters = radiusMeters
        self.elapsedMs = elapsedMs
    }

    public var description: String { "NativeFogUnlockAnimInput(<redacted>)" }
    public var debugDescription: String { description }
}

public struct NativeFogVolumetricTheme: Equatable, Sendable {
    public var sunlitCrestRgb: (Float, Float, Float)
    public var midtoneBodyRgb: (Float, Float, Float)
    public var shadedUnderbellyRgb: (Float, Float, Float)
    public var groundVeilRgba: (Float, Float, Float, Float)
    public var clearingThreshold: Float
    public var clearingSoftness: Float
    public var troughAlphaFloor: Float
    public var deckBaseHeightM: Float
    public var deckTopHeightM: Float
    public var sigmaExtinction: Float
    public var lightEnergyFloor: Float
    public var maxCloudAlpha: Float
    public var reliefPeekThrough: Float
    public var palette: NativeFogThemePalette
    public var isSunlightHud: Bool
    public var raymarchSteps: UInt32
    public var reduceMotion: Bool
    public var freezeWind: Bool

    public init(
        sunlitCrestRgb: (Float, Float, Float),
        midtoneBodyRgb: (Float, Float, Float),
        shadedUnderbellyRgb: (Float, Float, Float),
        groundVeilRgba: (Float, Float, Float, Float),
        clearingThreshold: Float = 0.34,
        clearingSoftness: Float = 0.30,
        troughAlphaFloor: Float = 0.22,
        deckBaseHeightM: Float = 58.0,
        deckTopHeightM: Float = 90.0,
        sigmaExtinction: Float = 0.048,
        lightEnergyFloor: Float = 0.38,
        maxCloudAlpha: Float = 0.94,
        reliefPeekThrough: Float = 0.0,
        palette: NativeFogThemePalette = .alabaster,
        isSunlightHud: Bool = false,
        raymarchSteps: UInt32 = 4,
        reduceMotion: Bool = false,
        freezeWind: Bool = false
    ) {
        self.sunlitCrestRgb = sunlitCrestRgb
        self.midtoneBodyRgb = midtoneBodyRgb
        self.shadedUnderbellyRgb = shadedUnderbellyRgb
        self.groundVeilRgba = groundVeilRgba
        self.clearingThreshold = clearingThreshold
        self.clearingSoftness = clearingSoftness
        self.troughAlphaFloor = troughAlphaFloor
        self.deckBaseHeightM = deckBaseHeightM
        self.deckTopHeightM = deckTopHeightM
        self.sigmaExtinction = sigmaExtinction
        self.lightEnergyFloor = lightEnergyFloor
        self.maxCloudAlpha = maxCloudAlpha
        self.reliefPeekThrough = reliefPeekThrough
        self.palette = palette
        self.isSunlightHud = isSunlightHud
        self.raymarchSteps = raymarchSteps
        self.reduceMotion = reduceMotion
        self.freezeWind = freezeWind
    }

    public static func == (lhs: NativeFogVolumetricTheme, rhs: NativeFogVolumetricTheme) -> Bool {
        lhs.sunlitCrestRgb == rhs.sunlitCrestRgb &&
            lhs.midtoneBodyRgb == rhs.midtoneBodyRgb &&
            lhs.shadedUnderbellyRgb == rhs.shadedUnderbellyRgb &&
            lhs.groundVeilRgba == rhs.groundVeilRgba &&
            lhs.clearingThreshold == rhs.clearingThreshold &&
            lhs.clearingSoftness == rhs.clearingSoftness &&
            lhs.troughAlphaFloor == rhs.troughAlphaFloor &&
            lhs.deckBaseHeightM == rhs.deckBaseHeightM &&
            lhs.deckTopHeightM == rhs.deckTopHeightM &&
            lhs.sigmaExtinction == rhs.sigmaExtinction &&
            lhs.lightEnergyFloor == rhs.lightEnergyFloor &&
            lhs.maxCloudAlpha == rhs.maxCloudAlpha &&
            lhs.reliefPeekThrough == rhs.reliefPeekThrough &&
            lhs.palette == rhs.palette &&
            lhs.isSunlightHud == rhs.isSunlightHud &&
            lhs.raymarchSteps == rhs.raymarchSteps &&
            lhs.reduceMotion == rhs.reduceMotion &&
            lhs.freezeWind == rhs.freezeWind
    }
}

public struct NativeFogCameraFrame: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let centerLatDeg: Double
    public let centerLonDeg: Double
    public let zoom: Double
    public let pitchRad: Double
    public let bearingRad: Double
    public let fovRad: Double
    public let viewportWidthPt: Double
    public let viewportHeightPt: Double
    public let windTimeSeconds: Double
    public let nearClippedProjColMajor: [Double]?
    public let unlockAnims: [NativeFogUnlockAnimInput]

    public init(
        centerLatDeg: Double,
        centerLonDeg: Double,
        zoom: Double,
        pitchRad: Double,
        bearingRad: Double = 0.0,
        fovRad: Double = NativeFogSdfViewportParams.defaultMapLibreFovRad,
        viewportWidthPt: Double,
        viewportHeightPt: Double,
        windTimeSeconds: Double = 0.0,
        nearClippedProjColMajor: [Double]? = nil,
        unlockAnims: [NativeFogUnlockAnimInput] = []
    ) {
        self.centerLatDeg = centerLatDeg
        self.centerLonDeg = centerLonDeg
        self.zoom = zoom
        self.pitchRad = pitchRad
        self.bearingRad = bearingRad
        self.fovRad = fovRad
        self.viewportWidthPt = viewportWidthPt
        self.viewportHeightPt = viewportHeightPt
        self.windTimeSeconds = windTimeSeconds
        self.nearClippedProjColMajor = nearClippedProjColMajor
        self.unlockAnims = unlockAnims
    }

    public var description: String { "NativeFogCameraFrame(unlocks=\(unlockAnims.count))" }
    public var debugDescription: String { description }
}

public struct NativeFogVolumetricUniforms: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let byteSize: Int = 288
    public static let floatCount: Int = 72

    public let rawBytes: Data
    public let floats: [Float]

    public init(rawBytes: Data, floats: [Float]) {
        self.rawBytes = rawBytes
        self.floats = floats
    }

    public var cameraAltitudeMeters: Float { floats.count > 2 ? floats[2] : 0 }
    public var scaledBaseHeightMeters: Float { floats.count > 3 ? floats[3] : 0 }
    public var scaledTopHeightMeters: Float { floats.count > 7 ? floats[7] : 0 }
    public var dissolveWidthMeters: Float { floats.count > 11 ? floats[11] : 0 }
    public var subtexelGuardMeters: Float { floats.count > 15 ? floats[15] : 0 }
    public var lightEnergyFloor: Float { floats.count > 52 ? floats[52] : 0 }
    public var maxCloudAlpha: Float { floats.count > 53 ? floats[53] : 0 }
    public var activeUnlockSlotCount: Int { floats.count > 54 ? Int(floats[54]) : 0 }
    public var isEnabled: Bool { floats.count > 55 ? floats[55] > 0.5 : false }

    public var description: String {
        "NativeFogVolumetricUniforms(bytes=\(rawBytes.count), enabled=\(isEnabled), unlocks=\(activeUnlockSlotCount))"
    }
    public var debugDescription: String { description }
}

public struct NativeFogSdfPairedResult: Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let status: NativeFogSdfStatus
    public let exactM0: NativeFogUnionResult?
    public let meta: NativeFogSdfGridMeta?
    public let r16fData: Data
    public let dirtyRect: NativeFogSdfDirtyRect
    public let geometryRevision: UInt64
    public let maskRevision: UInt64
    public var generationId: UInt64 { meta?.generationId ?? 0 }
    public var description: String { "NativeFogSdfPairedResult(status=\(status), gen=\(generationId))" }
    public var debugDescription: String { description }

    fileprivate static func empty(_ status: NativeFogSdfStatus) -> Self {
        Self(status: status, exactM0: nil, meta: nil, r16fData: Data(), dirtyRect: .init(),
             geometryRevision: 0, maskRevision: 0)
    }
}

internal final class FogSdfHandleBox: @unchecked Sendable {
    var paired = false
    weak var source: FogUnionHandleBox?
    var sourceRevision: UInt64 = 0
    let id: UInt64
    let lock = NSLock()
    var rawHandle: OpaquePointer?

    init(id: UInt64, rawHandle: OpaquePointer) {
        self.id = id
        self.rawHandle = rawHandle
    }
}

public final class NativeFogSdfSession: @unchecked Sendable {
    private let bridge: DlopenNativeCoreBridge
    private let box: FogSdfHandleBox

    internal init(bridge: DlopenNativeCoreBridge, box: FogSdfHandleBox) {
        self.bridge = bridge
        self.box = box
    }

    deinit {
        close()
    }

    public var isClosed: Bool {
        box.lock.lock()
        defer { box.lock.unlock() }
        return box.rawHandle == nil
    }

    public func currentView() throws -> NativeFogSdfBuildResult {
        try bridge.fogSdfSessionCurrentView(box: box)
    }

    public func buildPairedViewportR16f(unionSession: NativeFogUnionSession, viewport: NativeFogSdfViewportParams) throws -> NativeFogSdfPairedResult {
        try bridge.fogSdfPair(box: box, requested: unionSession.handleBox, viewport: viewport, cell: nil)
    }

    public func currentPairedView() throws -> NativeFogSdfPairedResult {
        try bridge.fogSdfPair(box: box, requested: nil, viewport: nil, cell: nil)
    }

    public func patchPairedHexR16f(unionSession: NativeFogUnionSession, cellId: UInt64) throws -> NativeFogSdfPairedResult {
        try bridge.fogSdfPair(box: box, requested: unionSession.handleBox, viewport: nil, cell: cellId)
    }

    public func buildViewportR16f(
        unionSession: NativeFogUnionSession,
        viewport: NativeFogSdfViewportParams
    ) throws -> NativeFogSdfBuildResult {
        try bridge.fogSdfSessionBuildViewportR16f(
            sdfBox: box,
            unionBox: unionSession.handleBox,
            viewport: viewport
        )
    }

    public func patchUnlockedHexR16f(
        unionSession: NativeFogUnionSession,
        centerLatDeg: Double,
        centerLonDeg: Double,
        vertexCoordsDeg: [(lat: Double, lon: Double)]? = nil
    ) throws -> NativeFogSdfPatchResult {
        try bridge.fogSdfSessionPatchUnlockedHexR16f(
            sdfBox: box,
            unionBox: unionSession.handleBox,
            centerLatDeg: centerLatDeg,
            centerLonDeg: centerLonDeg,
            vertexCoordsDeg: vertexCoordsDeg
        )
    }

    public func patchUnlockedHexR16f(
        unionSession: NativeFogUnionSession,
        centerLatDeg: Double,
        centerLonDeg: Double,
        vertexPoints: [RedactedGeoPoint]
    ) throws -> NativeFogSdfPatchResult {
        let coords = vertexPoints.map { (lat: $0.latDeg, lon: $0.lonDeg) }
        return try patchUnlockedHexR16f(
            unionSession: unionSession,
            centerLatDeg: centerLatDeg,
            centerLonDeg: centerLonDeg,
            vertexCoordsDeg: coords
        )
    }

    public func close() {
        bridge.fogSdfSessionClose(box: box)
    }
}

public enum NativeWorldTileStatus: Int32, Equatable, Sendable {
    case ok = 0
    case notFound = 1
    case invalidArg = 2
    case ioError = 3
    case corrupt = 4
    case outOfMemory = 5
}

public struct NativeWorldPackEntry: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let packId: String
    public let basemapPmtilesPath: String
    public let minLon: Double
    public let minLat: Double
    public let maxLon: Double
    public let maxLat: Double
    public let priorityRank: UInt32
    public let isClippedPoly: Bool
    public let isWorldBase: Bool

    public init(
        packId: String,
        basemapPmtilesPath: String,
        minLon: Double,
        minLat: Double,
        maxLon: Double,
        maxLat: Double,
        priorityRank: UInt32 = 0,
        isClippedPoly: Bool = false,
        isWorldBase: Bool = false
    ) {
        self.packId = packId
        self.basemapPmtilesPath = basemapPmtilesPath
        self.minLon = minLon
        self.minLat = minLat
        self.maxLon = maxLon
        self.maxLat = maxLat
        self.priorityRank = priorityRank
        self.isClippedPoly = isClippedPoly
        self.isWorldBase = isWorldBase
    }

    // INVARIANT: ADR-006 §5.2 — redact filesystem paths and geographic bboxes from logs.
    public var description: String {
        "NativeWorldPackEntry(packId=\(packId), priority=\(priorityRank), clipped=\(isClippedPoly), worldBase=\(isWorldBase))"
    }
    public var debugDescription: String { description }
}

public struct NativeWorldTileResult: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let status: NativeWorldTileStatus
    public let data: Data?
    public let generation: UInt64
    public let isGzipped: Bool
    public let wasMerged: Bool
    public let sourcePackCount: UInt16

    public init(
        status: NativeWorldTileStatus,
        data: Data? = nil,
        generation: UInt64 = 0,
        isGzipped: Bool = false,
        wasMerged: Bool = false,
        sourcePackCount: UInt16 = 0
    ) {
        self.status = status
        self.data = data
        self.generation = generation
        self.isGzipped = isGzipped
        self.wasMerged = wasMerged
        self.sourcePackCount = sourcePackCount
    }

    // INVARIANT: ADR-006 §5.2 — never dump raw tile payloads into logs.
    public var description: String {
        "NativeWorldTileResult(status=\(status), bytes=\(data?.count ?? 0), gen=\(generation), gzip=\(isGzipped), merged=\(wasMerged), packs=\(sourcePackCount))"
    }
    public var debugDescription: String { description }
}

internal enum WorldTileRouterLP64Layout {
    // tv_world_pack_entry_t (56 bytes, alignment 8):
    //   +0 pack_id, +8 basemap_pmtiles_path, +16 min_lon, +24 min_lat,
    //   +32 max_lon, +40 max_lat, +48 priority_rank, +52 is_clipped_poly,
    //   +53 is_world_base, +54 reserved[2]
    static let packEntrySize = 56
    static let packEntryAlignment = 8
    static let packIdOffset = 0
    static let pathOffset = 8
    static let minLonOffset = 16
    static let minLatOffset = 24
    static let maxLonOffset = 32
    static let maxLatOffset = 40
    static let priorityRankOffset = 48
    static let isClippedPolyOffset = 52
    static let isWorldBaseOffset = 53

    // tv_world_tile_result_t (32 bytes, alignment 8):
    //   +0 data, +8 len, +16 generation, +24 is_gzipped, +25 was_merged,
    //   +26 source_pack_count, +28 reserved
    static let tileResultSize = 32
    static let tileResultAlignment = 8
    static let resultDataOffset = 0
    static let resultLenOffset = 8
    static let resultGenerationOffset = 16
    static let resultIsGzippedOffset = 24
    static let resultWasMergedOffset = 25
    static let resultSourcePackCountOffset = 26
}

internal final class WorldTileRouterHandleBox: @unchecked Sendable {
    let id: UInt64
    let rwLock: UnsafeMutablePointer<pthread_rwlock_t>
    var rawHandle: OpaquePointer?

    init(id: UInt64, rawHandle: OpaquePointer) {
        self.id = id
        self.rawHandle = rawHandle
        let ptr = UnsafeMutablePointer<pthread_rwlock_t>.allocate(capacity: 1)
        pthread_rwlock_init(ptr, nil)
        self.rwLock = ptr
    }

    deinit {
        pthread_rwlock_destroy(rwLock)
        rwLock.deallocate()
    }
}

public final class NativeWorldTileRouterSession: @unchecked Sendable {
    private let bridge: DlopenNativeCoreBridge
    private let box: WorldTileRouterHandleBox

    internal init(bridge: DlopenNativeCoreBridge, box: WorldTileRouterHandleBox) {
        self.bridge = bridge
        self.box = box
    }

    deinit {
        close()
    }

    public var isClosed: Bool {
        pthread_rwlock_rdlock(box.rwLock)
        defer { pthread_rwlock_unlock(box.rwLock) }
        return box.rawHandle == nil
    }

    public func setPacks(_ packs: [NativeWorldPackEntry]) throws -> UInt64 {
        try bridge.worldTileRouterSetPacks(box: box, packs: packs)
    }

    public func getTile(z: UInt8, x: UInt32, y: UInt32) throws -> NativeWorldTileResult {
        try bridge.worldTileRouterGetTile(box: box, z: z, x: x, y: y)
    }

    public func generation() throws -> UInt64 {
        try bridge.worldTileRouterGeneration(box: box)
    }

    public func openFdCount() throws -> UInt32 {
        try bridge.worldTileRouterOpenFdCount(box: box)
    }

    public func maxOpenFiles() throws -> UInt32 {
        try bridge.worldTileRouterMaxOpenFiles(box: box)
    }

    public func close() {
        bridge.worldTileRouterClose(box: box)
    }
}

internal struct RoutingActorCacheKey: Equatable, Hashable, Sendable {
    let packDirectoryPath: String
    let routingTarPath: String
    let fileSize: UInt64
    let fileMtimeSeconds: Int64
    let fileMtimeNanoseconds: Int64
    let graphEpochId: String

    static func make(packDirectory: URL, graphEpochId: String) throws -> RoutingActorCacheKey {
        let stdPackDir = packDirectory.standardizedFileURL
        let routingTarURL = stdPackDir.appendingPathComponent("routing.tar").standardizedFileURL
        var st = stat()
        guard stat(routingTarURL.path, &st) == 0 else {
            throw NativeCoreBridgeError.nativeStatus(3)
        }
        #if canImport(Darwin)
        let mtimeSec = Int64(st.st_mtimespec.tv_sec)
        let mtimeNsec = Int64(st.st_mtimespec.tv_nsec)
        #else
        let mtimeSec = Int64(st.st_mtim.tv_sec)
        let mtimeNsec = Int64(st.st_mtim.tv_nsec)
        #endif
        return RoutingActorCacheKey(
            packDirectoryPath: stdPackDir.path,
            routingTarPath: routingTarURL.path,
            fileSize: UInt64(max(0, st.st_size)),
            fileMtimeSeconds: mtimeSec,
            fileMtimeNanoseconds: mtimeNsec,
            graphEpochId: graphEpochId
        )
    }
}

public enum IndexedRouteState: Sendable, Equatable {
    case current, busy, changed
}

// Mirrors AccessFile::matches and archive_current for the lifetime of one locked actor.
private struct IndexedFileIdentity: Equatable {
    let device: dev_t
    let inode: ino_t
    let size: off_t
    let changeSeconds, changeNanos, modifiedSeconds, modifiedNanos: Int64

    init?(_ path: String) {
        var info = stat()
        guard lstat(path, &info) == 0, (info.st_mode & mode_t(S_IFMT)) == mode_t(S_IFREG) else { return nil }
        device = info.st_dev
        inode = info.st_ino
        size = info.st_size
        #if canImport(Darwin)
        let change = info.st_ctimespec, modified = info.st_mtimespec
        #else
        let change = info.st_ctim, modified = info.st_mtim
        #endif
        changeSeconds = Int64(change.tv_sec)
        changeNanos = Int64(change.tv_nsec)
        modifiedSeconds = Int64(modified.tv_sec)
        modifiedNanos = Int64(modified.tv_nsec)
    }
}

internal final class CachedRoutingActor {
    let handle: OpaquePointer
    private let combinedPath: String
    private var pinned: [IndexedFileIdentity]?
    private var validated = false

    init(handle: OpaquePointer, combinedPath: String) {
        self.handle = handle
        self.combinedPath = combinedPath
    }

    // Only the indexed solve can replace the native index without reopening the actor.
    func invalidateIndex() { validated = false }

    func check(key: RoutingActorCacheKey, full: Bool, validate: () -> Bool) -> IndexedRouteState {
        func identities() -> [IndexedFileIdentity]? {
            guard let tar = IndexedFileIdentity(key.routingTarPath),
                  let sidecar = IndexedFileIdentity(key.routingTarPath + ".tvba"),
                  let assembled = IndexedFileIdentity(combinedPath),
                  let manifest = IndexedFileIdentity(key.packDirectoryPath + "/manifest.json") else { return nil }
            return [tar, sidecar, assembled, manifest]
        }
        guard !Task.isCancelled else { return .busy }
        guard let before = identities(), pinned == nil || pinned == before else { return .changed }
        if Thread.isMainThread {
            return !full && validated ? .current : .busy
        }
        validated = false
        // A lightweight worker check may renew a full proof, never establish one.
        guard full || pinned != nil, validate(), identities() == before else { return .changed }
        guard !Task.isCancelled else { return .busy }
        pinned = before
        validated = true
        return .current
    }
}

internal final class RoutingActorCache<Handle>: @unchecked Sendable {
    private let lock = NSLock()
    private var cachedKey: RoutingActorCacheKey?
    private var cachedHandle: Handle?
    private var cachedCloser: ((Handle) -> Void)?
    private var openCount = 0
    private var reuseCount = 0
    private var closeCount = 0

    deinit {
        invalidate()
    }

    var stats: (opens: Int, reuses: Int, closes: Int) {
        lock.lock()
        defer { lock.unlock() }
        return (openCount, reuseCount, closeCount)
    }

    func checkCurrentActor(
        key: RoutingActorCacheKey, revision: Int, waitForActor: Bool, body: (Handle) -> Bool
    ) -> IndexedRouteState {
        inspectCurrentActor(key: key, revision: revision, waitForActor: waitForActor) {
            body($0) ? .current : .changed
        }
    }

    func inspectCurrentActor(
        key: RoutingActorCacheKey, revision: Int, waitForActor: Bool, body: (Handle) -> IndexedRouteState
    ) -> IndexedRouteState {
        if waitForActor && !Thread.isMainThread {
            lock.lock()
        } else if !lock.try() {
            return .busy
        }
        defer { lock.unlock() }
        guard openCount == revision, cachedKey == key, let handle = cachedHandle else { return .changed }
        return body(handle)
    }

    func withActor<T>(
        key: RoutingActorCacheKey,
        open: () throws -> Handle,
        close: @escaping (Handle) -> Void,
        body: (Handle) throws -> T
    ) throws -> T {
        try withActorRevision(key: key, open: open, close: close) { handle, _ in try body(handle) }
    }

    func withActorRevision<T>(
        key: RoutingActorCacheKey,
        open: () throws -> Handle,
        close: @escaping (Handle) -> Void,
        body: (Handle, Int) throws -> T
    ) throws -> T {
        lock.lock()
        defer { lock.unlock() }
        if cachedKey == key, let existing = cachedHandle {
            reuseCount += 1
            return try body(existing, openCount)
        }
        closeLocked()
        let opened = try open()
        cachedKey = key
        cachedHandle = opened
        cachedCloser = close
        openCount += 1
        return try body(opened, openCount)
    }

    func invalidate() {
        lock.lock()
        defer { lock.unlock() }
        closeLocked()
    }

    private func closeLocked() {
        if let oldHandle = cachedHandle, let oldCloser = cachedCloser {
            cachedKey = nil
            cachedHandle = nil
            cachedCloser = nil
            oldCloser(oldHandle)
            closeCount += 1
        }
    }
}

public protocol NativeCoreBridging: Sendable {
    func abiSnapshot() throws -> NativeCoreABISnapshot
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64
    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double)
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64
    func gridDiskK1(_ cell: UInt64) throws -> [UInt64]
    func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data
    func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]]
    func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64]
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64]
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack]
    func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint]
    func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint]
    func bicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        profile: NativeBicycleRoutingProfile
    ) throws -> [RedactedGeoPoint]
    func bicycleRouteCandidates(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences
    ) throws -> [[RedactedGeoPoint]]
    func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage
    ) throws -> NativeRouteResult
    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats
    func evictCachedRouteActor()
    func openWal(path: String) throws -> UInt64
    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws
    func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult
    func closeWal(handle: UInt64) throws
    func batchResolveFogCells(_ cellIds: [UInt64]) throws -> [FogCellResolved]
    func makeFogUnionSession(defaultStyle: NativeFogUnionStyle) throws -> NativeFogUnionSession
    func buildExactSharpHexFogUnion(
        vertexLatsDeg: [Double],
        vertexLonsDeg: [Double],
        cellVertexOffsets: [UInt32],
        viewport: NativeFogViewportBBox?,
        maxFacets: UInt32?,
        emitGeoJson: Bool
    ) throws -> NativeFogUnionResult
    func buildExactSharpHexFogUnion(
        cellBoundaries: [[(lat: Double, lon: Double)]],
        viewport: NativeFogViewportBBox?,
        maxFacets: UInt32?,
        emitGeoJson: Bool
    ) throws -> NativeFogUnionResult
    func buildDemReliefV2(
        samples: [NativeDemSample],
        options: NativeDemReliefV2Options
    ) throws -> NativeDemReliefV2Output
    func makeWorldTileRouter(maxOpenFiles: UInt32) throws -> NativeWorldTileRouterSession
    func volumetricFogSdfAbiVersion() throws -> UInt32
    func volumetricFogDissolveWidthMeters(zoom: Double) throws -> Double
    func defaultVolumetricFogTheme(_ palette: NativeFogThemePalette) throws -> NativeFogVolumetricTheme
    func buildVolumetricNoise3dRgba8(sizePx: UInt32, seed: UInt32) throws -> Data
    func makeFogSdfSession() throws -> NativeFogSdfSession
    func computeVolumetricFrameUniforms(
        sdfMeta: NativeFogSdfGridMeta?,
        camera: NativeFogCameraFrame,
        theme: NativeFogVolumetricTheme
    ) throws -> NativeFogVolumetricUniforms
    func close()
}

public extension NativeCoreBridging {
    func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] { throw NativeCoreBridgeError.unavailable }
    func bicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        profile: NativeBicycleRoutingProfile
    ) throws -> [RedactedGeoPoint] {
        try bicycleRoute(packDirectory: packDirectory, waypoints: waypoints)
    }
    func bicycleRouteCandidates(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences
    ) throws -> [[RedactedGeoPoint]] {
        [try bicycleRoute(packDirectory: packDirectory, waypoints: waypoints, profile: preferences.profile)]
    }
    func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage
    ) throws -> NativeRouteResult {
        let candidates = try bicycleRouteCandidates(
            packDirectory: packDirectory,
            waypoints: waypoints,
            preferences: preferences
        )
        guard let primary = candidates.first else {
            throw NativeCoreBridgeError.unavailable
        }
        return NativeRouteResult(points: primary, maneuvers: [])
    }
    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        throw NativeCoreBridgeError.unavailable
    }
    func evictCachedRouteActor() {}
    func openWal(path: String) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws { throw NativeCoreBridgeError.unavailable }
    func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult { throw NativeCoreBridgeError.unavailable }
    func closeWal(handle: UInt64) throws { throw NativeCoreBridgeError.unavailable }
    func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint] { throw NativeCoreBridgeError.unavailable }
    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { throw NativeCoreBridgeError.unavailable }
    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
    func gridDiskK1(_ cell: UInt64) throws -> [UInt64] { [cell] }
    func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data { throw NativeCoreBridgeError.unavailable }
    func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]] { throw NativeCoreBridgeError.unavailable }
    func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification {
        NativeTrackClassification(
            integrityFlag: .clean,
            segments: [],
            pointDiscarded: Array(repeating: false, count: points.count),
            suspectedMotorizedCount: 0,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
    }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] { throw NativeCoreBridgeError.unavailable }
    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64] {
        try trackToCells(points, resolution: resolution)
    }
    func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack { throw NativeCoreBridgeError.unavailable }
    func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] { throw NativeCoreBridgeError.unavailable }
    func batchResolveFogCells(_ cellIds: [UInt64]) throws -> [FogCellResolved] {
        if cellIds.isEmpty { return [] }
        throw NativeCoreBridgeError.unavailable
    }
    func makeFogUnionSession(defaultStyle: NativeFogUnionStyle = .sharpHex) throws -> NativeFogUnionSession {
        throw NativeCoreBridgeError.unavailable
    }
    func buildExactSharpHexFogUnion(
        vertexLatsDeg: [Double],
        vertexLonsDeg: [Double],
        cellVertexOffsets: [UInt32],
        viewport: NativeFogViewportBBox? = nil,
        maxFacets: UInt32? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        throw NativeCoreBridgeError.unavailable
    }
    func buildExactSharpHexFogUnion(
        cellBoundaries: [[(lat: Double, lon: Double)]],
        viewport: NativeFogViewportBBox? = nil,
        maxFacets: UInt32? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        let flattened = try DlopenNativeCoreBridge.flattenCellBoundaries(cellBoundaries)
        return try buildExactSharpHexFogUnion(
            vertexLatsDeg: flattened.lats,
            vertexLonsDeg: flattened.lons,
            cellVertexOffsets: flattened.offsets,
            viewport: viewport,
            maxFacets: maxFacets,
            emitGeoJson: emitGeoJson
        )
    }
    func buildExactSharpHexFogUnion(
        cellBoundaries: [[RedactedGeoPoint]],
        viewport: NativeFogViewportBBox? = nil,
        maxFacets: UInt32? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        let tupleBoundaries = cellBoundaries.map { ring in
            ring.map { (lat: $0.latDeg, lon: $0.lonDeg) }
        }
        return try buildExactSharpHexFogUnion(
            cellBoundaries: tupleBoundaries,
            viewport: viewport,
            maxFacets: maxFacets,
            emitGeoJson: emitGeoJson
        )
    }
    func buildDemReliefV2(
        samples: [NativeDemSample],
        options: NativeDemReliefV2Options
    ) throws -> NativeDemReliefV2Output {
        throw NativeCoreBridgeError.unavailable
    }
    func makeWorldTileRouter(maxOpenFiles: UInt32 = 16) throws -> NativeWorldTileRouterSession {
        throw NativeCoreBridgeError.unavailable
    }
    func volumetricFogSdfAbiVersion() throws -> UInt32 {
        throw NativeCoreBridgeError.unavailable
    }
    func volumetricFogDissolveWidthMeters(zoom: Double) throws -> Double {
        throw NativeCoreBridgeError.unavailable
    }
    func defaultVolumetricFogTheme(_ palette: NativeFogThemePalette) throws -> NativeFogVolumetricTheme {
        throw NativeCoreBridgeError.unavailable
    }
    func buildVolumetricNoise3dRgba8(sizePx: UInt32 = 64, seed: UInt32 = 0x54564647) throws -> Data {
        throw NativeCoreBridgeError.unavailable
    }
    func makeFogSdfSession() throws -> NativeFogSdfSession {
        throw NativeCoreBridgeError.unavailable
    }
    func computeVolumetricFrameUniforms(
        sdfMeta: NativeFogSdfGridMeta? = nil,
        camera: NativeFogCameraFrame,
        theme: NativeFogVolumetricTheme
    ) throws -> NativeFogVolumetricUniforms {
        throw NativeCoreBridgeError.unavailable
    }
}

public final class DlopenNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
    private typealias Uint32Fn = @convention(c) () -> UInt32

    // INVARIANT: ADR-003 §2.3 — readers-writer lock lets concurrent 1Hz WAL fsync, Valhalla routing, and ZIP imports run without mutual exclusion while close() waits for in-flight calls.
    private let rwLock: UnsafeMutablePointer<pthread_rwlock_t>
    private var handle: UnsafeMutableRawPointer?
    // INVARIANT: Lock ordering is strictly rwLock -> routeActorCache.lock / FogUnionHandleBox.lock -> activeFogBoxesLock; close() destroys handles before dlclose().
    private let routeActorCache = RoutingActorCache<CachedRoutingActor>()
    private let activeFogBoxesLock = NSLock()
    private var nextFogBoxId: UInt64 = 1
    private var activeFogBoxes: [UInt64: FogUnionHandleBox] = [:]
    private let activeFogSdfBoxesLock = NSLock()
    private var nextFogSdfBoxId: UInt64 = 1
    private var activeFogSdfBoxes: [UInt64: FogSdfHandleBox] = [:]
    private let activeWorldRouterBoxesLock = NSLock()
    private var nextWorldRouterBoxId: UInt64 = 1
    private var activeWorldRouterBoxes: [UInt64: WorldTileRouterHandleBox] = [:]
    private var memoryWarningObserver: NSObjectProtocol?
    internal var allowRouteV2Symbol: Bool = true
    internal var allowRouteV3Symbol: Bool = true

    internal var routeActorCacheStats: (opens: Int, reuses: Int, closes: Int) {
        routeActorCache.stats
    }

    public func evictCachedRouteActor() {
        invalidateCachedRouteActor()
    }

    public func invalidateCachedRouteActor() {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        guard handle != nil else { return }
        routeActorCache.invalidate()
    }

    public init(libraryPath: String) throws {
        guard !libraryPath.isEmpty else {
            throw NativeCoreBridgeError.libraryOpenFailed("Empty library path")
        }
        guard let opened = dlopen(libraryPath, RTLD_NOW | RTLD_LOCAL) else {
            let reason = dlerror().map { String(cString: $0) } ?? "unknown dlopen error"
            throw NativeCoreBridgeError.libraryOpenFailed(reason)
        }
        let lockPtr = UnsafeMutablePointer<pthread_rwlock_t>.allocate(capacity: 1)
        guard pthread_rwlock_init(lockPtr, nil) == 0 else {
            lockPtr.deallocate()
            dlclose(opened)
            throw NativeCoreBridgeError.unavailable
        }
        self.rwLock = lockPtr
        self.handle = opened
        do {
            let snap = try abiSnapshot()
            if !snap.isCompatible {
                close()
                throw NativeCoreBridgeError.incompatibleABI(snap)
            }
        } catch {
            close()
            throw error
        }
        #if canImport(UIKit)
        // INVARIANT: Single-pack 16 MiB Valhalla pthread stack eviction on iOS memory pressure.
        self.memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: nil
        ) { [weak self] _ in
            self?.invalidateCachedRouteActor()
        }
        #endif
    }

    deinit {
        if let memoryWarningObserver {
            NotificationCenter.default.removeObserver(memoryWarningObserver)
        }
        close()
        pthread_rwlock_destroy(rwLock)
        rwLock.deallocate()
    }

    public func abiSnapshot() throws -> NativeCoreABISnapshot {
        try withLibrary { lib in
            let recAbi = try resolveUint32(lib, symbol: "tv_rec_abi_version")
            let recH3 = try resolveUint32(lib, symbol: "tv_rec_h3_pin_major")
            let routeAbi = try resolveUint32(lib, symbol: "tv_route_abi_version")
            let fogAbi = try resolveUint32(lib, symbol: "tv_fog_abi_version")
            let fogH3 = try resolveUint32(lib, symbol: "tv_fog_h3_pin_major")
            return NativeCoreABISnapshot(
                recAbiVersion: recAbi,
                recH3PinMajor: recH3,
                routeAbiVersion: routeAbi,
                fogAbiVersion: fogAbi,
                fogH3PinMajor: fogH3
            )
        }
    }

    private func withLibrary<T>(_ body: (UnsafeMutableRawPointer) throws -> T) throws -> T {
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }
        guard let handle else { throw NativeCoreBridgeError.bridgeClosed }
        return try body(handle)
    }

    private func symbol<T>(_ library: UnsafeMutableRawPointer, _ name: String, as type: T.Type) throws -> T {
        guard let address = dlsym(library, name) else { throw NativeCoreBridgeError.missingSymbol(name) }
        return unsafeBitCast(address, to: T.self)
    }

    private func check(_ status: Int32) throws {
        if status != 0 { throw NativeCoreBridgeError.nativeStatus(status) }
    }

    public func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        typealias Fn = @convention(c) (Double, Double, Int32, UnsafeMutablePointer<UInt64>) -> Int32
        return try withLibrary { lib in
            var cell: UInt64 = 0
            let convert = try symbol(lib, "tv_rec_lat_lng_to_cell", as: Fn.self)
            try check(convert(lat, lon, resolution, &cell))
            return cell
        }
    }

    public func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
        typealias Fn = @convention(c) (UInt64, UnsafeMutablePointer<Double>, UnsafeMutablePointer<Double>) -> Int32
        return try withLibrary { lib in
            var lat = 0.0, lon = 0.0
            let center = try symbol(lib, "tv_rec_cell_to_lat_lng", as: Fn.self)
            try check(center(cell, &lat, &lon))
            return (lat, lon)
        }
    }

    public func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        typealias Fn = @convention(c) (UInt64, Int32, UnsafeMutablePointer<UInt64>) -> Int32
        return try withLibrary { lib in
            var parent: UInt64 = 0
            let convert = try symbol(lib, "tv_rec_cell_to_parent", as: Fn.self)
            try check(convert(cell, resolution, &parent))
            return parent
        }
    }

    public func gridDiskK1(_ cell: UInt64) throws -> [UInt64] {
        typealias Fn = @convention(c) (UInt64, UnsafeMutablePointer<UInt64>, Int, UnsafeMutablePointer<Int>) -> Int32
        return try withLibrary { lib in
            var cells = [UInt64](repeating: 0, count: 7)
            var count = 0
            let disk = try symbol(lib, "tv_rec_grid_disk_k1", as: Fn.self)
            try cells.withUnsafeMutableBufferPointer { buf in
                try check(disk(cell, buf.baseAddress!, 7, &count))
            }
            return Array(cells.prefix(min(count, 7)))
        }
    }

    #if canImport(RecABI)
    public func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data {
        typealias Fn = @convention(c) (UnsafePointer<UInt8>?, Int, Int, UnsafeMutablePointer<tv_rec_buffer_t>) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_buffer_t>) -> Void
        guard data.count >= 4, maxOutputBytes > 0, maxOutputBytes <= 64 * 1024 * 1024 else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        return try withLibrary { lib in
            let decompress = try symbol(lib, "tv_rec_zstd_decompress", as: Fn.self)
            let free = try symbol(lib, "tv_rec_buffer_free", as: Free.self)
            var out = tv_rec_buffer_t()
            defer { free(&out) }
            let status: tv_rec_status_t = data.withUnsafeBytes { raw in
                let ptr = raw.bindMemory(to: UInt8.self).baseAddress
                return decompress(ptr, data.count, maxOutputBytes, &out)
            }
            try check(Int32(status.rawValue))
            guard let ptr = out.data, out.len > 0 else { return Data() }
            return Data(bytes: ptr, count: out.len)
        }
    }
    #endif

    public func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] {
        typealias Fn = @convention(c) (UnsafePointer<Int64>?, Int, Int32, Int32,
            UnsafeMutablePointer<UnsafeMutablePointer<UInt64>?>, UnsafeMutablePointer<Int>) -> Int32
        typealias Free = @convention(c) (UnsafeMutablePointer<UInt64>?) -> Void
        guard points.count <= 250_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
        var words = [Int64]()
        words.reserveCapacity(points.count * 8)
        for point in points { point.appendWords(to: &words) }
        return try withLibrary { lib in
            let convert = try symbol(lib, "tv_rec_track_words_to_cells", as: Fn.self)
            let free = try symbol(lib, "tv_rec_cellset_free", as: Free.self)
            var cells: UnsafeMutablePointer<UInt64>?
            var count = 0
            try check(convert(words, words.count, resolution, 0, &cells, &count))
            defer { free(cells) }
            return Array(UnsafeBufferPointer(start: cells, count: count))
        }
    }

    private func importTracks(fd: Int32, format: Int32) throws -> [NativeParsedTrack] {
        typealias Callback = @convention(c) (Int32, UnsafePointer<Int64>?, Int, UnsafeMutableRawPointer?) -> Int32
        typealias Fn = @convention(c) (Int32, Int32, Callback, UnsafeMutableRawPointer?) -> Int32
        return try withLibrary { lib in
            let read = try symbol(lib, "tv_rec_import_track_words_fd", as: Fn.self)
            var tracks = [NativeParsedTrack]()
            let status = withUnsafeMutablePointer(to: &tracks) { result in
                read(fd, format, { code, words, count, context in
                    guard let context, let format = NativeImportFormat(rawValue: code),
                          count >= 0, count % 8 == 0, count == 0 || words != nil else { return 4 }
                    let data = UnsafeBufferPointer(start: words, count: count)
                    let points = stride(from: 0, to: count, by: 8).map { i in
                        NativeTrackPoint(timestampMs: data[i], lat: Double(bitPattern: UInt64(bitPattern: data[i+1])),
                            lon: Double(bitPattern: UInt64(bitPattern: data[i+2])),
                            altitude: Float(bitPattern: UInt32(truncatingIfNeeded: data[i+3])),
                            accuracy: Float(bitPattern: UInt32(truncatingIfNeeded: data[i+4])),
                            speed: Float(bitPattern: UInt32(truncatingIfNeeded: data[i+5])),
                            segment: UInt32(truncatingIfNeeded: data[i+6]), flags: UInt32(truncatingIfNeeded: data[i+7]))
                    }
                    context.assumingMemoryBound(to: [NativeParsedTrack].self).pointee.append(
                        NativeParsedTrack(format: format, points: points))
                    return 0
                }, result)
            }
            try check(status)
            return tracks
        }
    }

    public func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack {
        let tracks = try importTracks(fd: fd, format: format.rawValue)
        guard tracks.count == 1 else { throw NativeCoreBridgeError.nativeStatus(4) }
        return tracks[0]
    }

    public func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] {
        try importTracks(fd: fd, format: 0)
    }

    #if canImport(RecABI)
    private func preSampleElevations(
        _ points: [NativeTrackPoint],
        elevationProvider: NativeElevationProvider?
    ) -> [SIMD2<Double>: Double] {
        // INVARIANT: Region Pack DEM lookup may call back into this bridge for H3; sample before acquiring library lock.
        var elevations = [SIMD2<Double>: Double]()
        guard let elevationProvider else { return elevations }
        for point in points {
            let key = SIMD2(point.lat, point.lon)
            if elevations[key] == nil, let height = elevationProvider(point.lat, point.lon), height.isFinite {
                elevations[key] = height
            }
        }
        return elevations
    }

    public func trackToCells(
        _ points: [NativeTrackPoint],
        resolution: Int32,
        confirmedDescent: Bool,
        elevationProvider: NativeElevationProvider?
    ) throws -> [UInt64] {
        typealias Fn = @convention(c) (
            UnsafePointer<tv_rec_gps_fix_t>?, Int, Int32, Int32,
            tv_rec_elevation_fn?, UnsafeMutableRawPointer?,
            UnsafeMutablePointer<UnsafeMutablePointer<UInt64>?>, UnsafeMutablePointer<Int>
        ) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<UInt64>?) -> Void
        guard points.count <= 250_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
        if points.isEmpty { return [] }
        var elevations = preSampleElevations(points, elevationProvider: elevationProvider)
        let hasDem = !elevations.isEmpty
        let lookup: tv_rec_elevation_fn = { lat, lon, context, out in
            guard let context, let out,
                  let height = context.assumingMemoryBound(to: [SIMD2<Double>: Double].self).pointee[SIMD2(lat, lon)]
            else { return 0 }
            out.pointee = height
            return 1
        }
        return try withLibrary { lib in
            let convert = try symbol(lib, "tv_rec_track_to_cells_with_elevation", as: Fn.self)
            let free = try symbol(lib, "tv_rec_cellset_free", as: Free.self)
            var cells: UnsafeMutablePointer<UInt64>?
            var count = 0
            let status = withUnsafeMutablePointer(to: &elevations) { context in
                convert(
                    points.map(\.gpsFix),
                    points.count,
                    resolution,
                    confirmedDescent ? 1 : 0,
                    hasDem ? lookup : nil,
                    hasDem ? context : nil,
                    &cells,
                    &count
                )
            }
            defer { free(cells) }
            try check(Int32(status.rawValue))
            return Array(UnsafeBufferPointer(start: cells, count: count))
        }
    }

    public func classifyTrack(
        _ points: [NativeTrackPoint],
        elevationProvider: NativeElevationProvider?
    ) throws -> NativeTrackClassification {
        typealias Classify = @convention(c) (
            UnsafePointer<tv_rec_gps_fix_t>?, Int, tv_rec_elevation_fn?,
            UnsafeMutableRawPointer?, UnsafeMutablePointer<tv_rec_anticheat_result_t>
        ) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_anticheat_result_t>) -> Void
        guard points.count <= 250_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
        if points.isEmpty {
            return NativeTrackClassification(
                integrityFlag: .clean,
                segments: [],
                pointDiscarded: [],
                suspectedMotorizedCount: 0,
                teleportBreakCount: 0,
                unverifiedNoTimestampCount: 0
            )
        }
        var elevations = preSampleElevations(points, elevationProvider: elevationProvider)
        let hasDem = !elevations.isEmpty
        let lookup: tv_rec_elevation_fn = { lat, lon, context, out in
            guard let context, let out,
                  let height = context.assumingMemoryBound(to: [SIMD2<Double>: Double].self).pointee[SIMD2(lat, lon)]
            else { return 0 }
            out.pointee = height
            return 1
        }
        return try withLibrary { lib in
            let classify = try symbol(lib, "tv_rec_classify_segments", as: Classify.self)
            let free = try symbol(lib, "tv_rec_anticheat_result_free", as: Free.self)
            var output = tv_rec_anticheat_result_t()
            defer { free(&output) }
            let status = withUnsafeMutablePointer(to: &elevations) { context in
                classify(points.map(\.gpsFix), points.count, hasDem ? lookup : nil, hasDem ? context : nil, &output)
            }
            try check(Int32(status.rawValue))
            let discarded = UnsafeBufferPointer(start: output.point_discarded, count: output.point_count).map { $0 != 0 }
            var unverifiedNoTs = 0
            let segments: [NativeClassifiedSegment] = UnsafeBufferPointer(start: output.segments, count: output.segment_count).map { seg in
                let cls = NativeSegmentClass(rawValue: Int32(seg.classification.rawValue)) ?? .clean
                if cls == .unverifiedNoTimestamp { unverifiedNoTs += 1 }
                return NativeClassifiedSegment(
                    startIndex: seg.start_index,
                    endIndex: seg.end_index,
                    classification: cls,
                    maxSpeedKmh: seg.max_speed_kmh,
                    avgGradePct: seg.avg_grade_pct,
                    distanceMeters: seg.distance_m
                )
            }
            let flag: NativeIntegrityFlag = output.suspected_motorized_count > 0 ? .trimmedMotorized : .clean
            return NativeTrackClassification(
                integrityFlag: flag,
                segments: segments,
                pointDiscarded: discarded,
                suspectedMotorizedCount: Int(output.suspected_motorized_count),
                teleportBreakCount: Int(output.teleport_break_count),
                unverifiedNoTimestampCount: unverifiedNoTs
            )
        }
    }

    public func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]] {
        let classification = try classifyTrack(points, elevationProvider: elevationProvider)
        var batches = [[NativeTrackPoint]]()
        var batch = [NativeTrackPoint]()
        var previousIndex: Int?
        for segment in classification.segments {
            guard segment.classification == .clean ||
                    segment.classification == .interpolatedGap ||
                    segment.classification == .unverifiedNoTimestamp else { continue }
            if previousIndex != segment.startIndex, !batch.isEmpty {
                batches.append(batch)
                batch = []
            }
            for i in segment.startIndex..<segment.endIndex where !classification.pointDiscarded[i] && i != previousIndex {
                batch.append(points[i])
                previousIndex = i
            }
        }
        if !batch.isEmpty { batches.append(batch) }
        return batches
    }

    public func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] {
        try bicycleRoute(packDirectory: packDirectory, waypoints: waypoints, profile: .defaultBicycle)
    }

    public func bicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        profile: NativeBicycleRoutingProfile
    ) throws -> [RedactedGeoPoint] {
        let candidates = try bicycleRouteCandidates(
            packDirectory: packDirectory,
            waypoints: waypoints,
            preferences: NativeRoutingPreferences(profile: profile)
        )
        guard let primary = candidates.first else {
            throw NativeCoreBridgeError.unavailable
        }
        return primary
    }

    public func bicycleRouteCandidates(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences
    ) throws -> [[RedactedGeoPoint]] {
        struct Metadata: Decodable { let graph_epoch_id: String }
        let metadata = try JSONDecoder().decode(
            Metadata.self,
            from: Data(contentsOf: packDirectory.appendingPathComponent("manifest.json"))
        )
        let cacheKey = try RoutingActorCacheKey.make(
            packDirectory: packDirectory,
            graphEpochId: metadata.graph_epoch_id
        )
        let destination = packDirectory.appendingPathComponent("routing")
        try FileManager.default.createDirectory(at: destination, withIntermediateDirectories: true)

        return try withLibrary { lib in
            typealias Assemble = @convention(c) (
                UnsafePointer<tv_route_pack_input_t>, Int, UnsafePointer<CChar>, UInt64, UInt64,
                UnsafeMutablePointer<tv_route_assembly_result_t>
            ) -> tv_route_status_t
            typealias Open = @convention(c) (UnsafePointer<CChar>, UnsafeMutablePointer<OpaquePointer?>) -> tv_route_status_t
            typealias Close = @convention(c) (OpaquePointer) -> Void
            typealias RouteV1 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_request_t>, UnsafeMutablePointer<tv_route_response_t>
            ) -> tv_route_status_t
            typealias RouteV2 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_coord_t>?, Int, UnsafePointer<tv_route_options_v2_t>?,
                UnsafeMutablePointer<tv_route_response_t>?, UnsafeMutablePointer<tv_route_response_t>?,
                UnsafeMutablePointer<UInt32>?
            ) -> tv_route_status_t
            typealias Free = @convention(c) (UnsafeMutablePointer<tv_route_response_t>) -> Void

            let assemble = try symbol(lib, "tv_route_assemble_packs", as: Assemble.self)
            let openActor = try symbol(lib, "tv_route_actor_open", as: Open.self)
            let closeActor = try symbol(lib, "tv_route_actor_close", as: Close.self)
            let freeResp = try symbol(lib, "tv_route_response_free", as: Free.self)

            return try routeActorCache.withActor(
                key: cacheKey,
                open: {
                    var output = tv_route_assembly_result_t()
                    try cacheKey.routingTarPath.withCString { path in
                        try metadata.graph_epoch_id.withCString { epoch in
                            var pack = tv_route_pack_input_t(tar_path: path, graph_epoch_id: epoch)
                            try self.check(Int32(assemble(&pack, 1, destination.path, 0, 0, &output).rawValue))
                        }
                    }
                    var opened: OpaquePointer?
                    return try withUnsafeBytes(of: &output.combined_tar_path) {
                        let path = $0.bindMemory(to: CChar.self).baseAddress!
                        try self.check(Int32(openActor(path, &opened).rawValue))
                        guard let opened else { throw NativeCoreBridgeError.unavailable }
                        return CachedRoutingActor(handle: opened, combinedPath: String(cString: path))
                    }
                },
                close: { closeActor($0.handle) },
                body: { session in
                    let actor = session.handle
                    let coords = waypoints.map { tv_route_coord_t(lat: $0.latDeg, lon: $0.lonDeg) }
                    if allowRouteV2Symbol, let rawV2 = dlsym(lib, "tv_route_actor_route_v2") {
                        let routeV2 = unsafeBitCast(rawV2, to: RouteV2.self)
                        var primary = tv_route_response_t()
                        var alternates = [tv_route_response_t](
                            repeating: tv_route_response_t(),
                            count: NativeRoutingPreferences.maxSupportedAlternates
                        )
                        var altCount: UInt32 = 0
                        defer {
                            freeResp(&primary)
                            for idx in alternates.indices {
                                freeResp(&alternates[idx])
                            }
                        }
                        var opts = tv_route_options_v2_t(
                            struct_size: UInt32(MemoryLayout<tv_route_options_v2_t>.size),
                            bike_costing: preferences.profile.cCosting,
                            road_pref: preferences.roadPreference.cRoadPref,
                            opt_mode: preferences.optimization.cOptMode,
                            search_cutoff_m: 500,
                            steps_factor: 50,
                            max_alternates: UInt32(preferences.maxAlternates),
                            flags: 0
                        )
                        try coords.withUnsafeBufferPointer { coordBuf in
                            try alternates.withUnsafeMutableBufferPointer { altBuf in
                                try withUnsafeMutablePointer(to: &altCount) { altCountPtr in
                                    let status = Int32(routeV2(
                                        actor,
                                        coordBuf.baseAddress,
                                        coordBuf.count,
                                        &opts,
                                        &primary,
                                        preferences.maxAlternates > 0 ? altBuf.baseAddress : nil,
                                        preferences.maxAlternates > 0 ? altCountPtr : nil
                                    ).rawValue)
                                    try self.check(status)
                                }
                            }
                        }
                        var routes: [[RedactedGeoPoint]] = []
                        routes.reserveCapacity(1 + Int(min(altCount, UInt32(NativeRoutingPreferences.maxSupportedAlternates))))
                        let primaryPts = UnsafeBufferPointer(start: primary.geometry_points, count: Int(primary.point_count)).map {
                            RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon)
                        }
                        routes.append(primaryPts)
                        let validAltCount = Int(min(altCount, UInt32(NativeRoutingPreferences.maxSupportedAlternates)))
                        for idx in 0..<validAltCount where alternates[idx].point_count > 0 {
                            let altPts = UnsafeBufferPointer(
                                start: alternates[idx].geometry_points,
                                count: Int(alternates[idx].point_count)
                            ).map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
                            routes.append(altPts)
                        }
                        return routes
                    }

                    // INVARIANT: Graceful fallback to v1 tv_route_actor_route on older TraVerseNativeCore binaries.
                    let routeV1 = try self.symbol(lib, "tv_route_actor_route", as: RouteV1.self)
                    var result = tv_route_response_t()
                    defer { freeResp(&result) }
                    try coords.withUnsafeBufferPointer {
                        var request = tv_route_request_t(
                            waypoints: $0.baseAddress,
                            waypoint_count: $0.count,
                            costing: preferences.profile.cCosting,
                            search_cutoff_m: 500,
                            steps_factor: 50
                        )
                        var status = Int32(routeV1(actor, &request, &result).rawValue)
                        if status == Int32(TV_ROUTE_ERR_INVALID_ARG.rawValue), preferences.profile != .defaultBicycle {
                            request.costing = TV_ROUTE_COSTING_BICYCLE
                            status = Int32(routeV1(actor, &request, &result).rawValue)
                        }
                        try self.check(status)
                    }
                    let primaryPts = UnsafeBufferPointer(start: result.geometry_points, count: Int(result.point_count)).map {
                        RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon)
                    }
                    return [primaryPts]
                }
            )
        }
    }

    public func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage = .ru
    ) throws -> NativeRouteResult {
        try solveBicycleRoute(packDirectory: packDirectory, waypoints: waypoints, preferences: preferences,
                              language: language, checkAccess: false).route
    }

    public func validateIndexedRoute(pack: URL, epoch: String, revision: Int, verifyContents: Bool) -> Bool {
        indexedRouteState(pack: pack, epoch: epoch, revision: revision, verifyContents: verifyContents) == .current
    }

    public func indexedRouteState(
        pack: URL, epoch: String, revision: Int, verifyContents: Bool = false, waitForActor: Bool = false
    ) -> IndexedRouteState {
        let wait = waitForActor && !Thread.isMainThread
        let status = wait ? pthread_rwlock_rdlock(rwLock) : pthread_rwlock_tryrdlock(rwLock)
        guard status == 0 else { return status == EBUSY ? .busy : .changed }
        defer { pthread_rwlock_unlock(rwLock) }
        guard let lib = handle,
              let key = try? RoutingActorCacheKey.make(packDirectory: pack, graphEpochId: epoch) else { return .changed }
        return routeActorCache.inspectCurrentActor(key: key, revision: revision, waitForActor: wait) { session in
            session.check(key: key, full: verifyContents) {
                guard let symbol = dlsym(lib, "tv_route_actor_validate_indexed_v1") else { return false }
                typealias Check = @convention(c) (OpaquePointer, UnsafePointer<tv_route_pack_input_t>?, UInt32) -> tv_route_status_t
                let check = unsafeBitCast(symbol, to: Check.self)
                return key.routingTarPath.withCString { path in
                    epoch.withCString { value in
                        var source = tv_route_pack_input_t(tar_path: path, graph_epoch_id: value)
                        return check(session.handle, &source, verifyContents ? 1 : 0).rawValue == 0
                    }
                }
            }
        }
    }

    public func checkedBicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage = .ru
    ) throws -> NativeCheckedBicycleRoute {
        try Task.checkCancellation()
        let result = try solveBicycleRoute(packDirectory: packDirectory, waypoints: waypoints, preferences: preferences,
                                           language: language, checkAccess: true)
        try Task.checkCancellation()
        return result
    }

    private func solveBicycleRoute(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage,
        checkAccess: Bool
    ) throws -> NativeCheckedBicycleRoute {
        struct Metadata: Decodable { let graph_epoch_id: String }
        let metadata = try JSONDecoder().decode(
            Metadata.self,
            from: Data(contentsOf: packDirectory.appendingPathComponent("manifest.json"))
        )
        let cacheKey = try RoutingActorCacheKey.make(
            packDirectory: packDirectory,
            graphEpochId: metadata.graph_epoch_id
        )
        let destination = packDirectory.appendingPathComponent("routing")
        try FileManager.default.createDirectory(at: destination, withIntermediateDirectories: true)

        let v3Result: NativeCheckedBicycleRoute? = try withLibrary { lib in
            guard allowRouteV3Symbol,
                  let rawV3 = dlsym(lib, "tv_route_actor_route_v3"),
                  let rawFreeV3 = dlsym(lib, "tv_route_response_v3_free") else {
                return nil
            }
            typealias Assemble = @convention(c) (
                UnsafePointer<tv_route_pack_input_t>, Int, UnsafePointer<CChar>, UInt64, UInt64,
                UnsafeMutablePointer<tv_route_assembly_result_t>
            ) -> tv_route_status_t
            typealias Open = @convention(c) (UnsafePointer<CChar>, UnsafeMutablePointer<OpaquePointer?>) -> tv_route_status_t
            typealias Close = @convention(c) (OpaquePointer) -> Void
            typealias RouteV3 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_request_t>?, UnsafePointer<tv_route_options_v3_t>?,
                UnsafeMutablePointer<tv_route_response_v3_t>?
            ) -> tv_route_status_t
            typealias IndexedV1 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_request_t>?, UnsafePointer<tv_route_options_v3_t>?,
                UnsafePointer<tv_route_pack_input_t>?, UnsafeMutablePointer<tv_route_response_v3_t>?,
                UnsafeMutablePointer<tv_route_access_v1_t>?
            ) -> tv_route_status_t
            typealias CheckedV1 = @convention(c) (
                OpaquePointer, UnsafePointer<tv_route_request_t>?, UnsafePointer<tv_route_options_v3_t>?,
                UnsafeMutablePointer<tv_route_response_v3_t>?, UnsafeMutablePointer<tv_route_access_v1_t>?
            ) -> tv_route_status_t
            typealias FreeV3 = @convention(c) (UnsafeMutablePointer<tv_route_response_v3_t>?) -> Void

            let assemble = try symbol(lib, "tv_route_assemble_packs", as: Assemble.self)
            let openActor = try symbol(lib, "tv_route_actor_open", as: Open.self)
            let closeActor = try symbol(lib, "tv_route_actor_close", as: Close.self)
            let routeV3 = unsafeBitCast(rawV3, to: RouteV3.self)
            let freeV3 = unsafeBitCast(rawFreeV3, to: FreeV3.self)

            return try routeActorCache.withActorRevision(
                key: cacheKey,
                open: {
                    var output = tv_route_assembly_result_t()
                    try cacheKey.routingTarPath.withCString { path in
                        try metadata.graph_epoch_id.withCString { epoch in
                            var pack = tv_route_pack_input_t(tar_path: path, graph_epoch_id: epoch)
                            try self.check(Int32(assemble(&pack, 1, destination.path, 0, 0, &output).rawValue))
                        }
                    }
                    var opened: OpaquePointer?
                    return try withUnsafeBytes(of: &output.combined_tar_path) {
                        let path = $0.bindMemory(to: CChar.self).baseAddress!
                        try self.check(Int32(openActor(path, &opened).rawValue))
                        guard let opened else { throw NativeCoreBridgeError.unavailable }
                        return CachedRoutingActor(handle: opened, combinedPath: String(cString: path))
                    }
                },
                close: { closeActor($0.handle) },
                body: { session, actorRevision in
                    let actor = session.handle
                    let coords = waypoints.map { tv_route_coord_t(lat: $0.latDeg, lon: $0.lonDeg) }
                    var outResp = tv_route_response_v3_t()
                    var evidence = tv_route_access_v1_t()
                    defer { freeV3(&outResp) }

                    var optsV3 = tv_route_options_v3_t(
                        base: tv_route_options_v2_t(
                            struct_size: UInt32(MemoryLayout<tv_route_options_v2_t>.size),
                            bike_costing: preferences.profile.cCosting,
                            road_pref: preferences.roadPreference.cRoadPref,
                            opt_mode: preferences.optimization.cOptMode,
                            search_cutoff_m: 500,
                            steps_factor: 50,
                            max_alternates: 0,
                            flags: 0
                        ),
                        language: language.rawValue,
                        reserved: (0, 0, 0)
                    )

                    try coords.withUnsafeBufferPointer { coordBuf in
                        var req = tv_route_request_t(
                            waypoints: coordBuf.baseAddress,
                            waypoint_count: coordBuf.count,
                            costing: preferences.profile.cCosting,
                            search_cutoff_m: 500,
                            steps_factor: 50
                        )
                        if checkAccess { try Task.checkCancellation() }
                        if checkAccess, let symbol = dlsym(lib, "tv_route_actor_route_indexed_v1") {
                            session.invalidateIndex()
                            let solve = unsafeBitCast(symbol, to: IndexedV1.self)
                            try cacheKey.routingTarPath.withCString { path in
                                try metadata.graph_epoch_id.withCString { epoch in
                                    var source = tv_route_pack_input_t(tar_path: path, graph_epoch_id: epoch)
                                    try self.check(Int32(solve(actor, &req, &optsV3, &source, &outResp, &evidence).rawValue))
                                }
                            }
                        } else if checkAccess, let symbol = dlsym(lib, "tv_route_actor_route_checked_v1") {
                            let solve = unsafeBitCast(symbol, to: CheckedV1.self)
                            try self.check(Int32(solve(actor, &req, &optsV3, &outResp, &evidence).rawValue))
                        } else {
                            try self.check(Int32(routeV3(actor, &req, &optsV3, &outResp).rawValue))
                        }
                        if checkAccess {
                            try Task.checkCancellation()
                            guard try RoutingActorCacheKey.make(packDirectory: packDirectory, graphEpochId: metadata.graph_epoch_id) == cacheKey
                            else { throw NativeCoreBridgeError.unavailable }
                        }
                    }

                    let points: [RedactedGeoPoint]
                    if let ptr = outResp.base.geometry_points, outResp.base.point_count > 0 {
                        points = UnsafeBufferPointer(start: ptr, count: Int(outResp.base.point_count)).map {
                            RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon)
                        }
                    } else {
                        points = []
                    }

                    var maneuvers: [NativeOdinManeuver] = []
                    if let mPtr = outResp.maneuvers, outResp.maneuver_count > 0 {
                        let safeCount = min(outResp.maneuver_count, Int(TV_ROUTE_MAX_MANEUVERS))
                        maneuvers.reserveCapacity(safeCount)
                        let buf = UnsafeBufferPointer(start: mPtr, count: safeCount)
                        for item in buf {
                            var streetTuple = item.street_name
                            let street = Self.decodeFixedUtf8CString(&streetTuple, maxBytes: MemoryLayout.size(ofValue: streetTuple))
                            var instrTuple = item.instruction
                            let instruction = Self.decodeFixedUtf8CString(&instrTuple, maxBytes: MemoryLayout.size(ofValue: instrTuple))
                            maneuvers.append(
                                NativeOdinManeuver(
                                    type: NativeOdinManeuverType.fromValhallaCode(item.type),
                                    beginShapeIndex: Int(item.begin_shape_index),
                                    endShapeIndex: Int(item.end_shape_index),
                                    roundaboutExitCount: Int(item.roundabout_exit_count),
                                    lengthMeters: item.length_m,
                                    timeSeconds: item.time_s,
                                    streetName: street,
                                    instruction: instruction
                                )
                            )
                        }
                    }

                    return NativeCheckedBicycleRoute(
                        route: NativeRouteResult(points: points, maneuvers: maneuvers,
                                                 distanceMeters: outResp.base.distance_m, durationSeconds: outResp.base.duration_s),
                        version: Int32(clamping: evidence.version), verdict: Int32(clamping: evidence.verdict),
                        reason: Int32(clamping: evidence.reason), edgeCount: Int32(clamping: evidence.edge_count),
                        actorRevision: actorRevision
                    )
                }
            )
        }

        if let v3Result {
            return v3Result
        }

        // INVARIANT: Graceful fallback to v2/v1 when tv_route_actor_route_v3 is unavailable in mock/older binaries.
        let fallbackCandidates = try bicycleRouteCandidates(
            packDirectory: packDirectory,
            waypoints: waypoints,
            preferences: preferences
        )
        guard let primary = fallbackCandidates.first else {
            throw NativeCoreBridgeError.unavailable
        }
        return NativeCheckedBicycleRoute(route: NativeRouteResult(points: primary, maneuvers: []))
    }

    public func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        guard !pmtilesPath.isEmpty, !outputBinPath.isEmpty else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        typealias BuildFn = @convention(c) (
            UnsafePointer<CChar>?, UnsafePointer<CChar>?, UnsafeMutablePointer<tv_gazetteer_stats_t>?
        ) -> Int32

        let stats = try withLibrary { lib -> NativeGazetteerBuildStats in
            let buildFn = try symbol(lib, "tv_gazetteer_build_from_pmtiles", as: BuildFn.self)
            var outStats = tv_gazetteer_stats_t()
            let status: Int32 = pmtilesPath.withCString { cPmtiles in
                outputBinPath.withCString { cOutput in
                    buildFn(cPmtiles, cOutput, &outStats)
                }
            }
            try check(status)
            return NativeGazetteerBuildStats(
                tilesScanned: outStats.tiles_scanned,
                entriesWritten: outStats.entries_written,
                elapsedMs: outStats.elapsed_ms
            )
        }
        var outputURL = URL(fileURLWithPath: outputBinPath)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? outputURL.setResourceValues(values)
        return stats
    }

    private static func decodeFixedUtf8CString<T>(_ tuple: inout T, maxBytes: Int) -> String? {
        withUnsafeBytes(of: &tuple) { raw -> String? in
            let bytes = raw.bindMemory(to: UInt8.self)
            let count = min(bytes.count, maxBytes)
            var len = 0
            while len < count && bytes[len] != 0 {
                len += 1
            }
            guard len > 0 else { return nil }
            let slice = UnsafeBufferPointer(start: bytes.baseAddress, count: len)
            return String(decoding: slice, as: UTF8.self)
        }
    }

    public func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint] {
        typealias Clip = @convention(c) (UnsafePointer<tv_rec_gps_fix_t>?, Int, UnsafePointer<tv_rec_circle_t>?, Int,
            UnsafePointer<tv_rec_clip_config_t>?, UnsafeMutablePointer<tv_rec_clipped_track_t>) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_clipped_track_t>) -> Void
        return try withLibrary { lib in
            let clip = try symbol(lib, "tv_rec_clip_circles", as: Clip.self)
            let free = try symbol(lib, "tv_rec_clipped_track_free", as: Free.self)
            let fixes = points.map(\.gpsFix)
            let zones = circles.map { tv_rec_circle_t(center_lat_deg: $0.lat, center_lon_deg: $0.lon, radius_m: $0.radiusMeters) }
            guard zones.allSatisfy({ $0.radius_m.isFinite && $0.radius_m > 0 && (-90...90).contains($0.center_lat_deg)
                && (-180...180).contains($0.center_lon_deg) }) else { throw NativeCoreBridgeError.nativeStatus(1) }
            var config = tv_rec_clip_config_t(seed: UInt64.random(in: 1...UInt64.max), min_trim_m: 50, max_trim_m: 150)
            var output = tv_rec_clipped_track_t()
            defer { free(&output) }
            try check(Int32(clip(fixes, fixes.count, zones, zones.count, &config, &output).rawValue))
            return UnsafeBufferPointer(start: output.points, count: output.point_count).map {
                NativeTrackPoint(timestampMs: $0.timestamp_ms, lat: $0.lat_deg, lon: $0.lon_deg, altitude: $0.altitude_m,
                    accuracy: $0.horizontal_accuracy_m, speed: $0.speed_mps, segment: $0.segment_index, flags: $0.flags)
            }
        }
    }

    public func openWal(path: String) throws -> UInt64 {
        typealias Open = @convention(c) (UnsafePointer<CChar>?, UnsafeMutablePointer<OpaquePointer?>?) -> tv_rec_status_t
        guard !path.isEmpty else { throw NativeCoreBridgeError.nativeStatus(1) }
        return try withLibrary { lib in
            let open = try symbol(lib, "tv_rec_wal_open", as: Open.self)
            var wal: OpaquePointer?
            try path.withCString { cPath in
                try check(Int32(open(cPath, &wal).rawValue))
            }
            guard let wal else { throw NativeCoreBridgeError.unavailable }
            return UInt64(UInt(bitPattern: wal))
        }
    }

    public func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
        typealias Append = @convention(c) (OpaquePointer?, UnsafePointer<tv_rec_gps_fix_t>?) -> tv_rec_status_t
        guard handle != 0, let wal = OpaquePointer(bitPattern: UInt(truncatingIfNeeded: handle)) else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        try withLibrary { lib in
            let append = try symbol(lib, "tv_rec_wal_append_fix", as: Append.self)
            var fix = point.gpsFix
            try check(Int32(append(wal, &fix).rawValue))
        }
    }

    public func recoverWal(path: String, gapBreakMs: UInt64 = 30_000) throws -> NativeWalRecoveryResult {
        typealias Recover = @convention(c) (UnsafePointer<CChar>?, UInt64, UnsafeMutablePointer<tv_rec_wal_recovery_t>?) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_wal_recovery_t>?) -> Void
        guard !path.isEmpty else { throw NativeCoreBridgeError.nativeStatus(1) }
        return try withLibrary { lib in
            let recover = try symbol(lib, "tv_rec_wal_recover", as: Recover.self)
            let free = try symbol(lib, "tv_rec_wal_recovery_free", as: Free.self)
            var out = tv_rec_wal_recovery_t()
            defer { free(&out) }
            try path.withCString { cPath in
                try check(Int32(recover(cPath, gapBreakMs, &out).rawValue))
            }
            return unpackWalRecovery(out)
        }
    }

    private func unpackWalRecovery(_ out: tv_rec_wal_recovery_t) -> NativeWalRecoveryResult {
        let fixes: [NativeTrackPoint]
        if let ptr = out.fixes, out.fix_count > 0 {
            fixes = UnsafeBufferPointer(start: ptr, count: out.fix_count).map {
                NativeTrackPoint(
                    timestampMs: $0.timestamp_ms,
                    lat: $0.lat_deg,
                    lon: $0.lon_deg,
                    altitude: $0.altitude_m,
                    accuracy: $0.horizontal_accuracy_m,
                    speed: $0.speed_mps,
                    segment: $0.segment_index,
                    flags: $0.flags
                )
            }
        } else {
            fixes = []
        }
        return NativeWalRecoveryResult(
            fixes: fixes, formatVersion: out.format_version, droppedCorruptTail: out.dropped_corrupt_tail != 0,
            segmentCount: out.segment_count, gapBreakCount: out.gap_break_count, truncatedTailBytes: out.truncated_tail_bytes
        )
    }

    public func closeWal(handle: UInt64) throws {
        typealias Close = @convention(c) (OpaquePointer?) -> tv_rec_status_t
        guard handle != 0, let wal = OpaquePointer(bitPattern: UInt(truncatingIfNeeded: handle)) else { return }
        try withLibrary { lib in
            let close = try symbol(lib, "tv_rec_wal_close", as: Close.self)
            try check(Int32(close(wal).rawValue))
        }
    }
    #endif

    public static let checkedWalSnapshotMaxFixes = 65_536

    public func closeWalCheckedSnapshot(
        handle: inout UInt64,
        expectedFixes: [NativeTrackPoint]
    ) throws -> NativeWalRecoveryResult? {
        #if canImport(RecABI)
        typealias Close = @convention(c) (
            UnsafeMutablePointer<OpaquePointer?>?, UInt64, UnsafePointer<tv_rec_gps_fix_t>?, Int,
            UnsafeMutablePointer<tv_rec_wal_recovery_t>?
        ) -> tv_rec_status_t
        typealias Free = @convention(c) (UnsafeMutablePointer<tv_rec_wal_recovery_t>?) -> Void
        guard handle != 0, let wal = OpaquePointer(bitPattern: UInt(truncatingIfNeeded: handle)),
              !expectedFixes.isEmpty, expectedFixes.count <= Self.checkedWalSnapshotMaxFixes
        else { throw NativeCoreBridgeError.nativeStatus(1) }
        return try withLibrary { lib in
            guard let address = dlsym(lib, "tv_rec_wal_close_checked_snapshot_v1") else { return nil }
            let close = unsafeBitCast(address, to: Close.self)
            let freeSnapshot = try symbol(lib, "tv_rec_wal_recovery_free", as: Free.self)
            let count = expectedFixes.count
            guard let storage = malloc(count * MemoryLayout<tv_rec_gps_fix_t>.stride) else { return nil }
            defer { free(storage) }
            let expected = storage.bindMemory(to: tv_rec_gps_fix_t.self, capacity: count)
            for (index, point) in expectedFixes.enumerated() {
                expected.advanced(by: index).initialize(to: point.gpsFix)
            }
            var transferred: OpaquePointer? = wal
            var out = tv_rec_wal_recovery_t()
            defer { freeSnapshot(&out) }
            handle = 0
            try check(Int32(close(&transferred, 30_000, expected, count, &out).rawValue))
            guard transferred == nil, out.fixes != nil, out.fix_count == count,
                  out.format_version == 1, out.dropped_corrupt_tail == 0
            else { throw NativeCoreBridgeError.nativeStatus(4) }
            return unpackWalRecovery(out)
        }
        #else
        return nil
        #endif
    }

    public func batchResolveFogCells(_ cellIds: [UInt64]) throws -> [FogCellResolved] {
        if cellIds.isEmpty { return [] }
        guard cellIds.count <= 2_000_000 else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        // LP64 tv_rec_fog_cell_resolved_t: 5 * 8 = 40 bytes [cell_id, res7_parent, res8_parent, center_lat, center_lon]
        let strideBytes = 40
        #if canImport(RecABI)
        precondition(MemoryLayout<tv_rec_fog_cell_resolved_t>.stride == strideBytes)
        #endif
        typealias BatchFn = @convention(c) (
            UnsafePointer<UInt64>?,
            Int,
            UnsafeMutableRawPointer?
        ) -> Int32

        return try withLibrary { lib in
            let batchFn = try symbol(lib, "tv_rec_cells_to_fog_inputs_batch", as: BatchFn.self)
            let rawOut = UnsafeMutableRawBufferPointer.allocate(
                byteCount: cellIds.count * strideBytes,
                alignment: 8
            )
            defer { rawOut.deallocate() }
            let status = cellIds.withUnsafeBufferPointer { inBuf in
                batchFn(inBuf.baseAddress, inBuf.count, rawOut.baseAddress)
            }
            try check(status)

            var resolved: [FogCellResolved] = []
            resolved.reserveCapacity(cellIds.count)
            for idx in 0..<cellIds.count {
                let base = idx * strideBytes
                resolved.append(
                    FogCellResolved(
                        cellId: rawOut.load(fromByteOffset: base, as: UInt64.self),
                        res7Parent: rawOut.load(fromByteOffset: base + 8, as: UInt64.self),
                        res8Parent: rawOut.load(fromByteOffset: base + 16, as: UInt64.self),
                        centerLat: rawOut.load(fromByteOffset: base + 24, as: Double.self),
                        centerLon: rawOut.load(fromByteOffset: base + 32, as: Double.self)
                    )
                )
            }
            return resolved
        }
    }

    public func makeFogUnionSession(defaultStyle: NativeFogUnionStyle = .sharpHex) throws -> NativeFogUnionSession {
        typealias CreateFn = @convention(c) (UnsafeMutablePointer<OpaquePointer?>?) -> Int32
        typealias DestroyFn = @convention(c) (OpaquePointer?) -> Void
        typealias SetStyleFn = @convention(c) (OpaquePointer?, UInt32) -> Int32

        let box: FogUnionHandleBox = try withLibrary { lib in
            let createFn = try symbol(lib, "tv_fog_union_create", as: CreateFn.self)
            let destroyFn = try symbol(lib, "tv_fog_union_destroy", as: DestroyFn.self)
            let setStyleFn = try symbol(lib, "tv_fog_union_set_style", as: SetStyleFn.self)

            var rawHandle: OpaquePointer?
            try check(createFn(&rawHandle))
            guard let created = rawHandle else {
                throw NativeCoreBridgeError.unavailable
            }
            // INVARIANT: tv_fog_union_create initializes style=0 (Chaikin); apply requested style (default SHARP_HEX=1) immediately.
            let styleStatus = setStyleFn(created, defaultStyle.rawValue)
            if styleStatus != 0 {
                destroyFn(created)
                throw NativeCoreBridgeError.nativeStatus(styleStatus)
            }

            activeFogBoxesLock.lock()
            let boxId = nextFogBoxId
            nextFogBoxId += 1
            let handleBox = FogUnionHandleBox(id: boxId, rawHandle: created, style: defaultStyle)
            activeFogBoxes[boxId] = handleBox
            activeFogBoxesLock.unlock()
            return handleBox
        }
        return NativeFogUnionSession(bridge: self, box: box)
    }

    public func buildExactSharpHexFogUnion(
        vertexLatsDeg: [Double],
        vertexLonsDeg: [Double],
        cellVertexOffsets: [UInt32],
        viewport: NativeFogViewportBBox? = nil,
        maxFacets: UInt32? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        let session = try makeFogUnionSession(defaultStyle: .sharpHex)
        defer { session.close() }
        if let maxFacets {
            try session.setMaxFacets(maxFacets)
        }
        return try session.buildExactSharpHexPolygons(
            vertexLatsDeg: vertexLatsDeg,
            vertexLonsDeg: vertexLonsDeg,
            cellVertexOffsets: cellVertexOffsets,
            viewport: viewport,
            emitGeoJson: emitGeoJson
        )
    }

    public func buildExactSharpHexFogUnion(
        cellBoundaries: [[(lat: Double, lon: Double)]],
        viewport: NativeFogViewportBBox? = nil,
        maxFacets: UInt32? = nil,
        emitGeoJson: Bool = true
    ) throws -> NativeFogUnionResult {
        let flattened = try Self.flattenCellBoundaries(cellBoundaries)
        return try buildExactSharpHexFogUnion(
            vertexLatsDeg: flattened.lats,
            vertexLonsDeg: flattened.lons,
            cellVertexOffsets: flattened.offsets,
            viewport: viewport,
            maxFacets: maxFacets,
            emitGeoJson: emitGeoJson
        )
    }

    public func buildDemReliefV2(
        samples: [NativeDemSample],
        options: NativeDemReliefV2Options
    ) throws -> NativeDemReliefV2Output {
        guard samples.count <= 2_000_000,
              options.minLat.isFinite, options.maxLat.isFinite,
              options.minLon.isFinite, options.maxLon.isFinite,
              options.minLat < options.maxLat, options.minLon < options.maxLon else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        typealias BuildFn = @convention(c) (
            UnsafeRawPointer?,
            Int,
            UnsafeRawPointer?,
            UnsafeMutableRawPointer?
        ) -> Int32
        typealias FreeFn = @convention(c) (UnsafeMutableRawPointer?) -> Void

        // LP64 tv_fog_dem_sample_t = 24 bytes; tv_fog_dem_v2_options_t = 72 bytes; tv_fog_dem_output_v2_t = 56 bytes.
        let sampleStride = 24
        let optionsBytes = 72
        let outputBytes = 56

        return try withLibrary { lib in
            let buildFn = try symbol(lib, "tv_fog_dem_build_relief_v2", as: BuildFn.self)
            let freeFn = try symbol(lib, "tv_fog_dem_output_v2_free", as: FreeFn.self)

            let samplesRaw: UnsafeMutableRawBufferPointer?
            if samples.isEmpty {
                samplesRaw = nil
            } else {
                let buf = UnsafeMutableRawBufferPointer.allocate(
                    byteCount: samples.count * sampleStride,
                    alignment: 8
                )
                if let base = buf.baseAddress {
                    memset(base, 0, buf.count)
                }
                for (idx, sample) in samples.enumerated() {
                    let off = idx * sampleStride
                    buf.storeBytes(of: sample.latDeg, toByteOffset: off, as: Double.self)
                    buf.storeBytes(of: sample.lonDeg, toByteOffset: off + 8, as: Double.self)
                    buf.storeBytes(of: sample.elevationMeters, toByteOffset: off + 16, as: Int16.self)
                }
                samplesRaw = buf
            }
            defer { samplesRaw?.deallocate() }

            let optsRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: optionsBytes, alignment: 8)
            defer { optsRaw.deallocate() }
            if let base = optsRaw.baseAddress {
                memset(base, 0, optionsBytes)
            }
            optsRaw.storeBytes(of: options.minLat, toByteOffset: 0, as: Double.self)
            optsRaw.storeBytes(of: options.maxLat, toByteOffset: 8, as: Double.self)
            optsRaw.storeBytes(of: options.minLon, toByteOffset: 16, as: Double.self)
            optsRaw.storeBytes(of: options.maxLon, toByteOffset: 24, as: Double.self)
            optsRaw.storeBytes(of: options.maxDimensionPx, toByteOffset: 32, as: UInt32.self)
            optsRaw.storeBytes(of: options.minorStepMeters, toByteOffset: 36, as: UInt32.self)
            optsRaw.storeBytes(of: options.majorStepMeters, toByteOffset: 40, as: UInt32.self)
            optsRaw.storeBytes(of: options.palette.rawValue, toByteOffset: 48, as: UInt32.self)
            optsRaw.storeBytes(of: options.terraceBandCount, toByteOffset: 52, as: UInt32.self)
            optsRaw.storeBytes(of: options.terraceMaxDimensionPx, toByteOffset: 56, as: UInt32.self)
            optsRaw.storeBytes(of: options.terraceStepHeightMeters, toByteOffset: 60, as: Float.self)
            optsRaw.storeBytes(of: options.minElevationStepMeters, toByteOffset: 64, as: Float.self)

            let outRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: outputBytes, alignment: 8)
            if let base = outRaw.baseAddress {
                memset(base, 0, outputBytes)
            }
            defer {
                freeFn(outRaw.baseAddress)
                outRaw.deallocate()
            }

            let status = buildFn(
                samplesRaw?.baseAddress,
                samples.count,
                optsRaw.baseAddress,
                outRaw.baseAddress
            )
            try check(status)

            let rgbaPtr = outRaw.load(fromByteOffset: 0, as: UnsafePointer<UInt8>?.self)
            let width = Int(outRaw.load(fromByteOffset: 8, as: UInt32.self))
            let height = Int(outRaw.load(fromByteOffset: 12, as: UInt32.self))
            let contoursPtr = outRaw.load(fromByteOffset: 16, as: UnsafePointer<UInt8>?.self)
            let contoursLen = outRaw.load(fromByteOffset: 24, as: Int.self)
            let terracesPtr = outRaw.load(fromByteOffset: 32, as: UnsafePointer<UInt8>?.self)
            let terracesLen = outRaw.load(fromByteOffset: 40, as: Int.self)
            let bandCount = Int(outRaw.load(fromByteOffset: 48, as: UInt32.self))

            let pixelByteCount = width * height * 4
            let rgbaData: Data
            if let rgbaPtr, pixelByteCount > 0 {
                rgbaData = Data(bytes: rgbaPtr, count: pixelByteCount)
            } else {
                rgbaData = Data()
            }
            let contours: String
            if let contoursPtr, contoursLen > 0 {
                contours = String(decoding: UnsafeBufferPointer(start: contoursPtr, count: contoursLen), as: UTF8.self)
            } else {
                contours = ""
            }
            let terraces: String
            if let terracesPtr, terracesLen > 0 {
                terraces = String(decoding: UnsafeBufferPointer(start: terracesPtr, count: terracesLen), as: UTF8.self)
            } else {
                terraces = ""
            }
            return NativeDemReliefV2Output(
                rgbaPixels: rgbaData,
                width: width,
                height: height,
                contoursGeoJson: contours,
                terracesGeoJson: terraces,
                terraceBandCount: bandCount
            )
        }
    }

    internal static func flattenCellBoundaries(
        _ cellBoundaries: [[(lat: Double, lon: Double)]]
    ) throws -> (lats: [Double], lons: [Double], offsets: [UInt32]) {
        if cellBoundaries.isEmpty {
            return ([], [], [0])
        }
        guard cellBoundaries.count <= 500_000 else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        var totalVerts = 0
        for ring in cellBoundaries {
            guard (3...16).contains(ring.count) else {
                throw NativeCoreBridgeError.nativeStatus(1)
            }
            totalVerts += ring.count
        }
        var lats: [Double] = []
        var lons: [Double] = []
        var offsets: [UInt32] = []
        lats.reserveCapacity(totalVerts)
        lons.reserveCapacity(totalVerts)
        offsets.reserveCapacity(cellBoundaries.count + 1)
        offsets.append(0)
        for ring in cellBoundaries {
            for pt in ring {
                guard pt.lat.isFinite, pt.lon.isFinite else {
                    throw NativeCoreBridgeError.nativeStatus(1)
                }
                lats.append(pt.lat)
                lons.append(pt.lon)
            }
            offsets.append(UInt32(lats.count))
        }
        return (lats, lons, offsets)
    }

    internal static func validateCsrPolygonBuffers(
        vertexLatsDeg: [Double],
        vertexLonsDeg: [Double],
        cellVertexOffsets: [UInt32]
    ) throws -> UInt32 {
        guard vertexLatsDeg.count == vertexLonsDeg.count else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        if cellVertexOffsets.count <= 1 {
            if cellVertexOffsets.count == 1 && cellVertexOffsets[0] != 0 {
                throw NativeCoreBridgeError.nativeStatus(1)
            }
            if !vertexLatsDeg.isEmpty {
                throw NativeCoreBridgeError.nativeStatus(1)
            }
            return 0
        }
        let cellCount = cellVertexOffsets.count - 1
        guard cellCount <= 500_000, cellVertexOffsets[0] == 0 else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        let totalVerts = vertexLatsDeg.count
        for c in 0..<cellCount {
            let start = Int(cellVertexOffsets[c])
            let end = Int(cellVertexOffsets[c + 1])
            let deg = end - start
            guard start >= 0, end <= totalVerts, (3...16).contains(deg) else {
                throw NativeCoreBridgeError.nativeStatus(1)
            }
        }
        guard Int(cellVertexOffsets[cellCount]) == totalVerts else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        return UInt32(cellCount)
    }

    internal func fogUnionSessionSetStyle(box: FogUnionHandleBox, style: NativeFogUnionStyle) throws {
        typealias SetStyleFn = @convention(c) (OpaquePointer?, UInt32) -> Int32
        try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_union_set_style", as: SetStyleFn.self)
            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            try check(fn(raw, style.rawValue))
            box.style = style
        }
    }

    internal func fogUnionSessionSetMaxFacets(box: FogUnionHandleBox, maxFacets: UInt32) throws {
        typealias SetMaxFacetsFn = @convention(c) (OpaquePointer?, UInt32) -> Int32
        try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_union_set_max_facets", as: SetMaxFacetsFn.self)
            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            try check(fn(raw, maxFacets))
        }
    }

    internal func fogUnionSessionSetExactH3Cells(box: FogUnionHandleBox, cells: [UInt64]) throws {
        typealias SetFn = @convention(c) (OpaquePointer?, UnsafePointer<UInt64>?, Int) -> Int32
        try withLibrary { lib in
            box.lock.lock()
            defer { box.lock.unlock() }
            box.revision &+= 1
            box.exactReady = false
            guard let raw = box.rawHandle else { throw NativeCoreBridgeError.bridgeClosed }
            guard cells.count <= 2_000_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
            let set = try symbol(lib, "tv_fog_core_set_h3_cells", as: SetFn.self)
            try check(cells.withUnsafeBufferPointer { set(raw, $0.baseAddress, $0.count) })
            box.exactReady = true
        }
    }

    internal func fogUnionSessionSetCells(box: FogUnionHandleBox, cells: [FogCellResolved]) throws {
        typealias SetCellsFn = @convention(c) (OpaquePointer?, UnsafeRawPointer?, Int) -> Int32
        // LP64 tv_fog_union_cell_t = 40 bytes [cell_id, res7_parent, res8_parent, lat_deg, lon_deg]
        let cellStride = 40
        try withLibrary { lib in
            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            box.revision &+= 1
            box.cellsReady = false
            guard cells.count <= 2_000_000 else { throw NativeCoreBridgeError.nativeStatus(1) }
            let fn = try symbol(lib, "tv_fog_union_set_cells", as: SetCellsFn.self)
            let rawBuf: UnsafeMutableRawBufferPointer?
            if cells.isEmpty {
                rawBuf = nil
            } else {
                let buf = UnsafeMutableRawBufferPointer.allocate(
                    byteCount: cells.count * cellStride,
                    alignment: 8
                )
                for (idx, cell) in cells.enumerated() {
                    let off = idx * cellStride
                    buf.storeBytes(of: cell.cellId, toByteOffset: off, as: UInt64.self)
                    buf.storeBytes(of: cell.res7Parent, toByteOffset: off + 8, as: UInt64.self)
                    buf.storeBytes(of: cell.res8Parent, toByteOffset: off + 16, as: UInt64.self)
                    buf.storeBytes(of: cell.centerLat, toByteOffset: off + 24, as: Double.self)
                    buf.storeBytes(of: cell.centerLon, toByteOffset: off + 32, as: Double.self)
                }
                rawBuf = buf
            }
            defer { rawBuf?.deallocate() }

            try check(fn(raw, rawBuf?.baseAddress, cells.count))
            box.cellsReady = true
        }
    }

    internal func fogUnionSessionSetPrivacyCircles(box: FogUnionHandleBox, circles: [NativeFogPrivacyCircle]) throws {
        typealias SetCirclesFn = @convention(c) (OpaquePointer?, UnsafeRawPointer?, Int) -> Int32
        // LP64 tv_fog_privacy_circle_t = 24 bytes [effective_lat_deg, effective_lon_deg, effective_radius_m]
        let circleStride = 24
        try withLibrary { lib in
            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            box.revision &+= 1
            box.maskReady = false
            box.maskConfigured = false
            guard circles.count <= 4_096 else { throw NativeCoreBridgeError.nativeStatus(1) }
            let fn = try symbol(lib, "tv_fog_union_set_privacy_circles", as: SetCirclesFn.self)
            let rawBuf: UnsafeMutableRawBufferPointer?
            if circles.isEmpty {
                rawBuf = nil
            } else {
                let buf = UnsafeMutableRawBufferPointer.allocate(
                    byteCount: circles.count * circleStride,
                    alignment: 8
                )
                for (idx, circle) in circles.enumerated() {
                    guard circle.effectiveLatDeg.isFinite,
                          circle.effectiveLonDeg.isFinite,
                          circle.effectiveRadiusMeters.isFinite,
                          circle.effectiveRadiusMeters > 0.0 else {
                        buf.deallocate()
                        throw NativeCoreBridgeError.nativeStatus(1)
                    }
                    let off = idx * circleStride
                    buf.storeBytes(of: circle.effectiveLatDeg, toByteOffset: off, as: Double.self)
                    buf.storeBytes(of: circle.effectiveLonDeg, toByteOffset: off + 8, as: Double.self)
                    buf.storeBytes(of: circle.effectiveRadiusMeters, toByteOffset: off + 16, as: Double.self)
                }
                rawBuf = buf
            }
            defer { rawBuf?.deallocate() }

            try check(fn(raw, rawBuf?.baseAddress, circles.count))
            box.maskReady = true
            box.maskConfigured = true
        }
    }

    internal func fogUnionSessionBuild(box: FogUnionHandleBox, query: NativeFogUnionQuery) throws -> NativeFogUnionResult {
        guard query.minLat.isFinite, query.maxLat.isFinite,
              query.minLon.isFinite, query.maxLon.isFinite,
              query.zoom.isFinite else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        typealias BuildFn = @convention(c) (OpaquePointer?, UnsafeRawPointer?, UnsafeMutableRawPointer?) -> Int32
        typealias GetFacetsFn = @convention(c) (OpaquePointer?, UnsafeMutableRawPointer?) -> Int32

        return try withLibrary { lib in
            let buildFn = try symbol(lib, "tv_fog_union_build", as: BuildFn.self)
            let facetsFn = try symbol(lib, "tv_fog_union_get_facets", as: GetFacetsFn.self)

            let queryRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 48, alignment: 8)
            defer { queryRaw.deallocate() }
            queryRaw.storeBytes(of: query.minLat, toByteOffset: 0, as: Double.self)
            queryRaw.storeBytes(of: query.maxLat, toByteOffset: 8, as: Double.self)
            queryRaw.storeBytes(of: query.minLon, toByteOffset: 16, as: Double.self)
            queryRaw.storeBytes(of: query.maxLon, toByteOffset: 24, as: Double.self)
            queryRaw.storeBytes(of: query.zoom, toByteOffset: 32, as: Double.self)
            queryRaw.storeBytes(of: query.lodOverride.rawValue, toByteOffset: 40, as: UInt32.self)
            queryRaw.storeBytes(of: UInt32(query.emitGeoJson ? 1 : 0), toByteOffset: 44, as: UInt32.self)

            let viewRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 88, alignment: 8)
            defer { viewRaw.deallocate() }
            if let base = viewRaw.baseAddress { memset(base, 0, 88) }

            let facetsRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 32, alignment: 8)
            defer { facetsRaw.deallocate() }
            if let base = facetsRaw.baseAddress { memset(base, 0, 32) }

            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            guard box.cellsReady && box.maskReady else { throw NativeCoreBridgeError.nativeStatus(1) }
            try check(buildFn(raw, queryRaw.baseAddress, viewRaw.baseAddress))
            try check(facetsFn(raw, facetsRaw.baseAddress))
            return Self.unpackFogUnionResult(viewRaw: viewRaw, facetsRaw: facetsRaw, emitGeoJson: query.emitGeoJson)
        }
    }

    internal func fogUnionSessionBuildAmphitheater(
        box: FogUnionHandleBox,
        query: NativeFogAmphitheaterQuery
    ) throws -> NativeFogAmphitheaterResult {
        let base = query.base
        guard base.minLat.isFinite, base.maxLat.isFinite,
              base.minLon.isFinite, base.maxLon.isFinite,
              base.minLat >= -90.0, base.maxLat <= 90.0, base.minLat <= base.maxLat,
              base.minLon >= -180.0, base.minLon <= 180.0,
              base.maxLon >= -180.0, base.maxLon <= 180.0,
              base.zoom.isFinite, base.zoom >= 0.0, base.zoom <= 24.0,
              query.insetMacroMeters.isFinite, query.insetUpperMeters.isFinite,
              query.insetMacroMeters >= 0.0,
              query.insetUpperMeters >= query.insetMacroMeters,
              query.insetUpperMeters <= 2000.0 else {
            throw NativeCoreBridgeError.nativeStatus(1)
        }
        typealias BuildAmphFn = @convention(c) (OpaquePointer?, UnsafeRawPointer?, UnsafeMutableRawPointer?) -> Int32
        typealias GetFacetsFn = @convention(c) (OpaquePointer?, UnsafeMutableRawPointer?) -> Int32

        return try withLibrary { lib in
            let buildFn = try symbol(lib, "tv_fog_union_build_amphitheater", as: BuildAmphFn.self)
            let facetsFn = try symbol(lib, "tv_fog_union_get_facets", as: GetFacetsFn.self)

            // LP64 tv_fog_amphitheater_query_t = 64 bytes
            let queryRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 64, alignment: 8)
            defer { queryRaw.deallocate() }
            queryRaw.storeBytes(of: base.minLat, toByteOffset: 0, as: Double.self)
            queryRaw.storeBytes(of: base.maxLat, toByteOffset: 8, as: Double.self)
            queryRaw.storeBytes(of: base.minLon, toByteOffset: 16, as: Double.self)
            queryRaw.storeBytes(of: base.maxLon, toByteOffset: 24, as: Double.self)
            queryRaw.storeBytes(of: base.zoom, toByteOffset: 32, as: Double.self)
            queryRaw.storeBytes(of: base.lodOverride.rawValue, toByteOffset: 40, as: UInt32.self)
            queryRaw.storeBytes(of: UInt32(base.emitGeoJson ? 1 : 0), toByteOffset: 44, as: UInt32.self)
            queryRaw.storeBytes(of: query.insetMacroMeters, toByteOffset: 48, as: Double.self)
            queryRaw.storeBytes(of: query.insetUpperMeters, toByteOffset: 56, as: Double.self)

            // LP64 tv_fog_amphitheater_view_t = 256 bytes
            let viewRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 256, alignment: 8)
            defer { viewRaw.deallocate() }
            if let basePtr = viewRaw.baseAddress { memset(basePtr, 0, 256) }

            let facetsRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 32, alignment: 8)
            defer { facetsRaw.deallocate() }
            if let basePtr = facetsRaw.baseAddress { memset(basePtr, 0, 32) }

            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            guard box.cellsReady && box.maskReady else { throw NativeCoreBridgeError.nativeStatus(1) }
            try check(buildFn(raw, queryRaw.baseAddress, viewRaw.baseAddress))
            try check(facetsFn(raw, facetsRaw.baseAddress))
            return Self.unpackAmphitheaterResult(
                viewRaw: viewRaw,
                facetsRaw: facetsRaw,
                emitGeoJson: base.emitGeoJson
            )
        }
    }

    internal func fogUnionSessionBuildExactPolygons(
        box: FogUnionHandleBox,
        buffers: () throws -> ([Double], [Double], [UInt32]),
        viewport: NativeFogViewportBBox?,
        emitGeoJson: Bool
    ) throws -> NativeFogUnionResult {
        typealias BuildExactFn = @convention(c) (
            OpaquePointer?,
            UnsafePointer<Double>?,
            UnsafePointer<Double>?,
            UnsafePointer<UInt32>?,
            UInt32,
            UnsafeRawPointer?,
            UnsafeMutableRawPointer?
        ) -> Int32
        typealias GetFacetsFn = @convention(c) (OpaquePointer?, UnsafeMutableRawPointer?) -> Int32

        return try withLibrary { lib in
            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            box.revision &+= 1
            box.exactReady = false
            guard box.maskReady else { throw NativeCoreBridgeError.nativeStatus(1) }
            let (vertexLatsDeg, vertexLonsDeg, cellVertexOffsets) = try buffers()
            let cellCount = try Self.validateCsrPolygonBuffers(
                vertexLatsDeg: vertexLatsDeg,
                vertexLonsDeg: vertexLonsDeg,
                cellVertexOffsets: cellVertexOffsets
            )
            if let viewport {
                guard viewport.minLat.isFinite, viewport.maxLat.isFinite,
                      viewport.minLon.isFinite, viewport.maxLon.isFinite else {
                    throw NativeCoreBridgeError.nativeStatus(1)
                }
            }
            let buildExactFn = try symbol(lib, "tv_fog_union_build_exact_polygons", as: BuildExactFn.self)
            let facetsFn = try symbol(lib, "tv_fog_union_get_facets", as: GetFacetsFn.self)

            let vpRaw: UnsafeMutableRawBufferPointer?
            if let viewport {
                let buf = UnsafeMutableRawBufferPointer.allocate(byteCount: 32, alignment: 8)
                buf.storeBytes(of: viewport.minLat, toByteOffset: 0, as: Double.self)
                buf.storeBytes(of: viewport.maxLat, toByteOffset: 8, as: Double.self)
                buf.storeBytes(of: viewport.minLon, toByteOffset: 16, as: Double.self)
                buf.storeBytes(of: viewport.maxLon, toByteOffset: 24, as: Double.self)
                vpRaw = buf
            } else {
                vpRaw = nil
            }
            defer { vpRaw?.deallocate() }

            let viewRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 88, alignment: 8)
            defer { viewRaw.deallocate() }
            if let base = viewRaw.baseAddress { memset(base, 0, 88) }

            let facetsRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 32, alignment: 8)
            defer { facetsRaw.deallocate() }
            if let base = facetsRaw.baseAddress { memset(base, 0, 32) }

            let status = vertexLatsDeg.withUnsafeBufferPointer { latBuf in
                vertexLonsDeg.withUnsafeBufferPointer { lonBuf in
                    cellVertexOffsets.withUnsafeBufferPointer { offBuf in
                        buildExactFn(
                            raw,
                            cellCount == 0 ? nil : latBuf.baseAddress,
                            cellCount == 0 ? nil : lonBuf.baseAddress,
                            cellCount == 0 ? nil : offBuf.baseAddress,
                            cellCount,
                            vpRaw?.baseAddress,
                            viewRaw.baseAddress
                        )
                    }
                }
            }
            try check(status)
            try check(facetsFn(raw, facetsRaw.baseAddress))
            box.exactReady = true
            return Self.unpackFogUnionResult(viewRaw: viewRaw, facetsRaw: facetsRaw, emitGeoJson: emitGeoJson)
        }
    }

    internal func fogUnionSessionClose(box: FogUnionHandleBox) {
        typealias DestroyFn = @convention(c) (OpaquePointer?) -> Void
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }

        box.lock.lock()
        let raw = box.rawHandle
        box.rawHandle = nil
        box.lock.unlock()

        activeFogBoxesLock.lock()
        activeFogBoxes.removeValue(forKey: box.id)
        activeFogBoxesLock.unlock()

        if let raw, let lib = handle, let destroySym = dlsym(lib, "tv_fog_union_destroy") {
            let destroyFn = unsafeBitCast(destroySym, to: DestroyFn.self)
            destroyFn(raw)
        }
    }

    private static func unpackFogUnionResult(
        viewRaw: UnsafeMutableRawBufferPointer,
        facetsRaw: UnsafeMutableRawBufferPointer,
        emitGeoJson: Bool
    ) -> NativeFogUnionResult {
        let coordsPtr = viewRaw.load(fromByteOffset: 0, as: UnsafePointer<Double>?.self)
        let totalCoordPairs = Int(viewRaw.load(fromByteOffset: 8, as: UInt32.self))
        let ringStartsPtr = viewRaw.load(fromByteOffset: 16, as: UnsafePointer<UInt32>?.self)
        let ringCountsPtr = viewRaw.load(fromByteOffset: 24, as: UnsafePointer<UInt32>?.self)
        let ringKindsPtr = viewRaw.load(fromByteOffset: 32, as: UnsafePointer<UInt8>?.self)
        let ringCount = Int(viewRaw.load(fromByteOffset: 40, as: UInt32.self))
        let resolvedLodRaw = viewRaw.load(fromByteOffset: 44, as: UInt32.self)
        let buildTimeUs = viewRaw.load(fromByteOffset: 48, as: UInt64.self)

        var rings: [[(lat: Double, lon: Double)]] = []
        var kinds: [NativeFogRingKind] = []
        if ringCount > 0, let coordsPtr, let ringStartsPtr, let ringCountsPtr, let ringKindsPtr {
            rings.reserveCapacity(ringCount)
            kinds.reserveCapacity(ringCount)
            for r in 0..<ringCount {
                let startPair = Int(ringStartsPtr[r])
                let ptCount = Int(ringCountsPtr[r])
                guard startPair >= 0, ptCount >= 0, startPair + ptCount <= totalCoordPairs else {
                    continue
                }
                var ring: [(lat: Double, lon: Double)] = []
                ring.reserveCapacity(ptCount)
                for p in 0..<ptCount {
                    let base = (startPair + p) * 2
                    ring.append((lat: coordsPtr[base], lon: coordsPtr[base + 1]))
                }
                rings.append(ring)
                kinds.append(NativeFogRingKind(rawValue: ringKindsPtr[r]) ?? .revealedHole)
            }
        }

        let segPtr = facetsRaw.load(fromByteOffset: 0, as: UnsafePointer<Double>?.self)
        let segCount = Int(facetsRaw.load(fromByteOffset: 8, as: UInt32.self))
        var facets: [NativeFogFacetSegment] = []
        if segCount > 0, let segPtr {
            facets.reserveCapacity(segCount)
            for idx in 0..<segCount {
                let base = idx * 4
                facets.append(
                    NativeFogFacetSegment(
                        latA: segPtr[base],
                        lonA: segPtr[base + 1],
                        latB: segPtr[base + 2],
                        lonB: segPtr[base + 3]
                    )
                )
            }
        }

        let maskGeoJson: String?
        let frontierGeoJson: String?
        let facetsGeoJson: String?
        if emitGeoJson {
            let maskPtr = viewRaw.load(fromByteOffset: 56, as: UnsafePointer<UInt8>?.self)
            let maskLen = viewRaw.load(fromByteOffset: 64, as: Int.self)
            maskGeoJson = (maskPtr != nil && maskLen >= 0)
                ? String(decoding: UnsafeBufferPointer(start: maskPtr, count: maskLen), as: UTF8.self)
                : nil

            let frontierPtr = viewRaw.load(fromByteOffset: 72, as: UnsafePointer<UInt8>?.self)
            let frontierLen = viewRaw.load(fromByteOffset: 80, as: Int.self)
            frontierGeoJson = (frontierPtr != nil && frontierLen >= 0)
                ? String(decoding: UnsafeBufferPointer(start: frontierPtr, count: frontierLen), as: UTF8.self)
                : nil

            let facetsGeoPtr = facetsRaw.load(fromByteOffset: 16, as: UnsafePointer<UInt8>?.self)
            let facetsGeoLen = facetsRaw.load(fromByteOffset: 24, as: Int.self)
            facetsGeoJson = (facetsGeoPtr != nil && facetsGeoLen >= 0)
                ? String(decoding: UnsafeBufferPointer(start: facetsGeoPtr, count: facetsGeoLen), as: UTF8.self)
                : nil
        } else {
            maskGeoJson = nil
            frontierGeoJson = nil
            facetsGeoJson = nil
        }

        return NativeFogUnionResult(
            rings: rings,
            ringKinds: kinds,
            resolvedLod: NativeFogUnionLod(rawValue: resolvedLodRaw) ?? .res10,
            buildTimeUs: buildTimeUs,
            interiorFacets: facets,
            maskGeoJson: maskGeoJson,
            frontierGeoJson: frontierGeoJson,
            facetsGeoJson: facetsGeoJson
        )
    }

    private static func unpackRingLayer(
        viewRaw: UnsafeMutableRawBufferPointer,
        byteOffset: Int
    ) -> NativeFogRingLayer {
        // LP64 tv_fog_ring_layer_view_t (40 bytes):
        //   +0  coords_lat_lon, +8 total_coord_pairs, +12 ring_count,
        //   +16 ring_start_indices, +24 ring_point_counts, +32 ring_kinds
        let coordsPtr = viewRaw.load(fromByteOffset: byteOffset + 0, as: UnsafePointer<Double>?.self)
        let totalCoordPairs = Int(viewRaw.load(fromByteOffset: byteOffset + 8, as: UInt32.self))
        let ringCount = Int(viewRaw.load(fromByteOffset: byteOffset + 12, as: UInt32.self))
        let ringStartsPtr = viewRaw.load(fromByteOffset: byteOffset + 16, as: UnsafePointer<UInt32>?.self)
        let ringCountsPtr = viewRaw.load(fromByteOffset: byteOffset + 24, as: UnsafePointer<UInt32>?.self)
        let ringKindsPtr = viewRaw.load(fromByteOffset: byteOffset + 32, as: UnsafePointer<UInt8>?.self)

        var rings: [[(lat: Double, lon: Double)]] = []
        var kinds: [NativeFogRingKind] = []
        if ringCount > 0, let coordsPtr, let ringStartsPtr, let ringCountsPtr, let ringKindsPtr {
            rings.reserveCapacity(ringCount)
            kinds.reserveCapacity(ringCount)
            for r in 0..<ringCount {
                let startPair = Int(ringStartsPtr[r])
                let ptCount = Int(ringCountsPtr[r])
                guard startPair >= 0, ptCount >= 0, startPair + ptCount <= totalCoordPairs else {
                    continue
                }
                var ring: [(lat: Double, lon: Double)] = []
                ring.reserveCapacity(ptCount)
                for p in 0..<ptCount {
                    let base = (startPair + p) * 2
                    ring.append((lat: coordsPtr[base], lon: coordsPtr[base + 1]))
                }
                rings.append(ring)
                kinds.append(NativeFogRingKind(rawValue: ringKindsPtr[r]) ?? .revealedHole)
            }
        }
        return NativeFogRingLayer(rings: rings, ringKinds: kinds)
    }

    private static func unpackAmphitheaterResult(
        viewRaw: UnsafeMutableRawBufferPointer,
        facetsRaw: UnsafeMutableRawBufferPointer,
        emitGeoJson: Bool
    ) -> NativeFogAmphitheaterResult {
        let baseMask = unpackRingLayer(viewRaw: viewRaw, byteOffset: 0)
        let collarMask = unpackRingLayer(viewRaw: viewRaw, byteOffset: 40)
        let macroMask = unpackRingLayer(viewRaw: viewRaw, byteOffset: 80)
        let upperMask = unpackRingLayer(viewRaw: viewRaw, byteOffset: 120)
        let resolvedLodRaw = viewRaw.load(fromByteOffset: 160, as: UInt32.self)
        let buildTimeUs = viewRaw.load(fromByteOffset: 168, as: UInt64.self)

        let segPtr = facetsRaw.load(fromByteOffset: 0, as: UnsafePointer<Double>?.self)
        let segCount = Int(facetsRaw.load(fromByteOffset: 8, as: UInt32.self))
        var facets: [NativeFogFacetSegment] = []
        if segCount > 0, let segPtr {
            facets.reserveCapacity(segCount)
            for idx in 0..<segCount {
                let base = idx * 4
                facets.append(
                    NativeFogFacetSegment(
                        latA: segPtr[base],
                        lonA: segPtr[base + 1],
                        latB: segPtr[base + 2],
                        lonB: segPtr[base + 3]
                    )
                )
            }
        }

        func loadUtf8(ptrOffset: Int, lenOffset: Int, raw: UnsafeMutableRawBufferPointer) -> String? {
            let ptr = raw.load(fromByteOffset: ptrOffset, as: UnsafePointer<UInt8>?.self)
            let len = raw.load(fromByteOffset: lenOffset, as: Int.self)
            guard let ptr, len >= 0 else { return nil }
            return String(decoding: UnsafeBufferPointer(start: ptr, count: len), as: UTF8.self)
        }

        let maskGeoJson = emitGeoJson ? loadUtf8(ptrOffset: 176, lenOffset: 184, raw: viewRaw) : nil
        let frontierGeoJson = emitGeoJson ? loadUtf8(ptrOffset: 192, lenOffset: 200, raw: viewRaw) : nil
        let collarGeoJson = emitGeoJson ? loadUtf8(ptrOffset: 208, lenOffset: 216, raw: viewRaw) : nil
        let macroGeoJson = emitGeoJson ? loadUtf8(ptrOffset: 224, lenOffset: 232, raw: viewRaw) : nil
        let upperGeoJson = emitGeoJson ? loadUtf8(ptrOffset: 240, lenOffset: 248, raw: viewRaw) : nil
        let facetsGeoJson = emitGeoJson ? loadUtf8(ptrOffset: 16, lenOffset: 24, raw: facetsRaw) : nil

        return NativeFogAmphitheaterResult(
            baseMask: baseMask,
            collarMask: collarMask,
            macroMask: macroMask,
            upperMask: upperMask,
            interiorFacets: facets,
            resolvedLod: NativeFogUnionLod(rawValue: resolvedLodRaw) ?? .res10,
            buildTimeUs: buildTimeUs,
            maskGeoJson: maskGeoJson,
            frontierGeoJson: frontierGeoJson,
            collarGeoJson: collarGeoJson,
            macroGeoJson: macroGeoJson,
            upperGeoJson: upperGeoJson,
            facetsGeoJson: facetsGeoJson
        )
    }

    public func makeWorldTileRouter(maxOpenFiles: UInt32 = 16) throws -> NativeWorldTileRouterSession {
        typealias CreateFn = @convention(c) (UInt32) -> OpaquePointer?
        return try withLibrary { lib in
            let createFn = try symbol(lib, "tv_world_tile_router_create", as: CreateFn.self)
            guard let raw = createFn(maxOpenFiles) else {
                throw NativeCoreBridgeError.nativeStatus(NativeWorldTileStatus.outOfMemory.rawValue)
            }
            activeWorldRouterBoxesLock.lock()
            let id = nextWorldRouterBoxId
            nextWorldRouterBoxId &+= 1
            let box = WorldTileRouterHandleBox(id: id, rawHandle: raw)
            activeWorldRouterBoxes[id] = box
            activeWorldRouterBoxesLock.unlock()
            return NativeWorldTileRouterSession(bridge: self, box: box)
        }
    }

    internal func worldTileRouterSetPacks(
        box: WorldTileRouterHandleBox,
        packs: [NativeWorldPackEntry]
    ) throws -> UInt64 {
        guard packs.count <= 256 else {
            throw NativeCoreBridgeError.nativeStatus(NativeWorldTileStatus.invalidArg.rawValue)
        }
        typealias SetPacksFn = @convention(c) (
            OpaquePointer?,
            UnsafeRawPointer?,
            Int,
            UnsafeMutablePointer<UInt64>?
        ) -> Int32

        return try withLibrary { lib in
            let setPacksFn = try symbol(lib, "tv_world_tile_router_set_packs", as: SetPacksFn.self)

            // Allocate null-terminated C strings and LP64 packed tv_world_pack_entry_t array.
            var allocatedStrings: [UnsafeMutablePointer<CChar>] = []
            allocatedStrings.reserveCapacity(packs.count * 2)
            defer {
                for ptr in allocatedStrings {
                    free(ptr)
                }
            }

            let byteCount = max(1, packs.count) * WorldTileRouterLP64Layout.packEntrySize
            let entriesRaw = UnsafeMutableRawBufferPointer.allocate(
                byteCount: byteCount,
                alignment: WorldTileRouterLP64Layout.packEntryAlignment
            )
            defer { entriesRaw.deallocate() }
            if let base = entriesRaw.baseAddress {
                memset(base, 0, byteCount)
            }

            for (idx, pack) in packs.enumerated() {
                guard let idC = strdup(pack.packId), let pathC = strdup(pack.basemapPmtilesPath) else {
                    throw NativeCoreBridgeError.nativeStatus(NativeWorldTileStatus.outOfMemory.rawValue)
                }
                allocatedStrings.append(idC)
                allocatedStrings.append(pathC)

                let baseOff = idx * WorldTileRouterLP64Layout.packEntrySize
                entriesRaw.storeBytes(of: UnsafePointer<CChar>(idC), toByteOffset: baseOff + WorldTileRouterLP64Layout.packIdOffset, as: UnsafePointer<CChar>.self)
                entriesRaw.storeBytes(of: UnsafePointer<CChar>(pathC), toByteOffset: baseOff + WorldTileRouterLP64Layout.pathOffset, as: UnsafePointer<CChar>.self)
                entriesRaw.storeBytes(of: pack.minLon, toByteOffset: baseOff + WorldTileRouterLP64Layout.minLonOffset, as: Double.self)
                entriesRaw.storeBytes(of: pack.minLat, toByteOffset: baseOff + WorldTileRouterLP64Layout.minLatOffset, as: Double.self)
                entriesRaw.storeBytes(of: pack.maxLon, toByteOffset: baseOff + WorldTileRouterLP64Layout.maxLonOffset, as: Double.self)
                entriesRaw.storeBytes(of: pack.maxLat, toByteOffset: baseOff + WorldTileRouterLP64Layout.maxLatOffset, as: Double.self)
                entriesRaw.storeBytes(of: pack.priorityRank, toByteOffset: baseOff + WorldTileRouterLP64Layout.priorityRankOffset, as: UInt32.self)
                entriesRaw.storeBytes(of: pack.isClippedPoly ? UInt8(1) : UInt8(0), toByteOffset: baseOff + WorldTileRouterLP64Layout.isClippedPolyOffset, as: UInt8.self)
                entriesRaw.storeBytes(of: pack.isWorldBase ? UInt8(1) : UInt8(0), toByteOffset: baseOff + WorldTileRouterLP64Layout.isWorldBaseOffset, as: UInt8.self)
            }

            pthread_rwlock_rdlock(box.rwLock)
            defer { pthread_rwlock_unlock(box.rwLock) }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            var generation: UInt64 = 0
            let status = setPacksFn(raw, packs.isEmpty ? nil : entriesRaw.baseAddress, packs.count, &generation)
            try check(status)
            return generation
        }
    }

    internal func worldTileRouterGetTile(
        box: WorldTileRouterHandleBox,
        z: UInt8,
        x: UInt32,
        y: UInt32
    ) throws -> NativeWorldTileResult {
        typealias GetTileFn = @convention(c) (
            OpaquePointer?,
            UInt8,
            UInt32,
            UInt32,
            UnsafeMutableRawPointer?
        ) -> Int32
        typealias ResultDestroyFn = @convention(c) (UnsafeMutableRawPointer?) -> Void

        return try withLibrary { lib in
            let getTileFn = try symbol(lib, "tv_world_tile_router_get_tile", as: GetTileFn.self)
            let resultDestroyFn = try symbol(lib, "tv_world_tile_result_destroy", as: ResultDestroyFn.self)

            let resRaw = UnsafeMutableRawBufferPointer.allocate(
                byteCount: WorldTileRouterLP64Layout.tileResultSize,
                alignment: WorldTileRouterLP64Layout.tileResultAlignment
            )
            defer { resRaw.deallocate() }
            if let base = resRaw.baseAddress {
                memset(base, 0, WorldTileRouterLP64Layout.tileResultSize)
            }
            defer { resultDestroyFn(resRaw.baseAddress) }

            pthread_rwlock_rdlock(box.rwLock)
            defer { pthread_rwlock_unlock(box.rwLock) }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }

            let statusCode = getTileFn(raw, z, x, y, resRaw.baseAddress)
            let status = NativeWorldTileStatus(rawValue: statusCode) ?? .invalidArg
            guard status == .ok else {
                return NativeWorldTileResult(status: status)
            }

            let dataPtr = resRaw.load(
                fromByteOffset: WorldTileRouterLP64Layout.resultDataOffset,
                as: UnsafePointer<UInt8>?.self
            )
            let dataLen = resRaw.load(
                fromByteOffset: WorldTileRouterLP64Layout.resultLenOffset,
                as: Int.self
            )
            let generation = resRaw.load(
                fromByteOffset: WorldTileRouterLP64Layout.resultGenerationOffset,
                as: UInt64.self
            )
            let isGzipped = resRaw.load(
                fromByteOffset: WorldTileRouterLP64Layout.resultIsGzippedOffset,
                as: UInt8.self
            ) != 0
            let wasMerged = resRaw.load(
                fromByteOffset: WorldTileRouterLP64Layout.resultWasMergedOffset,
                as: UInt8.self
            ) != 0
            let sourcePackCount = resRaw.load(
                fromByteOffset: WorldTileRouterLP64Layout.resultSourcePackCountOffset,
                as: UInt16.self
            )

            let copiedData: Data
            if let dataPtr, dataLen > 0 {
                copiedData = Data(bytes: dataPtr, count: dataLen)
            } else {
                copiedData = Data()
            }

            return NativeWorldTileResult(
                status: .ok,
                data: copiedData,
                generation: generation,
                isGzipped: isGzipped,
                wasMerged: wasMerged,
                sourcePackCount: sourcePackCount
            )
        }
    }

    internal func worldTileRouterGeneration(box: WorldTileRouterHandleBox) throws -> UInt64 {
        typealias GenFn = @convention(c) (OpaquePointer?) -> UInt64
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_world_tile_router_generation", as: GenFn.self)
            pthread_rwlock_rdlock(box.rwLock)
            defer { pthread_rwlock_unlock(box.rwLock) }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            return fn(raw)
        }
    }

    internal func worldTileRouterOpenFdCount(box: WorldTileRouterHandleBox) throws -> UInt32 {
        typealias FdCountFn = @convention(c) (OpaquePointer?) -> UInt32
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_world_tile_router_open_fd_count", as: FdCountFn.self)
            pthread_rwlock_rdlock(box.rwLock)
            defer { pthread_rwlock_unlock(box.rwLock) }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            return fn(raw)
        }
    }

    internal func worldTileRouterMaxOpenFiles(box: WorldTileRouterHandleBox) throws -> UInt32 {
        typealias MaxFdFn = @convention(c) (OpaquePointer?) -> UInt32
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_world_tile_router_max_open_files", as: MaxFdFn.self)
            pthread_rwlock_rdlock(box.rwLock)
            defer { pthread_rwlock_unlock(box.rwLock) }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            return fn(raw)
        }
    }

    internal func worldTileRouterClose(box: WorldTileRouterHandleBox) {
        typealias DestroyFn = @convention(c) (OpaquePointer?) -> Void
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }

        pthread_rwlock_wrlock(box.rwLock)
        let raw = box.rawHandle
        box.rawHandle = nil
        pthread_rwlock_unlock(box.rwLock)

        activeWorldRouterBoxesLock.lock()
        activeWorldRouterBoxes.removeValue(forKey: box.id)
        activeWorldRouterBoxesLock.unlock()

        if let raw, let lib = handle, let destroySym = dlsym(lib, "tv_world_tile_router_destroy") {
            let destroyFn = unsafeBitCast(destroySym, to: DestroyFn.self)
            destroyFn(raw)
        }
    }

    public func volumetricFogSdfAbiVersion() throws -> UInt32 {
        try withLibrary { lib in
            try resolveUint32(lib, symbol: "tv_fog_volumetric_sdf_abi_version")
        }
    }

    public func volumetricFogDissolveWidthMeters(zoom: Double) throws -> Double {
        typealias DissolveFn = @convention(c) (Double) -> Double
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_volumetric_dissolve_width_meters", as: DissolveFn.self)
            return fn(zoom)
        }
    }

    public func defaultVolumetricFogTheme(_ palette: NativeFogThemePalette) throws -> NativeFogVolumetricTheme {
        typealias InitThemeFn = @convention(c) (UInt32, UnsafeMutableRawPointer?) -> Void
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_volumetric_theme_init_default", as: InitThemeFn.self)
            let themeRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 112, alignment: 8)
            defer { themeRaw.deallocate() }
            if let base = themeRaw.baseAddress { memset(base, 0, 112) }
            fn(palette.rawValue, themeRaw.baseAddress)
            return NativeFogVolumetricTheme(
                sunlitCrestRgb: (
                    themeRaw.load(fromByteOffset: 0, as: Float.self),
                    themeRaw.load(fromByteOffset: 4, as: Float.self),
                    themeRaw.load(fromByteOffset: 8, as: Float.self)
                ),
                midtoneBodyRgb: (
                    themeRaw.load(fromByteOffset: 12, as: Float.self),
                    themeRaw.load(fromByteOffset: 16, as: Float.self),
                    themeRaw.load(fromByteOffset: 20, as: Float.self)
                ),
                shadedUnderbellyRgb: (
                    themeRaw.load(fromByteOffset: 24, as: Float.self),
                    themeRaw.load(fromByteOffset: 28, as: Float.self),
                    themeRaw.load(fromByteOffset: 32, as: Float.self)
                ),
                groundVeilRgba: (
                    themeRaw.load(fromByteOffset: 36, as: Float.self),
                    themeRaw.load(fromByteOffset: 40, as: Float.self),
                    themeRaw.load(fromByteOffset: 44, as: Float.self),
                    themeRaw.load(fromByteOffset: 48, as: Float.self)
                ),
                clearingThreshold: themeRaw.load(fromByteOffset: 52, as: Float.self),
                clearingSoftness: themeRaw.load(fromByteOffset: 56, as: Float.self),
                troughAlphaFloor: themeRaw.load(fromByteOffset: 60, as: Float.self),
                deckBaseHeightM: themeRaw.load(fromByteOffset: 64, as: Float.self),
                deckTopHeightM: themeRaw.load(fromByteOffset: 68, as: Float.self),
                sigmaExtinction: themeRaw.load(fromByteOffset: 72, as: Float.self),
                lightEnergyFloor: themeRaw.load(fromByteOffset: 76, as: Float.self),
                maxCloudAlpha: themeRaw.load(fromByteOffset: 80, as: Float.self),
                reliefPeekThrough: themeRaw.load(fromByteOffset: 84, as: Float.self),
                palette: NativeFogThemePalette(rawValue: themeRaw.load(fromByteOffset: 88, as: UInt32.self)) ?? palette,
                isSunlightHud: themeRaw.load(fromByteOffset: 92, as: UInt32.self) != 0,
                raymarchSteps: themeRaw.load(fromByteOffset: 96, as: UInt32.self),
                reduceMotion: themeRaw.load(fromByteOffset: 100, as: UInt32.self) != 0,
                freezeWind: themeRaw.load(fromByteOffset: 104, as: UInt32.self) != 0
            )
        }
    }

    public func buildVolumetricNoise3dRgba8(
        sizePx: UInt32 = 64,
        seed: UInt32 = 0x54564647
    ) throws -> Data {
        typealias NoiseFn = @convention(c) (UInt32, UInt32, UnsafeMutablePointer<UInt8>?, Int) -> Int32
        let n = (sizePx == 0) ? UInt32(64) : sizePx
        guard n >= 16, n <= 128, (n & (n - 1)) == 0 else {
            throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
        }
        let byteLen = Int(n) * Int(n) * Int(n) * 4
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_build_volumetric_noise_3d_rgba8", as: NoiseFn.self)
            var out = Data(count: byteLen)
            let st: Int32 = out.withUnsafeMutableBytes { raw in
                let ptr = raw.bindMemory(to: UInt8.self).baseAddress
                return fn(n, seed, ptr, byteLen)
            }
            try check(st)
            return out
        }
    }

    public func makeFogSdfSession() throws -> NativeFogSdfSession {
        typealias CreateFn = @convention(c) (UnsafeMutablePointer<OpaquePointer?>?) -> Int32
        return try withLibrary { lib in
            let createFn = try symbol(lib, "tv_fog_sdf_session_create", as: CreateFn.self)
            var raw: OpaquePointer?
            let st = createFn(&raw)
            try check(st)
            guard let raw else {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.outOfMemory.rawValue)
            }
            activeFogSdfBoxesLock.lock()
            let id = nextFogSdfBoxId
            nextFogSdfBoxId &+= 1
            let box = FogSdfHandleBox(id: id, rawHandle: raw)
            activeFogSdfBoxes[id] = box
            activeFogSdfBoxesLock.unlock()
            return NativeFogSdfSession(bridge: self, box: box)
        }
    }

    private static func unpackFogSdfGridMeta(
        raw: UnsafeMutableRawBufferPointer,
        baseOffset: Int
    ) -> NativeFogSdfGridMeta {
        let anchorLat = raw.load(fromByteOffset: baseOffset + 0, as: Double.self)
        let anchorLon = raw.load(fromByteOffset: baseOffset + 8, as: Double.self)
        let widthM = raw.load(fromByteOffset: baseOffset + 16, as: Double.self)
        let heightM = raw.load(fromByteOffset: baseOffset + 24, as: Double.self)
        let mpt = raw.load(fromByteOffset: baseOffset + 32, as: Double.self)
        let dissolveM = raw.load(fromByteOffset: baseOffset + 40, as: Double.self)
        let guardM = raw.load(fromByteOffset: baseOffset + 48, as: Double.self)
        let minLat = raw.load(fromByteOffset: baseOffset + 56, as: Double.self)
        let maxLat = raw.load(fromByteOffset: baseOffset + 64, as: Double.self)
        let minLon = raw.load(fromByteOffset: baseOffset + 72, as: Double.self)
        let maxLon = raw.load(fromByteOffset: baseOffset + 80, as: Double.self)
        let widthPx = raw.load(fromByteOffset: baseOffset + 88, as: UInt32.self)
        let heightPx = raw.load(fromByteOffset: baseOffset + 92, as: UInt32.self)
        let lodRaw = raw.load(fromByteOffset: baseOffset + 96, as: UInt32.self)
        let ringCount = raw.load(fromByteOffset: baseOffset + 100, as: UInt32.self)
        let genId = raw.load(fromByteOffset: baseOffset + 104, as: UInt64.self)
        let buildUs = raw.load(fromByteOffset: baseOffset + 112, as: UInt64.self)
        return NativeFogSdfGridMeta(
            anchorLatDeg: anchorLat,
            anchorLonDeg: anchorLon,
            widthMeters: widthM,
            heightMeters: heightM,
            metersPerTexel: mpt,
            dissolveWidthMeters: dissolveM,
            subtexelGuardMeters: guardM,
            minLatDeg: minLat,
            maxLatDeg: maxLat,
            minLonDeg: minLon,
            maxLonDeg: maxLon,
            widthPx: widthPx,
            heightPx: heightPx,
            resolvedLod: NativeFogUnionLod(rawValue: lodRaw) ?? .res10,
            sourceRingCount: ringCount,
            generationId: genId,
            buildTimeUs: buildUs
        )
    }

    private static func checkedFogSdfMeta(
        _ viewRaw: UnsafeMutableRawBufferPointer
    ) throws -> NativeFogSdfGridMeta {
        let meta = unpackFogSdfGridMeta(raw: viewRaw, baseOffset: 16)
        let lod = viewRaw.load(fromByteOffset: 112, as: UInt32.self)
        guard (64...1024).contains(meta.widthPx), meta.widthPx.nonzeroBitCount == 1,
              meta.heightPx == meta.widthPx, meta.generationId > 0,
              (1...3).contains(lod), meta.anchorLatDeg.isFinite, meta.anchorLonDeg.isFinite,
              meta.metersPerTexel.isFinite, meta.metersPerTexel > 0,
              viewRaw.load(fromByteOffset: 8, as: Int.self) == Int(meta.widthPx * meta.heightPx) * 2 else {
            throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
        }
        return meta
    }

    private static func unpackFogSdfView(
        viewRaw: UnsafeMutableRawBufferPointer
    ) throws -> NativeFogSdfBuildResult {
        let meta = try checkedFogSdfMeta(viewRaw)
        guard let texPtr = viewRaw.load(fromByteOffset: 0, as: UnsafeRawPointer?.self) else {
            throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
        }
        let byteLen = viewRaw.load(fromByteOffset: 8, as: Int.self)
        let r16fData = Data(bytes: texPtr, count: byteLen)
        return NativeFogSdfBuildResult(r16fData: r16fData, meta: meta)
    }

    internal func fogSdfSessionCurrentView(box: FogSdfHandleBox) throws -> NativeFogSdfBuildResult {
        typealias CurrentViewFn = @convention(c) (OpaquePointer?, UnsafeMutableRawPointer?) -> Int32
        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_sdf_session_current_view", as: CurrentViewFn.self)
            let viewRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 136, alignment: 8)
            defer { viewRaw.deallocate() }
            if let base = viewRaw.baseAddress { memset(base, 0, 136) }

            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            guard !box.paired, let source = box.source else { throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.needsFullRebuild.rawValue) }
            source.lock.lock()
            defer { source.lock.unlock() }
            guard source.rawHandle != nil, source.sdfReady, source.revision == box.sourceRevision else {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.needsFullRebuild.rawValue)
            }
            try check(fn(raw, viewRaw.baseAddress))
            return try Self.unpackFogSdfView(viewRaw: viewRaw)
        }
    }

    private static func packSdfViewport(_ viewport: NativeFogSdfViewportParams, into vpRaw: UnsafeMutableRawBufferPointer) {
        if let base = vpRaw.baseAddress { memset(base, 0, 248) }

        vpRaw.storeBytes(of: viewport.centerLatDeg, toByteOffset: 0, as: Double.self)
        vpRaw.storeBytes(of: viewport.centerLonDeg, toByteOffset: 8, as: Double.self)
        vpRaw.storeBytes(of: viewport.zoom, toByteOffset: 16, as: Double.self)
        vpRaw.storeBytes(of: viewport.pitchRad, toByteOffset: 24, as: Double.self)
        vpRaw.storeBytes(of: viewport.bearingRad, toByteOffset: 32, as: Double.self)
        vpRaw.storeBytes(of: viewport.fovRad, toByteOffset: 40, as: Double.self)
        vpRaw.storeBytes(of: viewport.viewportWidthPt, toByteOffset: 48, as: Double.self)
        vpRaw.storeBytes(of: viewport.viewportHeightPt, toByteOffset: 56, as: Double.self)
        vpRaw.storeBytes(of: viewport.overscanFactor, toByteOffset: 64, as: Double.self)

        if let proj = viewport.nearClippedProjColMajor {
            for i in 0..<16 {
                vpRaw.storeBytes(of: proj[i], toByteOffset: 72 + i * 8, as: Double.self)
            }
            vpRaw.storeBytes(of: UInt32(1), toByteOffset: 200, as: UInt32.self)
        }
        vpRaw.storeBytes(of: viewport.gridSizePx, toByteOffset: 204, as: UInt32.self)
        vpRaw.storeBytes(of: viewport.lodOverride.rawValue, toByteOffset: 208, as: UInt32.self)

        if let fb = viewport.explicitFrustumBBox {
            vpRaw.storeBytes(of: UInt32(1), toByteOffset: 212, as: UInt32.self)
            vpRaw.storeBytes(of: fb.minLat, toByteOffset: 216, as: Double.self)
            vpRaw.storeBytes(of: fb.maxLat, toByteOffset: 224, as: Double.self)
            vpRaw.storeBytes(of: fb.minLon, toByteOffset: 232, as: Double.self)
            vpRaw.storeBytes(of: fb.maxLon, toByteOffset: 240, as: Double.self)
        }
    }

    internal func fogSdfPair(
        box: FogSdfHandleBox, requested: FogUnionHandleBox?, viewport: NativeFogSdfViewportParams?, cell: UInt64?
    ) throws -> NativeFogSdfPairedResult {
        typealias Build = @convention(c) (OpaquePointer?, OpaquePointer?, UnsafeRawPointer?, UnsafeMutableRawPointer?) -> Int32
        typealias Current = @convention(c) (OpaquePointer?, UnsafeMutableRawPointer?) -> Int32
        typealias Patch = @convention(c) (OpaquePointer?, OpaquePointer?, UInt64, UnsafeMutableRawPointer?, UnsafeMutableRawPointer?) -> Int32
        return try withLibrary { lib in
            box.lock.lock()
            defer { box.lock.unlock() }
            guard let raw = box.rawHandle else { throw NativeCoreBridgeError.bridgeClosed }
            guard let source = requested ?? box.source else {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.needsFullRebuild.rawValue)
            }
            source.lock.lock()
            defer { source.lock.unlock() }
            let current = box.paired && box.source === source && box.sourceRevision == source.revision
            var published = false
            defer { if !published { box.source = nil; box.paired = false } }
            guard let union = source.rawHandle else { throw NativeCoreBridgeError.bridgeClosed }
            if viewport == nil && (!current || !source.sdfReady) {
                if cell != nil { return .empty(.needsFullRebuild) }
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.needsFullRebuild.rawValue)
            }
            guard source.sdfReady else { throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue) }
            let pair = UnsafeMutableRawBufferPointer.allocate(byteCount: 248, alignment: 8)
            let dirty = UnsafeMutableRawBufferPointer.allocate(byteCount: 24, alignment: 8)
            defer { pair.deallocate(); dirty.deallocate() }
            pair.initializeMemory(as: UInt8.self, repeating: 0)
            dirty.initializeMemory(as: UInt8.self, repeating: 0)
            let code: Int32
            if let viewport {
                if let p = viewport.nearClippedProjColMajor, p.count < 16 {
                    throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
                }
                let vp = UnsafeMutableRawBufferPointer.allocate(byteCount: 248, alignment: 8)
                defer { vp.deallocate() }
                Self.packSdfViewport(viewport, into: vp)
                let fn = try symbol(lib, "tv_fog_sdf_build_paired_viewport_r16f", as: Build.self)
                code = fn(raw, union, vp.baseAddress, pair.baseAddress)
            } else if let cell {
                let fn = try symbol(lib, "tv_fog_core_patch_paired_h3", as: Patch.self)
                code = fn(raw, union, cell, dirty.baseAddress, pair.baseAddress)
            } else {
                let fn = try symbol(lib, "tv_fog_sdf_current_paired_view", as: Current.self)
                code = fn(raw, pair.baseAddress)
            }
            guard let status = NativeFogSdfStatus(rawValue: code) else { throw NativeCoreBridgeError.nativeStatus(code) }
            if status != .ok {
                if status == .noOp && cell != nil { published = true }
                if requested == nil { throw NativeCoreBridgeError.nativeStatus(code) }
                return .empty(status)
            }
            let meta = try Self.checkedFogSdfMeta(pair)
            let generation = pair.load(fromByteOffset: 224, as: UInt64.self)
            let maskRevision = pair.load(fromByteOffset: 240, as: UInt64.self)
            guard generation == meta.generationId, maskRevision > 0,
                  let texels = pair.load(as: UnsafeRawPointer?.self) else {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
            }
            let ringView = UnsafeMutableRawBufferPointer(rebasing: pair[136..<224])
            let facets = UnsafeMutableRawBufferPointer.allocate(byteCount: 32, alignment: 8)
            defer { facets.deallocate() }
            facets.initializeMemory(as: UInt8.self, repeating: 0)
            let rings = Self.unpackFogUnionResult(viewRaw: ringView, facetsRaw: facets, emitGeoJson: false)
            guard rings.rings.count == Int(meta.sourceRingCount), rings.resolvedLod == meta.resolvedLod,
                  rings.rings.allSatisfy({ $0.count >= 4 }) else {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
            }
            let rect = NativeFogSdfDirtyRect(
                x0: dirty.load(as: UInt32.self), y0: dirty.load(fromByteOffset: 4, as: UInt32.self),
                width: dirty.load(fromByteOffset: 8, as: UInt32.self), height: dirty.load(fromByteOffset: 12, as: UInt32.self),
                patchTimeUs: dirty.load(fromByteOffset: 16, as: UInt64.self))
            let width = cell == nil ? meta.widthPx : rect.width
            let height = cell == nil ? meta.heightPx : rect.height
            guard width > 0, height > 0, width <= meta.widthPx, height <= meta.heightPx,
                  rect.x0 <= meta.widthPx - width, rect.y0 <= meta.heightPx - height,
                  cell == nil || (width <= 192 && height <= 192) else {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
            }
            var data = Data(count: Int(width * height) * 2)
            data.withUnsafeMutableBytes { dst in
                guard let start = dst.baseAddress else { return }
                let rowBytes = Int(width) * 2
                for row in 0..<Int(height) {
                    let offset = ((row + Int(rect.y0)) * Int(meta.widthPx) + Int(rect.x0)) * 2
                    memcpy(start.advanced(by: row * rowBytes), texels.advanced(by: offset), rowBytes)
                }
            }
            box.source = source
            box.sourceRevision = source.revision
            box.paired = true
            published = true
            return NativeFogSdfPairedResult(status: status, exactM0: rings, meta: meta, r16fData: data,
                dirtyRect: rect, geometryRevision: pair.load(fromByteOffset: 232, as: UInt64.self),
                maskRevision: maskRevision)
        }
    }

    internal func fogSdfSessionBuildViewportR16f(
        sdfBox: FogSdfHandleBox,
        unionBox: FogUnionHandleBox,
        viewport: NativeFogSdfViewportParams
    ) throws -> NativeFogSdfBuildResult {
        typealias BuildFn = @convention(c) (
            OpaquePointer?,
            OpaquePointer?,
            UnsafeRawPointer?,
            UnsafeMutableRawPointer?
        ) -> Int32

        return try withLibrary { lib in
            // INVARIANT: Canonical lock hierarchy is rwLock -> FogSdfHandleBox.lock -> FogUnionHandleBox.lock.
            sdfBox.lock.lock()
            defer { sdfBox.lock.unlock() }
            sdfBox.source = nil
            sdfBox.paired = false
            unionBox.lock.lock()
            defer { unionBox.lock.unlock() }

            guard let sdfRaw = sdfBox.rawHandle, let unionRaw = unionBox.rawHandle else {
                throw NativeCoreBridgeError.bridgeClosed
            }
            guard unionBox.sdfReady else { throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue) }
            if let proj = viewport.nearClippedProjColMajor, proj.count < 16 {
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
            }
            let buildFn = try symbol(lib, "tv_fog_sdf_build_viewport_r16f", as: BuildFn.self)

            let vpRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 248, alignment: 8)
            defer { vpRaw.deallocate() }
            Self.packSdfViewport(viewport, into: vpRaw)

            let viewRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 136, alignment: 8)
            defer { viewRaw.deallocate() }
            if let base = viewRaw.baseAddress { memset(base, 0, 136) }

            try check(buildFn(sdfRaw, unionRaw, vpRaw.baseAddress, viewRaw.baseAddress))
            let result = try Self.unpackFogSdfView(viewRaw: viewRaw)
            sdfBox.source = unionBox
            sdfBox.sourceRevision = unionBox.revision
            return result
        }
    }

    internal func fogSdfSessionPatchUnlockedHexR16f(
        sdfBox: FogSdfHandleBox,
        unionBox: FogUnionHandleBox,
        centerLatDeg: Double,
        centerLonDeg: Double,
        vertexCoordsDeg: [(lat: Double, lon: Double)]?
    ) throws -> NativeFogSdfPatchResult {
        typealias PatchFn = @convention(c) (
            OpaquePointer?,
            OpaquePointer?,
            Double,
            Double,
            UnsafePointer<Double>?,
            UnsafePointer<Double>?,
            UInt32,
            UnsafeMutableRawPointer?,
            UnsafeMutableRawPointer?
        ) -> Int32

        return try withLibrary { lib in
            sdfBox.lock.lock()
            defer { sdfBox.lock.unlock() }
            unionBox.lock.lock()
            defer { unionBox.lock.unlock() }
            if sdfBox.paired || sdfBox.source !== unionBox || !unionBox.sdfReady || sdfBox.sourceRevision != unionBox.revision {
                sdfBox.source = nil
            }
            guard let sdfRaw = sdfBox.rawHandle, let unionRaw = unionBox.rawHandle else {
                sdfBox.source = nil
                throw NativeCoreBridgeError.bridgeClosed
            }
            if let vertexCoordsDeg, !(3...16).contains(vertexCoordsDeg.count) {
                sdfBox.source = nil
                throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
            }
            guard sdfBox.source != nil else { return NativeFogSdfPatchResult(status: .needsFullRebuild) }
            var committed = false
            defer { if !committed { sdfBox.source = nil } }
            let vLats = vertexCoordsDeg?.map(\.lat) ?? []
            let vLons = vertexCoordsDeg?.map(\.lon) ?? []
            let patchFn = try symbol(lib, "tv_fog_sdf_patch_unlocked_hex_r16f", as: PatchFn.self)

            let dirtyRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 24, alignment: 8)
            defer { dirtyRaw.deallocate() }
            if let base = dirtyRaw.baseAddress { memset(base, 0, 24) }

            let viewRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 136, alignment: 8)
            defer { viewRaw.deallocate() }
            if let base = viewRaw.baseAddress { memset(base, 0, 136) }

            let vCount = UInt32(vLats.count)
            let code = vLats.withUnsafeBufferPointer { latBuf in
                vLons.withUnsafeBufferPointer { lonBuf in
                    patchFn(
                        sdfRaw,
                        unionRaw,
                        centerLatDeg,
                        centerLonDeg,
                        vCount == 0 ? nil : latBuf.baseAddress,
                        vCount == 0 ? nil : lonBuf.baseAddress,
                        vCount,
                        dirtyRaw.baseAddress,
                        viewRaw.baseAddress
                    )
                }
            }

            let st = NativeFogSdfStatus(rawValue: code) ?? .invalidArg
            if st == .noOp {
                committed = true
                return NativeFogSdfPatchResult(status: .noOp)
            }
            if st == .needsFullRebuild || st == .needsExactM0 {
                sdfBox.source = nil
                return NativeFogSdfPatchResult(status: st)
            }
            if st == .invalidArg || st == .outOfMemory {
                sdfBox.source = nil
                throw NativeCoreBridgeError.nativeStatus(code)
            }

            let x0 = dirtyRaw.load(fromByteOffset: 0, as: UInt32.self)
            let y0 = dirtyRaw.load(fromByteOffset: 4, as: UInt32.self)
            let dw = dirtyRaw.load(fromByteOffset: 8, as: UInt32.self)
            let dh = dirtyRaw.load(fromByteOffset: 12, as: UInt32.self)
            let patchUs = dirtyRaw.load(fromByteOffset: 16, as: UInt64.self)
            let rect = NativeFogSdfDirtyRect(x0: x0, y0: y0, width: dw, height: dh, patchTimeUs: patchUs)

            guard let texPtr = viewRaw.load(fromByteOffset: 0, as: UnsafePointer<UInt16>?.self),
                  let meta = try? Self.checkedFogSdfMeta(viewRaw) else {
                sdfBox.source = nil
                return NativeFogSdfPatchResult(status: .needsFullRebuild)
            }
            var subRectData = Data()
            if st == .ok {
                guard (1...192).contains(dw), (1...192).contains(dh),
                      dw <= meta.widthPx, dh <= meta.heightPx, x0 <= meta.widthPx - dw, y0 <= meta.heightPx - dh else {
                    sdfBox.source = nil
                    return NativeFogSdfPatchResult(status: .needsFullRebuild)
                }
                let rowBytes = Int(dw) * MemoryLayout<UInt16>.size
                subRectData = Data(count: rowBytes * Int(dh))
                subRectData.withUnsafeMutableBytes { dstRaw in
                    guard let dstBase = dstRaw.baseAddress else { return }
                    let stride = Int(meta.widthPx)
                    for row in 0..<Int(dh) {
                        let srcRow = texPtr.advanced(by: (Int(y0) + row) * stride + Int(x0))
                        memcpy(dstBase.advanced(by: row * rowBytes), srcRow, rowBytes)
                    }
                }
            }

            committed = true
            return NativeFogSdfPatchResult(
                status: st,
                dirtyRect: rect,
                dirtySubRectR16fData: subRectData,
                meta: meta
            )
        }
    }

    internal func fogSdfSessionClose(box: FogSdfHandleBox) {
        typealias DestroyFn = @convention(c) (OpaquePointer?) -> Void
        pthread_rwlock_rdlock(rwLock)
        defer { pthread_rwlock_unlock(rwLock) }

        box.lock.lock()
        let raw = box.rawHandle
        box.rawHandle = nil
        box.lock.unlock()

        activeFogSdfBoxesLock.lock()
        activeFogSdfBoxes.removeValue(forKey: box.id)
        activeFogSdfBoxesLock.unlock()

        if let raw, let lib = handle, let destroySym = dlsym(lib, "tv_fog_sdf_session_destroy") {
            let destroyFn = unsafeBitCast(destroySym, to: DestroyFn.self)
            destroyFn(raw)
        }
    }

    public func computeVolumetricFrameUniforms(
        sdfMeta: NativeFogSdfGridMeta? = nil,
        camera: NativeFogCameraFrame,
        theme: NativeFogVolumetricTheme
    ) throws -> NativeFogVolumetricUniforms {
        if let proj = camera.nearClippedProjColMajor, proj.count < 16 {
            throw NativeCoreBridgeError.nativeStatus(NativeFogSdfStatus.invalidArg.rawValue)
        }
        typealias UniformsFn = @convention(c) (
            UnsafeRawPointer?,
            UnsafeRawPointer?,
            UnsafeRawPointer?,
            UnsafeMutableRawPointer?
        ) -> Int32

        return try withLibrary { lib in
            let fn = try symbol(lib, "tv_fog_compute_volumetric_frame_uniforms", as: UniformsFn.self)

            let metaRaw: UnsafeMutableRawBufferPointer?
            if let sdfMeta {
                let buf = UnsafeMutableRawBufferPointer.allocate(byteCount: 120, alignment: 8)
                if let base = buf.baseAddress { memset(base, 0, 120) }
                buf.storeBytes(of: sdfMeta.anchorLatDeg, toByteOffset: 0, as: Double.self)
                buf.storeBytes(of: sdfMeta.anchorLonDeg, toByteOffset: 8, as: Double.self)
                buf.storeBytes(of: sdfMeta.widthMeters, toByteOffset: 16, as: Double.self)
                buf.storeBytes(of: sdfMeta.heightMeters, toByteOffset: 24, as: Double.self)
                buf.storeBytes(of: sdfMeta.metersPerTexel, toByteOffset: 32, as: Double.self)
                buf.storeBytes(of: sdfMeta.dissolveWidthMeters, toByteOffset: 40, as: Double.self)
                buf.storeBytes(of: sdfMeta.subtexelGuardMeters, toByteOffset: 48, as: Double.self)
                buf.storeBytes(of: sdfMeta.minLatDeg, toByteOffset: 56, as: Double.self)
                buf.storeBytes(of: sdfMeta.maxLatDeg, toByteOffset: 64, as: Double.self)
                buf.storeBytes(of: sdfMeta.minLonDeg, toByteOffset: 72, as: Double.self)
                buf.storeBytes(of: sdfMeta.maxLonDeg, toByteOffset: 80, as: Double.self)
                buf.storeBytes(of: sdfMeta.widthPx, toByteOffset: 88, as: UInt32.self)
                buf.storeBytes(of: sdfMeta.heightPx, toByteOffset: 92, as: UInt32.self)
                buf.storeBytes(of: sdfMeta.resolvedLod.rawValue, toByteOffset: 96, as: UInt32.self)
                buf.storeBytes(of: sdfMeta.sourceRingCount, toByteOffset: 100, as: UInt32.self)
                buf.storeBytes(of: sdfMeta.generationId, toByteOffset: 104, as: UInt64.self)
                buf.storeBytes(of: sdfMeta.buildTimeUs, toByteOffset: 112, as: UInt64.self)
                metaRaw = buf
            } else {
                metaRaw = nil
            }
            defer { metaRaw?.deallocate() }

            let camRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 304, alignment: 8)
            defer { camRaw.deallocate() }
            if let base = camRaw.baseAddress { memset(base, 0, 304) }
            camRaw.storeBytes(of: camera.centerLatDeg, toByteOffset: 0, as: Double.self)
            camRaw.storeBytes(of: camera.centerLonDeg, toByteOffset: 8, as: Double.self)
            camRaw.storeBytes(of: camera.zoom, toByteOffset: 16, as: Double.self)
            camRaw.storeBytes(of: camera.pitchRad, toByteOffset: 24, as: Double.self)
            camRaw.storeBytes(of: camera.bearingRad, toByteOffset: 32, as: Double.self)
            camRaw.storeBytes(of: camera.fovRad, toByteOffset: 40, as: Double.self)
            camRaw.storeBytes(of: camera.viewportWidthPt, toByteOffset: 48, as: Double.self)
            camRaw.storeBytes(of: camera.viewportHeightPt, toByteOffset: 56, as: Double.self)
            camRaw.storeBytes(of: camera.windTimeSeconds, toByteOffset: 64, as: Double.self)
            if let proj = camera.nearClippedProjColMajor {
                for i in 0..<16 {
                    camRaw.storeBytes(of: proj[i], toByteOffset: 72 + i * 8, as: Double.self)
                }
                camRaw.storeBytes(of: UInt32(1), toByteOffset: 200, as: UInt32.self)
            }
            let slotCount = min(camera.unlockAnims.count, 4)
            camRaw.storeBytes(of: UInt32(slotCount), toByteOffset: 204, as: UInt32.self)
            for i in 0..<slotCount {
                let off = 208 + i * 24
                let slot = camera.unlockAnims[i]
                camRaw.storeBytes(of: slot.latDeg, toByteOffset: off + 0, as: Double.self)
                camRaw.storeBytes(of: slot.lonDeg, toByteOffset: off + 8, as: Double.self)
                camRaw.storeBytes(of: slot.radiusMeters, toByteOffset: off + 16, as: Float.self)
                camRaw.storeBytes(of: slot.elapsedMs, toByteOffset: off + 20, as: Float.self)
            }

            let themeRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 112, alignment: 8)
            defer { themeRaw.deallocate() }
            if let base = themeRaw.baseAddress { memset(base, 0, 112) }
            themeRaw.storeBytes(of: theme.sunlitCrestRgb.0, toByteOffset: 0, as: Float.self)
            themeRaw.storeBytes(of: theme.sunlitCrestRgb.1, toByteOffset: 4, as: Float.self)
            themeRaw.storeBytes(of: theme.sunlitCrestRgb.2, toByteOffset: 8, as: Float.self)
            themeRaw.storeBytes(of: theme.midtoneBodyRgb.0, toByteOffset: 12, as: Float.self)
            themeRaw.storeBytes(of: theme.midtoneBodyRgb.1, toByteOffset: 16, as: Float.self)
            themeRaw.storeBytes(of: theme.midtoneBodyRgb.2, toByteOffset: 20, as: Float.self)
            themeRaw.storeBytes(of: theme.shadedUnderbellyRgb.0, toByteOffset: 24, as: Float.self)
            themeRaw.storeBytes(of: theme.shadedUnderbellyRgb.1, toByteOffset: 28, as: Float.self)
            themeRaw.storeBytes(of: theme.shadedUnderbellyRgb.2, toByteOffset: 32, as: Float.self)
            themeRaw.storeBytes(of: theme.groundVeilRgba.0, toByteOffset: 36, as: Float.self)
            themeRaw.storeBytes(of: theme.groundVeilRgba.1, toByteOffset: 40, as: Float.self)
            themeRaw.storeBytes(of: theme.groundVeilRgba.2, toByteOffset: 44, as: Float.self)
            themeRaw.storeBytes(of: theme.groundVeilRgba.3, toByteOffset: 48, as: Float.self)
            themeRaw.storeBytes(of: theme.clearingThreshold, toByteOffset: 52, as: Float.self)
            themeRaw.storeBytes(of: theme.clearingSoftness, toByteOffset: 56, as: Float.self)
            themeRaw.storeBytes(of: theme.troughAlphaFloor, toByteOffset: 60, as: Float.self)
            themeRaw.storeBytes(of: theme.deckBaseHeightM, toByteOffset: 64, as: Float.self)
            themeRaw.storeBytes(of: theme.deckTopHeightM, toByteOffset: 68, as: Float.self)
            themeRaw.storeBytes(of: theme.sigmaExtinction, toByteOffset: 72, as: Float.self)
            themeRaw.storeBytes(of: theme.lightEnergyFloor, toByteOffset: 76, as: Float.self)
            themeRaw.storeBytes(of: theme.maxCloudAlpha, toByteOffset: 80, as: Float.self)
            themeRaw.storeBytes(of: theme.reliefPeekThrough, toByteOffset: 84, as: Float.self)
            themeRaw.storeBytes(of: theme.palette.rawValue, toByteOffset: 88, as: UInt32.self)
            themeRaw.storeBytes(of: UInt32(theme.isSunlightHud ? 1 : 0), toByteOffset: 92, as: UInt32.self)
            themeRaw.storeBytes(of: theme.raymarchSteps, toByteOffset: 96, as: UInt32.self)
            themeRaw.storeBytes(of: UInt32(theme.reduceMotion ? 1 : 0), toByteOffset: 100, as: UInt32.self)
            themeRaw.storeBytes(of: UInt32(theme.freezeWind ? 1 : 0), toByteOffset: 104, as: UInt32.self)

            let uboRaw = UnsafeMutableRawBufferPointer.allocate(byteCount: 288, alignment: 16)
            defer { uboRaw.deallocate() }
            if let base = uboRaw.baseAddress { memset(base, 0, 288) }

            try check(fn(metaRaw?.baseAddress, camRaw.baseAddress, themeRaw.baseAddress, uboRaw.baseAddress))

            let rawBytes = Data(bytes: uboRaw.baseAddress!, count: 288)
            var floats = [Float](repeating: 0, count: 72)
            for i in 0..<72 {
                floats[i] = uboRaw.load(fromByteOffset: i * 4, as: Float.self)
            }
            return NativeFogVolumetricUniforms(rawBytes: rawBytes, floats: floats)
        }
    }

    public func close() {
        typealias DestroyFogFn = @convention(c) (OpaquePointer?) -> Void
        typealias DestroyFogSdfFn = @convention(c) (OpaquePointer?) -> Void
        typealias DestroyWorldRouterFn = @convention(c) (OpaquePointer?) -> Void
        pthread_rwlock_wrlock(rwLock)
        // INVARIANT: close any cached tv_route_actor_t, tv_fog_sdf_session_t, tv_fog_union_t, and tv_world_tile_router_t sessions BEFORE dlclose() unmaps the native library.
        routeActorCache.invalidate()
        activeFogSdfBoxesLock.lock()
        let remainingSdfBoxes = Array(activeFogSdfBoxes.values)
        activeFogSdfBoxes.removeAll()
        activeFogSdfBoxesLock.unlock()
        if let lib = handle, !remainingSdfBoxes.isEmpty, let destroySym = dlsym(lib, "tv_fog_sdf_session_destroy") {
            let destroyFn = unsafeBitCast(destroySym, to: DestroyFogSdfFn.self)
            for box in remainingSdfBoxes {
                box.lock.lock()
                let raw = box.rawHandle
                box.rawHandle = nil
                box.lock.unlock()
                if let raw {
                    destroyFn(raw)
                }
            }
        }
        activeFogBoxesLock.lock()
        let remainingBoxes = Array(activeFogBoxes.values)
        activeFogBoxes.removeAll()
        activeFogBoxesLock.unlock()
        if let lib = handle, !remainingBoxes.isEmpty, let destroySym = dlsym(lib, "tv_fog_union_destroy") {
            let destroyFn = unsafeBitCast(destroySym, to: DestroyFogFn.self)
            for box in remainingBoxes {
                box.lock.lock()
                let raw = box.rawHandle
                box.rawHandle = nil
                box.lock.unlock()
                if let raw {
                    destroyFn(raw)
                }
            }
        }
        activeWorldRouterBoxesLock.lock()
        let remainingWorldBoxes = Array(activeWorldRouterBoxes.values)
        activeWorldRouterBoxes.removeAll()
        activeWorldRouterBoxesLock.unlock()
        if let lib = handle, !remainingWorldBoxes.isEmpty, let destroySym = dlsym(lib, "tv_world_tile_router_destroy") {
            let destroyFn = unsafeBitCast(destroySym, to: DestroyWorldRouterFn.self)
            for box in remainingWorldBoxes {
                pthread_rwlock_wrlock(box.rwLock)
                let raw = box.rawHandle
                box.rawHandle = nil
                pthread_rwlock_unlock(box.rwLock)
                if let raw {
                    destroyFn(raw)
                }
            }
        }
        let current = handle
        handle = nil
        pthread_rwlock_unlock(rwLock)
        if let current {
            dlclose(current)
        }
    }

    private func resolveUint32(_ lib: UnsafeMutableRawPointer, symbol: String) throws -> UInt32 {
        guard let rawSym = dlsym(lib, symbol) else {
            throw NativeCoreBridgeError.missingSymbol(symbol)
        }
        let fn = unsafeBitCast(rawSym, to: Uint32Fn.self)
        return fn()
    }
}

#if canImport(RecABI)
private extension NativeTrackPoint {
    var gpsFix: tv_rec_gps_fix_t {
        tv_rec_gps_fix_t(timestamp_ms: timestampMs, lat_deg: lat, lon_deg: lon, altitude_m: altitude,
            horizontal_accuracy_m: accuracy, speed_mps: speed, segment_index: segment, flags: flags)
    }
}
#endif
