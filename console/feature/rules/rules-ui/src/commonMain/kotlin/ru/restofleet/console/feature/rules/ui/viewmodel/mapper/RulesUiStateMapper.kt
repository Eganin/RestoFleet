package ru.restofleet.console.feature.rules.ui.viewmodel.mapper

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.rules.ui.viewmodel.RuleRowUi
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesSession
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesUiState

class RulesUiStateMapper {
    fun map(s: RulesSession): RulesUiState = RulesUiState(
        rows = s.catalog?.specs.orEmpty().map { spec ->
            val count = s.catalog?.overrides(spec.ruleId).orEmpty().size
            RuleRowUi(spec.ruleId, spec.title, if (count == 0) "по умолчанию" else "переопределений: $count", s.selected == spec.ruleId)
        },
        loading = s.loading,
        errorText = s.error?.let {
            when (it) {
                ConsoleError.Network -> "Нет связи с сервером"
                ConsoleError.Forbidden -> "Недостаточно прав для просмотра правил"
                else -> "Не удалось загрузить правила"
            }
        },
    )
}
