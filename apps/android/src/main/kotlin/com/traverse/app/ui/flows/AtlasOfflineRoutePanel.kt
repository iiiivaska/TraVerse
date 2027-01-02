package com.traverse.app.ui.flows

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Surface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.traverse.app.di.AndroidVerifiedGuidanceRoute
import com.traverse.app.di.AtlasOfflineRoutes
import com.traverse.app.di.AtlasPlan
import com.traverse.app.di.AtlasSubmission
import com.traverse.app.ui.components.LiveRoutePreview
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.OfflineRouteCandidate
import com.traverse.domain.quest.OfflineRouteRequest
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteElevationProfile
import com.traverse.domain.quest.RoutePreviewGap
import kotlin.math.roundToInt

internal data class AtlasRouteDraft(
    val start: String = "",
    val finish: String = "",
    val loop: Boolean = true,
    val km: String = "15",
    val gain: Int = 0,
    val bike: BikeValhallaProfile,
) {
    override fun toString() = "AtlasRouteDraft(<redacted>)"

    fun request(road: RoadPreference): OfflineRouteRequest? {
        fun parse(text: String): GeoCoordinate? {
            val parts = text.trim().split(Regex("\\s+"))
            if (parts.size != 2) return null
            val lat = parts[0].replace(',', '.').toDoubleOrNull() ?: return null
            val lon = parts[1].replace(',', '.').toDoubleOrNull() ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return GeoCoordinate(lat, lon)
        }
        val a = parse(start) ?: return null
        val b = if (loop) null else parse(finish) ?: return null
        val meters = (km.replace(',', '.').toDoubleOrNull() ?: return null) * 1_000.0
        if (meters !in 1.0..500_000.0 || a == b) return null
        val elevation = when (gain) {
            1 -> RouteElevationProfile(maximumGainMeters = 100.0)
            2 -> RouteElevationProfile(minimumGainMeters = 300.0)
            else -> RouteElevationProfile()
        }
        return OfflineRouteRequest(a, b, meters, bike, road, elevation)
    }
}

internal fun releaseAtlasSurface(planner: AtlasOfflineRoutes) = planner.detach()

internal suspend fun receiveAtlasPlan(
    planner: AtlasOfflineRoutes,
    input: AtlasSubmission,
    result: AtlasPlan,
    submitted: State<AtlasSubmission?>,
    panel: MutableState<AtlasPlan?>,
) {
    if (submitted.value !== input || !input.active || panel.value != null) return
    val stale = AtlasPlan(notice = "Данные изменились. Постройте маршрут заново.")
    val offer = result.offer
    if (offer == null) {
        panel.value = if (result.options.isEmpty() || result.stillCurrent()) result else stale
        return
    }
    if (offer.submission !== input) return
    if (!result.stillCurrent()) {
        panel.value = stale
        return
    }
    if (!input.accept(offer)) {
        if (submitted.value === input && panel.value == null && !offer.current()) panel.value = stale
        return
    }
    panel.value = result
    if (submitted.value !== input || panel.value !== result) {
        input.cancel()
        return
    }
    try {
        val confirmed = planner.confirm(input, input.id, result)
        if (submitted.value === input && panel.value === result) {
            // The admission already awaited a positive actor probe. Only invalidate on a revision change here.
            val shown = if (!confirmed.ready || confirmed.mounted()) confirmed else stale
            val published = shown.ready && planner.publish(input, offer, shown) {
                if (submitted.value !== input || panel.value !== result) false else {
                    panel.value = shown
                    panel.value === shown
                }
            }
            if (!published && (panel.value === result || panel.value === shown)) {
                panel.value = if (shown.ready) stale else shown
                input.cancel()
            }
        }
    } finally {
        if (panel.value === result) {
            input.cancel()
            panel.value = stale
        }
    }
}

@Composable
internal fun AtlasOfflineRoutePanel(
    planner: AtlasOfflineRoutes,
    draft: AtlasRouteDraft,
    edit: (AtlasRouteDraft) -> Unit,
    road: RoadPreference,
    gps: GeoCoordinate?,
    center: GeoCoordinate?,
    onManual: () -> Unit,
    onStart: suspend (OfflineRouteCandidate, OfflineRouteRequest, AndroidVerifiedGuidanceRoute, () -> Boolean) -> Boolean,
) {
    val theme = LocalTvTheme.current
    val host = LocalMapHost.current
    val submittedState = remember(planner, draft, road) { mutableStateOf<AtlasSubmission?>(null) }
    var submitted by submittedState
    val planState = remember(submitted) { mutableStateOf<AtlasPlan?>(null) }
    var plan by planState
    fun clearSubmission() {
        submitted?.cancel()
        submitted = null
    }
    var selected by remember(plan) { mutableStateOf(0) }
    var details by remember(plan, selected) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var checking by remember(plan) { mutableStateOf(false) }
    val option = plan?.options?.getOrNull(selected)
    val request = draft.request(road)
    var availability by remember(planner) { mutableStateOf<Pair<Boolean, String?>?>(null) }
    LaunchedEffect(planner) { availability = planner.availability() }
    val running = submitted != null && (plan == null || plan?.offer != null)
    DisposableEffect(planner) {
        planner.attach()
        onDispose { releaseAtlasSurface(planner) }
    }
    DisposableEffect(host) {
        onDispose { host?.routePreview?.value = null }
    }
    DisposableEffect(submitted) {
        val input = submitted
        onDispose { input?.cancel() }
    }
    LaunchedEffect(submitted, planner) {
        val input = submitted ?: return@LaunchedEffect
        receiveAtlasPlan(planner, input, planner.plan(input), submittedState, planState)
    }
    LaunchedEffect(plan, planner) {
        val shown = plan ?: return@LaunchedEffect
        if (shown.options.isEmpty()) return@LaunchedEffect
        planner.awaitRevocation(shown)
        if (plan === shown) {
            submitted?.cancel()
            host?.routePreview?.value = null
            plan = AtlasPlan(notice = "Данные изменились. Постройте маршрут заново.")
        }
    }
    DisposableEffect(host, option) {
        host?.routePreview?.value = LiveRoutePreview(option)
        onDispose { host?.routePreview?.value = null }
    }
    BackHandler(enabled = submitted != null) { clearSubmission() }

    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
        if (option != null) {
            val ready = plan?.ready == true && option.gaps.isEmpty()
            Text(if (ready) "Вариант ${selected + 1} · маршрут для навигации" else "Неполный маршрут",
                color = theme.colors.inkPrimary, style = theme.typography.sectionTitle.textStyle)
            Text(option.summary(), color = theme.colors.inkPrimary, style = theme.typography.bodyPrimary.textStyle)
            option.gaps.forEach {
                Text(when (it) {
                    RoutePreviewGap.ACCESS -> "Проезд по всему маршруту не подтверждён."
                    RoutePreviewGap.COVERAGE -> "Есть разрыв покрытия карты."
                    RoutePreviewGap.DEM -> "Нет данных высоты."
                    RoutePreviewGap.DISCOVERIES -> "Неполные данные об открытых гексах."
                }, color = theme.colors.inkPrimary)
            }
            if (ready) {
                TvPrimaryButton(title = "Начать поездку по маршруту",
                    state = if (checking) TvPrimaryButtonState.Loading else TvPrimaryButtonState.Default,
                    onClick = {
                    val shown = plan
                    val input = submitted
                    if (!checking && shown != null && input != null) {
                        checking = true
                        scope.launch {
                            val valid = shown.revalidate()
                            fun current() = plan === shown && shown.options.getOrNull(selected) === option &&
                                submitted === input && shown.stillCurrent()
                            val proof = if (valid && current()) shown.guidanceAdmission(option) else null
                            val started = proof != null && onStart(option, input.request, proof, ::current)
                            checking = false
                            if (!started && plan === shown && submitted === input && shown.options.getOrNull(selected) === option) {
                                plan = AtlasPlan(notice = "Данные изменились. Постройте маршрут заново.")
                            }
                        }
                    }
                })
            } else {
                TvPrimaryButton(title = "Изменить параметры", onClick = { clearSubmission() })
            }
            Text("Отклонение от цели ${option.distanceErrorMeters.roundToInt()} м",
                color = theme.colors.inkSecondary, style = theme.typography.bodySecondary.textStyle)
            val endpoints = if (draft.loop) "A — старт и финиш" else "A — старт · B — финиш"
            Text(endpoints + if (option.forecastMarkers.isEmpty()) "" else " · ○ новые гексы",
                color = theme.colors.inkSecondary, style = theme.typography.bodySecondary.textStyle)
            plan?.options?.forEachIndexed { index, candidate ->
                val active = index == selected
                Surface(shape = RoundedCornerShape(theme.metrics.radiusMd),
                    color = if (active) theme.colors.accentPrimaryTint else theme.colors.surfaceElevated) {
                    Column(Modifier.fillMaxWidth().heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)
                        .semantics(mergeDescendants = true) { this.selected = active }
                        .clickable(enabled = !checking) {
                            if (plan?.ready == true && plan?.stillCurrent?.invoke() != true) {
                                plan = AtlasPlan(notice = "Данные изменились. Постройте маршрут заново.")
                            } else selected = index
                        }.padding(theme.metrics.spacingMd)) {
                        Text((if (active) "✓ " else "") + "Вариант ${index + 1} · манёвров ${candidate.route.maneuvers.size}",
                            color = theme.colors.inkPrimary, style = theme.typography.bodyPrimary.textStyle)
                        Text(candidate.direction, color = theme.colors.inkSecondary, style = theme.typography.bodySecondary.textStyle)
                        Text(candidate.summary(), color = theme.colors.inkPrimary, style = theme.typography.bodySecondary.textStyle)
                    }
                }
            }
            if (option.elevationProfileMeters.isNotEmpty()) {
                TraVerseElevationChart(
                    peakLabel = "Высота до ${option.elevationProfileMeters.max().roundToInt()} м",
                    elevationProfileMeters = option.elevationProfileMeters,
                )
            }
            Action(if (details) "Скрыть манёвры" else "Манёвры · ${option.route.maneuvers.size}") { details = !details }
            if (details) {
                option.route.maneuvers.forEachIndexed { i, turn ->
                    Text("${i + 1}. ${turn.verbalInstruction ?: turn.streetName ?: "Участок"} · ${turn.lengthMeters.roundToInt()} м",
                        color = theme.colors.inkPrimary)
                }
            }
            if (ready) Action("Изменить параметры") { clearSubmission() }
        } else {
            Row {
                Action(if (draft.loop) "✓ Петля" else "Петля") { edit(draft.copy(loop = true)) }
                Action(if (!draft.loop) "✓ Из A в B" else "Из A в B") { edit(draft.copy(loop = false)) }
            }
            fun point(p: GeoCoordinate) = "${p.latDeg} ${p.lonDeg}"
            Field("Старт · широта долгота", draft.start) { edit(draft.copy(start = it)) }
            Row {
                if (center != null) Action("Старт в центре карты") { edit(draft.copy(start = point(center))) }
                if (gps != null) Action("Моя позиция") { edit(draft.copy(start = point(gps))) }
            }
            if (!draft.loop) {
                Field("Финиш · широта долгота", draft.finish) { edit(draft.copy(finish = it)) }
                if (center != null) Action("Финиш в центре карты") { edit(draft.copy(finish = point(center))) }
            }
            Field("Дистанция, км · ±18%", draft.km) { edit(draft.copy(km = it)) }
            Choice("Велосипед", BikeValhallaProfile.entries.map { it.displayNameRu }, draft.bike.ordinal) {
                edit(draft.copy(bike = BikeValhallaProfile.entries[it]))
            }
            Choice("Набор", listOf("Любой", "До 100 м", "От 300 м"), draft.gain) { edit(draft.copy(gain = it)) }
            availability?.second?.let { Text(it, color = theme.colors.inkPrimary) }
            plan?.notice?.let { Text(it, color = theme.colors.inkPrimary) }
            if (running) {
                Action("Строим маршрут… Отмена") { clearSubmission() }
            } else {
                TvPrimaryButton(
                    title = "Построить", onClick = { request?.let { submitted = planner.submit(it) } },
                    state = if (request != null && availability?.first == true) TvPrimaryButtonState.Default else TvPrimaryButtonState.Disabled,
                )
                if (request == null) Text("Введите координаты через пробел или выберите центр карты.", color = theme.colors.inkSecondary)
            }
            Action("Расставить точки вручную", onManual)
        }
    }
}

@Composable
private fun Action(text: String, onClick: () -> Unit) {
    val theme = LocalTvTheme.current
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = theme.metrics.touchMin + theme.metrics.spacingXs)) {
        Text(text, color = theme.colors.accentPrimary)
    }
}

@Composable
private fun Field(label: String, value: String, edit: (String) -> Unit) {
    OutlinedTextField(value, edit, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
}

@Composable
private fun Choice(label: String, choices: List<String>, index: Int, select: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        Action("$label · ${choices[index]} ▾") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEachIndexed { i, title ->
                DropdownMenuItem(text = { Text(title) }, onClick = { open = false; select(i) })
            }
        }
    }
}


private fun OfflineRouteCandidate.summary(): String =
    "${route.distanceMeters.roundToInt()} м" +
        (elevationGainMeters?.let { " · ↑ ${it.roundToInt()} м" } ?: "") +
        (estimatedNewHexCount?.let { " · Прогноз +$it гексов" } ?: "")
