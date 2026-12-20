#if canImport(SwiftUI)
import SwiftUI

public enum TvSheetDetent: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case peek
    case half
    case full

    public var id: String { rawValue }

    public var heightFraction: Double {
        switch self {
        case .peek: return 0.16
        case .half: return 0.46
        case .full: return 0.86
        }
    }

    public var nextExpanded: TvSheetDetent {
        switch self {
        case .peek: return .half
        case .half, .full: return .full
        }
    }

    public var nextCollapsed: TvSheetDetent {
        switch self {
        case .full: return .half
        case .half, .peek: return .peek
        }
    }
}

public enum TvMapDetentMetrics {
    public static let flingVelocityThresholdPtPerSec: Double = 420.0

    public static func height(
        for detent: TvSheetDetent,
        containerHeight: Double,
        peekMinHeight: Double
    ) -> Double {
        let safeContainer = max(containerHeight, peekMinHeight)
        let fullHeight = max(safeContainer * TvSheetDetent.full.heightFraction, peekMinHeight)
        let halfHeight = min(max(safeContainer * TvSheetDetent.half.heightFraction, peekMinHeight), fullHeight)
        let peekHeight = min(max(safeContainer * TvSheetDetent.peek.heightFraction, peekMinHeight), halfHeight)
        switch detent {
        case .peek: return peekHeight
        case .half: return halfHeight
        case .full: return fullHeight
        }
    }

    public static func bottomMapPadding(
        for detent: TvSheetDetent,
        containerHeight: Double,
        peekMinHeight: Double
    ) -> Double {
        // Above Half/Full detents cap map padding at Half so the map camera stays framed cleanly.
        let effectiveDetent: TvSheetDetent = detent == .full ? .half : detent
        return height(for: effectiveDetent, containerHeight: containerHeight, peekMinHeight: peekMinHeight)
    }

    public static func resolveNextDetent(
        current: TvSheetDetent,
        dragTranslationY: Double,
        velocityY: Double,
        containerHeight: Double,
        peekMinHeight: Double
    ) -> TvSheetDetent {
        if velocityY <= -flingVelocityThresholdPtPerSec {
            return current.nextExpanded
        }
        if velocityY >= flingVelocityThresholdPtPerSec {
            return current.nextCollapsed
        }
        let currentHeight = height(for: current, containerHeight: containerHeight, peekMinHeight: peekMinHeight)
        let projectedHeight = currentHeight - dragTranslationY
        let candidates = TvSheetDetent.allCases
        return candidates.min { lhs, rhs in
            let lDist = abs(height(for: lhs, containerHeight: containerHeight, peekMinHeight: peekMinHeight) - projectedHeight)
            let rDist = abs(height(for: rhs, containerHeight: containerHeight, peekMinHeight: peekMinHeight) - projectedHeight)
            return lDist < rDist
        } ?? current
    }
}

public struct TvMapDetentSheet<Content: View>: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @Environment(\.accessibilityReduceTransparency) private var systemReduceTransparency

    @Binding private var detent: TvSheetDetent
    private let containerHeight: TvDimension
    private let surfacePreference: TvSurfaceGlassPreference
    private let overrideReduceMotion: Bool?
    private let overrideReduceTransparency: Bool?
    private let onMapBottomPaddingChange: ((TvDimension) -> Void)?
    private let content: (TvSheetDetent) -> Content

    @State private var dragTranslationY: TvDimension = 0

    public init(
        detent: Binding<TvSheetDetent>,
        containerHeight: TvDimension,
        surfacePreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceMotion: Bool? = nil,
        overrideReduceTransparency: Bool? = nil,
        onMapBottomPaddingChange: ((TvDimension) -> Void)? = nil,
        @ViewBuilder content: @escaping (TvSheetDetent) -> Content
    ) {
        self._detent = detent
        self.containerHeight = containerHeight
        self.surfacePreference = surfacePreference
        self.overrideReduceMotion = overrideReduceMotion
        self.overrideReduceTransparency = overrideReduceTransparency
        self.onMapBottomPaddingChange = onMapBottomPaddingChange
        self.content = content
    }

    private var isMotionReduced: Bool {
        overrideReduceMotion ?? systemReduceMotion
    }

    private var resolvedRecipe: TvGlassSurfaceRecipe {
        let effectiveReduce = overrideReduceTransparency ?? (systemReduceTransparency || TvAccessibilitySupport.isSystemReduceTransparencyEnabled)
        return TvGlassSurfaceRecipe.resolve(
            themeMode: theme.mode,
            preference: surfacePreference,
            reduceTransparency: effectiveReduce
        )
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let peekMin = Double(sizing.sheetPeekMinHeight)
        let container = Double(max(containerHeight, sizing.sheetPeekMinHeight))
        let baseHeight = TvMapDetentMetrics.height(for: detent, containerHeight: container, peekMinHeight: peekMin)
        let minHeight = TvMapDetentMetrics.height(for: .peek, containerHeight: container, peekMinHeight: peekMin)
        let maxHeight = TvMapDetentMetrics.height(for: .full, containerHeight: container, peekMinHeight: peekMin)
        let activeHeight = min(max(baseHeight - Double(dragTranslationY), minHeight), maxHeight)

        let shape = TvTopRoundedShape(radius: sizing.sheetCornerRadius)
        let recipe = resolvedRecipe
        let isOpaque = recipe.requiresOpaqueBacking
        let borderColor = isOpaque ? theme.colors.borderStrong : theme.colors.surfaceGlassStroke
        let borderWidth = isOpaque ? theme.elevation.dock.sunlightBorderWidth : sizing.hairline

        VStack(spacing: theme.metrics.spacingMd) {
            Capsule()
                .fill(theme.colors.inkPrimary.opacity(0.20))
                .frame(width: sizing.grabHandleWidth, height: sizing.grabHandleHeight)
                .padding(.top, theme.metrics.spacingSm)
                .accessibilityHidden(true)

            content(detent)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        .padding(.horizontal, theme.metrics.spacingLg)
        .padding(.bottom, theme.metrics.spacingLg)
        .frame(maxWidth: .infinity)
        .frame(height: TvDimension(activeHeight), alignment: .top)
        .background {
            sheetBackground(shape: shape, recipe: recipe)
        }
        .overlay(shape.strokeBorder(borderColor, lineWidth: borderWidth))
        .shadow(
            color: theme.elevation.dock.shadowColor.color.opacity(theme.elevation.dock.opacity),
            radius: theme.elevation.dock.blurRadius,
            x: theme.elevation.dock.offsetX,
            y: theme.elevation.dock.offsetY
        )
        .gesture(
            DragGesture(minimumDistance: 4)
                .onChanged { value in
                    dragTranslationY = value.translation.height
                }
                .onEnded { value in
                    let velocityY = Double(value.predictedEndTranslation.height - value.translation.height) * 4.0
                    let next = TvMapDetentMetrics.resolveNextDetent(
                        current: detent,
                        dragTranslationY: Double(value.translation.height),
                        velocityY: velocityY,
                        containerHeight: container,
                        peekMinHeight: peekMin
                    )
                    if next != detent {
                        TvHaptics.trigger(.lightImpact)
                    }
                    withAnimation(TvMotion.resolved(TvMotion.sheetDetent, reduceMotion: isMotionReduced)) {
                        detent = next
                        dragTranslationY = 0
                    }
                    let nextPadding = TvMapDetentMetrics.bottomMapPadding(
                        for: next,
                        containerHeight: container,
                        peekMinHeight: peekMin
                    )
                    onMapBottomPaddingChange?(TvDimension(nextPadding))
                }
        )
        .onAppear {
            let initialPadding = TvMapDetentMetrics.bottomMapPadding(
                for: detent,
                containerHeight: container,
                peekMinHeight: peekMin
            )
            onMapBottomPaddingChange?(TvDimension(initialPadding))
        }
        .onChange(of: detent) { newDetent in
            let updatedPadding = TvMapDetentMetrics.bottomMapPadding(
                for: newDetent,
                containerHeight: container,
                peekMinHeight: peekMin
            )
            onMapBottomPaddingChange?(TvDimension(updatedPadding))
        }
    }

    @ViewBuilder
    private func sheetBackground(shape: TvTopRoundedShape, recipe: TvGlassSurfaceRecipe) -> some View {
        switch recipe.resolvedMode {
        case .opaqueFallback:
            shape.fill(theme.colors.surfaceHudBase)
        case .ios26Glass:
            #if compiler(>=6.2)
            #if os(iOS)
            if #available(iOS 26.0, *) {
                shape
                    .fill(theme.colors.surfaceGlass)
                    .glassEffect(.regular, in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(theme.colors.surfaceGlass)
                }
            }
            #elseif os(macOS)
            if #available(macOS 26.0, *) {
                shape
                    .fill(theme.colors.surfaceGlass)
                    .glassEffect(.regular, in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(theme.colors.surfaceGlass)
                }
            }
            #else
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(theme.colors.surfaceGlass)
            }
            #endif
            #else
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(theme.colors.surfaceGlass)
            }
            #endif
        case .iosLegacyMaterial:
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(theme.colors.surfaceGlass)
            }
        }
    }
}
#endif
