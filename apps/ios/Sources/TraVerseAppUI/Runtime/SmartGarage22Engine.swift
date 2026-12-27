import Foundation
import TraVerseAppCore

// MARK: - Smart Garage 2.2 Domain Models & Evaluators (1:1 Mirror of KMP domain-core v2.2)

public enum MaintenanceComponentPreset: String, CaseIterable, Codable, Identifiable, Sendable, Equatable, Hashable {
    case chain = "CHAIN"
    case brakePads = "BRAKE_PADS"
    case tires = "TIRES"
    case cassette = "CASSETTE"
    case tubelessSealant = "TUBELESS_SEALANT"
    case forkService = "FORK_SERVICE"
    case custom = "CUSTOM"

    public var id: String { rawValue }

    public var defaultTitleRu: String {
        switch self {
        case .chain: return "Цепь"
        case .brakePads: return "Колодки"
        case .tires: return "Покрышки"
        case .cassette: return "Кассета"
        case .tubelessSealant: return "Герметик"
        case .forkService: return "ТО вилки"
        case .custom: return "Свой"
        }
    }

    public var fullDefaultTitleRu: String {
        switch self {
        case .custom: return "Свой компонент"
        default: return defaultTitleRu
        }
    }

    public var actionVerbRu: String {
        switch self {
        case .chain: return "Смазал"
        case .brakePads, .tires, .cassette: return "Заменил"
        case .tubelessSealant: return "Обновил"
        case .forkService, .custom: return "Обслужил"
        }
    }

    public var defaultIntervalKm: Int? {
        switch self {
        case .chain: return 500
        case .brakePads: return 1500
        case .tires: return 4000
        case .cassette: return 5000
        case .tubelessSealant: return nil
        case .forkService: return 1000
        case .custom: return 1000
        }
    }

    public var defaultIntervalDays: Int? {
        switch self {
        case .tubelessSealant: return 90
        case .forkService: return 180
        default: return nil
        }
    }

    public var quickKmOptions: [Int] {
        switch self {
        case .chain: return [300, 500, 800]
        case .brakePads: return [1000, 1500, 2500]
        case .tires: return [2500, 3500, 4000, 5000]
        case .cassette: return [4000, 5000, 6000, 8000]
        case .tubelessSealant: return []
        case .forkService: return [1000, 2000]
        case .custom: return [500, 1000, 3000]
        }
    }

    public var quickDayOptions: [Int] {
        switch self {
        case .tubelessSealant: return [60, 90, 180]
        case .forkService: return [180, 365]
        case .custom: return [30, 90, 180]
        default: return []
        }
    }

    public var defaultHintRu: String {
        if let km = defaultIntervalKm, let days = defaultIntervalDays {
            return "\(Self.formatGrouped(km)) км · \(days) дн."
        }
        if let km = defaultIntervalKm {
            return "\(Self.formatGrouped(km)) км"
        }
        if let days = defaultIntervalDays {
            return "\(days) дн."
        }
        return "По пробегу"
    }

    public var sfSymbolName: String {
        switch self {
        case .chain: return "link"
        case .brakePads: return "wrench.and.screwdriver"
        case .tires: return "circle.dashed"
        case .cassette: return "gearshape.2"
        case .tubelessSealant: return "drop"
        case .forkService: return "slider.vertical.3"
        case .custom: return "wrench"
        }
    }

    public static func infer(fromComponentName rawName: String) -> MaintenanceComponentPreset {
        let normalized = rawName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !normalized.isEmpty else { return .custom }
        if normalized.contains("цеп") || normalized.contains("chain") { return .chain }
        if normalized.contains("колод") || normalized.contains("pad") || normalized.contains("brake") || normalized.contains("плановое то") {
            return .brakePads
        }
        if normalized.contains("покрыш") || normalized.contains("шин") || normalized.contains("tire") || normalized.contains("tyre") {
            return .tires
        }
        if normalized.contains("кассет") || normalized.contains("cassette") { return .cassette }
        if normalized.contains("гермет") || normalized.contains("sealant") { return .tubelessSealant }
        if normalized.contains("вилк") || normalized.contains("fork") { return .forkService }
        return .custom
    }

    public static func fromStorageCodeOrDefault(_ raw: String?) -> MaintenanceComponentPreset {
        guard let code = raw?.trimmingCharacters(in: .whitespacesAndNewlines).uppercased(),
              let resolved = MaintenanceComponentPreset(rawValue: code) else {
            return .custom
        }
        return resolved
    }

    private static func formatGrouped(_ value: Int) -> String {
        let str = String(abs(value))
        var out = ""
        for (idx, ch) in str.reversed().enumerated() {
            if idx > 0 && idx % 3 == 0 { out.append(" ") }
            out.append(ch)
        }
        return String(out.reversed())
    }
}

public struct PersistedMaintenanceScheduleMeta: Codable, Equatable, Hashable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public var id: String { scheduleId }
    public let scheduleId: String
    public let presetKind: String
    public let notes: String?
    public let lastAlertedCycleToken: String?
    public let createdAtMs: Int64

    public var preset: MaintenanceComponentPreset {
        MaintenanceComponentPreset.fromStorageCodeOrDefault(presetKind)
    }

    // INVARIANT: ADR-006 §5.2 — never leak schedule notes or cycle tokens in logs.
    public var description: String { "PersistedMaintenanceScheduleMeta(<redacted>)" }
    public var debugDescription: String { description }

    public init(
        scheduleId: String,
        presetKind: String = MaintenanceComponentPreset.custom.rawValue,
        notes: String? = nil,
        lastAlertedCycleToken: String? = nil,
        createdAtMs: Int64 = 0
    ) {
        self.scheduleId = scheduleId
        self.presetKind = presetKind.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? MaintenanceComponentPreset.custom.rawValue
            : presetKind
        self.notes = notes?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == true ? nil : notes
        self.lastAlertedCycleToken = lastAlertedCycleToken
        self.createdAtMs = max(0, createdAtMs)
    }
}

public struct PersistedMaintenanceHistoryEntry: Codable, Equatable, Hashable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let bikeId: String
    public let scheduleId: String?
    public let componentName: String
    public let presetKind: String
    public let actionLabel: String
    public let servicedAtMs: Int64
    public let odometerMeters: Double
    public let notes: String?

    public var preset: MaintenanceComponentPreset {
        MaintenanceComponentPreset.fromStorageCodeOrDefault(presetKind)
    }

    public var odometerKm: Int {
        max(0, Int((odometerMeters / 1_000.0).rounded()))
    }

    // INVARIANT: ADR-006 §5.2 — never leak rider notes, odometer, or service timestamps into logs.
    public var description: String { "PersistedMaintenanceHistoryEntry(<redacted>)" }
    public var debugDescription: String { description }

    public init(
        id: String = TraVerseUuidV7Generator.generate(),
        bikeId: String,
        scheduleId: String? = nil,
        componentName: String,
        presetKind: String = MaintenanceComponentPreset.custom.rawValue,
        actionLabel: String,
        servicedAtMs: Int64,
        odometerMeters: Double,
        notes: String? = nil
    ) {
        self.id = id
        self.bikeId = bikeId
        self.scheduleId = scheduleId
        self.componentName = componentName.trimmingCharacters(in: .whitespacesAndNewlines)
        self.presetKind = presetKind.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? MaintenanceComponentPreset.custom.rawValue
            : presetKind
        self.actionLabel = actionLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        self.servicedAtMs = max(0, servicedAtMs)
        self.odometerMeters = odometerMeters.isFinite ? max(0.0, odometerMeters) : 0.0
        let trimmedNote = notes?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.notes = (trimmedNote?.isEmpty == true) ? nil : trimmedNote
    }
}

public struct MaintenanceServiceUndoState: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let defaultBannerMessageRu = "Записано в историю ТО"

    public let historyEntryId: String
    public let bikeId: String
    public let scheduleId: String
    public let componentName: String
    public let previousServicedAtMs: Int64?
    public let previousServicedOdometerMeters: Double
    public let previousAlertCycleToken: String?
    public let messageRu: String

    public var description: String { "MaintenanceServiceUndoState(<redacted>)" }
    public var debugDescription: String { description }

    public init(
        historyEntryId: String,
        bikeId: String,
        scheduleId: String,
        componentName: String,
        previousServicedAtMs: Int64?,
        previousServicedOdometerMeters: Double,
        previousAlertCycleToken: String?,
        messageRu: String = MaintenanceServiceUndoState.defaultBannerMessageRu
    ) {
        self.historyEntryId = historyEntryId
        self.bikeId = bikeId
        self.scheduleId = scheduleId
        self.componentName = componentName
        self.previousServicedAtMs = previousServicedAtMs
        self.previousServicedOdometerMeters = previousServicedOdometerMeters
        self.previousAlertCycleToken = previousAlertCycleToken
        self.messageRu = messageRu
    }
}

public enum MaintenanceWearAxis: String, Sendable, Equatable {
    case distance
    case time
    case none
}

public enum MaintenanceResourceStatus: String, Sendable, Equatable {
    case ok
    case dueSoon
    case overdue
}

public struct SmartGarageComponentStatus: Equatable, Hashable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public var id: String { schedule.id }
    public let schedule: PersistedMaintenanceSchedule
    public let preset: MaintenanceComponentPreset
    public let effectiveDistanceSinceServiceMeters: Double
    public let elapsedDaysSinceService: Double?
    public let bindingWearFraction: Double
    public let bindingAxis: MaintenanceWearAxis
    public let remainingPercent: Int
    public let resourceStatus: MaintenanceResourceStatus
    public let remainingKm: Double?
    public let remainingDays: Int?
    public let overdueByKm: Double?
    public let overdueByDays: Int?
    public let subtitleRu: String
    public let actionVerbRu: String
    public let notes: String?
    public let lastAlertedCycleToken: String?

    public var isOverdue: Bool {
        remainingPercent == 0 || resourceStatus == .overdue
    }

    public var description: String { "SmartGarageComponentStatus(remaining=\(remainingPercent)%)" }
    public var debugDescription: String { description }
}

public struct SmartGarageProactiveAlertEvaluation: Equatable, Sendable {
    public let bannerMessageRu: String
    public let overdueScheduleIds: [String]
    public let cycleTokensToStamp: [String: String]
}

public struct SmartGarageHistoryMonthGroup: Equatable, Identifiable, Sendable {
    public var id: String { monthKey }
    public let monthKey: String
    public let monthTitleRu: String
    public let entries: [PersistedMaintenanceHistoryEntry]
}

public enum SmartGarage22Evaluator {
    public static let millisPerDay: Int64 = 86_400_000
    public static let dueSoonMaxRemainingPercent: Int = 40
    public static let overdueMaxRemainingPercent: Int = 15
    public static let healthKitDedupWindowMs: Int64 = 5 * 60_000

    // INVARIANT: Apple 5.1.3 — strictly IN-MEMORY deduplicated post-service HealthKit mileage;
    // NEVER written to main.sqlite or backups. Counts Apple Health rides for the bike ending strictly
    // after `max(schedule.lastServicedAtMs, meta.createdAtMs)` and subtracts any HK-superseded main rides within 5 min.
    public static func computeDeduplicatedHealthKitDistanceAfterServiceMeters(
        schedule: PersistedMaintenanceSchedule,
        meta: PersistedMaintenanceScheduleMeta?,
        bikeHkRides: [PersistedRideSummary],
        supersededMainRides: [PersistedRideSummary] = []
    ) -> Double {
        guard !bikeHkRides.isEmpty else { return 0.0 }
        let hasV22Baseline = (meta?.createdAtMs ?? 0) > 0
        let postServiceCutoffMs: Int64? = hasV22Baseline
            ? max(schedule.lastServicedAtMs ?? 0, meta?.createdAtMs ?? 0)
            : schedule.lastServicedAtMs

        var remainingCredits = supersededMainRides.map { max(0.0, $0.distanceMeters.isFinite ? $0.distanceMeters : 0.0) }
        var totalNetMeters = 0.0
        for hkRide in bikeHkRides where hkRide.provenance.sourceProvider.isHealthKit {
            var netHk = hkRide.distanceMeters.isFinite ? max(0.0, hkRide.distanceMeters) : 0.0
            if !supersededMainRides.isEmpty && netHk > 0.0 {
                let candidateIndices = supersededMainRides.indices
                    .filter { idx in
                        remainingCredits[idx] > 0.0
                            && abs(supersededMainRides[idx].startedAtMs - hkRide.startedAtMs) <= healthKitDedupWindowMs
                    }
                    .sorted { lhs, rhs in
                        abs(supersededMainRides[lhs].startedAtMs - hkRide.startedAtMs)
                            < abs(supersededMainRides[rhs].startedAtMs - hkRide.startedAtMs)
                    }
                for idx in candidateIndices {
                    if netHk <= 0.0 { break }
                    let credit = min(netHk, remainingCredits[idx])
                    netHk -= credit
                    remainingCredits[idx] -= credit
                }
            }
            if let cutoff = postServiceCutoffMs, hkRide.endedAtMs <= cutoff {
                continue
            }
            totalNetMeters += max(0.0, netHk)
        }
        return totalNetMeters
    }

    public static func cycleToken(
        lastServicedAtMs: Int64?,
        lastServicedOdometerMeters: Double
    ) -> String {
        let safeOdo = lastServicedOdometerMeters.isFinite ? lastServicedOdometerMeters : 0.0
        let decimeters = Int64((safeOdo * 10.0).rounded())
        return "\(lastServicedAtMs ?? 0):\(decimeters)"
    }

    public static func cycleToken(for schedule: PersistedMaintenanceSchedule) -> String {
        cycleToken(
            lastServicedAtMs: schedule.lastServicedAtMs,
            lastServicedOdometerMeters: schedule.lastServicedOdometerMeters
        )
    }

    // INVARIANT: Apple 5.1.3 — persisted odometer is strictly backup-eligible (non-HealthKit);
    // local HealthKit workouts after lastServicedAtMs are added in memory only.
    public static func computeEffectiveDistanceSinceServiceMeters(
        backupEligibleBikeOdometerMeters: Double,
        lastServicedBackupEligibleOdometerMeters: Double,
        localHealthKitDistanceAfterLastServiceMeters: Double = 0.0
    ) -> Double {
        let safeBackup = backupEligibleBikeOdometerMeters.isFinite ? backupEligibleBikeOdometerMeters : 0.0
        let safeLast = lastServicedBackupEligibleOdometerMeters.isFinite ? lastServicedBackupEligibleOdometerMeters : 0.0
        let safeHk = localHealthKitDistanceAfterLastServiceMeters.isFinite
            ? max(0.0, localHealthKitDistanceAfterLastServiceMeters)
            : 0.0
        return max(0.0, safeBackup - safeLast) + safeHk
    }

    public static func evaluateComponent(
        schedule: PersistedMaintenanceSchedule,
        meta: PersistedMaintenanceScheduleMeta?,
        backupEligibleBikeOdometerMeters: Double,
        localHealthKitDistanceAfterLastServiceMeters: Double = 0.0,
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)
    ) -> SmartGarageComponentStatus {
        let preset = meta?.preset ?? MaintenanceComponentPreset.infer(fromComponentName: schedule.componentName)
        let effectiveDistanceMeters = computeEffectiveDistanceSinceServiceMeters(
            backupEligibleBikeOdometerMeters: backupEligibleBikeOdometerMeters,
            lastServicedBackupEligibleOdometerMeters: schedule.lastServicedOdometerMeters,
            localHealthKitDistanceAfterLastServiceMeters: localHealthKitDistanceAfterLastServiceMeters
        )
        let safeNowMs = max(0, nowEpochMs)

        let intervalMeters = schedule.intervalMeters.flatMap { ($0.isFinite && $0 > 0.0) ? $0 : nil }
        let distWear = intervalMeters.map { max(0.0, effectiveDistanceMeters / $0) }
        let remainingKm = intervalMeters.map { max(0.0, $0 - effectiveDistanceMeters) / 1_000.0 }
        let overdueByKm: Double? = intervalMeters.flatMap { limit in
            effectiveDistanceMeters > limit ? (effectiveDistanceMeters - limit) / 1_000.0 : nil
        }

        let intervalDays = schedule.intervalDays.flatMap { $0 > 0 ? $0 : nil }
        let elapsedDays: Double? = schedule.lastServicedAtMs.map { lastMs in
            Double(max(0, safeNowMs - lastMs)) / Double(millisPerDay)
        }
        let timeWear: Double? = {
            guard let days = intervalDays, let elapsed = elapsedDays else { return nil }
            return max(0.0, elapsed / Double(days))
        }()
        let remainingDays: Int? = {
            guard let days = intervalDays, let elapsed = elapsedDays else { return nil }
            return max(0, Int(ceil(Double(days) - elapsed)))
        }()
        let overdueByDays: Int? = {
            guard let days = intervalDays, let elapsed = elapsedDays, elapsed > Double(days) else { return nil }
            return max(1, Int(ceil(elapsed - Double(days))))
        }()

        let bindingWear: Double
        let bindingAxis: MaintenanceWearAxis
        switch (distWear, timeWear) {
        case (let d?, let t?):
            if t > d {
                bindingWear = t
                bindingAxis = .time
            } else {
                bindingWear = d
                bindingAxis = .distance
            }
        case (let d?, nil):
            bindingWear = d
            bindingAxis = .distance
        case (nil, let t?):
            bindingWear = t
            bindingAxis = .time
        case (nil, nil):
            bindingWear = 0.0
            bindingAxis = .none
        }

        // INVARIANT: Remaining-life scale strictly clamped to 0...100 (NEVER 104% or -12%).
        let remainingPercent = min(max(Int(((1.0 - bindingWear) * 100.0).rounded()), 0), 100)
        let resourceStatus: MaintenanceResourceStatus = {
            if remainingPercent <= overdueMaxRemainingPercent || bindingWear >= 1.0 {
                return .overdue
            }
            if remainingPercent <= dueSoonMaxRemainingPercent {
                return .dueSoon
            }
            return .ok
        }()

        let subtitleRu = formatSubtitleRu(
            preset: preset,
            remainingPercent: remainingPercent,
            bindingAxis: bindingAxis,
            remainingKm: remainingKm,
            remainingDays: remainingDays,
            overdueByKm: overdueByKm,
            overdueByDays: overdueByDays
        )

        return SmartGarageComponentStatus(
            schedule: schedule,
            preset: preset,
            effectiveDistanceSinceServiceMeters: effectiveDistanceMeters,
            elapsedDaysSinceService: elapsedDays,
            bindingWearFraction: bindingWear,
            bindingAxis: bindingAxis,
            remainingPercent: remainingPercent,
            resourceStatus: resourceStatus,
            remainingKm: remainingKm,
            remainingDays: remainingDays,
            overdueByKm: overdueByKm,
            overdueByDays: overdueByDays,
            subtitleRu: subtitleRu,
            actionVerbRu: preset.actionVerbRu,
            notes: meta?.notes,
            lastAlertedCycleToken: meta?.lastAlertedCycleToken
        )
    }

    private static func formatSubtitleRu(
        preset: MaintenanceComponentPreset,
        remainingPercent: Int,
        bindingAxis: MaintenanceWearAxis,
        remainingKm: Double?,
        remainingDays: Int?,
        overdueByKm: Double?,
        overdueByDays: Int?
    ) -> String {
        if remainingPercent == 0 {
            if bindingAxis == .time, let daysOver = overdueByDays, daysOver > 0 {
                return "Просрочено на \(daysOver) дн."
            }
            if let kmOver = overdueByKm, kmOver >= 1.0 {
                return "Пробег превышен на \(formatGroupedInt(Int(kmOver.rounded()))) км"
            }
            if let daysOver = overdueByDays, daysOver > 0 {
                return "Просрочено на \(daysOver) дн."
            }
            return preset == .tubelessSealant ? "Пора обновить" : "Пора обслужить"
        }

        var parts: [String] = []
        if let remKm = remainingKm {
            parts.append("\(formatGroupedInt(max(0, Int(remKm.rounded())))) км")
        }
        if let remDays = remainingDays {
            parts.append("\(max(0, remDays)) дн.")
        }
        if parts.isEmpty {
            return "Ресурс \(remainingPercent)%"
        }
        return "Осталось " + parts.joined(separator: " · ")
    }

    /// Evaluates proactive maintenance alert strictly OFF during active rides, checking `remainingPercent <= 15%`
    /// and deduplicating by `cycleToken` (so each cycle alerts at most once until serviced/reset).
    public static func evaluateProactiveAlert(
        statuses: [SmartGarageComponentStatus],
        isActiveRideInProgress: Bool,
        respectCycleTokenDedup: Bool = true
    ) -> SmartGarageProactiveAlertEvaluation? {
        guard !isActiveRideInProgress else { return nil }
        var due: [(status: SmartGarageComponentStatus, token: String)] = []
        for item in statuses {
            guard item.remainingPercent <= overdueMaxRemainingPercent else { continue }
            let token = cycleToken(for: item.schedule)
            if respectCycleTokenDedup && item.lastAlertedCycleToken == token {
                continue
            }
            due.append((item, token))
        }
        guard !due.isEmpty else { return nil }
        due.sort { lhs, rhs in
            if lhs.status.bindingWearFraction != rhs.status.bindingWearFraction {
                return lhs.status.bindingWearFraction > rhs.status.bindingWearFraction
            }
            return lhs.status.schedule.id < rhs.status.schedule.id
        }
        let primary = due[0].status
        let name = displayComponentName(primary.schedule.componentName, preset: primary.preset)
        let extra = due.count - 1
        let message: String
        if extra == 0 {
            if primary.preset == .tubelessSealant {
                message = "Пора обновить: \(name)"
            } else {
                message = "Пора обслужить: \(name)"
            }
        } else {
            message = "Пора обслужить: \(name) и ещё \(extra)"
        }
        var tokens: [String: String] = [:]
        for entry in due {
            tokens[entry.status.schedule.id] = entry.token
        }
        return SmartGarageProactiveAlertEvaluation(
            bannerMessageRu: message,
            overdueScheduleIds: due.map(\.status.schedule.id),
            cycleTokensToStamp: tokens
        )
    }

    public static func displayComponentName(_ raw: String, preset: MaintenanceComponentPreset) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed == PersistedMaintenanceSchedule.chainComponentName {
            return "Цепь"
        }
        if trimmed == PersistedMaintenanceSchedule.padsComponentName {
            return "Колодки"
        }
        return trimmed.isEmpty ? preset.defaultTitleRu : trimmed
    }

    public static func groupHistoryByMonth(_ entries: [PersistedMaintenanceHistoryEntry]) -> [SmartGarageHistoryMonthGroup] {
        let sorted = entries.sorted { lhs, rhs in
            if lhs.servicedAtMs != rhs.servicedAtMs { return lhs.servicedAtMs > rhs.servicedAtMs }
            return lhs.id > rhs.id
        }
        let monthNamesRu = [
            "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
            "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
        ]
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone.current

        var order: [String] = []
        var titles: [String: String] = [:]
        var buckets: [String: [PersistedMaintenanceHistoryEntry]] = [:]

        for entry in sorted {
            let date = Date(timeIntervalSince1970: Double(entry.servicedAtMs) / 1_000.0)
            let comps = calendar.dateComponents([.year, .month], from: date)
            let year = comps.year ?? 2026
            let month = min(max(comps.month ?? 1, 1), 12)
            let key = String(format: "%04d-%02d", year, month)
            if buckets[key] == nil {
                order.append(key)
                titles[key] = "\(monthNamesRu[month - 1]) \(year)"
                buckets[key] = []
            }
            buckets[key, default: []].append(entry)
        }

        return order.map { key in
            SmartGarageHistoryMonthGroup(
                monthKey: key,
                monthTitleRu: titles[key] ?? key,
                entries: buckets[key] ?? []
            )
        }
    }

    public static func formatHistoryDateRu(epochMs: Int64) -> String {
        let monthsGenitive = [
            "янв", "фев", "мар", "апр", "мая", "июн",
            "июл", "авг", "сен", "окт", "ноя", "дек",
        ]
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone.current
        let date = Date(timeIntervalSince1970: Double(max(0, epochMs)) / 1_000.0)
        let comps = calendar.dateComponents([.day, .month, .year], from: date)
        let day = comps.day ?? 1
        let month = min(max(comps.month ?? 1, 1), 12)
        let year = comps.year ?? 2026
        return "\(day) \(monthsGenitive[month - 1]) \(year)"
    }

    public static func formatGroupedInt(_ value: Int) -> String {
        let str = String(abs(value))
        var out = ""
        for (idx, ch) in str.reversed().enumerated() {
            if idx > 0 && idx % 3 == 0 { out.append(" ") }
            out.append(ch)
        }
        return value < 0 ? "-\(String(out.reversed()))" : String(out.reversed())
    }
}
