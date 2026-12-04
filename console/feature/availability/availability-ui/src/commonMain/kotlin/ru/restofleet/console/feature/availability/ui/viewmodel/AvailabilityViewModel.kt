package ru.restofleet.console.feature.availability.ui.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.availability.domain.LoadAvailability
import ru.restofleet.console.feature.availability.ui.api.IAvailabilityRouter
import ru.restofleet.console.feature.availability.ui.viewmodel.mapper.AvailabilityUiStateMapper
import ru.restofleet.shared.kernel.Outcome

/** Доступность (FR-CN-11): тепловая карта «рестораны × время» по цели и периоду; клик по ячейке — панель интервала. */
class AvailabilityViewModel(
    private val loadAvailability: LoadAvailability,
    private val router: IAvailabilityRouter,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<AvailabilitySession, AvailabilityUiState, AvailabilityIntent, AvailabilityAction, AvailabilityEffect>(
    store = MviStore(AvailabilitySession(), AvailabilityReducer(), AvailabilityUiStateMapper()::map),
    scope = scope,
) {
    private var loading: Job? = null

    init {
        load()
    }

    override fun onIntent(intent: AvailabilityIntent) {
        when (intent) {
            is AvailabilityIntent.User.SelectTarget -> {
                reduce(AvailabilityAction.TargetSelected(intent.target))
                load()
            }
            is AvailabilityIntent.User.SelectPeriod -> {
                reduce(AvailabilityAction.PeriodSelected(intent.period))
                load()
            }
            AvailabilityIntent.User.Refresh -> load()
            is AvailabilityIntent.User.SelectCell -> selectCell(intent.row, intent.column)
            AvailabilityIntent.User.CloseCell -> reduce(AvailabilityAction.CellClosed)
            is AvailabilityIntent.User.OpenIncident -> router.openIncident(intent.incidentId)
            AvailabilityIntent.User.OpenDevices -> selectedRow()?.let { router.openRestaurantDevices(it.restaurantId, it.name) }
        }
    }

    private fun selectedRow() = state.cell?.let { state.map?.rows?.getOrNull(it.row) }

    private fun selectCell(row: Int, column: Int) {
        val rowData = state.map?.rows?.getOrNull(row) ?: return
        if (column in rowData.buckets.indices) reduce(AvailabilityAction.CellSelected(CellRef(row, column)))
    }

    private fun load() {
        loading?.cancel()
        reduce(AvailabilityAction.LoadStarted)
        loading = scope.launch {
            when (val result = loadAvailability(state.target, state.period)) {
                is Outcome.Success -> reduce(AvailabilityAction.Loaded(result.value, result.value.to))
                is Outcome.Failure -> reduce(AvailabilityAction.LoadFailed(result.error))
            }
        }
    }
}
