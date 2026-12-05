package ru.restofleet.console.feature.rules.ui.details

import ru.restofleet.console.core.mvi.Reducer

class DetailsReducer : Reducer<DetailsAction, DetailsSession> {
    override fun reduce(action: DetailsAction, state: DetailsSession): DetailsSession = when (action) {
        DetailsAction.LoadStarted -> state.copy(loading = state.catalog == null, loadError = null)
        is DetailsAction.Loaded -> state.copy(
            catalog = action.catalog, loading = false, loadError = null, saving = false, saveError = null,
            editing = if (action.notice == DetailsNotice.Saved || action.notice == DetailsNotice.Reloaded) null else state.editing,
            deleting = null, errors = emptyMap(), notice = action.notice,
        )
        is DetailsAction.LoadFailed -> state.copy(loading = false, loadError = action.error)
        is DetailsAction.EditStarted ->
            state.copy(editing = action.editing, errors = emptyMap(), saveError = null, notice = null, deleting = null)
        is DetailsAction.FormChanged -> state.copy(
            editing = state.editing?.copy(form = action.form), notice = null, saveError = null,
            errors = state.errors.filterKeys { it != action.touched },
        )
        DetailsAction.EditCancelled -> state.copy(editing = null, errors = emptyMap(), saveError = null)
        is DetailsAction.Errors -> state.copy(errors = action.errors, saving = false)
        DetailsAction.SaveStarted -> state.copy(saving = true, saveError = null, notice = null, errors = emptyMap())
        is DetailsAction.SaveFailed -> state.copy(saving = false, saveError = action.error)
        is DetailsAction.DeleteRequested -> state.copy(deleting = action.id, notice = null)
        DetailsAction.DeleteCancelled -> state.copy(deleting = null)
        is DetailsAction.CanWriteChanged -> state.copy(canWrite = action.canWrite)
    }
}
