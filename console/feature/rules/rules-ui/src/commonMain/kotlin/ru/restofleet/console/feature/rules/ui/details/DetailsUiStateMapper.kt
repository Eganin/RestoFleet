package ru.restofleet.console.feature.rules.ui.details

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.rules.domain.AlertRule
import ru.restofleet.console.feature.rules.domain.ParamKind
import ru.restofleet.console.feature.rules.domain.ParamSpec
import ru.restofleet.console.feature.rules.domain.RULE_ROLES
import ru.restofleet.console.feature.rules.domain.RuleErrors
import ru.restofleet.console.feature.rules.domain.RuleFields
import ru.restofleet.console.feature.rules.domain.RuleForm
import ru.restofleet.console.feature.rules.domain.RuleScope
import ru.restofleet.console.feature.rules.domain.RuleSpec

class DetailsUiStateMapper {
    fun map(s: DetailsSession): DetailsUiState {
        val spec = s.catalog?.specs?.firstOrNull { it.ruleId == s.ruleId }
        return DetailsUiState(
            title = spec?.let { "${it.ruleId} · ${it.title}" } ?: s.ruleId,
            loading = s.loading,
            loadErrorText = s.loadError?.let { if (it == ConsoleError.Network) "Нет связи с сервером" else "Не удалось загрузить правило" },
            readOnly = !s.canWrite,
            overrides = s.catalog?.overrides(s.ruleId).orEmpty().map { override(it, spec, s) },
            defaultsText = spec?.let(::defaults).orEmpty(),
            form = s.editing?.let { form(s, spec, it) },
            saving = s.saving,
            canSave = s.canWrite && !s.saving && s.editing != null,
            saveErrorText = s.saveError?.let(::saveText),
            noticeText = when (s.notice) {
                DetailsNotice.Saved -> "Сохранено. Изменение попадёт в журнал аудита."
                DetailsNotice.Deleted -> "Переопределение удалено. Действует следующее по приоритету."
                DetailsNotice.Reloaded -> "Переопределение уже изменено или существует: данные обновлены, повторите правку."
                null -> null
            },
        )
    }

    private fun defaults(spec: RuleSpec): String =
        "По умолчанию: " + spec.params.joinToString(", ") { p -> "${p.key} = ${RuleForm.number(p.default)}" }

    private fun override(rule: AlertRule, spec: RuleSpec?, s: DetailsSession): OverrideUi {
        val params = rule.params.entries.joinToString(", ") { "${it.key} = ${RuleForm.number(it.value)}" }
        val extras = listOfNotNull(
            params.takeIf { it.isNotEmpty() },
            rule.durationSec.takeIf { it > 0 && spec?.supportsDuration != false }?.let { "держится $it с" },
            "только в рабочие часы".takeIf { rule.workHoursOnly },
            "выключено".takeIf { !rule.enabled },
        )
        val text = extras.joinToString(" · ").ifEmpty { "значения по умолчанию" }
        return OverrideUi(rule.id, scopeTitle(rule, s), text, rule.enabled, s.deleting == rule.id)
    }

    private fun scopeTitle(rule: AlertRule, s: DetailsSession): String = when (rule.scope) {
        RuleScope.Global -> "Глобально"
        RuleScope.Role -> "Роль · " + roleTitle(rule.ref.orEmpty())
        RuleScope.Restaurant -> "Ресторан · " + (s.catalog?.restaurants?.firstOrNull { it.id == rule.ref }?.name ?: rule.ref.orEmpty())
    }

    private fun form(s: DetailsSession, spec: RuleSpec?, editing: RuleEditing): FormUi {
        val f = editing.form
        val restaurants = s.catalog?.restaurants.orEmpty()
        return FormUi(
            title = if (editing.existing == null) "Новое переопределение" else "Переопределение: " + scopeTitle(editing.existing, s),
            scopes = RuleScope.entries.map { ChoiceUi(it.wire, it.title, it == f.scope) },
            scopeEditable = editing.existing == null,
            refChoices = when (f.scope) {
                RuleScope.Global -> emptyList()
                RuleScope.Role -> RULE_ROLES.map { ChoiceUi(it, roleTitle(it), it == f.ref) }
                RuleScope.Restaurant -> restaurants.map { ChoiceUi(it.id, "${it.name} · ${it.code}", it.id == f.ref) }
            },
            refText = f.ref.takeIf { f.scope != RuleScope.Global && it.isNotBlank() },
            refError = s.errors[RuleFields.REF]?.let(::errorText),
            enabled = f.enabled,
            params = spec?.params.orEmpty().map { p ->
                ParamFieldUi(p.key, p.key, f.params[p.key].orEmpty(), hint(p), s.errors[RuleFields.param(p.key)]?.let(::errorText))
            },
            showDuration = spec?.supportsDuration == true,
            duration = f.durationSec,
            durationError = s.errors[RuleFields.DURATION]?.let(::errorText),
            showWorkHours = spec?.supportsWorkHours == true,
            workHoursOnly = f.workHoursOnly,
        )
    }

    private fun hint(p: ParamSpec): String {
        val min = p.min
        val max = p.max
        val range = when {
            min != null && max != null -> "от ${RuleForm.number(min)} до ${RuleForm.number(max)}"
            min != null -> "не меньше ${RuleForm.number(min)}"
            max != null -> "не больше ${RuleForm.number(max)}"
            else -> "любое число"
        }
        return (if (p.kind == ParamKind.Int) "целое, " else "") + range + ", по умолчанию ${RuleForm.number(p.default)}"
    }

    private fun roleTitle(role: String) = when (role) {
        "kitchen" -> "Кухня"
        "hall" -> "Зал"
        "assembly" -> "Сборка"
        else -> role
    }

    private fun errorText(code: String) = when (code) {
        RuleErrors.REQUIRED -> "Обязательное поле"
        RuleErrors.NOT_A_NUMBER -> "Нужно число"
        RuleErrors.NOT_AN_INTEGER -> "Нужно целое число"
        RuleErrors.BELOW_MIN -> "Меньше допустимого"
        RuleErrors.ABOVE_MAX -> "Больше допустимого"
        RuleErrors.NEGATIVE -> "Не может быть отрицательной"
        RuleErrors.TOO_LONG -> "Не больше 24 часов (86 400 с)"
        RuleErrors.UNKNOWN_ROLE -> "Выберите роль"
        else -> "Сервер отклонил значение: $code"
    }

    private fun saveText(e: ConsoleError) = when (e) {
        ConsoleError.Network -> "Нет связи с сервером, изменения не сохранены"
        ConsoleError.Forbidden -> "Недостаточно прав: правила изменяет администратор"
        ConsoleError.NotFound -> "Переопределение уже удалено"
        else -> "Не удалось выполнить"
    }
}
