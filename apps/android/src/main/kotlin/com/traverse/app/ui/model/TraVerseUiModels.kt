package com.traverse.app.ui.model

import androidx.compose.runtime.Immutable
import com.traverse.app.di.BikeWearOffsets
import com.traverse.app.di.BillingStorefrontCatalog
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.designsystem.components.TvToastTone
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.CameraTrackingSnapshot
import com.traverse.domain.navigation.GpsSignalQuality
import com.traverse.domain.navigation.MapCameraTrackingEngine
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.navigation.OfflineCoverageAssessment
import com.traverse.domain.navigation.OfflineCoverageStatus
import com.traverse.domain.navigation.RouteManeuverExtractor
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.RouteProgress
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.ExactWaypointRoutePlanner
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.ManualHexRoutePlanner
import com.traverse.domain.quest.PlannedWaypoint
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.domain.territory.AchievementPillar
import com.traverse.domain.territory.RegionPackExplorationProgress
import com.traverse.domain.territory.TerritoryMilestoneEvaluation
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.domain.packs.CameraRegionContext
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.domain.model.TrackSegment
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.atlas.ManualRouteBuilderStatus
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.garage.BikeGarageUiState
import com.traverse.presentation.garage.MaintenanceScheduleStatus
import com.traverse.presentation.garage.ProactiveMaintenanceAlert
import com.traverse.presentation.garage.UndoBannerState
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.BulkImportUiState
import com.traverse.presentation.packs.RegionPackManagerEffect
import com.traverse.presentation.paywall.PaywallUiState
import com.traverse.presentation.privacy.PrivacyZoneUiState
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryUiState
import com.traverse.storage.AtlasDatabaseSummary
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
data class InlineRegionDownloadOfferUiModel(
    val packId: String,
    val displayName: String,
    val sizeBytes: Long,
    val sizeLabelRu: String,
    val isDownloading: Boolean = false,
    val downloadFraction: Double = 0.0,
) {
    // INVARIANT: ADR-006 §5.2 — never leak viewed region names or pack IDs in logs/breadcrumbs.
    override fun toString(): String = "InlineRegionDownloadOfferUiModel(<redacted>)"
}

object InlineRegionDownloadOfferPolicy {
    const val MIN_ZOOM: Double = 8.5

    fun resolve(
        state: AtlasMapUiState,
        cameraZoom: Double,
        downloadingPackId: String? = null,
        downloadingFraction: Double? = null,
    ): InlineRegionDownloadOfferUiModel? {
        if (!cameraZoom.isFinite() || cameraZoom < MIN_ZOOM) return null
        val offer = state.activeInlinePackOffer ?: return null
        if (state.regionPacks.any { it.packId == offer.packId && it.isDownloaded }) return null
        val isActivelyDownloading = downloadingPackId == offer.packId || offer.downloadProgressFraction != null
        val rawFraction = when {
            downloadingPackId == offer.packId && downloadingFraction != null -> downloadingFraction
            offer.downloadProgressFraction != null -> offer.downloadProgressFraction
            else -> null
        }
        val clampedFraction = (rawFraction ?: 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
        val sizeMiB = offer.sizeBytes.toDouble() / (1024.0 * 1024.0)
        val sizeLabel = when {
            !sizeMiB.isFinite() || sizeMiB <= 0.0 -> "офлайн"
            sizeMiB >= 10.0 -> "${sizeMiB.roundToInt()} МБ"
            else -> String.format(Locale.US, "%.1f МБ", sizeMiB).replace('.', ',')
        }
        return InlineRegionDownloadOfferUiModel(
            packId = offer.packId,
            displayName = offer.displayName,
            sizeBytes = offer.sizeBytes,
            sizeLabelRu = sizeLabel,
            isDownloading = isActivelyDownloading && rawFraction != null,
            downloadFraction = clampedFraction,
        )
    }
}

@Immutable
data class AtlasDisplayProjection(
    val unlockedHexCount: Int,
    val explorationPercent: Int,
    val districtProgressValue: String,
    val activePackName: String,
    val activePackSummary: String,
    val activePackSizeMb: Int,
    val isOffline: Boolean,
    val isColdStart: Boolean,
    val isRoutingInProgress: Boolean,
    val errorMessage: String?,
    val activePrivacyZoneCount: Int = 0,
    val explorationPercentPrecise: Double = explorationPercent.toDouble(),
    val topPillTitleRu: String = activePackName.takeUnless { it == "Нет загруженного пака" } ?: "Весь мир",
    val topPillMetricRu: String = "${TraVerseUiProjector.formatDecimalCommaRu(explorationPercentPrecise, 1)}%",
    val downloadedPackCount: Int = if (activePackSizeMb > 0) 1 else 0,
    val downloadedTotalSizeMb: Int = activePackSizeMb,
    val searchableRegionCount: Int = 0,
    val inlinePackOffer: InlineRegionDownloadOfferUiModel? = null,
) {
    val privacyOverlayLabel: String?
        get() = if (activePrivacyZoneCount > 0) "Privacy Zone скрыта" else null

    val passiveTopPillText: String
        get() = "$topPillTitleRu · $topPillMetricRu"

    val offlineSettingsSummaryRu: String
        get() = when {
            downloadedPackCount >= 2 -> {
                val noun = TraVerseUiProjector.russianRegionCountNoun(downloadedPackCount)
                "$downloadedPackCount $noun на карте · $downloadedTotalSizeMb МБ"
            }
            downloadedPackCount == 1 && activePackSizeMb > 0 ->
                "$activePackName · $activePackSizeMb МБ"
            activePackSizeMb > 0 ->
                "$activePackName · $activePackSizeMb МБ"
            else ->
                "Скачать карту региона"
        }

    // INVARIANT: ADR-006 §5.2 — prevent viewed/home region names in logs/crash breadcrumbs.
    override fun toString(): String = "AtlasDisplayProjection(<redacted>)"
}

@Immutable
data class ExactWaypointChipItem(
    val number: Int,
    val id: UuidV7,
    val label: String?,
)

@Immutable
data class ExactRouteBuilderProjection(
    val isActive: Boolean = false,
    val waypoints: List<ExactWaypointChipItem> = emptyList(),
    val maxWaypoints: Int = ExactWaypointRoutePlanner.MAX_WAYPOINTS,
    val canUndo: Boolean = false,
    val returnToOrigin: Boolean = false,
    val routingPreferences: RoutingPreferences = RoutingPreferences.DEFAULT,
    val smartLoopPreset: LoopDistancePreset = LoopDistancePreset.SHORT_15_KM,
    val smartLoopStrategy: FogLoopStrategy = FogLoopStrategy.MAX_NEW_HEXES,
    val smartLoopSectorTitleRu: String? = null,
    val remainingFreeSmartQuests: Int? = null,
    val isPaywallRequired: Boolean = false,
    val isRoutingInProgress: Boolean = false,
    val hasComputedRoute: Boolean = false,
    val topSummaryLineRu: String = "Нажмите на карту, чтобы добавить точки",
    val peekPreviewLineRu: String = "Свежий круг в туман · 15 км",
    val routeTitle: String = "Маршрут",
    val newHexCount: Int = 0,
    val distanceKm: Double = 0.0,
    val elevationGainMeters: Int = 0,
    val toastMessage: String? = null,
    val toastTone: TvToastTone = TvToastTone.Info,
)

@Immutable
data class MapSignalHudProjection(
    val gpsQuality: GpsSignalQuality = GpsSignalQuality.NO_SIGNAL,
    val gpsPillText: String = GpsSignalQuality.NO_SIGNAL.badgeLabelRu,
    val coverageAssessment: OfflineCoverageAssessment? = null,
    val cameraMode: MapCameraTrackingMode = MapCameraTrackingMode.FOLLOW_NORTH_UP,
    val cameraBearingDeg: Double = 0.0,
    val shouldShowCompassRose: Boolean = false,
    val autoRecenterRemainingSeconds: Int? = null,
    val isOffline: Boolean = false,
) {
    val degradedPillText: String?
        get() = when {
            gpsQuality == GpsSignalQuality.POOR_FILTERED || gpsQuality == GpsSignalQuality.WEAK ->
                gpsPillText
            else -> null
        }

    val autoRecenterPillText: String?
        get() = autoRecenterRemainingSeconds?.let { MapCameraTrackingEngine.formatAutoRecenterPillRu(it) }
}

@Immutable
data class ElevationScrubReadout(
    val fraction: Float,
    val coordinate: GeoCoordinate,
    val distanceKmText: String,
    val altitudeMetersText: String,
    val gradePercentText: String,
)

@Immutable
data class ManualRouteHexChipItem(
    val number: Int,
    val hexId: HexId,
    val isUnexplored: Boolean,
)

@Immutable
data class ManualRouteBuilderProjection(
    val isActive: Boolean = false,
    val selectedHexes: List<ManualRouteHexChipItem> = emptyList(),
    val maxHexes: Int = ManualHexRoutePlanner.MAX_SELECTED_HEXES,
    val returnToOrigin: Boolean = false,
    val isRoutingInProgress: Boolean = false,
    val hasComputedRoute: Boolean = false,
    val metricsHeadline: String = "Выберите 1–5 гексов тапом по карте",
    val profileTag: String = "VALHALLA · ГОРОД",
    val routeTitle: String = "Ручной маршрут",
    val toastMessage: String? = null,
    val toastTone: TvToastTone = TvToastTone.Info,
)

@Immutable
data class QuestDisplayProjection(
    val questTitle: String,
    val questSubtitle: String,
    val eyebrowLabel: String,
    val primaryMeta: String,
    val secondaryMeta: String,
    val startButtonLabel: String,
    val distanceKm: Double,
    val estimatedMinutes: Int,
    val newHexCount: Int,
    val profile: BikeValhallaProfile,
    val reliefHeaderValue: String,
    val reliefPeakLabel: String,
    val reliefPeakCleanLabel: String = reliefPeakLabel,
    val reliefLeaderValue: String,
    val elevationProfileMeters: List<Double>,
    val hasRoute: Boolean,
    val hasDemData: Boolean,
)

enum class HudBannerDirection {
    STRAIGHT,
    TURN_RIGHT,
    TURN_LEFT,
}

enum class ThenManeuverIconKind {
    TURN_LEFT,
    TURN_RIGHT,
    U_TURN,
    ROUNDABOUT,
    STRAIGHT,
}

@Immutable
data class HudRouteBannerState(
    val distanceText: String,
    val instructionText: String,
    val direction: HudBannerDirection,
    val hasPlannedRoute: Boolean,
)

class RideHudActiveTimer {
    private var sessionKeyMs: Long? = null
    private var accumulatedActiveMs: Long = 0L
    private var activeSegmentStartMonoMs: Long? = null

    @Synchronized
    fun onStateChanged(
        phase: RideRecordingPhase,
        startedAtMs: Long?,
        nowMonoMs: Long,
    ): Long {
        if (phase == RideRecordingPhase.IDLE || phase == RideRecordingPhase.SUMMARY || startedAtMs == null) {
            sessionKeyMs = null
            accumulatedActiveMs = 0L
            activeSegmentStartMonoMs = null
            return 0L
        }
        if (sessionKeyMs != startedAtMs) {
            sessionKeyMs = startedAtMs
            accumulatedActiveMs = 0L
            activeSegmentStartMonoMs = if (phase == RideRecordingPhase.RECORDING) nowMonoMs else null
            return 0L
        }
        when (phase) {
            RideRecordingPhase.RECORDING -> {
                if (activeSegmentStartMonoMs == null) {
                    activeSegmentStartMonoMs = nowMonoMs
                }
            }
            RideRecordingPhase.PAUSED,
            RideRecordingPhase.FINALIZING,
            -> {
                val segStart = activeSegmentStartMonoMs
                if (segStart != null) {
                    accumulatedActiveMs += (nowMonoMs - segStart).coerceAtLeast(0L)
                    activeSegmentStartMonoMs = null
                }
            }
            RideRecordingPhase.IDLE,
            RideRecordingPhase.SUMMARY,
            -> Unit
        }
        return elapsedActiveMs(nowMonoMs)
    }

    @Synchronized
    fun elapsedActiveMs(nowMonoMs: Long): Long {
        val segStart = activeSegmentStartMonoMs
        val runningDelta = if (segStart != null) (nowMonoMs - segStart).coerceAtLeast(0L) else 0L
        return accumulatedActiveMs + runningDelta
    }
}

object ManualRoutePackChangePolicy {
    @Suppress("DEPRECATION")
    fun shouldClearManualRoute(effect: RegionPackManagerEffect): Boolean = when (effect) {
        is RegionPackManagerEffect.FlyToRegion -> false
        is RegionPackManagerEffect.PackInstalled,
        is RegionPackManagerEffect.PackActivated,
        is RegionPackManagerEffect.PackDeleted,
        -> true
        is RegionPackManagerEffect.PaywallRequired -> false
    }
}

object InitialQuestTriggerPolicy {
    fun shouldAutoGenerateQuest(
        usePreviewFixtures: Boolean,
        isPackInstalled: Boolean,
        hasAtlasLoadedOnce: Boolean,
        isAtlasLoading: Boolean,
        hasPlannedRoute: Boolean,
        isRoutingInProgress: Boolean,
        isManualRouteBuilderActive: Boolean = false,
    ): Boolean = !usePreviewFixtures &&
        isPackInstalled &&
        hasAtlasLoadedOnce &&
        !isAtlasLoading &&
        !hasPlannedRoute &&
        !isRoutingInProgress &&
        !isManualRouteBuilderActive
}

object BikeProfileRouteSyncPolicy {
    data class SyncDecision(
        val nextLastRoutedProfile: BikeValhallaProfile?,
        val shouldRecompute: Boolean,
    )

    fun shouldRecomputePlannedRoute(
        previousProfile: BikeValhallaProfile?,
        currentProfile: BikeValhallaProfile,
        hasPlannedRoute: Boolean,
        isRoutingInProgress: Boolean,
    ): Boolean = previousProfile != null &&
        previousProfile != currentProfile &&
        hasPlannedRoute &&
        !isRoutingInProgress

    fun evaluate(
        previousProfile: BikeValhallaProfile?,
        currentProfile: BikeValhallaProfile,
        hasPlannedRoute: Boolean,
        isRoutingInProgress: Boolean,
    ): SyncDecision {
        if (isRoutingInProgress || !hasPlannedRoute) {
            return SyncDecision(
                nextLastRoutedProfile = previousProfile,
                shouldRecompute = false,
            )
        }
        val shouldRecompute = shouldRecomputePlannedRoute(
            previousProfile = previousProfile,
            currentProfile = currentProfile,
            hasPlannedRoute = true,
            isRoutingInProgress = false,
        )
        return SyncDecision(
            nextLastRoutedProfile = currentProfile,
            shouldRecompute = shouldRecompute,
        )
    }
}

enum class GarageWearComponent {
    CHAIN,
    PADS,
    TIRES,
    CASSETTE,
    FORK_SERVICE,
}

@Immutable
data class PendingBikeWearDraft(
    val initialChainKm: Double,
    val chainLimitKm: Double = BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM,
    val initialPadsKm: Double = 0.0,
    val padsLimitKm: Double = BikeWearOffsets.DEFAULT_PADS_LIMIT_KM,
)

object BikeGarageWearHelper {
    val CHAIN_LIMIT_PRESETS_KM: List<Int> = listOf(300, 500)
    val PADS_LIMIT_PRESETS_KM: List<Int> = listOf(1500, 2500)

    fun buildOffsetsForDraft(
        bikeTotalKm: Double,
        draft: PendingBikeWearDraft,
    ): BikeWearOffsets {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val safeChainLimit = if (draft.chainLimitKm.isFinite() && draft.chainLimitKm > 0.0) {
            draft.chainLimitKm
        } else {
            BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM
        }
        val safePadsLimit = if (draft.padsLimitKm.isFinite() && draft.padsLimitKm > 0.0) {
            draft.padsLimitKm
        } else {
            BikeWearOffsets.DEFAULT_PADS_LIMIT_KM
        }
        val clampedChainKm = if (draft.initialChainKm.isFinite()) {
            draft.initialChainKm.coerceIn(0.0, safeChainLimit)
        } else {
            0.0
        }
        val clampedPadsKm = if (draft.initialPadsKm.isFinite()) {
            draft.initialPadsKm.coerceIn(0.0, safePadsLimit)
        } else {
            0.0
        }
        return BikeWearOffsets(
            chainKmOffset = safeTotal - clampedChainKm,
            chainLimitKm = safeChainLimit,
            padsKmOffset = safeTotal - clampedPadsKm,
            padsLimitKm = safePadsLimit,
        ).normalized()
    }
}

object BikeGarageIntentFactory {
    fun buildUpdateBikeIntent(
        state: BikeGarageUiState,
        bikeId: UuidV7,
        name: String,
        profile: BikeValhallaProfile,
    ): BikeGarageIntent.UpdateBike {
        val existingModel = state.bikes.firstOrNull { it.bike.id == bikeId }?.bike?.model
        return BikeGarageIntent.UpdateBike(
            bikeId = bikeId,
            name = name,
            brand = profile.storageCode,
            model = existingModel,
        )
    }

    fun shouldShowPrimaryToggleInBikeEditor(
        isEditing: Boolean,
        activeBikeIsPrimary: Boolean,
    ): Boolean = !(isEditing && activeBikeIsPrimary)
}

object RideHudRouteBannerCalculator {
    const val FREE_RIDE_DISTANCE_LABEL: String = "ОФЛАЙН"
    const val FREE_RIDE_INSTRUCTION_LABEL: String = "ЗАПИСЬ ТРЕКА · ОФЛАЙН WAL 1 ГЦ"

    fun compute(
        plannedRoutePoints: List<GeoCoordinate>,
        currentLocation: GeoCoordinate?,
        questTitle: String? = null,
        routeProgress: RouteProgress? = null,
    ): HudRouteBannerState {
        if (routeProgress != null) {
            return formatFromProgress(routeProgress, questTitle)
        }
        if (plannedRoutePoints.size < 2) {
            return HudRouteBannerState(
                distanceText = FREE_RIDE_DISTANCE_LABEL,
                instructionText = FREE_RIDE_INSTRUCTION_LABEL,
                direction = HudBannerDirection.STRAIGHT,
                hasPlannedRoute = false,
            )
        }
        val anchor = currentLocation ?: plannedRoutePoints.first()
        val maneuvers = RouteManeuverExtractor.extractFromPoints(plannedRoutePoints)
        val computedProgress = RouteManeuverExtractor.computeProgress(
            location = anchor,
            routePoints = plannedRoutePoints,
            maneuvers = maneuvers,
        )
        if (computedProgress != null) {
            return formatFromProgress(computedProgress, questTitle)
        }
        return HudRouteBannerState(
            distanceText = FREE_RIDE_DISTANCE_LABEL,
            instructionText = FREE_RIDE_INSTRUCTION_LABEL,
            direction = HudBannerDirection.STRAIGHT,
            hasPlannedRoute = false,
        )
    }

    fun formatFromProgress(
        progress: RouteProgress,
        questTitle: String? = null,
    ): HudRouteBannerState {
        val next = progress.nextManeuver
        val distanceMeters = progress.distanceToNextManeuverMeters ?: progress.remainingRouteMeters
        val distanceText = formatBannerDistanceRu(distanceMeters)
        val (direction, turnLabel) = when (next?.type) {
            RouteManeuverType.TURN_RIGHT -> HudBannerDirection.TURN_RIGHT to "НАПРАВО"
            RouteManeuverType.KEEP_RIGHT -> HudBannerDirection.TURN_RIGHT to "ДЕРЖИТЕСЬ ПРАВЕЕ"
            RouteManeuverType.TURN_LEFT -> HudBannerDirection.TURN_LEFT to "НАЛЕВО"
            RouteManeuverType.KEEP_LEFT -> HudBannerDirection.TURN_LEFT to "ДЕРЖИТЕСЬ ЛЕВЕЕ"
            RouteManeuverType.U_TURN -> HudBannerDirection.TURN_LEFT to "РАЗВОРОТ"
            RouteManeuverType.ARRIVE_GOAL -> HudBannerDirection.STRAIGHT to "К ФИНИШУ КВЕСТА"
            null -> HudBannerDirection.STRAIGHT to "ПРЯМО"
        }
        val instruction = if (next?.type == RouteManeuverType.ARRIVE_GOAL) {
            "К ФИНИШУ КВЕСТА"
        } else {
            val shortTitle = questTitle?.substringBefore('·')?.trim()?.takeIf { it.isNotEmpty() }
            if (shortTitle != null) "$turnLabel · ${shortTitle.uppercase()}" else "$turnLabel · ПО МАРШРУТУ"
        }
        return HudRouteBannerState(
            distanceText = distanceText,
            instructionText = instruction,
            direction = direction,
            hasPlannedRoute = true,
        )
    }

    private fun formatBannerDistanceRu(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return when {
            safe >= 1_000.0 -> "${TraVerseUiProjector.formatDecimal(safe / 1_000.0, 1)} КМ"
            safe >= 100.0 -> "${((safe / 10.0).roundToInt() * 10)} М"
            else -> "${safe.roundToInt().coerceAtLeast(10)} М"
        }
    }
}

@Immutable
data class RideHudDisplayProjection(
    val phase: RideRecordingPhase,
    val isPaused: Boolean,
    val isAwaitingGps: Boolean,
    val distanceKmText: String,
    val speedKmhText: String,
    val newHexesText: String,
    val remainingQuestKmText: String,
    val elapsedText: String,
    val progressFraction: Float,
    val confirmedFixCountText: String,
    val statusChipLabel: String,
    val isMidRideEntitlementProtected: Boolean,
    val errorMessage: String?,
    val questScrubberLabel: String = "СВОБОДНЫЙ ЗАЕЗД",
    val bannerDistanceText: String = RideHudRouteBannerCalculator.FREE_RIDE_DISTANCE_LABEL,
    val bannerInstructionText: String = RideHudRouteBannerCalculator.FREE_RIDE_INSTRUCTION_LABEL,
    val bannerDirection: HudBannerDirection = HudBannerDirection.STRAIGHT,
    val hasPlannedRoute: Boolean = false,
    val isVoiceEnabled: Boolean = true,
    val canFinishRide: Boolean = false,
    val isSavePending: Boolean = false,
    val isGpsWeakOrLost: Boolean = false,
    val activeClimbGradePercent: Double? = null,
    val activeClimbRemainingMeters: Int? = null,
    val hudSpeedCleanText: String = speedKmhText.replace('.', ','),
    val hudDistanceCleanText: String = "${distanceKmText.replace('.', ',')} км",
    val hudRemainingCleanText: String? = null,
    val hudNewHexesCleanText: String = "+${newHexesText.toIntOrNull() ?: 0}",
    val hudElapsedCleanText: String = elapsedText,
    val hudManeuverCleanDistanceText: String = bannerDistanceText,
    val hudManeuverCleanInstructionText: String = bannerInstructionText,
    val isRerouting: Boolean = false,
    val isOffRoute: Boolean = false,
    val isAutoPaused: Boolean = false,
    val nextManeuverStreetName: String? = null,
    val nextManeuverRoundaboutExit: Int = 0,
    val thenManeuverText: String? = null,
    val thenManeuverIcon: ThenManeuverIconKind? = null,
    val averageSpeedKmhText: String = "0,0 км/ч",
    val elevationGainMetersText: String = "+0 м",
    val recordingGuidanceNote: String? = null,
    val startActionLabel: String? = null,
) {
    val canResumeRide: Boolean get() = isPaused && !isSavePending
}

@Immutable
data class PostRideDisplayProjection(
    val rideTitle: String,
    val distanceKmText: String,
    val unlockedHexCount: Int,
    val headerMetricValue: String,
    val hasQuarantinedTail: Boolean,
    val isDescentOverridden: Boolean,
    val canOverrideDescent: Boolean,
    val quarantinedTailValue: String,
    val quarantinedMessage: String,
    val isSocialShareEligible: Boolean,
    val activePrivacyZoneCount: Int,
    val shareHeroText: String,
    val privacySummaryText: String,
    val isPreparingExport: Boolean,
    val hasExportPreview: Boolean,
    val errorMessage: String?,
    val rideId: UuidV7? = null,
    val activeDurationText: String = "0 мин",
    val averageSpeedKmhText: String = "0,0 км/ч",
    val elevationGainMetersText: String = "+0 м",
    val cityDeltaText: String? = null,
    val overdueMaintenanceAlert: String? = null,
    val unlockedAchievementTitles: List<String> = emptyList(),
    val selectedBikeLabel: String? = null,
)

@Immutable
data class BulkImportDisplayProjection(
    val phase: BulkImportPhase,
    val progressFraction: Float,
    val progressBadgeText: String,
    val subtitleText: String,
    val dedupToastText: String,
    val newlyUnlockedHexesText: String,
    val detectedBikeText: String,
    val quarantinedCountText: String,
    val errorMessage: String?,
    val archiveTitleText: String = "Архив не выбран",
)

@Immutable
data class PrivacyZoneDisplayProjection(
    val saveIntent: PrivacyZoneIntent?,
    val center: GeoCoordinate?,
    val hasExistingZone: Boolean,
    val activeZoneName: String,
    val zoneBadgeValue: String,
    val radiusMeters: Double,
    val radiusSliderFraction: Float,
    val radiusLabel: String,
    val hasConfirmedCenter: Boolean,
    val centerStatusText: String,
    val canSave: Boolean,
    val isSaving: Boolean,
    val canCreateMore: Boolean,
    val errorMessage: String?,
)

enum class PrivacyZoneChooserAction {
    NONE,
    OPEN_CHOOSER,
    OPEN_NEW_EDITOR,
}

@Immutable
data class PrivacyZoneEditorCoordinator(
    val editingPrivacyZoneId: String? = null,
    val choosingPrivacyZone: Boolean = false,
    val pendingChoosePrivacyZone: Boolean = false,
    val isSaveInFlight: Boolean = false,
) {
    fun requestChoose(state: PrivacyZoneUiState): Pair<PrivacyZoneEditorCoordinator, PrivacyZoneChooserAction> {
        if (state.isLoading || !state.hasLoaded) {
            return copy(pendingChoosePrivacyZone = true, choosingPrivacyZone = false) to PrivacyZoneChooserAction.NONE
        }
        return if (state.zones.isEmpty()) {
            copy(
                editingPrivacyZoneId = null,
                choosingPrivacyZone = false,
                pendingChoosePrivacyZone = false,
                isSaveInFlight = false,
            ) to PrivacyZoneChooserAction.OPEN_NEW_EDITOR
        } else {
            copy(
                choosingPrivacyZone = true,
                pendingChoosePrivacyZone = false,
            ) to PrivacyZoneChooserAction.OPEN_CHOOSER
        }
    }

    fun onStateChanged(state: PrivacyZoneUiState): Pair<PrivacyZoneEditorCoordinator, PrivacyZoneChooserAction> {
        var next = this
        if (isSaveInFlight && !state.isSaving && state.errorMessage != null) {
            next = next.copy(isSaveInFlight = false)
        }
        if (next.pendingChoosePrivacyZone && !state.isLoading) {
            if (state.hasLoaded) {
                return next.requestChoose(state)
            }
            if (state.errorMessage != null) {
                return next.copy(pendingChoosePrivacyZone = false) to PrivacyZoneChooserAction.NONE
            }
        }
        return next to PrivacyZoneChooserAction.NONE
    }

    fun openEditor(zoneId: String?): PrivacyZoneEditorCoordinator = copy(
        editingPrivacyZoneId = zoneId,
        choosingPrivacyZone = false,
        pendingChoosePrivacyZone = false,
        isSaveInFlight = false,
    )

    fun dismissChooser(): PrivacyZoneEditorCoordinator = copy(
        choosingPrivacyZone = false,
        pendingChoosePrivacyZone = false,
    )

    fun tryBeginSave(canSave: Boolean): Pair<PrivacyZoneEditorCoordinator, Boolean> {
        if (!canSave || isSaveInFlight) return this to false
        return copy(isSaveInFlight = true) to true
    }

    fun onZoneSaved(savedZoneId: String): PrivacyZoneEditorCoordinator = copy(
        editingPrivacyZoneId = savedZoneId,
        choosingPrivacyZone = false,
        pendingChoosePrivacyZone = false,
        isSaveInFlight = false,
    )

    fun onZoneDeleted(deletedZoneId: String): PrivacyZoneEditorCoordinator = copy(
        editingPrivacyZoneId = if (editingPrivacyZoneId == deletedZoneId) null else editingPrivacyZoneId,
        isSaveInFlight = false,
    )

    fun onPaywallRequired(): PrivacyZoneEditorCoordinator = copy(isSaveInFlight = false)
}

@Immutable
data class PrivacyMaskDisplayStatus(
    val hasActiveZones: Boolean,
    val activeZoneCount: Int,
    val primaryRadiusLabelRu: String?,
    val badgeTextRu: String,
    val toggleLabelRu: String,
    val settingsSubtitleRu: String,
    val helperHintRu: String?,
)

object PrivacyZoneStatusFormatter {
    const val NOT_CONFIGURED_RU: String = "Зона «Дом» не настроена"

    fun format(
        zones: List<PrivacyZone>,
        isMaskingEnabled: Boolean = true,
    ): PrivacyMaskDisplayStatus {
        val activeZones = zones.filter { it.active }
        if (activeZones.isEmpty()) {
            return PrivacyMaskDisplayStatus(
                hasActiveZones = false,
                activeZoneCount = 0,
                primaryRadiusLabelRu = null,
                badgeTextRu = NOT_CONFIGURED_RU,
                toggleLabelRu = NOT_CONFIGURED_RU,
                settingsSubtitleRu = "Скрыть домашний адрес на карте",
                helperHintRu = "Настройте зону «Дом», чтобы скрыть адрес на открытке",
            )
        }
        val primary = activeZones.firstOrNull { it.kind == PrivacyZoneKind.HOME } ?: activeZones.first()
        val radiusLabel = TraVerseUiProjector.formatRadiusMeters(primary.radiusMeters)
        val badge = if (isMaskingEnabled) "Дом скрыт ($radiusLabel)" else "Полный трек"
        val settingsSub = if (activeZones.size == 1) {
            "Дом скрыт ($radiusLabel)"
        } else {
            "Дом скрыт ($radiusLabel) · зон: ${activeZones.size}"
        }
        return PrivacyMaskDisplayStatus(
            hasActiveZones = true,
            activeZoneCount = activeZones.size,
            primaryRadiusLabelRu = radiusLabel,
            badgeTextRu = badge,
            toggleLabelRu = "Скрыть дом ($radiusLabel)",
            settingsSubtitleRu = settingsSub,
            helperHintRu = null,
        )
    }
}

@Immutable
data class PendingNewBikeSave(
    val wearDraft: PendingBikeWearDraft,
)

object BikeSaveWearPersistenceHelper {
    /**
     * INVARIANT (P1-3): When saving the first bike, unowned historical rides MUST be assigned to
     * [bikeId] STRICTLY BEFORE reading [resolveBikeTotalKm] and persisting [PendingNewBikeSave.wearDraft],
     * so `initialChainKm` / `initialPadsKm` are anchored to the real post-assignment odometer.
     */
    suspend fun onBikeSaved(
        bikeId: UuidV7,
        bikeCountAfterSave: Int,
        pendingNewBike: PendingNewBikeSave?,
        assignUnownedRides: suspend (UuidV7) -> Int,
        resolveBikeTotalKm: suspend (UuidV7) -> Double,
        persistWearOffsets: (UuidV7, BikeWearOffsets) -> Unit,
    ): Boolean {
        val assigned = if (bikeCountAfterSave <= 1) {
            runCatching { assignUnownedRides(bikeId) }.getOrDefault(0)
        } else {
            0
        }
        if (pendingNewBike != null) {
            val totalKm = runCatching { resolveBikeTotalKm(bikeId) }.getOrDefault(0.0).coerceAtLeast(0.0)
            val offsets = BikeGarageWearHelper.buildOffsetsForDraft(totalKm, pendingNewBike.wearDraft)
            persistWearOffsets(bikeId, offsets)
        }
        return assigned > 0 || pendingNewBike != null
    }
}

@Immutable
data class GarageBikePillItem(
    val id: UuidV7,
    val name: String,
    val profile: BikeValhallaProfile,
    val isPrimary: Boolean,
    val odometerKm: Int,
    val rideCount: Int,
)

@Immutable
data class GarageMaintenanceComponentItem(
    val scheduleId: UuidV7,
    val title: String,
    val preset: MaintenanceComponentPreset,
    val actionLabel: String,
    val remainingPercent: Int,
    val wearFraction: Float,
    val isOverdue: Boolean,
    val subtitleRu: String,
    val highlightTarget: GarageWearComponent? = null,
    val notes: String? = null,
) {
    init {
        require(remainingPercent in 0..100) {
            "GarageMaintenanceComponentItem.remainingPercent must be in 0..100, got $remainingPercent"
        }
    }

    // INVARIANT: ADR-006 §5.2 — redact component notes and names from logs.
    override fun toString(): String =
        "GarageMaintenanceComponentItem(preset=$preset, remainingPercent=$remainingPercent, isOverdue=$isOverdue)"
}

@Immutable
data class GarageDisplayProjection(
    val topBarTitle: String,
    val bikeName: String,
    val bikeOdometerText: String,
    val rideCount: Int,
    val chainLabel: String,
    val chainPercentText: String,
    val chainWearFraction: Float,
    val padsLabel: String,
    val padsPercentText: String,
    val padsWearFraction: Float,
    val chainRemainingText: String,
    val chainScrubberLabel: String,
    val padsScrubberLabel: String = "0 КМ",
    val isSaving: Boolean,
    val errorMessage: String?,
    val bikes: List<GarageBikePillItem> = emptyList(),
    val activeBikeId: UuidV7? = null,
    val activeBikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
    val activeBikeIsPrimary: Boolean = true,
    val activeBikeTotalKm: Double = 0.0,
    val components: List<GarageMaintenanceComponentItem> = emptyList(),
    val maintenanceHistory: List<MaintenanceHistoryEntry> = emptyList(),
    val undoBanner: UndoBannerState? = null,
    val proactiveAlert: ProactiveMaintenanceAlert? = null,
    val availablePresets: List<MaintenanceComponentPreset> = MaintenanceComponentPreset.entries,
    val canManageSecondaryBikes: Boolean = false,
    val hasBikes: Boolean = false,
    val bikeOdometerHumanText: String = "0 км за всё время",
    val chainCurrentKm: Int = 0,
    val chainLimitKm: Int = BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM.roundToInt(),
    val chainRemainingKm: Int = BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM.roundToInt(),
    val chainRemainingPercent: Int = 100,
    val chainStatusSubtitleRu: String = "Через 300 км пора смазать",
    val padsCurrentKm: Int = 0,
    val padsLimitKm: Int = BikeWearOffsets.DEFAULT_PADS_LIMIT_KM.roundToInt(),
    val padsRemainingKm: Int = BikeWearOffsets.DEFAULT_PADS_LIMIT_KM.roundToInt(),
    val padsRemainingPercent: Int = 100,
    val padsStatusSubtitleRu: String = "Осталось ~1 500 км",
)

@Immutable
data class TerritoryAchievementPillarUiModel(
    val pillar: AchievementPillar,
    val titleRu: String,
    val progressLabel: String,
    val badgeSummary: String,
    val progressFraction: Float,
    val unlockedCount: Int,
    val totalCount: Int,
)

@Immutable
data class TerritoryDashboardProjection(
    val regionName: String,
    val shareableHexCount: Int,
    val excludedHealthKitOnlyHexCount: Int,
    val masteryPercentInt: Int,
    val masteryProgressFraction: Float,
    val reachedMilestonePercent: Int?,
    val nextMilestonePercent: Int?,
    val nextMilestoneText: String,
    val largestIslandCount: Int,
    val totalIslandCount: Int,
    val unlockedAchievementsCount: Int,
    val totalAchievementsCount: Int,
    val pillars: List<TerritoryAchievementPillarUiModel>,
    val activePrivacyZoneCount: Int,
    val masteryPercentPrecise: Double = masteryPercentInt.toDouble(),
) {
    companion object {
        fun empty(regionName: String = "Атлас"): TerritoryDashboardProjection = TerritoryDashboardProjection(
            regionName = regionName,
            shareableHexCount = 0,
            excludedHealthKitOnlyHexCount = 0,
            masteryPercentInt = 0,
            masteryProgressFraction = 0f,
            reachedMilestonePercent = null,
            nextMilestonePercent = 25,
            nextMilestoneText = "Следующая веха: 25%",
            largestIslandCount = 0,
            totalIslandCount = 0,
            unlockedAchievementsCount = 0,
            totalAchievementsCount = 21,
            pillars = listOf(
                TerritoryAchievementPillarUiModel(AchievementPillar.HEX_TOTAL, "Исследователь", "0 / 100 H3", "0/6", 0f, 0, 6),
                TerritoryAchievementPillarUiModel(AchievementPillar.TERRITORY_ISLAND, "Остров территории", "0 / 25 H3", "0/6", 0f, 0, 6),
                TerritoryAchievementPillarUiModel(AchievementPillar.REGION_MASTERY, "Освоение региона", "0% / 25%", "0/5", 0f, 0, 5),
                TerritoryAchievementPillarUiModel(AchievementPillar.QUESTS_COMPLETED, "Квесты и ритм", "0 / 1", "0/4", 0f, 0, 4),
            ),
            activePrivacyZoneCount = 0,
        )
    }
}

@Immutable
data class PaywallDisplayProjection(
    val selectedSku: ProductSku,
    val showFoundingLifetimeOffer: Boolean,
    val isPurchaseInProgress: Boolean,
    val isRestoreInProgress: Boolean,
    val isPurchasePending: Boolean,
    val hasProAccess: Boolean,
    val showOfflineRecheckBanner: Boolean,
    val remainingFreeSmartQuests: Int,
    val primaryCtaLabel: String,
    val errorMessage: String?,
    val annualPriceLabel: String = "$29.99 / год",
    val monthlyPriceLabel: String = "$4.99 / мес",
    val lifetimePriceLabel: String = "$79.99 разово",
    val legalDisclosurePrice: String = "$29.99/год",
)

object TraVerseUiProjector {
    private const val QUEST_TARGET_KM = 16.3
    private const val PRIVACY_MIN_METERS = PrivacyZone.HOME_MIN_RADIUS_METERS
    const val PRIVACY_MAX_METERS: Double = 3000.0
    private const val PREVIEW_ATLAS_HEXES = 538
    private const val PREVIEW_ATLAS_PERCENT = 49

    fun russianRegionCountNoun(count: Int): String {
        val absMod100 = kotlin.math.abs(count) % 100
        val mod10 = absMod100 % 10
        return when {
            absMod100 in 11..19 -> "регионов"
            mod10 == 1 -> "регион"
            mod10 in 2..4 -> "региона"
            else -> "регионов"
        }
    }

    fun projectAtlas(
        state: AtlasMapUiState,
        usePreviewFixtures: Boolean = false,
        activePrivacyZoneCount: Int = 0,
        cameraZoom: Double = 0.0,
        downloadingPackId: String? = null,
        downloadingFraction: Double? = null,
    ): AtlasDisplayProjection {
        val realHexes = state.territory.unlockedHexes.size
        val downloadedPacks = state.regionPacks.filter { it.isDownloaded }
        val focusedPack = state.focusedRegionPackId?.let { id ->
            downloadedPacks.firstOrNull { it.packId == id }
        } ?: state.activeRegionPack ?: downloadedPacks.firstOrNull()
        val hasLiveAtlas = realHexes > 0 || downloadedPacks.isNotEmpty()
        val displayHexes = if (realHexes > 0 || !usePreviewFixtures) realHexes else PREVIEW_ATLAS_HEXES
        val focusedUnlocked = focusedPack?.let { state.unlockedHexCountByPackId[it.packId] ?: 0 } ?: 0
        val focusedFraction = if (focusedPack != null && focusedPack.totalRideableHexCount > 0L) {
            (focusedUnlocked.toDouble() / focusedPack.totalRideableHexCount.toDouble()).coerceIn(0.0, 1.0)
        } else {
            state.explorationProgressFraction
        }
        val displayPercent = when {
            focusedPack != null && focusedPack.totalRideableHexCount > 0L ->
                (focusedFraction * 100.0).roundToInt().coerceIn(0, 100)
            realHexes > 0 ->
                (realHexes.coerceAtMost(1000) / 10).coerceIn(1, 100)
            usePreviewFixtures -> PREVIEW_ATLAS_PERCENT
            else -> 0
        }
        val packSizeMb = focusedPack?.let { (it.sizeBytes / (1024L * 1024L)).toInt().coerceAtLeast(1) }
            ?: if (usePreviewFixtures) 68 else 0
        val totalDownloadedSizeMb = if (downloadedPacks.isNotEmpty()) {
            (downloadedPacks.sumOf { it.sizeBytes.coerceAtLeast(0L) } / (1024L * 1024L)).toInt().coerceAtLeast(1)
        } else {
            packSizeMb
        }
        val packName = focusedPack?.name
            ?: if (usePreviewFixtures) "Амстердам и окрестности" else "Нет загруженного пака"
        val packSummary = if (focusedPack != null) {
            "$packSizeMb МБ · На карте (${focusedPack.packVersion})"
        } else if (usePreviewFixtures) {
            "68 МБ · На карте (v2026.12)"
        } else {
            "Загрузите карту региона для офлайн-маршрутов"
        }

        val displayPercentPrecise = when {
            focusedPack != null && focusedPack.totalRideableHexCount > 0L ->
                (focusedFraction * 100.0).coerceIn(0.0, 100.0)
            realHexes > 0 ->
                (realHexes.coerceAtMost(1000) / 10.0).coerceIn(0.1, 100.0)
            usePreviewFixtures -> PREVIEW_ATLAS_PERCENT.toDouble()
            else -> 0.0
        }

        val (topTitle, topMetric) = when (val ctx = state.cameraContext) {
            is CameraRegionContext.InstalledRegion -> {
                val pct = if (ctx.totalRideableHexCount > 0L) {
                    "${formatDecimalCommaRu((ctx.unlockedFraction * 100.0).coerceIn(0.0, 100.0), 1)}%"
                } else {
                    russianHexNounPhrase(ctx.unlockedHexCountInPack)
                }
                ctx.displayName to pct
            }
            is CameraRegionContext.UndownloadedCatalogRegion -> {
                ctx.displayName to "обзор"
            }
            is CameraRegionContext.WorldOverview -> {
                if (usePreviewFixtures && downloadedPacks.isEmpty()) {
                    packName to "${formatDecimalCommaRu(displayPercentPrecise, 1)}%"
                } else {
                    val metric = when {
                        displayHexes > 0 -> russianHexNounPhrase(displayHexes)
                        downloadedPacks.isNotEmpty() -> "${downloadedPacks.size} ${russianRegionCountNoun(downloadedPacks.size)}"
                        else -> "обзор"
                    }
                    "Весь мир" to metric
                }
            }
        }

        val inlineOffer = InlineRegionDownloadOfferPolicy.resolve(
            state = state,
            cameraZoom = cameraZoom,
            downloadingPackId = downloadingPackId,
            downloadingFraction = downloadingFraction,
        )

        return AtlasDisplayProjection(
            unlockedHexCount = displayHexes,
            explorationPercent = displayPercent,
            districtProgressValue = "$displayPercent% · ${formatIntSpaced(displayHexes)} ГЕКС",
            activePackName = packName,
            activePackSummary = packSummary,
            activePackSizeMb = packSizeMb,
            isOffline = state.isOffline,
            isColdStart = !hasLiveAtlas,
            isRoutingInProgress = state.isRoutingInProgress,
            errorMessage = state.errorMessage,
            activePrivacyZoneCount = activePrivacyZoneCount.coerceAtLeast(0),
            explorationPercentPrecise = displayPercentPrecise,
            topPillTitleRu = topTitle,
            topPillMetricRu = topMetric,
            downloadedPackCount = downloadedPacks.size,
            downloadedTotalSizeMb = totalDownloadedSizeMb,
            searchableRegionCount = maxOf(state.searchableRegionCount, downloadedPacks.size),
            inlinePackOffer = inlineOffer,
        )
    }

    fun formatDecimalCommaRu(value: Double, decimals: Int): String =
        formatDecimal(value, decimals).replace('.', ',')

    fun projectExactRouteBuilder(
        state: AtlasMapUiState,
        exportToastMessage: String? = null,
        exportToastTone: TvToastTone = TvToastTone.Info,
        fallbackMetrics: QuestRouteMetrics? = null,
    ): ExactRouteBuilderProjection {
        val chips = state.exactWaypoints.mapIndexed { idx, wp ->
            ExactWaypointChipItem(
                number = idx + 1,
                id = wp.id,
                label = wp.label,
            )
        }
        val metrics = state.plannedRouteMetrics
            ?: fallbackMetrics?.takeIf { state.plannedRoute != null && it.distanceMeters > 0.0 }
        val hasComputedRoute = state.plannedRoute != null
        val distanceKm = metrics?.distanceKm ?: ((state.plannedRoute?.distanceMeters ?: 0.0) / 1000.0)
        val elevGain = metrics?.elevationGainMeters?.roundToInt() ?: 0
        val newHexCount = (metrics?.newHexCount ?: state.predictedNewHexIds.size).coerceAtLeast(0)

        val topSummaryLineRu = when {
            state.isRoutingInProgress -> "Строим маршрут…"
            hasComputedRoute -> {
                val kmText = formatDecimalCommaRu(distanceKm, 1)
                val elevPart = if (metrics?.hasDemData == true) " · ↑$elevGain м" else ""
                val hexPart = if (newHexCount > 0) " · +${russianHexNounPhrase(newHexCount)}" else ""
                "$kmText км$elevPart$hexPart"
            }
            chips.size == 1 && !state.errorMessage.isNullOrBlank() -> state.errorMessage.orEmpty()
            chips.isEmpty() -> "Нажмите на карту, чтобы добавить точки"
            else -> "Поставьте ещё точку на карте"
        }

        val peekPreviewLineRu = when {
            state.isRoutingInProgress -> "Подбираем свежий круг в туман…"
            hasComputedRoute && distanceKm > 0.0 -> {
                val kmText = formatDecimalCommaRu(distanceKm, 1)
                if (newHexCount > 0) {
                    "Свежий круг в туман · $kmText км · +${russianNewHexPhrase(newHexCount)}"
                } else {
                    "Свежий круг в туман · $kmText км"
                }
            }
            else -> "Свежий круг в туман · ${state.smartLoopPreset.targetKm} км"
        }

        val (statusToast, statusTone) = when (state.manualRouteBuilderStatus) {
            ManualRouteBuilderStatus.LIMIT_REACHED ->
                "Можно поставить не более ${ExactWaypointRoutePlanner.MAX_WAYPOINTS} точек" to TvToastTone.Info
            ManualRouteBuilderStatus.OUTSIDE_REGION_PACK ->
                "Точка за пределами загруженной карты" to TvToastTone.Info
            ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE ->
                "Не удалось определить точку на карте" to TvToastTone.Error
            ManualRouteBuilderStatus.ROUTE_UNAVAILABLE ->
                "Не удалось построить маршрут между точками" to TvToastTone.Error
            ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT ->
                "Сначала постройте маршрут" to TvToastTone.Info
            null -> null to TvToastTone.Info
        }
        val resolvedToast = statusToast ?: exportToastMessage
        val resolvedTone = if (statusToast != null) statusTone else exportToastTone
        val routeTitle = metrics?.questTitle?.takeIf { it.isNotBlank() }
            ?: state.plannedRoute?.name?.takeIf { it.isNotBlank() }
            ?: "Маршрут"

        return ExactRouteBuilderProjection(
            isActive = state.isExactRouteBuilderActive,
            waypoints = chips,
            maxWaypoints = ExactWaypointRoutePlanner.MAX_WAYPOINTS,
            canUndo = state.canUndoWaypoint,
            returnToOrigin = state.exactRouteReturnToOrigin,
            routingPreferences = state.routingPreferences,
            smartLoopPreset = state.smartLoopPreset,
            smartLoopStrategy = state.smartLoopStrategy,
            smartLoopSectorTitleRu = state.smartLoopSectorTitleRu,
            remainingFreeSmartQuests = state.remainingFreeSmartQuests,
            isPaywallRequired = state.smartLoopPaywallRequired,
            isRoutingInProgress = state.isRoutingInProgress,
            hasComputedRoute = hasComputedRoute,
            topSummaryLineRu = topSummaryLineRu,
            peekPreviewLineRu = peekPreviewLineRu,
            routeTitle = routeTitle,
            newHexCount = newHexCount,
            distanceKm = distanceKm,
            elevationGainMeters = elevGain,
            toastMessage = resolvedToast,
            toastTone = resolvedTone,
        )
    }

    fun projectMapSignalHud(
        hasLocationPermission: Boolean,
        horizontalAccuracyMeters: Double?,
        fixAgeMs: Long?,
        cameraSnapshot: CameraTrackingSnapshot,
        coverageAssessment: OfflineCoverageAssessment?,
        isOffline: Boolean,
    ): MapSignalHudProjection {
        val quality = MapCameraTrackingEngine.classifyGpsSignal(
            hasLocationPermission = hasLocationPermission,
            horizontalAccuracyMeters = horizontalAccuracyMeters,
            fixAgeMs = fixAgeMs,
        )
        val pill = MapCameraTrackingEngine.formatGpsAccuracyPillRu(
            quality = quality,
            horizontalAccuracyMeters = horizontalAccuracyMeters,
        )
        return MapSignalHudProjection(
            gpsQuality = quality,
            gpsPillText = pill,
            coverageAssessment = coverageAssessment,
            cameraMode = cameraSnapshot.mode,
            cameraBearingDeg = cameraSnapshot.cameraBearingDeg,
            shouldShowCompassRose = cameraSnapshot.shouldShowCompassRose,
            autoRecenterRemainingSeconds = cameraSnapshot.autoRecenterRemainingSeconds,
            isOffline = isOffline,
        )
    }

    fun computeElevationScrubReadout(
        fraction: Float,
        routePoints: List<GeoCoordinate>,
        elevationProfileMeters: List<Double>,
        totalDistanceKm: Double,
    ): ElevationScrubReadout? {
        if (routePoints.size < 2) return null
        val clamped = fraction.coerceIn(0f, 1f)
        val exactIdx = clamped * (routePoints.size - 1)
        val lo = exactIdx.toInt().coerceIn(0, routePoints.lastIndex)
        val hi = (lo + 1).coerceAtMost(routePoints.lastIndex)
        val t = exactIdx - lo
        val coord = GeoCoordinate(
            latDeg = routePoints[lo].latDeg + (routePoints[hi].latDeg - routePoints[lo].latDeg) * t,
            lonDeg = routePoints[lo].lonDeg + (routePoints[hi].lonDeg - routePoints[lo].lonDeg) * t,
        )
        val kmAtCursor = (totalDistanceKm.coerceAtLeast(0.0) * clamped)
        val safeElev = elevationProfileMeters.filter { it.isFinite() }
        val (altText, gradeText) = if (safeElev.size >= 2) {
            val eIdx = clamped * (safeElev.size - 1)
            val eLo = eIdx.toInt().coerceIn(0, safeElev.lastIndex)
            val eHi = (eLo + 1).coerceAtMost(safeElev.lastIndex)
            val eT = eIdx - eLo
            val alt = safeElev[eLo] + (safeElev[eHi] - safeElev[eLo]) * eT
            val prevIdx = (eLo - 1).coerceAtLeast(0)
            val nextIdx = (eHi + 1).coerceAtMost(safeElev.lastIndex)
            val segKm = (totalDistanceKm / (safeElev.size - 1).coerceAtLeast(1)) * (nextIdx - prevIdx).coerceAtLeast(1)
            val grade = if (segKm > 0.01) ((safeElev[nextIdx] - safeElev[prevIdx]) / (segKm * 1000.0)) * 100.0 else 0.0
            val sign = if (grade >= 0.05) "+" else ""
            "${alt.roundToInt()} м" to "$sign${formatDecimalCommaRu(grade, 1)}%"
        } else {
            "—" to "0,0%"
        }
        return ElevationScrubReadout(
            fraction = clamped,
            coordinate = coord,
            distanceKmText = "${formatDecimalCommaRu(kmAtCursor, 1)} км",
            altitudeMetersText = altText,
            gradePercentText = gradeText,
        )
    }

    fun projectQuest(
        metrics: QuestRouteMetrics,
        isRoutingInProgress: Boolean = false,
    ): QuestDisplayProjection {
        val hasRoute = metrics.distanceMeters > 0.0
        val kmText = formatDecimal(metrics.distanceKm, 1)
        val eyebrow = when {
            isRoutingInProgress -> "РАСЧЁТ КВЕСТА · VALHALLA ON-DEVICE"
            hasRoute -> "ВЕЛОКВЕСТ · ${metrics.estimatedMinutes} МИН · ОФЛАЙН ОК"
            else -> "ВЕЛОКВЕСТ · ОФЛАЙН ОК"
        }
        val primaryMeta = if (hasRoute) {
            "$kmText КМ · +${metrics.newHexCount} ГЕКСОВ H3"
        } else {
            "0.0 КМ · ОЖИДАНИЕ МАРШРУТА"
        }
        val secondaryMeta = "VALHALLA · ${metrics.profile.upperTagRu}"
        val startButton = if (hasRoute) {
            "НАЧАТЬ КВЕСТ · ${metrics.estimatedMinutes} МИН"
        } else {
            "НАЧАТЬ КВЕСТ В ТУМАН"
        }
        val gainRounded = metrics.elevationGainMeters.roundToInt()
        val reliefHeader = if (metrics.hasDemData) {
            "+$gainRounded М · МАКС ${formatDecimal(metrics.maxGradePercent, 1)}%"
        } else {
            "НЕТ DEM-ДАННЫХ"
        }
        val reliefPeak = metrics.peakElevationMeters?.let { "${it.roundToInt()} М · ПИК" } ?: "DEM НЕДОСТУПЕН"
        val reliefPeakClean = metrics.peakElevationMeters?.let { "Пик ${it.roundToInt()} м" } ?: ""
        val reliefLeader = if (metrics.hasDemData) {
            "+$gainRounded М · ${metrics.profile.upperTagRu}"
        } else {
            "ПРОФИЛЬ · ${metrics.profile.upperTagRu}"
        }
        return QuestDisplayProjection(
            questTitle = metrics.questTitle,
            questSubtitle = metrics.questSubtitle,
            eyebrowLabel = eyebrow,
            primaryMeta = primaryMeta,
            secondaryMeta = secondaryMeta,
            startButtonLabel = startButton,
            distanceKm = metrics.distanceKm,
            estimatedMinutes = metrics.estimatedMinutes,
            newHexCount = metrics.newHexCount,
            profile = metrics.profile,
            reliefHeaderValue = reliefHeader,
            reliefPeakLabel = reliefPeak,
            reliefPeakCleanLabel = reliefPeakClean,
            reliefLeaderValue = reliefLeader,
            elevationProfileMeters = metrics.elevationProfileMeters,
            hasRoute = hasRoute,
            hasDemData = metrics.hasDemData,
        )
    }

    fun projectManualRouteBuilder(
        state: AtlasMapUiState,
        exportToastMessage: String? = null,
        exportToastTone: TvToastTone = TvToastTone.Info,
    ): ManualRouteBuilderProjection {
        val chips = state.selectedRouteHexes.mapIndexed { idx, hex ->
            ManualRouteHexChipItem(
                number = idx + 1,
                hexId = hex.hexId,
                isUnexplored = hex.isUnexplored,
            )
        }
        val metrics = state.plannedRouteMetrics
        val hasComputedRoute = state.plannedRoute != null && state.selectedRouteHexes.isNotEmpty()
        val metricsHeadline = when {
            state.isRoutingInProgress -> "Расчёт офлайн-маршрута Valhalla…"
            hasComputedRoute && metrics != null -> {
                val kmText = formatDecimal(metrics.distanceKm, 1)
                val newHexNoun = russianNewHexPhrase(metrics.newHexCount)
                val demPart = if (metrics.hasDemData) {
                    " · +${metrics.elevationGainMeters.roundToInt()} м"
                } else {
                    ""
                }
                "$kmText км · ${metrics.estimatedMinutes} мин · +$newHexNoun$demPart"
            }
            hasComputedRoute -> {
                val kmText = formatDecimal((state.plannedRoute?.distanceMeters ?: 0.0) / 1000.0, 1)
                "$kmText км · маршрут готов"
            }
            chips.isEmpty() -> "Тапните 1–5 гексов на карте"
            else -> "Выберите ещё гекс или переключите «Петля»"
        }
        val (statusToast, statusTone) = when (state.manualRouteBuilderStatus) {
            ManualRouteBuilderStatus.LIMIT_REACHED ->
                "Максимум ${ManualHexRoutePlanner.MAX_SELECTED_HEXES} гексов в маршруте" to TvToastTone.Info
            ManualRouteBuilderStatus.OUTSIDE_REGION_PACK ->
                "Точка вне границ активного пака" to TvToastTone.Info
            ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE ->
                "Не удалось определить гекс по координате" to TvToastTone.Error
            ManualRouteBuilderStatus.ROUTE_UNAVAILABLE ->
                "Офлайн-маршрут Valhalla недоступен для этих точек" to TvToastTone.Error
            ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT ->
                "Сначала постройте маршрут для экспорта в .GPX" to TvToastTone.Info
            null -> null to TvToastTone.Info
        }
        val resolvedToast = statusToast ?: exportToastMessage
        val resolvedTone = if (statusToast != null) statusTone else exportToastTone
        val routeTitle = metrics?.questTitle?.takeIf { it.isNotBlank() }
            ?: state.plannedRoute?.name?.takeIf { it.isNotBlank() }
            ?: "Ручной маршрут"

        return ManualRouteBuilderProjection(
            isActive = state.isManualRouteBuilderActive,
            selectedHexes = chips,
            maxHexes = ManualHexRoutePlanner.MAX_SELECTED_HEXES,
            returnToOrigin = state.manualRouteReturnToOrigin,
            isRoutingInProgress = state.isRoutingInProgress,
            hasComputedRoute = hasComputedRoute,
            metricsHeadline = metricsHeadline,
            profileTag = "VALHALLA · ${state.activeBikeProfile.upperTagRu}",
            routeTitle = routeTitle,
            toastMessage = resolvedToast,
            toastTone = resolvedTone,
        )
    }

    private fun russianNewHexPhrase(count: Int): String {
        val abs = count.coerceAtLeast(0)
        val mod100 = abs % 100
        val mod10 = abs % 10
        return when {
            mod100 in 11..14 -> "$abs новых гексов"
            mod10 == 1 -> "$abs новый гекс"
            mod10 in 2..4 -> "$abs новых гекса"
            else -> "$abs новых гексов"
        }
    }

    fun russianHexNounPhrase(count: Int): String {
        val abs = count.coerceAtLeast(0)
        val mod100 = abs % 100
        val mod10 = abs % 10
        return when {
            mod100 in 11..14 -> "$abs гексов"
            mod10 == 1 -> "$abs гекс"
            mod10 in 2..4 -> "$abs гекса"
            else -> "$abs гексов"
        }
    }

    fun computeLiveClimbTelemetry(
        routeProgress: RouteProgress?,
        elevationProfileMeters: List<Double>,
        fallbackTotalRouteMeters: Double = 0.0,
    ): Pair<Double, Int>? {
        val progress = routeProgress ?: return null
        val safeElev = elevationProfileMeters.filter { it.isFinite() }
        if (safeElev.size < 2) return null
        val totalMeters = progress.totalRouteMeters.takeIf { it.isFinite() && it > 20.0 }
            ?: fallbackTotalRouteMeters.takeIf { it.isFinite() && it > 20.0 }
            ?: return null
        val segments = safeElev.size - 1
        val stepMeters = totalMeters / segments.toDouble()
        if (!stepMeters.isFinite() || stepMeters < 1.0) return null

        val fraction = (progress.alongRouteMeters / totalMeters).coerceIn(0.0, 1.0)
        val idx = (fraction * segments).toInt().coerceIn(0, segments - 1)
        val gradePercent = ((safeElev[idx + 1] - safeElev[idx]) / stepMeters) * 100.0
        if (!gradePercent.isFinite() || gradePercent < 3.0) return null

        var endIdx = idx + 1
        while (endIdx < segments) {
            val nextGrade = ((safeElev[endIdx + 1] - safeElev[endIdx]) / stepMeters) * 100.0
            if (!nextGrade.isFinite() || nextGrade < 1.5) break
            endIdx += 1
        }
        val remainingMeters = ((endIdx * stepMeters) - progress.alongRouteMeters)
            .roundToInt()
            .coerceAtLeast(10)
        return gradePercent to remainingMeters
    }

    fun projectRideHud(
        state: ActiveRideHudUiState,
        usePreviewFixtures: Boolean = false,
        liveElapsedMs: Long = 0L,
        questTargetKm: Double? = null,
        plannedRoutePoints: List<GeoCoordinate> = emptyList(),
        lastLiveCoordinate: GeoCoordinate? = null,
        questTitle: String? = null,
        isVoiceEnabled: Boolean = true,
        routeProgress: RouteProgress? = null,
        gpsSignalLostDurationMs: Long = 0L,
        currentGradePercent: Double? = null,
        climbRemainingMeters: Int? = null,
        hasLocationPermission: Boolean = true,
    ): RideHudDisplayProjection {
        val effectiveElapsedMs = maxOf(state.elapsedActiveMs, liveElapsedMs.coerceAtLeast(0L))
        val hasLiveFixes = state.confirmedFixCount > 0 || state.distanceMeters > 0.0
        val hasLiveRide = hasLiveFixes || effectiveElapsedMs > 0L
        val showDemo = !hasLiveRide && usePreviewFixtures
        val distanceKm = when {
            hasLiveFixes -> state.distanceMeters / 1000.0
            showDemo -> 14.20
            else -> 0.0
        }
        val speedKmh = when {
            hasLiveFixes -> (state.currentSpeedMps * 3.6).coerceAtLeast(0.0)
            showDemo && state.phase != RideRecordingPhase.PAUSED -> 23.8
            else -> 0.0
        }
        val newHexes = when {
            hasLiveFixes -> state.newHexCount
            showDemo -> 18
            else -> 0
        }
        val elapsedSeconds = when {
            hasLiveRide -> (effectiveElapsedMs / 1000L).coerceAtLeast(0L)
            showDemo -> 38L * 60L + 4L
            else -> 0L
        }
        val routePolylineTotalKm = if (plannedRoutePoints.size >= 2) {
            var meters = 0.0
            for (idx in 1 until plannedRoutePoints.size) {
                meters += haversineMeters(
                    plannedRoutePoints[idx - 1].latDeg,
                    plannedRoutePoints[idx - 1].lonDeg,
                    plannedRoutePoints[idx].latDeg,
                    plannedRoutePoints[idx].lonDeg,
                )
            }
            (meters / 1000.0).takeIf { it.isFinite() && it > 0.0 }
        } else {
            null
        }
        val resolvedTargetKm = questTargetKm?.takeIf { it.isFinite() && it > 0.0 }
            ?: routePolylineTotalKm
            ?: if (showDemo) QUEST_TARGET_KM else null
        val remainingKm = if (resolvedTargetKm != null) {
            (resolvedTargetKm - distanceKm).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val progress = if (resolvedTargetKm != null && resolvedTargetKm > 0.0) {
            (distanceKm / resolvedTargetKm).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val questScrubberLabel = if (resolvedTargetKm != null) {
            "${formatDecimal(resolvedTargetKm, decimals = 1)} КМ"
        } else {
            "СВОБОДНЫЙ ЗАЕЗД"
        }
        val isPaused = state.phase == RideRecordingPhase.PAUSED
        val notStarted = !state.isRideActive && !state.isSavePending && !usePreviewFixtures
        val isAwaitingGps = !notStarted && !hasLiveFixes && !showDemo && !state.isSavePending
        val fixCount = if (hasLiveFixes || !showDemo) state.confirmedFixCount else 2358

        val statusLabel = when {
            notStarted -> "Запись не началась"
            state.isSavePending && isPaused -> "ПАУЗА · ЗАЕЗД НЕ СОХРАНЁН"
            state.isRerouting -> "ПЕРЕСТРАИВАЮ МАРШРУТ…"
            state.isAutoPaused -> "АВТОПАУЗА · GPS АКТИВЕН"
            isPaused -> "ПАУЗА · WAL 1 ГЦ СОХРАНЁН"
            state.phase == RideRecordingPhase.FINALIZING -> "ФИНАЛИЗАЦИЯ · WAL FSYNC"
            isAwaitingGps -> "ОЖИДАНИЕ GPS · WAL 1 ГЦ ГОТОВ"
            else -> "ЗАПИСЬ · ОФЛАЙН · WAL 1 ГЦ"
        }
        val upcomingOdin = state.nextManeuver
        val hasActiveOrPlannedRoute = state.activeRoute != null || upcomingOdin != null || plannedRoutePoints.size >= 2
        val banner = if (upcomingOdin != null) {
            formatUpcomingOdinBanner(upcomingOdin, state.nextManeuverStreetName, state.nextManeuverRoundaboutExit)
        } else {
            RideHudRouteBannerCalculator.compute(
                plannedRoutePoints = plannedRoutePoints,
                currentLocation = lastLiveCoordinate,
                questTitle = questTitle ?: state.rideTitle,
                routeProgress = routeProgress,
            )
        }

        val isGpsWeakOrLost = gpsSignalLostDurationMs > 5_000L && state.phase == RideRecordingPhase.RECORDING
        val activeClimbGrade = currentGradePercent?.takeIf { it.isFinite() && it >= 3.0 }
        val activeClimbMeters = if (activeClimbGrade != null) climbRemainingMeters?.coerceAtLeast(10) else null
        val hudElapsedClean = formatDurationHhMmSs(elapsedSeconds)
        val hudDistanceClean = "${formatDecimalCommaRu(distanceKm, 1)} км"
        val hudSpeedClean = formatDecimalCommaRu(if (state.isAutoPaused) 0.0 else speedKmh, 1)
        val effectiveRemainingKm = state.remainingRouteMeters?.takeIf { it.isFinite() && it >= 0.0 }?.div(1000.0)
            ?: if (resolvedTargetKm != null && banner.hasPlannedRoute) remainingKm else null
        val hudRemainingClean = if (effectiveRemainingKm != null && hasActiveOrPlannedRoute) {
            "Осталось ${formatDecimalCommaRu(effectiveRemainingKm, 1)} км"
        } else {
            null
        }
        val cleanManeuverDistance = when {
            notStarted -> statusLabel
            state.isRerouting -> "Перестраиваю маршрут…"
            upcomingOdin != null -> formatOdinDistanceLabelRu(upcomingOdin.distanceMeters)
            banner.hasPlannedRoute -> "Через ${banner.distanceText.lowercase(Locale("ru"))}"
            else -> "Запись идёт"
        }
        val cleanManeuverInstruction = when {
            state.isRerouting -> "Расчёт нового офлайн-маршрута Valhalla"
            upcomingOdin != null -> formatOdinInstructionRu(
                maneuver = upcomingOdin,
                streetNameOverride = state.nextManeuverStreetName,
                roundaboutExitOverride = state.nextManeuverRoundaboutExit,
            )
            banner.hasPlannedRoute -> banner.instructionText.lowercase(Locale("ru")).replaceFirstChar { it.titlecase(Locale("ru")) }
            else -> "Свободная поездка"
        }
        val thenManeuverLabel = state.thenManeuver?.let { formatThenManeuverPillRu(it) }
        val thenManeuverIconKind = state.thenManeuver?.let { resolveThenManeuverIconKind(it) }
        val avgSpeedVal = when {
            state.averageSpeedKmh > 0.0 -> state.averageSpeedKmh
            hasLiveFixes && effectiveElapsedMs > 0L -> (distanceKm / (effectiveElapsedMs / 3_600_000.0)).coerceAtLeast(0.0)
            showDemo -> 21.4
            else -> 0.0
        }
        val elevGainRounded = if (hasLiveFixes || !showDemo) {
            state.elevationGainMeters.roundToInt().coerceAtLeast(0)
        } else {
            185
        }

        return RideHudDisplayProjection(
            phase = state.phase,
            isPaused = isPaused,
            isAwaitingGps = isAwaitingGps,
            distanceKmText = formatDecimal(distanceKm, decimals = 2),
            speedKmhText = formatDecimal(speedKmh, decimals = 1),
            newHexesText = String.format(Locale.US, "%03d", newHexes.coerceAtLeast(0)),
            remainingQuestKmText = formatDecimal(remainingKm, decimals = 1),
            elapsedText = formatDurationMmSs(elapsedSeconds),
            progressFraction = progress,
            confirmedFixCountText = formatIntSpaced(fixCount),
            statusChipLabel = statusLabel,
            isMidRideEntitlementProtected = state.isMidRideEntitlementProtected,
            errorMessage = state.errorMessage,
            questScrubberLabel = questScrubberLabel,
            bannerDistanceText = banner.distanceText,
            bannerInstructionText = banner.instructionText,
            bannerDirection = banner.direction,
            hasPlannedRoute = !notStarted && (hasActiveOrPlannedRoute || banner.hasPlannedRoute),
            isVoiceEnabled = isVoiceEnabled,
            canFinishRide = state.phase == RideRecordingPhase.RECORDING || state.phase == RideRecordingPhase.PAUSED || showDemo,
            isSavePending = state.isSavePending && isPaused,
            isGpsWeakOrLost = isGpsWeakOrLost,
            activeClimbGradePercent = activeClimbGrade,
            activeClimbRemainingMeters = activeClimbMeters,
            hudSpeedCleanText = hudSpeedClean,
            hudDistanceCleanText = hudDistanceClean,
            hudRemainingCleanText = hudRemainingClean,
            hudNewHexesCleanText = "+${newHexes.coerceAtLeast(0)}",
            hudElapsedCleanText = hudElapsedClean,
            hudManeuverCleanDistanceText = cleanManeuverDistance,
            hudManeuverCleanInstructionText = cleanManeuverInstruction,
            recordingGuidanceNote = if (notStarted && !hasLocationPermission) "Нет доступа к GPS" else null,
            startActionLabel = when {
                !notStarted -> null
                hasLocationPermission -> "Начать запись"
                else -> "Разрешить геолокацию"
            },
            isRerouting = !notStarted && state.isRerouting,
            isOffRoute = !notStarted && state.isOffRoute,
            isAutoPaused = !notStarted && state.isAutoPaused,
            nextManeuverStreetName = state.nextManeuverStreetName ?: upcomingOdin?.streetName,
            nextManeuverRoundaboutExit = state.nextManeuverRoundaboutExit.takeIf { it > 0 }
                ?: upcomingOdin?.roundaboutExitCount ?: 0,
            thenManeuverText = thenManeuverLabel,
            thenManeuverIcon = thenManeuverIconKind,
            averageSpeedKmhText = "${formatDecimalCommaRu(avgSpeedVal, 1)} км/ч",
            elevationGainMetersText = "+$elevGainRounded м",
        )
    }

    private fun formatUpcomingOdinBanner(
        maneuver: UpcomingManeuver,
        streetNameOverride: String?,
        roundaboutExitOverride: Int,
    ): HudRouteBannerState {
        val direction = when (maneuver.type) {
            RouteManeuverType.TURN_RIGHT,
            RouteManeuverType.KEEP_RIGHT,
            -> HudBannerDirection.TURN_RIGHT
            RouteManeuverType.TURN_LEFT,
            RouteManeuverType.KEEP_LEFT,
            RouteManeuverType.U_TURN,
            -> HudBannerDirection.TURN_LEFT
            RouteManeuverType.ARRIVE_GOAL -> HudBannerDirection.STRAIGHT
        }
        val distText = formatOdinCompactDistanceRu(maneuver.distanceMeters).uppercase(Locale("ru"))
        val instruction = formatOdinInstructionRu(maneuver, streetNameOverride, roundaboutExitOverride)
        return HudRouteBannerState(
            distanceText = distText,
            instructionText = instruction,
            direction = direction,
            hasPlannedRoute = true,
        )
    }

    fun formatOdinDistanceLabelRu(meters: Double): String {
        val compact = formatOdinCompactDistanceRu(meters)
        return "Через $compact"
    }

    fun formatOdinCompactDistanceRu(meters: Double): String {
        val safe = if (meters.isFinite() && meters >= 0.0) meters else 0.0
        return when {
            safe >= 1_000.0 -> "${formatDecimalCommaRu(safe / 1_000.0, 1)} км"
            safe >= 100.0 -> "${((safe / 10.0).roundToInt() * 10)} м"
            else -> "${safe.roundToInt().coerceAtLeast(10)} м"
        }
    }

    fun formatOdinInstructionRu(
        maneuver: UpcomingManeuver,
        streetNameOverride: String? = null,
        roundaboutExitOverride: Int = 0,
    ): String {
        val street = (streetNameOverride ?: maneuver.streetName)?.trim()?.takeIf { it.isNotEmpty() }
        val exitCount = roundaboutExitOverride.takeIf { it > 0 } ?: maneuver.roundaboutExitCount
        if (exitCount > 0 || maneuver.odinType == OdinManeuverType.ROUNDABOUT_ENTER) {
            val base = if (exitCount > 0) "На кольце $exitCount-й съезд" else "Въезд на кольцо"
            return if (street != null) "$base · $street" else base
        }
        val action = when (maneuver.type) {
            RouteManeuverType.TURN_LEFT -> "Налево"
            RouteManeuverType.TURN_RIGHT -> "Направо"
            RouteManeuverType.KEEP_LEFT -> "Держитесь левее"
            RouteManeuverType.KEEP_RIGHT -> "Держитесь правее"
            RouteManeuverType.U_TURN -> "Разворот"
            RouteManeuverType.ARRIVE_GOAL -> "Финиш маршрута"
        }
        return if (street != null && maneuver.type != RouteManeuverType.ARRIVE_GOAL) {
            "$action · $street"
        } else {
            action
        }
    }

    fun resolveThenManeuverIconKind(maneuver: UpcomingManeuver): ThenManeuverIconKind = when {
        maneuver.roundaboutExitCount > 0 || maneuver.odinType == OdinManeuverType.ROUNDABOUT_ENTER ->
            ThenManeuverIconKind.ROUNDABOUT
        maneuver.type == RouteManeuverType.TURN_LEFT || maneuver.type == RouteManeuverType.KEEP_LEFT ->
            ThenManeuverIconKind.TURN_LEFT
        maneuver.type == RouteManeuverType.TURN_RIGHT || maneuver.type == RouteManeuverType.KEEP_RIGHT ->
            ThenManeuverIconKind.TURN_RIGHT
        maneuver.type == RouteManeuverType.U_TURN ->
            ThenManeuverIconKind.U_TURN
        else ->
            ThenManeuverIconKind.STRAIGHT
    }

    fun formatThenManeuverPillRu(maneuver: UpcomingManeuver): String {
        val action = when {
            maneuver.roundaboutExitCount > 0 -> "кольцо (${maneuver.roundaboutExitCount}-й съезд)"
            maneuver.odinType == OdinManeuverType.ROUNDABOUT_ENTER -> "на кольцо"
            maneuver.type == RouteManeuverType.TURN_LEFT -> "налево"
            maneuver.type == RouteManeuverType.TURN_RIGHT -> "направо"
            maneuver.type == RouteManeuverType.KEEP_LEFT -> "левее"
            maneuver.type == RouteManeuverType.KEEP_RIGHT -> "правее"
            maneuver.type == RouteManeuverType.U_TURN -> "разворот"
            else -> "финиш"
        }
        val dist = formatOdinCompactDistanceRu(maneuver.distanceMeters)
        return "Затем $action · $dist"
    }

    private fun formatDurationHhMmSs(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val seconds = safe % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    internal fun postRideRegionName(atlas: AtlasMapUiState): String {
        // Match the denominator selection in both ActiveRideHudViewModel and PostRideSummaryViewModel.
        val packs = atlas.regionPacks
        val basis = packs.firstOrNull { it.isDownloaded && it.isHomePack }
            ?: packs.firstOrNull { it.isDownloaded }
            ?: packs.firstOrNull()
        return basis?.name ?: "Атлас"
    }

    fun projectPostRide(
        state: PostRideSummaryUiState,
        fallbackOverridden: Boolean,
        usePreviewFixtures: Boolean = false,
        regionName: String = "Атлас",
        selectedBikeLabel: String? = null,
    ): PostRideDisplayProjection {
        val ride = state.ride
        val model = state.summaryModel
        val showDemo = ride == null && usePreviewFixtures
        val distanceKm = when {
            model != null -> model.distanceMeters / 1000.0
            ride != null -> ride.distanceMeters / 1000.0
            showDemo -> 18.4
            else -> 0.0
        }
        val isOverridden = state.integrityFlag == IntegrityFlag.USER_OVERRIDDEN_DESCENT ||
            (showDemo && fallbackOverridden)
        val displayHexes = when {
            model != null -> model.newHexesCount
            ride != null -> ride.unlockedHexIds.size
            showDemo -> if (fallbackOverridden) 24 else 21
            else -> 0
        }
        val hasQuarantine = when {
            model != null -> model.hasQuarantinedSegments && !isOverridden
            ride != null -> state.canOverrideDescent
            showDemo -> !fallbackOverridden
            else -> false
        }
        val kmText = formatDecimal(distanceKm, decimals = 1)
        val activeZones = if (showDemo) state.activePrivacyZoneCount.coerceAtLeast(1) else state.activePrivacyZoneCount
        val socialEligible = if (ride != null) state.isSocialShareEligible else showDemo

        val quarantinedTelemetry = ride?.track?.segments
            ?.filter { it.suspectedMotorized }
            ?.takeIf { it.isNotEmpty() }
            ?.let { computeSegmentTelemetry(it) }

        val tailValue = when {
            isOverridden -> "0 КМ · СПУСК ПОДТВЕРЖДЁН"
            hasQuarantine && ride != null && quarantinedTelemetry != null -> {
                val qKm = formatDecimal(quarantinedTelemetry.distanceMeters / 1000.0, decimals = 1)
                if (quarantinedTelemetry.avgSpeedKmh >= 1.0) {
                    "$qKm КМ · ${quarantinedTelemetry.avgSpeedKmh.toInt()} КМ/Ч"
                } else {
                    "$qKm КМ · ${state.quarantinedSegmentCount} СЕГМ."
                }
            }
            hasQuarantine && ride != null -> "${state.quarantinedSegmentCount} СЕГМ. · КАРАНТИН"
            showDemo -> "4.2 КМ · 64 КМ/Ч"
            else -> "0 КМ · ЧИСТЫЙ ТРЕК"
        }

        val quarantinedMessage = when {
            hasQuarantine && ride != null && quarantinedTelemetry != null -> {
                val qKm = formatDecimal(quarantinedTelemetry.distanceMeters / 1000.0, decimals = 1)
                val speedSuffix = if (quarantinedTelemetry.avgSpeedKmh >= 1.0) {
                    " (ср. ${quarantinedTelemetry.avgSpeedKmh.toInt()} км/ч)"
                } else {
                    ""
                }
                "Исключено $qKm км$speedSuffix (${state.quarantinedSegmentCount} сегм.) из Fog of War. Основной заезд ($kmText км) полностью сохранён."
            }
            hasQuarantine && ride != null ->
                "Сегментов в карантине: ${state.quarantinedSegmentCount}. Аномальные участки исключены из Fog of War, основной заезд ($kmText км) сохранён."
            hasQuarantine && showDemo ->
                "Последние 4.2 км (ср. 64 км/ч по ровному профилю SRTM) исключены из Fog of War. Основной заезд ($kmText км) полностью сохранён."
            else -> ""
        }

        val activeDurationMs = model?.activeDurationMs
            ?: ride?.let { (it.endedAtMs - it.startedAtMs).coerceAtLeast(0L) }
            ?: if (showDemo) 52L * 60_000L else 0L
        val totalMinutes = activeDurationMs / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        val activeDurationText = when {
            hours > 0L -> "${hours} ч ${minutes} мин"
            totalMinutes > 0L -> "${minutes} мин"
            activeDurationMs > 0L -> "< 1 мин"
            else -> "0 мин"
        }
        val avgKmh = model?.averageSpeedKmh
            ?: if (distanceKm > 0.0 && activeDurationMs > 0L) distanceKm / (activeDurationMs / 3_600_000.0) else 0.0
        val elevGain = model?.elevationGainMeters?.roundToInt()?.coerceAtLeast(0)
            ?: if (showDemo) 194 else 0
        val cityDeltaText = if (model != null && (model.cityPercentAfter > 0.0 || model.cityPercentBefore > 0.0)) {
            val safeCity = regionName.takeUnless { it == "Нет загруженного пака" } ?: "Атлас"
            val before = formatDecimalCommaRu(model.cityPercentBefore, 1)
            val after = formatDecimalCommaRu(model.cityPercentAfter, 1)
            "$safeCity $before% → $after%"
        } else if (showDemo) {
            "$regionName 18,9% → 19,2%"
        } else {
            null
        }

        return PostRideDisplayProjection(
            rideTitle = ride?.title?.takeIf { it.isNotBlank() }
                ?: model?.defaultTitle?.takeIf { it.isNotBlank() }
                ?: if (showDemo) "Ботанический квартал · Утренний круг" else "Завершённый заезд",
            distanceKmText = kmText,
            unlockedHexCount = displayHexes,
            headerMetricValue = "$kmText КМ · +$displayHexes ГЕКС",
            hasQuarantinedTail = hasQuarantine,
            isDescentOverridden = isOverridden,
            canOverrideDescent = state.canOverrideDescent,
            quarantinedTailValue = tailValue,
            quarantinedMessage = quarantinedMessage,
            isSocialShareEligible = socialEligible,
            activePrivacyZoneCount = activeZones,
            shareHeroText = "+${russianHexNounPhrase(if (showDemo) 24 else displayHexes)} · ${formatDecimalCommaRu(distanceKm, 1)} км",
            privacySummaryText = if (activeZones > 0) {
                "Зона «Дом» скрыта (500 м) · traverse.bike"
            } else {
                "Настройте Privacy Zone · traverse.bike"
            },
            isPreparingExport = state.isPreparingExport,
            hasExportPreview = state.exportPreview != null,
            errorMessage = state.errorMessage,
            rideId = ride?.id ?: model?.rideId,
            activeDurationText = activeDurationText,
            averageSpeedKmhText = "${formatDecimalCommaRu(avgKmh, 1)} км/ч",
            elevationGainMetersText = "+$elevGain м",
            cityDeltaText = cityDeltaText,
            overdueMaintenanceAlert = model?.overdueMaintenanceAlert,
            unlockedAchievementTitles = model?.unlockedAchievements?.map { achievement ->
                when (achievement.pillar) {
                    AchievementPillar.HEX_TOTAL -> "Открыто ${formatIntSpaced(achievement.threshold)} участков"
                    AchievementPillar.TERRITORY_ISLAND -> "Связная зона ${formatIntSpaced(achievement.threshold)} участков"
                    AchievementPillar.REGION_MASTERY -> "Освоено ${achievement.threshold}% региона"
                    AchievementPillar.QUESTS_COMPLETED -> "Выполнено квестов: ${achievement.threshold}"
                }
            }.orEmpty(),
            selectedBikeLabel = selectedBikeLabel,
        )
    }

    fun projectBulkImport(
        state: BulkImportUiState,
        usePreviewFixtures: Boolean = false,
        selectedArchiveName: String? = null,
        activeBikeName: String? = null,
    ): BulkImportDisplayProjection {
        val hasLiveBatch = state.totalCount > 0
        val showDemo = !hasLiveBatch && usePreviewFixtures
        val processed = if (hasLiveBatch) state.processedCount else if (showDemo) 142 else 0
        val total = if (hasLiveBatch) state.totalCount else if (showDemo) 210 else 0
        val progress = when {
            hasLiveBatch -> state.progressFraction.toFloat()
            showDemo -> 0.68f
            else -> 0f
        }
        val pct = (progress * 100f).roundToInt().coerceIn(0, 100)
        val duplicates = if (hasLiveBatch) state.duplicateCount else if (showDemo) 14 else 0
        val unlockedHexCount = if (hasLiveBatch) state.acceptedCount else if (showDemo) 1284 else 0
        val badge = when (state.phase) {
            BulkImportPhase.COMPLETED -> "ГОТОВ"
            BulkImportPhase.CANCELLED -> "ПАУЗА"
            BulkImportPhase.RUNNING -> "$pct%"
            BulkImportPhase.IDLE -> if (showDemo) "68%" else "0%"
        }
        val subtitle = when {
            hasLiveBatch -> "$processed из $total поездок · принято ${state.acceptedCount}, ошибок ${state.failedCount}"
            showDemo -> "142 из 210 поездок · локальный архив"
            else -> "Выберите .gpx, .tcx, .fit или .zip архив через проводник"
        }
        val dedupToast = if (hasLiveBatch || showDemo) {
            "Повторы пропущены автоматически: $duplicates"
        } else {
            "Повторные поездки пропускаются автоматически — дублей не будет"
        }
        val archiveTitle = selectedArchiveName?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (showDemo) "Локальный архив поездок (.zip)" else "Файл не выбран"

        return BulkImportDisplayProjection(
            phase = state.phase,
            progressFraction = progress,
            progressBadgeText = badge,
            subtitleText = subtitle,
            dedupToastText = dedupToast,
            newlyUnlockedHexesText = if (hasLiveBatch) {
                "+$unlockedHexCount поездок"
            } else if (showDemo) {
                "+1 284 участка"
            } else {
                "0 поездок"
            },
            detectedBikeText = activeBikeName?.takeIf { it.isNotBlank() }
                ?: if (showDemo) "Canyon Grizl CF 7" else "Не выбран (создайте в Гараже)",
            quarantinedCountText = if (hasLiveBatch) {
                when {
                    state.quarantinedRideIds.isNotEmpty() -> "${state.quarantinedRideIds.size} на проверке"
                    state.failedCount > 0 -> "${state.failedCount} с ошибкой"
                    else -> "0 на проверке"
                }
            } else if (showDemo) {
                "2 на проверке"
            } else {
                "0 на проверке"
            },
            errorMessage = state.errorMessage,
            archiveTitleText = archiveTitle,
        )
    }

    fun projectPrivacyZone(
        state: PrivacyZoneUiState,
        sliderFractionOverride: Float?,
        selectedCenter: GeoCoordinate?,
        editingPrivacyZoneId: String? = null,
    ): PrivacyZoneDisplayProjection {
        val editingZone = state.zones.find { it.id.value == editingPrivacyZoneId }
        val hasExisting = editingZone != null
        val baseRadius = editingZone?.radiusMeters ?: PrivacyZone.DEFAULT_HOME_RADIUS_METERS
        val resolvedFraction = sliderFractionOverride ?: radiusToFraction(baseRadius)
        val effectiveRadius = sliderFractionOverride?.let(::fractionToRadiusMeters) ?: baseRadius
        val zoneCount = state.zones.size
        val tierSuffix = if (state.accessState.hasProAccess) "PRO" else "FREE"
        val zoneBadge = if (zoneCount == 0) {
            "0 ЗОН ($tierSuffix)"
        } else if (zoneCount == 1) {
            "1 ЗОНА ($tierSuffix)"
        } else {
            "$zoneCount ЗОНЫ ($tierSuffix)"
        }
        val hasConfirmedCenter = hasExisting || selectedCenter != null
        val centerStatusText = when {
            hasExisting -> "Центр зоны «${editingZone?.name ?: "Дом"}» зафиксирован для защиты приватности; вы можете изменить радиус или удалить и создать зону заново"
            selectedCenter != null -> "Точка выбрана на карте"
            else -> "Сдвиньте карту под метку «Дом»"
        }

        val saveIntent = when {
            editingZone != null -> PrivacyZoneIntent.UpdateZone(editingZone.id, editingZone.name, effectiveRadius, editingZone.active)
            editingPrivacyZoneId == null && selectedCenter != null -> PrivacyZoneIntent.CreateZone(
                "Дом", PrivacyZoneKind.HOME, selectedCenter.latDeg, selectedCenter.lonDeg, effectiveRadius,
            )
            else -> null
        }
        return PrivacyZoneDisplayProjection(
            saveIntent = saveIntent,
            center = editingZone?.let { GeoCoordinate(it.effectiveCenterLatDeg, it.effectiveCenterLonDeg) } ?: selectedCenter,
            hasExistingZone = hasExisting,
            activeZoneName = editingZone?.name ?: "Дом",
            zoneBadgeValue = zoneBadge,
            radiusMeters = effectiveRadius,
            radiusSliderFraction = resolvedFraction,
            radiusLabel = formatRadiusMeters(effectiveRadius),
            hasConfirmedCenter = hasConfirmedCenter,
            centerStatusText = centerStatusText,
            canSave = saveIntent != null && !state.isSaving && !state.isLoading,
            isSaving = state.isSaving,
            canCreateMore = state.canCreateMore,
            errorMessage = state.errorMessage,
        )
    }

    fun projectGarage(
        state: BikeGarageUiState,
        chainSliderOverride: Float?,
        usePreviewFixtures: Boolean = false,
        wearOffsetsByBikeId: Map<String, BikeWearOffsets> = emptyMap(),
        padsSliderOverride: Float? = null,
    ): GarageDisplayProjection {
        val activeItem = state.bikes.firstOrNull { it.bike.id == state.activeBikeId } ?: state.bikes.firstOrNull()
        val showDemo = activeItem == null && usePreviewFixtures
        val bikeCount = if (showDemo) 1 else state.bikes.size
        val tierTag = if (state.canManageSecondaryBikes) "PRO" else "FREE"
        val bikeName = activeItem?.bike?.name
            ?: if (showDemo) "Canyon Grizl CF 7" else "Добавьте велосипед"
        val bikeTotalKm = activeItem?.let { (it.computedDistanceMeters / 1000.0).coerceAtLeast(0.0) }
            ?: if (showDemo) 1428.0 else 0.0
        val odometerKm = bikeTotalKm.roundToInt()
        val rideCount = activeItem?.rideCount ?: if (showDemo) 34 else 0
        val activeProfile = activeItem?.let { BikeValhallaProfile.fromBikeBrand(it.bike.brand) }
            ?: if (showDemo) BikeValhallaProfile.LIGHT_GRAVEL else BikeValhallaProfile.CITY
        val persistedOffsets = activeItem?.let { wearOffsetsByBikeId[it.bike.id.value] }

        val chainSchedule = activeItem?.maintenanceStatuses?.firstOrNull {
            it.preset == MaintenanceComponentPreset.CHAIN
        } ?: activeItem?.maintenanceStatuses?.firstOrNull()
        val chainLimitKm = (
            chainSchedule?.schedule?.intervalMeters?.div(1000.0)
                ?: persistedOffsets?.chainLimitKm
                ?: BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM
            ).roundToInt().coerceAtLeast(1)
        val chainFraction = chainSliderOverride
            ?: chainSchedule?.remainingStatus?.bindingWearFraction?.toFloat()?.coerceIn(0f, 1f)
            ?: persistedOffsets?.chainWearFraction(bikeTotalKm)
            ?: if (showDemo) 0.80f else 0f
        val chainKm = (chainFraction * chainLimitKm.toFloat()).roundToInt().coerceIn(0, chainLimitKm)
        val chainRemainingKm = (chainLimitKm - chainKm).coerceAtLeast(0)
        val chainPct = (chainFraction * 100f).roundToInt().coerceIn(0, 100)

        val padsSchedule = activeItem?.maintenanceStatuses?.firstOrNull {
            it.preset == MaintenanceComponentPreset.BRAKE_PADS
        } ?: activeItem?.maintenanceStatuses?.getOrNull(1)
        val padsLimitKm = (
            padsSchedule?.schedule?.intervalMeters?.div(1000.0)
                ?: persistedOffsets?.padsLimitKm
                ?: BikeWearOffsets.DEFAULT_PADS_LIMIT_KM
            ).roundToInt().coerceAtLeast(1)
        val padsFraction = padsSliderOverride
            ?: padsSchedule?.remainingStatus?.bindingWearFraction?.toFloat()?.coerceIn(0f, 1f)
            ?: persistedOffsets?.padsWearFraction(bikeTotalKm)
            ?: if (showDemo) (1100f / 1500f) else 0f
        val padsKm = (padsFraction * padsLimitKm.toFloat()).roundToInt().coerceIn(0, padsLimitKm)
        val padsPct = (padsFraction * 100f).roundToInt().coerceIn(0, 100)

        val projectedComponents = activeItem?.maintenanceStatuses.orEmpty().map { st ->
            projectMaintenanceComponentItem(st)
        }

        val bikePills = state.bikes.map { item ->
            GarageBikePillItem(
                id = item.bike.id,
                name = item.bike.name,
                profile = BikeValhallaProfile.fromBikeBrand(item.bike.brand),
                isPrimary = item.bike.isPrimary,
                odometerKm = (item.computedDistanceMeters / 1000.0).roundToInt(),
                rideCount = item.rideCount,
            )
        }

        val chainRemainingPct = chainSchedule?.remainingPercent ?: (100 - chainPct).coerceIn(0, 100)
        val padsRemainingKm = (padsLimitKm - padsKm).coerceAtLeast(0)
        val padsRemainingPct = padsSchedule?.remainingPercent ?: (100 - padsPct).coerceIn(0, 100)
        val rawChainKm = persistedOffsets?.chainCurrentKm(bikeTotalKm)?.roundToInt() ?: chainKm
        val rawPadsKm = persistedOffsets?.padsCurrentKm(bikeTotalKm)?.roundToInt() ?: padsKm
        val chainOverdueKm = (rawChainKm - chainLimitKm).coerceAtLeast(0)
        val padsOverdueKm = (rawPadsKm - padsLimitKm).coerceAtLeast(0)
        val chainStatusSubtitle = chainSchedule?.let { formatMaintenanceSubtitleRu(it) } ?: when {
            chainOverdueKm > 0 -> "Пробег превышен на ${formatIntSpaced(chainOverdueKm)} км"
            chainRemainingKm <= 0 -> "Пора смазать цепь"
            else -> "Осталось ${formatIntSpaced(chainRemainingKm)} км"
        }
        val padsStatusSubtitle = padsSchedule?.let { formatMaintenanceSubtitleRu(it) } ?: when {
            padsOverdueKm > 0 -> "Пробег превышен на ${formatIntSpaced(padsOverdueKm)} км"
            padsRemainingKm <= 0 -> "Пора заменить колодки"
            else -> "Осталось ${formatIntSpaced(padsRemainingKm)} км"
        }

        return GarageDisplayProjection(
            topBarTitle = "3D-ГАРАЖ · $bikeCount BIKE ($tierTag)",
            bikeName = bikeName,
            bikeOdometerText = "${formatIntSpaced(odometerKm)} КМ",
            rideCount = rideCount,
            chainLabel = "ЦЕПЬ: $chainKm/$chainLimitKm КМ",
            chainPercentText = "$chainPct%",
            chainWearFraction = chainFraction,
            padsLabel = "КОЛОДКИ: $padsKm/$padsLimitKm",
            padsPercentText = "$padsPct%",
            padsWearFraction = padsFraction,
            chainRemainingText = if (chainRemainingKm == 0) "ПОРА СМАЗАТЬ" else "ОСТАЛОСЬ $chainRemainingKm КМ",
            chainScrubberLabel = "$chainKm КМ",
            padsScrubberLabel = "$padsKm КМ",
            isSaving = state.isSaving,
            errorMessage = state.errorMessage,
            bikes = bikePills,
            activeBikeId = activeItem?.bike?.id,
            activeBikeProfile = activeProfile,
            activeBikeIsPrimary = activeItem?.bike?.isPrimary ?: true,
            activeBikeTotalKm = bikeTotalKm,
            components = projectedComponents,
            maintenanceHistory = activeItem?.maintenanceHistory.orEmpty(),
            undoBanner = state.undoBanner,
            proactiveAlert = state.proactiveMaintenanceAlert,
            availablePresets = state.availablePresets,
            canManageSecondaryBikes = state.canManageSecondaryBikes,
            hasBikes = activeItem != null,
            bikeOdometerHumanText = "${formatIntSpaced(odometerKm)} км за всё время",
            chainCurrentKm = chainKm,
            chainLimitKm = chainLimitKm,
            chainRemainingKm = chainRemainingKm,
            chainRemainingPercent = chainRemainingPct,
            chainStatusSubtitleRu = chainStatusSubtitle,
            padsCurrentKm = padsKm,
            padsLimitKm = padsLimitKm,
            padsRemainingKm = padsRemainingKm,
            padsRemainingPercent = padsRemainingPct,
            padsStatusSubtitleRu = padsStatusSubtitle,
        )
    }

    internal fun projectMaintenanceComponentItem(
        status: MaintenanceScheduleStatus,
    ): GarageMaintenanceComponentItem {
        val rem = status.remainingStatus
        val remainingPct = status.remainingPercent.coerceIn(0, 100)
        val wearFrac = rem.bindingWearFraction.toFloat().coerceIn(0f, 1f)
        val isOverdue = remainingPct == 0 ||
            com.traverse.domain.garage.GarageWearHighlightPolicy.evaluatePin(rem.bindingWearFraction).isOverdue
        val highlight = when (status.preset) {
            MaintenanceComponentPreset.CHAIN -> GarageWearComponent.CHAIN
            MaintenanceComponentPreset.BRAKE_PADS -> GarageWearComponent.PADS
            MaintenanceComponentPreset.TIRES -> GarageWearComponent.TIRES
            MaintenanceComponentPreset.CASSETTE -> GarageWearComponent.CASSETTE
            MaintenanceComponentPreset.FORK_SERVICE -> GarageWearComponent.FORK_SERVICE
            else -> null
        }
        return GarageMaintenanceComponentItem(
            scheduleId = status.schedule.id,
            title = status.schedule.componentName,
            preset = status.preset,
            actionLabel = status.actionVerbRu,
            remainingPercent = remainingPct,
            wearFraction = wearFrac,
            isOverdue = isOverdue,
            subtitleRu = formatMaintenanceSubtitleRu(status),
            highlightTarget = highlight,
            notes = status.notes,
        )
    }

    internal fun formatMaintenanceSubtitleRu(status: MaintenanceScheduleStatus): String {
        val rem = status.remainingStatus
        val overdueKm = rem.overdueByKm
        val overdueDays = rem.overdueByDays
        return when {
            overdueKm != null && overdueKm >= 0.5 ->
                "Пробег превышен на ${formatIntSpaced(overdueKm.roundToInt())} км"
            overdueDays != null && overdueDays > 0 ->
                "Просрочено на $overdueDays дн."
            status.remainingPercent == 0 || rem.isThresholdCrossed ->
                "Пора: ${status.actionVerbRu.lowercase(Locale("ru", "RU"))}"
            rem.remainingKm != null && rem.remainingDays != null ->
                "Осталось ${formatIntSpaced(rem.remainingKm!!.roundToInt())} км · или ${rem.remainingDays} дн."
            rem.remainingKm != null ->
                "Осталось ${formatIntSpaced(rem.remainingKm!!.roundToInt())} км"
            rem.remainingDays != null ->
                "Осталось ${rem.remainingDays} дн."
            else ->
                "Ресурс ${status.remainingPercent}%"
        }
    }

    fun formatDatabaseSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe Б"
            safe < 1024L * 1024L -> "${(safe.toDouble() / 1024.0).roundToInt()} КБ"
            else -> "${formatDecimal(safe.toDouble() / (1024.0 * 1024.0), 1)} МБ"
        }
    }

    fun formatImportStorageRow(summary: AtlasDatabaseSummary): String =
        "${formatDatabaseSize(summary.mainDatabaseSizeBytes)} · ${summary.mainRideCount} ЗАЕЗДОВ"

    fun projectTerritoryDashboard(
        evaluation: TerritoryMilestoneEvaluation,
        regionName: String,
        activePrivacyZoneCount: Int,
    ): TerritoryDashboardProjection {
        val safeRegion = regionName.trim().ifEmpty { "Атлас" }
        val masteryInt = evaluation.activePackMasteryPercent.roundToInt().coerceIn(0, 100)
        val reached = TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS.lastOrNull { masteryInt >= it }
        val next = TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS.firstOrNull { masteryInt < it }
        val nextText = when {
            next != null -> "Следующая веха: $next% региона"
            else -> "Веха 90% региона достигнута!"
        }

        val pillars = listOf(
            buildPillarUi(
                pillar = AchievementPillar.HEX_TOTAL,
                titleRu = "Исследователь",
                unitSuffix = " H3",
                items = evaluation.achievementsForPillar(AchievementPillar.HEX_TOTAL),
            ),
            buildPillarUi(
                pillar = AchievementPillar.TERRITORY_ISLAND,
                titleRu = "Остров территории",
                unitSuffix = " H3",
                items = evaluation.achievementsForPillar(AchievementPillar.TERRITORY_ISLAND),
            ),
            buildPillarUi(
                pillar = AchievementPillar.REGION_MASTERY,
                titleRu = "Освоение региона",
                unitSuffix = "%",
                items = evaluation.achievementsForPillar(AchievementPillar.REGION_MASTERY),
            ),
            buildPillarUi(
                pillar = AchievementPillar.QUESTS_COMPLETED,
                titleRu = "Квесты и ритм",
                unitSuffix = "",
                items = evaluation.achievementsForPillar(AchievementPillar.QUESTS_COMPLETED),
            ),
        )

        return TerritoryDashboardProjection(
            regionName = safeRegion,
            shareableHexCount = evaluation.shareableHexCount,
            excludedHealthKitOnlyHexCount = evaluation.excludedHealthKitOnlyHexCount,
            masteryPercentInt = masteryInt,
            masteryProgressFraction = (evaluation.activePackMasteryPercent / 100.0).toFloat().coerceIn(0f, 1f),
            reachedMilestonePercent = reached,
            nextMilestonePercent = next,
            nextMilestoneText = nextText,
            largestIslandCount = evaluation.islandStats.largestIslandCount,
            totalIslandCount = evaluation.islandStats.totalIslandCount,
            unlockedAchievementsCount = evaluation.unlockedAchievements.size,
            totalAchievementsCount = evaluation.achievements.size,
            pillars = pillars,
            activePrivacyZoneCount = activePrivacyZoneCount.coerceAtLeast(0),
            masteryPercentPrecise = evaluation.activePackMasteryPercent.coerceIn(0.0, 100.0),
        )
    }

    private fun buildPillarUi(
        pillar: AchievementPillar,
        titleRu: String,
        unitSuffix: String,
        items: List<com.traverse.domain.territory.MilestoneAchievement>,
    ): TerritoryAchievementPillarUiModel {
        val unlockedCount = items.count { it.isUnlocked }
        val totalCount = items.size
        val percentItems = if (pillar == AchievementPillar.REGION_MASTERY) {
            items.filter { it.code != TerritoryMilestoneEvaluator.CODE_NEW_CHAPTER }
        } else {
            items
        }
        val focusItem = percentItems.firstOrNull { !it.isUnlocked } ?: percentItems.lastOrNull()
        val progressLabel = if (focusItem != null) {
            "${formatIntSpaced(focusItem.currentValue)} / ${formatIntSpaced(focusItem.threshold)}$unitSuffix"
        } else {
            "0"
        }
        val fraction = focusItem?.progressFraction?.toFloat()?.coerceIn(0f, 1f) ?: 0f
        return TerritoryAchievementPillarUiModel(
            pillar = pillar,
            titleRu = titleRu,
            progressLabel = progressLabel,
            badgeSummary = "$unlockedCount/$totalCount",
            progressFraction = fraction,
            unlockedCount = unlockedCount,
            totalCount = totalCount,
        )
    }

    fun projectPaywall(
        state: PaywallUiState,
        catalog: BillingStorefrontCatalog = BillingStorefrontCatalog.offlineDefault(),
    ): PaywallDisplayProjection {
        val annualFormatted = catalog.products[ProductSku.PRO_ANNUAL]?.formattedPrice?.takeIf { it.isNotBlank() }
        val monthlyFormatted = catalog.products[ProductSku.PRO_MONTHLY]?.formattedPrice?.takeIf { it.isNotBlank() }
        val lifetimeFormatted = catalog.products[ProductSku.FOUNDING_LIFETIME]?.formattedPrice?.takeIf { it.isNotBlank() }

        val annualCardPrice = annualFormatted?.let { "$it / год" } ?: "$29.99 / год"
        val monthlyCardPrice = monthlyFormatted?.let { "$it / мес" } ?: "$4.99 / мес"
        val lifetimeCardPrice = lifetimeFormatted?.let { "$it разово" } ?: "$79.99 разово"
        val annualInline = annualFormatted?.let { "$it/год" } ?: "$29.99/год"
        val monthlyInline = monthlyFormatted?.let { "$it/мес" } ?: "$4.99/мес"
        val lifetimeInline = lifetimeFormatted ?: "$79.99"
        val legalAnnual = annualFormatted?.let { "$it/год" } ?: "$29.99/год"

        val ctaLabel = when {
            state.accessState.hasProAccess -> "TraVerse Pro активен"
            state.isPurchasePending -> "Ожидание подтверждения…"
            state.selectedSku == ProductSku.PRO_MONTHLY -> "Начать Pro · $monthlyInline"
            state.selectedSku == ProductSku.FOUNDING_LIFETIME -> "Founding Lifetime · $lifetimeInline"
            else -> "14 дней бесплатно · $annualInline"
        }

        return PaywallDisplayProjection(
            selectedSku = state.selectedSku,
            showFoundingLifetimeOffer = state.showFoundingLifetimeOffer,
            isPurchaseInProgress = state.isPurchaseInProgress,
            isRestoreInProgress = state.isRestoreInProgress,
            isPurchasePending = state.isPurchasePending,
            hasProAccess = state.accessState.hasProAccess,
            showOfflineRecheckBanner = state.showOfflineRecheckBanner,
            remainingFreeSmartQuests = state.remainingFreeSmartQuests,
            primaryCtaLabel = ctaLabel,
            errorMessage = state.errorMessage,
            annualPriceLabel = annualCardPrice,
            monthlyPriceLabel = monthlyCardPrice,
            lifetimePriceLabel = lifetimeCardPrice,
            legalDisclosurePrice = legalAnnual,
        )
    }

    fun parseUserCoordinates(latInput: String, lonInput: String): GeoCoordinate? {
        val lat = latInput.trim().replace(',', '.').toDoubleOrNull() ?: return null
        val lon = lonInput.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (!lat.isFinite() || lat !in -90.0..90.0) return null
        if (!lon.isFinite() || lon !in -180.0..180.0) return null
        return GeoCoordinate(latDeg = lat, lonDeg = lon)
    }

    fun buildStartRideIntent(
        riderId: UuidV7,
        bikeId: UuidV7?,
        plannedRoute: Route?,
        title: String,
        navigationWaypoints: List<GeoCoordinate> = emptyList(),
        bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        routingPreferences: RoutingPreferences = RoutingPreferences.DEFAULT,
    ): ActiveRideHudIntent.StartRide = ActiveRideHudIntent.StartRide(
        riderId = riderId,
        bikeId = bikeId,
        questId = plannedRoute?.id,
        title = title,
        navigationRoute = plannedRoute,
        navigationWaypoints = navigationWaypoints,
        bikeProfile = bikeProfile,
        routingPreferences = routingPreferences,
    )

    // INVARIANT: Apple 5.1.3 — intersect strictly shareable (non-APPLE_HEALTHKIT) hexes against EACH installed pack's TVHX hex_index.bin.zst (bbox fallback only if index absent; fail closed to 0L otherwise so cross-region hexes never inflate mastery % or falsely unlock NEW_CHAPTER).
    suspend fun buildRegionPackExplorationProgress(
        regionPacks: List<RegionPack>,
        activePackId: String?,
        unlockedHexes: Iterable<Hex>,
        countInPackHexIndex: suspend (packId: String, shareableHexIds: Set<HexId>) -> Int?,
        packBBoxResolver: (packId: String) -> RegionPackCatalogBBox? = { null },
        hexCenterResolver: (HexId) -> GeoCoordinate? = { null },
    ): List<RegionPackExplorationProgress> {
        val installedPacks = regionPacks.filter { it.isDownloaded }
        if (installedPacks.isEmpty()) return emptyList()
        val shareableHexIds = LinkedHashSet<HexId>()
        for (hex in unlockedHexes) {
            if (hex.isSocialAndBackupEligible) {
                shareableHexIds.add(hex.id)
            }
        }
        val hexCentersCache = HashMap<HexId, GeoCoordinate?>()
        return installedPacks.map { pack ->
            val isActive = pack.packId == activePackId || (activePackId == null && pack == installedPacks.firstOrNull())
            val inPackCount: Long = if (shareableHexIds.isEmpty()) {
                0L
            } else {
                val indexMatch = countInPackHexIndex(pack.packId, shareableHexIds)
                if (indexMatch != null) {
                    indexMatch.toLong().coerceAtLeast(0L)
                } else {
                    val bbox = packBBoxResolver(pack.packId)
                    if (bbox != null) {
                        var matched = 0L
                        for (hexId in shareableHexIds) {
                            val center = hexCentersCache.getOrPut(hexId) { hexCenterResolver(hexId) }
                            if (center != null && bbox.contains(center)) {
                                matched += 1L
                            }
                        }
                        matched
                    } else {
                        0L
                    }
                }
            }
            RegionPackExplorationProgress(
                packId = pack.packId,
                totalRideableHexCount = pack.totalRideableHexCount,
                unlockedShareableHexCount = inPackCount,
                isActivePack = isActive,
            )
        }
    }

    fun radiusToFraction(radiusMeters: Double): Float {
        val clamped = radiusMeters.coerceIn(PRIVACY_MIN_METERS, PRIVACY_MAX_METERS)
        return ((clamped - PRIVACY_MIN_METERS) / (PRIVACY_MAX_METERS - PRIVACY_MIN_METERS)).toFloat()
    }

    fun fractionToRadiusMeters(fraction: Float): Double {
        val clamped = fraction.coerceIn(0f, 1f)
        val raw = PRIVACY_MIN_METERS + clamped * (PRIVACY_MAX_METERS - PRIVACY_MIN_METERS)
        return (raw / 100.0).roundToInt() * 100.0
    }

    fun formatRadiusMeters(radiusMeters: Double): String {
        val rounded = radiusMeters.roundToInt()
        return if (rounded >= 1000) {
            val km = rounded / 1000.0
            if (rounded % 1000 == 0) "${rounded / 1000} км" else "${formatDecimalCommaRu(km, 1)} км"
        } else {
            "$rounded м"
        }
    }

    fun formatIntSpaced(value: Int): String {
        val raw = value.toString()
        if (raw.length <= 3) return raw
        val sb = StringBuilder()
        var count = 0
        for (idx in raw.length - 1 downTo 0) {
            if (count > 0 && count % 3 == 0 && raw[idx] != '-') {
                sb.append(' ')
            }
            sb.append(raw[idx])
            count++
        }
        return sb.reverse().toString()
    }

    fun formatDecimal(value: Double, decimals: Int): String =
        String.format(Locale.US, "%.${decimals}f", value)

    fun formatDurationMmSs(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val minutes = safe / 60L
        val seconds = safe % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    private data class SegmentTelemetry(
        val distanceMeters: Double,
        val avgSpeedKmh: Double,
    )

    private fun computeSegmentTelemetry(segments: List<TrackSegment>): SegmentTelemetry {
        var totalMeters = 0.0
        var totalDurationMs = 0L
        for (segment in segments) {
            val pts = segment.points
            if (pts.size < 2) continue
            for (i in 1 until pts.size) {
                totalMeters += haversineMeters(
                    pts[i - 1].latDeg,
                    pts[i - 1].lonDeg,
                    pts[i].latDeg,
                    pts[i].lonDeg,
                )
            }
            val dt = (pts.last().timestampMs - pts.first().timestampMs).coerceAtLeast(0L)
            totalDurationMs += dt
        }
        val avgSpeedKmh = if (totalDurationMs > 0L) {
            (totalMeters / (totalDurationMs / 1000.0)) * 3.6
        } else {
            0.0
        }
        return SegmentTelemetry(distanceMeters = totalMeters, avgSpeedKmh = avgSpeedKmh)
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2.0 * r * atan2(sqrt(a), sqrt(1.0 - a))
    }
}
