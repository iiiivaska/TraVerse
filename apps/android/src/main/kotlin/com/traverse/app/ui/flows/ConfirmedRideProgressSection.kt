package com.traverse.app.ui.flows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ConfirmedProgressRevision
import com.traverse.domain.territory.ProgressAvailability
import com.traverse.domain.territory.RideAchievementKind
import com.traverse.presentation.progress.RideProgressReader
import kotlinx.coroutines.flow.Flow

internal sealed interface ConfirmedRideProgressTarget {
    data object History : ConfirmedRideProgressTarget
    data class Ride(val selectedId: UuidV7?, val loadedId: UuidV7?) : ConfirmedRideProgressTarget
}

internal data class ConfirmedRideProgressContent(val title: String, val details: List<String>) {
    companion object {
        private val unavailable = ConfirmedRideProgressContent("Прогресс недоступен", emptyList())

        fun read(
            reader: RideProgressReader,
            revision: ConfirmedProgressRevision?,
            target: ConfirmedRideProgressTarget,
        ): ConfirmedRideProgressContent {
            val rideId = when (target) {
                ConfirmedRideProgressTarget.History -> null
                is ConfirmedRideProgressTarget.Ride -> target.selectedId
                    ?.takeIf { it == target.loadedId } ?: return unavailable
            }
            val ride = rideId?.let(reader::forRide)
            if (rideId != null && (ride == null || ride.availability == ProgressAvailability.UNOBSERVABLE)) {
                return unavailable
            }
            val progress = (ride?.progress ?: reader.forHistory())?.forPublication(revision) ?: return unavailable
            val rideCount = progress.confirmedRideCount ?: return unavailable
            return ConfirmedRideProgressContent(
                title = "Подтверждённые поездки",
                details = buildList {
                    add("Поездок в журнале: $rideCount")
                    if (target == ConfirmedRideProgressTarget.History) {
                        val thresholds = progress.achievements
                            .filter { it.kind == RideAchievementKind.REPEAT }
                            .map { it.threshold }
                            .sorted()
                        if (thresholds.isNotEmpty()) add("Уровни: ${thresholds.joinToString()}")
                    }
                    ride?.repeatLevel?.let { add("Уровень в истории: $it") }
                    ride?.confirmedNewHexCount?.let { count ->
                        add(if (count == 0) "Новые гексы: 0" else "Новые гексы: +$count")
                    }
                    add("Нет данных по району")
                },
            )
        }
    }
}

@Composable
internal fun ConfirmedRideProgressSection(
    reader: RideProgressReader,
    revisions: Flow<ConfirmedProgressRevision?>,
    target: ConfirmedRideProgressTarget,
) {
    val revision by revisions.collectAsStateWithLifecycle(initialValue = null)
    val content = ConfirmedRideProgressContent.read(reader, revision, target)
    val theme = LocalTvTheme.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = theme.colors.surfaceCard,
        shape = RoundedCornerShape(theme.metrics.radiusLg),
    ) {
        Row(
            modifier = Modifier.padding(theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            TvIconView(TvIcon.Hexagon, size = theme.metrics.spacingMd, tint = theme.colors.accentSecondary)
            Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                Text(content.title, style = theme.typography.bodyMedium.textStyle, color = theme.colors.inkPrimary)
                for (detail in content.details) {
                    Text(detail, style = theme.typography.bodySecondary.textStyle, color = theme.colors.inkSecondary)
                }
            }
        }
    }
}
