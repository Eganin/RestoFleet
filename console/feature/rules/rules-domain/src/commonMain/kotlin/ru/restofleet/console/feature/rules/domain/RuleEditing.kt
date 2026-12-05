package ru.restofleet.console.feature.rules.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

object RuleErrors {
    const val REQUIRED = "required"
    const val NOT_A_NUMBER = "not_a_number"
    const val NOT_AN_INTEGER = "not_an_integer"
    const val BELOW_MIN = "below_min"
    const val ABOVE_MAX = "above_max"
    const val NEGATIVE = "negative"
    const val TOO_LONG = "too_long"
    const val UNKNOWN_ROLE = "unknown_role"
    const val TAKEN = "taken"
}

/** Поля формы переопределения: ключи ошибок — `params.<ключ>`, `durationSec`, `ref`. */
object RuleFields {
    const val DURATION = "durationSec"
    const val REF = "ref"

    fun param(key: String) = "params.$key"
}

/** Роли устройств для области «роль». */
val RULE_ROLES: List<String> = listOf("kitchen", "hall", "assembly")

/** Форма переопределения: значения параметров — текст, чтобы показать неверный ввод до отправки. */
data class RuleForm(
    val scope: RuleScope = RuleScope.Global,
    val ref: String = "",
    val enabled: Boolean = true,
    val params: Map<String, String> = emptyMap(),
    val durationSec: String = "0",
    val workHoursOnly: Boolean = false,
) {
    companion object {
        /** Новая форма: параметры — значения по умолчанию из каталога. */
        fun forSpec(spec: RuleSpec): RuleForm =
            RuleForm(params = spec.params.associate { it.key to number(it.default) }, workHoursOnly = false)

        fun from(spec: RuleSpec, rule: AlertRule): RuleForm = RuleForm(
            scope = rule.scope,
            ref = rule.ref.orEmpty(),
            enabled = rule.enabled,
            params = spec.params.associate { it.key to number(rule.params[it.key] ?: it.default) },
            durationSec = rule.durationSec.toString(),
            workHoursOnly = rule.workHoursOnly,
        )

        fun number(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
    }
}

/**
 * Проверка формы по спецификации правила (FR-CN-13): диапазоны `min`/`max`, целые для `int`, длительность только
 * у правил с `supportsDuration`, «только в рабочие часы» — только у правил с `supportsWorkHours`, ссылка области.
 */
class ValidateRule(private val maxDurationSec: Int = MAX_DURATION_SEC) {
    operator fun invoke(spec: RuleSpec, form: RuleForm): Outcome<RuleParsed, Map<String, String>> {
        val errors = linkedMapOf<String, String>()
        val params = linkedMapOf<String, Double>()
        spec.params.forEach { p ->
            when (val v = parseParam(p, form.params[p.key].orEmpty())) {
                is Outcome.Success -> params[p.key] = v.value
                is Outcome.Failure -> errors[RuleFields.param(p.key)] = v.error
            }
        }
        val duration = form.durationSec.trim().toIntOrNull()
        when {
            !spec.supportsDuration -> Unit
            duration == null -> errors[RuleFields.DURATION] = RuleErrors.NOT_A_NUMBER
            duration < 0 -> errors[RuleFields.DURATION] = RuleErrors.NEGATIVE
            duration > maxDurationSec -> errors[RuleFields.DURATION] = RuleErrors.TOO_LONG
        }
        refError(form)?.let { errors[RuleFields.REF] = it }
        return if (errors.isEmpty()) {
            Outcome.Success(
                RuleParsed(
                    params = params,
                    durationSec = if (spec.supportsDuration) duration ?: 0 else 0,
                    workHoursOnly = spec.supportsWorkHours && form.workHoursOnly,
                ),
            )
        } else {
            Outcome.Failure(errors)
        }
    }

    private fun parseParam(p: ParamSpec, text: String): Outcome<Double, String> {
        val v = text.trim().toDoubleOrNull()
        return when {
            text.isBlank() -> Outcome.Failure(RuleErrors.REQUIRED)
            v == null -> Outcome.Failure(RuleErrors.NOT_A_NUMBER)
            p.kind == ParamKind.Int && v % 1.0 != 0.0 -> Outcome.Failure(RuleErrors.NOT_AN_INTEGER)
            p.min != null && v < p.min -> Outcome.Failure(RuleErrors.BELOW_MIN)
            p.max != null && v > p.max -> Outcome.Failure(RuleErrors.ABOVE_MAX)
            else -> Outcome.Success(v)
        }
    }

    private fun refError(form: RuleForm): String? = when (form.scope) {
        RuleScope.Global -> null
        RuleScope.Restaurant -> if (form.ref.isBlank()) RuleErrors.REQUIRED else null
        RuleScope.Role -> if (form.ref.trim() in RULE_ROLES) null else RuleErrors.UNKNOWN_ROLE
    }

    companion object {
        const val MAX_DURATION_SEC = 86_400
    }
}

data class RuleParsed(val params: Map<String, Double>, val durationSec: Int, val workHoursOnly: Boolean)

sealed interface RuleSaveResult {
    data class Saved(val rule: AlertRule) : RuleSaveResult

    data class Invalid(val errors: Map<String, String>) : RuleSaveResult

    /** Версия изменилась (409/412): переопределение нужно перечитать. */
    data object Conflict : RuleSaveResult

    data class Failed(val error: ConsoleError) : RuleSaveResult
}

/** Создание ([existing] `null`) или изменение переопределения с проверкой формы. */
class SaveRule(private val repository: RulesRepository, private val validate: ValidateRule) {
    suspend operator fun invoke(spec: RuleSpec, existing: AlertRule?, form: RuleForm): RuleSaveResult =
        when (val parsed = validate(spec, form)) {
            is Outcome.Failure -> RuleSaveResult.Invalid(parsed.error)
            is Outcome.Success -> {
                val write = RuleWrite(
                    ruleId = spec.ruleId,
                    scope = form.scope,
                    ref = form.ref.trim().takeIf { form.scope != RuleScope.Global },
                    enabled = form.enabled,
                    params = parsed.value.params,
                    durationSec = parsed.value.durationSec,
                    workHoursOnly = parsed.value.workHoursOnly,
                    expectedVersion = existing?.version,
                )
                val result = if (existing == null) repository.create(write) else repository.update(existing.id, write)
                result.toSaveResult()
            }
        }

    private fun Outcome<AlertRule, ConsoleError>.toSaveResult(): RuleSaveResult = when (this) {
        is Outcome.Success -> RuleSaveResult.Saved(value)
        is Outcome.Failure -> when (val e = error) {
            // 409 при создании — такая пара «правило + область + ссылка» уже есть (реш. 635)
            is ConsoleError.Conflict -> RuleSaveResult.Conflict
            is ConsoleError.Validation -> RuleSaveResult.Invalid(mapOf((e.field ?: "") to e.message))
            else -> RuleSaveResult.Failed(e)
        }
    }
}
