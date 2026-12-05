package ru.restofleet.console.feature.profiles.ui.editor

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.profiles.domain.AppliedReport
import ru.restofleet.console.feature.profiles.domain.FieldKind
import ru.restofleet.console.feature.profiles.domain.ProfileEdit
import ru.restofleet.console.feature.profiles.domain.ProfileEditorData
import ru.restofleet.console.feature.profiles.domain.ProfileRef

enum class EditorMode { Form, Json }

/** Сообщение после сохранения или конфликта. */
enum class EditorNotice { Saved, ConflictReloaded }

/** Источник истины редактора слоя. */
data class EditorSession(
    val ref: ProfileRef,
    val title: String,
    val data: ProfileEditorData? = null,
    val edit: ProfileEdit? = null,
    val mode: EditorMode = EditorMode.Form,
    val json: String = "",
    val errors: Map<String, String> = emptyMap(),
    val loading: Boolean = true,
    val loadError: ConsoleError? = null,
    val saving: Boolean = false,
    val saveError: ConsoleError? = null,
    val notice: EditorNotice? = null,
    val applied: AppliedReport? = null,
    val appliedFailed: Boolean = false,
    val canWrite: Boolean = false,
) : MviState

sealed interface EditorIntent : MviIntent {
    sealed interface User : EditorIntent {
        data class SetHere(val key: String, val value: Boolean) : User
        data class Remove(val key: String, val value: Boolean) : User
        data class TextChanged(val key: String, val text: String) : User
        data class ModeChanged(val mode: EditorMode) : User
        data class JsonChanged(val text: String) : User
        data object Save : User
        data object Revert : User
        data object Refresh : User
        data object RefreshApplied : User
    }
}

sealed interface EditorAction : MviAction {
    data object LoadStarted : EditorAction
    data class Loaded(val data: ProfileEditorData, val edit: ProfileEdit, val notice: EditorNotice?) : EditorAction
    data class LoadFailed(val error: ConsoleError) : EditorAction
    data class EditChanged(val edit: ProfileEdit, val touched: String) : EditorAction
    data class JsonEdited(val text: String) : EditorAction
    data class ModeSwitched(val mode: EditorMode, val edit: ProfileEdit?, val json: String) : EditorAction
    data class Errors(val errors: Map<String, String>) : EditorAction
    data object SaveStarted : EditorAction
    data class SaveFailed(val error: ConsoleError) : EditorAction
    data class AppliedLoaded(val report: AppliedReport) : EditorAction
    data object AppliedFailed : EditorAction
    data class CanWriteChanged(val canWrite: Boolean) : EditorAction
}

sealed interface EditorEffect : MviEffect {
    data class ShowMessage(val text: String) : EditorEffect
}

@Immutable
data class FieldRowUi(
    val key: String,
    val title: String,
    val kind: FieldKind,
    val setHere: Boolean,
    val removed: Boolean,
    val text: String,
    val errorText: String?,
    val effective: String,
    val sourceText: String,
    val inheritedText: String?,
)

@Immutable
data class EditorUiState(
    val title: String,
    val versionText: String,
    val loading: Boolean,
    val loadErrorText: String?,
    val readOnly: Boolean,
    val mode: EditorMode,
    val rows: List<FieldRowUi>,
    val json: String,
    val formErrorText: String?,
    val appliedText: String?,
    val pending: List<String>,
    val appliedErrors: List<String>,
    val canSave: Boolean,
    val saving: Boolean,
    val saveErrorText: String?,
    val noticeText: String?,
    val canRevert: Boolean,
)
