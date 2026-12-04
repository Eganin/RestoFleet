package ru.restofleet.console.feature.rules.ui.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.rules.domain.LoadRules
import ru.restofleet.console.feature.rules.ui.api.IRulesRouter
import ru.restofleet.console.feature.rules.ui.viewmodel.mapper.RulesUiStateMapper
import ru.restofleet.shared.kernel.Outcome

/** Каталог правил R-01…R-12 с числом переопределений (FR-CN-13); выбор правила открывает его редактор рядом. */
class RulesViewModel(
    private val loadRules: LoadRules,
    private val router: IRulesRouter,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<RulesSession, RulesUiState, RulesIntent, RulesAction, RulesEffect>(
    store = MviStore(RulesSession(), RulesReducer(), RulesUiStateMapper()::map),
    scope = scope,
) {
    init {
        load()
    }

    override fun onIntent(intent: RulesIntent) {
        when (intent) {
            is RulesIntent.User.Open -> {
                reduce(RulesAction.Selected(intent.ruleId))
                router.openRule(intent.ruleId)
            }
            RulesIntent.User.Refresh -> load()
        }
    }

    private fun load() {
        reduce(RulesAction.LoadStarted)
        scope.launch {
            when (val result = loadRules()) {
                is Outcome.Success -> reduce(RulesAction.Loaded(result.value))
                is Outcome.Failure -> reduce(RulesAction.LoadFailed(result.error))
            }
        }
    }
}
