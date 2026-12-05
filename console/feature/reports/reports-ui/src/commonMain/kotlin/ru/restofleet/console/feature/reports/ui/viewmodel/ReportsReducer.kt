package ru.restofleet.console.feature.reports.ui.viewmodel

import ru.restofleet.console.core.mvi.Reducer

class ReportsReducer : Reducer<ReportsAction, ReportsSession> {
    override fun reduce(action: ReportsAction, state: ReportsSession): ReportsSession = when (action) {
        ReportsAction.LoadStarted -> state.copy(loading = true, error = null)
        is ReportsAction.ReportLoaded -> state.copy(data = action.data, loading = false, error = null)
        is ReportsAction.AuditLoaded -> state.copy(audit = action.page, loading = false, error = null)
        is ReportsAction.LoadFailed -> state.copy(loading = false, error = action.error)
        is ReportsAction.TabSelected -> state.copy(tab = action.tab, data = null, audit = null, error = null)
        is ReportsAction.PeriodSelected ->
            state.copy(period = action.period, auditFilter = state.auditFilter.copy(period = action.period), data = null, audit = null)
        is ReportsAction.RestaurantSelected -> state.copy(restaurantId = action.id, data = null)
        is ReportsAction.RestaurantsLoaded -> state.copy(restaurants = action.restaurants)
        is ReportsAction.AuditFilterChanged -> state.copy(auditFilter = action.filter)
        is ReportsAction.RightsChanged -> state.copy(canReport = action.canReport, canAudit = action.canAudit)
        ReportsAction.ExportStarted -> state.copy(exporting = true, notice = null)
        is ReportsAction.NoticeChanged -> state.copy(notice = action.text)
        ReportsAction.ExportFinished -> state.copy(exporting = false)
    }
}
