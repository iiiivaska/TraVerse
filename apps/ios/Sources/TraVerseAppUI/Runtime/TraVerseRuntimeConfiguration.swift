import CryptoKit
import Foundation
import TraVerseAppCore

public struct TraVerseRuntimeConfiguration: Equatable, Sendable, CustomStringConvertible {
    public static let sentryEuDsnInfoKey = "TRAVERSE_SENTRY_EU_DSN"
    public static let regionPackCdnUrlInfoKey = RegionPackCatalogClient.cdnBaseURLEnvironmentKey
    public static let revenueCatApiKeyInfoKey = IosRevenueCatApiKeyPolicy.infoPlistKey
    public static let defaultProductionCdnUrlString = "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev"
    public static let defaultProductionPrivacyPolicyUrlString = "https://traverse-bike.pages.dev/privacy"
    public static let defaultProductionTermsOfUseUrlString = "https://traverse-bike.pages.dev/terms"

    public let regionPackCatalogBaseURL: URL?
    public let revenueCatApiKey: String?
    public let sentryEuDsn: String?
    public let privacyPolicyURL: URL
    public let termsOfUseURL: URL

    public init(
        regionPackCatalogBaseURL: URL?,
        revenueCatApiKey: String?,
        sentryEuDsn: String?,
        privacyPolicyURL: URL,
        termsOfUseURL: URL
    ) {
        self.regionPackCatalogBaseURL = regionPackCatalogBaseURL
        self.revenueCatApiKey = revenueCatApiKey
        self.sentryEuDsn = sentryEuDsn
        self.privacyPolicyURL = privacyPolicyURL
        self.termsOfUseURL = termsOfUseURL
    }

    public var description: String {
        let cdnState = regionPackCatalogBaseURL?.host ?? "unconfigured"
        let rcState = revenueCatApiKey == nil ? "unconfigured" : "[REDACTED_SECRET]"
        let sentryState = sentryEuDsn == nil ? "unconfigured" : "[REDACTED_SECRET]"
        return "TraVerseRuntimeConfiguration(cdnHost=\(cdnState), revenueCat=\(rcState), sentryEU=\(sentryState))"
    }

    public static func resolve(
        bundle: Bundle = .main,
        environment: [String: String] = ProcessInfo.processInfo.environment
    ) -> TraVerseRuntimeConfiguration {
        resolve(infoDictionary: bundle.infoDictionary, environment: environment)
    }

    public static func resolve(
        infoDictionary: [String: Any]?,
        environment: [String: String] = [:]
    ) -> TraVerseRuntimeConfiguration {
        let cdnURL = RegionPackCatalogClient.resolveConfiguredBaseURL(
            environment: environment,
            infoDictionary: infoDictionary,
            allowInsecureLoopbackForTesting: false
        )

        let rawRcEnv = environment[revenueCatApiKeyInfoKey]
        let rawRcInfo = infoDictionary?[revenueCatApiKeyInfoKey] as? String
        let rcKey = IosRevenueCatApiKeyPolicy.sanitizeOrNull(rawRcEnv)
            ?? IosRevenueCatApiKeyPolicy.sanitizeOrNull(rawRcInfo)

        let rawSentryEnv = environment[sentryEuDsnInfoKey]
        let rawSentryInfo = infoDictionary?[sentryEuDsnInfoKey] as? String
        let sentryDsn = sanitizeSentryEuDsn(rawSentryEnv) ?? sanitizeSentryEuDsn(rawSentryInfo)

        let rawPrivacy = (infoDictionary?[TraVerseLegalLinks.privacyPolicyInfoKey] as? String)
        let rawTerms = (infoDictionary?[TraVerseLegalLinks.termsOfUseInfoKey] as? String)
        let privacyURL = TraVerseLegalLinks.privacyPolicyURL(overrideRaw: rawPrivacy)
        let termsURL = TraVerseLegalLinks.termsOfUseURL(overrideRaw: rawTerms)

        return TraVerseRuntimeConfiguration(
            regionPackCatalogBaseURL: cdnURL,
            revenueCatApiKey: rcKey,
            sentryEuDsn: sentryDsn,
            privacyPolicyURL: privacyURL,
            termsOfUseURL: termsURL
        )
    }

    public static func sanitizeSentryEuDsn(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        // INVARIANT: ADR-006 EU residency — reject non-EU or malformed Sentry DSNs before initializing remote upload.
        guard ProductionFatalEnvelopeSink.parseEuEnvelopeEndpoint(trimmed) != nil else {
            return nil
        }
        return trimmed
    }
}

public enum TraVerseNativeCoreBundleLocator {
    public static let frameworkName = "TraVerseNativeCore.framework"
    public static let binaryName = "TraVerseNativeCore"
    public static let installName = "@rpath/\(frameworkName)/\(binaryName)"

    // INVARIANT: Apple ITMS-90171 & ADR-005 — App Store Connect rejects loose *.dylib in Frameworks/; load from TraVerseNativeCore.framework.
    public static func frameworkBinaryURL(in privateFrameworksURL: URL) -> URL {
        privateFrameworksURL
            .appendingPathComponent(frameworkName, isDirectory: true)
            .appendingPathComponent(binaryName, isDirectory: false)
    }
}

public struct TraVerseProductionRedactor: RedactorPort {
    private let secretLiterals: [String]

    public init(secretLiterals: [String] = []) {
        self.secretLiterals = secretLiterals.filter { !$0.isEmpty }
    }

    public func redactMessage(_ raw: String) -> String {
        var result = raw
        for secret in secretLiterals {
            result = result.replacingOccurrences(of: secret, with: "[REDACTED_SECRET]")
        }
        if let coordRegex = try? NSRegularExpression(pattern: #"-?\d{1,3}\.\d{3,}"#) {
            result = coordRegex.stringByReplacingMatches(
                in: result,
                range: NSRange(result.startIndex..., in: result),
                withTemplate: "[REDACTED_GEO]"
            )
        }
        if let pathRegex = try? NSRegularExpression(pattern: #"/(?:Users|var/mobile|private/var)/[^\s"']+"#) {
            result = pathRegex.stringByReplacingMatches(
                in: result,
                range: NSRange(result.startIndex..., in: result),
                withTemplate: "[REDACTED_PATH]"
            )
        }
        return result
            .replacingOccurrences(of: "hk.sqlite", with: "[REDACTED_HEALTHKIT_PHI]", options: .caseInsensitive)
            .replacingOccurrences(of: "TraVerseHealthKit", with: "[REDACTED_HEALTHKIT_PHI]", options: .caseInsensitive)
    }
}

public enum TraVerseTzDataExtractionError: Error, Equatable, Sendable {
    case truncatedArchive
    case invalidHeader
    case unsafeEntryPath(String)
}

public enum TraVerseTzDataExtractor {
    private static let blockSize = 512
    private static let markerFilename = ".tzdata-sha256"

    // INVARIANT: iOS lacks Foundation.Process; unpack POSIX ustar tzdata.tar in-process so Valhalla resolves timezones on-device.
    @discardableResult
    public static func extractIfNeeded(archiveURL: URL, destinationDirectoryURL: URL) throws -> Bool {
        let fm = FileManager.default
        let archiveData = try Data(contentsOf: archiveURL, options: .mappedIfSafe)
        let digest = SHA256.hash(data: archiveData).map { String(format: "%02x", $0) }.joined()
        let markerURL = destinationDirectoryURL.appendingPathComponent(markerFilename)
        if let existing = try? String(contentsOf: markerURL, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines),
           existing == digest,
           fm.fileExists(atPath: destinationDirectoryURL.appendingPathComponent("zone1970.tab").path) {
            return false
        }

        try fm.createDirectory(at: destinationDirectoryURL, withIntermediateDirectories: true)
        var destDir = destinationDirectoryURL
        var backupValues = URLResourceValues()
        backupValues.isExcludedFromBackup = true
        try? destDir.setResourceValues(backupValues)

        let canonicalDest = destinationDirectoryURL.resolvingSymlinksInPath().standardizedFileURL
        let bytes = [UInt8](archiveData)
        var offset = 0
        var pendingLongName: String?

        while offset + blockSize <= bytes.count {
            let header = bytes[offset..<(offset + blockSize)]
            if header.allSatisfy({ $0 == 0 }) {
                break
            }
            let typeFlag = bytes[offset + 156]
            let size = try parseOctal(bytes[(offset + 124)..<(offset + 136)])
            let dataStart = offset + blockSize
            let paddedSize = ((size + blockSize - 1) / blockSize) * blockSize
            guard dataStart + size <= bytes.count else {
                throw TraVerseTzDataExtractionError.truncatedArchive
            }

            if typeFlag == UInt8(ascii: "L") {
                let rawName = Data(bytes[dataStart..<(dataStart + size)])
                pendingLongName = String(decoding: rawName, as: UTF8.self).trimmingCharacters(in: CharacterSet(charactersIn: "\0"))
                offset = dataStart + paddedSize
                continue
            }

            let rawPath: String
            if let longName = pendingLongName {
                rawPath = longName
                pendingLongName = nil
            } else {
                let name = readNullTerminatedAscii(bytes[offset..<(offset + 100)])
                let prefix = readNullTerminatedAscii(bytes[(offset + 345)..<(offset + 500)])
                rawPath = prefix.isEmpty ? name : "\(prefix)/\(name)"
            }

            let sanitized = try sanitizeRelativePath(rawPath)
            if !sanitized.isEmpty {
                let targetURL = canonicalDest.appendingPathComponent(sanitized).standardizedFileURL
                guard targetURL.path == canonicalDest.path || targetURL.path.hasPrefix(canonicalDest.path + "/") else {
                    throw TraVerseTzDataExtractionError.unsafeEntryPath(rawPath)
                }

                if typeFlag == UInt8(ascii: "5") {
                    try fm.createDirectory(at: targetURL, withIntermediateDirectories: true)
                } else if typeFlag == 0 || typeFlag == UInt8(ascii: "0") {
                    try fm.createDirectory(at: targetURL.deletingLastPathComponent(), withIntermediateDirectories: true)
                    let fileData = Data(bytes[dataStart..<(dataStart + size)])
                    try fileData.write(to: targetURL, options: .atomic)
                }
            }

            offset = dataStart + paddedSize
        }

        try Data(digest.utf8).write(to: markerURL, options: .atomic)
        return true
    }

    private static func readNullTerminatedAscii(_ slice: ArraySlice<UInt8>) -> String {
        let prefix = slice.prefix(while: { $0 != 0 })
        return String(decoding: prefix, as: UTF8.self)
    }

    private static func parseOctal(_ slice: ArraySlice<UInt8>) throws -> Int {
        let text = readNullTerminatedAscii(slice).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return 0 }
        guard let value = Int(text, radix: 8), value >= 0 else {
            throw TraVerseTzDataExtractionError.invalidHeader
        }
        return value
    }

    private static func sanitizeRelativePath(_ raw: String) throws -> String {
        var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasPrefix("./") {
            trimmed.removeFirst(2)
        }
        if trimmed == "." || trimmed.isEmpty {
            return ""
        }
        if trimmed.hasPrefix("/") || trimmed.contains("\\") || trimmed.contains("\0") {
            throw TraVerseTzDataExtractionError.unsafeEntryPath(raw)
        }
        let segments = trimmed.split(separator: "/", omittingEmptySubsequences: true)
        for seg in segments {
            if seg == ".." || seg == "." {
                throw TraVerseTzDataExtractionError.unsafeEntryPath(raw)
            }
        }
        return segments.joined(separator: "/")
    }
}
