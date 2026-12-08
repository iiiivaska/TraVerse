package com.traverse.app.ui.model

import androidx.compose.runtime.Immutable
import com.traverse.app.di.BillingStorefrontCatalog
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.domain.model.TrackSegment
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
    val quarantinedMessage: String,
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
    val annualPriceLabel: String = "$29.99 / год",
    val monthlyPriceLabel: String = "$4.99 / мес",
    val lifetimePriceLabel: String = "$79.99 разово",
    val legalDisclosurePrice: String = "$29.99/год",
)

object TraVerseUiProjector {
    private const val QUEST_TARGET_KM = 16.3
    private const val PRIVACY_MIN_METERS = PrivacyZone.HOME_MIN_RADIUS_METERS
    private const val PRIVACY_MAX_METERS = 1500.0
    private const val PREVIEW_ATLAS_HEXES = 538
    private const val PREVIEW_ATLAS_PERCENT = 49

    fun projectAtlas(
        state: AtlasMapUiState,
        usePreviewFixtures: Boolean = false,
    ): AtlasDisplayProjection {
        val realHexes = state.territory.unlockedHexes.size
        val activePack = state.activeRegionPack
        val hasLiveAtlas = realHexes > 0 || activePack != null
        val displayHexes = if (realHexes > 0 || !usePreviewFixtures) realHexes else PREVIEW_ATLAS_HEXES
        val displayPercent = when {
            activePack != null && activePack.totalRideableHexCount > 0L ->
                (state.explorationProgressFraction * 100.0).roundToInt().coerceIn(0, 100)
            realHexes > 0 ->
                (realHexes.coerceAtMost(1000) / 10).coerceIn(1, 100)
            usePreviewFixtures -> PREVIEW_ATLAS_PERCENT
            else -> 0
        }
        val packSizeMb = activePack?.let { (it.sizeBytes / (1024L * 1024L)).toInt().coerceAtLeast(1) }
            ?: if (usePreviewFixtures) 68 else 0
        val packName = activePack?.name
            ?: if (usePreviewFixtures) "Амстердам и окрестности" else "Нет загруженного пака"
        val packSummary = if (activePack != null) {
            "$packSizeMb МБ · Активен офлайн (${activePack.packVersion})"
        } else if (usePreviewFixtures) {
            "68 МБ · Активен офлайн (v2026.12)"
        } else {
            "Загрузите Region Pack для офлайн-маршрутов"
        }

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

    fun projectRideHud(
        state: ActiveRideHudUiState,
        usePreviewFixtures: Boolean = false,
    ): RideHudDisplayProjection {
        val hasLiveRide = state.confirmedFixCount > 0 || state.distanceMeters > 0.0 || state.elapsedActiveMs > 0L
        val showDemo = !hasLiveRide && usePreviewFixtures
        val distanceKm = when {
            hasLiveRide -> state.distanceMeters / 1000.0
            showDemo -> 14.20
            else -> 0.0
        }
        val speedKmh = when {
            hasLiveRide -> (state.currentSpeedMps * 3.6).coerceAtLeast(0.0)
            showDemo && state.phase != RideRecordingPhase.PAUSED -> 23.8
            else -> 0.0
        }
        val newHexes = when {
            hasLiveRide -> state.newHexCount
            showDemo -> 18
            else -> 0
        }
        val elapsedSeconds = when {
            hasLiveRide -> (state.elapsedActiveMs / 1000L).coerceAtLeast(0L)
            showDemo -> 38L * 60L + 4L
            else -> 0L
        }
        val remainingKm = if (hasLiveRide || showDemo) {
            (QUEST_TARGET_KM - distanceKm).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val progress = if (hasLiveRide || showDemo) {
            (distanceKm / QUEST_TARGET_KM).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val isPaused = state.phase == RideRecordingPhase.PAUSED
        val isAwaitingGps = !hasLiveRide && !showDemo
        val fixCount = if (hasLiveRide || !showDemo) state.confirmedFixCount else 2358

        val statusLabel = when {
            isPaused -> "ПАУЗА · WAL 1 ГЦ СОХРАНЁН"
            state.phase == RideRecordingPhase.FINALIZING -> "ФИНАЛИЗАЦИЯ · WAL FSYNC"
            isAwaitingGps -> "ОЖИДАНИЕ GPS · WAL 1 ГЦ ГОТОВ"
            else -> "ЗАПИСЬ · ОФЛАЙН · WAL 1 ГЦ"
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
        )
    }

    fun projectPostRide(
        state: PostRideSummaryUiState,
        fallbackOverridden: Boolean,
        usePreviewFixtures: Boolean = false,
    ): PostRideDisplayProjection {
        val ride = state.ride
        val showDemo = ride == null && usePreviewFixtures
        val distanceKm = when {
            ride != null -> ride.distanceMeters / 1000.0
            showDemo -> 18.4
            else -> 0.0
        }
        val isOverridden = state.integrityFlag == IntegrityFlag.USER_OVERRIDDEN_DESCENT ||
            (showDemo && fallbackOverridden)
        val displayHexes = when {
            ride != null -> ride.unlockedHexIds.size
            showDemo -> if (fallbackOverridden) 24 else 21
            else -> 0
        }
        val hasQuarantine = when {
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
                "Исключено $qKm км$speedSuffix (${state.quarantinedSegmentCount} сегм.) из Fog of War. Основной заезд ($kmText км · +$displayHexes гекс) полностью сохранён."
            }
            hasQuarantine && ride != null ->
                "Сегментов в карантине: ${state.quarantinedSegmentCount}. Аномальные участки исключены из Fog of War, основной заезд ($kmText км · +$displayHexes гекс) сохранён."
            hasQuarantine && showDemo ->
                "Последние 4.2 км (ср. 64 км/ч по ровному профилю SRTM) исключены из Fog of War. Основной заезд ($kmText км · +$displayHexes гекс) полностью сохранён."
            else -> ""
        }

        return PostRideDisplayProjection(
            rideTitle = ride?.title?.takeIf { it.isNotBlank() }
                ?: if (showDemo) "Ботанический квартал · Район открыт на 52%" else "Завершённый заезд",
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
            shareHeroText = "+${if (showDemo) 24 else displayHexes} ГЕКСА · $kmText КМ",
            privacySummaryText = if (activeZones > 0) {
                "Зона «Дом» скрыта (jitter 50–150 м) · 100% локально"
            } else {
                "Настройте Privacy Zone для скрытия старта/финиша"
            },
            isPreparingExport = state.isPreparingExport,
            hasExportPreview = state.exportPreview != null,
            errorMessage = state.errorMessage,
        )
    }

    fun projectBulkImport(
        state: BulkImportUiState,
        usePreviewFixtures: Boolean = false,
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
            showDemo -> "142 из 210 поездок · activities.csv → Bike привязан"
            else -> "Выберите .gpx, .tcx, .fit или .zip архив через проводник"
        }
        val dedupToast = if (hasLiveBatch || showDemo) {
            "Дедупликация: $duplicates дублей пропущено (H3 ≥ 60% match)"
        } else {
            "Дедупликация активна: повторные треки (H3 ≥ 60%) не создадут дублей"
        }

        return BulkImportDisplayProjection(
            phase = state.phase,
            progressFraction = progress,
            progressBadgeText = badge,
            subtitleText = subtitle,
            dedupToastText = dedupToast,
            newlyUnlockedHexesText = if (hasLiveBatch) {
                "+$unlockedHexCount RIDE"
            } else if (showDemo) {
                "+1 284 H3"
            } else {
                "0 RIDE"
            },
            detectedBikeText = if (showDemo) "Canyon Grizl CF 7" else "По умолчанию (Гараж)",
            quarantinedCountText = if (hasLiveBatch) {
                when {
                    state.quarantinedRideIds.isNotEmpty() -> "${state.quarantinedRideIds.size} НА ПРОВЕРКЕ"
                    state.failedCount > 0 -> "${state.failedCount} С ОШИБКОЙ"
                    else -> "0 НА ПРОВЕРКЕ"
                }
            } else if (showDemo) {
                "2 ТРЕКА НА ПРОВЕРКЕ"
            } else {
                "0 НА ПРОВЕРКЕ"
            },
            errorMessage = state.errorMessage,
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
            hasExisting -> "ЦЕНТР ЗАФИКСИРОВАН (JITTER СОХРАНЁН)"
            selectedCenter != null -> "ЦЕНТР ВЫБРАН ПОЛЬЗОВАТЕЛЕМ"
            else -> "УКАЖИТЕ ЦЕНТР НА КАРТЕ ИЛИ ВВЕДИТЕ КООРДИНАТЫ"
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
    ): GarageDisplayProjection {
        val activeItem = state.bikes.firstOrNull { it.bike.id == state.activeBikeId } ?: state.bikes.firstOrNull()
        val showDemo = activeItem == null && usePreviewFixtures
        val bikeCount = if (showDemo) 1 else state.bikes.size
        val tierTag = if (state.canManageSecondaryBikes) "PRO" else "FREE"
        val bikeName = activeItem?.bike?.name
            ?: if (showDemo) "Canyon Grizl CF 7" else "Основной велосипед"
        val odometerKm = activeItem?.let { (it.computedDistanceMeters / 1000.0).roundToInt() }
            ?: if (showDemo) 1428 else 0
        val rideCount = activeItem?.rideCount ?: if (showDemo) 34 else 0

        val chainSchedule = activeItem?.maintenanceStatuses?.firstOrNull()
        val chainFraction = chainSliderOverride
            ?: chainSchedule?.wearFraction?.toFloat()?.coerceIn(0f, 1f)
            ?: if (showDemo) 0.80f else 0f
        val chainKm = (chainFraction * 300f).roundToInt().coerceIn(0, 300)
        val chainRemainingKm = (300 - chainKm).coerceAtLeast(0)
        val chainPct = (chainFraction * 100f).roundToInt().coerceIn(0, 100)

        val padsSchedule = activeItem?.maintenanceStatuses?.getOrNull(1)
        val padsFraction = padsSchedule?.wearFraction?.toFloat()?.coerceIn(0f, 1f)
            ?: if (showDemo) (1100f / 1500f) else 0f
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
        val annualInline = annualFormatted?.let { "$it/ГОД" } ?: "$29.99/ГОД"
        val monthlyInline = monthlyFormatted?.let { "$it/МЕС" } ?: "$4.99/МЕС"
        val lifetimeInline = lifetimeFormatted ?: "$79.99"
        val legalAnnual = annualFormatted?.let { "$it/год" } ?: "$29.99/год"

        val ctaLabel = when {
            state.accessState.hasProAccess -> "TRAVERSE PRO АКТИВЕН"
            state.isPurchasePending -> "ОЖИДАНИЕ ПОДТВЕРЖДЕНИЯ…"
            state.selectedSku == ProductSku.PRO_MONTHLY -> "НАЧАТЬ PRO · $monthlyInline"
            state.selectedSku == ProductSku.FOUNDING_LIFETIME -> "FOUNDING LIFETIME · $lifetimeInline"
            else -> "14 ДНЕЙ БЕСПЛАТНО · $annualInline"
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
