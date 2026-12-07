package com.traverse.designsystem.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.traverse.designsystem.TvSurfaceContainer
import com.traverse.designsystem.TvSurfaceMode
import com.traverse.designsystem.TvThemeProvider
import com.traverse.designsystem.components.TvAlertBanner
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvEmptyStateCard
import com.traverse.designsystem.components.TvFloatingBarAction
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvInverseHeaderPill
import com.traverse.designsystem.components.TvLeaderRow
import com.traverse.designsystem.components.TvLeaderRowAccent
import com.traverse.designsystem.components.TvLoadingSkeleton
import com.traverse.designsystem.components.TvManeuverBanner
import com.traverse.designsystem.components.TvMediaSummaryCard
import com.traverse.designsystem.components.TvMediaSummaryStatus
import com.traverse.designsystem.components.TvMetricAccent
import com.traverse.designsystem.components.TvMetricCell
import com.traverse.designsystem.components.TvOverlayBadge
import com.traverse.designsystem.components.TvPillSelection
import com.traverse.designsystem.components.TvPillSwitcher
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvProfileMetricItem
import com.traverse.designsystem.components.TvProfileMetricTone
import com.traverse.designsystem.components.TvProfileSummaryCard
import com.traverse.designsystem.components.TvRoundHudButton
import com.traverse.designsystem.components.TvRoundHudButtonRole
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvSelectableTierCard
import com.traverse.designsystem.components.TvStatusBanner
import com.traverse.designsystem.components.TvStatusBannerTone
import com.traverse.designsystem.components.TvStatusChip
import com.traverse.designsystem.components.TvStatusChipState
import com.traverse.designsystem.components.TvTactileDock
import com.traverse.designsystem.components.TvTactileScrubber
import com.traverse.designsystem.components.TvTierBadgeTone
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.components.TvTopFloatingBar
import com.traverse.designsystem.components.TvWarningActionCard
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvFontFamilies
import com.traverse.designsystem.generated.TvThemeMode
import kotlin.math.roundToInt

enum class TvCatalogFontScalePreset(val label: String, val scale: Float) {
    Standard("100%", 1.0f),
    Large("135%", 1.35f),
    Accessibility200("200%", 2.0f),
}

enum class TvCatalogLocalePreset(val label: String) {
    Ru("RU"),
    RuDeStress("RU/DE"),
}

@Composable
fun TvDesignSystemCatalogScreen(
    initialMode: TvThemeMode = TvThemeMode.AtlasLight,
    initialSurfaceMode: TvSurfaceMode = TvSurfaceMode.Glass,
    initialReduceTransparency: Boolean = false,
    initialFontScale: TvCatalogFontScalePreset = TvCatalogFontScalePreset.Standard,
    initialLocale: TvCatalogLocalePreset = TvCatalogLocalePreset.Ru,
    fontFamilies: TvFontFamilies = TvFontFamilies.DeviceDefaults,
) {
    var selectedMode by remember { mutableStateOf(initialMode) }
    var surfaceMode by remember { mutableStateOf(initialSurfaceMode) }
    var reduceTransparency by remember { mutableStateOf(initialReduceTransparency) }
    var fontScalePreset by remember { mutableStateOf(initialFontScale) }
    var localePreset by remember { mutableStateOf(initialLocale) }
    var pillSelection by remember { mutableStateOf(TvPillSelection.Left) }
    var scrubberValue by remember { mutableFloatStateOf(0.62f) }
    var selectedTier by remember { mutableIntStateOf(0) }

    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, fontScalePreset) {
        Density(density = baseDensity.density, fontScale = fontScalePreset.scale)
    }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        TvThemeProvider(mode = selectedMode, fontFamilies = fontFamilies) {
            val theme = LocalTvTheme.current
            val isStress = localePreset == TvCatalogLocalePreset.RuDeStress

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(theme.colors.surfaceBase)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = theme.metrics.safeAreaSide)
                    .padding(top = theme.metrics.spacingLg, bottom = theme.metrics.safeAreaBottom),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacing2xl),
            ) {
                CatalogHeader()
                CatalogControlsPanel(
                    selectedMode = selectedMode,
                    onSelectMode = { selectedMode = it },
                    surfaceMode = surfaceMode,
                    onSelectSurfaceMode = { surfaceMode = it },
                    reduceTransparency = reduceTransparency,
                    onToggleReduceTransparency = { reduceTransparency = it },
                    fontScalePreset = fontScalePreset,
                    onSelectFontScale = { fontScalePreset = it },
                    localePreset = localePreset,
                    onSelectLocale = { localePreset = it },
                )
                Section1Controls(
                    isStress = isStress,
                    pillSelection = pillSelection,
                    onSelectPill = { pillSelection = it },
                    scrubberValue = scrubberValue,
                    onScrubberChange = { scrubberValue = it },
                )
                Section2NavigationAndCards(
                    isStress = isStress,
                    surfaceMode = surfaceMode,
                    reduceTransparency = reduceTransparency,
                    selectedTier = selectedTier,
                    onSelectTier = { selectedTier = it },
                )
                Section3HudAndOverlays(
                    isStress = isStress,
                    surfaceMode = surfaceMode,
                    reduceTransparency = reduceTransparency,
                )
                Section4States()
            }
        }
    }
}

@Composable
private fun CatalogHeader() {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
        TvInverseHeaderPill(title = "DESIGN SYSTEM · V0.2.0", value = "147 TOKENS · 23 TV*")
        Text(
            text = "TraVerse Design System Catalog",
            style = theme.typography.headingH1.textStyle,
            color = theme.colors.inkPrimary,
        )
        Text(
            text = "23 domain-neutral Jetpack Compose primitives across AtlasLight, AtlasDark, SunlightHUD, RU/DE wrap, and 200% font scale.",
            style = theme.typography.bodyRegular.textStyle,
            color = theme.colors.inkSecondary,
        )
    }
}

@Composable
private fun CatalogControlsPanel(
    selectedMode: TvThemeMode,
    onSelectMode: (TvThemeMode) -> Unit,
    surfaceMode: TvSurfaceMode,
    onSelectSurfaceMode: (TvSurfaceMode) -> Unit,
    reduceTransparency: Boolean,
    onToggleReduceTransparency: (Boolean) -> Unit,
    fontScalePreset: TvCatalogFontScalePreset,
    onSelectFontScale: (TvCatalogFontScalePreset) -> Unit,
    localePreset: TvCatalogLocalePreset,
    onSelectLocale: (TvCatalogLocalePreset) -> Unit,
) {
    val theme = LocalTvTheme.current
    TvSurfaceContainer(
        modifier = Modifier.fillMaxWidth(),
        preferredMode = surfaceMode,
        reduceTransparency = reduceTransparency,
    ) {
        Column(
            modifier = Modifier.padding(theme.metrics.spacingLg),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Text(
                text = "THEME MODE",
                style = theme.typography.monoLabel.textStyle,
                color = theme.colors.inkMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvThemeMode.entries.forEach { mode ->
                    val active = mode == selectedMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .clip(RoundedCornerShape(theme.metrics.radiusMd))
                            .background(if (active) theme.colors.surfaceInversePill else theme.colors.surfaceCard)
                            .clickable { onSelectMode(mode) }
                            .padding(horizontal = theme.metrics.spacingSm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.displayName,
                            style = theme.typography.monoCapsule.textStyle,
                            color = if (active) theme.colors.inkInverse else theme.colors.inkPrimary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvCatalogFontScalePreset.entries.forEach { preset ->
                    val active = preset == fontScalePreset
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .clip(RoundedCornerShape(theme.metrics.radiusMd))
                            .background(if (active) theme.colors.surfaceInversePill else theme.colors.surfaceCard)
                            .clickable { onSelectFontScale(preset) }
                            .padding(horizontal = theme.metrics.spacingSm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Scale ${preset.label}",
                            style = theme.typography.monoCapsule.textStyle,
                            color = if (active) theme.colors.inkInverse else theme.colors.inkPrimary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                TvSurfaceMode.entries.forEach { mode ->
                    val active = mode == surfaceMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchMin)
                            .clip(RoundedCornerShape(theme.metrics.radiusMd))
                            .background(if (active) theme.colors.accentCorridor else theme.colors.surfaceCard)
                            .clickable { onSelectSurfaceMode(mode) }
                            .padding(horizontal = theme.metrics.spacingSm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mode.displayName,
                            style = theme.typography.bodyCaption.textStyle,
                            color = if (active) theme.colors.inkOnAccent else theme.colors.inkPrimary,
                        )
                    }
                }
            }

            TvPillSwitcher(
                leftTitle = "RU STANDARD",
                rightTitle = "RU/DE STRESS",
                selection = if (localePreset == TvCatalogLocalePreset.Ru) TvPillSelection.Left else TvPillSelection.Right,
                onSelect = { sel ->
                    onSelectLocale(if (sel == TvPillSelection.Left) TvCatalogLocalePreset.Ru else TvCatalogLocalePreset.RuDeStress)
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Simulate Reduce Transparency",
                    style = theme.typography.bodyMedium.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Switch(
                    checked = reduceTransparency,
                    onCheckedChange = onToggleReduceTransparency,
                )
            }
        }
    }
}

@Composable
private fun Section1Controls(
    isStress: Boolean,
    pillSelection: TvPillSelection,
    onSelectPill: (TvPillSelection) -> Unit,
    scrubberValue: Float,
    onScrubberChange: (Float) -> Unit,
) {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "01 · CONTROLS (7 COMPONENTS)",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        TvPrimaryButton(
            title = if (isStress) "KOSTENLOS FORTFAHREN · НАЧАТЬ МАРШРУТ" else "НАЧАТЬ МАРШРУТ",
            onClick = {},
        )
        TvPrimaryButton(
            title = if (isStress) "VORBEREITUNG LÄUFT…" else "ПОДГОТОВКА МАРШРУТА…",
            onClick = {},
            state = TvPrimaryButtonState.Loading,
        )
        TvPrimaryButton(
            title = if (isStress) "NICHT VERFÜGBAR · НЕТ СИГНАЛА" else "НЕДОСТУПНО",
            onClick = {},
            state = TvPrimaryButtonState.Disabled,
        )
        TvSecondaryButton(
            title = if (isStress) "GPX-DATEI LOKAL EXPORTIEREN" else "ЭКСПОРТ .GPX",
            onClick = {},
        )
        TvSecondaryButton(
            title = "ЭКСПОРТ НЕДОСТУПЕН",
            onClick = {},
            state = TvSecondaryButtonState.Disabled,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
            TvRoundHudButton(icon = TvIcon.Pause, contentDescription = "Pause", onClick = {}, role = TvRoundHudButtonRole.Primary)
            TvRoundHudButton(icon = TvIcon.Lock, contentDescription = "Lock", onClick = {}, role = TvRoundHudButtonRole.Secondary)
            TvRoundHudButton(icon = TvIcon.Voice, contentDescription = "Voice", onClick = {}, role = TvRoundHudButtonRole.Secondary)
            TvRoundHudButton(icon = TvIcon.Plus, contentDescription = "Marker", onClick = {}, role = TvRoundHudButtonRole.Secondary)
        }
        TvPillSwitcher(
            leftTitle = if (isStress) "KARTE · АТЛАС" else "АТЛАС",
            rightTitle = if (isStress) "HÖHENPROFIL · РЕЛЬЕФ" else "РЕЛЬЕФ",
            selection = pillSelection,
            onSelect = onSelectPill,
        )
        TvTactileScrubber(
            value = scrubberValue,
            valueLabel = "${(15 + scrubberValue * 75).roundToInt()} МИН",
            onValueChange = onScrubberChange,
            contentDescription = "Duration",
        )
        TvInverseHeaderPill(
            title = if (isStress) "ERKUNDET · ОТКРЫТО РАЙОНА" else "ОТКРЫТО РАЙОНА",
            value = "49% · 538 H3",
        )
        Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
            TvLeaderRow(
                label = if (isStress) "NEUE SEKTOREN · НОВЫХ ГЕКСОВ H3" else "НОВЫХ ГЕКСОВ H3",
                value = "+15 H3",
                accent = TvLeaderRowAccent.Cobalt,
            )
            TvLeaderRow(label = "ДИСТАНЦИЯ", value = "18.4 КМ", accent = TvLeaderRowAccent.Default)
            TvLeaderRow(label = "ПОДЪЁМ", value = "+240 М", accent = TvLeaderRowAccent.Amber)
            TvLeaderRow(label = "ИСКЛЮЧЕНО", value = "4.2 КМ", accent = TvLeaderRowAccent.Red)
        }
    }
}

@Composable
private fun Section2NavigationAndCards(
    isStress: Boolean,
    surfaceMode: TvSurfaceMode,
    reduceTransparency: Boolean,
    selectedTier: Int,
    onSelectTier: (Int) -> Unit,
) {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "02 · NAVIGATION, CARDS & DOCK (6 COMPONENTS)",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        TvTopFloatingBar(
            title = if (isStress) "ZENTRUM · ЦЕНТР АТЛАСА" else "АТЛАС · ЦЕНТР",
            actions = listOf(
                TvFloatingBarAction(id = "layers", icon = TvIcon.Layers, contentDescription = "Layers", onClick = {}),
                TvFloatingBarAction(id = "recenter", icon = TvIcon.Recenter, contentDescription = "Recenter", onClick = {}),
            ),
            horizontalPadding = 0.dp,
            preferredMode = surfaceMode,
            reduceTransparency = reduceTransparency,
        )
        TvTactileDock(
            preferredMode = surfaceMode,
            reduceTransparency = reduceTransparency,
        ) {
            TvInverseHeaderPill(title = "СВОДКА ПОЕЗДКИ", value = "14.20 КМ")
            Text(
                text = "Матовая шторка с радиусом 24dp и обязательной непрозрачностью в SunlightHUD.",
                style = theme.typography.bodyCaption.textStyle,
                color = theme.colors.inkSecondary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TvMediaSummaryCard(
            eyebrow = if (isStress) "OFFLINE BEREIT · 20 МИН · ОФЛАЙН ОК" else "МАРШРУТ · 20 МИН · ОФЛАЙН ОК",
            title = "Ботанический квартал",
            subtitle = "Утренний коридор к кромке тумана",
            primaryMeta = "6.8 КМ · +15 ГЕКСОВ H3",
            secondaryMeta = "ПРОФИЛЬ · ГОРОД",
            status = TvMediaSummaryStatus.Ready,
            mediaTag = "Обзор ›",
        )
        TvMediaSummaryCard(
            eyebrow = "ЗАГРУЗКА ПАКЕТА · 68%",
            title = "Набережный контур",
            subtitle = "Ожидание офлайн-индекса маршрута",
            primaryMeta = "12.4 КМ · +28 ГЕКСОВ H3",
            secondaryMeta = "ОФЛАЙН-ОЧЕРЕДЬ",
            status = TvMediaSummaryStatus.Downloading,
            mediaTag = "68%",
        )
        TvProfileSummaryCard(
            title = "Canyon Grizl CF 7",
            subtitle = "Профиль маршрутизации: Лёгкий гравий · По умолч.",
            badgeText = "1 428 КМ",
            metrics = listOf(
                TvProfileMetricItem(id = "m1", label = "ЦЕПЬ: 240/300 КМ", value = "80%", progress = 0.80f, tone = TvProfileMetricTone.Amber),
                TvProfileMetricItem(id = "m2", label = "КОЛОДКИ: 1100/1500 КМ", value = "73%", progress = 0.73f, tone = TvProfileMetricTone.Green),
            ),
        )
        TvDownloadRowCard(
            title = "Амстердам и окрестности",
            subtitle = "68 МБ · Векторная карта + велограф + H3",
            actionLabel = "СКАЧАТЬ",
            state = TvDownloadRowState.Default,
            onActionClick = {},
        )
        TvDownloadRowCard(
            title = "Берлин · Центр",
            subtitle = "46 МБ из 68 МБ · Карта + граф + H3",
            actionLabel = "68%",
            state = TvDownloadRowState.Downloading,
            progress = 0.68f,
        )
        TvDownloadRowCard(
            title = "Мюнхен · Юг",
            subtitle = if (isStress) "VERBINDUNG UNTERBROCHEN · Сеть прервана на 68%" else "Сеть прервана на 68% · Прогресс сохранён",
            actionLabel = "ПОВТОРИТЬ",
            state = TvDownloadRowState.OfflineError,
            progress = 0.68f,
            onActionClick = {},
        )
        TvDownloadRowCard(
            title = "Утрехт · Восток",
            subtitle = "68 МБ · Активен офлайн (v2026.12)",
            actionLabel = "ГОТОВ",
            state = TvDownloadRowState.Installed,
        )
        TvSelectableTierCard(
            title = "Годовой план",
            priceText = "$29.99 / год",
            subtitle = "~$2.50 / мес · Автопродление, отмена в любой момент",
            badgeText = "14 ДНЕЙ БЕСПЛАТНО · ЛУЧШИЙ ВЫБОР",
            badgeTone = TvTierBadgeTone.Highlighted,
            isSelected = selectedTier == 0,
            onSelect = { onSelectTier(0) },
        )
        TvSelectableTierCard(
            title = "Месячный план",
            priceText = "$4.99 / мес",
            subtitle = "Помесячное продление · Без долгой привязки",
            badgeText = "ГИБКИЙ СЕЗОННЫЙ",
            badgeTone = TvTierBadgeTone.Subtle,
            isSelected = selectedTier == 1,
            onSelect = { onSelectTier(1) },
        )
    }
}

@Composable
private fun Section3HudAndOverlays(
    isStress: Boolean,
    surfaceMode: TvSurfaceMode,
    reduceTransparency: Boolean,
) {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "03 · MAP OVERLAYS & HUD (5 COMPONENTS)",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        TvManeuverBanner(
            distanceText = "150 М",
            instructionText = if (isStress) "RECHTS ABBIEGEN · НАПРАВО НА НАБЕРЕЖНУЮ" else "НАПРАВО · НАБЕРЕЖНАЯ",
            icon = TvIcon.TurnRight,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            TvMetricCell(value = "14.20", unit = "КМ", label = "ДИСТАНЦИЯ", accent = TvMetricAccent.Primary, modifier = Modifier.weight(1f))
            TvMetricCell(value = "018", unit = "H3", label = "НОВЫХ ГЕКСОВ", accent = TvMetricAccent.Cobalt, modifier = Modifier.weight(1f))
            TvMetricCell(value = "2.1", unit = "КМ", label = "ДО ЦЕЛИ", accent = TvMetricAccent.Red, modifier = Modifier.weight(1f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
            TvStatusChip(label = if (isStress) "AUFZEICHNUNG · ЗАПИСЬ · WAL 1 ГЦ" else "ЗАПИСЬ · ОФЛАЙН · WAL 1 ГЦ", state = TvStatusChipState.Active)
            TvStatusChip(label = "ПАУЗА · ЗАПИСЬ ПРИОСТАНОВЛЕНА", state = TvStatusChipState.Paused)
            TvStatusChip(label = "НЕТ GPS · ТОННЕЛЬ · WAL ОК", state = TvStatusChipState.SignalLost)
        }
        TvOverlayBadge(
            leadingText = if (isStress) "PRIVATSPHÄRE-ZONE SCHÜTZEN" else "Защитная зона скрыта",
            trailingText = "© OpenStreetMap contributors",
            preferredMode = surfaceMode,
            reduceTransparency = reduceTransparency,
        )
        TvWarningActionCard(
            title = "КАРАНТИН СЕГМЕНТА · АНОМАЛИЯ СКОРОСТИ",
            message = "Последние 4.2 км (ср. 64 км/ч по ровному профилю рельефа) исключены из слоя тумана. Основной трек полностью сохранён.",
            primaryActionLabel = if (isStress) "ZUSCHNITT BEHALTEN · Оставить обрезку" else "Оставить обрезку",
            secondaryActionLabel = if (isStress) "ABFAHRT BESTÄTIGEN · Это был спуск" else "Это был спуск",
            onPrimaryAction = {},
            onSecondaryAction = {},
        )
    }
}

@Composable
private fun Section4States() {
    val theme = LocalTvTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd)) {
        Text(
            text = "04 · STATES (5 COMPONENTS)",
            style = theme.typography.monoLabel.textStyle,
            color = theme.colors.inkMuted,
        )
        TvStatusBanner(
            title = "ОФЛАЙН-РЕЖИМ · ЛОКАЛЬНЫЙ ГРАФ АКТИВЕН",
            message = "Локальный пакет «Амстердам» на устройстве: маршруты, туман и запись GPS работают на 100% без сети.",
            tone = TvStatusBannerTone.Amber,
        )
        TvAlertBanner(
            title = "СЛАБЫЙ GPS · ТОННЕЛЬ (< 300 М)",
            message = "WAL-журнал сохранён. Трек восстановится автоматически на выезде без телепортаций.",
        )
        TvEmptyStateCard(
            eyebrow = "ХОЛОДНЫЙ СТАРТ · 0% ОТКРЫТО",
            title = "Твой мир ждёт первого открытия",
            message = "Раскрой прошлые поездки из локального архива .zip или выезжай на короткий 15-минутный маршрут прямо от дома.",
            primaryActionLabel = "Маршрут 15 мин (+8 H3)",
            secondaryActionLabel = "Импорт треков",
            onPrimaryAction = {},
            onSecondaryAction = {},
        )
        Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
            TvToast(message = "Недостаточно места (<150 МБ резерв WAL)", tone = TvToastTone.Error)
            TvToast(message = "Экспорт .gpx и .zip архив сохранены локально", tone = TvToastTone.Success)
            TvToast(message = "Пропущено 2 дубля из локального ZIP-архива", tone = TvToastTone.Info)
        }
        TvLoadingSkeleton(lineCount = 4, reduceMotion = true)
    }
}
