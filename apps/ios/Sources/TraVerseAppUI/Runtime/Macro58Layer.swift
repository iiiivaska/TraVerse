#if canImport(MapLibre) && canImport(Metal) && canImport(MetalKit)
import CFogPrep
import Combine
import CoreLocation
#if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
import CryptoKit
#endif
import MapLibre
@preconcurrency import Metal
@preconcurrency import MetalKit
import simd
import TraVerseAppCore
import TraVerseDesignSystem
import UIKit

private final class Macro58WeakBox<Object: AnyObject>: @unchecked Sendable {
    weak var value: Object?
    init(_ value: Object?) { self.value = value }
}

private struct Macro58RetainBox<Value>: @unchecked Sendable {
    let value: Value
}

// INVARIANT: Serial background worker owning NativeFogUnionSession + NativeFogSdfSession exclusively on one DispatchQueue with 1 in-flight + 1 replaceable pending single-flight coalescing (ADR-0007 §2.1).
private final class Macro58SdfWorker: @unchecked Sendable {
    struct Job: Sendable {
        let maskEpoch: MacroMaskEpoch
        let geometryRevision: UInt64
        let cellsKey: FogCellsRevisionKey
        let privacyKey: FogPrivacyRevisionKey
        let bridge: any NativeCoreBridging
        let bridgeObjectID: ObjectIdentifier
        let resolvedCells: [FogCellResolved]
        let privacyCircles: [NativeFogPrivacyCircle]
        let viewport: NativeFogSdfViewportParams
    }

    struct Output: Sendable {
        let maskEpoch: MacroMaskEpoch
        let geometryRevision: UInt64
        let meta: NativeFogSdfGridMeta
        let r16fData: Data
        let exactM0Rings: [[RedactedGeoPoint]]
        let gridSizePx: UInt32
    }

    private let queue = DispatchQueue(label: "com.traverse.macro58.sdf.worker", qos: .userInitiated)
    private let lock = NSLock()
    private var isInFlight = false
    private var pending: (Job, @Sendable (Output?) -> Void)?
    private var activeMaskEpoch: MacroMaskEpoch?
    private var isRetired = false

    // Accessed exclusively on `queue`.
    private var unionSession: NativeFogUnionSession?
    private var sdfSession: NativeFogSdfSession?
    private var boundBridgeID: ObjectIdentifier?
    private var syncedCellsKey: FogCellsRevisionKey?
    private var syncedPrivacyKey: FogPrivacyRevisionKey?
    private var privacyInitialized = false

    func advanceMaskEpoch(_ epoch: MacroMaskEpoch) {
        lock.lock()
        activeMaskEpoch = epoch
        if let current = pending, current.0.maskEpoch != epoch {
            pending = nil
        }
        lock.unlock()
    }

    func enqueue(_ job: Job, completion: @escaping @Sendable (Output?) -> Void) {
        var shouldStart = false
        lock.lock()
        if !isRetired && activeMaskEpoch == job.maskEpoch {
            pending = (job, completion)
            if !isInFlight {
                isInFlight = true
                shouldStart = true
            }
        }
        lock.unlock()

        if shouldStart {
            queue.async { [weak self] in
                self?.drain()
            }
        }
    }

    func retire() {
        lock.lock()
        isRetired = true
        pending = nil
        lock.unlock()
        queue.async { [weak self] in
            guard let self else { return }
            self.sdfSession?.close()
            self.sdfSession = nil
            self.unionSession?.close()
            self.unionSession = nil
            self.boundBridgeID = nil
            self.syncedCellsKey = nil
            self.syncedPrivacyKey = nil
            self.privacyInitialized = false
        }
    }

    private func isStillValid(maskEpoch: MacroMaskEpoch) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return !isRetired && activeMaskEpoch == maskEpoch
    }

    private func drain() {
        while true {
            var next: (Job, @Sendable (Output?) -> Void)?
            lock.lock()
            if !isRetired, let item = pending {
                pending = nil
                next = item
            } else {
                isInFlight = false
            }
            lock.unlock()

            guard let (job, completion) = next else { return }
            guard isStillValid(maskEpoch: job.maskEpoch) else { continue }

            let output = execute(job)
            guard isStillValid(maskEpoch: job.maskEpoch) else { continue }
            completion(output)
        }
    }

    private func execute(_ job: Job) -> Output? {
        if unionSession == nil || unionSession?.isClosed == true
            || sdfSession == nil || sdfSession?.isClosed == true
            || boundBridgeID != job.bridgeObjectID {
            sdfSession?.close()
            unionSession?.close()
            guard let newUnion = try? job.bridge.makeFogUnionSession(defaultStyle: .sharpHex),
                  let newSdf = try? job.bridge.makeFogSdfSession() else {
                unionSession = nil
                sdfSession = nil
                boundBridgeID = nil
                return nil
            }
            unionSession = newUnion
            sdfSession = newSdf
            boundBridgeID = job.bridgeObjectID
            syncedCellsKey = nil
            syncedPrivacyKey = nil
            privacyInitialized = false
        }

        guard let activeUnion = unionSession, let activeSdf = sdfSession else { return nil }

        if syncedCellsKey != job.cellsKey {
            guard (try? activeUnion.setCells(job.resolvedCells)) != nil,
                  (try? activeUnion.setExactH3Cells(job.resolvedCells.map(\.cellId))) != nil else {
                return nil
            }
            syncedCellsKey = job.cellsKey
        }

        if !privacyInitialized || syncedPrivacyKey != job.privacyKey {
            guard (try? activeUnion.setPrivacyCircles(job.privacyCircles)) != nil else {
                return nil
            }
            syncedPrivacyKey = job.privacyKey
            privacyInitialized = true
        }

        guard isStillValid(maskEpoch: job.maskEpoch) else { return nil }

        guard let paired = try? activeSdf.buildPairedViewportR16f(
            unionSession: activeUnion,
            viewport: job.viewport
        ),
              paired.status == .ok,
              let meta = paired.meta,
              meta.widthPx >= 4, meta.heightPx >= 4,
              paired.r16fData.count == Int(meta.widthPx) * Int(meta.heightPx) * 2 else {
            return nil
        }

        var exactRings: [[RedactedGeoPoint]] = []
        if let exactM0 = paired.exactM0 {
            exactRings.reserveCapacity(exactM0.rings.count)
            for ring in exactM0.rings where ring.count >= 3 {
                var pts = ring.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
                if let first = pts.first, pts.last != first {
                    pts.append(first)
                }
                if pts.count >= 4 {
                    exactRings.append(pts)
                }
            }
        }

        return Output(
            maskEpoch: job.maskEpoch,
            geometryRevision: job.geometryRevision,
            meta: meta,
            r16fData: paired.r16fData,
            exactM0Rings: exactRings,
            gridSizePx: meta.widthPx
        )
    }
}

final class Macro58Layer: MLNCustomStyleLayer {
    struct MaskStamp: Equatable, Sendable {
        let maskEpoch: MacroMaskEpoch
        let geometryRevision: UInt64
    }

    private struct ActiveSdfSlot {
        let slotIndex: Int?
        let texture: MTLTexture
        let binding: Macro58SdfBinding
        let exactM0Rings: [[RedactedGeoPoint]]
        let maskEpoch: MacroMaskEpoch
        let geometryRevision: UInt64
        let gridSizePx: UInt32
    }

    private struct SdfTextureSlot {
        var texture: MTLTexture?
        var inFlight: Int = 0
    }

    private struct RingBufferSlot {
        var offsets: MTLBuffer?
        var spans: MTLBuffer?
        var inFlight: Int = 0
    }

    private struct SubmittedInput {
        let maskEpoch: MacroMaskEpoch
        let geometryRevision: UInt64
        let cellsKey: FogCellsRevisionKey
        let privacyKey: FogPrivacyRevisionKey
        let isEmptyMask: Bool
        let resolvedCells: [FogCellResolved]
        let privacyCircles: [NativeFogPrivacyCircle]
        let nativeCore: (any NativeCoreBridging)?
    }

    private var program: Program?
    private var theme: TvTheme?
    private weak var host: MLNMapView?
    private weak var activeTarget: MTKView?
    private weak var provider: LiveMapLibreViewportProvider?
    private var observers: Set<AnyCancellable> = []

    private let sdfWorker = Macro58SdfWorker()
    private var sdfDevice: MTLDevice?
    private var sdfTextureRing: [SdfTextureSlot] = [SdfTextureSlot(), SdfTextureSlot(), SdfTextureSlot()]
    private var sdfRingCursor = 0
    private var activeSdfSlot: ActiveSdfSlot?

    private var bufferDevice: MTLDevice?
    private var bufferRing: [RingBufferSlot] = [RingBufferSlot(), RingBufferSlot(), RingBufferSlot()]
    private var bufferRingCursor = 0

    private var submittedInput: SubmittedInput?
    private var latestCameraFrame: MapCameraProjectionLayer.Frame?
    private var isInteracting = false
    private var isRecordingActive = false
    private var isFallbackActive = false
    private var isRetired = false
    private var idleUpgradeTask: Task<Void, Never>?

    private var maskEpochValue: MacroMaskEpoch?
    private var geometryRevisionValue: UInt64 = 0

    @MainActor var onReadinessChanged: (@MainActor () -> Void)?

    @MainActor internal var currentMaskEpoch: MacroMaskEpoch? { maskEpochValue }
    @MainActor internal var currentGeometryRevision: UInt64 { geometryRevisionValue }
    @MainActor internal var hasBoundSdfSlot: Bool { activeSdfSlot != nil }
    @MainActor internal var activeGridSizePx: UInt32 { activeSdfSlot?.gridSizePx ?? 0 }
    @MainActor internal var sdfInFlightCountsForTesting: [Int] { sdfTextureRing.map(\.inFlight) }
    @MainActor internal var isFallbackActiveForTesting: Bool { isFallbackActive }
    @MainActor internal private(set) var unbindCountForTesting: Int = 0
    @MainActor internal private(set) var rebuildEnqueueCountForTesting: Int = 0

    @MainActor var hasValidMacroDeckFrame: Bool {
        guard !isRetired, !isFallbackActive, theme != nil, let input = submittedInput, let epoch = maskEpochValue else {
            return false
        }
        if input.isEmptyMask {
            return input.maskEpoch == epoch
        }
        guard let slot = activeSdfSlot, slot.maskEpoch == epoch else {
            return false
        }
        return true
    }

    @MainActor static func desiredGridSizePx(
        isInteracting: Bool,
        isRecordingActive: Bool,
        thermalState: ProcessInfo.ThermalState = ProcessInfo.processInfo.thermalState
    ) -> UInt32 {
        if isInteracting || isRecordingActive || thermalState.rawValue >= ProcessInfo.ThermalState.fair.rawValue {
            return 256
        }
        return 512
    }

    // MARK: - Forensic Receipt58 Harness (Strictly Isolated Under TV_MRT58_PROOF)

    #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
    typealias Revision = [UInt64]
    private var gate = Macro58Gate<Frame>()
    private var revision: Revision = []
    private var current: (@MainActor () -> Revision?)?
    private var cover: UIView?
    private var proof = ""
    private var submitted58: String?
    private var request58: UUID?
    private var latest58: UUID?
    private var result58: (@MainActor () -> String?)?
    private let mrtToken58 = ProcessInfo.processInfo.environment["TV_MRT58"]

    private struct Frame: Equatable, Sendable {
        let revision: Revision
        let matrix: [Double]
        let target: ObjectIdentifier
        let size: CGSize
        let camera: [Double]
    }

    @MainActor @objc var macro58Proof: String {
        gate.visible && cover == nil && current?() == revision ? proof : "REVOKED"
    }

    @MainActor @objc func macro58AdvanceRevision() {
        guard let provider else { return }
        provider.updateRoute(provider.route)
    }

    private static func hash58(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    @MainActor func record58(_ ground: MLNShape, _ facets: MLNShape, _ frontier: MLNShape,
                             _ deck: MLNShape, shadow: Bool) {
        submitted58 = nil
        var values = [UUID().uuidString, deck === ground ? "fallback" : "bands", shadow ? "shadow" : "fill"]
        for shape in [ground, facets, frontier, deck] {
            let raw = shape.geoJSONData(usingEncoding: String.Encoding.utf8.rawValue)
            guard !raw.isEmpty, let object = try? JSONSerialization.jsonObject(with: raw),
                  let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]) else { return }
            values.append(SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined())
        }
        submitted58 = values.joined(separator: ":")
    }

    @MainActor private func fingerprint58(_ map: MLNMapView) -> String? {
        typealias IDs = VectorFogLayerPolicy
        guard let submitted58, let style = map.style,
              let veil = style.layer(withIdentifier: IDs.fogFillLayerId) as? MLNFillStyleLayer,
              veil.isVisible, veil.sourceIdentifier == IDs.fogFillSourceId,
              style.source(withIdentifier: IDs.fogFillSourceId) is MLNShapeSource,
              style.source(withIdentifier: IDs.fogHexFacetSourceId) is MLNShapeSource,
              style.source(withIdentifier: IDs.fogFrontierSourceId) is MLNShapeSource,
              style.source(withIdentifier: IDs.deckSourceId) is MLNShapeSource else { return nil }
        func properties(_ layer: MLNForegroundStyleLayer, _ expressions: [NSExpression?], visible: Bool) -> String {
            var fields = [layer.identifier, layer.sourceIdentifier ?? "-", visible ? String(layer.isVisible) : "variable"]
            fields += expressions.map { $0?.description ?? "nil" }
            return Self.hash58(fields.joined(separator: "\u{1f}"))
        }
        var values = [submitted58, Self.hash58(style.layers.map(\.identifier).joined(separator: "\n")),
                      properties(veil, [veil.fillPattern, veil.fillColor, veil.fillOpacity, veil.value(forKey: "fillAntialiased") as? NSExpression], visible: true)]
        for id in [IDs.fogHexFacetLayerId, IDs.fogFrontierMistOuterLayerId, IDs.fogFrontierHaloLayerId, IDs.fogFrontierStrokeLayerId] {
            guard let edge = style.layer(withIdentifier: id) as? MLNLineStyleLayer,
                  edge.sourceIdentifier == (id == IDs.fogHexFacetLayerId ? IDs.fogHexFacetSourceId : IDs.fogFrontierSourceId),
                  id != IDs.fogFrontierStrokeLayerId || edge.isVisible else { return nil }
            values.append(properties(edge, [edge.lineWidth, edge.lineColor, edge.lineOpacity, edge.lineBlur,
                                             edge.lineOffset, edge.lineJoin, edge.lineCap, edge.lineMiterLimit], visible: true))
        }
        for id in [FogLayerZOrderPolicy.buildings3DLayerId, IDs.fogCloudCrownLayerId, IDs.fogCloudMicroLayerId] {
            guard let roof = style.layer(withIdentifier: id) as? MLNFillExtrusionStyleLayer,
                  id == FogLayerZOrderPolicy.buildings3DLayerId || roof.sourceIdentifier == IDs.deckSourceId else { return nil }
            let terms: [NSExpression?] = [roof.fillExtrusionHeight, roof.fillExtrusionBase, roof.fillExtrusionOpacity]
            guard terms.allSatisfy({ $0 != nil }) else { return nil }
            values.append(Self.hash58(terms.compactMap { $0?.description }.joined(separator: ",\n")))
            values.append(properties(roof, terms + [roof.fillExtrusionPattern, roof.fillExtrusionHasVerticalGradient],
                                     visible: id == FogLayerZOrderPolicy.buildings3DLayerId))
        }
        return values.joined(separator: ":")
    }

    @MainActor @objc func arm58() -> String {
        let request = UUID()
        request58 = request
        latest58 = nil
        result58 = nil
        return request.uuidString
    }

    @MainActor @objc var observed58: String {
        guard mrtToken58 != nil else { return result58?() ?? "NOT_CURRENT" }
        defer { request58 = nil; latest58 = nil; result58 = nil }
        return result58?() ?? "NOT_CURRENT"
    }

    @MainActor private func bands58(_ map: MLNMapView) -> Bool {
        for id in [VectorFogLayerPolicy.fogCloudCrownLayerId, VectorFogLayerPolicy.fogCloudMicroLayerId] {
            guard let deck = map.style?.layer(withIdentifier: id) as? MLNFillExtrusionStyleLayer else { return false }
            if let predicate = deck.predicate {
                for band in 0...8 where !predicate.evaluate(with: ["band": String(band)]) { return false }
            }
        }
        return true
    }

    @MainActor private func flags58(_ map: MLNMapView) -> String? {
        guard let style = map.style, style.layer(withIdentifier: identifier) === self,
              let crown = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudCrownLayerId),
              let micro = style.layer(withIdentifier: VectorFogLayerPolicy.fogCloudMicroLayerId) else { return nil }
        return [isVisible, crown.isVisible, micro.isVisible].map { $0 ? "1" : "0" }.joined()
    }

    @MainActor func observe58(_ reader: MapCameraProjectionLayer, _ map: MLNMapView,
                              _ c: MLNStyleLayerDrawingContext) {
        guard request58 != nil, mrtToken58 == nil || latest58 == nil else { return }
        result58 = nil
        latest58 = nil
        _ = encode(map, c, reader: reader)
    }

    @MainActor private func shield(_ map: MLNMapView) {
        guard cover == nil else { return }
        let shield = UIView(frame: map.bounds)
        shield.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        shield.isUserInteractionEnabled = false
        shield.backgroundColor = .black
        map.addSubview(shield)
        cover = shield
    }

    @MainActor private func revokeForensicState() {
        request58 = nil
        latest58 = nil
        result58 = nil
        gate.revoke()
        if let host { shield(host) }
    }

    @MainActor private func camera58(_ map: MLNMapView) -> [Double] {
        let inset = map.contentInset
        return [map.centerCoordinate.latitude, map.centerCoordinate.longitude, map.zoomLevel,
                Double(map.camera.pitch), map.direction, Double(inset.top), Double(inset.bottom),
                Double(inset.left), Double(inset.right)]
    }
    #endif

    // MARK: - Production Lifecycle & Fail-Closed Privacy Epoch Fencing (ADR-0004 / ADR-0007)

    // INVARIANT: ADR-0004 §2 — Synchronous mask_epoch transition immediately unbinds stale buffers (fail-closed) without black UIView shields.
    @MainActor func unbindForMaskEpochTransition(to newMaskEpoch: MacroMaskEpoch) {
        let wasValid = hasValidMacroDeckFrame
        maskEpochValue = newMaskEpoch
        activeSdfSlot = nil
        isFallbackActive = false
        idleUpgradeTask?.cancel()
        idleUpgradeTask = nil
        sdfWorker.advanceMaskEpoch(newMaskEpoch)
        unbindCountForTesting &+= 1
        #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
        revokeForensicState()
        #endif
        if wasValid {
            onReadinessChanged?()
        }
    }

    @MainActor func handleDidBecomeActive() {
        guard !isRetired else { return }
        let wasValid = hasValidMacroDeckFrame
        let wasFallback = isFallbackActive
        isFallbackActive = false
        if let input = submittedInput,
           !input.isEmptyMask,
           activeSdfSlot == nil || activeSdfSlot?.maskEpoch != maskEpochValue {
            scheduleSdfRebuild(gridSizePx: Self.desiredGridSizePx(
                isInteracting: isInteracting,
                isRecordingActive: isRecordingActive
            ))
        }
        let nowValid = hasValidMacroDeckFrame
        let detachedFromStyle = nowValid && host?.style?.layer(withIdentifier: identifier) !== self
        if wasValid != nowValid || (wasFallback && nowValid) || detachedFromStyle {
            onReadinessChanged?()
        }
        if nowValid {
            setNeedsDisplay()
        }
    }

    @MainActor internal func simulateFallbackForTesting() {
        let wasValid = hasValidMacroDeckFrame
        isFallbackActive = true
        if wasValid != hasValidMacroDeckFrame {
            onReadinessChanged?()
        }
    }

    @MainActor func retire() {
        let wasValid = hasValidMacroDeckFrame
        isRetired = true
        idleUpgradeTask?.cancel()
        idleUpgradeTask = nil
        sdfWorker.retire()
        activeSdfSlot = nil
        submittedInput = nil
        maskEpochValue = nil
        observers.removeAll()
        provider = nil
        activeTarget = nil
        host = nil
        theme = nil
        sdfTextureRing = [SdfTextureSlot(), SdfTextureSlot(), SdfTextureSlot()]
        bufferRing = [RingBufferSlot(), RingBufferSlot(), RingBufferSlot()]
        #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
        request58 = nil
        latest58 = nil
        result58 = nil
        gate.revoke()
        current = nil
        cover?.removeFromSuperview()
        cover = nil
        #endif
        if wasValid {
            onReadinessChanged?()
        }
    }

    @MainActor func submit(
        on map: MLNMapView,
        theme: TvTheme,
        provider: LiveMapLibreViewportProvider,
        maskEpoch: MacroMaskEpoch,
        geometryRevision: UInt64,
        maskPrivacyZones: Bool,
        includeLiveSessionCells: Bool,
        isEmptyMask: Bool,
        cameraFrame: MapCameraProjectionLayer.Frame?
    ) {
        isRetired = false
        let prevValid = hasValidMacroDeckFrame
        let epochChanged = maskEpochValue != nil && maskEpochValue != maskEpoch
        let geometryChanged = geometryRevisionValue != geometryRevision
        let providerChanged = self.provider !== provider

        host = map
        self.theme = theme
        if let cameraFrame {
            latestCameraFrame = cameraFrame
        }

        if epochChanged {
            unbindForMaskEpochTransition(to: maskEpoch)
        } else if maskEpochValue == nil {
            maskEpochValue = maskEpoch
            sdfWorker.advanceMaskEpoch(maskEpoch)
        }

        if providerChanged {
            self.provider = provider
            observers.removeAll()
            // INVARIANT: ADR-0004 §1.1 & ADR-0007 §1.3 — NEVER observe liveOverlayRevision (1 Hz GPS polyline ticks);
            // observe provider.$privacyMaskEpoch directly so coalesced privacy updates share one monotonic epoch with Coordinator.
            provider.$privacyMaskEpoch.dropFirst()
                .sink { [weak self] newProviderEpoch in
                    guard let self else { return }
                    let current = self.maskEpochValue ?? MacroMaskEpoch(
                        providerPrivacyEpoch: newProviderEpoch,
                        maskPrivacyZones: maskPrivacyZones,
                        styleEpoch: maskEpoch.styleEpoch
                    )
                    let updated = MacroMaskEpoch(
                        providerPrivacyEpoch: newProviderEpoch,
                        maskPrivacyZones: current.maskPrivacyZones,
                        styleEpoch: current.styleEpoch
                    )
                    self.unbindForMaskEpochTransition(to: updated)
                }
                .store(in: &observers)
            NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)
                .sink { [weak self] _ in self?.handleDidBecomeActive() }
                .store(in: &observers)
        }

        let sdfInputs = provider.macroSdfInputs(
            maskPrivacyZones: maskPrivacyZones,
            includeLiveSessionCells: includeLiveSessionCells
        )
        let effectiveEmpty = isEmptyMask || (sdfInputs.nativeCore != nil && sdfInputs.resolvedCells.isEmpty)
        let resolvedEpoch = maskEpochValue ?? maskEpoch
        submittedInput = SubmittedInput(
            maskEpoch: resolvedEpoch,
            geometryRevision: geometryRevision,
            cellsKey: sdfInputs.cellsKey,
            privacyKey: sdfInputs.privacyKey,
            isEmptyMask: effectiveEmpty,
            resolvedCells: sdfInputs.resolvedCells,
            privacyCircles: sdfInputs.privacyCircles,
            nativeCore: sdfInputs.nativeCore
        )
        geometryRevisionValue = geometryRevision
        isFallbackActive = false

        #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
        submitted58 = nil
        revision = [
            resolvedEpoch.providerPrivacyEpoch,
            resolvedEpoch.maskPrivacyZones ? 1 : 0,
            resolvedEpoch.styleEpoch,
            geometryRevision,
        ]
        current = { [weak self] in
            guard let self, let ep = self.maskEpochValue else { return nil }
            return [ep.providerPrivacyEpoch, ep.maskPrivacyZones ? 1 : 0, ep.styleEpoch, self.geometryRevisionValue]
        }
        #endif

        if effectiveEmpty {
            activeSdfSlot = nil
            idleUpgradeTask?.cancel()
            idleUpgradeTask = nil
        } else if epochChanged || geometryChanged || activeSdfSlot == nil || activeSdfSlot?.maskEpoch != resolvedEpoch {
            scheduleSdfRebuild(gridSizePx: Self.desiredGridSizePx(
                isInteracting: isInteracting,
                isRecordingActive: isRecordingActive
            ))
        }

        let nowValid = hasValidMacroDeckFrame
        if prevValid != nowValid {
            onReadinessChanged?()
        }
        if nowValid {
            setNeedsDisplay()
        }
    }

    @MainActor func updateCamera(
        frame: MapCameraProjectionLayer.Frame,
        isInteracting: Bool,
        isRecordingActive: Bool
    ) {
        self.latestCameraFrame = frame
        self.isInteracting = isInteracting
        self.isRecordingActive = isRecordingActive
        guard !isRetired, let input = submittedInput else { return }

        if isFallbackActive && frame.zoom >= SharpHexNativeFogUnionRunner.streetDetailMinZoom {
            let wasValid = hasValidMacroDeckFrame
            isFallbackActive = false
            let nowValid = hasValidMacroDeckFrame
            if wasValid != nowValid || (nowValid && host?.style?.layer(withIdentifier: identifier) !== self) {
                onReadinessChanged?()
            }
            if nowValid {
                setNeedsDisplay()
            }
        }

        guard !input.isEmptyMask else { return }

        let desired = Self.desiredGridSizePx(
            isInteracting: isInteracting,
            isRecordingActive: isRecordingActive
        )

        var needsImmediateRebuild = activeSdfSlot == nil
            || activeSdfSlot?.maskEpoch != maskEpochValue
            || activeSdfSlot?.geometryRevision != geometryRevisionValue

        if !needsImmediateRebuild, let slot = activeSdfSlot {
            if !cameraInsideOverscanMargin(frame: frame, binding: slot.binding) {
                needsImmediateRebuild = true
            }
        }

        if needsImmediateRebuild {
            idleUpgradeTask?.cancel()
            idleUpgradeTask = nil
            let immediateSize: UInt32 = (desired == 256 || activeSdfSlot == nil) ? 256 : 512
            scheduleSdfRebuild(gridSizePx: immediateSize)
            if immediateSize == 256 && desired == 512 {
                scheduleIdleUpgradeTo512()
            }
        } else if desired == 512, let slot = activeSdfSlot, slot.gridSizePx < 512 {
            scheduleIdleUpgradeTo512()
        } else if isInteracting {
            idleUpgradeTask?.cancel()
            idleUpgradeTask = nil
        }
    }

    @MainActor func setInteracting(_ interacting: Bool) {
        isInteracting = interacting
        if interacting {
            idleUpgradeTask?.cancel()
            idleUpgradeTask = nil
        } else if !isRetired,
                  let input = submittedInput, !input.isEmptyMask,
                  Self.desiredGridSizePx(isInteracting: false, isRecordingActive: isRecordingActive) == 512,
                  let slot = activeSdfSlot, slot.gridSizePx < 512 {
            scheduleIdleUpgradeTo512()
        }
    }

    @MainActor internal func installSyntheticSdfSlotForTesting(
        maskEpoch: MacroMaskEpoch,
        geometryRevision: UInt64,
        rings: [[RedactedGeoPoint]],
        binding: Macro58SdfBinding,
        gridSizePx: UInt32 = 256
    ) {
        guard let device = sdfDevice ?? MTLCreateSystemDefaultDevice() else { return }
        guard let acquired = acquireSdfTexture(
            device: device,
            width: max(4, Int(binding.widthPx)),
            height: max(4, Int(binding.heightPx))
        ) else { return }
        let wasValid = hasValidMacroDeckFrame
        maskEpochValue = maskEpoch
        sdfWorker.advanceMaskEpoch(maskEpoch)
        geometryRevisionValue = geometryRevision
        isRetired = false
        isFallbackActive = false
        if theme == nil { theme = .alabaster }
        submittedInput = SubmittedInput(
            maskEpoch: maskEpoch,
            geometryRevision: geometryRevision,
            cellsKey: FogCellsRevisionKey(cellsRevision: 1, liveSessionCellsRevision: 0, includeLiveSessionCells: true),
            privacyKey: FogPrivacyRevisionKey(privacyMaskEpoch: maskEpoch.providerPrivacyEpoch, maskPrivacyZones: maskEpoch.maskPrivacyZones),
            isEmptyMask: rings.isEmpty,
            resolvedCells: [],
            privacyCircles: [],
            nativeCore: nil
        )
        activeSdfSlot = ActiveSdfSlot(
            slotIndex: acquired.slotIndex,
            texture: acquired.texture,
            binding: binding,
            exactM0Rings: rings,
            maskEpoch: maskEpoch,
            geometryRevision: geometryRevision,
            gridSizePx: gridSizePx
        )
        if wasValid != hasValidMacroDeckFrame {
            onReadinessChanged?()
        }
    }

    // INVARIANT: Never overwrite a .shared R16F ring slot while inFlight > 0 on GPU; fall back to a transient texture if all 3 slots are busy.
    @MainActor internal func acquireSdfTexture(
        device: MTLDevice,
        width: Int,
        height: Int
    ) -> (texture: MTLTexture, slotIndex: Int?)? {
        if sdfDevice !== device {
            sdfDevice = device
            sdfTextureRing = [SdfTextureSlot(), SdfTextureSlot(), SdfTextureSlot()]
            sdfRingCursor = 0
        }
        for offset in 0..<sdfTextureRing.count {
            let idx = (sdfRingCursor + offset) % sdfTextureRing.count
            if sdfTextureRing[idx].inFlight == 0 {
                let texture: MTLTexture
                if let existing = sdfTextureRing[idx].texture,
                   existing.device === device,
                   existing.width == width,
                   existing.height == height,
                   existing.pixelFormat == .r16Float {
                    texture = existing
                } else {
                    let desc = MTLTextureDescriptor.texture2DDescriptor(
                        pixelFormat: .r16Float,
                        width: width,
                        height: height,
                        mipmapped: false
                    )
                    desc.storageMode = .shared
                    desc.usage = .shaderRead
                    guard let created = device.makeTexture(descriptor: desc) else { return nil }
                    sdfTextureRing[idx].texture = created
                    texture = created
                }
                sdfRingCursor = (idx + 1) % sdfTextureRing.count
                return (texture, idx)
            }
        }
        let desc = MTLTextureDescriptor.texture2DDescriptor(
            pixelFormat: .r16Float,
            width: width,
            height: height,
            mipmapped: false
        )
        desc.storageMode = .shared
        desc.usage = .shaderRead
        guard let transient = device.makeTexture(descriptor: desc) else { return nil }
        return (transient, nil)
    }

    @MainActor internal func markSdfSlotInFlightForTesting(_ slotIndex: Int) {
        guard slotIndex >= 0, slotIndex < sdfTextureRing.count else { return }
        sdfTextureRing[slotIndex].inFlight += 1
    }

    @MainActor internal func completeSdfSlotForTesting(_ slotIndex: Int) {
        guard slotIndex >= 0, slotIndex < sdfTextureRing.count else { return }
        sdfTextureRing[slotIndex].inFlight = max(0, sdfTextureRing[slotIndex].inFlight - 1)
    }

    @MainActor private func scheduleIdleUpgradeTo512() {
        idleUpgradeTask?.cancel()
        idleUpgradeTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 150_000_000)
            guard !Task.isCancelled, let self, !self.isRetired, !self.isInteracting else { return }
            guard Self.desiredGridSizePx(isInteracting: false, isRecordingActive: self.isRecordingActive) == 512 else { return }
            guard let slot = self.activeSdfSlot, slot.gridSizePx < 512 else { return }
            self.scheduleSdfRebuild(gridSizePx: 512)
        }
    }

    @MainActor private func scheduleSdfRebuild(gridSizePx: UInt32) {
        guard !isRetired,
              let input = submittedInput,
              !input.isEmptyMask,
              let nativeCore = input.nativeCore else { return }

        let vpParams: NativeFogSdfViewportParams
        if let frame = latestCameraFrame,
           frame.viewportWidthPt > 1, frame.viewportHeightPt > 1,
           frame.zoom.isFinite {
            vpParams = NativeFogSdfViewportParams(
                centerLatDeg: frame.centerLatDeg,
                centerLonDeg: frame.centerLonDeg,
                zoom: frame.zoom,
                pitchRad: frame.pitch * .pi / 180.0,
                bearingRad: frame.bearing * .pi / 180.0,
                viewportWidthPt: frame.viewportWidthPt,
                viewportHeightPt: frame.viewportHeightPt,
                overscanFactor: 1.6,
                nearClippedProjColMajor: frame.nearClippedProjColMajor.count == 16 ? frame.nearClippedProjColMajor : nil,
                gridSizePx: gridSizePx
            )
        } else if let map = host, map.bounds.width > 1, map.bounds.height > 1 {
            vpParams = NativeFogSdfViewportParams(
                centerLatDeg: map.centerCoordinate.latitude,
                centerLonDeg: map.centerCoordinate.longitude,
                zoom: max(SharpHexNativeFogUnionRunner.streetDetailMinZoom, map.zoomLevel),
                pitchRad: Double(map.camera.pitch) * .pi / 180.0,
                bearingRad: map.direction * .pi / 180.0,
                viewportWidthPt: Double(map.bounds.width),
                viewportHeightPt: Double(map.bounds.height),
                overscanFactor: 1.6,
                gridSizePx: gridSizePx
            )
        } else {
            return
        }

        let job = Macro58SdfWorker.Job(
            maskEpoch: input.maskEpoch,
            geometryRevision: input.geometryRevision,
            cellsKey: input.cellsKey,
            privacyKey: input.privacyKey,
            bridge: nativeCore,
            bridgeObjectID: ObjectIdentifier(nativeCore as AnyObject),
            resolvedCells: input.resolvedCells,
            privacyCircles: input.privacyCircles,
            viewport: vpParams
        )
        rebuildEnqueueCountForTesting &+= 1
        let weakSelf = Macro58WeakBox(self)
        sdfWorker.enqueue(job) { output in
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    weakSelf.value?.handleSdfBuildCompletion(output)
                }
            }
        }
    }

    @MainActor private func handleSdfBuildCompletion(_ output: Macro58SdfWorker.Output?) {
        guard !isRetired, let output else { return }
        guard output.maskEpoch == maskEpochValue else { return }

        guard let device = (host?.backendResource().device ?? sdfDevice ?? MTLCreateSystemDefaultDevice()) else {
            return
        }

        let width = Int(output.meta.widthPx)
        let height = Int(output.meta.heightPx)
        guard width >= 4, height >= 4, output.r16fData.count == width * height * 2 else { return }

        guard let acquired = acquireSdfTexture(device: device, width: width, height: height) else {
            return
        }
        let texture = acquired.texture

        output.r16fData.withUnsafeBytes { bytes in
            guard let base = bytes.baseAddress else { return }
            texture.replace(
                region: MTLRegionMake2D(0, 0, width, height),
                mipmapLevel: 0,
                withBytes: base,
                bytesPerRow: width * 2
            )
        }

        let binding = Macro58SdfBinding(
            anchorLatDeg: output.meta.anchorLatDeg,
            anchorLonDeg: output.meta.anchorLonDeg,
            widthMeters: output.meta.widthMeters,
            heightMeters: output.meta.heightMeters,
            metersPerTexel: output.meta.metersPerTexel,
            widthPx: output.meta.widthPx,
            heightPx: output.meta.heightPx
        )

        let prevValid = hasValidMacroDeckFrame
        activeSdfSlot = ActiveSdfSlot(
            slotIndex: acquired.slotIndex,
            texture: texture,
            binding: binding,
            exactM0Rings: output.exactM0Rings,
            maskEpoch: output.maskEpoch,
            geometryRevision: output.geometryRevision,
            gridSizePx: output.gridSizePx
        )
        isFallbackActive = false

        if prevValid != hasValidMacroDeckFrame {
            onReadinessChanged?()
        }
        setNeedsDisplay()

        if output.gridSizePx < 512,
           !isInteracting,
           Self.desiredGridSizePx(isInteracting: false, isRecordingActive: isRecordingActive) == 512 {
            scheduleIdleUpgradeTo512()
        }
    }

    @MainActor private func cameraInsideOverscanMargin(
        frame: MapCameraProjectionLayer.Frame,
        binding: Macro58SdfBinding
    ) -> Bool {
        guard frame.nearClippedProjColMajor.count == 16,
              frame.viewportWidthPt > 1, frame.viewportHeightPt > 1,
              binding.widthMeters > 0, binding.heightMeters > 0,
              binding.widthPx >= 4, binding.heightPx >= 4 else { return false }
        let m = frame.nearClippedProjColMajor
        let matrix = simd_double4x4(
            SIMD4(m[0], m[1], m[2], m[3]),
            SIMD4(m[4], m[5], m[6], m[7]),
            SIMD4(m[8], m[9], m[10], m[11]),
            SIMD4(m[12], m[13], m[14], m[15])
        )
        let center = CLLocationCoordinate2D(latitude: frame.centerLatDeg, longitude: frame.centerLonDeg)
        let w = max(1, Int(frame.viewportWidthPt.rounded()))
        let h = max(1, Int(frame.viewportHeightPt.rounded()))
        let world = 512.0 * exp2(frame.zoom)
        let cosAnchor = cos(binding.anchorLatDeg * .pi / 180.0)
        guard cosAnchor > 1e-6 else { return false }
        let pixelToNDC = simd_double3x3(
            SIMD3(2.0 / Double(w), 0, 0),
            SIMD3(0, -2.0 / Double(h), 0),
            SIMD3(-1, 1, 1)
        )
        func xyw(_ p: SIMD4<Double>) -> SIMD3<Double> { SIMD3(p.x, p.y, p.w) }
        func invGround(_ mat: simd_double4x4) -> simd_double3x3 {
            simd_double3x3(xyw(mat[0]), xyw(mat[1]), xyw(mat[3])).inverse * pixelToNDC
        }
        let focus = invGround(matrix) * SIMD3(Double(w) / 2.0, Double(h) / 2.0, 1.0)
        guard focus.z.isFinite, focus.z > 0, focus.x.isFinite else { return false }
        let canonicalX = (center.longitude + 180.0) * world / 360.0
        let copy = ((focus.x / focus.z - canonicalX) / world).rounded()
        func northing(_ lat: Double) -> Double { (1.0 - asinh(tan(lat * .pi / 180.0)) / .pi) * world / 2.0 }
        let origin = SIMD2(canonicalX + copy * world, northing(center.latitude))
        var local = matrix
        local[3] = matrix * SIMD4(origin.x, origin.y, 0, 1)
        let ground = invGround(local)
        let metersPerWorldPx = (40_075_016.68557849 * cosAnchor) / world
        let anchorOffsetX = (binding.anchorLonDeg - center.longitude).remainder(dividingBy: 360.0) * world / 360.0
        let anchorOffsetY = northing(binding.anchorLatDeg) - origin.y
        let marginU = 2.0 / Double(binding.widthPx)
        let marginV = 2.0 / Double(binding.heightPx)
        for x in [0.0, Double(w)] {
            for y in [0.0, Double(h)] {
                let g = ground * SIMD3(x, y, 1.0)
                guard g.z.isFinite, g.z > 0 else { return false }
                let eastM = (g.x / g.z - anchorOffsetX) * metersPerWorldPx
                let northM = -(g.y / g.z - anchorOffsetY) * metersPerWorldPx
                let uvX = eastM / binding.widthMeters + 0.5
                let uvY = -northM / binding.heightMeters + 0.5
                if uvX < marginU || uvX > 1.0 - marginU || uvY < marginV || uvY > 1.0 - marginV {
                    return false
                }
            }
        }
        return true
    }

    // MARK: - MLNCustomStyleLayer Overrides

    override func willMove(from mapView: MLNMapView) {
        if Thread.isMainThread {
            MainActor.assumeIsolated {
                activeTarget = nil
                #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
                revokeForensicState()
                #endif
            }
        } else {
            let weakSelf = Macro58WeakBox(self)
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    weakSelf.value?.activeTarget = nil
                    #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
                    weakSelf.value?.revokeForensicState()
                    #endif
                }
            }
        }
        super.willMove(from: mapView)
    }

    override func draw(in mapView: MLNMapView, with context: MLNStyleLayerDrawingContext) {
        guard Thread.isMainThread else { return }
        MainActor.assumeIsolated {
            let ok = encode(mapView, context)
            if !ok {
                #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
                revokeForensicState()
                #endif
                if !isFallbackActive {
                    isFallbackActive = true
                    let weakSelf = Macro58WeakBox(self)
                    DispatchQueue.main.async {
                        MainActor.assumeIsolated {
                            weakSelf.value?.onReadinessChanged?()
                        }
                    }
                }
            }
        }
    }

    // MARK: - Triple-Buffered Metal Buffer Ring

    @MainActor private func acquireScanlineBuffers(
        device: MTLDevice,
        offsets: [UInt32],
        spans: [SIMD2<UInt32>]
    ) -> (offsetsBuf: MTLBuffer, spansBuf: MTLBuffer, ringSlot: Int?)? {
        if bufferDevice !== device {
            bufferDevice = device
            bufferRing = [RingBufferSlot(), RingBufferSlot(), RingBufferSlot()]
            bufferRingCursor = 0
        }

        let offsetsBytes = offsets.count * MemoryLayout<UInt32>.stride
        let spansBytes = spans.count * MemoryLayout<SIMD2<UInt32>>.stride
        guard offsetsBytes > 0, spansBytes > 0 else { return nil }

        func ensureBuffer(_ existing: MTLBuffer?, minLength: Int) -> MTLBuffer? {
            if let existing, existing.device === device, existing.length >= minLength {
                return existing
            }
            let capacity = max(minLength, max(4096, existing?.length ?? 0) * 2)
            return device.makeBuffer(length: capacity, options: .storageModeShared)
        }

        func copy<T>(_ values: [T], into buffer: MTLBuffer) {
            values.withUnsafeBytes { raw in
                guard let base = raw.baseAddress, !raw.isEmpty else { return }
                memcpy(buffer.contents(), base, raw.count)
            }
        }

        // Select a free slot from the 3-slot ring; fall back to transient buffers if all 3 are still in-flight on GPU.
        for offset in 0..<bufferRing.count {
            let idx = (bufferRingCursor + offset) % bufferRing.count
            if bufferRing[idx].inFlight == 0 {
                guard let oBuf = ensureBuffer(bufferRing[idx].offsets, minLength: offsetsBytes),
                      let sBuf = ensureBuffer(bufferRing[idx].spans, minLength: spansBytes) else {
                    return nil
                }
                bufferRing[idx].offsets = oBuf
                bufferRing[idx].spans = sBuf
                bufferRing[idx].inFlight += 1
                bufferRingCursor = (idx + 1) % bufferRing.count
                copy(offsets, into: oBuf)
                copy(spans, into: sBuf)
                return (oBuf, sBuf, idx)
            }
        }

        guard let oBuf = device.makeBuffer(length: offsetsBytes, options: .storageModeShared),
              let sBuf = device.makeBuffer(length: spansBytes, options: .storageModeShared) else {
            return nil
        }
        copy(offsets, into: oBuf)
        copy(spans, into: sBuf)
        return (oBuf, sBuf, nil)
    }

    // MARK: - Metal Draw Encoding (O(1) Paired-SDF Sampling)

    @MainActor private func encode(
        _ map: MLNMapView,
        _ c: MLNStyleLayerDrawingContext,
        reader: MapCameraProjectionLayer? = nil
    ) -> Bool {
        let backend: MLNBackendResource? = map.backendResource()
        guard !isRetired,
              map === host,
              let input = submittedInput,
              input.maskEpoch == maskEpochValue,
              let theme,
              theme.mode != .sunlightHud,
              UIApplication.shared.applicationState == .active,
              let encoder = (reader == nil ? renderEncoder : reader?.renderEncoder),
              let backend,
              let view = backend.mtkView,
              let command = backend.commandBuffer,
              command.device === encoder.device,
              command.status == .notEnqueued || command.status == .enqueued,
              let pass = view.currentRenderPassDescriptor,
              let drawable = view.currentDrawable,
              let color = pass.colorAttachments[0].texture,
              let depth = pass.depthAttachment.texture,
              color === drawable.texture,
              depth === pass.stencilAttachment.texture,
              color.device === encoder.device,
              depth.device === encoder.device,
              view.device === encoder.device,
              view.isDescendant(of: map),
              view.bounds.size == map.bounds.size,
              color.sampleCount == 1,
              depth.sampleCount == 1,
              view.sampleCount == 1,
              color.pixelFormat == view.colorPixelFormat,
              depth.pixelFormat == view.depthStencilPixelFormat,
              color.pixelFormat == .bgra8Unorm,
              depth.pixelFormat == .depth32Float_stencil8,
              depth.width == color.width,
              depth.height == color.height,
              view.drawableSize == CGSize(width: CGFloat(color.width), height: CGFloat(color.height)),
              c.size == map.bounds.size,
              c.zoomLevel >= SharpHexNativeFogUnionRunner.streetDetailMinZoom else {
            return false
        }

        let ringsForFrame: [[RedactedGeoPoint]]
        let sdfBinding: Macro58SdfBinding?
        let sdfTexture: MTLTexture?
        let sdfRingSlot: Int?

        if input.isEmptyMask {
            ringsForFrame = []
            sdfBinding = nil
            sdfTexture = nil
            sdfRingSlot = nil
        } else {
            guard let slot = activeSdfSlot,
                  slot.maskEpoch == maskEpochValue,
                  slot.texture.device === encoder.device else {
                return false
            }
            ringsForFrame = slot.exactM0Rings
            sdfBinding = slot.binding
            sdfTexture = slot.texture
            sdfRingSlot = slot.slotIndex
        }

        let m = c.nearClippedProjectionMatrix
        let matrix = simd_double4x4(
            SIMD4(m.m00, m.m01, m.m02, m.m03),
            SIMD4(m.m10, m.m11, m.m12, m.m13),
            SIMD4(m.m20, m.m21, m.m22, m.m23),
            SIMD4(m.m30, m.m31, m.m32, m.m33)
        )
        let pitch = asin(min(1.0, hypot(m.m03, m.m13))) * 180.0 / .pi
        let center = c.centerCoordinate
        let projection = MapCameraProjection.resolve(
            matrix,
            zoom: c.zoomLevel,
            pitch: pitch,
            latitude: center.latitude,
            longitude: center.longitude
        )
        let z = MapElevation(theme: theme, pitch: pitch, projection: projection).height(.macro, zoom: c.zoomLevel)
        let ppm = 512.0 * exp2(c.zoomLevel) / (40_075_016.68557849 * cos(center.latitude * .pi / 180.0))
        let zUnits = ppm * cos(pitch * .pi / 180.0) / abs(m.m23)
        guard projection.eyeZM > z,
              projection.maxSlope.isFinite,
              zUnits.isFinite,
              let plane = Macro58Plane(
                matrix: matrix,
                center: center,
                zoom: c.zoomLevel,
                height: z * zUnits,
                width: color.width,
                rows: color.height,
                rings: ringsForFrame,
                sdf: sdfBinding
              ) else {
            return false
        }

        if plane.hasSdf && !plane.overscanMarginOk {
            let weakSelf = Macro58WeakBox(self)
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self = weakSelf.value else { return }
                    self.scheduleSdfRebuild(gridSizePx: Self.desiredGridSizePx(
                        isInteracting: self.isInteracting,
                        isRecordingActive: self.isRecordingActive
                    ))
                }
            }
            if plane.overscanExceededFeather {
                return false
            }
        }

        #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
        if let reader {
            guard abs(center.latitude - map.centerCoordinate.latitude) < 1e-7,
                  abs((center.longitude - map.centerCoordinate.longitude).remainder(dividingBy: 360)) < 1e-7,
                  abs(c.zoomLevel - map.zoomLevel) < 1e-7, abs(pitch - Double(map.camera.pitch)) < 1e-6,
                  abs((c.direction - map.direction).remainder(dividingBy: 360)) < 1e-6 else { return false }
            let frame = Frame(
                revision: revision,
                matrix: (0..<4).flatMap { i in (0..<4).map { matrix[i][$0] } },
                target: ObjectIdentifier(view),
                size: view.drawableSize,
                camera: camera58(map)
            )
            guard let request = request58, let flags = flags58(map), reader.isVisible,
                  map.style?.layer(withIdentifier: reader.identifier) === reader else { return false }
            guard let fingerprint = fingerprint58(map) else { return false }
            let stamp: String
            if let token = mrtToken58 {
                guard let sdk = backend.mrt58Stamp, bands58(map) else { return false }
                let fields = sdk.components(separatedBy: " ")
                guard fields.count == 7, let index = UInt64(fields[1]) else { return false }
                stamp = "\(token) \(index) \(ObjectIdentifier(view)) \(ObjectIdentifier(encoder)) \(ObjectIdentifier(command)) \(ObjectIdentifier(color)) \(ObjectIdentifier(depth))"
                guard sdk == stamp else { return false }
            } else {
                stamp = ""
            }
            let ticket = UUID()
            latest58 = ticket
            var hasher = SHA256()
            plane.mask.offsets.withUnsafeBytes { hasher.update(bufferPointer: $0) }
            plane.mask.spans.withUnsafeBytes { hasher.update(bufferPointer: $0) }
            let digest = hasher.finalize().map { String(format: "%02x", $0) }.joined()
            let count = plane.mask.spans.reduce(0) { $0 + Int($1.y - $1.x) }
            let evidence = "OBS \(request) \(ticket) \(flags) \(ObjectIdentifier(view)) \(ObjectIdentifier(encoder)) \(ObjectIdentifier(command)) \(color.width)x\(color.height) \(color.pixelFormat.rawValue)/\(depth.pixelFormat.rawValue)/\(color.sampleCount) \(count) \(digest) \(z) \(pitch) \(c.zoomLevel) \(frame.revision) \(frame.matrix)"
            let frozen = evidence + "|STYLE58:" + fingerprint + (stamp.isEmpty ? "" : "|STAMP58:" + stamp)
            let submittedCommand = ObjectIdentifier(command)
            let validate: @MainActor () -> String? = { [weak self, weak map, weak reader, weak view] in
                guard let self, let map, let reader, let view, self.host === map, self.cover == nil,
                      self.request58 == request, self.latest58 == ticket, self.current?() == frame.revision,
                      self.camera58(map) == frame.camera, self.flags58(map) == flags, reader.isVisible,
                      map.style?.layer(withIdentifier: reader.identifier) === reader,
                      self.activeTarget === view, view.isDescendant(of: map), view.drawableSize == frame.size,
                      view.bounds.size == map.bounds.size, view.colorPixelFormat == .bgra8Unorm,
                      view.depthStencilPixelFormat == .depth32Float_stencil8, view.sampleCount == 1,
                      map.window != nil, UIApplication.shared.applicationState == .active else { return nil }
                guard self.fingerprint58(map) == fingerprint else { return nil }
                guard stamp.isEmpty || self.bands58(map) else { return nil }
                return frozen
            }
            let weakSelf = Macro58WeakBox(self)
            command.addCompletedHandler { buffer in
                guard buffer.status == .completed, ObjectIdentifier(buffer) == submittedCommand else { return }
                DispatchQueue.main.async {
                    MainActor.assumeIsolated {
                        guard let self = weakSelf.value, validate() != nil, self.result58 == nil else { return }
                        self.result58 = validate
                        if !stamp.isEmpty {
                            let file = URL(fileURLWithPath: NSHomeDirectory()).appendingPathComponent("Documents/mrt58/frozen.obs")
                            do { try Data(frozen.utf8).write(to: file, options: .atomic) }
                            catch { self.result58 = nil }
                        }
                    }
                }
            }
            return true
        }
        #else
        _ = reader
        #endif

        let device = encoder.device
        let key = Cartography35PatternAtlas.themeCacheKey(for: theme)
        if program?.state.device !== device || program?.key != key {
            program = try? Program(device: device, key: key, theme: theme)
        }
        guard let program else { return false }

        let masks = plane.mask
        let spans = masks.spans.isEmpty ? [SIMD2<UInt32>.zero] : masks.spans
        guard let acquired = acquireScanlineBuffers(device: device, offsets: masks.offsets, spans: spans) else {
            return false
        }

        if activeTarget !== view {
            activeTarget = view
        }

        if let sSlot = sdfRingSlot, sSlot < sdfTextureRing.count {
            sdfTextureRing[sSlot].inFlight += 1
        }
        let boundSdfTex = sdfTexture ?? program.dummySdfTexture
        let retained = Macro58RetainBox(value: (acquired.offsetsBuf, acquired.spansBuf, boundSdfTex, program))
        let ringSlot = acquired.ringSlot
        let weakSelf = Macro58WeakBox(self)

        #if DEBUG && targetEnvironment(simulator) && TV_MRT58_PROOF
        let frame = Frame(
            revision: revision,
            matrix: (0..<4).flatMap { i in (0..<4).map { matrix[i][$0] } },
            target: ObjectIdentifier(view),
            size: view.drawableSize,
            camera: camera58(map)
        )
        let openCount = masks.spans.reduce(0) { $0 + Int($1.y - $1.x) }
        let ticket = gate.issue(frame)
        if !gate.visible && cover == nil { shield(map) }
        let weakView = Macro58WeakBox(view)
        let weakMap = Macro58WeakBox(map)
        let deviceBox = Macro58RetainBox(value: device)
        command.addCompletedHandler { completed in
            withExtendedLifetime(retained.value) {}
            let ok = completed.status == .completed
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self = weakSelf.value else { return }
                    if let slot = ringSlot, slot < self.bufferRing.count {
                        self.bufferRing[slot].inFlight = max(0, self.bufferRing[slot].inFlight - 1)
                    }
                    if let sSlot = sdfRingSlot, sSlot < self.sdfTextureRing.count {
                        self.sdfTextureRing[sSlot].inFlight = max(0, self.sdfTextureRing[sSlot].inFlight - 1)
                    }
                    guard let view = weakView.value, let map = weakMap.value, self.host === map else { return }
                    let valid = self.current?() == frame.revision && self.camera58(map) == frame.camera
                        && self.activeTarget === view && view.isDescendant(of: map) && view.device === deviceBox.value && view.sampleCount == 1
                        && view.colorPixelFormat == .bgra8Unorm && view.depthStencilPixelFormat == .depth32Float_stencil8
                        && view.drawableSize == frame.size && view.bounds.size == map.bounds.size && map.window != nil
                        && map.style?.layer(withIdentifier: self.identifier) === self
                        && UIApplication.shared.applicationState == .active
                    if self.gate.complete(ticket, current: valid ? frame : nil, success: ok) {
                        self.proof = "READY \(ticket) h=\(z) open=\(openCount) rev=\(frame.revision) matrix=\(frame.matrix)"
                        self.cover?.removeFromSuperview()
                        self.cover = nil
                    } else if !self.gate.visible { self.shield(map) }
                }
            }
        }
        #else
        command.addCompletedHandler { _ in
            withExtendedLifetime(retained.value) {}
            guard ringSlot != nil || sdfRingSlot != nil else { return }
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard let self = weakSelf.value else { return }
                    if let slot = ringSlot, slot < self.bufferRing.count {
                        self.bufferRing[slot].inFlight = max(0, self.bufferRing[slot].inFlight - 1)
                    }
                    if let sSlot = sdfRingSlot, sSlot < self.sdfTextureRing.count {
                        self.sdfTextureRing[sSlot].inFlight = max(0, self.sdfTextureRing[sSlot].inFlight - 1)
                    }
                }
            }
        }
        #endif

        encoder.setViewport(MTLViewport(
            originX: 0,
            originY: 0,
            width: Double(color.width),
            height: Double(color.height),
            znear: 0,
            zfar: 1
        ))
        encoder.setScissorRect(MTLScissorRect(x: 0, y: 0, width: color.width, height: color.height))
        encoder.setCullMode(.none)
        encoder.setDepthStencilState(program.depth)
        encoder.setRenderPipelineState(program.state)
        encoder.setFragmentBuffer(acquired.offsetsBuf, offset: 0, index: 0)
        encoder.setFragmentBuffer(acquired.spansBuf, offset: 0, index: 1)

        let featherParams = SIMD4<Float>(
            Float(VectorFogLayerPolicy.cloudMacroOpacity(for: theme)),
            plane.featherWidthM,
            plane.hasSdf ? 1.0 : 0.0,
            plane.subtexelZeroBiasM
        )
        let uniforms = plane.uniforms + [featherParams] + plane.groundUniforms + [plane.sdfScaleBias]
        uniforms.withUnsafeBytes { encoder.setFragmentBytes($0.baseAddress!, length: $0.count, index: 2) }
        encoder.setFragmentTexture(program.texture, index: 0)
        encoder.setFragmentTexture(boundSdfTex, index: 1)
        encoder.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
        return true
    }

    // MARK: - Metal Render Pipeline & O(1) Paired-SDF Fragment Shader

    private struct Program {
        let key: String
        let state: MTLRenderPipelineState
        let depth: MTLDepthStencilState
        let texture: MTLTexture
        let dummySdfTexture: MTLTexture

        init(device: MTLDevice, key: String, theme: TvTheme) throws {
            self.key = key
            let lib = try device.makeLibrary(source: Self.shader, options: nil)
            let desc = MTLRenderPipelineDescriptor()
            desc.vertexFunction = lib.makeFunction(name: "macroVertex")
            desc.fragmentFunction = lib.makeFunction(name: "macroFragment")
            desc.depthAttachmentPixelFormat = .depth32Float_stencil8
            desc.stencilAttachmentPixelFormat = .depth32Float_stencil8
            let color = desc.colorAttachments[0]!
            color.pixelFormat = .bgra8Unorm
            color.isBlendingEnabled = true
            color.sourceRGBBlendFactor = .one
            color.sourceAlphaBlendFactor = .one
            color.destinationRGBBlendFactor = .oneMinusSourceAlpha
            color.destinationAlphaBlendFactor = .oneMinusSourceAlpha
            state = try device.makeRenderPipelineState(descriptor: desc)

            let test = MTLDepthStencilDescriptor()
            test.depthCompareFunction = .lessEqual
            test.isDepthWriteEnabled = false

            let n = Cartography35PatternAtlas.cloudMacroSizePx
            let spec = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: n, height: n, mipmapped: false)
            spec.storageMode = .shared
            spec.usage = .shaderRead

            let dummySpec = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .r16Float, width: 1, height: 1, mipmapped: false)
            dummySpec.storageMode = .shared
            dummySpec.usage = .shaderRead

            guard let depth = device.makeDepthStencilState(descriptor: test),
                  let tile = device.makeTexture(descriptor: spec),
                  let dummy = device.makeTexture(descriptor: dummySpec),
                  let rgba = Cartography35PatternAtlas.generateCloudTileStraightRgba(
                    sizePx: n, seed: Cartography35PatternAtlas.cloudMacroSeed,
                    preset: Cartography35PatternAtlas.cloudMacroPreset(for: theme), tuning: .resolve(for: theme)
                  ) else {
                throw CocoaError(.coderInvalidValue)
            }
            self.depth = depth
            texture = tile
            dummySdfTexture = dummy
            rgba.withUnsafeBytes {
                tile.replace(region: MTLRegionMake2D(0, 0, n, n), mipmapLevel: 0, withBytes: $0.baseAddress!, bytesPerRow: n * 4)
            }
            var farHalf: UInt16 = 0x6C00 // float16(4096.0)
            withUnsafeBytes(of: &farHalf) {
                dummy.replace(region: MTLRegionMake2D(0, 0, 1, 1), mipmapLevel: 0, withBytes: $0.baseAddress!, bytesPerRow: 2)
            }
        }

        // INVARIANT: ADR-0007 §2.2 — exact_m0 scanline discard_fragment() runs strictly first (0 M0 leakage), followed by O(1) R16F bilinear SDF feathering (0 edge loops).
        static let shader = """
        #include <metal_stdlib>
        using namespace metal;
        vertex float4 macroVertex(uint i [[vertex_id]]) {
            return float4(i == 1 ? 3.0f : -1.0f, i == 2 ? 3.0f : -1.0f, 0, 1);
        }
        struct Output { float4 color [[color(0)]]; float depth [[depth(any)]]; };
        fragment Output macroFragment(float4 pos [[position]], const device uint *rows [[buffer(0)]],
            const device uint2 *spans [[buffer(1)]], constant float4 *u [[buffer(2)]],
            texture2d<float> tile [[texture(0)]], texture2d<half> sdfTex [[texture(1)]]) {
            uint2 pixel = uint2(pos.xy);
            for (uint j = rows[pixel.y]; j < rows[pixel.y + 1]; ++j) {
                if (pixel.x >= spans[j].x && pixel.x < spans[j].y) discard_fragment();
            }
            float3 p = float3(pos.xy, 1);
            float3 q = float3(dot(u[0].xyz, p), dot(u[1].xyz, p), dot(u[2].xyz, p));
            if (q.z <= 0) discard_fragment();
            constexpr sampler repeatUV(coord::normalized, address::repeat, filter::linear);
            float4 t = tile.sample(repeatUV, q.xy / q.z, level(0));
            float feather = 1.0f;
            float featherWidthM = u[4].y;
            float hasSdf = u[4].z;
            float subtexelZeroBiasM = u[4].w;
            if (hasSdf > 0.5f && featherWidthM > 0.0f) {
                float gw = dot(u[7].xyz, p);
                if (gw > 0.0f) {
                    float2 g = float2(dot(u[5].xyz, p), dot(u[6].xyz, p)) / gw;
                    float4 sdfScaleBias = u[8];
                    float2 uvSdf = g * sdfScaleBias.xy + sdfScaleBias.zw;
                    constexpr sampler sdfSampler(coord::normalized, address::clamp_to_edge, filter::linear);
                    float rawSdfM = float(sdfTex.sample(sdfSampler, uvSdf, level(0)).r);
                    float dM = max(0.0f, rawSdfM - subtexelZeroBiasM);
                    float ramp = smoothstep(0.0f, featherWidthM, dM);
                    float wisp = clamp(ramp * (0.65f + 0.35f * t.a) + ramp * ramp * 0.35f, 0.0f, 1.0f);
                    feather = ramp * mix(0.40f, 1.0f, smoothstep(0.0f, 1.0f, wisp));
                }
            }
            float alpha = t.a * u[4].x * feather;
            if (alpha <= 0.0f) discard_fragment();
            return Output{float4(t.rgb * alpha, alpha), dot(u[3].xyz, p)};
        }
        """
    }
}
#endif
