import Foundation
import TraVerseAppCore
#if canImport(UserNotifications)
import UserNotifications
#endif

// INVARIANT: ADR-004 §3 & Gate 9 — Day-11 trial notification carries zero PII, zero GPS coordinates, zero H3, and zero HealthKit signals.
public struct ScheduledLocalTrialNotification: Equatable, Sendable {
    public let identifier: String
    public let triggerAtEpochMs: Int64
    public let title: String
    public let body: String
    public let manageSubscriptionsURL: String

    public init(
        identifier: String,
        triggerAtEpochMs: Int64,
        title: String,
        body: String,
        manageSubscriptionsURL: String = IosTrialReminderScheduler.appleSubscriptionsURL
    ) {
        self.identifier = identifier
        self.triggerAtEpochMs = triggerAtEpochMs
        self.title = title
        self.body = body
        self.manageSubscriptionsURL = manageSubscriptionsURL
    }
}

public protocol UserNotificationCenterPort: Sendable {
    func requestAuthorizationIfNeeded() async -> Bool
    func schedule(_ notification: ScheduledLocalTrialNotification) async throws
    func remove(identifiers: [String]) async
}

#if canImport(UserNotifications)
public final class SystemUserNotificationCenterPort: UserNotificationCenterPort, @unchecked Sendable {
    private let centerProvider: @Sendable () -> UNUserNotificationCenter

    public init(centerProvider: @escaping @Sendable () -> UNUserNotificationCenter = { .current() }) {
        self.centerProvider = centerProvider
    }

    public func requestAuthorizationIfNeeded() async -> Bool {
        let center = centerProvider()
        let settings = await center.notificationSettings()
        switch settings.authorizationStatus {
        case .authorized, .provisional, .ephemeral:
            return true
        case .notDetermined:
            return (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
        case .denied:
            return false
        @unknown default:
            return false
        }
    }

    public func schedule(_ notification: ScheduledLocalTrialNotification) async throws {
        let center = centerProvider()
        let content = UNMutableNotificationContent()
        content.title = notification.title
        content.body = notification.body
        content.sound = .default
        content.userInfo = ["manage_subscriptions_url": notification.manageSubscriptionsURL]

        let fireDate = Date(timeIntervalSince1970: Double(notification.triggerAtEpochMs) / 1000.0)
        let components = Calendar(identifier: .gregorian).dateComponents(
            [.year, .month, .day, .hour, .minute, .second],
            from: fireDate
        )
        let trigger = UNCalendarNotificationTrigger(dateMatching: components, repeats: false)
        let request = UNNotificationRequest(
            identifier: notification.identifier,
            content: content,
            trigger: trigger
        )
        try await center.add(request)
    }

    public func remove(identifiers: [String]) async {
        let center = centerProvider()
        center.removePendingNotificationRequests(withIdentifiers: identifiers)
        center.removeDeliveredNotifications(withIdentifiers: identifiers)
    }
}
#endif

public final class InMemoryUserNotificationCenterPort: UserNotificationCenterPort, @unchecked Sendable {
    private let lock = NSLock()
    public var authorizationGranted: Bool
    private var pending: [String: ScheduledLocalTrialNotification] = [:]
    private var cancelledIdentifiers: [String] = []

    public init(authorizationGranted: Bool = true) {
        self.authorizationGranted = authorizationGranted
    }

    public var scheduledNotifications: [ScheduledLocalTrialNotification] {
        lock.withLock { Array(pending.values) }
    }

    public var removedIdentifiers: [String] {
        lock.withLock { cancelledIdentifiers }
    }

    public func requestAuthorizationIfNeeded() async -> Bool {
        lock.withLock { authorizationGranted }
    }

    public func schedule(_ notification: ScheduledLocalTrialNotification) async throws {
        lock.withLock {
            pending[notification.identifier] = notification
        }
    }

    public func remove(identifiers: [String]) async {
        lock.withLock {
            for id in identifiers {
                pending.removeValue(forKey: id)
                cancelledIdentifiers.append(id)
            }
        }
    }
}

public final class IosTrialReminderScheduler: TrialReminderSchedulingPort, @unchecked Sendable {
    public static let reminderIdentifier = "com.traverse.billing.trial_day11_reminder"
    public static let appleSubscriptionsURL = "https://apps.apple.com/account/subscriptions"
    public static let defaultTitle = "3 дня до окончания пробного периода TraVerse Pro"

    private let center: UserNotificationCenterPort
    private let clock: @Sendable () -> Int64
    private let redactor: RedactorPort?

    public init(
        center: UserNotificationCenterPort,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000.0) },
        redactor: RedactorPort? = nil
    ) {
        self.center = center
        self.clock = clock
        self.redactor = redactor
    }

    @discardableResult
    public func scheduleDay11Reminder(triggerAtEpochMs: Int64, annualPriceDisplay: String? = nil) async -> Bool {
        let now = max(0, clock())
        guard triggerAtEpochMs > now else {
            await cancelTrialReminder()
            return false
        }
        guard await center.requestAuthorizationIfNeeded() else {
            return false
        }

        let sanitizedPrice = annualPriceDisplay?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .prefix(32)
            .description
            .nilIfEmpty
            .map(scrub)

        let notification = ScheduledLocalTrialNotification(
            identifier: Self.reminderIdentifier,
            triggerAtEpochMs: triggerAtEpochMs,
            title: scrub(Self.defaultTitle),
            body: scrub(Self.defaultBody(annualPriceDisplay: sanitizedPrice)),
            manageSubscriptionsURL: Self.appleSubscriptionsURL
        )
        await center.remove(identifiers: [Self.reminderIdentifier])
        do {
            try await center.schedule(notification)
            return true
        } catch {
            return false
        }
    }

    public func cancelTrialReminder() async {
        await center.remove(identifiers: [Self.reminderIdentifier])
    }

    public func syncWithEntitlement(
        accessState: BillingAccessState,
        trialReminderAtEpochMs: Int64?,
        annualPriceDisplay: String? = nil
    ) async {
        // INVARIANT: ADR-004 §3 — preserve Day-11 reminder even when a trial rider goes offline (.proOfflineGrace); cancel on conversion/cancellation.
        let isActiveTrial = accessState == .proTrial || accessState == .proOfflineGrace
        if isActiveTrial, let triggerAtEpochMs = trialReminderAtEpochMs {
            _ = await scheduleDay11Reminder(
                triggerAtEpochMs: triggerAtEpochMs,
                annualPriceDisplay: annualPriceDisplay
            )
        } else {
            await cancelTrialReminder()
        }
    }

    public static func defaultBody(annualPriceDisplay: String?) -> String {
        if let annualPriceDisplay, !annualPriceDisplay.isEmpty {
            return "Пробный период TraVerse Pro завершится через 3 дня (\(annualPriceDisplay)). Управляйте подпиской в настройках Apple ID."
        }
        return "Пробный период TraVerse Pro завершится через 3 дня. Управляйте подпиской в настройках Apple ID."
    }

    private func scrub(_ raw: String) -> String {
        redactor?.redactMessage(raw) ?? raw
    }
}

private extension String {
    var nilIfEmpty: String? {
        isEmpty ? nil : self
    }
}
