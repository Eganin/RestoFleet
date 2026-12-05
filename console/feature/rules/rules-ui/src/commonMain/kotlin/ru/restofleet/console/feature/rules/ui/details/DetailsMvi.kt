package ru.restofleet.console.feature.rules.ui.details

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.rules.domain.AlertRule
import ru.restofleet.console.feature.rules.domain.RuleForm
import ru.restofleet.console.feature.rules.domain.RuleScope
import ru.restofleet.console.feature.rules.domain.RulesCatalog

/** Редактируемое переопределение: [existing] `null` — новое. */
data class RuleEditing(val existing: AlertRule?, val form: RuleForm)

data class DetailsSession(
    val ruleId: String,
    val catalog: RulesCatalog? = null,
    val editing: RuleEditing? = null,
    val errors: Map<String, String> = emptyMap(),
    val deleting: String? = null,
    val loading: Boolean = true,
    val loadError: ConsoleError? = null,
    val saving: Boolean = false,
    val saveError: ConsoleError? = null,
    val notice: DetailsNotice? = null,
    val canWrite: Boolean = false,
) : MviState

enum class DetailsNotice { Saved, Deleted, Reloaded }

sealed interface DetailsIntent : MviIntent {
    sealed interface User : DetailsIntent {
        data object Add : User
        data class Edit(val id: String) : User
        data class ScopeChanged(val scope: RuleScope) : User
        data class RefChanged(val ref: String) : User
        data class EnabledChanged(val value: Boolean) : User
        data class ParamChanged(val key: String, val text: String) : User
        data class DurationChanged(val text: String) : User
        data class WorkHoursChanged(val value: Boolean) : User
        data object Save : User
        data object Cancel : User
        data class RequestDelete(val id: String) : User
        data object ConfirmDelete : User
        data object CancelDelete : User
        data object Refresh : User
    }
}

sealed interface DetailsAction : MviAction {
    data object LoadStarted : DetailsAction
    data class Loaded(val catalog: RulesCatalog, val notice: DetailsNotice?) : DetailsAction
    data class LoadFailed(val error: ConsoleError) : DetailsAction
    data class EditStarted(val editing: RuleEditing) : DetailsAction
    data class FormChanged(val form: RuleForm, val touched: String) : DetailsAction
    data object EditCancelled : DetailsAction
    data class Errors(val errors: Map<String, String>) : DetailsAction
    data object SaveStarted : DetailsAction
    data class SaveFailed(val error: ConsoleError) : DetailsAction
    data class DeleteRequested(val id: String) : DetailsAction
    data object DeleteCancelled : DetailsAction
    data class CanWriteChanged(val canWrite: Boolean) : DetailsAction
}

sealed interface DetailsEffect : MviEffect {
    data class ShowMessage(val text: String) : DetailsEffect
}

@Immutable
data class OverrideUi(val id: String, val title: String, val text: String, val enabled: Boolean, val deleting: Boolean)

@Immutable
data class ParamFieldUi(val key: String, val label: String, val value: String, val hint: String, val errorText: String?)

@Immutable
data class ChoiceUi(val value: String, val title: String, val selected: Boolean)

@Immutable
data class FormUi(
    val title: String,
    val scopes: List<ChoiceUi>,
    val scopeEditable: Boolean,
    val refChoices: List<ChoiceUi>,
    val refText: String?,
    val refError: String?,
    val enabled: Boolean,
    val params: List<ParamFieldUi>,
    val showDuration: Boolean,
    val duration: String,
    val durationError: String?,
    val showWorkHours: Boolean,
    val workHoursOnly: Boolean,
)

@Immutable
data class DetailsUiState(
    val title: String,
    val loading: Boolean,
    val loadErrorText: String?,
    val readOnly: Boolean,
    val overrides: List<OverrideUi>,
    val defaultsText: String,
    val form: FormUi?,
    val saving: Boolean,
    val canSave: Boolean,
    val saveErrorText: String?,
    val noticeText: String?,
)
