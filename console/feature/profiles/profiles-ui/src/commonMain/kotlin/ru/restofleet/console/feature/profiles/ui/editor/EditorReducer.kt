package ru.restofleet.console.feature.profiles.ui.editor

import ru.restofleet.console.core.mvi.Reducer

class EditorReducer : Reducer<EditorAction, EditorSession> {
    override fun reduce(action: EditorAction, state: EditorSession): EditorSession = when (action) {
        EditorAction.LoadStarted -> state.copy(loading = state.data == null, loadError = null)
        is EditorAction.Loaded -> state.copy(
            data = action.data, edit = action.edit, json = "", mode = EditorMode.Form, errors = emptyMap(),
            loading = false, loadError = null, saving = false, saveError = null, notice = action.notice,
        )
        is EditorAction.LoadFailed -> state.copy(loading = false, loadError = action.error)
        is EditorAction.EditChanged -> state.copy(
            edit = action.edit, notice = null, saveError = null, errors = state.errors - action.touched - "",
        )
        is EditorAction.JsonEdited -> state.copy(json = action.text, notice = null, saveError = null, errors = emptyMap())
        is EditorAction.ModeSwitched ->
            state.copy(mode = action.mode, edit = action.edit ?: state.edit, json = action.json, errors = emptyMap())
        is EditorAction.Errors -> state.copy(errors = action.errors, saving = false)
        EditorAction.SaveStarted -> state.copy(saving = true, saveError = null, notice = null, errors = emptyMap())
        is EditorAction.SaveFailed -> state.copy(saving = false, saveError = action.error)
        is EditorAction.AppliedLoaded -> state.copy(applied = action.report, appliedFailed = false)
        EditorAction.AppliedFailed -> state.copy(appliedFailed = true)
        is EditorAction.CanWriteChanged -> state.copy(canWrite = action.canWrite)
    }
}
