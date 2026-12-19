package com.traverse.app.ui.flows

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.GarageDioramaBackdrop
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseDockActionChip
import com.traverse.app.ui.components.TraVerseTintedInfoCard
import com.traverse.app.ui.model.BulkImportDisplayProjection
import com.traverse.app.ui.model.GarageDisplayProjection
import com.traverse.app.ui.model.PrivacyZoneDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.support.TraVerseLegalLinksRow
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvFloatingBarAction
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPillSwitcher
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvProfileMetricItem
import com.traverse.designsystem.components.TvProfileMetricTone
import com.traverse.designsystem.components.TvProfileSummaryCard
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvTactileDock
import com.traverse.designsystem.components.TvTactileScrubber
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.TvTopFloatingBar
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.storage.AtlasDatabaseSummary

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
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        TvTopFloatingBar(
            title = "← К АТЛАСУ",
            onChipClick = onBackToAtlas,
            actions = listOf(
                TvFloatingBarAction("atlas", TvIcon.Layers, "К атласу", onBackToAtlas),
            ),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.safeAreaSide),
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
                title = "НАСТРОИТЬ PRIVACY ZONE",
                onClick = onOpenPrivacyZone,
            )
            TvSecondaryButton(
                title = "ДОБАВИТЬ .FIT / .GPX / .TCX / .ZIP",
                onClick = onPickSingleFile,
                state = if (bulkImport.phase == BulkImportPhase.RUNNING) {
                    TvSecondaryButtonState.Disabled
                } else {
                    TvSecondaryButtonState.Default
                },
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

            TvTopFloatingBar(
                title = "PRIVACY ZONE · ${privacy.activeZoneName.uppercase()}",
                onChipClick = onBackToAtlas,
                actions = listOf(
                    TvFloatingBarAction("layers", TvIcon.Layers, "К атласу", onBackToAtlas),
                    TvFloatingBarAction("recenter", TvIcon.Recenter, "Центр карты", onUseMapOrPackCenter),
                ),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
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
    onAddBike: (name: String, profile: BikeValhallaProfile, makePrimary: Boolean) -> Unit,
    onUpdateBike: (bikeId: UuidV7, name: String, profile: BikeValhallaProfile, makePrimary: Boolean) -> Unit,
    onDeleteBike: (UuidV7) -> Unit,
    onChainSliderChange: (Float) -> Unit,
    onChainSliderCommit: () -> Unit,
    onResetChainLubrication: () -> Unit,
    onRecalculateMileage: () -> Unit,
    onOpenManualBackup: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var activeTab by remember { mutableStateOf(TvPillSelection.Left) }
    var showBikeEditor by remember { mutableStateOf(false) }
    var editingBikeId by remember { mutableStateOf<UuidV7?>(null) }
    var draftBikeName by remember { mutableStateOf("") }
    var draftBikeProfile by remember { mutableStateOf(BikeValhallaProfile.CITY) }
    var draftMakePrimary by remember { mutableStateOf(true) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val openAddBikeDialog: () -> Unit = {
        editingBikeId = null
        draftBikeName = ""
        draftBikeProfile = BikeValhallaProfile.CITY
        draftMakePrimary = garage.bikes.isEmpty()
        showBikeEditor = true
    }

    val openEditBikeDialog: () -> Unit = {
        val activeId = garage.activeBikeId
        if (activeId != null) {
            editingBikeId = activeId
            draftBikeName = garage.bikeName
            draftBikeProfile = garage.activeBikeProfile
            draftMakePrimary = garage.activeBikeIsPrimary
            showBikeEditor = true
        }
    }

    if (showBikeEditor) {
        val isEditing = editingBikeId != null
        AlertDialog(
            onDismissRequest = { showBikeEditor = false },
            title = {
                Text(
                    text = if (isEditing) "Изменить велосипед" else "Новый велосипед",
                    style = theme.typography.headingH2.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    OutlinedTextField(
                        value = draftBikeName,
                        onValueChange = { draftBikeName = it },
                        label = {
                            Text(
                                text = "Название",
                                style = theme.typography.bodyCaption.textStyle,
                            )
                        },
                        singleLine = true,
                        textStyle = theme.typography.bodyMedium.textStyle,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "ПРОФИЛЬ VALHALLA",
                        style = theme.typography.monoCapsule.textStyle,
                        color = theme.colors.inkMuted,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        BikeValhallaProfile.entries.forEach { profile ->
                            TraVerseCompactChipButton(
                                label = profile.displayNameRu,
                                inverted = draftBikeProfile == profile,
                                onClick = { draftBikeProfile = profile },
                            )
                        }
                    }
                    if (com.traverse.app.ui.model.BikeGarageIntentFactory.shouldShowPrimaryToggleInBikeEditor(
                            isEditing = isEditing,
                            activeBikeIsPrimary = garage.activeBikeIsPrimary,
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
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draftBikeName.trim().isNotEmpty(),
                    onClick = {
                        val trimmed = draftBikeName.trim()
                        if (trimmed.isNotEmpty()) {
                            val targetId = editingBikeId
                            if (targetId != null) {
                                onUpdateBike(targetId, trimmed, draftBikeProfile, draftMakePrimary)
                            } else {
                                onAddBike(trimmed, draftBikeProfile, draftMakePrimary)
                            }
                            showBikeEditor = false
                        }
                    },
                ) {
                    Text(
                        text = "Сохранить",
                        style = theme.typography.monoLabel.textStyle.copy(fontWeight = FontWeight.Bold),
                        color = theme.colors.accentCorridor,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBikeEditor = false }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.monoLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            },
        )
    }

    if (showDeleteConfirm && garage.activeBikeId != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = {
                Text(
                    text = "Удалить «${garage.bikeName}»?",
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
                        val targetId = garage.activeBikeId
                        showDeleteConfirm = false
                        onDeleteBike(targetId)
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            GarageDioramaBackdrop()

            TvTopFloatingBar(
                title = garage.topBarTitle,
                onChipClick = onBackToAtlas,
                actions = listOf(
                    TvFloatingBarAction("layers", TvIcon.Layers, "К атласу", onBackToAtlas),
                    TvFloatingBarAction("recenter", TvIcon.Recenter, "Пересчитать пробег", onRecalculateMileage),
                ),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd),
            )
        }

        TvTactileDock(
            showGrabHandle = false,
            modifier = Modifier.navigationBarsPadding(),
        ) {
            TvInverseHeaderPill(
                title = garage.bikeName.uppercase(),
                value = garage.bikeOdometerText,
            )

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
                TraVerseCompactChipButton(
                    label = "+ БАЙК",
                    inverted = !garage.hasBikes,
                    onClick = openAddBikeDialog,
                )
            }

            TvPillSwitcher(
                leftTitle = "ОБСЛУЖИВАНИЕ",
                rightTitle = "ЗАЕЗДЫ (${garage.rideCount})",
                selection = activeTab,
                onSelect = { activeTab = it },
            )

            if (activeTab == TvPillSelection.Left) {
                val subtitleSuffix = if (garage.hasBikes && garage.activeBikeIsPrimary) " · По умолч." else ""
                TvProfileSummaryCard(
                    title = garage.bikeName,
                    subtitle = "Valhalla: ${garage.activeBikeProfile.displayNameRu}$subtitleSuffix",
                    badgeText = garage.bikeOdometerText,
                    metrics = listOf(
                        TvProfileMetricItem(
                            id = "chain",
                            label = garage.chainLabel,
                            value = garage.chainPercentText,
                            progress = garage.chainWearFraction,
                            tone = TvProfileMetricTone.Amber,
                        ),
                        TvProfileMetricItem(
                            id = "pads",
                            label = garage.padsLabel,
                            value = garage.padsPercentText,
                            progress = garage.padsWearFraction,
                            tone = TvProfileMetricTone.Green,
                        ),
                    ),
                )
                TvLeaderRow(
                    label = "СМАЗКА ЦЕПИ",
                    value = garage.chainRemainingText,
                    accent = TvLeaderRowAccent.Amber,
                )
                TvLeaderRow(
                    label = "ПРОФИЛЬ VALHALLA",
                    value = garage.activeBikeProfile.upperTagRu,
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvTactileScrubber(
                    value = garage.chainWearFraction,
                    valueLabel = garage.chainScrubberLabel,
                    onValueChange = onChainSliderChange,
                    onValueChangeFinished = onChainSliderCommit,
                    enabled = garage.hasBikes,
                    contentDescription = "Износ цепи",
                )
                if (garage.hasBikes) {
                    TvSecondaryButton(
                        title = "СМАЗАНО · СБРОСИТЬ 0 КМ",
                        onClick = onResetChainLubrication,
                    )
                }
            } else {
                TvLeaderRow(
                    label = "ВСЕГО ЗАЕЗДОВ НА BIKE",
                    value = "${garage.rideCount} RIDE",
                    accent = TvLeaderRowAccent.Default,
                )
                TvLeaderRow(
                    label = "ОДОМЕТР (MAIN.SQLITE)",
                    value = garage.bikeOdometerText,
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvSecondaryButton(
                    title = "ПЕРЕСЧИТАТЬ ПРОБЕГ",
                    onClick = onRecalculateMileage,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TraVerseDockActionChip(
                    label = "+ ДОБАВИТЬ",
                    onClick = openAddBikeDialog,
                    modifier = Modifier.weight(1f),
                )
                if (garage.hasBikes) {
                    TraVerseDockActionChip(
                        label = "ИЗМЕНИТЬ",
                        onClick = openEditBikeDialog,
                        modifier = Modifier.weight(1f),
                    )
                    TraVerseDockActionChip(
                        label = "УДАЛИТЬ",
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (!garage.errorMessage.isNullOrBlank()) {
                TvToast(message = garage.errorMessage, tone = TvToastTone.Error)
            }

            TvPrimaryButton(
                title = "БЭКАП АТЛАСА (.ZIP)",
                onClick = onOpenManualBackup,
            )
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
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(vertical = theme.metrics.spacingMd),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        TvTopFloatingBar(
            title = "← К АТЛАСУ",
            onChipClick = onBackToAtlas,
            actions = listOf(
                TvFloatingBarAction("atlas", TvIcon.Layers, "К атласу", onBackToAtlas),
            ),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = theme.metrics.safeAreaSide),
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
