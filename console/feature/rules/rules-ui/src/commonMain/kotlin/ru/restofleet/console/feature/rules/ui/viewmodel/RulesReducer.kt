package ru.restofleet.console.feature.rules.ui.viewmodel

import ru.restofleet.console.core.mvi.Reducer

class RulesReducer : Reducer<RulesAction, RulesSession> {
    override fun reduce(action: RulesAction, state: RulesSession): RulesSession = when (action) {
        RulesAction.LoadStarted -> state.copy(loading = state.catalog == null, error = null)
        is RulesAction.Loaded -> state.copy(catalog = action.catalog, loading = false, error = null)
        is RulesAction.LoadFailed -> state.copy(loading = false, error = action.error)
        is RulesAction.Selected -> state.copy(selected = action.ruleId)
    }
}
