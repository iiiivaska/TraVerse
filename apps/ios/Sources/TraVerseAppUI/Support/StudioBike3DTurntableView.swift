import CoreGraphics
import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(UIKit)
import QuartzCore
import UIKit
#endif

@MainActor
public final class StudioBikeTurntableController: ObservableObject {
    @Published public private(set) var angleDeg: Double
    @Published public private(set) var activeProfile: BikeValhallaProfile
    @Published public private(set) var displayedFrame: CGImage?
    @Published public private(set) var displayedFrameProfile: BikeValhallaProfile?
    @Published public private(set) var manifest: GarageBikeManifest?
    @Published public private(set) var hasDraggedStage: Bool = false
    @Published public private(set) var profileTransitionScale: CGFloat = 1.0
    @Published public private(set) var frameRevealOpacity: CGFloat = 1.0

    private final class LoaderLease: @unchecked Sendable {
        private let lock = NSLock()
        private var loader: StudioBikeTurntableAssetLoader?
        private var isRetained: Bool = false

        var currentLoader: StudioBikeTurntableAssetLoader? {
            lock.withLock { isRetained ? loader : nil }
        }

        func attach(_ nextLoader: StudioBikeTurntableAssetLoader) {
            let previousToRelease: StudioBikeTurntableAssetLoader? = lock.withLock {
                if loader === nextLoader {
                    if !isRetained {
                        nextLoader.retain()
                        isRetained = true
                    }
                    return nil
                }
                let old = isRetained ? loader : nil
                loader = nextLoader
                nextLoader.retain()
                isRetained = true
                return old
            }
            previousToRelease?.release()
        }

        func releaseIfNeeded() {
            let loaderToRelease: StudioBikeTurntableAssetLoader? = lock.withLock {
                guard isRetained, let active = loader else { return nil }
                isRetained = false
                return active
            }
            loaderToRelease?.release()
        }
    }

    private let loaderLease = LoaderLease()
    private var assetLoader: StudioBikeTurntableAssetLoader? {
        loaderLease.currentLoader
    }
    private(set) var displayedFrameIndex: Int?
    private var consumedQuickServiceAnchor: GarageBikeAnchorKey?
    private var activeLoadTask: Task<Void, Never>?
    private var angularVelocityDegPerSec: Double = 0.0
    private var targetUnwrappedAngleDeg: Double?
    private var unwrappedCurrentAngleDeg: Double

    #if canImport(UIKit)
    private var displayLink: CADisplayLink?
    private var lastDisplayTimestamp: CFTimeInterval = 0
    #else
    private var fallbackMotionTask: Task<Void, Never>?
    #endif

    public init(
        initialProfile: BikeValhallaProfile = .lightGravel,
        initialAngleDeg: Double = GarageBikeTurntableMath.frameIndexToAngleDeg(
            GarageBikeTurntableMath.defaultHeroFrame,
            frameCount: GarageBikeTurntableMath.defaultFrameCount
        )
    ) {
        let normalized = GarageBikeTurntableMath.normalizeAngleDeg(initialAngleDeg)
        self.activeProfile = initialProfile
        self.angleDeg = normalized
        self.unwrappedCurrentAngleDeg = normalized
    }

    deinit {
        loaderLease.releaseIfNeeded()
    }

    public var frameCount: Int {
        manifest?.frameCount ?? GarageBikeTurntableMath.defaultFrameCount
    }

    public var heroFrame: Int {
        manifest?.defaultHeroFrame ?? GarageBikeTurntableMath.defaultHeroFrame
    }

    public var currentFrameIndex: Int {
        GarageBikeTurntableMath.angleToFrameIndex(angleDeg, frameCount: frameCount)
    }

    public var isAnimatingMotion: Bool {
        angularVelocityDegPerSec != 0.0 || targetUnwrappedAngleDeg != nil
    }

    public func attach(
        loader: StudioBikeTurntableAssetLoader,
        profile: BikeValhallaProfile,
        initialAngleDeg: Double? = nil
    ) {
        let replacingLoader = assetLoader !== loader
        if replacingLoader { detach() }
        loaderLease.attach(loader)

        if let initialAngleDeg, !hasDraggedStage, displayedFrame == nil {
            let norm = GarageBikeTurntableMath.normalizeAngleDeg(initialAngleDeg)
            angleDeg = norm
            unwrappedCurrentAngleDeg = norm
            let heroDeg = GarageBikeTurntableMath.frameIndexToAngleDeg(heroFrame, frameCount: frameCount)
            if abs(GarageBikeTurntableMath.shortestAngularDeltaDeg(from: norm, to: heroDeg)) > 1.0 {
                hasDraggedStage = true
            }
        }

        activeProfile = profile
        manifest = loader.currentManifestOrNull()
        let generation = loader.switchActiveProfile(profile)
        if replacingLoader || displayedFrameProfile != profile { clearDisplayedFrame() }
        syncFrameForCurrentAngle(profile: profile, generation: generation)
    }

    public func detach() {
        stopAllMotion()
        activeLoadTask?.cancel()
        activeLoadTask = nil
        loaderLease.releaseIfNeeded()
    }

    public func switchProfile(_ newProfile: BikeValhallaProfile, reduceMotion: Bool) {
        guard newProfile != activeProfile else { return }
        activeProfile = newProfile
        activeLoadTask?.cancel()
        activeLoadTask = nil

        clearDisplayedFrame()

        let generation = assetLoader?.switchActiveProfile(newProfile) ?? 0
        if !reduceMotion {
            profileTransitionScale = 0.97
            frameRevealOpacity = 0.0
            withAnimation(TvMotion.resolved(TvMotion.profileMorph, reduceMotion: false)) {
                profileTransitionScale = 1.0
            }
            withAnimation(TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: false)) {
                frameRevealOpacity = 1.0
            }
        } else {
            profileTransitionScale = 1.0
            frameRevealOpacity = 1.0
        }
        syncFrameForCurrentAngle(profile: newProfile, generation: generation)
    }

    public func handleTouchDown() {
        stopAllMotion()
    }

    public func handleDragChanged(
        deltaPt: Double,
        viewportWidthPt: Double,
        reduceMotion: Bool
    ) {
        stopAllMotion()
        if !hasDraggedStage {
            if reduceMotion {
                hasDraggedStage = true
            } else {
                withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: false)) {
                    hasDraggedStage = true
                }
            }
        }
        let nextAngle = GarageBikeTurntableMath.advanceAngleFromDrag(
            currentAngleDeg: angleDeg,
            dragDeltaPt: deltaPt,
            viewportWidthPt: viewportWidthPt
        )
        applyImmediateAngle(nextAngle)
    }

    public func handleDragEnded(
        velocityPtPerSec: Double,
        viewportWidthPt: Double,
        reduceMotion: Bool
    ) {
        guard !reduceMotion else {
            stopAllMotion()
            return
        }
        let vDeg = GarageBikeTurntableMath.computeInertiaVelocity(
            flingVelocityPtPerSec: velocityPtPerSec,
            viewportWidthPt: viewportWidthPt
        )
        guard vDeg != 0.0 else {
            stopAllMotion()
            return
        }
        targetUnwrappedAngleDeg = nil
        angularVelocityDegPerSec = vDeg
        startMotionLoopIfNeeded()
    }

    public func resetToHeroAngle(reduceMotion: Bool) {
        let target = GarageBikeTurntableMath.nearestHeroSnapTarget(
            currentAngleDeg: angleDeg,
            heroFrame: heroFrame,
            frameCount: frameCount
        )
        animateAngle(toUnwrappedDeg: target, reduceMotion: reduceMotion)
    }

    public func rotateByStep(degrees: Double, reduceMotion: Bool) {
        let target = GarageBikeTurntableMath.nearestTargetAngleDeg(
            currentAngleDeg: angleDeg,
            targetAngleDeg: angleDeg + degrees
        )
        if !hasDraggedStage {
            if reduceMotion {
                hasDraggedStage = true
            } else {
                withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: false)) {
                    hasDraggedStage = true
                }
            }
        }
        animateAngle(toUnwrappedDeg: target, reduceMotion: reduceMotion)
    }

    public func orientToPreferredAngle(for anchorKey: GarageBikeAnchorKey, reduceMotion: Bool) {
        let target = GarageBikeTurntableMath.nearestTargetAngleDeg(
            currentAngleDeg: angleDeg,
            targetAngleDeg: anchorKey.preferredViewingAngleDeg
        )
        guard abs(target - angleDeg) > 1.0 else { return }
        animateAngle(toUnwrappedDeg: target, reduceMotion: reduceMotion)
    }

    func adjustAccessibilityAngle(increment: Bool, reduceMotion: Bool) {
        let step = increment
            ? StudioBikeTurntableAccessibility.adjustableStepDeg
            : -StudioBikeTurntableAccessibility.adjustableStepDeg
        rotateByStep(degrees: step, reduceMotion: reduceMotion)
    }

    func resetQuickServiceGuard() {
        consumedQuickServiceAnchor = nil
    }

    @discardableResult
    func performQuickServiceIfArmed(
        for pin: ProjectedStudioWearPin,
        activeSelectedAnchor: GarageBikeAnchorKey?,
        action: (ProjectedStudioWearPin) -> Void
    ) -> Bool {
        guard activeSelectedAnchor == pin.anchorKey,
              consumedQuickServiceAnchor != pin.anchorKey else {
            return false
        }
        consumedQuickServiceAnchor = pin.anchorKey
        action(pin)
        return true
    }

    public func animateAngle(toUnwrappedDeg target: Double, reduceMotion: Bool) {
        guard target.isFinite else { return }
        if reduceMotion {
            stopAllMotion()
            applyImmediateAngle(GarageBikeTurntableMath.normalizeAngleDeg(target))
            return
        }
        angularVelocityDegPerSec = 0.0
        unwrappedCurrentAngleDeg = angleDeg
        targetUnwrappedAngleDeg = target
        startMotionLoopIfNeeded()
    }

    private func applyImmediateAngle(_ normalizedAngle: Double) {
        let prevFrame = currentFrameIndex
        angleDeg = normalizedAngle
        unwrappedCurrentAngleDeg = normalizedAngle
        let nextFrame = currentFrameIndex
        if nextFrame != prevFrame || displayedFrame == nil {
            let gen = assetLoader?.currentProfileGeneration() ?? 0
            syncFrameForCurrentAngle(profile: activeProfile, generation: gen)
        }
    }

    private func clearDisplayedFrame() {
        displayedFrameIndex = nil
        displayedFrameProfile = nil
        displayedFrame = nil
    }

    private func display(_ frame: StudioBikeDecodedFrame, profile: BikeValhallaProfile, index: Int) {
        displayedFrameIndex = index
        displayedFrameProfile = profile
        displayedFrame = frame.cgImage
    }

    func displayedPins(
        profile: BikeValhallaProfile,
        wearInputs: [StudioBikeWearInput],
        selectedAnchorKey: GarageBikeAnchorKey?,
        contentRect: TurntableContentRect
    ) -> [ProjectedStudioWearPin] {
        guard displayedFrame != nil, displayedFrameProfile == profile, let displayedFrameIndex else { return [] }
        return StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: profile,
            frameIndex: displayedFrameIndex,
            wearInputs: wearInputs,
            selectedAnchorKey: selectedAnchorKey,
            contentRect: contentRect
        )
    }

    private func syncFrameForCurrentAngle(profile: BikeValhallaProfile, generation: UInt64) {
        guard let loader = assetLoader else { return }
        let idx = currentFrameIndex
        let count = frameCount

        if let cached = loader.getCachedFrame(profile: profile, frameIndex: idx, frameCount: count) {
            display(cached, profile: profile, index: idx)
        }

        activeLoadTask?.cancel()
        activeLoadTask = Task { @MainActor [weak self] in
            guard let self else { return }
            if self.manifest == nil {
                if let loadedManifest = await loader.loadManifest() {
                    if !Task.isCancelled {
                        self.manifest = loadedManifest
                    }
                }
            }
            guard !Task.isCancelled, self.activeProfile == profile else { return }
            let activeCount = self.frameCount
            let targetIdx = self.currentFrameIndex

            var requestGeneration = generation
            while self.displayedFrameIndex != targetIdx || self.displayedFrameProfile != profile {
                let loaded = await loader.loadFrame(
                    profile: profile,
                    frameIndex: targetIdx,
                    frameCount: activeCount,
                    expectedGeneration: requestGeneration
                )
                guard !Task.isCancelled, self.activeProfile == profile, self.currentFrameIndex == targetIdx,
                      let current = loader.visibleFrameGeneration(for: profile, since: requestGeneration) else { return }
                if current != requestGeneration {
                    requestGeneration = current
                    continue
                }
                guard let loaded else { return }
                self.display(loaded, profile: profile, index: targetIdx)
                break
            }

            // After a memory warning, restore only the visible frame.
            guard !Task.isCancelled, requestGeneration == generation else { return }
            await loader.prefetchWindow(
                profile: profile,
                centerFrameIndex: targetIdx,
                frameCount: activeCount,
                radius: StudioBikeTurntableAssetLoader.defaultPrefetchRadius,
                expectedGeneration: generation
            )
        }
    }

    fileprivate func tickMotion(dtSec: Double) {
        let clampedDt = min(max(dtSec, 0.0), 0.05)
        guard clampedDt > 0.0 else { return }

        if let target = targetUnwrappedAngleDeg {
            let remaining = target - unwrappedCurrentAngleDeg
            if abs(remaining) <= 0.6 {
                targetUnwrappedAngleDeg = nil
                stopAllMotion()
                applyImmediateAngle(GarageBikeTurntableMath.normalizeAngleDeg(target))
                return
            }
            let alpha = 1.0 - exp(-12.0 * clampedDt)
            unwrappedCurrentAngleDeg += remaining * alpha
            let normalized = GarageBikeTurntableMath.normalizeAngleDeg(unwrappedCurrentAngleDeg)
            let prevFrame = currentFrameIndex
            angleDeg = normalized
            if currentFrameIndex != prevFrame || displayedFrame == nil {
                let gen = assetLoader?.currentProfileGeneration() ?? 0
                syncFrameForCurrentAngle(profile: activeProfile, generation: gen)
            }
            return
        }

        if angularVelocityDegPerSec != 0.0 {
            let (nextAngle, nextVelocity) = GarageBikeTurntableMath.stepInertia(
                angleDeg: angleDeg,
                angularVelocityDegPerSec: angularVelocityDegPerSec,
                dtSec: clampedDt
            )
            angularVelocityDegPerSec = nextVelocity
            applyImmediateAngle(nextAngle)
            if nextVelocity == 0.0 {
                stopAllMotion()
            }
            return
        }

        stopAllMotion()
    }

    private func startMotionLoopIfNeeded() {
        #if canImport(UIKit)
        guard displayLink == nil else { return }
        lastDisplayTimestamp = 0
        let proxy = DisplayLinkProxy(controller: self)
        let link = CADisplayLink(target: proxy, selector: #selector(DisplayLinkProxy.step(_:)))
        link.add(to: .main, forMode: .common)
        displayLink = link
        #else
        guard fallbackMotionTask == nil else { return }
        fallbackMotionTask = Task { @MainActor [weak self] in
            while !Task.isCancelled, let self, self.isAnimatingMotion {
                try? await Task.sleep(nanoseconds: 16_666_667)
                guard !Task.isCancelled else { break }
                self.tickMotion(dtSec: 1.0 / 60.0)
            }
            self?.fallbackMotionTask = nil
        }
        #endif
    }

    public func stopAllMotion() {
        angularVelocityDegPerSec = 0.0
        targetUnwrappedAngleDeg = nil
        #if canImport(UIKit)
        displayLink?.invalidate()
        displayLink = nil
        lastDisplayTimestamp = 0
        #else
        fallbackMotionTask?.cancel()
        fallbackMotionTask = nil
        #endif
    }

    #if canImport(UIKit)
    fileprivate func handleDisplayLinkTick(_ link: CADisplayLink) {
        if lastDisplayTimestamp > 0 {
            let dt = link.timestamp - lastDisplayTimestamp
            tickMotion(dtSec: dt)
        }
        lastDisplayTimestamp = link.timestamp
    }
    #endif
}

#if canImport(UIKit)
private final class DisplayLinkProxy: NSObject {
    weak var controller: StudioBikeTurntableController?

    init(controller: StudioBikeTurntableController) {
        self.controller = controller
    }

    @MainActor
    @objc func step(_ link: CADisplayLink) {
        guard let controller else {
            link.invalidate()
            return
        }
        controller.handleDisplayLinkTick(link)
    }
}
#endif

public struct StudioBike3DTurntableView: View {
    fileprivate final class Payload {
        let bikeName: String
        let profile: BikeValhallaProfile
        let wearInputs: [StudioBikeWearInput]
        let selectedAnchorKey: GarageBikeAnchorKey?
        let initialAngleDeg: Double?
        let reduceMotionOverride: Bool?
        let assetLoader: StudioBikeTurntableAssetLoader
        let onSelectedAnchorChanged: ((GarageBikeAnchorKey?) -> Void)?
        let onWearPinTapped: ((GarageBikeAnchorKey) -> Void)?
        let onQuickServicePin: ((ProjectedStudioWearPin) -> Void)?

        init(
            bikeName: String,
            profile: BikeValhallaProfile,
            wearInputs: [StudioBikeWearInput],
            selectedAnchorKey: GarageBikeAnchorKey?,
            initialAngleDeg: Double?,
            reduceMotionOverride: Bool?,
            assetLoader: StudioBikeTurntableAssetLoader,
            onSelectedAnchorChanged: ((GarageBikeAnchorKey?) -> Void)?,
            onWearPinTapped: ((GarageBikeAnchorKey) -> Void)?,
            onQuickServicePin: ((ProjectedStudioWearPin) -> Void)?
        ) {
            self.bikeName = bikeName
            self.profile = profile
            self.wearInputs = wearInputs
            self.selectedAnchorKey = selectedAnchorKey
            self.initialAngleDeg = initialAngleDeg
            self.reduceMotionOverride = reduceMotionOverride
            self.assetLoader = assetLoader
            self.onSelectedAnchorChanged = onSelectedAnchorChanged
            self.onWearPinTapped = onWearPinTapped
            self.onQuickServicePin = onQuickServicePin
        }
    }

    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @StateObject private var controller = StudioBikeTurntableController()
    @State private var internalSelectedAnchor: GarageBikeAnchorKey?
    @State private var stageSize: CGSize = .zero

    private let payload: Payload

    public init(
        bikeName: String,
        profile: BikeValhallaProfile,
        wearInputs: [StudioBikeWearInput],
        selectedAnchorKey: GarageBikeAnchorKey? = nil,
        initialAngleDeg: Double? = nil,
        reduceMotionOverride: Bool? = nil,
        assetLoader: StudioBikeTurntableAssetLoader = .shared,
        onSelectedAnchorChanged: ((GarageBikeAnchorKey?) -> Void)? = nil,
        onWearPinTapped: ((GarageBikeAnchorKey) -> Void)? = nil,
        onQuickServicePin: ((ProjectedStudioWearPin) -> Void)? = nil
    ) {
        self.payload = Payload(
            bikeName: bikeName,
            profile: profile,
            wearInputs: wearInputs,
            selectedAnchorKey: selectedAnchorKey,
            initialAngleDeg: initialAngleDeg,
            reduceMotionOverride: reduceMotionOverride,
            assetLoader: assetLoader,
            onSelectedAnchorChanged: onSelectedAnchorChanged,
            onWearPinTapped: onWearPinTapped,
            onQuickServicePin: onQuickServicePin
        )
    }

    private var effectiveReduceMotion: Bool {
        payload.reduceMotionOverride ?? systemReduceMotion
    }

    private var activeSelectedAnchor: GarageBikeAnchorKey? {
        payload.onSelectedAnchorChanged != nil ? payload.selectedAnchorKey : internalSelectedAnchor
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let slotShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let contentRect = StudioBikeTurntableProjection.computeContentRect(
            stageWidthPt: Double(stageSize.width),
            stageHeightPt: Double(stageSize.height),
            frameWidth: controller.manifest?.width ?? 800,
            frameHeight: controller.manifest?.height ?? 480
        )
        let visibleFrame = controller.displayedFrameProfile == payload.profile ? controller.displayedFrame : nil
        let visiblePins = controller.displayedPins(
            profile: payload.profile,
            wearInputs: payload.wearInputs,
            selectedAnchorKey: activeSelectedAnchor,
            contentRect: contentRect
        )
        let expandedPin = visiblePins.first(where: { $0.presentation.showExpandedPill })
        let hasCriticalHalo = visiblePins.contains(where: { $0.presentation.showSoftHalo })
        let shouldPulse = hasCriticalHalo && !effectiveReduceMotion

        ZStack(alignment: .topTrailing) {
            TimelineView(.animation(paused: !shouldPulse)) { timeline in
                StudioTurntableStageCanvasView(
                    cgImage: visibleFrame,
                    contentRect: contentRect,
                    visiblePins: visiblePins,
                    haloPulseProgress: StudioBikeHalo.progress(at: timeline.date, isPulsing: shouldPulse),
                    frameOpacity: visibleFrame != nil ? controller.frameRevealOpacity : 0.0,
                    scale: controller.profileTransitionScale
                )
            }

            StudioTurntableInteractiveLayer(
                controller: controller,
                bikeName: payload.bikeName,
                displayedIndex: visibleFrame == nil ? nil : controller.displayedFrameIndex,
                visiblePins: visiblePins,
                activeSelectedAnchor: activeSelectedAnchor,
                minHitRadiusPt: Double(theme.metrics.touchMin) * 0.5,
                reduceMotion: effectiveReduceMotion,
                onStageSizeChanged: { newSize in
                    if stageSize != newSize {
                        stageSize = newSize
                    }
                },
                onSelectAnchor: { next in
                    updateSelectedAnchor(next)
                },
                onWearPinTapped: payload.onWearPinTapped
            )

            if let expandedPin {
                ClampedStudioPillLayout(
                    anchorXPt: expandedPin.projected.x,
                    anchorYPt: expandedPin.projected.y,
                    dotClearancePt: Double(theme.metrics.spacingSm),
                    edgePaddingPt: Double(theme.metrics.spacingSm)
                ) {
                    StudioExpandedWearPillView(
                        pin: expandedPin,
                        onQuickService: payload.onQuickServicePin.map { handler in
                            {
                                let fired = controller.performQuickServiceIfArmed(
                                    for: expandedPin,
                                    activeSelectedAnchor: activeSelectedAnchor
                                ) { servicedPin in
                                    TvHaptics.trigger(.selection)
                                    handler(servicedPin)
                                }
                                if fired {
                                    updateSelectedAnchor(nil)
                                }
                            }
                        }
                    )
                }
            }

            StudioRotateAffordanceButton(
                showDegreeHint: !controller.hasDraggedStage,
                onRotateStep: {
                    TvHaptics.trigger(.selection)
                    updateSelectedAnchor(nil)
                    controller.rotateByStep(degrees: 90.0, reduceMotion: effectiveReduceMotion)
                }
            )
        }
        .frame(maxWidth: .infinity, minHeight: sizing.bikeShowcaseHeight, maxHeight: sizing.bikeShowcaseHeight)
        .clipShape(slotShape)
        .background(theme.colors.surfaceCard, in: slotShape)
        .overlay {
            if theme.isOpaqueSurfaceRequired {
                slotShape.strokeBorder(theme.colors.borderStrong, lineWidth: sizing.borderMedium)
            } else if theme.isDarkAppearance {
                slotShape.strokeBorder(theme.colors.borderSeparator, lineWidth: sizing.hairline)
            } else {
                slotShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline)
            }
        }
        .accessibilityElement(children: .contain)
        .onAppear {
            let resolvedInitialAngle: Double? = payload.initialAngleDeg
                ?? payload.selectedAnchorKey?.preferredViewingAngleDeg
            controller.attach(
                loader: payload.assetLoader,
                profile: payload.profile,
                initialAngleDeg: resolvedInitialAngle
            )
        }
        .onDisappear {
            controller.detach()
        }
        .onChange(of: payload.profile) { nextProfile in
            controller.switchProfile(nextProfile, reduceMotion: effectiveReduceMotion)
        }
        .onChange(of: payload.selectedAnchorKey) { nextAnchor in
            if let nextAnchor {
                controller.orientToPreferredAngle(for: nextAnchor, reduceMotion: effectiveReduceMotion)
            }
        }
        .onChange(of: activeSelectedAnchor) { _ in
            controller.resetQuickServiceGuard()
        }
        .onChange(of: effectiveReduceMotion) { nextReduceMotion in
            if nextReduceMotion {
                controller.stopAllMotion()
            }
        }
    }

    private func updateSelectedAnchor(_ next: GarageBikeAnchorKey?) {
        if let callback = payload.onSelectedAnchorChanged {
            callback(next)
        } else {
            internalSelectedAnchor = next
        }
    }
}

enum StudioBikeHalo {
    static func progress(at date: Date, isPulsing: Bool) -> CGFloat {
        guard isPulsing else { return 0.45 }
        let phase = date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 4)
        return 0.5 - 0.5 * cos(phase * .pi / 2)
    }
}

private struct StudioTurntableStageCanvasView: View, Animatable {
    @Environment(\.tvTheme) private var theme

    let cgImage: CGImage?
    let contentRect: TurntableContentRect
    let visiblePins: [ProjectedStudioWearPin]
    let haloPulseProgress: CGFloat
    var frameOpacity: CGFloat
    let scale: CGFloat

    var animatableData: CGFloat {
        get { frameOpacity }
        set { frameOpacity = newValue }
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isDark = theme.isDarkAppearance
        let colors = theme.colors
        let dotRadius = theme.metrics.spacingSm * 0.5
        let ringStroke = sizing.borderStrong
        let haloMinRadius = theme.metrics.spacingSm + ringStroke
        let haloMaxRadius = theme.metrics.spacingLg

        Canvas { context, size in
            let w = size.width
            let h = size.height
            guard w > 1.0, h > 1.0 else { return }

            let fullRect = CGRect(origin: .zero, size: size)

            if isDark {
                let spotCenter = CGPoint(x: w * 0.50, y: h * 0.46)
                let spotRadius = max(w, h) * 0.58
                context.fill(
                    Path(fullRect),
                    with: .radialGradient(
                        Gradient(stops: [
                            .init(color: colors.inkPrimary.opacity(0.095), location: 0.0),
                            .init(color: colors.accentPrimary.opacity(0.035), location: 0.52),
                            .init(color: Color.clear, location: 1.0),
                        ]),
                        center: spotCenter,
                        startRadius: 0,
                        endRadius: spotRadius
                    )
                )
                context.fill(
                    Path(fullRect),
                    with: .linearGradient(
                        Gradient(stops: [
                            .init(color: Color.clear, location: 0.64),
                            .init(color: colors.inkPrimary.opacity(0.032), location: 0.83),
                            .init(color: Color.clear, location: 1.0),
                        ]),
                        startPoint: CGPoint(x: w * 0.50, y: 0),
                        endPoint: CGPoint(x: w * 0.50, y: h)
                    )
                )
            } else {
                context.fill(
                    Path(fullRect),
                    with: .linearGradient(
                        Gradient(stops: [
                            .init(color: colors.surfaceElevated.opacity(0.38), location: 0.0),
                            .init(color: Color.clear, location: 0.64),
                            .init(color: colors.surfaceSunken.opacity(0.28), location: 1.0),
                        ]),
                        startPoint: CGPoint(x: w * 0.50, y: 0),
                        endPoint: CGPoint(x: w * 0.50, y: h)
                    )
                )
                context.fill(
                    Path(fullRect),
                    with: .radialGradient(
                        Gradient(colors: [
                            colors.surfaceCard.opacity(0.65),
                            Color.clear,
                        ]),
                        center: CGPoint(x: w * 0.50, y: h * 0.36),
                        startRadius: 0,
                        endRadius: max(w, h) * 0.52
                    )
                )

                if contentRect.width > 1.0, contentRect.height > 1.0 {
                    let shadowCenter = CGPoint(
                        x: w * 0.50,
                        y: CGFloat(contentRect.offsetY + contentRect.height * 0.815)
                    )
                    var floorCtx = context
                    floorCtx.translateBy(x: shadowCenter.x, y: shadowCenter.y)
                    floorCtx.scaleBy(x: 1.0, y: 0.16)
                    let radius = CGFloat(contentRect.width) * 0.36
                    let localRect = CGRect(x: -radius, y: -radius, width: radius * 2.0, height: radius * 2.0)
                    floorCtx.fill(
                        Path(localRect),
                        with: .radialGradient(
                            Gradient(colors: [colors.inkPrimary.opacity(0.055), Color.clear]),
                            center: .zero,
                            startRadius: 0,
                            endRadius: radius
                        )
                    )
                }
            }

            if let cgImage, contentRect.width > 1.0, contentRect.height > 1.0 {
                var imgCtx = context
                imgCtx.opacity = Double(min(max(frameOpacity, 0.0), 1.0))
                let resolvedImage = imgCtx.resolve(Image(decorative: cgImage, scale: 1.0))
                imgCtx.draw(resolvedImage, in: contentRect.cgRect)
            }

            // Crisp high-contrast outer ring (white in Light & Dark) guarantees 100% legibility even over Corsa-red frames.
            let outerRingColor = isDark ? colors.surfaceInversePill : colors.surfaceCard
            let shadowBackdropColor = colors.surfaceScrim.opacity(isDark ? 0.36 : 0.20)

            for pin in visiblePins {
                let center = CGPoint(x: pin.projected.x, y: pin.projected.y)
                let dotColor = GarageWearHighlightPolicy.studioWearPinColor(pin.presentation.visibility, colors: colors)

                if pin.presentation.showSoftHalo {
                    let haloRadius = haloMinRadius + (haloMaxRadius - haloMinRadius) * haloPulseProgress
                    let haloAlpha = Double(0.32 - 0.16 * haloPulseProgress)
                    let haloRect = CGRect(
                        x: center.x - haloRadius,
                        y: center.y - haloRadius,
                        width: haloRadius * 2.0,
                        height: haloRadius * 2.0
                    )
                    context.fill(
                        Path(ellipseIn: haloRect),
                        with: .radialGradient(
                            Gradient(colors: [dotColor.opacity(haloAlpha), dotColor.opacity(0.0)]),
                            center: center,
                            startRadius: dotRadius * 0.5,
                            endRadius: haloRadius
                        )
                    )
                }

                let outerShadowRadius = dotRadius + ringStroke * 1.15
                context.fill(
                    Path(ellipseIn: CGRect(
                        x: center.x - outerShadowRadius,
                        y: center.y - outerShadowRadius,
                        width: outerShadowRadius * 2.0,
                        height: outerShadowRadius * 2.0
                    )),
                    with: .color(shadowBackdropColor)
                )

                let ringRadius = dotRadius + ringStroke * 0.85
                context.fill(
                    Path(ellipseIn: CGRect(
                        x: center.x - ringRadius,
                        y: center.y - ringRadius,
                        width: ringRadius * 2.0,
                        height: ringRadius * 2.0
                    )),
                    with: .color(outerRingColor)
                )

                context.fill(
                    Path(ellipseIn: CGRect(
                        x: center.x - dotRadius,
                        y: center.y - dotRadius,
                        width: dotRadius * 2.0,
                        height: dotRadius * 2.0
                    )),
                    with: .color(dotColor)
                )

                if pin.presentation.showExpandedPill {
                    let focusRadius = ringRadius + ringStroke * 0.9
                    context.stroke(
                        Path(ellipseIn: CGRect(
                            x: center.x - focusRadius,
                            y: center.y - focusRadius,
                            width: focusRadius * 2.0,
                            height: focusRadius * 2.0
                        )),
                        with: .color(dotColor.opacity(0.65)),
                        lineWidth: ringStroke * 0.75
                    )
                }
            }
        }
        .scaleEffect(scale)
        .accessibilityHidden(true)
    }
}

private struct StudioExpandedWearPillView: View {
    @Environment(\.tvTheme) private var theme

    let pin: ProjectedStudioWearPin
    let onQuickService: (() -> Void)?

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isDark = theme.isDarkAppearance
        let isOpaque = theme.isOpaqueSurfaceRequired
        let colors = theme.colors
        let pillColor = GarageWearHighlightPolicy.studioWearPinColor(pin.presentation.visibility, colors: colors)
        let pillBg: Color = {
            if isOpaque { return colors.surfaceCard }
            return isDark ? colors.surfaceElevated.opacity(0.95) : colors.surfaceCard.opacity(0.97)
        }()
        let pillShape = Capsule(style: .continuous)
        let dotSize = theme.metrics.spacingXs + sizing.borderStrong

        HStack(spacing: sizing.compactGap) {
            Circle()
                .fill(pillColor)
                .frame(width: dotSize, height: dotSize)

            Text(pin.pillText)
                .accessibilityHidden(true)
                .tvTextStyle(theme.typography.captionMetric)
                .fontWeight(.semibold)
                .foregroundStyle(colors.inkPrimary)
                .lineLimit(1)

            if let actionTitle = pin.serviceActionLabelRu, let onQuickService {
                Button(action: onQuickService) {
                    Text(actionTitle)
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.bold)
                        .foregroundStyle(colors.accentPrimary)
                        .lineLimit(1)
                        .padding(.horizontal, theme.metrics.spacingSm)
                        .padding(.vertical, sizing.borderStrong)
                        .background(colors.accentPrimarySoft, in: pillShape)
                        .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(
                    StudioBikeTurntableAccessibility.quickServiceLabel(
                        actionTitle: actionTitle,
                        pinLabelRu: pin.labelRu
                    )
                )
                .accessibilityHint(StudioBikeTurntableAccessibility.quickServiceHintRu)
                .accessibilitySortPriority(StudioBikeTurntableAccessibility.SortPriority.quickService)
            }
        }
        .padding(.leading, theme.metrics.spacingMd)
        .padding(.trailing, (pin.serviceActionLabelRu != nil && onQuickService != nil) ? theme.metrics.spacingXs : theme.metrics.spacingMd)
        .frame(minHeight: theme.metrics.touchMin)
        .background(
            pillShape
                .fill(pillBg)
                .overlay(
                    pillShape.strokeBorder(
                        isOpaque ? colors.borderStrong : pillColor.opacity(0.45),
                        lineWidth: isOpaque ? sizing.borderMedium : sizing.hairline
                    )
                )
                .shadow(
                    color: (isDark || isOpaque) ? Color.clear : colors.inkPrimary.opacity(0.09),
                    radius: theme.metrics.spacingSm,
                    x: 0,
                    y: sizing.borderStrong
                )
                .padding(.vertical, sizing.compactGap)
        )
    }
}

private struct ClampedStudioPillLayout: Layout {
    let anchorXPt: Double
    let anchorYPt: Double
    let dotClearancePt: Double
    let edgePaddingPt: Double

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        CGSize(
            width: proposal.width ?? 0,
            height: proposal.height ?? 0
        )
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let first = subviews.first, bounds.width > 0, bounds.height > 0 else { return }
        let maxPillWidth = max(0, bounds.width - CGFloat(edgePaddingPt) * 2.0)
        let measured = first.sizeThatFits(ProposedViewSize(width: maxPillWidth, height: nil))
        let origin = StudioBikeTurntableProjection.computeClampedPillOrigin(
            anchorXPt: anchorXPt,
            anchorYPt: anchorYPt,
            pillWidthPt: Double(measured.width),
            pillHeightPt: Double(measured.height),
            stageWidthPt: Double(bounds.width),
            stageHeightPt: Double(bounds.height),
            dotClearancePt: dotClearancePt,
            edgePaddingPt: edgePaddingPt
        )
        first.place(
            at: CGPoint(x: bounds.minX + CGFloat(origin.xPt), y: bounds.minY + CGFloat(origin.yPt)),
            anchor: .topLeading,
            proposal: ProposedViewSize(width: measured.width, height: measured.height)
        )
    }
}

private struct StudioRotateAffordanceButton: View {
    @Environment(\.tvTheme) private var theme

    let showDegreeHint: Bool
    let onRotateStep: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isOpaque = theme.isOpaqueSurfaceRequired
        let colors = theme.colors

        Button(action: onRotateStep) {
            HStack(spacing: sizing.borderStrong * 2) {
                TvIconView(.rotate3d, size: theme.metrics.spacingLg, color: isOpaque ? colors.inkPrimary : colors.inkTertiary, weight: .medium)
                if showDegreeHint {
                    Text("360°")
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.medium)
                        .foregroundStyle(isOpaque ? colors.inkPrimary : colors.inkTertiary)
                        .transition(.opacity)
                }
            }
            .padding(.horizontal, showDegreeHint ? theme.metrics.spacingSm : theme.metrics.spacingXs)
            .padding(.vertical, theme.metrics.spacingXs)
            .background {
                if showDegreeHint || isOpaque {
                    Capsule(style: .continuous)
                        .fill(isOpaque ? colors.surfaceElevated : colors.surfaceSunken.opacity(theme.isDarkAppearance ? 0.78 : 0.72))
                        .overlay(
                            Capsule(style: .continuous)
                                .strokeBorder(
                                    isOpaque ? colors.borderStrong : colors.borderSubtle,
                                    lineWidth: isOpaque ? sizing.borderMedium : sizing.hairline
                                )
                        )
                }
            }
            .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin, alignment: .topTrailing)
            .contentShape(Rectangle())
            .opacity(isOpaque ? 1.0 : (showDegreeHint ? 0.86 : 0.68))
        }
        .buttonStyle(.plain)
        .padding(.top, theme.metrics.spacingSm)
        .padding(.trailing, theme.metrics.spacingSm)
        .accessibilityLabel(StudioBikeTurntableAccessibility.rotateStepButtonLabelRu)
        .accessibilitySortPriority(StudioBikeTurntableAccessibility.SortPriority.rotateStep)
    }
}

private struct StudioTurntableInteractiveLayer: View {
    let controller: StudioBikeTurntableController
    let bikeName: String
    let displayedIndex: Int?
    let visiblePins: [ProjectedStudioWearPin]
    let activeSelectedAnchor: GarageBikeAnchorKey?
    let minHitRadiusPt: Double
    let reduceMotion: Bool
    let onStageSizeChanged: (CGSize) -> Void
    let onSelectAnchor: (GarageBikeAnchorKey?) -> Void
    let onWearPinTapped: ((GarageBikeAnchorKey) -> Void)?

    var body: some View {
        GeometryReader { geometry in
            let size = geometry.size
            Color.clear
                .onAppear {
                    onStageSizeChanged(size)
                }
                .onChange(of: size) { nextSize in
                    onStageSizeChanged(nextSize)
                }
                .overlay {
                    #if canImport(UIKit)
                    StudioTurntableUIKitGestureOverlay(
                        onTouchDown: {
                            controller.handleTouchDown()
                        },
                        onDragStart: {
                            controller.handleTouchDown()
                            if activeSelectedAnchor != nil {
                                onSelectAnchor(nil)
                            }
                        },
                        onDragDelta: { deltaX, width in
                            controller.handleDragChanged(
                                deltaPt: Double(deltaX),
                                viewportWidthPt: Double(max(width, 1.0)),
                                reduceMotion: reduceMotion
                            )
                        },
                        onDragEnd: { velocityX, width in
                            controller.handleDragEnded(
                                velocityPtPerSec: Double(velocityX),
                                viewportWidthPt: Double(max(width, 1.0)),
                                reduceMotion: reduceMotion
                            )
                        },
                        onSingleTap: { point in
                            handleSingleTap(at: point)
                        },
                        onDoubleTap: { point in
                            handleDoubleTap(at: point)
                        }
                    )
                    #else
                    StudioTurntableMacFallbackGestureView(
                        stageWidth: max(size.width, 1.0),
                        controller: controller,
                        reduceMotion: reduceMotion,
                        onClearSelection: {
                            if activeSelectedAnchor != nil {
                                onSelectAnchor(nil)
                            }
                        },
                        onSingleTap: { point in
                            handleSingleTap(at: point)
                        },
                        onDoubleTap: { point in
                            handleDoubleTap(at: point)
                        }
                    )
                    #endif
                }
                .accessibilityRepresentation {
                    ZStack {
                        Color.clear
                            .accessibilityElement(children: .ignore)
                            .accessibilityLabel(
                                Text(verbatim: StudioBikeTurntableAccessibility.stageLabel(bikeName: bikeName))
                            )
                            .accessibilityValue(
                                Text(
                                    verbatim: StudioBikeTurntableAccessibility.angleValue(
                                        displayedFrameIndex: displayedIndex,
                                        frameCount: controller.frameCount
                                    )
                                )
                            )
                            .accessibilityHint(StudioBikeTurntableAccessibility.stageHintRu)
                            .accessibilityAdjustableAction { direction in
                                let increment: Bool
                                switch direction {
                                case .increment: increment = true
                                case .decrement: increment = false
                                @unknown default: return
                                }
                                onSelectAnchor(nil)
                                controller.adjustAccessibilityAngle(increment: increment, reduceMotion: reduceMotion)
                            }
                            .accessibilityAction(
                                named: Text(verbatim: StudioBikeTurntableAccessibility.resetAngleActionLabelRu)
                            ) {
                                resetAngle()
                            }
                            .accessibilitySortPriority(StudioBikeTurntableAccessibility.SortPriority.stageAngle)

                        ForEach(visiblePins) { pin in
                            let isSelected = pin.anchorKey == activeSelectedAnchor
                            Button { selectPin(pin.anchorKey) } label: {
                                Text(verbatim: pin.labelRu)
                                    .frame(width: CGFloat(minHitRadiusPt * 2.0), height: CGFloat(minHitRadiusPt * 2.0))
                            }
                            .accessibilityValue(Text(verbatim: pin.remainingDetailRu))
                            .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                            .accessibilityHint(StudioBikeTurntableAccessibility.pinHint(isSelected: isSelected))
                            .accessibilitySortPriority(StudioBikeTurntableAccessibility.SortPriority.wearPin(for: pin.anchorKey))
                            .position(x: pin.projected.x, y: pin.projected.y)
                        }
                    }
                }
        }
    }

    private func handleSingleTap(at point: CGPoint) {
        if let hit = StudioBikeTurntableProjection.hitTestWearPins(
            tapX: Double(point.x),
            tapY: Double(point.y),
            pins: visiblePins,
            minHitRadiusPt: minHitRadiusPt
        ) {
            selectPin(hit)
        } else if activeSelectedAnchor != nil {
            onSelectAnchor(nil)
        }
    }

    private func selectPin(_ hit: GarageBikeAnchorKey) {
        TvHaptics.trigger(.selection)
        let next: GarageBikeAnchorKey? = hit == activeSelectedAnchor ? nil : hit
        if next != nil {
            controller.resetQuickServiceGuard()
        }
        onSelectAnchor(next)
        if let next {
            onWearPinTapped?(next)
        }
    }

    private func handleDoubleTap(at point: CGPoint) {
        let hit = StudioBikeTurntableProjection.hitTestWearPins(
            tapX: Double(point.x),
            tapY: Double(point.y),
            pins: visiblePins,
            minHitRadiusPt: minHitRadiusPt
        )
        guard hit == nil else { return }
        resetAngle()
    }

    private func resetAngle() {
        TvHaptics.trigger(.lightImpact)
        onSelectAnchor(nil)
        controller.resetToHeroAngle(reduceMotion: reduceMotion)
    }
}

#if canImport(UIKit)
private struct StudioTurntableUIKitGestureOverlay: UIViewRepresentable {
    let onTouchDown: () -> Void
    let onDragStart: () -> Void
    let onDragDelta: (_ deltaX: CGFloat, _ width: CGFloat) -> Void
    let onDragEnd: (_ velocityX: CGFloat, _ width: CGFloat) -> Void
    let onSingleTap: (CGPoint) -> Void
    let onDoubleTap: (CGPoint) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            onTouchDown: onTouchDown,
            onDragStart: onDragStart,
            onDragDelta: onDragDelta,
            onDragEnd: onDragEnd,
            onSingleTap: onSingleTap,
            onDoubleTap: onDoubleTap
        )
    }

    func makeUIView(context: Context) -> TouchPassthroughStageView {
        let view = TouchPassthroughStageView(frame: .zero)
        view.backgroundColor = .clear
        view.onTouchBegan = { [weak coordinator = context.coordinator] in
            coordinator?.onTouchDown()
        }

        let pan = UIPanGestureRecognizer(
            target: context.coordinator,
            action: #selector(Coordinator.handlePan(_:))
        )
        pan.delegate = context.coordinator
        pan.maximumNumberOfTouches = 1
        pan.cancelsTouchesInView = false
        view.addGestureRecognizer(pan)

        let doubleTap = UITapGestureRecognizer(
            target: context.coordinator,
            action: #selector(Coordinator.handleDoubleTap(_:))
        )
        doubleTap.numberOfTapsRequired = 2
        doubleTap.cancelsTouchesInView = false
        view.addGestureRecognizer(doubleTap)

        let singleTap = UITapGestureRecognizer(
            target: context.coordinator,
            action: #selector(Coordinator.handleSingleTap(_:))
        )
        singleTap.numberOfTapsRequired = 1
        singleTap.cancelsTouchesInView = false
        view.addGestureRecognizer(singleTap)

        return view
    }

    func updateUIView(_ uiView: TouchPassthroughStageView, context: Context) {
        context.coordinator.onTouchDown = onTouchDown
        context.coordinator.onDragStart = onDragStart
        context.coordinator.onDragDelta = onDragDelta
        context.coordinator.onDragEnd = onDragEnd
        context.coordinator.onSingleTap = onSingleTap
        context.coordinator.onDoubleTap = onDoubleTap
    }

    final class TouchPassthroughStageView: UIView {
        var onTouchBegan: (() -> Void)?

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            onTouchBegan?()
            super.touchesBegan(touches, with: event)
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var onTouchDown: () -> Void
        var onDragStart: () -> Void
        var onDragDelta: (_ deltaX: CGFloat, _ width: CGFloat) -> Void
        var onDragEnd: (_ velocityX: CGFloat, _ width: CGFloat) -> Void
        var onSingleTap: (CGPoint) -> Void
        var onDoubleTap: (CGPoint) -> Void
        private var lastTranslationX: CGFloat = 0

        init(
            onTouchDown: @escaping () -> Void,
            onDragStart: @escaping () -> Void,
            onDragDelta: @escaping (_ deltaX: CGFloat, _ width: CGFloat) -> Void,
            onDragEnd: @escaping (_ velocityX: CGFloat, _ width: CGFloat) -> Void,
            onSingleTap: @escaping (CGPoint) -> Void,
            onDoubleTap: @escaping (CGPoint) -> Void
        ) {
            self.onTouchDown = onTouchDown
            self.onDragStart = onDragStart
            self.onDragDelta = onDragDelta
            self.onDragEnd = onDragEnd
            self.onSingleTap = onSingleTap
            self.onDoubleTap = onDoubleTap
        }

        // INVARIANT: Claim predominantly horizontal drags for 1:1 360° spin (blocking horizontal pager/pop) while letting vertical drags pass untouched to ScrollView.
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer,
                  let view = pan.view else {
                return true
            }
            let velocity = pan.velocity(in: view)
            return abs(velocity.x) > abs(velocity.y) * 1.05
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            guard gestureRecognizer is UIPanGestureRecognizer else { return false }
            if let scrollPan = otherGestureRecognizer as? UIPanGestureRecognizer,
               let scrollView = scrollPan.view as? UIScrollView {
                // Only block horizontal pagers; never delay vertical Garage ScrollView.
                return scrollView.isPagingEnabled || scrollView.alwaysBounceHorizontal
            }
            if otherGestureRecognizer is UIScreenEdgePanGestureRecognizer {
                return true
            }
            return false
        }

        @objc func handlePan(_ pan: UIPanGestureRecognizer) {
            guard let view = pan.view else { return }
            let width = max(view.bounds.width, 1.0)
            switch pan.state {
            case .began:
                lastTranslationX = 0
                onDragStart()
                let currentX = pan.translation(in: view).x
                let delta = currentX - lastTranslationX
                lastTranslationX = currentX
                if delta != 0 {
                    onDragDelta(delta, width)
                }
            case .changed:
                let currentX = pan.translation(in: view).x
                let delta = currentX - lastTranslationX
                lastTranslationX = currentX
                if delta != 0 {
                    onDragDelta(delta, width)
                }
            case .ended, .cancelled, .failed:
                lastTranslationX = 0
                onDragEnd(pan.velocity(in: view).x, width)
            default:
                break
            }
        }

        @objc func handleSingleTap(_ tap: UITapGestureRecognizer) {
            guard tap.state == .ended, let view = tap.view else { return }
            onSingleTap(tap.location(in: view))
        }

        @objc func handleDoubleTap(_ tap: UITapGestureRecognizer) {
            guard tap.state == .ended, let view = tap.view else { return }
            onDoubleTap(tap.location(in: view))
        }
    }
}
#else
private struct StudioTurntableMacFallbackGestureView: View {
    private enum AxisLock {
        case undecided
        case horizontal
        case vertical
    }

    let stageWidth: CGFloat
    let controller: StudioBikeTurntableController
    let reduceMotion: Bool
    let onClearSelection: () -> Void
    let onSingleTap: (CGPoint) -> Void
    let onDoubleTap: (CGPoint) -> Void

    @State private var axisLock: AxisLock = .undecided
    @State private var lastTranslationX: CGFloat = 0

    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .simultaneousGesture(
                SpatialTapGesture(count: 2)
                    .onEnded { value in
                        onDoubleTap(value.location)
                    }
            )
            .simultaneousGesture(
                SpatialTapGesture(count: 1)
                    .onEnded { value in
                        onSingleTap(value.location)
                    }
            )
            .simultaneousGesture(
                DragGesture(minimumDistance: 6, coordinateSpace: .local)
                    .onChanged { value in
                        let dx = value.translation.width
                        let dy = value.translation.height
                        if axisLock == .undecided {
                            controller.handleTouchDown()
                            if abs(dx) > abs(dy) * 1.05 {
                                axisLock = .horizontal
                                lastTranslationX = 0
                                onClearSelection()
                            } else {
                                axisLock = .vertical
                            }
                        }
                        guard axisLock == .horizontal else { return }
                        let delta = dx - lastTranslationX
                        lastTranslationX = dx
                        controller.handleDragChanged(
                            deltaPt: Double(delta),
                            viewportWidthPt: Double(stageWidth),
                            reduceMotion: reduceMotion
                        )
                    }
                    .onEnded { value in
                        defer {
                            axisLock = .undecided
                            lastTranslationX = 0
                        }
                        guard axisLock == .horizontal else { return }
                        let predictedExtra = value.predictedEndTranslation.width - value.translation.width
                        controller.handleDragEnded(
                            velocityPtPerSec: Double(predictedExtra * 3.0),
                            viewportWidthPt: Double(stageWidth),
                            reduceMotion: reduceMotion
                        )
                    }
            )
    }
}
#endif
