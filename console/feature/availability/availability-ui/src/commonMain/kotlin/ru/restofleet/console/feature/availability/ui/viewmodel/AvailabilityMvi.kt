package ru.restofleet.console.feature.availability.ui.viewmodel

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.availability.domain.AvailabilityMap
import ru.restofleet.console.feature.availability.domain.AvailabilityPeriod
import ru.restofleet.console.feature.availability.domain.AvailabilityTarget

/** Выбранная ячейка: строка карты (ресторан) и колонка (корзина времени). */
data class CellRef(val row: Int, val column: Int)

data class AvailabilitySession(
    val target: AvailabilityTarget = AvailabilityTarget.Api,
    val period: AvailabilityPeriod = AvailabilityPeriod.Day,
    val map: AvailabilityMap? = null,
    val loadedAt: Long = 0L,
    val loading: Boolean = true,
    val error: ConsoleError? = null,
    val cell: CellRef? = null,
) : MviState

sealed interface AvailabilityIntent : MviIntent {
    sealed interface User : AvailabilityIntent {
        data class SelectTarget(val target: AvailabilityTarget) : User
        data class SelectPeriod(val period: AvailabilityPeriod) : User
        data object Refresh : User
        data class SelectCell(val row: Int, val column: Int) : User
        data object CloseCell : User
        data class OpenIncident(val incidentId: String) : User
        data object OpenDevices : User
    }
}

sealed interface AvailabilityAction : MviAction {
    data object LoadStarted : AvailabilityAction
    data class Loaded(val map: AvailabilityMap, val loadedAt: Long) : AvailabilityAction
    data class LoadFailed(val error: ConsoleError) : AvailabilityAction
    data class TargetSelected(val target: AvailabilityTarget) : AvailabilityAction
    data class PeriodSelected(val period: AvailabilityPeriod) : AvailabilityAction
    data class CellSelected(val cell: CellRef) : AvailabilityAction
    data object CellClosed : AvailabilityAction
}

sealed interface AvailabilityEffect : MviEffect {
    data class ShowMessage(val text: String) : AvailabilityEffect
}

@Immutable
data class ChipUi(val id: String, val title: String, val selected: Boolean)

@Immutable
data class TileUi(val label: String, val value: String, val hint: String)

@Immutable
data class HeatRowUi(val name: String, val levels: List<Int>, val bands: List<ClosedFloatingPointRange<Double>>)

@Immutable
data class LegendUi(val level: Int, val text: String)

@Immutable
data class IncidentUi(val id: String, val text: String)

/** Панель «ресторан × интервал». */
@Immutable
data class CellUi(
    val title: String,
    val ratioText: String,
    val p95Text: String,
    val samplesText: String,
    val incidents: List<IncidentUi>,
)

@Immutable
data class AvailabilityUiState(
    val targets: List<ChipUi>,
    val periods: List<ChipUi>,
    val tiles: List<TileUi>,
    val rows: List<HeatRowUi>,
    val columnLabels: List<String>,
    val legend: List<LegendUi>,
    val cell: CellUi?,
    val selected: CellRef?,
    val loading: Boolean,
    val errorText: String?,
    val emptyText: String?,
)
