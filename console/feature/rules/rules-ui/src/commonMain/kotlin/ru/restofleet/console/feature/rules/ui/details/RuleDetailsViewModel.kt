package ru.restofleet.console.feature.rules.ui.details

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.rules.domain.DeleteRule
import ru.restofleet.console.feature.rules.domain.LoadRules
import ru.restofleet.console.feature.rules.domain.RuleForm
import ru.restofleet.console.feature.rules.domain.RuleSaveResult
import ru.restofleet.console.feature.rules.domain.SaveRule
import ru.restofleet.shared.kernel.Outcome

/**
 * Правило R-xx (FR-CN-13): переопределения по областям, добавление, правка и удаление (только admin).
 * Конфликт версии — перечитывание каталога с предупреждением.
 */
class RuleDetailsViewModel(
    private val ruleId: String,
    private val loadRules: LoadRules,
    private val saveRule: SaveRule,
    private val deleteRule: DeleteRule,
    observePermissions: ObservePermissions,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<DetailsSession, DetailsUiState, DetailsIntent, DetailsAction, DetailsEffect>(
    store = MviStore(DetailsSession(ruleId), DetailsReducer(), DetailsUiStateMapper()::map),
    scope = scope,
) {
    init {
        scope.launch { observePermissions().collect { reduce(DetailsAction.CanWriteChanged(it.has(Rights.RULE_WRITE))) } }
        load(null)
    }

    private val spec get() = state.catalog?.specs?.firstOrNull { it.ruleId == ruleId }

    override fun onIntent(intent: DetailsIntent) {
        when (intent) {
            DetailsIntent.User.Add -> add()
            is DetailsIntent.User.Edit -> edit(intent.id)
            is DetailsIntent.User.ScopeChanged -> change("ref") { it.copy(scope = intent.scope, ref = "") }
            is DetailsIntent.User.RefChanged -> change("ref") { it.copy(ref = intent.ref) }
            is DetailsIntent.User.EnabledChanged -> change("") { it.copy(enabled = intent.value) }
            is DetailsIntent.User.ParamChanged ->
                change("params.${intent.key}") { it.copy(params = it.params + (intent.key to intent.text)) }
            is DetailsIntent.User.DurationChanged -> change("durationSec") { it.copy(durationSec = intent.text) }
            is DetailsIntent.User.WorkHoursChanged -> change("") { it.copy(workHoursOnly = intent.value) }
            DetailsIntent.User.Save -> save()
            DetailsIntent.User.Cancel -> reduce(DetailsAction.EditCancelled)
            is DetailsIntent.User.RequestDelete -> if (state.canWrite) reduce(DetailsAction.DeleteRequested(intent.id))
            DetailsIntent.User.ConfirmDelete -> delete()
            DetailsIntent.User.CancelDelete -> reduce(DetailsAction.DeleteCancelled)
            DetailsIntent.User.Refresh -> load(null)
        }
    }

    private fun add() {
        val s = spec
        if (state.canWrite && s != null) reduce(DetailsAction.EditStarted(RuleEditing(null, RuleForm.forSpec(s))))
    }

    private fun edit(id: String) {
        val rule = state.catalog?.rules?.firstOrNull { it.id == id }
        val s = spec
        if (state.canWrite && rule != null && s != null) reduce(DetailsAction.EditStarted(RuleEditing(rule, RuleForm.from(s, rule))))
    }

    private fun change(touched: String, transform: (RuleForm) -> RuleForm) {
        val editing = state.editing
        if (editing != null && !state.saving) {
            val form = transform(editing.form)
            // Смена области нового переопределения допустима; у существующего область и ссылка — его ключ
            if (editing.existing == null || form.scope == editing.form.scope) reduce(DetailsAction.FormChanged(form, touched))
        }
    }

    private fun save() {
        val editing = state.editing
        val s = spec
        val allowed = state.canWrite && !state.saving
        if (editing == null || s == null || !allowed) return
        reduce(DetailsAction.SaveStarted)
        scope.launch {
            when (val result = saveRule(s, editing.existing, editing.form)) {
                is RuleSaveResult.Saved -> load(DetailsNotice.Saved)
                is RuleSaveResult.Invalid -> reduce(DetailsAction.Errors(result.errors))
                RuleSaveResult.Conflict -> load(DetailsNotice.Reloaded)
                is RuleSaveResult.Failed -> reduce(DetailsAction.SaveFailed(result.error))
            }
        }
    }

    private fun delete() {
        val id = state.deleting ?: return
        if (!state.canWrite) return
        scope.launch {
            when (val result = deleteRule(id)) {
                is Outcome.Success -> load(DetailsNotice.Deleted)
                is Outcome.Failure -> reduce(DetailsAction.SaveFailed(result.error))
            }
        }
    }

    private fun load(notice: DetailsNotice?) {
        reduce(DetailsAction.LoadStarted)
        scope.launch {
            when (val result = loadRules()) {
                is Outcome.Success -> reduce(DetailsAction.Loaded(result.value, notice))
                is Outcome.Failure -> reduce(DetailsAction.LoadFailed(result.error))
            }
        }
    }
}
