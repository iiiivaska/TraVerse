package com.traverse.app.ui.flows

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.traverse.app.BuildConfig
import com.traverse.app.di.AppThemeSelection
import com.traverse.app.di.BikeWearOffsets
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.BikeShowcaseSlot3DReady
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.TraVerseThemePickerRow
import com.traverse.app.ui.components.bikeWearColorByRemainingResource
import com.traverse.app.ui.components.bikeWearStatusBadgeByRemainingRu
import com.traverse.app.ui.components.buildStudioBikeWearInputs
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.rememberAndroidReduceMotion
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.io.MilestonePostcardSpec
import com.traverse.app.ui.io.PostcardGeometryLayout
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.BikeGarageIntentFactory
import com.traverse.app.ui.model.BikeGarageWearHelper
import com.traverse.app.ui.model.BulkImportDisplayProjection
import com.traverse.app.ui.model.GarageDisplayProjection
import com.traverse.app.ui.model.GarageMaintenanceComponentItem
import com.traverse.app.ui.model.GarageWearComponent
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.app.ui.model.PendingBikeWearDraft
import com.traverse.app.ui.model.PrivacyMaskDisplayStatus
import com.traverse.app.ui.model.PrivacyZoneDisplayProjection
import com.traverse.app.ui.model.PrivacyZoneStatusFormatter
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.support.TraVerseLegalLinksRow
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvTactileScrubber
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.storage.AtlasDatabaseSummary
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val GARAGE_PROFILE_SEGMENTS: List<Pair<BikeValhallaProfile, String>> = listOf(
    BikeValhallaProfile.LIGHT_GRAVEL to "Гравел",
    BikeValhallaProfile.ROAD to "Шоссе",
    BikeValhallaProfile.CITY to "Город",
    BikeValhallaProfile.MTB to "MTB",
)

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
    val actionHeight = theme.metrics.touchHudSecondary

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Настройки",
            screenTitle = "Импорт поездок",
            onBack = onBackToAtlas,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
        ) {
            Text(
                text = "Перенесите прошлые поездки из файлов .fit, .gpx, .tcx или архива .zip. Всё обрабатывается прямо на телефоне.",
                style = theme.typography.bodySecondary.textStyle,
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

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsKeyValueRow(label = "Импортировано", value = bulkImport.newlyUnlockedHexesText)
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                    )
                    SettingsKeyValueRow(label = "Велосипед", value = bulkImport.detectedBikeText)
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                    )
                    SettingsKeyValueRow(
                        label = "Всего поездок на телефоне",
                        value = TraVerseUiProjector.formatIntSpaced(databaseSummary.mainRideCount),
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = actionHeight)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.accentPrimary,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = actionHeight)
                        .clickable(enabled = bulkImport.phase != BulkImportPhase.RUNNING, onClick = onPickSingleFile)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (bulkImport.phase == BulkImportPhase.RUNNING) "Импортируем…" else "Выбрать файлы или архив .zip",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkOnAccent,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                        .clickable(onClick = onOpenPrivacyZone)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Настроить зоны приватности",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsPrivacyZoneEditScreen(
    privacy: PrivacyZoneDisplayProjection,
    liveMapCenter: GeoCoordinate?,
    privacyStatusMessage: String?,
    privacyStatusTone: TvToastTone,
    onRadiusFractionChange: (Float) -> Unit,
    onSavePrivacyZone: () -> Unit,
    onDeletePrivacyZone: () -> Unit,
    onBackToAtlas: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val effectiveCenter = privacy.center ?: liveMapCenter
    val pinSize = theme.metrics.touchMin
    val actionHeight = theme.metrics.touchMin + theme.metrics.spacingXs
    val dockCorner = theme.metrics.radiusXl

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

        // 65% Live MapLibre map with centered «Дом» pin — ZERO manual lat/lon text inputs!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.65f),
        ) {
            AtlasMapBackdrop(
                style = AtlasBackdropStyle.PRIVACY_ZONE_EDIT,
                privacyRadiusFraction = privacy.radiusSliderFraction,
                privacyCenter = effectiveCenter,
                privacyRadiusMeters = privacy.radiusMeters,
                isPrivacyCenterLocked = privacy.hasExistingZone,
            )

            // Centered «Дом» pin fixed in the middle of the live map viewport
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            ) {
                Surface(
                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                    color = theme.colors.surfaceGlass,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
                ) {
                    Text(
                        text = privacy.activeZoneName,
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkPrimary,
                        modifier = Modifier.padding(
                            horizontal = theme.metrics.spacingSm,
                            vertical = theme.metrics.spacingXs,
                        ),
                    )
                }
                Surface(
                    modifier = Modifier.size(pinSize),
                    shape = CircleShape,
                    color = theme.colors.accentPrimary,
                    border = BorderStroke(theme.strongBorder, theme.mapFog.pinBorder),
                    shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.floatingControl.elevation,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        TvIconView(
                            icon = TvIcon.Shield,
                            size = theme.metrics.spacingXl,
                            tint = theme.colors.inkOnAccent,
                            contentDescription = "Метка зоны приватности ${privacy.activeZoneName}",
                        )
                    }
                }
            }
        }

        // Bottom 35% clean dock: radius slider (500 м – 3 км) + Save
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.35f),
            shape = RoundedCornerShape(topStart = dockCorner, topEnd = dockCorner, bottomStart = 0.dp, bottomEnd = 0.dp),
            color = theme.colors.surfaceCard,
            border = if (theme.isDarkAppearance) {
                BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
            } else {
                null
            },
            shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Радиус скрытия",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = privacy.radiusLabel,
                        style = theme.typography.metricInline.textStyle,
                        color = theme.colors.accentPrimary,
                    )
                }

                // >= 20dp horizontal inset preserves Android Predictive Back edge gesture zone
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingXs),
                ) {
                    TvTactileScrubber(
                        value = privacy.radiusSliderFraction,
                        valueLabel = "",
                        onValueChange = onRadiusFractionChange,
                        contentDescription = "Радиус зоны приватности от 500 метров до 3 километров",
                    )
                }

                Text(
                    text = if (privacy.hasExistingZone) {
                        privacy.centerStatusText
                    } else {
                        "Передвиньте карту под метку «Дом» и выберите радиус — адрес скроется на открытках и в экспорте."
                    },
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )

                if (!privacyStatusMessage.isNullOrBlank()) {
                    TvToast(message = privacyStatusMessage, tone = privacyStatusTone)
                }
                if (!privacy.errorMessage.isNullOrBlank()) {
                    TvToast(message = privacy.errorMessage, tone = TvToastTone.Error)
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = actionHeight)
                        .semantics { role = Role.Button },
                    shape = RoundedCornerShape(theme.metrics.radiusMd),
                    color = if (privacy.canSave) theme.colors.accentPrimary else theme.colors.surfaceElevated,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = actionHeight)
                            .clickable(enabled = privacy.canSave && !privacy.isSaving) {
                                TvHaptics.perform(view, TvHapticCue.Success)
                                onSavePrivacyZone()
                            }
                            .padding(horizontal = theme.metrics.spacingLg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (privacy.isSaving) "Сохраняем…" else "Сохранить",
                            style = theme.typography.buttonLabel.textStyle,
                            color = if (privacy.canSave) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                        )
                    }
                }

                if (privacy.hasExistingZone) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchMin)
                            .clickable(enabled = !privacy.isSaving, onClick = onDeletePrivacyZone),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Удалить зону",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.accentTimerRed,
                        )
                    }
                }
            }
        }
    }
}

internal object GarageMaintenanceDialogFormatter {
    val CHAIN_LIMIT_PRESETS_KM: List<Double> = listOf(300.0, 500.0, 800.0)
    val PADS_LIMIT_PRESETS_KM: List<Double> = listOf(1_000.0, 1_500.0, 2_500.0)

    fun buildServiceHistoryLines(garage: GarageDisplayProjection): List<String> = listOf(
        "Велосипед: ${garage.bikeName} (${garage.bikeOdometerHumanText})",
        "Цепь: ${garage.chainStatusSubtitleRu}",
        "Колодки: ${garage.padsStatusSubtitleRu}",
    )
}

@Composable
fun GarageBikeDetailDefaultScreen(
    garage: GarageDisplayProjection,
    undoToastMessage: String? = null,
    onUndoMaintenanceAction: (() -> Unit)? = null,
    onSelectBike: (UuidV7) -> Unit,
    onOpenAddBike: () -> Unit,
    onOpenEditBike: () -> Unit,
    onSelectValhallaProfile: (BikeValhallaProfile) -> Unit,
    onResetChainLubrication: () -> Unit,
    onResetPadsWear: () -> Unit = {},
    onOpenRideLogbook: () -> Unit = {},
    onUpdateComponentLimits: ((chainLimitKm: Double, padsLimitKm: Double) -> Unit)? = null,
    onRecordComponentServiced: ((UuidV7) -> Unit)? = null,
    onAddCustomComponent: ((
        preset: MaintenanceComponentPreset,
        title: String?,
        intervalKm: Int?,
        intervalDays: Int?,
        alreadyUsedKm: Double,
        alreadyElapsedDays: Int,
        notes: String?,
    ) -> Unit)? = null,
    onDeleteComponent: ((UuidV7) -> Unit)? = null,
    onUpdateHistoryNote: ((entryId: UuidV7, notes: String?) -> Unit)? = null,
    onDeleteHistoryEntry: ((entryId: UuidV7) -> Unit)? = null,
    debugInitialAddComponentSheet: Boolean = false,
    debugInitialHistorySheet: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val reduceMotion = rememberAndroidReduceMotion()
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val addButtonSize = theme.metrics.touchMin + theme.metrics.spacingXs
    var focusedComponent by remember { mutableStateOf<GarageWearComponent?>(null) }
    var showServiceHistorySheet by remember(debugInitialHistorySheet) { mutableStateOf(debugInitialHistorySheet) }
    var showAddComponentSheet by remember(debugInitialAddComponentSheet) { mutableStateOf(debugInitialAddComponentSheet) }
    var undoNoteEntry by remember { mutableStateOf<MaintenanceHistoryEntry?>(null) }
    var pendingDeleteComponent by remember { mutableStateOf<GarageMaintenanceComponentItem?>(null) }

    if (showServiceHistorySheet) {
        MaintenanceHistoryBottomSheet(
            bikeName = garage.bikeName,
            entries = garage.maintenanceHistory,
            onUpdateNote = { entryId, note -> onUpdateHistoryNote?.invoke(entryId, note) },
            onDeleteEntry = { entryId -> onDeleteHistoryEntry?.invoke(entryId) },
            onDismiss = { showServiceHistorySheet = false },
        )
    }

    if (showAddComponentSheet) {
        AddMaintenanceComponentBottomSheet(
            presets = garage.availablePresets,
            onDismiss = { showAddComponentSheet = false },
            onAddComponent = { preset, title, intervalKm, intervalDays, alreadyUsedKm, alreadyElapsedDays, notes ->
                showAddComponentSheet = false
                if (onAddCustomComponent != null) {
                    onAddCustomComponent(
                        preset,
                        title,
                        intervalKm,
                        intervalDays,
                        alreadyUsedKm,
                        alreadyElapsedDays,
                        notes,
                    )
                } else if (preset == MaintenanceComponentPreset.CHAIN && intervalKm != null) {
                    onUpdateComponentLimits?.invoke(intervalKm.toDouble(), garage.padsLimitKm.toDouble())
                } else if (preset == MaintenanceComponentPreset.BRAKE_PADS && intervalKm != null) {
                    onUpdateComponentLimits?.invoke(garage.chainLimitKm.toDouble(), intervalKm.toDouble())
                }
            },
        )
    }

    undoNoteEntry?.let { entry ->
        MaintenanceHistoryNoteDialog(
            entry = entry,
            onSaveNote = { newNote ->
                onUpdateHistoryNote?.invoke(entry.id, newNote)
                undoNoteEntry = null
            },
            onDelete = null,
            onDismiss = { undoNoteEntry = null },
        )
    }

    pendingDeleteComponent?.let { comp ->
        AlertDialog(
            onDismissRequest = { pendingDeleteComponent = null },
            containerColor = theme.colors.surfaceElevated,
            title = {
                Text(
                    text = "Удалить «${comp.title}»?",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Счётчик износа будет удалён, а прошлые записи в Истории ТО сохранятся.",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteComponent = null
                        onDeleteComponent?.invoke(comp.scheduleId)
                    },
                ) {
                    Text(
                        text = "Удалить",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.statusDanger,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteComponent = null }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            },
        )
    }

    val activeBikeIndex = remember(garage.bikes, garage.activeBikeId) {
        garage.bikes.indexOfFirst { it.id == garage.activeBikeId }.coerceAtLeast(0)
    }
    val activeBikeWearInputs = remember(garage.components, garage.chainWearFraction, garage.padsWearFraction) {
        buildStudioBikeWearInputs(
            components = garage.components,
            fallbackChainWearFraction = garage.chainWearFraction,
            fallbackPadsWearFraction = garage.padsWearFraction,
        )
    }

    LaunchedEffect(garage.activeBikeId) {
        focusedComponent = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .verticalScroll(scrollState)
            .padding(
                start = theme.metrics.spacingLg,
                end = theme.metrics.spacingLg,
                top = theme.metrics.spacingMd,
                bottom = theme.metrics.touchHudPrimary + theme.metrics.spacing2xl,
            ),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
    ) {
        // Header: Гараж + (+)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Гараж",
                style = theme.typography.titleLarge.textStyle,
                color = theme.colors.inkPrimary,
            )
            Surface(
                modifier = Modifier
                    .size(addButtonSize)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Добавить велосипед"
                    },
                shape = CircleShape,
                color = theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable {
                            TvHaptics.perform(view, TvHapticCue.LightImpact)
                            onOpenAddBike()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = TvIcon.Plus,
                        size = theme.metrics.spacingXl,
                        tint = theme.colors.inkPrimary,
                    )
                }
            }
        }

        // 220dp Studio 3D Bike Showroom (userScrollEnabled=false prevents HorizontalPager from stealing 360° turntable drags)
        if (garage.bikes.size >= 2) {
            val pagerState = rememberPagerState(
                initialPage = activeBikeIndex,
                pageCount = { garage.bikes.size },
            )
            LaunchedEffect(activeBikeIndex, reduceMotion) {
                if (pagerState.currentPage != activeBikeIndex && activeBikeIndex in garage.bikes.indices) {
                    if (reduceMotion) {
                        pagerState.scrollToPage(activeBikeIndex)
                    } else {
                        pagerState.animateScrollToPage(activeBikeIndex)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                garage.bikes.forEach { item ->
                    val isSelected = item.id == garage.activeBikeId
                    Surface(
                        modifier = Modifier
                            .heightIn(min = theme.metrics.touchMin)
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusPill),
                        color = if (isSelected) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken,
                        border = BorderStroke(
                            theme.hairlineBorder,
                            if (isSelected) theme.colors.accentPrimary else theme.colors.borderSubtle,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = theme.metrics.touchMin)
                                .clickable {
                                    if (!isSelected) {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        onSelectBike(item.id)
                                    }
                                }
                                .padding(horizontal = theme.metrics.spacingMd),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = item.name,
                                style = theme.typography.captionMetric.textStyle.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (isSelected) theme.colors.accentPrimary else theme.colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
                pageSpacing = theme.metrics.spacingMd,
                userScrollEnabled = false,
            ) { page ->
                val item = garage.bikes[page]
                val isActivePage = item.id == garage.activeBikeId
                BikeShowcaseSlot3DReady(
                    bikeName = item.name,
                    profile = if (isActivePage) garage.activeBikeProfile else item.profile,
                    odometerText = "${TraVerseUiProjector.formatIntSpaced(item.odometerKm)} км",
                    chainWearFraction = if (isActivePage) garage.chainWearFraction else 0f,
                    padsWearFraction = if (isActivePage) garage.padsWearFraction else 0f,
                    wearInputs = if (isActivePage) activeBikeWearInputs else emptyList(),
                    focusedComponent = if (isActivePage) focusedComponent else null,
                    onFocusedComponentChanged = { next -> focusedComponent = next },
                    onComponentTapped = { tapped ->
                        focusedComponent = tapped
                    },
                )
            }
        } else {
            BikeShowcaseSlot3DReady(
                bikeName = garage.bikeName,
                profile = garage.activeBikeProfile,
                odometerText = garage.bikeOdometerHumanText,
                chainWearFraction = garage.chainWearFraction,
                padsWearFraction = garage.padsWearFraction,
                wearInputs = activeBikeWearInputs,
                focusedComponent = focusedComponent,
                onFocusedComponentChanged = { next -> focusedComponent = next },
                onComponentTapped = { tapped ->
                    focusedComponent = tapped
                },
            )
        }

        if (!garage.hasBikes) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingXl),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    Text(
                        text = "Добавьте свой велосипед",
                        style = theme.typography.titleScreen.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = "Мы настроим маршруты под тип байка и будем подсказывать, когда пора смазать цепь или поменять колодки.",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = theme.metrics.touchHudSecondary)
                            .semantics { role = Role.Button },
                        shape = RoundedCornerShape(theme.metrics.radiusLg),
                        color = theme.colors.accentPrimary,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = theme.metrics.touchHudSecondary)
                                .clickable(onClick = onOpenAddBike)
                                .padding(horizontal = theme.metrics.spacingLg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Добавить велосипед",
                                style = theme.typography.buttonLabel.textStyle,
                                color = theme.colors.inkOnAccent,
                            )
                        }
                    }
                }
            }
        } else {
            // Bike title + total km + edit button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Text(
                        text = garage.bikeName,
                        style = theme.typography.titleScreen.textStyle,
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = garage.bikeOdometerHumanText,
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
                Surface(
                    modifier = Modifier
                        .heightIn(min = theme.metrics.touchMin)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Редактировать велосипед"
                        },
                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                    color = theme.colors.surfaceSunken,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = theme.metrics.touchMin)
                            .clickable(onClick = onOpenEditBike)
                            .padding(horizontal = theme.metrics.spacingMd),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Изменить",
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }

            // 1-tap Гравел | Шоссе | Город | MTB segmented profile switcher on visible surface.sunken track
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(theme.metrics.touchMin),
                shape = RoundedCornerShape(theme.metrics.radiusButtonMd),
                color = theme.colors.surfaceSunken,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(theme.metrics.spacingXs),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GARAGE_PROFILE_SEGMENTS.forEach { (profile, label) ->
                        val isSelected = garage.activeBikeProfile == profile
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    role = Role.Tab
                                    selected = isSelected
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusBadgeSm + theme.strongBorder),
                            color = if (isSelected) theme.colors.surfaceElevated else Color.Transparent,
                            shadowElevation = if (isSelected && !theme.isDarkAppearance) theme.elevation.cardSubtle.elevation else 0.dp,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable {
                                        if (!isSelected) {
                                            TvHaptics.perform(view, TvHapticCue.Selection)
                                            onSelectValhallaProfile(profile)
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = theme.typography.captionMetric.textStyle.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (isSelected) theme.colors.inkPrimary else theme.colors.inkSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // Section «Уход и износ» (24dp air above via column spacing + spacingSm, 10dp below title, 1 calm grouped card)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = theme.metrics.spacingSm),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm + theme.strongBorder),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Уход и износ",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (garage.maintenanceHistory.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = theme.metrics.touchMin)
                                    .clickable {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        showServiceHistorySheet = true
                                    }
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "История ТО"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                                    color = theme.colors.surfaceSunken,
                                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(
                                            horizontal = theme.metrics.spacingMd,
                                            vertical = theme.metrics.spacingXs + theme.strongBorder,
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "История",
                                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.Medium),
                                            color = theme.colors.inkSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = theme.metrics.touchMin)
                                .clickable {
                                    TvHaptics.perform(view, TvHapticCue.Selection)
                                    showAddComponentSheet = true
                                }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Добавить компонент ТО"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(theme.metrics.radiusPill),
                                color = theme.colors.accentPrimarySoft,
                                border = BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary.copy(alpha = 0.25f)),
                            ) {
                                Box(
                                    modifier = Modifier.padding(
                                        horizontal = theme.metrics.spacingMd,
                                        vertical = theme.metrics.spacingXs + theme.strongBorder,
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "+ Компонент",
                                        style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                        color = theme.colors.accentPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceCard,
                    border = if (theme.isDarkAppearance) {
                        BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                    } else {
                        null
                    },
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (garage.components.isNotEmpty()) {
                            garage.components.forEachIndexed { idx, comp ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        thickness = theme.hairlineBorder,
                                        color = theme.colors.borderSeparator,
                                        modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                                    )
                                }
                                GarageWearItemRow(
                                    icon = SmartGarage22Formatter.iconForPreset(comp.preset),
                                    title = comp.title,
                                    subtitle = comp.subtitleRu,
                                    wearFraction = comp.wearFraction,
                                    remainingPercentOverride = comp.remainingPercent,
                                    isOverdueOverride = comp.isOverdue,
                                    actionLabel = comp.actionLabel,
                                    isHighlighted = comp.highlightTarget != null && focusedComponent == comp.highlightTarget,
                                    reduceMotion = reduceMotion,
                                    onActionClick = {
                                        TvHaptics.perform(view, TvHapticCue.Success)
                                        focusedComponent = comp.highlightTarget
                                        if (onRecordComponentServiced != null) {
                                            onRecordComponentServiced(comp.scheduleId)
                                        } else if (comp.preset == MaintenanceComponentPreset.CHAIN) {
                                            onResetChainLubrication()
                                        } else if (comp.preset == MaintenanceComponentPreset.BRAKE_PADS) {
                                            onResetPadsWear()
                                        }
                                    },
                                    onRowClick = {
                                        if (comp.highlightTarget != null) {
                                            TvHaptics.perform(view, TvHapticCue.Selection)
                                            focusedComponent = if (focusedComponent == comp.highlightTarget) {
                                                null
                                            } else {
                                                comp.highlightTarget
                                            }
                                            coroutineScope.launch {
                                                if (reduceMotion) {
                                                    scrollState.scrollTo(0)
                                                } else {
                                                    scrollState.animateScrollTo(0)
                                                }
                                            }
                                        }
                                    },
                                    onRowLongClick = if (onDeleteComponent != null) {
                                        { pendingDeleteComponent = comp }
                                    } else {
                                        null
                                    },
                                )
                            }
                        } else {
                            GarageWearItemRow(
                                icon = TvIcon.Link,
                                title = "Цепь",
                                subtitle = garage.chainStatusSubtitleRu,
                                wearFraction = garage.chainWearFraction,
                                actionLabel = "Смазал",
                                isHighlighted = focusedComponent == GarageWearComponent.CHAIN,
                                reduceMotion = reduceMotion,
                                onActionClick = {
                                    TvHaptics.perform(view, TvHapticCue.Success)
                                    focusedComponent = GarageWearComponent.CHAIN
                                    onResetChainLubrication()
                                },
                            )
                            HorizontalDivider(
                                thickness = theme.hairlineBorder,
                                color = theme.colors.borderSeparator,
                                modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                            )
                            GarageWearItemRow(
                                icon = TvIcon.Wrench,
                                title = "Колодки",
                                subtitle = garage.padsStatusSubtitleRu,
                                wearFraction = garage.padsWearFraction,
                                actionLabel = "Заменил",
                                isHighlighted = focusedComponent == GarageWearComponent.PADS,
                                reduceMotion = reduceMotion,
                                onActionClick = {
                                    TvHaptics.perform(view, TvHapticCue.Success)
                                    focusedComponent = GarageWearComponent.PADS
                                    onResetPadsWear()
                                },
                            )
                        }
                    }
                }
            }

            // 5-second non-blocking Undo banner («Записано в историю ТО · Заметка · Отменить»)
            val activeUndoBanner = garage.undoBanner
            val activeUndoText = when {
                activeUndoBanner != null -> "Записано в историю ТО"
                !undoToastMessage.isNullOrBlank() -> undoToastMessage
                else -> null
            }
            if (!activeUndoText.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusMd),
                    color = theme.colors.surfaceInversePill,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchMin)
                            .padding(start = theme.metrics.spacingLg, end = theme.metrics.spacingSm, top = theme.metrics.spacingXs, bottom = theme.metrics.spacingXs),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = activeUndoText,
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkInverse,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (activeUndoBanner != null && onUpdateHistoryNote != null) {
                            val matchingEntry = garage.maintenanceHistory.firstOrNull {
                                it.id == activeUndoBanner.historyEntryId
                            }
                            if (matchingEntry != null) {
                                TextButton(
                                    onClick = {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        undoNoteEntry = matchingEntry
                                    },
                                ) {
                                    Text(
                                        text = "Заметка",
                                        style = theme.typography.buttonLabel.textStyle,
                                        color = theme.colors.inkInverse,
                                    )
                                }
                            }
                        }
                        if (onUndoMaintenanceAction != null) {
                            TextButton(
                                onClick = {
                                    TvHaptics.perform(view, TvHapticCue.LightImpact)
                                    onUndoMaintenanceAction()
                                },
                            ) {
                                Text(
                                    text = "Отменить",
                                    style = theme.typography.buttonLabel.textStyle,
                                    color = theme.colors.accentSecondary,
                                )
                            }
                        }
                    }
                }
            }

            if (!garage.errorMessage.isNullOrBlank()) {
                TvToast(message = garage.errorMessage, tone = TvToastTone.Error)
            }

            Spacer(modifier = Modifier.height(theme.metrics.spacingXl))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GarageWearItemRow(
    icon: TvIcon,
    title: String,
    subtitle: String,
    wearFraction: Float,
    actionLabel: String,
    isHighlighted: Boolean,
    reduceMotion: Boolean,
    onActionClick: () -> Unit,
    remainingPercentOverride: Int? = null,
    isOverdueOverride: Boolean? = null,
    onRowClick: (() -> Unit)? = null,
    onRowLongClick: (() -> Unit)? = null,
) {
    val theme = LocalTvTheme.current
    val targetWearColor = bikeWearColorByRemainingResource(wearFraction, theme.colors)
    val animatedWearColor by animateColorAsState(
        targetValue = targetWearColor,
        animationSpec = TvMotion.themeCrossfade.toTweenSpec(),
        label = "wearColorTransition",
    )
    // INVARIANT: Remaining-life scale ONLY (100% new -> 0% overdue; NEVER display 104% or -12%).
    val clampedRemainingPct = (
        remainingPercentOverride ?: ((1f - wearFraction.coerceIn(0f, 1f)) * 100f).roundToInt()
        ).coerceIn(0, 100)
    val remainingFraction = (clampedRemainingPct / 100f).coerceIn(0f, 1f)
    val animatedRemaining by animateFloatAsState(
        targetValue = remainingFraction,
        animationSpec = TvMotion.resolvedFloatSpec(TvMotion.maintenanceReset, reduceMotion),
        label = "wearBarFill",
    )
    val statusBadge = "$clampedRemainingPct%"
    val rowBg by animateColorAsState(
        targetValue = if (isHighlighted) theme.colors.accentPrimaryTint else Color.Transparent,
        animationSpec = TvMotion.themeCrossfade.toTweenSpec(),
        label = "wearFocusHighlight",
    )
    val barHeight = theme.metrics.spacingXs + theme.strongBorder // 6dp wear progress bar
    val isOverdue = isOverdueOverride
        ?: (clampedRemainingPct == 0 || com.traverse.domain.garage.GarageWearHighlightPolicy.evaluatePin(wearFraction.toDouble()).isOverdue)
    val overdueMarkerWidth = theme.metrics.spacingXs + theme.strongBorder // 6dp semantic danger bar on 0%
    val overdueMarkerInset = theme.metrics.spacingSm + theme.strongBorder // 10dp inset

    val rowInteractionModifier = when {
        onRowClick != null || onRowLongClick != null -> Modifier.combinedClickable(
            onClick = { onRowClick?.invoke() },
            onLongClick = onRowLongClick,
        )
        else -> Modifier
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .then(rowInteractionModifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isOverdue) {
            Box(
                modifier = Modifier
                    .padding(start = overdueMarkerInset)
                    .width(overdueMarkerWidth)
                    .height(theme.metrics.touchMin)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.statusDanger),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(
                    start = if (isOverdue) theme.metrics.spacingMd else theme.metrics.spacingLg,
                    end = theme.metrics.spacingLg,
                    top = theme.metrics.spacingMd,
                    bottom = theme.metrics.spacingMd,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(theme.metrics.spacing3xl + theme.metrics.spacingXs)
                        .clip(RoundedCornerShape(theme.metrics.radiusBadgeSm))
                        .background(
                            if (isOverdue) theme.colors.statusDangerSoft else theme.colors.surfaceSunken,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = icon,
                        size = theme.metrics.spacingLg + theme.strongBorder,
                        tint = animatedWearColor,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = if (isOverdue) "0%" else statusBadge,
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.Bold),
                            color = animatedWearColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = subtitle,
                        style = theme.typography.bodySecondary.textStyle,
                        color = if (isOverdue) theme.colors.statusDanger else theme.colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    modifier = Modifier
                        .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                        .semantics {
                            role = Role.Button
                            contentDescription = "$actionLabel $title"
                        },
                    shape = RoundedCornerShape(theme.metrics.radiusButtonMd),
                    color = if (isOverdue) theme.colors.accentPrimary else theme.colors.accentPrimarySoft,
                ) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                            .clickable(onClick = onActionClick)
                            .padding(horizontal = theme.metrics.spacingMd),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = actionLabel,
                            style = theme.typography.buttonLabel.textStyle,
                            color = if (isOverdue) theme.colors.inkOnAccent else theme.colors.accentPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Clean 6dp remaining-resource progress bar (100% -> 0%)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.surfaceSunken),
            ) {
                if (animatedRemaining > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedRemaining)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(theme.metrics.radiusPill))
                            .background(animatedWearColor),
                    )
                }
            }
        }
    }
}

@Composable
fun GarageEditBikeScreen(
    isEditing: Boolean,
    initialBikeName: String,
    initialProfile: BikeValhallaProfile,
    initialIsPrimary: Boolean,
    initialChainKm: Int = 0,
    initialChainLimitKm: Int = BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM.roundToInt(),
    initialPadsKm: Int = 0,
    initialPadsLimitKm: Int = BikeWearOffsets.DEFAULT_PADS_LIMIT_KM.roundToInt(),
    bikeId: UuidV7?,
    onBack: () -> Unit,
    onSave: (name: String, profile: BikeValhallaProfile, makePrimary: Boolean, wearDraft: PendingBikeWearDraft) -> Unit,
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
    var draftChainKmText by remember(bikeId, initialChainKm, isEditing) {
        mutableStateOf(if (initialChainKm > 0) initialChainKm.toString() else "0")
    }
    var draftChainLimitKm by remember(bikeId, initialChainLimitKm, isEditing) {
        mutableDoubleStateOf(initialChainLimitKm.toDouble().coerceAtLeast(100.0))
    }
    var draftPadsKmText by remember(bikeId, initialPadsKm, isEditing) {
        mutableStateOf(if (initialPadsKm > 0) initialPadsKm.toString() else "0")
    }
    var draftPadsLimitKm by remember(bikeId, initialPadsLimitKm, isEditing) {
        mutableDoubleStateOf(initialPadsLimitKm.toDouble().coerceAtLeast(300.0))
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm && bikeId != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = {
                Text(
                    text = "Удалить «$initialBikeName»?",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Велосипед и его счётчики обслуживания будут удалены. Все ваши поездки и открытая карта сохранятся.",
                    style = theme.typography.bodySecondary.textStyle,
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
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.accentTimerRed,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.buttonLabel.textStyle,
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
            screenTitle = if (isEditing) "Редактировать байк" else "Новый велосипед",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
        ) {
            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                label = {
                    Text(
                        text = "Название велосипеда",
                        style = theme.typography.bodySecondary.textStyle,
                    )
                },
                singleLine = true,
                textStyle = theme.typography.bodyPrimary.textStyle,
                modifier = Modifier.fillMaxWidth(),
            )

            // Bike profile selector
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                Text(
                    text = "Профиль маршрутов",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(theme.metrics.touchMin),
                    shape = RoundedCornerShape(theme.metrics.radiusMd),
                    color = theme.colors.surfaceElevated,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(theme.metrics.spacingXs),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        GARAGE_PROFILE_SEGMENTS.forEach { (profile, label) ->
                            val isSelected = draftProfile == profile
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .semantics {
                                        role = Role.RadioButton
                                        selected = isSelected
                                    },
                                shape = RoundedCornerShape(theme.metrics.radiusSm),
                                color = if (isSelected) theme.colors.surfaceCard else Color.Transparent,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable { draftProfile = profile },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = theme.typography.captionMetric.textStyle,
                                        color = if (isSelected) theme.colors.inkPrimary else theme.colors.inkSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Chain initial km & limit presets (300 / 500 km) — fixes P1-3 initialChainKm reset!
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    Text(
                        text = "Цепь",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    OutlinedTextField(
                        value = draftChainKmText,
                        onValueChange = { raw ->
                            draftChainKmText = raw.filter { it.isDigit() }.take(5)
                        },
                        label = {
                            Text(
                                text = "Текущий пробег цепи, км",
                                style = theme.typography.bodySecondary.textStyle,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = theme.typography.bodyPrimary.textStyle,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Интервал смазки",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        BikeGarageWearHelper.CHAIN_LIMIT_PRESETS_KM.forEach { presetKm ->
                            val active = draftChainLimitKm.roundToInt() == presetKm
                            WearLimitPresetPill(
                                label = "$presetKm км",
                                selected = active,
                                onClick = { draftChainLimitKm = presetKm.toDouble() },
                            )
                        }
                    }
                }
            }

            // Brake pads initial km & limit presets (1 500 / 2 500 km)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                ) {
                    Text(
                        text = "Тормозные колодки",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    OutlinedTextField(
                        value = draftPadsKmText,
                        onValueChange = { raw ->
                            draftPadsKmText = raw.filter { it.isDigit() }.take(5)
                        },
                        label = {
                            Text(
                                text = "Текущий пробег колодок, км",
                                style = theme.typography.bodySecondary.textStyle,
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = theme.typography.bodyPrimary.textStyle,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Ресурс колодок",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        BikeGarageWearHelper.PADS_LIMIT_PRESETS_KM.forEach { presetKm ->
                            val active = draftPadsLimitKm.roundToInt() == presetKm
                            WearLimitPresetPill(
                                label = "${TraVerseUiProjector.formatIntSpaced(presetKm)} км",
                                selected = active,
                                onClick = { draftPadsLimitKm = presetKm.toDouble() },
                            )
                        }
                    }
                }
            }

            if (BikeGarageIntentFactory.shouldShowPrimaryToggleInBikeEditor(
                    isEditing = isEditing,
                    activeBikeIsPrimary = initialIsPrimary,
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceCard,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchHudSecondary)
                            .clickable { draftMakePrimary = !draftMakePrimary }
                            .padding(horizontal = theme.metrics.spacingLg),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Основной велосипед",
                            style = theme.typography.bodyPrimary.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                        Switch(
                            checked = draftMakePrimary,
                            onCheckedChange = { draftMakePrimary = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = theme.colors.inkOnAccent,
                                checkedTrackColor = theme.colors.accentPrimary,
                                uncheckedThumbColor = theme.colors.inkTertiary,
                                uncheckedTrackColor = theme.colors.surfaceElevated,
                            ),
                        )
                    }
                }
            }

            val canSave = draftName.trim().isNotEmpty()
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchHudSecondary)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = if (canSave) theme.colors.accentPrimary else theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchHudSecondary)
                        .clickable(enabled = canSave) {
                            val trimmed = draftName.trim()
                            val parsedChainKm = draftChainKmText.toDoubleOrNull() ?: 0.0
                            val parsedPadsKm = draftPadsKmText.toDoubleOrNull() ?: 0.0
                            onSave(
                                trimmed,
                                draftProfile,
                                draftMakePrimary,
                                PendingBikeWearDraft(
                                    initialChainKm = parsedChainKm,
                                    chainLimitKm = draftChainLimitKm,
                                    initialPadsKm = parsedPadsKm,
                                    padsLimitKm = draftPadsLimitKm,
                                ),
                            )
                        }
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Сохранить",
                        style = theme.typography.buttonLabel.textStyle,
                        color = if (canSave) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                    )
                }
            }

            if (isEditing && bikeId != null && onDelete != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = theme.metrics.touchMin)
                        .clickable { showDeleteConfirm = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Удалить велосипед",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.accentTimerRed,
                    )
                }
            }
        }
    }
}

@Composable
private fun WearLimitPresetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = Modifier
            .heightIn(min = theme.metrics.spacing3xl + theme.metrics.spacingXs)
            .semantics {
                role = Role.RadioButton
                this.selected = selected
            },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = if (selected) theme.colors.accentPrimaryTint else theme.colors.surfaceElevated,
        border = if (selected) BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary) else null,
    ) {
        Box(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = theme.typography.captionMetric.textStyle,
                color = if (selected) theme.colors.accentPrimary else theme.colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun SettingsHubScreen(
    atlas: AtlasDisplayProjection,
    selectedTheme: AppThemeSelection,
    hasProAccess: Boolean,
    privacySubtitleOverride: String? = null,
    diagnosticsStatusMessage: String? = null,
    diagnosticsStatusTone: TvToastTone = TvToastTone.Info,
    onSelectTheme: (AppThemeSelection) -> Unit,
    onOpenOfflinePacks: () -> Unit,
    onOpenPrivacyZones: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenPaywall: () -> Unit,
    onExportDiagnostics: () -> Unit = {},
    autoPauseEnabled: Boolean = true,
    onToggleAutoPause: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    // Tokenized 120dp bottom clearance (64dp + 56dp) so attribution & diagnostics clear floating Tab Bar cleanly
    val bottomClearance = theme.metrics.touchHudPrimary + theme.metrics.touchHudSecondary

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = theme.metrics.spacingLg,
                end = theme.metrics.spacingLg,
                top = theme.metrics.spacingMd,
                bottom = bottomClearance,
            ),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacing2xl),
    ) {
        Text(
            text = "Настройки",
            style = theme.typography.titleLarge.textStyle,
            color = theme.colors.inkPrimary,
        )

        // Ethical TraVerse Pro card (calm 1dp hairline accentPrimary border, 0 dark patterns)
        if (!hasProAccess) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusCard),
                color = theme.colors.surfacePrimary,
                border = BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary.copy(alpha = 0.28f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenPaywall)
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "TraVerse Pro",
                            style = theme.typography.titleScreen.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                        Surface(
                            shape = RoundedCornerShape(theme.metrics.radiusPill),
                            color = theme.colors.accentPrimarySoft,
                        ) {
                            Text(
                                text = "14 дней бесплатно",
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = theme.colors.accentPrimary,
                                modifier = Modifier.padding(
                                    horizontal = theme.metrics.spacingMd,
                                    vertical = theme.metrics.spacingXs,
                                ),
                            )
                        }
                    }
                    Text(
                        text = "Безлимитные офлайн-регионы, таймлапс открытий, слои рельефа и несколько велосипедов в гараже.",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }
        }

        // Group 1 — Оформление (Alabaster / Alpine / Obsidian + Авто)
        SettingsGroupSection(title = "Оформление") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                ) {
                    TraVerseThemePickerRow(
                        selectedTheme = selectedTheme,
                        onSelectTheme = onSelectTheme,
                    )
                }
            }
        }

        // Group 2 — Карта и приватность
        SettingsGroupSection(title = "Карта и приватность") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val offlineSubtitle = if (atlas.activePackSizeMb > 0) {
                        "${atlas.activePackName} · ${atlas.activePackSizeMb} МБ"
                    } else {
                        "Скачать карту города"
                    }
                    SettingsListNavigationRow(
                        icon = TvIcon.DownloadOffline,
                        title = "Офлайн-карты",
                        subtitle = offlineSubtitle,
                        onClick = onOpenOfflinePacks,
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(
                            start = theme.metrics.spacingLg + theme.metrics.spacingXl + theme.metrics.spacingMd,
                        ),
                    )
                    val privacySubtitle = privacySubtitleOverride ?: if (atlas.activePrivacyZoneCount > 0) {
                        "Дом скрыт (${atlas.activePrivacyZoneCount})"
                    } else {
                        "Скрыть домашний адрес на карте"
                    }
                    SettingsListNavigationRow(
                        icon = TvIcon.Shield,
                        title = "Зоны приватности",
                        subtitle = privacySubtitle,
                        onClick = onOpenPrivacyZones,
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(
                            start = theme.metrics.spacingLg + theme.metrics.spacingXl + theme.metrics.spacingMd,
                        ),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchHudSecondary)
                            .clickable { onToggleAutoPause(!autoPauseEnabled) }
                            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(
                            icon = TvIcon.Pause,
                            size = theme.metrics.spacingXl,
                            tint = theme.colors.inkPrimary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Автопауза на светофорах",
                                style = theme.typography.bodyPrimary.textStyle,
                                color = theme.colors.inkPrimary,
                            )
                            Text(
                                text = "Ставит таймер на паузу при остановке и сам продолжает движение",
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.inkSecondary,
                            )
                        }
                        Switch(
                            checked = autoPauseEnabled,
                            onCheckedChange = onToggleAutoPause,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = theme.colors.inkOnAccent,
                                checkedTrackColor = theme.colors.accentPrimary,
                                uncheckedThumbColor = theme.colors.inkTertiary,
                                uncheckedTrackColor = theme.colors.surfaceElevated,
                            ),
                        )
                    }
                }
            }
        }

        // Group 3 — Данные и перенос
        SettingsGroupSection(title = "Данные и перенос") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsListNavigationRow(
                        icon = TvIcon.Plus,
                        title = "Импорт поездок",
                        subtitle = "Файлы .fit, .gpx, .tcx и архивы .zip",
                        onClick = onOpenImport,
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(
                            start = theme.metrics.spacingLg + theme.metrics.spacingXl + theme.metrics.spacingMd,
                        ),
                    )
                    SettingsListNavigationRow(
                        icon = TvIcon.Archive,
                        title = "Резервная копия",
                        subtitle = "Все поездки, открытая карта и гараж",
                        onClick = onOpenBackup,
                    )
                }
            }
        }

        // Group 4 — Подписка и приложение
        SettingsGroupSection(title = "Подписка и приложение") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsListNavigationRow(
                        icon = TvIcon.Hexagon,
                        title = "TraVerse Pro",
                        subtitle = if (hasProAccess) "Подписка активна" else "Все регионы мира и безлимитные маршруты",
                        iconTint = theme.colors.accentPrimary,
                        onClick = onOpenPaywall,
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(
                            start = theme.metrics.spacingLg + theme.metrics.spacingXl + theme.metrics.spacingMd,
                        ),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(theme.metrics.spacingLg),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "О приложении",
                                style = theme.typography.bodyPrimary.textStyle,
                                color = theme.colors.inkPrimary,
                            )
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.inkSecondary,
                            )
                        }
                        Text(
                            text = "Картография © OpenStreetMap contributors · Офлайн-маршрутизация на устройстве.",
                            style = theme.typography.captionMetric.textStyle,
                            color = theme.colors.inkTertiary,
                        )
                        TraVerseLegalLinksRow()

                        if (!diagnosticsStatusMessage.isNullOrBlank()) {
                            TvToast(message = diagnosticsStatusMessage, tone = diagnosticsStatusTone)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = theme.metrics.touchMin)
                                .clickable(onClick = onExportDiagnostics),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = "Экспортировать диагностику",
                                style = theme.typography.bodySecondary.textStyle,
                                color = theme.colors.inkSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGroupSection(
    title: String,
    content: @Composable () -> Unit,
) {
    val theme = LocalTvTheme.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm + theme.strongBorder),
    ) {
        Text(
            text = title,
            style = theme.typography.sectionTitle.textStyle,
            color = theme.colors.inkPrimary,
        )
        content()
    }
}

@Composable
private fun SettingsListNavigationRow(
    icon: TvIcon,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    iconTint: Color? = null,
) {
    val theme = LocalTvTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = theme.metrics.touchHudSecondary + theme.metrics.spacingSm)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button }
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvIconView(
            icon = icon,
            size = theme.metrics.spacingXl,
            tint = iconTint ?: theme.colors.inkSecondary,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Text(
                text = title,
                style = theme.typography.bodyPrimary.textStyle,
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TvIconView(
            icon = TvIcon.ChevronForward,
            size = theme.metrics.spacingLg,
            tint = theme.colors.inkTertiary,
        )
    }
}

@Composable
private fun SettingsKeyValueRow(
    label: String,
    value: String,
) {
    val theme = LocalTvTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = theme.metrics.touchMin)
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = theme.typography.bodyPrimary.textStyle,
            color = theme.colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = theme.typography.metricInline.textStyle,
            color = theme.colors.inkPrimary,
        )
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
    val actionHeight = theme.metrics.touchHudSecondary

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Настройки",
            screenTitle = "Резервная копия",
            onBack = onBackToAtlas,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingLg),
        ) {
            Text(
                text = "Все поездки, открытая карта и гараж в одном файле. Можно сохранить на телефон или перенести на новое устройство.",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkSecondary,
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsKeyValueRow(
                        label = "Поездок",
                        value = TraVerseUiProjector.formatIntSpaced(databaseSummary.mainRideCount),
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                    )
                    SettingsKeyValueRow(
                        label = "Открытых участков",
                        value = TraVerseUiProjector.formatIntSpaced(databaseSummary.unlockedHexCount),
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                    )
                    SettingsKeyValueRow(
                        label = "Велосипедов и зон",
                        value = "${databaseSummary.bikeCount} · ${databaseSummary.activePrivacyZoneCount}",
                    )
                    HorizontalDivider(
                        thickness = theme.hairlineBorder,
                        color = theme.colors.borderSeparator,
                        modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                    )
                    SettingsKeyValueRow(
                        label = "Размер архива",
                        value = TraVerseUiProjector.formatDatabaseSize(databaseSummary.mainDatabaseSizeBytes),
                    )
                }
            }

            if (!backupStatusMessage.isNullOrBlank()) {
                TvToast(message = backupStatusMessage, tone = backupStatusTone)
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = actionHeight)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.accentPrimary,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = actionHeight)
                        .clickable(enabled = !isBackupBusy, onClick = onExportAtlasZip)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (isBackupBusy) "Сохраняем…" else "Сохранить копию (.zip)",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkOnAccent,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusMd),
                color = theme.colors.surfaceElevated,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                        .clickable(enabled = !isBackupBusy, onClick = onRestoreAtlasZip)
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Восстановить из копии",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                }
            }
        }
    }
}

@Composable
fun DataMilestoneShareCardScreen(
    spec: MilestonePostcardSpec,
    privacyStatus: PrivacyMaskDisplayStatus = PrivacyZoneStatusFormatter.format(emptyList()),
    hideHomeEnabled: Boolean = true,
    onToggleHideHome: (Boolean) -> Unit = {},
    onConfigurePrivacyZone: () -> Unit = {},
    statusMessage: String?,
    statusTone: TvToastTone,
    isRenderingPng: Boolean,
    onShareMilestonePostcard: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val effectiveHideHome = privacyStatus.hasActiveZones && hideHomeEnabled

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Журнал",
            screenTitle = "Открытка 9:16",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(theme.metrics.radiusXl),
                color = theme.colors.surfaceCard,
                border = if (theme.isDarkAppearance) {
                    BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        val gridColor = theme.colors.borderSeparator
                        val corridorColor = theme.mapFog.plannedRoute
                        val amberColor = theme.colors.accentSecondary
                        val haloColor = theme.colors.inkInverse
                        val privacyFill = theme.mapFog.privacyZone
                        val privacyStroke = theme.colors.accentPrimary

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

                            if (effectiveHideHome && spec.showPrivacyZoneChip) {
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

                        TvOverlayBadge(
                            leadingText = when {
                                !privacyStatus.hasActiveZones -> PrivacyZoneStatusFormatter.NOT_CONFIGURED_RU
                                effectiveHideHome -> privacyStatus.badgeTextRu
                                else -> "Полный трек"
                            },
                            trailingText = spec.attributionText,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(theme.colors.surfaceElevated)
                            .padding(theme.metrics.spacingLg),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    ) {
                        Text(
                            text = spec.headlineText,
                            style = theme.typography.titleScreen.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = "${spec.islandStatText} · ${spec.unlockedHexesText}",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                            maxLines = 2,
                        )
                    }
                }
            }

            // Honest Privacy Zone toggle: enabled with real radius when configured, disabled + tap-to-configure when 0 zones
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceCard,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = theme.metrics.touchHudSecondary)
                        .clickable {
                            if (privacyStatus.hasActiveZones) {
                                onToggleHideHome(!hideHomeEnabled)
                            } else {
                                onConfigurePrivacyZone()
                            }
                        }
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(
                            icon = TvIcon.Shield,
                            size = theme.metrics.spacingXl,
                            tint = if (effectiveHideHome) theme.colors.wearOk else theme.colors.inkTertiary,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                            Text(
                                text = privacyStatus.toggleLabelRu,
                                style = theme.typography.bodyPrimary.textStyle,
                                color = theme.colors.inkPrimary,
                            )
                            if (!privacyStatus.helperHintRu.isNullOrBlank()) {
                                Text(
                                    text = privacyStatus.helperHintRu,
                                    style = theme.typography.bodySecondary.textStyle,
                                    color = theme.colors.inkSecondary,
                                )
                            }
                        }
                    }
                    Switch(
                        checked = effectiveHideHome,
                        enabled = privacyStatus.hasActiveZones,
                        onCheckedChange = { if (privacyStatus.hasActiveZones) onToggleHideHome(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = theme.colors.inkOnAccent,
                            checkedTrackColor = theme.colors.accentPrimary,
                            uncheckedThumbColor = theme.colors.inkTertiary,
                            uncheckedTrackColor = theme.colors.surfaceElevated,
                        ),
                    )
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                TvToast(message = statusMessage, tone = statusTone)
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchHudSecondary)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.accentPrimary,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchHudSecondary)
                        .clickable(enabled = !isRenderingPng, onClick = onShareMilestonePostcard)
                        .padding(horizontal = theme.metrics.spacingLg),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(icon = TvIcon.Share, size = theme.metrics.spacingXl, tint = theme.colors.inkOnAccent)
                    Text(
                        text = if (isRenderingPng) "Готовим открытку…" else "Поделиться",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkOnAccent,
                    )
                }
            }
        }
    }
}
