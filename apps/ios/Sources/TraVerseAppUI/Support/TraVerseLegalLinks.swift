import Foundation
import SwiftUI
import TraVerseDesignSystem

public enum TraVerseLegalLinks {
    public static let defaultPrivacyPolicyURLString = "https://traverse-bike.pages.dev/privacy"
    public static let defaultTermsOfUseURLString = "https://traverse-bike.pages.dev/terms"
    public static let privacyPolicyInfoKey = "TraVersePrivacyPolicyURL"
    public static let termsOfUseInfoKey = "TraVerseTermsOfUseURL"

    public static func privacyPolicyURL(overrideRaw: String? = nil, bundle: Bundle = .main) -> URL {
        let configured = overrideRaw ?? (bundle.object(forInfoDictionaryKey: privacyPolicyInfoKey) as? String)
        return resolveHttpsURL(configured, fallback: defaultPrivacyPolicyURLString)
    }

    public static func termsOfUseURL(overrideRaw: String? = nil, bundle: Bundle = .main) -> URL {
        let configured = overrideRaw ?? (bundle.object(forInfoDictionaryKey: termsOfUseInfoKey) as? String)
        return resolveHttpsURL(configured, fallback: defaultTermsOfUseURLString)
    }

    private static func resolveHttpsURL(_ raw: String?, fallback: String) -> URL {
        if let raw {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if let parsed = URL(string: trimmed),
               parsed.scheme?.lowercased() == "https",
               let host = parsed.host,
               !host.isEmpty {
                return parsed
            }
        }
        return URL(string: fallback)!
    }
}

struct TraVerseLegalLinksRow: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    let privacyPolicyURL: URL
    let termsOfUseURL: URL

    init(
        privacyPolicyURL: URL = TraVerseLegalLinks.privacyPolicyURL(),
        termsOfUseURL: URL = TraVerseLegalLinks.termsOfUseURL()
    ) {
        self.privacyPolicyURL = privacyPolicyURL
        self.termsOfUseURL = termsOfUseURL
    }

    var body: some View {
        let termsLink = Link("Условия (EULA)", destination: termsOfUseURL)
            .tvTextStyle(theme.typography.bodyCaption)
            .foregroundStyle(theme.colors.accentCorridor)
            .frame(minHeight: theme.metrics.touchMin)
            .accessibilityHint(termsOfUseURL.absoluteString)

        let privacyLink = Link("Политика приватности", destination: privacyPolicyURL)
            .tvTextStyle(theme.typography.bodyCaption)
            .foregroundStyle(theme.colors.accentCorridor)
            .frame(minHeight: theme.metrics.touchMin)
            .accessibilityHint(privacyPolicyURL.absoluteString)

        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .center, spacing: theme.metrics.spacingXs) {
                termsLink
                privacyLink
            }
            .frame(maxWidth: .infinity)
        } else {
            HStack(spacing: theme.metrics.spacingMd) {
                termsLink
                Text("·")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkMuted)
                    .accessibilityHidden(true)
                privacyLink
            }
            .frame(maxWidth: .infinity)
        }
    }
}
