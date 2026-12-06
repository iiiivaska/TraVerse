import Foundation
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SwiftUI)
import SwiftUI

public enum TvAccessibilitySupport {
    public static var isSystemReduceTransparencyEnabled: Bool {
        #if canImport(UIKit)
        return UIAccessibility.isReduceTransparencyEnabled
        #else
        return false
        #endif
    }
}

public enum TvSurfaceRole: Sendable, Equatable {
    case dock
    case card
    case floatingControl
}

public struct TvSurfaceGlassModifier: ViewModifier {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceTransparency) private var systemReduceTransparency

    private let role: TvSurfaceRole
    private let cornerRadius: TvDimension
    private let preference: TvSurfaceGlassPreference
    private let overrideReduceTransparency: Bool?

    public init(
        role: TvSurfaceRole = .dock,
        cornerRadius: TvDimension,
        preference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil
    ) {
        self.role = role
        self.cornerRadius = cornerRadius
        self.preference = preference
        self.overrideReduceTransparency = overrideReduceTransparency
    }

    private var effectiveReduceTransparency: Bool {
        overrideReduceTransparency ?? (systemReduceTransparency || TvAccessibilitySupport.isSystemReduceTransparencyEnabled)
    }

    private var recipe: TvGlassSurfaceRecipe {
        TvGlassSurfaceRecipe.resolve(
            themeMode: theme.mode,
            preference: preference,
            reduceTransparency: effectiveReduceTransparency
        )
    }

    private var opaqueBackgroundColor: Color {
        switch role {
        case .dock, .floatingControl:
            return theme.colors.surfaceDock
        case .card:
            return theme.colors.surfaceCard
        }
    }

    private var borderColor: Color {
        if recipe.requiresOpaqueBacking && theme.isOpaqueSurfaceRequired {
            return theme.colors.borderStrong
        }
        return theme.colors.borderSubtle
    }

    private var borderWidth: TvDimension {
        switch role {
        case .dock:
            return theme.isOpaqueSurfaceRequired
                ? theme.elevation.dock.sunlightBorderWidth
                : theme.elevation.cardSubtle.sunlightBorderWidth
        case .floatingControl:
            return theme.isOpaqueSurfaceRequired
                ? theme.elevation.floatingControl.sunlightBorderWidth
                : theme.elevation.cardSubtle.sunlightBorderWidth
        case .card:
            return theme.elevation.cardSubtle.sunlightBorderWidth
        }
    }

    private var elevationToken: TvElevationStyleToken {
        switch role {
        case .dock:
            return theme.elevation.dock
        case .floatingControl:
            return theme.elevation.floatingControl
        case .card:
            return theme.elevation.cardSubtle
        }
    }

    @ViewBuilder
    public func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        styledSurface(content: content, shape: shape)
            .overlay(
                shape.strokeBorder(borderColor, lineWidth: borderWidth)
            )
            .shadow(
                color: elevationToken.shadowColor.color.opacity(elevationToken.opacity),
                radius: elevationToken.blurRadius,
                x: elevationToken.offsetX,
                y: elevationToken.offsetY
            )
    }

    @ViewBuilder
    private func styledSurface(content: Content, shape: RoundedRectangle) -> some View {
        switch recipe.resolvedMode {
        case .opaqueFallback:
            content.background(opaqueBackgroundColor, in: shape)
        case .ios26Glass:
            #if compiler(>=6.2)
            #if os(iOS)
            if #available(iOS 26.0, *) {
                content
                    .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
                    .glassEffect(.regular, in: shape)
            } else {
                content
                    .background(.ultraThinMaterial, in: shape)
                    .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
            }
            #elseif os(macOS)
            if #available(macOS 26.0, *) {
                content
                    .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
                    .glassEffect(.regular, in: shape)
            } else {
                content
                    .background(.ultraThinMaterial, in: shape)
                    .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
            }
            #else
            content
                .background(.ultraThinMaterial, in: shape)
                .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
            #endif
            #else
            content
                .background(.ultraThinMaterial, in: shape)
                .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
            #endif
        case .iosLegacyMaterial:
            content
                .background(.ultraThinMaterial, in: shape)
                .background(opaqueBackgroundColor.opacity(recipe.tintOpacity), in: shape)
        }
    }
}

public struct TvTextStyleModifier: ViewModifier {
    private let style: TvTextStyleToken

    public init(style: TvTextStyleToken) {
        self.style = style
    }

    @ViewBuilder
    public func body(content: Content) -> some View {
        let base = content
            .font(style.font)
            .lineSpacing(style.lineSpacing)
            .tracking(style.letterSpacing)
        if style.hudDynamicTypeMaxScale != nil {
            base.dynamicTypeSize(...DynamicTypeSize.accessibility1)
        } else {
            base
        }
    }
}

public extension View {
    func tvSurfaceGlass(
        role: TvSurfaceRole = .dock,
        cornerRadius: TvDimension,
        preference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil
    ) -> some View {
        modifier(
            TvSurfaceGlassModifier(
                role: role,
                cornerRadius: cornerRadius,
                preference: preference,
                overrideReduceTransparency: overrideReduceTransparency
            )
        )
    }

    func tvTextStyle(_ style: TvTextStyleToken) -> some View {
        modifier(TvTextStyleModifier(style: style))
    }
}
#endif
