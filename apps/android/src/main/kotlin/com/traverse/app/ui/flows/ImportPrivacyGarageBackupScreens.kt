package com.traverse.app.ui.flows

import androidx.compose.foundation.background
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.traverse.app.ui.components.TraVerseTintedInfoCard
import com.traverse.app.ui.model.BulkImportDisplayProjection
import com.traverse.app.ui.model.GarageDisplayProjection
import com.traverse.app.ui.model.PrivacyZoneDisplayProjection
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
import com.traverse.presentation.imports.BulkImportPhase

@Composable
fun ImportLocalBulkZipScreen(
    bulkImport: BulkImportDisplayProjection,
    onOpenPrivacyZone: () -> Unit,
    onPickSingleFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val rowState = when (bulkImport.phase) {
        BulkImportPhase.COMPLETED -> TvDownloadRowState.Installed
        BulkImportPhase.CANCELLED -> TvDownloadRowState.OfflineError
        else -> TvDownloadRowState.Downloading
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingLg),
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
            title = "export_strava_2026.zip (activities/*)",
            subtitle = bulkImport.subtitleText,
            actionLabel = bulkImport.progressBadgeText,
            state = rowState,
            progress = bulkImport.progressFraction,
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
            label = "НОВЫХ ГЕКСОВ РАСКРЫТО",
            value = bulkImport.newlyUnlockedHexesText,
            accent = TvLeaderRowAccent.Cobalt,
        )
        TvLeaderRow(
            label = "НАЙДЕН ВЕЛОСИПЕД",
            value = bulkImport.detectedBikeText,
            accent = TvLeaderRowAccent.Default,
        )
        TvLeaderRow(
            label = "КАРАНТИН АВТО-СЕГМЕНТОВ",
            value = bulkImport.quarantinedCountText,
            accent = TvLeaderRowAccent.Amber,
        )
        TvLeaderRow(
            label = "ХРАНЕНИЕ ТРЕКОВ (1 ГЦ)",
            value = "5.2 МБ (ИСХОДНИК УДАЛЁН)",
            accent = TvLeaderRowAccent.Default,
        )

        TraVerseTintedInfoCard(
            eyebrow = "ГАЙД BULK ZIP (STRAVA / GARMIN / WAHOO)",
            body = "1. Запроси личный архив в настройках сервиса.\n2. Открой скачанный .zip через Share Sheet / Файлы.\n3. Можно свернуть — чекпоинт резюме сохранит прогресс.",
            isBlueInfo = false,
        )

        TvPrimaryButton(
            title = "НАСТРОИТЬ PRIVACY ZONE",
            onClick = onOpenPrivacyZone,
        )
        TvSecondaryButton(
            title = "ДОБАВИТЬ .FIT / .GPX / .TCX",
            onClick = onPickSingleFile,
            state = if (bulkImport.phase == BulkImportPhase.RUNNING) {
                TvSecondaryButtonState.Disabled
            } else {
                TvSecondaryButtonState.Default
            },
        )
    }
}

@Composable
fun SettingsPrivacyZoneEditScreen(
    privacy: PrivacyZoneDisplayProjection,
    latInput: String,
    lonInput: String,
    onLatInputChange: (String) -> Unit,
    onLonInputChange: (String) -> Unit,
    onRadiusFractionChange: (Float) -> Unit,
    onSavePrivacyZone: () -> Unit,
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
                    TvFloatingBarAction("recenter", TvIcon.Recenter, "Центр зоны", {}),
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
    onChainSliderChange: (Float) -> Unit,
    onRecalculateMileage: () -> Unit,
    onOpenManualBackup: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    var activeTab by remember { mutableStateOf(TvPillSelection.Left) }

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
            TvPillSwitcher(
                leftTitle = "ОБСЛУЖИВАНИЕ",
                rightTitle = "ЗАЕЗДЫ (${garage.rideCount})",
                selection = activeTab,
                onSelect = { activeTab = it },
            )

            if (activeTab == TvPillSelection.Left) {
                TvProfileSummaryCard(
                    title = garage.bikeName,
                    subtitle = "Valhalla: Лёгкий гревел · По умолч.",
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
                    label = "СМАЗКА ЦЕПИ (V1.1)",
                    value = garage.chainRemainingText,
                    accent = TvLeaderRowAccent.Amber,
                )
                TvLeaderRow(
                    label = "ПРОФИЛЬ VALHALLA",
                    value = "ЛЁГКИЙ ГРЕВЕЛ",
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvTactileScrubber(
                    value = garage.chainWearFraction,
                    valueLabel = garage.chainScrubberLabel,
                    onValueChange = onChainSliderChange,
                    contentDescription = "Износ цепи",
                )
            } else {
                TvLeaderRow(
                    label = "ВСЕГО ЗАЕЗДОВ НА BIKE",
                    value = "${garage.rideCount} RIDE",
                    accent = TvLeaderRowAccent.Default,
                )
                TvLeaderRow(
                    label = "ОДОМЕТР (MAIN + HEALTH)",
                    value = garage.bikeOdometerText,
                    accent = TvLeaderRowAccent.Cobalt,
                )
                TvSecondaryButton(
                    title = "ПЕРЕСЧИТАТЬ ПРОБЕГ",
                    onClick = onRecalculateMileage,
                )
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
    unlockedHexCountText: String,
    bikeAndZoneSummary: String,
    backupStatusMessage: String?,
    backupStatusTone: TvToastTone,
    isBackupBusy: Boolean,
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
            .padding(horizontal = theme.metrics.safeAreaSide, vertical = theme.metrics.spacingLg),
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
            eyebrow = "БЕЗ HEALTHKIT PHI · 100% ЛОКАЛЬНО (APPLE 5.1.3)",
            body = "Архив собирается строго из main.sqlite (нативные GPS-треки, импорты файлов, Bike, Privacy Zone). Записи Health (hk.sqlite) не попадают в .zip и облачный бэкап — на новом устройстве они подтянутся за 1 тап.",
            isBlueInfo = true,
        )

        TvLeaderRow(
            label = "ХРАНИЛИЩЕ",
            value = "MAIN.SQLITE (БЕЗ HK PHI)",
            accent = TvLeaderRowAccent.Default,
        )
        TvLeaderRow(
            label = "ОТКРЫТЫЕ ГЕКСЫ H3",
            value = unlockedHexCountText,
            accent = TvLeaderRowAccent.Cobalt,
        )
        TvLeaderRow(
            label = "ВЕЛОСИПЕДЫ И PRIVACY ZONE",
            value = bikeAndZoneSummary,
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
            state = if (isBackupBusy) {
                com.traverse.designsystem.components.TvSecondaryButtonState.Disabled
            } else {
                com.traverse.designsystem.components.TvSecondaryButtonState.Default
            },
        )

        TraVerseLegalLinksRow()
    }
}
