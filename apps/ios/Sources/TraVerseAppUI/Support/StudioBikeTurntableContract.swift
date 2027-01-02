import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

public enum GarageBikeProfileKey: String, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case gravel = "gravel"
    case road = "road"
    case city = "city"
    case mtb = "mtb"

    public var manifestKey: String { rawValue }

    public var valhallaProfile: BikeValhallaProfile {
        switch self {
        case .gravel: return .lightGravel
        case .road: return .road
        case .city: return .city
        case .mtb: return .mtb
        }
    }

    public var defaultDisplayNameRu: String {
        switch self {
        case .gravel: return "Гравел"
        case .road: return "Шоссе"
        case .city: return "Город"
        case .mtb: return "МТБ"
        }
    }

    public static func fromValhallaProfile(_ profile: BikeValhallaProfile) -> GarageBikeProfileKey {
        switch profile {
        case .lightGravel: return .gravel
        case .road: return .road
        case .city: return .city
        case .mtb: return .mtb
        }
    }

    public static func fromManifestKey(_ rawKey: String) -> GarageBikeProfileKey? {
        let normalized = rawKey.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return GarageBikeProfileKey(rawValue: normalized)
    }
}

public enum GarageBikeAnchorKey: String, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case chain = "chain"
    case brakePads = "brakePads"
    case tires = "tires"
    case cassette = "cassette"
    case forkService = "forkService"

    public var manifestKey: String { rawValue }

    public var ordinal: Int {
        switch self {
        case .chain: return 0
        case .brakePads: return 1
        case .tires: return 2
        case .cassette: return 3
        case .forkService: return 4
        }
    }

    public var preset: MaintenanceComponentPreset {
        switch self {
        case .chain: return .chain
        case .brakePads: return .brakePads
        case .tires: return .tires
        case .cassette: return .cassette
        case .forkService: return .forkService
        }
    }

    public var preferredViewingAngleDeg: Double {
        switch self {
        case .chain, .tires, .cassette: return 330.0
        case .brakePads: return 150.0
        case .forkService: return 35.0
        }
    }

    public var defaultLabelRu: String {
        switch self {
        case .chain: return "Цепь"
        case .brakePads: return "Колодки"
        case .tires: return "Покрышки"
        case .cassette: return "Кассета"
        case .forkService: return "ТО вилки"
        }
    }

    public var maintenanceFocus: BikeMaintenanceFocus {
        switch self {
        case .chain: return .chain
        case .brakePads: return .pads
        case .tires: return .tires
        case .cassette: return .cassette
        case .forkService: return .forkService
        }
    }

    public static func fromPreset(_ preset: MaintenanceComponentPreset) -> GarageBikeAnchorKey? {
        switch preset {
        case .chain: return .chain
        case .brakePads: return .brakePads
        case .tires: return .tires
        case .cassette: return .cassette
        case .forkService: return .forkService
        case .tubelessSealant, .custom: return nil
        }
    }

    public static func fromManifestKey(_ rawKey: String) -> GarageBikeAnchorKey? {
        GarageBikeAnchorKey(rawValue: rawKey.trimmingCharacters(in: .whitespacesAndNewlines))
    }
}

public extension BikeMaintenanceFocus {
    var anchorKey: GarageBikeAnchorKey {
        switch self {
        case .chain: return .chain
        case .pads: return .brakePads
        case .tires: return .tires
        case .cassette: return .cassette
        case .forkService: return .forkService
        }
    }

    static func fromPreset(_ preset: MaintenanceComponentPreset) -> BikeMaintenanceFocus? {
        GarageBikeAnchorKey.fromPreset(preset)?.maintenanceFocus
    }
}

public struct GarageBikeAnchor: Equatable, Hashable, Sendable {
    public let u: Double
    public let v: Double
    public let radius: Double
    public let visible: Bool

    public var r: Double { radius }
    public var occluded: Bool { !visible }

    public init?(u: Double, v: Double, radius: Double, visible: Bool) {
        guard u.isFinite, (0.0...1.0).contains(u),
              v.isFinite, (0.0...1.0).contains(v),
              radius.isFinite, (0.0...1.0).contains(radius) else {
            return nil
        }
        self.u = u
        self.v = v
        self.radius = radius
        self.visible = visible
    }
}

public struct GarageBikeFrameAnchors: Equatable, Sendable {
    public let anchors: [GarageBikeAnchorKey: GarageBikeAnchor]

    public init(anchors: [GarageBikeAnchorKey: GarageBikeAnchor]) {
        self.anchors = anchors
    }

    public subscript(key: GarageBikeAnchorKey) -> GarageBikeAnchor? {
        anchors[key]
    }

    public func anchor(for preset: MaintenanceComponentPreset) -> GarageBikeAnchor? {
        guard let key = GarageBikeAnchorKey.fromPreset(preset) else { return nil }
        return anchors[key]
    }
}

public struct GarageBikeProfileManifest: Equatable, Sendable {
    public let key: GarageBikeProfileKey
    public let displayNameRu: String
    public let frames: [GarageBikeFrameAnchors]

    public init?(key: GarageBikeProfileKey, displayNameRu: String, frames: [GarageBikeFrameAnchors]) {
        let trimmed = displayNameRu.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !frames.isEmpty else { return nil }
        self.key = key
        self.displayNameRu = trimmed
        self.frames = frames
    }

    public func frameAnchors(_ frameIndex: Int) -> GarageBikeFrameAnchors {
        let safeIndex = GarageBikeTurntableMath.normalizeFrameIndex(frameIndex, frameCount: frames.count)
        return frames[safeIndex]
    }
}

public enum GarageBikeManifestParseResult: Equatable, Sendable {
    case success(GarageBikeManifest)
    case failure(String)
}

public struct GarageBikeManifest: Equatable, Sendable {
    public static let supportedVersion: Int = 1

    public let version: Int
    public let frameCount: Int
    public let width: Int
    public let height: Int
    public let defaultHeroFrame: Int
    public let profiles: [GarageBikeProfileKey: GarageBikeProfileManifest]

    public init?(
        version: Int,
        frameCount: Int,
        width: Int,
        height: Int,
        defaultHeroFrame: Int,
        profiles: [GarageBikeProfileKey: GarageBikeProfileManifest]
    ) {
        guard version == Self.supportedVersion,
              frameCount > 0,
              width > 0,
              height > 0,
              (0..<frameCount).contains(defaultHeroFrame),
              profiles.count == GarageBikeProfileKey.allCases.count else {
            return nil
        }
        for key in GarageBikeProfileKey.allCases {
            guard let profile = profiles[key],
                  profile.key == key,
                  profile.frames.count == frameCount else {
                return nil
            }
        }
        self.version = version
        self.frameCount = frameCount
        self.width = width
        self.height = height
        self.defaultHeroFrame = defaultHeroFrame
        self.profiles = profiles
    }

    public func profile(_ key: GarageBikeProfileKey) -> GarageBikeProfileManifest? {
        profiles[key]
    }

    public func profile(_ valhallaProfile: BikeValhallaProfile) -> GarageBikeProfileManifest? {
        profiles[GarageBikeProfileKey.fromValhallaProfile(valhallaProfile)]
    }

    public func anchor(
        for valhallaProfile: BikeValhallaProfile,
        frameIndex: Int,
        anchorKey: GarageBikeAnchorKey
    ) -> GarageBikeAnchor? {
        profile(valhallaProfile)?.frameAnchors(frameIndex)[anchorKey]
    }

    public func frameAssetPath(valhallaProfile: BikeValhallaProfile, frameIndex: Int) -> String {
        frameAssetPath(profileKey: GarageBikeProfileKey.fromValhallaProfile(valhallaProfile), frameIndex: frameIndex)
    }

    public func frameAssetPath(profileKey: GarageBikeProfileKey, frameIndex: Int) -> String {
        let safeIndex = GarageBikeTurntableMath.normalizeFrameIndex(frameIndex, frameCount: frameCount)
        return String(format: "%@/frame_%02d.webp", profileKey.manifestKey, safeIndex)
    }

    public static func parseManifestJson(_ json: String) -> GarageBikeManifest? {
        switch parseManifestJsonResult(json) {
        case .success(let manifest): return manifest
        case .failure: return nil
        }
    }

    public static func parseManifestData(_ data: Data) -> GarageBikeManifest? {
        guard let text = String(data: data, encoding: .utf8) else { return nil }
        return parseManifestJson(text)
    }

    public static func parseManifestJsonResult(_ json: String) -> GarageBikeManifestParseResult {
        let trimmed = json.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let data = trimmed.data(using: .utf8) else {
            return .failure("Manifest JSON is blank")
        }
        let rawObject: Any
        do {
            rawObject = try JSONSerialization.jsonObject(with: data, options: [])
        } catch {
            return .failure("Invalid JSON syntax: \(error.localizedDescription)")
        }
        guard let root = rawObject as? [String: Any] else {
            return .failure("Manifest root must be a JSON object")
        }
        guard let version = strictInt(root["version"]) else {
            return .failure("Missing or invalid integer 'version'")
        }
        guard version == supportedVersion else {
            return .failure("Unsupported manifest version \(version)")
        }
        guard let frameCount = strictInt(root["frameCount"]), frameCount > 0 else {
            return .failure("Missing or invalid positive integer 'frameCount'")
        }
        guard let width = strictInt(root["width"]),
              let height = strictInt(root["height"]),
              width > 0,
              height > 0 else {
            return .failure("Missing or invalid positive 'width'/'height'")
        }
        guard let defaultHeroFrame = strictInt(root["defaultHeroFrame"]),
              (0..<frameCount).contains(defaultHeroFrame) else {
            return .failure("defaultHeroFrame out of bounds [0, \(frameCount))")
        }
        guard let profilesObj = root["profiles"] as? [String: Any] else {
            return .failure("Missing or invalid 'profiles' object")
        }

        var parsedProfiles: [GarageBikeProfileKey: GarageBikeProfileManifest] = [:]
        parsedProfiles.reserveCapacity(GarageBikeProfileKey.allCases.count)

        for profileKey in GarageBikeProfileKey.allCases {
            guard let profileObj = profilesObj[profileKey.manifestKey] as? [String: Any] else {
                return .failure("Missing profile '\(profileKey.manifestKey)'")
            }
            let displayNameRu: String
            if let rawName = profileObj["displayNameRu"] {
                guard let nameStr = rawName as? String else {
                    return .failure("Invalid 'displayNameRu' in profile '\(profileKey.manifestKey)'")
                }
                let cleaned = nameStr.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !cleaned.isEmpty else {
                    return .failure("Blank 'displayNameRu' in profile '\(profileKey.manifestKey)'")
                }
                displayNameRu = cleaned
            } else {
                displayNameRu = profileKey.defaultDisplayNameRu
            }

            guard let framesArray = profileObj["frames"] as? [Any] else {
                return .failure("Missing 'frames' array in profile '\(profileKey.manifestKey)'")
            }
            guard framesArray.count == frameCount else {
                return .failure("Profile '\(profileKey.manifestKey)' has \(framesArray.count) frames, expected \(frameCount)")
            }

            var frames: [GarageBikeFrameAnchors] = []
            frames.reserveCapacity(frameCount)

            for frameIdx in 0..<frameCount {
                guard let frameObj = framesArray[frameIdx] as? [String: Any] else {
                    return .failure("Frame \(frameIdx) in '\(profileKey.manifestKey)' must be a JSON object")
                }
                var anchorsMap: [GarageBikeAnchorKey: GarageBikeAnchor] = [:]
                anchorsMap.reserveCapacity(GarageBikeAnchorKey.allCases.count)

                for anchorKey in GarageBikeAnchorKey.allCases {
                    guard let anchorObj = frameObj[anchorKey.manifestKey] as? [String: Any],
                          let anchor = parseAnchor(anchorObj) else {
                        return .failure("Invalid or missing anchor '\(anchorKey.manifestKey)' in '\(profileKey.manifestKey)' frame \(frameIdx)")
                    }
                    anchorsMap[anchorKey] = anchor
                }
                frames.append(GarageBikeFrameAnchors(anchors: anchorsMap))
            }

            guard let profileManifest = GarageBikeProfileManifest(
                key: profileKey,
                displayNameRu: displayNameRu,
                frames: frames
            ) else {
                return .failure("Failed to construct profile '\(profileKey.manifestKey)'")
            }
            parsedProfiles[profileKey] = profileManifest
        }

        guard let manifest = GarageBikeManifest(
            version: version,
            frameCount: frameCount,
            width: width,
            height: height,
            defaultHeroFrame: defaultHeroFrame,
            profiles: parsedProfiles
        ) else {
            return .failure("Failed to construct GarageBikeManifest")
        }
        return .success(manifest)
    }

    private static func parseAnchor(_ obj: [String: Any]) -> GarageBikeAnchor? {
        guard let u = strictUnitDouble(obj["u"]),
              let v = strictUnitDouble(obj["v"]),
              let radius = strictUnitDouble(obj["radius"]) ?? strictUnitDouble(obj["r"]) else {
            return nil
        }
        let visibleField = strictBool(obj["visible"])
        let occludedField = strictBool(obj["occluded"])
        let visible: Bool
        switch (visibleField, occludedField) {
        case (let vis?, let occ?):
            guard vis != occ else { return nil }
            visible = vis
        case (let vis?, nil):
            visible = vis
        case (nil, let occ?):
            visible = !occ
        case (nil, nil):
            return nil
        }
        return GarageBikeAnchor(u: u, v: v, radius: radius, visible: visible)
    }

    private static func isBoolNumber(_ num: NSNumber) -> Bool {
        CFGetTypeID(num) == CFBooleanGetTypeID()
    }

    private static func strictBool(_ raw: Any?) -> Bool? {
        guard let num = raw as? NSNumber, isBoolNumber(num) else { return nil }
        return num.boolValue
    }

    private static func strictInt(_ raw: Any?) -> Int? {
        guard let num = raw as? NSNumber, !isBoolNumber(num) else { return nil }
        let dbl = num.doubleValue
        guard dbl.isFinite, dbl.rounded(.towardZero) == dbl,
              dbl >= Double(Int.min), dbl <= Double(Int.max) else {
            return nil
        }
        return num.intValue
    }

    private static func strictUnitDouble(_ raw: Any?) -> Double? {
        guard let num = raw as? NSNumber, !isBoolNumber(num) else { return nil }
        let val = num.doubleValue
        guard val.isFinite, (0.0...1.0).contains(val) else { return nil }
        return val
    }
}

public enum GarageWearTier: String, CaseIterable, Sendable, Equatable, Hashable {
    case healthy
    case dueSoon
    case critical
    case overdue
}

public enum PinVisibility: String, CaseIterable, Sendable, Equatable, Hashable {
    case hidden
    case compactDotAmber
    case compactDotCritical
}

public struct GaragePinPresentation: Equatable, Sendable {
    public let tier: GarageWearTier
    public let visibility: PinVisibility
    public let showSoftHalo: Bool
    public let showExpandedPill: Bool
    public let isOverdue: Bool

    public init(
        tier: GarageWearTier,
        visibility: PinVisibility,
        showSoftHalo: Bool,
        showExpandedPill: Bool,
        isOverdue: Bool
    ) {
        self.tier = tier
        self.visibility = visibility
        self.showSoftHalo = showSoftHalo
        self.showExpandedPill = showExpandedPill
        self.isOverdue = isOverdue
    }
}

public enum GarageWearHighlightPolicy {
    public static let warningWearRatio: Double = 0.60
    public static let criticalWearRatio: Double = 0.85
    public static let overdueWearRatio: Double = 1.0

    public static func classifyTier(_ wearRatio: Double) -> GarageWearTier {
        if wearRatio.isNaN || wearRatio < warningWearRatio {
            return .healthy
        }
        if wearRatio >= overdueWearRatio {
            return .overdue
        }
        if wearRatio >= criticalWearRatio {
            return .critical
        }
        return .dueSoon
    }

    public static func pinVisibility(_ wearRatio: Double) -> PinVisibility {
        switch classifyTier(wearRatio) {
        case .healthy: return .hidden
        case .dueSoon: return .compactDotAmber
        case .critical, .overdue: return .compactDotCritical
        }
    }

    public static func evaluatePin(wearRatio: Double, isSelected: Bool = false) -> GaragePinPresentation {
        let tier = classifyTier(wearRatio)
        let visibility: PinVisibility
        switch tier {
        case .healthy: visibility = .hidden
        case .dueSoon: visibility = .compactDotAmber
        case .critical, .overdue: visibility = .compactDotCritical
        }
        return GaragePinPresentation(
            tier: tier,
            visibility: visibility,
            showSoftHalo: visibility == .compactDotCritical,
            showExpandedPill: isSelected && visibility != .hidden,
            isOverdue: tier == .overdue
        )
    }

    public static func toResourceStatus(_ wearRatio: Double) -> MaintenanceResourceStatus {
        switch classifyTier(wearRatio) {
        case .healthy: return .ok
        case .dueSoon: return .dueSoon
        case .critical, .overdue: return .overdue
        }
    }

    public static func wearColorByRemainingResource(_ wearRatio: Double, colors: TvColorTokens) -> Color {
        switch classifyTier(wearRatio) {
        case .healthy: return colors.wearOk
        case .dueSoon: return colors.wearSoon
        case .critical, .overdue: return colors.wearOverdue
        }
    }

    public static func studioWearPinColor(_ visibility: PinVisibility, colors: TvColorTokens) -> Color {
        switch visibility {
        case .hidden: return Color.clear
        case .compactDotAmber: return colors.wearSoon
        case .compactDotCritical: return colors.wearOverdue
        }
    }
}

public struct ProjectedTurntableAnchor: Equatable, Sendable {
    public let x: Double
    public let y: Double
    public let radiusPt: Double
    public let isVisible: Bool

    public init?(x: Double, y: Double, radiusPt: Double, isVisible: Bool) {
        guard x.isFinite, y.isFinite, radiusPt.isFinite, radiusPt >= 0.0 else { return nil }
        self.x = x
        self.y = y
        self.radiusPt = radiusPt
        self.isVisible = isVisible
    }
}

public enum GarageBikeTurntableMath {
    public static let defaultFrameCount: Int = 48
    public static let defaultHeroFrame: Int = 44
    public static let degreesPerFrame: Double = 7.5
    public static let defaultSensitivityDegPerWidth: Double = 240.0
    public static let defaultDampingPerSec: Double = 4.2
    public static let minInertiaAngularVelocityDegPerSec: Double = 4.0
    public static let maxInertiaAngularVelocityDegPerSec: Double = 1_440.0
    public static let defaultMinHitRadiusPt: Double = 22.0

    public static func normalizeAngleDeg(_ angleDeg: Double) -> Double {
        guard angleDeg.isFinite else { return 0.0 }
        let mod = angleDeg.truncatingRemainder(dividingBy: 360.0)
        let positive = mod < 0.0 ? mod + 360.0 : mod
        return (positive >= 360.0 || positive == 0.0) ? 0.0 : positive
    }

    public static func normalizeFrameIndex(_ index: Int, frameCount: Int = defaultFrameCount) -> Int {
        guard frameCount > 0 else { return 0 }
        let rem = index % frameCount
        return rem < 0 ? rem + frameCount : rem
    }

    public static func frameIndexToAngleDeg(_ frameIndex: Int, frameCount: Int = defaultFrameCount) -> Double {
        guard frameCount > 0 else { return 0.0 }
        let normalized = normalizeFrameIndex(frameIndex, frameCount: frameCount)
        return normalizeAngleDeg(Double(normalized) * (360.0 / Double(frameCount)))
    }

    public static func advanceAngleFromDrag(
        currentAngleDeg: Double,
        dragDeltaPt: Double,
        viewportWidthPt: Double,
        sensitivityDegPerWidth: Double = defaultSensitivityDegPerWidth
    ) -> Double {
        let base = normalizeAngleDeg(currentAngleDeg)
        guard dragDeltaPt.isFinite,
              viewportWidthPt.isFinite,
              viewportWidthPt > 0.0,
              sensitivityDegPerWidth.isFinite else {
            return base
        }
        let deltaDeg = (dragDeltaPt / viewportWidthPt) * sensitivityDegPerWidth
        guard deltaDeg.isFinite else { return base }
        return normalizeAngleDeg(base + deltaDeg)
    }

    public static func angleToFrameIndex(_ angleDeg: Double, frameCount: Int = defaultFrameCount) -> Int {
        guard frameCount > 0, angleDeg.isFinite else { return 0 }
        let normalized = normalizeAngleDeg(angleDeg)
        let step = 360.0 / Double(frameCount)
        let nearest = Int((normalized / step).rounded())
        return normalizeFrameIndex(nearest, frameCount: frameCount)
    }

    public static func computeInertiaVelocity(
        flingVelocityPtPerSec: Double,
        viewportWidthPt: Double,
        sensitivityDegPerWidth: Double = defaultSensitivityDegPerWidth
    ) -> Double {
        guard flingVelocityPtPerSec.isFinite,
              viewportWidthPt.isFinite,
              viewportWidthPt > 0.0,
              sensitivityDegPerWidth.isFinite else {
            return 0.0
        }
        let raw = (flingVelocityPtPerSec / viewportWidthPt) * sensitivityDegPerWidth
        guard raw.isFinite else { return 0.0 }
        let clamped = min(max(raw, -maxInertiaAngularVelocityDegPerSec), maxInertiaAngularVelocityDegPerSec)
        return abs(clamped) < minInertiaAngularVelocityDegPerSec ? 0.0 : clamped
    }

    public static func stepInertia(
        angleDeg: Double,
        angularVelocityDegPerSec: Double,
        dtSec: Double,
        dampingPerSec: Double = defaultDampingPerSec
    ) -> (angleDeg: Double, angularVelocityDegPerSec: Double) {
        let safeAngle = normalizeAngleDeg(angleDeg)
        guard angularVelocityDegPerSec.isFinite, dtSec.isFinite, dampingPerSec.isFinite else {
            return (safeAngle, 0.0)
        }
        if abs(angularVelocityDegPerSec) < minInertiaAngularVelocityDegPerSec {
            return (safeAngle, 0.0)
        }
        if dtSec <= 0.0 {
            return (safeAngle, angularVelocityDegPerSec)
        }
        let k = max(0.0, dampingPerSec)
        let deltaDeg: Double
        let nextVelocity: Double
        if k == 0.0 {
            deltaDeg = angularVelocityDegPerSec * dtSec
            nextVelocity = angularVelocityDegPerSec
        } else {
            let decay = exp(-k * dtSec)
            deltaDeg = angularVelocityDegPerSec * (1.0 - decay) / k
            nextVelocity = angularVelocityDegPerSec * decay
        }
        guard deltaDeg.isFinite, nextVelocity.isFinite else {
            return (safeAngle, 0.0)
        }
        let settled = abs(nextVelocity) < minInertiaAngularVelocityDegPerSec ? 0.0 : nextVelocity
        return (normalizeAngleDeg(safeAngle + deltaDeg), settled)
    }

    public static func shortestAngularDeltaDeg(from fromAngleDeg: Double, to toAngleDeg: Double) -> Double {
        guard fromAngleDeg.isFinite, toAngleDeg.isFinite else { return 0.0 }
        let from = normalizeAngleDeg(fromAngleDeg)
        let to = normalizeAngleDeg(toAngleDeg)
        var delta = (to - from).truncatingRemainder(dividingBy: 360.0)
        if delta > 180.0 { delta -= 360.0 }
        if delta <= -180.0 { delta += 360.0 }
        return delta == 0.0 ? 0.0 : delta
    }

    public static func nearestTargetAngleDeg(currentAngleDeg: Double, targetAngleDeg: Double) -> Double {
        let safeTarget = normalizeAngleDeg(targetAngleDeg)
        guard currentAngleDeg.isFinite else { return safeTarget }
        return currentAngleDeg + shortestAngularDeltaDeg(from: currentAngleDeg, to: safeTarget)
    }

    public static func nearestHeroSnapTarget(
        currentAngleDeg: Double,
        heroFrame: Int = defaultHeroFrame,
        frameCount: Int = defaultFrameCount
    ) -> Double {
        let heroAngle = frameIndexToAngleDeg(heroFrame, frameCount: frameCount)
        return nearestTargetAngleDeg(currentAngleDeg: currentAngleDeg, targetAngleDeg: heroAngle)
    }

    public static func projectAnchorToViewport(
        anchor: GarageBikeAnchor,
        contentRectWidth: Double,
        contentRectHeight: Double,
        contentOffsetX: Double = 0.0,
        contentOffsetY: Double = 0.0
    ) -> ProjectedTurntableAnchor? {
        guard !anchor.occluded,
              contentRectWidth.isFinite, contentRectHeight.isFinite,
              contentOffsetX.isFinite, contentOffsetY.isFinite,
              contentRectWidth > 0.0, contentRectHeight > 0.0 else {
            return nil
        }
        let x = contentOffsetX + anchor.u * contentRectWidth
        let y = contentOffsetY + anchor.v * contentRectHeight
        let radiusPt = anchor.radius * min(contentRectWidth, contentRectHeight)
        return ProjectedTurntableAnchor(x: x, y: y, radiusPt: radiusPt, isVisible: true)
    }

    public static func hitTestAnchors(
        tapX: Double,
        tapY: Double,
        projectedAnchors: [GarageBikeAnchorKey: ProjectedTurntableAnchor],
        minHitRadiusPt: Double = defaultMinHitRadiusPt
    ) -> GarageBikeAnchorKey? {
        guard tapX.isFinite, tapY.isFinite else { return nil }
        let safeMinRadius = (minHitRadiusPt.isFinite && minHitRadiusPt >= 0.0) ? minHitRadiusPt : 0.0
        var bestKey: GarageBikeAnchorKey?
        var bestDistance = Double.infinity

        for key in GarageBikeAnchorKey.allCases {
            guard let anchor = projectedAnchors[key], anchor.isVisible else { continue }
            let hitRadius = max(anchor.radiusPt, safeMinRadius)
            let dist = hypot(tapX - anchor.x, tapY - anchor.y)
            if dist <= hitRadius {
                if dist < bestDistance || (dist == bestDistance && (bestKey == nil || key.ordinal < bestKey!.ordinal)) {
                    bestDistance = dist
                    bestKey = key
                }
            }
        }
        return bestKey
    }
}

public struct StudioBikeWearInput: Equatable, Sendable {
    public let anchorKey: GarageBikeAnchorKey
    public let scheduleId: String?
    public let labelRu: String
    public let wearRatio: Double
    public let remainingPercent: Int
    public let remainingDetailRu: String
    public let serviceActionLabelRu: String?

    public init(
        anchorKey: GarageBikeAnchorKey,
        scheduleId: String? = nil,
        labelRu: String? = nil,
        wearRatio: Double,
        remainingPercent: Int? = nil,
        remainingDetailRu: String? = nil,
        serviceActionLabelRu: String? = nil
    ) {
        let safeWear = wearRatio.isFinite ? max(0.0, wearRatio) : 0.0
        let computedPct = remainingPercent ?? Int(((1.0 - min(max(safeWear, 0.0), 1.0)) * 100.0).rounded())
        let clampedPct = min(max(computedPct, 0), 100)
        let cleanedLabel = labelRu?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.anchorKey = anchorKey
        self.scheduleId = scheduleId
        self.labelRu = (cleanedLabel?.isEmpty == false) ? cleanedLabel! : anchorKey.defaultLabelRu
        self.wearRatio = safeWear
        self.remainingPercent = clampedPct
        let cleanedDetail = remainingDetailRu?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.remainingDetailRu = (cleanedDetail?.isEmpty == false) ? cleanedDetail! : "\(clampedPct)%"
        let cleanedAction = serviceActionLabelRu?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.serviceActionLabelRu = (cleanedAction?.isEmpty == false) ? cleanedAction : nil
    }

    public static func build(
        from statuses: [SmartGarageComponentStatus],
        fallbackChainWearFraction: Double,
        fallbackPadsWearFraction: Double,
        fallbackChainRemainingKm: Int? = nil,
        fallbackPadsRemainingKm: Int? = nil
    ) -> [StudioBikeWearInput] {
        if statuses.isEmpty {
            let chainSafe = fallbackChainWearFraction.isFinite ? max(0.0, fallbackChainWearFraction) : 0.0
            let padsSafe = fallbackPadsWearFraction.isFinite ? max(0.0, fallbackPadsWearFraction) : 0.0
            let chainPct = min(max(Int(((1.0 - min(chainSafe, 1.0)) * 100.0).rounded()), 0), 100)
            let padsPct = min(max(Int(((1.0 - min(padsSafe, 1.0)) * 100.0).rounded()), 0), 100)
            let chainDetail = fallbackChainRemainingKm.map { "\(SmartGarage22Evaluator.formatGroupedInt(max(0, $0))) км" } ?? "\(chainPct)%"
            let padsDetail = fallbackPadsRemainingKm.map { "\(SmartGarage22Evaluator.formatGroupedInt(max(0, $0))) км" } ?? "\(padsPct)%"
            return [
                StudioBikeWearInput(
                    anchorKey: .chain,
                    labelRu: GarageBikeAnchorKey.chain.defaultLabelRu,
                    wearRatio: chainSafe,
                    remainingPercent: chainPct,
                    remainingDetailRu: chainDetail,
                    serviceActionLabelRu: MaintenanceComponentPreset.chain.actionVerbRu
                ),
                StudioBikeWearInput(
                    anchorKey: .brakePads,
                    labelRu: GarageBikeAnchorKey.brakePads.defaultLabelRu,
                    wearRatio: padsSafe,
                    remainingPercent: padsPct,
                    remainingDetailRu: padsDetail,
                    serviceActionLabelRu: MaintenanceComponentPreset.brakePads.actionVerbRu
                ),
            ]
        }

        var byAnchor: [GarageBikeAnchorKey: StudioBikeWearInput] = [:]
        var orderedKeys: [GarageBikeAnchorKey] = []

        for status in statuses {
            guard let anchorKey = GarageBikeAnchorKey.fromPreset(status.preset) else { continue }
            // The maintenance badge uses rounded percentages, but pin thresholds use raw wear.
            let title = SmartGarage22Evaluator.displayComponentName(status.schedule.componentName, preset: status.preset)
            let detail = compactRemainingDetailRu(for: status)
            let candidate = StudioBikeWearInput(
                anchorKey: anchorKey,
                scheduleId: status.schedule.id,
                labelRu: title,
                wearRatio: status.bindingWearFraction,
                remainingPercent: status.remainingPercent,
                remainingDetailRu: detail,
                serviceActionLabelRu: status.actionVerbRu
            )
            if let existing = byAnchor[anchorKey] {
                if candidate.wearRatio > existing.wearRatio {
                    byAnchor[anchorKey] = candidate
                }
            } else {
                orderedKeys.append(anchorKey)
                byAnchor[anchorKey] = candidate
            }
        }
        return orderedKeys.compactMap { byAnchor[$0] }
    }

    private static func compactRemainingDetailRu(for status: SmartGarageComponentStatus) -> String {
        func timeDetail() -> String? {
            if let days = status.overdueByDays, days > 0 {
                return "просрочено на \(days) дн."
            }
            return status.remainingDays.map { "\(max(0, $0)) дн." }
        }

        func distanceDetail() -> String? {
            if let km = status.overdueByKm, km >= 1, let rounded = Int(exactly: km.rounded()) {
                return "−\(SmartGarage22Evaluator.formatGroupedInt(rounded)) км"
            }
            guard let km = status.remainingKm, let rounded = Int(exactly: km.rounded()) else { return nil }
            if km > 0 && km < 1 { return "<1 км" }
            return "\(SmartGarage22Evaluator.formatGroupedInt(max(0, rounded))) км"
        }

        let detail = status.bindingAxis == .time
            ? timeDetail() ?? distanceDetail()
            : distanceDetail() ?? timeDetail()
        return detail ?? "\(min(max(status.remainingPercent, 0), 100))%"
    }
}

public struct TurntableContentRect: Equatable, Sendable {
    public let offsetX: Double
    public let offsetY: Double
    public let width: Double
    public let height: Double

    public var cgRect: CGRect {
        CGRect(x: offsetX, y: offsetY, width: width, height: height)
    }
}

public struct ProjectedStudioWearPin: Equatable, Sendable, Identifiable {
    public var id: GarageBikeAnchorKey { anchorKey }
    public let anchorKey: GarageBikeAnchorKey
    public let scheduleId: String?
    public let labelRu: String
    public let remainingPercent: Int
    public let remainingDetailRu: String
    public let serviceActionLabelRu: String?
    public let wearRatio: Double
    public let projected: ProjectedTurntableAnchor
    public let presentation: GaragePinPresentation

    public var pillText: String {
        "\(labelRu) · \(remainingDetailRu)"
    }
}

public struct ClampedStudioPillOrigin: Equatable, Sendable {
    public let xPt: Double
    public let yPt: Double
    public let placedAboveDot: Bool
}

public enum StudioBikeTurntableProjection {
    public static func computeContentRect(
        stageWidthPt: Double,
        stageHeightPt: Double,
        frameWidth: Int = 800,
        frameHeight: Int = 480
    ) -> TurntableContentRect {
        guard stageWidthPt.isFinite, stageHeightPt.isFinite,
              stageWidthPt > 0.0, stageHeightPt > 0.0,
              frameWidth > 0, frameHeight > 0 else {
            return TurntableContentRect(offsetX: 0.0, offsetY: 0.0, width: 0.0, height: 0.0)
        }
        let scale = min(stageWidthPt / Double(frameWidth), stageHeightPt / Double(frameHeight))
        let drawW = Double(frameWidth) * scale
        let drawH = Double(frameHeight) * scale
        return TurntableContentRect(
            offsetX: (stageWidthPt - drawW) * 0.5,
            offsetY: (stageHeightPt - drawH) * 0.5,
            width: drawW,
            height: drawH
        )
    }

    public static func resolveWearPins(
        manifest: GarageBikeManifest?,
        profile: BikeValhallaProfile,
        frameIndex: Int,
        wearInputs: [StudioBikeWearInput],
        selectedAnchorKey: GarageBikeAnchorKey?,
        contentRect: TurntableContentRect
    ) -> [ProjectedStudioWearPin] {
        guard let manifest, contentRect.width > 0.0, contentRect.height > 0.0 else {
            return []
        }
        var resolved: [ProjectedStudioWearPin] = []
        resolved.reserveCapacity(wearInputs.count)

        for input in wearInputs {
            let presentation = GarageWearHighlightPolicy.evaluatePin(
                wearRatio: input.wearRatio,
                isSelected: input.anchorKey == selectedAnchorKey
            )
            if presentation.visibility == .hidden { continue }
            guard let anchor = manifest.anchor(for: profile, frameIndex: frameIndex, anchorKey: input.anchorKey),
                  let projected = GarageBikeTurntableMath.projectAnchorToViewport(
                    anchor: anchor,
                    contentRectWidth: contentRect.width,
                    contentRectHeight: contentRect.height,
                    contentOffsetX: contentRect.offsetX,
                    contentOffsetY: contentRect.offsetY
                  ) else {
                continue
            }
            resolved.append(
                ProjectedStudioWearPin(
                    anchorKey: input.anchorKey,
                    scheduleId: input.scheduleId,
                    labelRu: input.labelRu,
                    remainingPercent: input.remainingPercent,
                    remainingDetailRu: input.remainingDetailRu,
                    serviceActionLabelRu: input.serviceActionLabelRu,
                    wearRatio: input.wearRatio,
                    projected: projected,
                    presentation: presentation
                )
            )
        }
        return resolved
    }

    public static func hitTestWearPins(
        tapX: Double,
        tapY: Double,
        pins: [ProjectedStudioWearPin],
        minHitRadiusPt: Double
    ) -> GarageBikeAnchorKey? {
        guard !pins.isEmpty else { return nil }
        var map: [GarageBikeAnchorKey: ProjectedTurntableAnchor] = [:]
        map.reserveCapacity(pins.count)
        for pin in pins {
            map[pin.anchorKey] = pin.projected
        }
        return GarageBikeTurntableMath.hitTestAnchors(
            tapX: tapX,
            tapY: tapY,
            projectedAnchors: map,
            minHitRadiusPt: minHitRadiusPt
        )
    }

    public static func computeClampedPillOrigin(
        anchorXPt: Double,
        anchorYPt: Double,
        pillWidthPt: Double,
        pillHeightPt: Double,
        stageWidthPt: Double,
        stageHeightPt: Double,
        dotClearancePt: Double,
        edgePaddingPt: Double
    ) -> ClampedStudioPillOrigin {
        let safePad = max(0.0, edgePaddingPt)
        let maxX = max(safePad, stageWidthPt - pillWidthPt - safePad)
        let maxY = max(safePad, stageHeightPt - pillHeightPt - safePad)

        let rawX = anchorXPt - pillWidthPt * 0.5
        let clampedX = min(max(rawX, safePad), maxX)

        let preferredAboveY = anchorYPt - dotClearancePt - pillHeightPt
        let fallbackBelowY = anchorYPt + dotClearancePt
        let placedAbove = preferredAboveY >= safePad
        let chosenY = min(max(placedAbove ? preferredAboveY : fallbackBelowY, safePad), maxY)

        return ClampedStudioPillOrigin(
            xPt: clampedX,
            yPt: chosenY,
            placedAboveDot: placedAbove
        )
    }
}

public enum StudioBikeTurntableAccessibility {
    public static let adjustableStepDeg: Double = 45.0
    public static let stageHintRu: String = "Меняет ракурс с шагом 45 градусов"
    public static let resetAngleActionLabelRu: String = "Вернуть исходный ракурс"
    public static let rotateStepButtonLabelRu: String = "Повернуть велосипед на 90 градусов"
    public static let quickServiceHintRu: String = "Записывает обслуживание компонента"
    public static let unavailableAngleValueRu: String = "Ракурс недоступен"

    public enum SortPriority {
        public static let stageAngle: Double = 10.0
        public static let quickService: Double = 1.0
        public static let rotateStep: Double = 0.0

        public static func wearPin(for anchorKey: GarageBikeAnchorKey) -> Double {
            8.0 - Double(anchorKey.ordinal)
        }
    }

    public enum ElementRole: Equatable, Sendable {
        case adjustableStage
        case wearPin(GarageBikeAnchorKey)
        case quickService(GarageBikeAnchorKey)
        case rotateStep
    }

    public struct ElementDescriptor: Equatable, Sendable {
        public let role: ElementRole
        public let label: String
        public let value: String?
        public let hint: String?
        public let isSelected: Bool
        public let sortPriority: Double
        public let supportsAdjustable: Bool
        public let customActionLabels: [String]
    }

    public static func stageLabel(bikeName: String) -> String {
        "Велосипед \(bikeName)"
    }

    public static func angleValue(displayedFrameIndex: Int?, frameCount: Int) -> String {
        guard let displayedFrameIndex else { return unavailableAngleValueRu }
        let degrees = GarageBikeTurntableMath.frameIndexToAngleDeg(displayedFrameIndex, frameCount: frameCount)
        return degrees.formatted(
            .number
                .grouping(.never)
                .precision(.fractionLength(0...1))
                .locale(Locale(identifier: "ru_RU"))
        ) + "°"
    }

    public static func pinHint(isSelected: Bool) -> String {
        isSelected ? "Скрывает сведения о ТО" : "Показывает сведения о ТО"
    }

    public static func quickServiceLabel(actionTitle: String, pinLabelRu: String) -> String {
        "\(actionTitle): \(pinLabelRu)"
    }

    public static func elements(
        bikeName: String,
        displayedFrameIndex: Int?,
        frameCount: Int,
        visiblePins: [ProjectedStudioWearPin],
        activeSelectedAnchor: GarageBikeAnchorKey?,
        hasQuickServiceHandler: Bool
    ) -> [ElementDescriptor] {
        var result: [ElementDescriptor] = []
        result.reserveCapacity(visiblePins.count + 3)

        result.append(
            ElementDescriptor(
                role: .adjustableStage,
                label: stageLabel(bikeName: bikeName),
                value: angleValue(displayedFrameIndex: displayedFrameIndex, frameCount: frameCount),
                hint: stageHintRu,
                isSelected: false,
                sortPriority: SortPriority.stageAngle,
                supportsAdjustable: true,
                customActionLabels: [resetAngleActionLabelRu]
            )
        )

        for pin in visiblePins {
            let selected = pin.anchorKey == activeSelectedAnchor
            result.append(
                ElementDescriptor(
                    role: .wearPin(pin.anchorKey),
                    label: pin.labelRu,
                    value: pin.remainingDetailRu,
                    hint: pinHint(isSelected: selected),
                    isSelected: selected,
                    sortPriority: SortPriority.wearPin(for: pin.anchorKey),
                    supportsAdjustable: false,
                    customActionLabels: []
                )
            )
        }

        if hasQuickServiceHandler,
           let expandedPin = visiblePins.first(where: { $0.presentation.showExpandedPill }),
           let actionTitle = expandedPin.serviceActionLabelRu {
            result.append(
                ElementDescriptor(
                    role: .quickService(expandedPin.anchorKey),
                    label: quickServiceLabel(actionTitle: actionTitle, pinLabelRu: expandedPin.labelRu),
                    value: nil,
                    hint: quickServiceHintRu,
                    isSelected: false,
                    sortPriority: SortPriority.quickService,
                    supportsAdjustable: false,
                    customActionLabels: []
                )
            )
        }

        result.append(
            ElementDescriptor(
                role: .rotateStep,
                label: rotateStepButtonLabelRu,
                value: nil,
                hint: nil,
                isSelected: false,
                sortPriority: SortPriority.rotateStep,
                supportsAdjustable: false,
                customActionLabels: []
            )
        )

        return result.sorted { lhs, rhs in
            lhs.sortPriority > rhs.sortPriority
        }
    }
}
