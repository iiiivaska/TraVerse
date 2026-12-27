package com.traverse.app.ui.flows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.model.UuidV7
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

internal enum class MaintenanceIntervalMode {
    BY_DISTANCE_KM,
    BY_TIME_DAYS,
}

internal object SmartGarage22Formatter {
    fun iconForPreset(preset: MaintenanceComponentPreset): TvIcon = when (preset) {
        MaintenanceComponentPreset.CHAIN -> TvIcon.Link
        MaintenanceComponentPreset.BRAKE_PADS -> TvIcon.Wrench
        MaintenanceComponentPreset.TIRES -> TvIcon.Bicycle
        MaintenanceComponentPreset.CASSETTE -> TvIcon.Settings
        MaintenanceComponentPreset.TUBELESS_SEALANT -> TvIcon.RainDrop
        MaintenanceComponentPreset.FORK_SERVICE -> TvIcon.Elevation
        MaintenanceComponentPreset.CUSTOM -> TvIcon.Wrench
    }

    fun presetChipLabelRu(preset: MaintenanceComponentPreset): String = when (preset) {
        MaintenanceComponentPreset.CHAIN -> "Цепь (${preset.defaultIntervalKm} км)"
        MaintenanceComponentPreset.BRAKE_PADS -> "Колодки (${TraVerseUiProjector.formatIntSpaced(preset.defaultIntervalKm ?: 1500)} км)"
        MaintenanceComponentPreset.TIRES -> "Покрышки (${TraVerseUiProjector.formatIntSpaced(preset.defaultIntervalKm ?: 4000)} км)"
        MaintenanceComponentPreset.CASSETTE -> "Кассета (${TraVerseUiProjector.formatIntSpaced(preset.defaultIntervalKm ?: 5000)} км)"
        MaintenanceComponentPreset.TUBELESS_SEALANT -> "Герметик (${preset.defaultIntervalDays} дн.)"
        MaintenanceComponentPreset.FORK_SERVICE -> "ТО вилки (${preset.defaultIntervalDays} дн.)"
        MaintenanceComponentPreset.CUSTOM -> "Свой"
    }

    fun groupHistoryByMonthRu(
        entries: List<MaintenanceHistoryEntry>,
    ): List<Pair<String, List<MaintenanceHistoryEntry>>> {
        if (entries.isEmpty()) return emptyList()
        val sorted = entries.sortedByDescending { it.servicedAtMs }
        val monthFmt = SimpleDateFormat("LLLL yyyy", Locale("ru", "RU")).apply {
            timeZone = TimeZone.getDefault()
        }
        val grouped = LinkedHashMap<String, MutableList<MaintenanceHistoryEntry>>()
        for (entry in sorted) {
            val raw = monthFmt.format(Date(entry.servicedAtMs)).trim()
            val header = raw.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale("ru", "RU")) else it.toString()
            }
            grouped.getOrPut(header) { ArrayList() }.add(entry)
        }
        return grouped.entries.map { it.key to it.value }
    }

    fun formatHistoryDateAndOdometerRu(entry: MaintenanceHistoryEntry): String {
        val dateFmt = SimpleDateFormat("d MMM yyyy", Locale("ru", "RU")).apply {
            timeZone = TimeZone.getDefault()
        }
        val dateText = dateFmt.format(Date(entry.servicedAtMs))
        val km = (entry.odometerMeters / 1_000.0).roundToInt().coerceAtLeast(0)
        return "$dateText · ${TraVerseUiProjector.formatIntSpaced(km)} км"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AddMaintenanceComponentBottomSheet(
    presets: List<MaintenanceComponentPreset>,
    onDismiss: () -> Unit,
    onAddComponent: (
        preset: MaintenanceComponentPreset,
        title: String?,
        intervalKm: Int?,
        intervalDays: Int?,
        alreadyUsedKm: Double,
        alreadyElapsedDays: Int,
        notes: String?,
    ) -> Unit,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedPreset by remember { mutableStateOf(MaintenanceComponentPreset.TIRES) }
    var titleText by remember(selectedPreset) {
        mutableStateOf(
            if (selectedPreset == MaintenanceComponentPreset.CUSTOM) "" else selectedPreset.defaultTitleRu,
        )
    }
    var intervalMode by remember(selectedPreset) {
        mutableStateOf(
            if (selectedPreset.defaultIntervalKm == null && selectedPreset.defaultIntervalDays != null) {
                MaintenanceIntervalMode.BY_TIME_DAYS
            } else {
                MaintenanceIntervalMode.BY_DISTANCE_KM
            },
        )
    }
    var intervalKmText by remember(selectedPreset) {
        mutableStateOf((selectedPreset.defaultIntervalKm ?: 1_000).toString())
    }
    var intervalDaysText by remember(selectedPreset) {
        mutableStateOf((selectedPreset.defaultIntervalDays ?: 90).toString())
    }
    var alreadyUsedText by remember(selectedPreset, intervalMode) { mutableStateOf("0") }
    var notesText by remember { mutableStateOf("") }

    val parsedIntervalKm = intervalKmText.toIntOrNull()?.takeIf { it > 0 }
    val parsedIntervalDays = intervalDaysText.toIntOrNull()?.takeIf { it > 0 }
    val canSubmit = when (intervalMode) {
        MaintenanceIntervalMode.BY_DISTANCE_KM -> parsedIntervalKm != null
        MaintenanceIntervalMode.BY_TIME_DAYS -> parsedIntervalDays != null
    } && (selectedPreset != MaintenanceComponentPreset.CUSTOM || titleText.trim().isNotEmpty())

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = theme.colors.surfaceElevated,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = theme.metrics.spacing3xl + theme.metrics.spacingXs, height = theme.metrics.spacingXs)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.inkTertiary.copy(alpha = 0.35f)),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Добавить компонент",
                    style = theme.typography.titleScreen.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Box(
                    modifier = Modifier
                        .size(theme.metrics.touchMin)
                        .clickable(onClick = onDismiss)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Закрыть"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(theme.metrics.spacing3xl)
                            .clip(CircleShape)
                            .background(theme.colors.surfaceSunken),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(icon = TvIcon.Close, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                    }
                }
            }

            // 7 Component Presets
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                presets.forEach { preset ->
                    val isSelected = selectedPreset == preset
                    Surface(
                        modifier = Modifier
                            .heightIn(min = theme.metrics.touchMin)
                            .semantics {
                                role = Role.RadioButton
                                selected = isSelected
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusChip),
                        color = if (isSelected) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken,
                        border = BorderStroke(
                            theme.hairlineBorder,
                            if (isSelected) theme.colors.accentPrimary else theme.colors.borderSubtle,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable {
                                    TvHaptics.perform(view, TvHapticCue.Selection)
                                    selectedPreset = preset
                                }
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvIconView(
                                icon = SmartGarage22Formatter.iconForPreset(preset),
                                size = theme.metrics.spacingLg,
                                tint = if (isSelected) theme.colors.accentPrimary else theme.colors.inkSecondary,
                            )
                            Text(
                                text = SmartGarage22Formatter.presetChipLabelRu(preset),
                                style = theme.typography.captionMetric.textStyle.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (isSelected) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = titleText,
                onValueChange = { titleText = it.take(40) },
                label = {
                    Text(
                        text = "Название компонента",
                        style = theme.typography.bodySecondary.textStyle,
                    )
                },
                placeholder = {
                    Text(
                        text = selectedPreset.defaultTitleRu,
                        style = theme.typography.bodySecondary.textStyle,
                    )
                },
                singleLine = true,
                textStyle = theme.typography.bodyPrimary.textStyle,
                modifier = Modifier.fillMaxWidth(),
            )

            // Segmented control: По пробегу (км) | По времени (дни) on clear surface.sunken track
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
                    val modes = listOf(
                        MaintenanceIntervalMode.BY_DISTANCE_KM to "По пробегу (км)",
                        MaintenanceIntervalMode.BY_TIME_DAYS to "По времени (дни)",
                    )
                    modes.forEach { (mode, label) ->
                        val active = intervalMode == mode
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    role = Role.Tab
                                    selected = active
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusBadgeSm + theme.strongBorder),
                            color = if (active) theme.colors.surfaceElevated else Color.Transparent,
                            shadowElevation = if (active && !theme.isDarkAppearance) theme.elevation.cardSubtle.elevation else 0.dp,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        intervalMode = mode
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = theme.typography.captionMetric.textStyle.copy(
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (active) theme.colors.inkPrimary else theme.colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Quick interval presets + numeric input
            val quickValues = if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) {
                selectedPreset.quickKmOptions.ifEmpty { listOf(500, 1000, 3000) }
            } else {
                selectedPreset.quickDayOptions.ifEmpty { listOf(60, 90, 180) }
            }
            val unitSuffix = if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) "км" else "дн."
            val currentIntervalText = if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) intervalKmText else intervalDaysText
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                quickValues.take(4).forEach { value ->
                    val active = currentIntervalText == value.toString()
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .semantics { role = Role.RadioButton },
                        shape = RoundedCornerShape(theme.metrics.radiusChip),
                        color = if (active) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken,
                        border = BorderStroke(
                            theme.hairlineBorder,
                            if (active) theme.colors.accentPrimary else theme.colors.borderSubtle,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable {
                                    TvHaptics.perform(view, TvHapticCue.Selection)
                                    if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) {
                                        intervalKmText = value.toString()
                                    } else {
                                        intervalDaysText = value.toString()
                                    }
                                }
                                .padding(horizontal = theme.metrics.spacingXs),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${TraVerseUiProjector.formatIntSpaced(value)} $unitSuffix",
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = if (active) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                OutlinedTextField(
                    value = currentIntervalText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(5)
                        if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) {
                            intervalKmText = digits
                        } else {
                            intervalDaysText = digits
                        }
                    },
                    label = {
                        Text(
                            text = if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) "Интервал, км" else "Интервал, дни",
                            style = theme.typography.captionMetric.textStyle,
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = theme.typography.bodyPrimary.textStyle,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = alreadyUsedText,
                    onValueChange = { raw -> alreadyUsedText = raw.filter { it.isDigit() }.take(5) },
                    label = {
                        Text(
                            text = if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) "Уже пройдено, км" else "Уже прошло, дн.",
                            style = theme.typography.captionMetric.textStyle,
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = theme.typography.bodyPrimary.textStyle,
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = notesText,
                onValueChange = { notesText = it.take(80) },
                label = {
                    Text(
                        text = "Заметка (необязательно)",
                        style = theme.typography.bodySecondary.textStyle,
                    )
                },
                placeholder = {
                    Text(
                        text = "Например, Squirt Wax или Pirelli Cinturato 40мм",
                        style = theme.typography.bodySecondary.textStyle,
                    )
                },
                singleLine = true,
                textStyle = theme.typography.bodyPrimary.textStyle,
                modifier = Modifier.fillMaxWidth(),
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.touchHudSecondary)
                    .semantics { role = Role.Button },
                shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                color = if (canSubmit) theme.colors.accentPrimary else theme.colors.surfaceSunken,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = theme.metrics.touchHudSecondary)
                        .clickable(enabled = canSubmit) {
                            TvHaptics.perform(view, TvHapticCue.Success)
                            val usedVal = alreadyUsedText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                            onAddComponent(
                                selectedPreset,
                                titleText.trim().takeIf { it.isNotEmpty() },
                                if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) parsedIntervalKm else null,
                                if (intervalMode == MaintenanceIntervalMode.BY_TIME_DAYS) parsedIntervalDays else null,
                                if (intervalMode == MaintenanceIntervalMode.BY_DISTANCE_KM) usedVal.toDouble() else 0.0,
                                if (intervalMode == MaintenanceIntervalMode.BY_TIME_DAYS) usedVal else 0,
                                notesText.trim().takeIf { it.isNotEmpty() },
                            )
                        }
                        .padding(horizontal = theme.metrics.spacingLg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Добавить компонент",
                        style = theme.typography.buttonLabel.textStyle,
                        color = if (canSubmit) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaintenanceHistoryBottomSheet(
    bikeName: String,
    entries: List<MaintenanceHistoryEntry>,
    onUpdateNote: (entryId: UuidV7, notes: String?) -> Unit,
    onDeleteEntry: (entryId: UuidV7) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val grouped = remember(entries) { SmartGarage22Formatter.groupHistoryByMonthRu(entries) }
    var editingEntry by remember { mutableStateOf<MaintenanceHistoryEntry?>(null) }

    editingEntry?.let { entry ->
        MaintenanceHistoryNoteDialog(
            entry = entry,
            onSaveNote = { newNote ->
                onUpdateNote(entry.id, newNote)
                editingEntry = null
            },
            onDelete = {
                onDeleteEntry(entry.id)
                editingEntry = null
            },
            onDismiss = { editingEntry = null },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = theme.colors.surfaceElevated,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = theme.metrics.spacing3xl + theme.metrics.spacingXs, height = theme.metrics.spacingXs)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.inkTertiary.copy(alpha = 0.35f)),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "История ТО",
                        style = theme.typography.titleScreen.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = bikeName,
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(theme.metrics.touchMin)
                        .clickable(onClick = onDismiss)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Закрыть историю ТО"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(theme.metrics.spacing3xl)
                            .clip(CircleShape)
                            .background(theme.colors.surfaceSunken),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(icon = TvIcon.Close, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                    }
                }
            }

            if (grouped.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(theme.metrics.radiusLg),
                    color = theme.colors.surfaceCard,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                ) {
                    Text(
                        text = "Записей обслуживания пока нет. Нажмите «Смазал» или «Заменил» — запись появится здесь автоматически.",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                        modifier = Modifier.padding(theme.metrics.spacingLg),
                    )
                }
            } else {
                grouped.forEach { (monthTitle, monthEntries) ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    ) {
                        Text(
                            text = monthTitle,
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkSecondary,
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(theme.metrics.radiusLg),
                            color = theme.colors.surfaceCard,
                            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                monthEntries.forEachIndexed { idx, entry ->
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            thickness = theme.hairlineBorder,
                                            color = theme.colors.borderSeparator,
                                            modifier = Modifier.padding(horizontal = theme.metrics.spacingLg),
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = theme.metrics.touchHudSecondary)
                                            .clickable {
                                                TvHaptics.perform(view, TvHapticCue.Selection)
                                                editingEntry = entry
                                            }
                                            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
                                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(theme.metrics.spacing3xl + theme.metrics.spacingXs)
                                                .clip(RoundedCornerShape(theme.metrics.radiusBadgeSm))
                                                .background(theme.colors.surfaceSunken),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TvIconView(
                                                icon = SmartGarage22Formatter.iconForPreset(entry.presetKind),
                                                size = theme.metrics.spacingLg,
                                                tint = theme.colors.accentPrimary,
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
                                                    text = entry.componentName,
                                                    style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                                    color = theme.colors.inkPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                                                    color = theme.colors.accentPrimarySoft,
                                                ) {
                                                    Text(
                                                        text = entry.actionLabel,
                                                        style = theme.typography.captionMetric.textStyle,
                                                        color = theme.colors.accentPrimary,
                                                        modifier = Modifier.padding(
                                                            horizontal = theme.metrics.spacingSm,
                                                            vertical = theme.hairlineBorder,
                                                        ),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = SmartGarage22Formatter.formatHistoryDateAndOdometerRu(entry),
                                                style = theme.typography.captionMetric.textStyle,
                                                color = theme.colors.inkSecondary,
                                                maxLines = 1,
                                            )
                                            if (!entry.notes.isNullOrBlank()) {
                                                Text(
                                                    text = entry.notes!!,
                                                    style = theme.typography.bodySecondary.textStyle,
                                                    color = theme.colors.inkPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        TvIconView(
                                            icon = TvIcon.ChevronForward,
                                            size = theme.metrics.spacingLg,
                                            tint = theme.colors.inkTertiary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MaintenanceHistoryNoteDialog(
    entry: MaintenanceHistoryEntry,
    onSaveNote: (String?) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val theme = LocalTvTheme.current
    var draftNote by remember(entry.id) { mutableStateOf(entry.notes.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.colors.surfaceElevated,
        title = {
            Text(
                text = "${entry.componentName} · ${entry.actionLabel}",
                style = theme.typography.sectionTitle.textStyle,
                color = theme.colors.inkPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
                Text(
                    text = SmartGarage22Formatter.formatHistoryDateAndOdometerRu(entry),
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkSecondary,
                )
                OutlinedTextField(
                    value = draftNote,
                    onValueChange = { draftNote = it.take(120) },
                    label = {
                        Text(
                            text = "Заметка об обслуживании",
                            style = theme.typography.bodySecondary.textStyle,
                        )
                    },
                    placeholder = {
                        Text(
                            text = "Смазка, модель колодок или давление…",
                            style = theme.typography.bodySecondary.textStyle,
                        )
                    },
                    singleLine = true,
                    textStyle = theme.typography.bodyPrimary.textStyle,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSaveNote(draftNote.trim().takeIf { it.isNotEmpty() }) },
            ) {
                Text(text = "Сохранить", style = theme.typography.buttonLabel.textStyle)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(
                            text = "Удалить",
                            style = theme.typography.buttonLabel.textStyle,
                            color = theme.colors.statusDanger,
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }
        },
    )
}
