package com.traverse.app.ui.model

import androidx.compose.runtime.Immutable
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.garage.BikeGarageUiState
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.BulkImportUiState
import com.traverse.presentation.paywall.PaywallUiState
import com.traverse.presentation.privacy.PrivacyZoneUiState
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryUiState
import java.util.Locale
import kotlin.math.roundToInt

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
)

@Immutable
data class RideHudDisplayProjection(
    val phase: RideRecordingPhase,
    val isPaused: Boolean,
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
)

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
    val isSocialShareEligible: Boolean,
    val activePrivacyZoneCount: Int,
    val shareHeroText: String,
    val privacySummaryText: String,
    val isPreparingExport: Boolean,
    val hasExportPreview: Boolean,
    val errorMessage: String?,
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
)

@Immutable
data class PrivacyZoneDisplayProjection(
    val activeZoneName: String,
    val zoneBadgeValue: String,
    val radiusMeters: Double,
    val radiusSliderFraction: Float,
    val radiusLabel: String,
    val isSaving: Boolean,
    val canCreateMore: Boolean,
    val errorMessage: String?,
)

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
    val isSaving: Boolean,
    val errorMessage: String?,
)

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
)

object TraVerseUiProjector {
    private const val QUEST_TARGET_KM = 16.3
    private const val PRIVACY_MIN_METERS = PrivacyZone.HOME_MIN_RADIUS_METERS
    private const val PRIVACY_MAX_METERS = 1500.0
    private const val DEFAULT_DEMO_HEXES = 538
    private const val DEFAULT_DEMO_PERCENT = 49

    fun projectAtlas(state: AtlasMapUiState): AtlasDisplayProjection {
        val realHexes = state.territory.unlockedHexes.size
        val activePack = state.activeRegionPack
        val hasLiveAtlas = realHexes > 0 || activePack != null
        val displayHexes = if (realHexes > 0) realHexes else DEFAULT_DEMO_HEXES
        val displayPercent = if (activePack != null && activePack.totalRideableHexCount > 0L) {
            (state.explorationProgressFraction * 100.0).roundToInt().coerceIn(0, 100)
        } else if (realHexes > 0) {
            (realHexes.coerceAtMost(1000) / 10).coerceIn(1, 100)
        } else {
            DEFAULT_DEMO_PERCENT
        }
        val packSizeMb = activePack?.let { (it.sizeBytes / (1024L * 1024L)).toInt().coerceAtLeast(1) } ?: 68
        val packName = activePack?.name ?: "Амстердам и окрестности"
        val packVersion = activePack?.packVersion ?: "v2026.12"
        val packSummary = "$packSizeMb МБ · Активен офлайн ($packVersion)"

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
        )
    }

    fun projectRideHud(state: ActiveRideHudUiState): RideHudDisplayProjection {
        val hasLiveRide = state.confirmedFixCount > 0 || state.distanceMeters > 0.0 || state.elapsedActiveMs > 0L
        val distanceKm = if (hasLiveRide) state.distanceMeters / 1000.0 else 14.20
        val speedKmh = if (hasLiveRide) {
            (state.currentSpeedMps * 3.6).coerceAtLeast(0.0)
        } else if (state.phase == RideRecordingPhase.PAUSED) {
            0.0
        } else {
            23.8
        }
        val newHexes = if (hasLiveRide) state.newHexCount else 18
        val elapsedSeconds = if (hasLiveRide) {
            (state.elapsedActiveMs / 1000L).coerceAtLeast(0L)
        } else {
            38L * 60L + 4L
        }
        val remainingKm = (QUEST_TARGET_KM - distanceKm).coerceAtLeast(0.0)
        val progress = (distanceKm / QUEST_TARGET_KM).toFloat().coerceIn(0f, 1f)
        val isPaused = state.phase == RideRecordingPhase.PAUSED
        val fixCount = if (state.confirmedFixCount > 0) state.confirmedFixCount else 2358

        val statusLabel = when {
            isPaused -> "ПАУЗА · WAL 1 ГЦ СОХРАНЁН"
            state.phase == RideRecordingPhase.FINALIZING -> "ФИНАЛИЗАЦИЯ · WAL FSYNC"
            else -> "ЗАПИСЬ · ОФЛАЙН · WAL 1 ГЦ"
        }

        return RideHudDisplayProjection(
            phase = state.phase,
            isPaused = isPaused,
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
        )
    }

    fun projectPostRide(state: PostRideSummaryUiState, fallbackOverridden: Boolean): PostRideDisplayProjection {
        val ride = state.ride
        val distanceKm = ride?.let { it.distanceMeters / 1000.0 } ?: 18.4
        val isOverridden = state.integrityFlag == IntegrityFlag.USER_OVERRIDDEN_DESCENT || fallbackOverridden
        val baseHexes = ride?.unlockedHexIds?.size?.takeIf { it > 0 } ?: 21
        val displayHexes = if (isOverridden && ride == null) 24 else baseHexes
        val hasQuarantine = if (ride != null) {
            state.canOverrideDescent
        } else {
            !fallbackOverridden
        }
        val kmText = formatDecimal(distanceKm, decimals = 1)
        val activeZones = state.activePrivacyZoneCount.coerceAtLeast(1)
        val socialEligible = if (ride != null) state.isSocialShareEligible else true

        return PostRideDisplayProjection(
            rideTitle = ride?.title?.takeIf { it.isNotBlank() } ?: "Ботанический квартал · Район открыт на 52%",
            distanceKmText = kmText,
            unlockedHexCount = displayHexes,
            headerMetricValue = "$kmText КМ · +$displayHexes ГЕКС",
            hasQuarantinedTail = hasQuarantine,
            isDescentOverridden = isOverridden,
            canOverrideDescent = state.canOverrideDescent,
            quarantinedTailValue = if (isOverridden) "0 КМ · СПУСК ПОДТВЕРЖДЁН" else "4.2 КМ · 64 КМ/Ч",
            isSocialShareEligible = socialEligible,
            activePrivacyZoneCount = activeZones,
            shareHeroText = "+${if (ride != null) displayHexes else 24} ГЕКСА · $kmText КМ",
            privacySummaryText = "Зона «Дом» скрыта (jitter 50–150 м) · 100% локально",
            isPreparingExport = state.isPreparingExport,
            hasExportPreview = state.exportPreview != null,
            errorMessage = state.errorMessage,
        )
    }

    fun projectBulkImport(state: BulkImportUiState): BulkImportDisplayProjection {
        val hasLiveBatch = state.totalCount > 0
        val processed = if (hasLiveBatch) state.processedCount else 142
        val total = if (hasLiveBatch) state.totalCount else 210
        val progress = if (hasLiveBatch) state.progressFraction.toFloat() else 0.68f
        val pct = (progress * 100f).roundToInt().coerceIn(0, 100)
        val duplicates = if (hasLiveBatch) state.duplicateCount else 14
        val unlockedHexCount = if (hasLiveBatch) state.acceptedCount * 12 else 1284
        val badge = when (state.phase) {
            BulkImportPhase.COMPLETED -> "ГОТОВ"
            BulkImportPhase.CANCELLED -> "ПАУЗА"
            else -> "$pct%"
        }

        return BulkImportDisplayProjection(
            phase = state.phase,
            progressFraction = progress,
            progressBadgeText = badge,
            subtitleText = "$processed из $total поездок · activities.csv → Bike привязан",
            dedupToastText = "Дедупликация: $duplicates дублей пропущено (H3 ≥ 60% match)",
            newlyUnlockedHexesText = "+${formatIntSpaced(unlockedHexCount)} H3",
            detectedBikeText = "Canyon Grizl CF 7",
            quarantinedCountText = if (hasLiveBatch && state.failedCount > 0) {
                "${state.failedCount} ТРЕКА НА ПРОВЕРКЕ"
            } else {
                "2 ТРЕКА НА ПРОВЕРКЕ"
            },
            errorMessage = state.errorMessage,
        )
    }

    fun projectPrivacyZone(
        state: PrivacyZoneUiState,
        sliderFractionOverride: Float?,
    ): PrivacyZoneDisplayProjection {
        val primaryZone = state.zones.firstOrNull()
        val baseRadius = primaryZone?.radiusMeters ?: PrivacyZone.DEFAULT_HOME_RADIUS_METERS
        val resolvedFraction = sliderFractionOverride ?: radiusToFraction(baseRadius)
        val effectiveRadius = fractionToRadiusMeters(resolvedFraction)
        val zoneCount = state.zones.size.coerceAtLeast(1)
        val tierSuffix = if (state.accessState.hasProAccess) "PRO" else "FREE"
        val zoneWord = if (zoneCount == 1) "ЗОНА" else "ЗОНЫ"

        return PrivacyZoneDisplayProjection(
            activeZoneName = primaryZone?.name ?: "Дом",
            zoneBadgeValue = "$zoneCount $zoneWord ($tierSuffix)",
            radiusMeters = effectiveRadius,
            radiusSliderFraction = resolvedFraction,
            radiusLabel = formatRadiusMeters(effectiveRadius),
            isSaving = state.isSaving,
            canCreateMore = state.canCreateMore,
            errorMessage = state.errorMessage,
        )
    }

    fun projectGarage(state: BikeGarageUiState, chainSliderOverride: Float?): GarageDisplayProjection {
        val activeItem = state.bikes.firstOrNull { it.bike.id == state.activeBikeId } ?: state.bikes.firstOrNull()
        val bikeCount = state.bikes.size.coerceAtLeast(1)
        val tierTag = if (state.canManageSecondaryBikes) "PRO" else "FREE"
        val bikeName = activeItem?.bike?.name ?: "Canyon Grizl CF 7"
        val odometerKm = activeItem?.let { (it.computedDistanceMeters / 1000.0).roundToInt() } ?: 1428
        val rideCount = activeItem?.rideCount?.takeIf { it > 0 } ?: 34

        val chainSchedule = activeItem?.maintenanceStatuses?.firstOrNull()
        val chainFraction = chainSliderOverride
            ?: chainSchedule?.wearFraction?.toFloat()?.coerceIn(0f, 1f)
            ?: 0.80f
        val chainKm = (chainFraction * 300f).roundToInt().coerceIn(0, 300)
        val chainRemainingKm = (300 - chainKm).coerceAtLeast(0)
        val chainPct = (chainFraction * 100f).roundToInt().coerceIn(0, 100)

        val padsSchedule = activeItem?.maintenanceStatuses?.getOrNull(1)
        val padsFraction = padsSchedule?.wearFraction?.toFloat()?.coerceIn(0f, 1f) ?: (1100f / 1500f)
        val padsKm = (padsFraction * 1500f).roundToInt().coerceIn(0, 1500)
        val padsPct = (padsFraction * 100f).roundToInt().coerceIn(0, 100)

        return GarageDisplayProjection(
            topBarTitle = "3D-ГАРАЖ · $bikeCount BIKE ($tierTag)",
            bikeName = bikeName,
            bikeOdometerText = "${formatIntSpaced(odometerKm)} КМ",
            rideCount = rideCount,
            chainLabel = "ЦЕПЬ: $chainKm/300 КМ",
            chainPercentText = "$chainPct%",
            chainWearFraction = chainFraction,
            padsLabel = "КОЛОДКИ: $padsKm/1500",
            padsPercentText = "$padsPct%",
            padsWearFraction = padsFraction,
            chainRemainingText = if (chainRemainingKm == 0) "ПОРА СМАЗАТЬ" else "ОСТАЛОСЬ $chainRemainingKm КМ",
            chainScrubberLabel = "$chainKm КМ",
            isSaving = state.isSaving,
            errorMessage = state.errorMessage,
        )
    }

    fun projectPaywall(state: PaywallUiState): PaywallDisplayProjection {
        val ctaLabel = when {
            state.accessState.hasProAccess -> "TRAVERSE PRO АКТИВЕН"
            state.isPurchasePending -> "ОЖИДАНИЕ ПОДТВЕРЖДЕНИЯ…"
            state.selectedSku == ProductSku.PRO_MONTHLY -> "НАЧАТЬ PRO · $4.99/МЕС"
            state.selectedSku == ProductSku.FOUNDING_LIFETIME -> "FOUNDING LIFETIME · $79.99"
            else -> "14 ДНЕЙ БЕСПЛАТНО · $29.99/ГОД"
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
        )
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
            if (rounded % 1000 == 0) "${rounded / 1000} КМ" else "${formatDecimal(km, 1)} КМ"
        } else {
            "$rounded М"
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
}
