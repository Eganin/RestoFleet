package ru.restofleet.console.feature.availability.ui.viewmodel

import ru.restofleet.console.core.mvi.Reducer

class AvailabilityReducer : Reducer<AvailabilityAction, AvailabilitySession> {
    override fun reduce(action: AvailabilityAction, state: AvailabilitySession): AvailabilitySession = when (action) {
        AvailabilityAction.LoadStarted -> state.copy(loading = state.map == null, error = null)
        is AvailabilityAction.Loaded -> state.copy(map = action.map, loadedAt = action.loadedAt, loading = false, error = null, cell = null)
        is AvailabilityAction.LoadFailed -> state.copy(loading = false, error = action.error)
        // Смена цели или периода делает старую карту неактуальной: пока грузится новая, показываем загрузку
        is AvailabilityAction.TargetSelected -> state.copy(target = action.target, map = null, cell = null, loading = true)
        is AvailabilityAction.PeriodSelected -> state.copy(period = action.period, map = null, cell = null, loading = true)
        is AvailabilityAction.CellSelected -> state.copy(cell = action.cell)
        AvailabilityAction.CellClosed -> state.copy(cell = null)
    }
}
