package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.traverse.app.BuildConfig
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.BikeShowcaseSlot3DReady
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.TraVerseTintedInfoCard
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.io.MilestonePostcardSpec
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.BikeGarageIntentFactory
import com.traverse.app.ui.model.BulkImportDisplayProjection
import com.traverse.app.ui.model.GarageDisplayProjection
import com.traverse.app.ui.model.PrivacyZoneDisplayProjection
import com.traverse.app.ui.model.TerritoryDashboardProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.support.TraVerseLegalLinksRow
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPillSwitcher
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvTactileDock
import com.traverse.designsystem.components.TvTactileScrubber
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.presentation.history.RideHistoryUiState
import com.traverse.presentation.history.RideSourceFilter
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.storage.AtlasDatabaseSummary
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ImportLocalBulkZipScreen(
    bulkImport: BulkImportDisplayProjection,
    databaseSummary: AtlasDatabaseSummary,
    onBackToAtlas: () -> Unit,
    onOpenPrivacyZone: () -> Unit,
    onPickSingleFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val rowState = when (bulkImport.phase) {
        BulkImportPhase.COMPLETED -> TvDownloadRowState.Installed
        BulkImportPhase.CANCELLED -> TvDownloadRowState.OfflineError
        BulkImportPhase.RUNNING -> TvDownloadRowState.Downloading
        BulkImportPhase.IDLE -> TvDownloadRowState.Default
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Данные",
            screenTitle = "Импорт треков",
            onBack = onBackToAtlas,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvInverseHeaderPill(
                title = "ACTIVITY IMPORT · 100% ЛОКАЛЬНО",
                value = "CLEAN-ROOM C++",
            )
            Text(
                text = "Импорт треков и архивов",
                style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "Потоковая распаковка .fit / .gpx / .tcx и Strava/Garmin Bulk ZIP прямо на устройстве — без сервера, без Strava OAuth и без скрейпинга.",
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkSecondary,
            )

            TvDownloadRowCard(
                title = bulkImport.archiveTitleText,
                subtitle = bulkImport.subtitleText,
                actionLabel = bulkImport.progressBadgeText,
                state = rowState,
                progress = bulkImport.progressFraction,
                onActionClick = if (bulkImport.phase != BulkImportPhase.RUNNING) onPickSingleFile else null,
            )

            TvToast(
                message = bulkImport.dedupToastText,
                tone = TvToastTone.Info,
                showIcon = false,
            )

            if (!bulkImport.errorMessage.isNullOrBlank()) {
                TvToast(message = bulkImport.errorMessage, tone = TvToastTone.Error)
            }

            TvLeaderRow(
                label = "НОВЫХ ГЕКСОВ / ЗАЕЗДОВ",
                value = bulkImport.newlyUnlockedHexesText,
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(
                label = "АКТИВНЫЙ ВЕЛОСИПЕД",
                value = bulkImport.detectedBikeText,
                accent = TvLeaderRowAccent.Default,
            )
            TvLeaderRow(
                label = "КАРАНТИН АВТО-СЕГМЕНТОВ",
                value = bulkImport.quarantinedCountText,
                accent = TvLeaderRowAccent.Amber,
            )
            TvLeaderRow(
                label = "ХРАНИЛИЩЕ MAIN.SQLITE",
                value = TraVerseUiProjector.formatImportStorageRow(databaseSummary),
                accent = TvLeaderRowAccent.Default,
            )

            TraVerseTintedInfoCard(
                eyebrow = "ГАЙД BULK ZIP (STRAVA / GARMIN / WAHOO)",
                body = "1. Запроси личный архив в настройках сервиса.\n2. Выбери скачанный .zip или треки через проводник Android (SAF).\n3. Можно свернуть — чекпоинт резюме сохранит прогресс.",
                isBlueInfo = false,
            )

            TvPrimaryButton(
                title = "ВЫБРАТЬ .FIT / .GPX / .TCX / .ZIP",
                onClick = onPickSingleFile,
                state = if (bulkImport.phase == BulkImportPhase.RUNNING) {
                    TvPrimaryButtonState.Loading
                } else {
                    TvPrimaryButtonState.Default
                },
            )
            TvSecondaryButton(
                title = "НАСТРОИТЬ PRIVACY ZONE",
                onClick = onOpenPrivacyZone,
            )
        }
    }
}

@Composable
fun SettingsPrivacyZoneEditScreen(
    privacy: PrivacyZoneDisplayProjection,
    latInput: String,
    lonInput: String,
    privacyStatusMessage: String?,
    privacyStatusTone: TvToastTone,
    onLatInputChange: (String) -> Unit,
    onLonInputChange: (String) -> Unit,
    onUseMapOrPackCenter: () -> Unit,
    onRadiusFractionChange: (Float) -> Unit,
    onSavePrivacyZone: () -> Unit,
    onDeletePrivacyZone: () -> Unit,
    onOpenManualBackup: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Настройки",
            screenTitle = "Зона «${privacy.activeZoneName}»",
            onBack = onBackToAtlas,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            AtlasMapBackdrop(
                style = AtlasBackdropStyle.PRIVACY_ZONE_EDIT,
                privacyRadiusFraction = privacy.radiusSliderFraction,
                privacyCenter = privacy.center,
                privacyRadiusMeters = privacy.radiusMeters,
            )
        }

        TvTactileDock(
            showGrabHandle = false,
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = "ЗАЩИТА АДРЕСА · JITTER",
                value = privacy.zoneBadgeValue,
            )
            Text(
                text = "Зона «${privacy.activeZoneName}» · Радиус ${privacy.radiusLabel.lowercase()}",
                style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.inkPrimary,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Центр круга смещён случайно (persisted jitter), а при каждом экспорте .gpx и открытке добавляется сдвиг 50–150 м и разрыв <trkseg>.",
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
                modifier = Modifier.fillMaxWidth(),
            )

            if (!privacy.hasExistingZone) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    OutlinedTextField(
                        value = latInput,
                        onValueChange = onLatInputChange,
                        label = {
                            Text(
                                text = "Широта (lat)",
                                style = theme.typography.bodyCaption.textStyle,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = theme.typography.bodyMedium.textStyle,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = lonInput,
                        onValueChange = onLonInputChange,
                        label = {
                            Text(
                                text = "Долгота (lon)",
                                style = theme.typography.bodyCaption.textStyle,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = theme.typography.bodyMedium.textStyle,
                        modifier = Modifier.weight(1f),
                    )
                }
                TvSecondaryButton(
                    title = "ИСПОЛЬЗОВАТЬ ЦЕНТР КАРТЫ / ПАКА",
                    onClick = onUseMapOrPackCenter,
                )
                if (!privacy.hasConfirmedCenter) {
                    TvToast(
                        message = "Укажите координаты центра зоны «Дом» ([-90..90], [-180..180]) перед сохранением",
                        tone = TvToastTone.Info,
                    )
                }
            }

            TvTactileScrubber(
                value = privacy.radiusSliderFraction,
                valueLabel = privacy.radiusLabel,
                onValueChange = onRadiusFractionChange,
                contentDescription = "Радиус Privacy Zone",
            )

            if (!privacyStatusMessage.isNullOrBlank()) {
                TvToast(message = privacyStatusMessage, tone = privacyStatusTone)
            }

            if (!privacy.errorMessage.isNullOrBlank()) {
                TvToast(message = privacy.errorMessage, tone = TvToastTone.Error)
            }

            TvLeaderRow(
                label = "ЦЕНТР PRIVACY ZONE",
                value = privacy.centerStatusText,
                accent = if (privacy.hasConfirmedCenter) TvLeaderRowAccent.Cobalt else TvLeaderRowAccent.Amber,
            )
            TvLeaderRow(
                label = "ОТКРЫТКИ И ЭКСПОРТ .GPX",
                value = "АВТО-МАСКИРОВКА ВКЛ",
                accent = TvLeaderRowAccent.Default,
            )
            TvLeaderRow(
                label = "ZERO DATA LOCK-IN",
                value = "АКТИВНА ДАЖЕ НА FREE",
                accent = TvLeaderRowAccent.Default,
            )

            TvPrimaryButton(
                title = "СОХРАНИТЬ PRIVACY ZONE",
                onClick = onSavePrivacyZone,
                state = when {
                    privacy.isSaving -> TvPrimaryButtonState.Loading
                    !privacy.canSave -> TvPrimaryButtonState.Disabled
                    else -> TvPrimaryButtonState.Default
                },
            )
            if (privacy.hasExistingZone) {
                TvSecondaryButton(
                    title = "УДАЛИТЬ ЗОНУ",
                    onClick = onDeletePrivacyZone,
                    state = if (privacy.isSaving) TvSecondaryButtonState.Disabled else TvSecondaryButtonState.Default,
                )
            }
            TvSecondaryButton(
                title = "ПЕРЕЙТИ К .ZIP БЭКАПУ АТЛАСА",
                onClick = onOpenManualBackup,
            )
        }
    }
}

@Composable
fun GarageBikeDetailDefaultScreen(
    garage: GarageDisplayProjection,
    onSelectBike: (UuidV7) -> Unit,
    onOpenAddBike: () -> Unit,
    onOpenEditBike: () -> Unit,
    onSelectValhallaProfile: (BikeValhallaProfile) -> Unit,
    onChainSliderChange: (Float) -> Unit,
    onChainSliderCommit: () -> Unit,
    onPadsSliderChange: (Float) -> Unit,
    onPadsSliderCommit: () -> Unit,
    onResetChainLubrication: () -> Unit,
    onResetPadsWear: () -> Unit = {},
    onRecalculateMileage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "ГАРАЖ",
                    style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = if (garage.hasBikes) {
                        "${garage.bikeOdometerText} · ${garage.rideCount} заездов"
                    } else {
                        "Добавьте велосипед для профиля Valhalla"
                    },
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
            }
            TraVerseCompactChipButton(
                label = "+ БАЙК",
                inverted = true,
                onClick = onOpenAddBike,
            )
        }

        // Bike switcher pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            garage.bikes.forEach { bikeItem ->
                TraVerseCompactChipButton(
                    label = if (bikeItem.isPrimary) "★ ${bikeItem.name}" else bikeItem.name,
                    inverted = bikeItem.id == garage.activeBikeId,
                    onClick = { onSelectBike(bikeItem.id) },
                )
            }
            if (garage.bikes.isEmpty()) {
                TraVerseCompactChipButton(
                    label = "+ ДОБАВИТЬ ПЕРВЫЙ БАЙК",
                    inverted = true,
                    onClick = onOpenAddBike,
                )
            }
        }

        BikeShowcaseSlot3DReady(
            bikeName = garage.bikeName,
            profile = garage.activeBikeProfile,
            odometerText = garage.bikeOdometerText,
            chainWearFraction = garage.chainWearFraction,
            padsWearFraction = garage.padsWearFraction,
        )

        // 1-tap Valhalla routing profile segments
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ПРОФИЛЬ VALHALLA",
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkMuted,
                    )
                    Text(
                        text = garage.activeBikeProfile.upperTagRu,
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.hudMetricAccent,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    BikeValhallaProfile.entries.forEach { profile ->
                        val selected = garage.activeBikeProfile == profile
                        val shortLabel = when (profile) {
                            BikeValhallaProfile.CITY -> "Город"
                            BikeValhallaProfile.LIGHT_GRAVEL -> "Гревел"
                            BikeValhallaProfile.ROAD -> "Шоссе"
                            BikeValhallaProfile.MTB -> "MTB"
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = theme.metrics.touchMin)
                                .semantics { role = Role.Button },
                            shape = RoundedCornerShape(theme.metrics.radiusMd),
                            color = if (selected) theme.colors.surfaceInversePill else theme.colors.surfaceAtlasCard,
                            border = BorderStroke(
                                theme.hairlineBorder,
                                if (selected) theme.colors.borderStrong else theme.colors.borderAtlasSubtle,
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = theme.metrics.touchMin)
                                    .clickable(enabled = garage.hasBikes) { onSelectValhallaProfile(profile) }
                                    .padding(horizontal = theme.metrics.spacingXs),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = shortLabel,
                                    style = theme.typography.monoCapsule.textStyle,
                                    color = if (selected) theme.colors.inkInverse else theme.colors.inkPrimary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Tactile wear scrubbers: Chain (300 km) + Brake Pads (1 500 km) persisted in SQLite maintenance_schedules
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                TvInverseHeaderPill(
                    title = "ОБСЛУЖИВАНИЕ · MAIN.SQLITE",
                    value = garage.chainRemainingText,
                )
                TvLeaderRow(
                    label = garage.chainLabel,
                    value = garage.chainPercentText,
                    accent = TvLeaderRowAccent.Amber,
                )
                TvTactileScrubber(
                    value = garage.chainWearFraction,
                    valueLabel = garage.chainScrubberLabel,
                    onValueChange = onChainSliderChange,
                    onValueChangeFinished = onChainSliderCommit,
                    enabled = garage.hasBikes,
                    contentDescription = "Износ цепи",
                )
                TvLeaderRow(
                    label = garage.padsLabel,
                    value = garage.padsPercentText,
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvTactileScrubber(
                    value = garage.padsWearFraction,
                    valueLabel = garage.padsScrubberLabel,
                    onValueChange = onPadsSliderChange,
                    onValueChangeFinished = onPadsSliderCommit,
                    enabled = garage.hasBikes,
                    contentDescription = "Износ колодок",
                )
                if (garage.hasBikes) {
                    TvSecondaryButton(
                        title = "СМАЗАНО · СБРОСИТЬ ЦЕПЬ В 0 КМ",
                        onClick = onResetChainLubrication,
                    )
                    TvSecondaryButton(
                        title = "СБРОСИТЬ ТО / КОЛОДКИ В 0 КМ",
                        onClick = onResetPadsWear,
                    )
                }
            }
        }

        if (!garage.errorMessage.isNullOrBlank()) {
            TvToast(message = garage.errorMessage, tone = TvToastTone.Error)
        }

        if (garage.hasBikes) {
            TvPrimaryButton(
                title = "ИЗМЕНИТЬ ВЕЛОСИПЕД",
                onClick = onOpenEditBike,
            )
            TvSecondaryButton(
                title = "ПЕРЕСЧИТАТЬ ПРОБЕГ (${garage.rideCount} ЗАЕЗДОВ)",
                onClick = onRecalculateMileage,
            )
        } else {
            TvPrimaryButton(
                title = "ДОБАВИТЬ ВЕЛОСИПЕД",
                onClick = onOpenAddBike,
            )
        }
    }
}

@Composable
fun GarageEditBikeScreen(
    isEditing: Boolean,
    initialBikeName: String,
    initialProfile: BikeValhallaProfile,
    initialIsPrimary: Boolean,
    bikeId: UuidV7?,
    onBack: () -> Unit,
    onSave: (name: String, profile: BikeValhallaProfile, makePrimary: Boolean) -> Unit,
    onDelete: ((UuidV7) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var draftName by remember(bikeId, initialBikeName, isEditing) {
        mutableStateOf(if (isEditing) initialBikeName else "")
    }
    var draftProfile by remember(bikeId, initialProfile, isEditing) {
        mutableStateOf(initialProfile)
    }
    var draftMakePrimary by remember(bikeId, initialIsPrimary, isEditing) {
        mutableStateOf(initialIsPrimary)
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm && bikeId != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = {
                Text(
                    text = "Удалить «$initialBikeName»?",
                    style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Велосипед и его счётчики обслуживания будут удалены из Гаража. Ваши сохранённые заезды и гексы H3 останутся в Атласе.",
                    style = theme.typography.bodyRegular.textStyle,
                    color = theme.colors.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(bikeId)
                    },
                ) {
                    Text(
                        text = "Удалить",
                        style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.accentTimerRed,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.monoLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Гараж",
            screenTitle = if (isEditing) "Редактировать байк" else "Новый байк",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvInverseHeaderPill(
                title = if (isEditing) "ПРОФИЛЬ ВЕЛОСИПЕДА" else "ДОБАВЛЕНИЕ В ГАРАЖ",
                value = draftProfile.upperTagRu,
            )

            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                label = {
                    Text(
                        text = "Название велосипеда",
                        style = theme.typography.bodyCaption.textStyle,
                    )
                },
                singleLine = true,
                textStyle = theme.typography.bodyMedium.textStyle,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = "ПРОФИЛЬ МАРШРУТИЗАЦИИ VALHALLA",
                style = theme.typography.monoCapsule.textStyle,
                color = theme.colors.inkMuted,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                BikeValhallaProfile.entries.forEach { profile ->
                    TraVerseCompactChipButton(
                        label = profile.displayNameRu,
                        inverted = draftProfile == profile,
                        onClick = { draftProfile = profile },
                    )
                }
            }

            if (BikeGarageIntentFactory.shouldShowPrimaryToggleInBikeEditor(
                    isEditing = isEditing,
                    activeBikeIsPrimary = initialIsPrimary,
                )
            ) {
                TvPillSwitcher(
                    leftTitle = "ПО УМОЛЧ.",
                    rightTitle = "ДОПОЛНИТ.",
                    selection = if (draftMakePrimary) TvPillSelection.Left else TvPillSelection.Right,
                    onSelect = { selection ->
                        draftMakePrimary = selection == TvPillSelection.Left
                    },
                )
            }

            TvPrimaryButton(
                title = "СОХРАНИТЬ",
                onClick = {
                    val trimmed = draftName.trim()
                    if (trimmed.isNotEmpty()) {
                        onSave(trimmed, draftProfile, draftMakePrimary)
                    }
                },
                state = if (draftName.trim().isNotEmpty()) TvPrimaryButtonState.Default else TvPrimaryButtonState.Disabled,
            )

            if (isEditing && bikeId != null && onDelete != null) {
                TvSecondaryButton(
                    title = "УДАЛИТЬ ВЕЛОСИПЕД",
                    onClick = { showDeleteConfirm = true },
                )
            }
        }
    }
}

@Composable
fun DataHubScreen(
    rideHistory: RideHistoryUiState,
    territoryDashboard: TerritoryDashboardProjection,
    bulkImport: BulkImportDisplayProjection,
    databaseSummary: AtlasDatabaseSummary,
    backupStatusMessage: String?,
    backupStatusTone: TvToastTone,
    isBackupBusy: Boolean,
    onSelectRideHistorySource: (RideSourceFilter) -> Unit,
    onSelectRideHistoryBike: (UuidV7?) -> Unit,
    onOpenRideDetail: (UuidV7) -> Unit,
    onResetRideHistoryFilters: () -> Unit,
    onOpenMilestonePostcard: () -> Unit,
    onPickImportFiles: () -> Unit,
    onOpenImportDetails: () -> Unit,
    onExportAtlasZip: () -> Unit,
    onRestoreAtlasZip: () -> Unit,
    onOpenBackupDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Text(
            text = "Данные",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )
        Text(
            text = "История заездов, остров территории, достижения по 4 столпам, импорт треков и .zip бэкап Атласа.",
            style = theme.typography.bodyRegular.textStyle,
            color = theme.colors.inkSecondary,
        )

        RideHistoryLedgerSection(
            state = rideHistory,
            onSelectSourceFilter = onSelectRideHistorySource,
            onSelectBikeFilter = onSelectRideHistoryBike,
            onOpenRideDetail = onOpenRideDetail,
            onResetFilters = onResetRideHistoryFilters,
        )

        // Territory Island & 4 Achievement Pillars Dashboard Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                TvInverseHeaderPill(
                    title = "ОСТРОВ TERRITORY · H3 BFS",
                    value = "${territoryDashboard.masteryPercentInt}% · ${territoryDashboard.regionName.uppercase()}",
                )

                // Active region exploration & 25/50/75/90% milestone pills
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = territoryDashboard.nextMilestoneText,
                            style = theme.typography.bodyMedium.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkPrimary,
                        )
                        Text(
                            text = "${TraVerseUiProjector.formatIntSpaced(territoryDashboard.shareableHexCount)} H3",
                            style = theme.typography.monoCapsule.textStyle,
                            color = theme.colors.accentCorridor,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(theme.metrics.spacingSm)
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(theme.colors.surfaceAtlasCard),
                    ) {
                        val barFraction = territoryDashboard.masteryProgressFraction.coerceIn(0f, 1f)
                        if (barFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(barFraction)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                    .background(theme.colors.accentAmber),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS.forEach { threshold ->
                            val reached = territoryDashboard.masteryPercentInt >= threshold
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(theme.metrics.radiusSm),
                                color = if (reached) theme.colors.surfaceInversePill else theme.colors.surfaceAtlasCard,
                                border = BorderStroke(
                                    theme.hairlineBorder,
                                    if (reached) theme.colors.accentAmber else theme.colors.borderAtlasSubtle,
                                ),
                            ) {
                                Text(
                                    text = "$threshold%",
                                    style = theme.typography.monoCapsule.textStyle,
                                    color = if (reached) theme.colors.accentAmber else theme.colors.inkMuted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = theme.metrics.spacingXs),
                                )
                            }
                        }
                    }
                }

                // Largest connected Territory Island stat
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusMd),
                    color = theme.colors.surfaceAtlasCard,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingMd),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        TvLeaderRow(
                            label = "ОСТРОВ ТЕРРИТОРИИ (СВЯЗНЫЙ H3)",
                            value = "${TraVerseUiProjector.formatIntSpaced(territoryDashboard.largestIslandCount)} ГЕКСОВ",
                            accent = TvLeaderRowAccent.Amber,
                        )
                        TvLeaderRow(
                            label = "ВСЕГО ОСТРОВОВ · ДОСТИЖЕНИЯ",
                            value = "${territoryDashboard.totalIslandCount} ОСТР. · ${territoryDashboard.unlockedAchievementsCount}/${territoryDashboard.totalAchievementsCount}",
                            accent = TvLeaderRowAccent.Cobalt,
                        )
                    }
                }

                // 4 Achievement Pillars progress badges
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Text(
                        text = "4 СТОЛПА ДОСТИЖЕНИЙ",
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkMuted,
                    )
                    territoryDashboard.pillars.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        ) {
                            pair.forEach { pillarUi ->
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(theme.metrics.radiusMd),
                                    color = theme.colors.surfaceAtlasCard,
                                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(theme.metrics.spacingSm),
                                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = pillarUi.titleRu,
                                                style = theme.typography.bodyCaption.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                                color = theme.colors.inkPrimary,
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = pillarUi.badgeSummary,
                                                style = theme.typography.monoCapsule.textStyle,
                                                color = if (pillarUi.unlockedCount > 0) theme.colors.accentAmber else theme.colors.inkMuted,
                                            )
                                        }
                                        Text(
                                            text = pillarUi.progressLabel,
                                            style = theme.typography.monoCapsule.textStyle,
                                            color = theme.colors.inkSecondary,
                                            maxLines = 1,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(theme.metrics.spacingXs)
                                                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                                .background(theme.colors.surfaceBase),
                                        ) {
                                            val frac = pillarUi.progressFraction.coerceIn(0f, 1f)
                                            if (frac > 0f) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth(frac)
                                                        .fillMaxHeight()
                                                        .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                                        .background(
                                                            if (pillarUi.unlockedCount > 0) theme.colors.accentAmber else theme.colors.accentCorridor,
                                                        ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                TvPrimaryButton(
                    title = "ОТКРЫТКА ВЕХИ 9:16",
                    onClick = onOpenMilestonePostcard,
                )
            }
        }

        // Local Bulk Import section (Android-honest, zero Apple HealthKit CTA)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvInverseHeaderPill(
                    title = "ИМПОРТ ТРЕКОВ · ANDROID SAF",
                    value = bulkImport.progressBadgeText,
                )
                Text(
                    text = "Распакуйте локальные .fit / .gpx / .tcx или Strava/Garmin Bulk ZIP с автоматической дедупликацией (H3 ≥ 60%).",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvLeaderRow(
                    label = "ПОСЛЕДНИЙ ИМПОРТ",
                    value = bulkImport.newlyUnlockedHexesText,
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvLeaderRow(
                    label = "КАРАНТИН СЕГМЕНТОВ",
                    value = bulkImport.quarantinedCountText,
                    accent = TvLeaderRowAccent.Amber,
                )
                TvPrimaryButton(
                    title = "ИМПОРТ .FIT / .GPX / .TCX / .ZIP",
                    onClick = onPickImportFiles,
                    state = if (bulkImport.phase == BulkImportPhase.RUNNING) {
                        TvPrimaryButtonState.Loading
                    } else {
                        TvPrimaryButtonState.Default
                    },
                )
                TvSecondaryButton(
                    title = "ПОДРОБНЕЕ ОБ ИМПОРТЕ",
                    onClick = onOpenImportDetails,
                )
            }
        }

        // Manual .zip Atlas Backup + live main.sqlite summary
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvInverseHeaderPill(
                    title = "БЭКАП АТЛАСА · MAIN.SQLITE",
                    value = TraVerseUiProjector.formatDatabaseSize(databaseSummary.mainDatabaseSizeBytes),
                )
                TvLeaderRow(
                    label = "ЗАЕЗДЫ В MAIN.SQLITE",
                    value = "${databaseSummary.mainRideCount} RIDE",
                    accent = TvLeaderRowAccent.Default,
                )
                TvLeaderRow(
                    label = "ОТКРЫТЫЕ ГЕКСЫ H3",
                    value = "${TraVerseUiProjector.formatIntSpaced(databaseSummary.unlockedHexCount)} ГЕКСОВ",
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvLeaderRow(
                    label = "ВЕЛОСИПЕДЫ И ЗОНЫ",
                    value = "${databaseSummary.bikeCount} BIKE · ${databaseSummary.activePrivacyZoneCount} ЗОН",
                    accent = TvLeaderRowAccent.Default,
                )
                if (!backupStatusMessage.isNullOrBlank()) {
                    TvToast(message = backupStatusMessage, tone = backupStatusTone)
                }
                TvPrimaryButton(
                    title = "ЭКСПОРТ АТЛАСА (.ZIP)",
                    onClick = onExportAtlasZip,
                    state = if (isBackupBusy) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
                )
                TvSecondaryButton(
                    title = "ВОССТАНОВИТЬ ИЗ .ZIP",
                    onClick = onRestoreAtlasZip,
                    state = if (isBackupBusy) TvSecondaryButtonState.Disabled else TvSecondaryButtonState.Default,
                )
                TvSecondaryButton(
                    title = "ПОДРОБНЕЕ О БЭКАПЕ И SHA-256",
                    onClick = onOpenBackupDetails,
                )
            }
        }
    }
}

@Composable
fun SettingsHubScreen(
    atlas: AtlasDisplayProjection,
    isDarkTheme: Boolean,
    hasProAccess: Boolean,
    onOpenPrivacyZones: () -> Unit,
    onOpenOfflinePacks: () -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    onOpenPaywall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Text(
            text = "Настройки",
            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
            color = theme.colors.inkPrimary,
        )

        // Theme switch (Day / Night) synced across all 4 tabs
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                Text(
                    text = "ТЕМА ОФОРМЛЕНИЯ",
                    style = theme.typography.monoCapsule.textStyle,
                    color = theme.colors.inkMuted,
                )
                TvPillSwitcher(
                    leftTitle = "ДЕНЬ · БУМАГА",
                    rightTitle = "НОЧЬ · ИНДИГО",
                    selection = if (isDarkTheme) TvPillSelection.Right else TvPillSelection.Left,
                    onSelect = { selection ->
                        onToggleDarkTheme(selection == TvPillSelection.Right)
                    },
                )
            }
        }

        // Privacy Zones
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvLeaderRow(
                    label = "ЗОНЫ ПРИВАТНОСТИ",
                    value = if (atlas.activePrivacyZoneCount > 0) "${atlas.activePrivacyZoneCount} АКТИВНО" else "НЕ НАСТРОЕНЫ",
                    accent = if (atlas.activePrivacyZoneCount > 0) TvLeaderRowAccent.Cobalt else TvLeaderRowAccent.Amber,
                )
                Text(
                    text = "Скрытие домашнего адреса на карте, в .gpx и на открытках 9:16 (jitter 50–150 м).",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvSecondaryButton(
                    title = "НАСТРОИТЬ ЗОНЫ ПРИВАТНОСТИ",
                    onClick = onOpenPrivacyZones,
                )
            }
        }

        // Offline Region Packs (accessible in both Light & Dark themes!)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvLeaderRow(
                    label = "ОФЛАЙН-ПАКИ (REGION PACKS)",
                    value = if (atlas.activePackSizeMb > 0) "${atlas.activePackSizeMb} МБ" else "НЕТ ПАКА",
                    accent = TvLeaderRowAccent.Cobalt,
                )
                Text(
                    text = "${atlas.activePackName} · ${atlas.activePackSummary}",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvSecondaryButton(
                    title = "УПРАВЛЕНИЕ ОФЛАЙН-ПАКАМИ И GPX",
                    onClick = onOpenOfflinePacks,
                )
            }
        }

        // TraVerse Pro / Paywall
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasDock,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvLeaderRow(
                    label = "TRAVERSE PRO",
                    value = if (hasProAccess) "АКТИВЕН" else "FREE ТАРИФ",
                    accent = if (hasProAccess) TvLeaderRowAccent.Cobalt else TvLeaderRowAccent.Amber,
                )
                Text(
                    text = "Весь мир офлайн, безлимитные квесты в туман, до 3 зон приватности и неограниченный Гараж. Zero Data Lock-In.",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvPrimaryButton(
                    title = if (hasProAccess) "СТАТУС TRAVERSE PRO" else "ПОПРОБОВАТЬ TRAVERSE PRO",
                    onClick = onOpenPaywall,
                )
            }
        }

        // About app
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusLg),
            color = theme.colors.surfaceAtlasCard,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderAtlasSubtle),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingMd),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            ) {
                TvLeaderRow(
                    label = "О ПРИЛОЖЕНИИ",
                    value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    accent = TvLeaderRowAccent.Default,
                )
                Text(
                    text = "TraVerse · Офлайн-атлас велоисследований. Картография © OpenStreetMap contributors.",
                    style = theme.typography.bodyCaption.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TraVerseLegalLinksRow()
            }
        }
    }
}

@Composable
fun SettingsBackupManualZipScreen(
    databaseSummary: AtlasDatabaseSummary,
    backupStatusMessage: String?,
    backupStatusTone: TvToastTone,
    isBackupBusy: Boolean,
    onBackToAtlas: () -> Unit,
    onExportAtlasZip: () -> Unit,
    onRestoreAtlasZip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Данные",
            screenTitle = "Бэкап Атласа (.zip)",
            onBack = onBackToAtlas,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvInverseHeaderPill(
                title = "АТЛАС-БЭКАП · ОФЛАЙН .ZIP",
                value = "100% ЛОКАЛЬНО",
            )
            Text(
                text = "Ручной бэкап и перенос\nАтласа (.zip)",
                style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.inkPrimary,
            )
            Text(
                text = "Сохрани свой многолетний Атлас на новый телефон через системный проводник Android (SAF) — всегда бесплатно и без облачных подписок.",
                style = theme.typography.bodyRegular.textStyle,
                color = theme.colors.inkSecondary,
            )

            TraVerseTintedInfoCard(
                eyebrow = "БЕЗ ВНЕШНИХ ПДН · 100% ЛОКАЛЬНО",
                body = "Архив собирается строго из main.sqlite (нативные GPS-треки, импорты файлов, Bike, Privacy Zone). При восстановлении кеш открытых гексов H3 пересобирается автоматически.",
                isBlueInfo = true,
            )

            TvLeaderRow(
                label = "ХРАНИЛИЩЕ",
                value = "MAIN.SQLITE · ${TraVerseUiProjector.formatDatabaseSize(databaseSummary.mainDatabaseSizeBytes)}",
                accent = TvLeaderRowAccent.Default,
            )
            TvLeaderRow(
                label = "ЗАЕЗДЫ В MAIN.SQLITE",
                value = "${databaseSummary.mainRideCount} RIDE",
                accent = TvLeaderRowAccent.Default,
            )
            TvLeaderRow(
                label = "ОТКРЫТЫЕ ГЕКСЫ H3",
                value = "${TraVerseUiProjector.formatIntSpaced(databaseSummary.unlockedHexCount)} ГЕКСОВ",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(
                label = "ВЕЛОСИПЕДЫ И PRIVACY ZONE",
                value = "${databaseSummary.bikeCount} BIKE · ${databaseSummary.activePrivacyZoneCount} ЗОН",
                accent = TvLeaderRowAccent.Default,
            )
            TvLeaderRow(
                label = "ЦЕЛОСТНОСТЬ АРХИВА",
                value = "SHA-256 + ZIP-SLIP GUARD",
                accent = TvLeaderRowAccent.Default,
            )

            if (!backupStatusMessage.isNullOrBlank()) {
                TvToast(
                    message = backupStatusMessage,
                    tone = backupStatusTone,
                )
            } else {
                TvToast(
                    message = "Выберите файл через системный SAF для экспорта или восстановления",
                    tone = TvToastTone.Info,
                    showIcon = false,
                )
            }

            TvPrimaryButton(
                title = "ЭКСПОРТИРОВАТЬ АТЛАС (.ZIP)",
                onClick = onExportAtlasZip,
                state = if (isBackupBusy) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
            )
            TvSecondaryButton(
                title = "ВОССТАНОВИТЬ ИЗ .ZIP АРХИВА",
                onClick = onRestoreAtlasZip,
                state = if (isBackupBusy) TvSecondaryButtonState.Disabled else TvSecondaryButtonState.Default,
            )

            TraVerseLegalLinksRow()
        }
    }
}

@Composable
fun DataMilestoneShareCardScreen(
    spec: MilestonePostcardSpec,
    statusMessage: String?,
    statusTone: TvToastTone,
    isRenderingPng: Boolean,
    onShareMilestonePostcard: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Данные",
            screenTitle = "Открытка вехи 9:16",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvInverseHeaderPill(
                title = "TRAVERSE · ВЕХА АТЛАСА",
                value = spec.headerBadgeText,
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(theme.metrics.radiusXl),
                color = theme.colors.surfaceCard,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        val gridColor = theme.colors.borderSubtle
                        val corridorColor = theme.mapFog.corridorStroke
                        val amberColor = theme.colors.accentAmber
                        val haloColor = theme.colors.inkInverse
                        val privacyFill = theme.mapFog.privacyZone
                        val privacyStroke = theme.colors.borderFocus

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val cols = 6
                            val rows = 8
                            for (c in 1 until cols) {
                                val x = w * (c.toFloat() / cols.toFloat())
                                drawLine(color = gridColor, start = Offset(x, 0f), end = Offset(x, h), strokeWidth = 1f)
                            }
                            for (r in 1 until rows) {
                                val y = h * (r.toFloat() / rows.toFloat())
                                drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
                            }

                            val scaleX = w / (PostcardGeometryLayout.POSTCARD_WIDTH_PX - 128f)
                            val scaleY = h / 1144f

                            if (spec.showPrivacyZoneChip) {
                                val markers = spec.constellation.privacyZoneMarkers
                                for (marker in markers) {
                                    val cx = (marker.x - 64f) * scaleX
                                    val cy = (marker.y - 176f) * scaleY
                                    val radius = w * 0.08f
                                    drawCircle(color = privacyFill, radius = radius, center = Offset(cx, cy))
                                    drawCircle(
                                        color = privacyStroke,
                                        radius = radius,
                                        center = Offset(cx, cy),
                                        style = Stroke(
                                            width = 2.5f,
                                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                                        ),
                                    )
                                }
                            }

                            val dotRadius = when {
                                spec.constellation.dots.size <= 30 -> w * 0.028f
                                spec.constellation.dots.size <= 150 -> w * 0.019f
                                else -> w * 0.012f
                            }
                            for (dot in spec.constellation.dots) {
                                val cx = (dot.x - 64f) * scaleX
                                val cy = (dot.y - 176f) * scaleY
                                val r = if (dot.isLargestIsland) dotRadius * 1.1f else dotRadius
                                val path = Path().apply {
                                    for (i in 0 until 6) {
                                        val angle = (PI / 3.0) * i - (PI / 6.0)
                                        val px = cx + (r * cos(angle)).toFloat()
                                        val py = cy + (r * sin(angle)).toFloat()
                                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                                    }
                                    close()
                                }
                                if (dot.isLargestIsland) {
                                    drawPath(
                                        path = path,
                                        color = if (dot.isFrontier) amberColor.copy(alpha = 0.85f) else corridorColor.copy(alpha = 0.78f),
                                    )
                                    drawPath(
                                        path = path,
                                        color = if (dot.isFrontier) amberColor else haloColor,
                                        style = Stroke(width = if (dot.isFrontier) 2.5f else 1.2f),
                                    )
                                } else {
                                    drawPath(path = path, color = corridorColor.copy(alpha = 0.45f))
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(theme.metrics.spacingMd)
                                .clip(RoundedCornerShape(theme.metrics.radiusPill))
                                .background(theme.colors.surfaceInversePill)
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingXs),
                        ) {
                            Text(
                                text = spec.achievementBadgeText,
                                style = theme.typography.monoCapsule.textStyle,
                                color = theme.colors.inkInverse,
                            )
                        }

                        if (spec.showPrivacyZoneChip) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(
                                        start = theme.metrics.spacingMd,
                                        bottom = theme.metrics.touchHudPrimary + theme.metrics.spacingMd,
                                    )
                                    .clip(RoundedCornerShape(theme.metrics.radiusSm))
                                    .background(theme.colors.borderFocus)
                                    .padding(horizontal = theme.metrics.spacingSm, vertical = theme.metrics.spacingXs),
                            ) {
                                Text(
                                    text = "PRIVACY ZONE",
                                    style = theme.typography.monoCapsule.textStyle,
                                    color = theme.colors.inkOnAccent,
                                )
                            }
                        }

                        TvOverlayBadge(
                            leadingText = spec.privacyBadgeText,
                            trailingText = spec.attributionText,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(theme.colors.surfaceDock)
                            .padding(theme.metrics.spacingLg),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = spec.islandStatText,
                            style = theme.typography.headingH1.textStyle.copy(fontWeight = FontWeight.Bold),
                            color = theme.colors.accentAmber,
                            maxLines = 1,
                        )
                        Text(
                            text = spec.headlineText,
                            style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkPrimary,
                        )
                        TvLeaderRow(
                            label = spec.unlockedHexesText,
                            value = "H3 RES 10",
                            accent = TvLeaderRowAccent.Cobalt,
                        )
                        Text(
                            text = spec.privacySummaryText,
                            style = theme.typography.bodyCaption.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                    }
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                TvToast(message = statusMessage, tone = statusTone)
            }

            TvPrimaryButton(
                title = "ПОДЕЛИТЬСЯ",
                onClick = onShareMilestonePostcard,
                state = if (isRenderingPng) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
            )
            TvSecondaryButton(
                title = "ВЕРНУТЬСЯ В ДАННЫЕ",
                onClick = onBack,
            )
        }
    }
}
