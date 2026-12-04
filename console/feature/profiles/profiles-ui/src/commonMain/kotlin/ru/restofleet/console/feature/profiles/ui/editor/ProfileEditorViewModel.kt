package ru.restofleet.console.feature.profiles.ui.editor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.profiles.domain.FieldEdit
import ru.restofleet.console.feature.profiles.domain.LoadApplied
import ru.restofleet.console.feature.profiles.domain.LoadProfileEditor
import ru.restofleet.console.feature.profiles.domain.ProfileEditor
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileSaveResult
import ru.restofleet.console.feature.profiles.domain.SaveProfile
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowLayer

/**
 * Редактор слоя профиля (FR-CN-12): форма с «наследуется / задано здесь» и режим JSON; перед `PUT` — проверка
 * итогового документа; конфликт версии (409) — перезагрузка с предупреждением; «Применено X из Y» после сохранения.
 */
class ProfileEditorViewModel(
    private val ref: ProfileRef,
    title: String,
    private val loadEditor: LoadProfileEditor,
    private val saveProfile: SaveProfile,
    private val loadApplied: LoadApplied,
    private val editor: ProfileEditor,
    observePermissions: ObservePermissions,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<EditorSession, EditorUiState, EditorIntent, EditorAction, EditorEffect>(
    store = MviStore(EditorSession(ref, title), EditorReducer(), EditorUiStateMapper(editor)::map),
    scope = scope,
) {
    init {
        scope.launch {
            observePermissions().collect {
                val right = if (ref.isGlobal) Rights.PROFILE_WRITE_GLOBAL else Rights.PROFILE_WRITE
                reduce(EditorAction.CanWriteChanged(it.has(right)))
            }
        }
        load(null)
        refreshApplied()
    }

    override fun onIntent(intent: EditorIntent) {
        when (intent) {
            is EditorIntent.User.SetHere ->
                change(intent.key) { it.copy(setHere = intent.value, removed = if (intent.value) false else it.removed) }
            is EditorIntent.User.Remove ->
                change(intent.key) { it.copy(removed = intent.value, setHere = if (intent.value) false else it.setHere) }
            is EditorIntent.User.TextChanged -> change(intent.key) { it.copy(text = intent.text, setHere = true, removed = false) }
            is EditorIntent.User.ModeChanged -> switchMode(intent.mode)
            is EditorIntent.User.JsonChanged -> if (state.canWrite) reduce(EditorAction.JsonEdited(intent.text))
            EditorIntent.User.Save -> save()
            EditorIntent.User.Revert -> state.data?.let { reduce(EditorAction.Loaded(it, editor.open(it.current.layer), null)) }
            EditorIntent.User.Refresh -> load(null)
            EditorIntent.User.RefreshApplied -> refreshApplied()
        }
    }

    private fun change(key: String, transform: (FieldEdit) -> FieldEdit) {
        val edit = state.edit
        val field = edit?.fields?.get(key)
        val editable = state.canWrite && state.mode == EditorMode.Form && !state.saving
        if (edit != null && field != null && editable) {
            reduce(EditorAction.EditChanged(edit.copy(fields = edit.fields + (key to transform(field))), key))
        }
    }

    /** Слой из текущего ввода: форма или JSON; ошибки разбора попадают в состояние. */
    private fun currentLayer(): ShadowLayer? = when (state.mode) {
        EditorMode.Form -> when (val r = state.edit?.let(editor::toLayer)) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> null.also { reduce(EditorAction.Errors(r.error)) }
            null -> null
        }
        EditorMode.Json -> when (val r = editor.parse(state.json)) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> null.also { reduce(EditorAction.Errors(mapOf("" to "invalid_json"))) }
        }
    }

    private fun switchMode(mode: EditorMode) {
        if (mode == state.mode) return
        val layer = currentLayer() ?: return
        reduce(
            if (mode == EditorMode.Json) {
                EditorAction.ModeSwitched(mode, null, editor.render(layer))
            } else {
                EditorAction.ModeSwitched(mode, editor.open(layer), "")
            },
        )
    }

    private fun save() {
        val data = state.data
        val layer = if (data != null && state.canWrite && !state.saving) currentLayer() else null
        if (data == null || layer == null) return
        reduce(EditorAction.SaveStarted)
        scope.launch {
            when (val result = saveProfile(data.current, data.lower, layer)) {
                is ProfileSaveResult.Saved -> {
                    reduce(EditorAction.Loaded(data.copy(current = result.layer), editor.open(result.layer.layer), EditorNotice.Saved))
                    refreshApplied()
                }
                is ProfileSaveResult.Invalid -> reduce(EditorAction.Errors(result.errors))
                ProfileSaveResult.Conflict -> load(EditorNotice.ConflictReloaded)
                is ProfileSaveResult.Failed -> reduce(EditorAction.SaveFailed(result.error))
            }
        }
    }

    private fun load(notice: EditorNotice?) {
        reduce(EditorAction.LoadStarted)
        scope.launch {
            when (val result = loadEditor(ref)) {
                is Outcome.Success -> reduce(EditorAction.Loaded(result.value, editor.open(result.value.current.layer), notice))
                is Outcome.Failure -> reduce(EditorAction.LoadFailed(result.error))
            }
        }
    }

    private fun refreshApplied() {
        scope.launch {
            when (val result = loadApplied(ref)) {
                is Outcome.Success -> reduce(EditorAction.AppliedLoaded(result.value))
                is Outcome.Failure -> reduce(EditorAction.AppliedFailed)
            }
        }
    }
}
