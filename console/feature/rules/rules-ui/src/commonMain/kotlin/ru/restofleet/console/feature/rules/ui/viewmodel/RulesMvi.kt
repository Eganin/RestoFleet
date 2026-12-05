package ru.restofleet.console.feature.rules.ui.viewmodel

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.rules.domain.RulesCatalog

data class RulesSession(
    val catalog: RulesCatalog? = null,
    val selected: String? = null,
    val loading: Boolean = true,
    val error: ConsoleError? = null,
) : MviState

sealed interface RulesIntent : MviIntent {
    sealed interface User : RulesIntent {
        data class Open(val ruleId: String) : User
        data object Refresh : User
    }
}

sealed interface RulesAction : MviAction {
    data object LoadStarted : RulesAction
    data class Loaded(val catalog: RulesCatalog) : RulesAction
    data class LoadFailed(val error: ConsoleError) : RulesAction
    data class Selected(val ruleId: String) : RulesAction
}

sealed interface RulesEffect : MviEffect {
    data class ShowMessage(val text: String) : RulesEffect
}

@Immutable
data class RuleRowUi(val ruleId: String, val title: String, val overrides: String, val selected: Boolean)

@Immutable
data class RulesUiState(val rows: List<RuleRowUi>, val loading: Boolean, val errorText: String?)
