package ru.restofleet.console.feature.rules.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

/** Область переопределения правила (реш. 619): приоритет «ресторан > роль > глобально > умолчание». */
enum class RuleScope(val wire: String, val title: String) {
    Global("global", "глобально"),
    Restaurant("restaurant", "ресторан"),
    Role("role", "роль"),
}

enum class ParamKind { Int, Number }

/** Параметр правила из каталога: границы и значение по умолчанию. */
data class ParamSpec(val key: String, val kind: ParamKind, val min: Double?, val max: Double?, val default: Double)

/** Правило каталога R-01…R-12 (`GET /alert-rules/specs`). */
data class RuleSpec(
    val ruleId: String,
    val title: String,
    val params: List<ParamSpec>,
    val supportsDuration: Boolean,
    val supportsWorkHours: Boolean,
)

/** Переопределение правила для области. */
data class AlertRule(
    val id: String,
    val ruleId: String,
    val scope: RuleScope,
    val ref: String?,
    val enabled: Boolean,
    val params: Map<String, Double>,
    val durationSec: Int,
    val workHoursOnly: Boolean,
    val version: Long,
    val updatedAt: Long,
    val updatedBy: String,
)

/** Запись переопределения; [expectedVersion] `null` — создание. */
data class RuleWrite(
    val ruleId: String,
    val scope: RuleScope,
    val ref: String?,
    val enabled: Boolean,
    val params: Map<String, Double>,
    val durationSec: Int,
    val workHoursOnly: Boolean,
    val expectedVersion: Long?,
)

data class RestaurantRef(val id: String, val name: String, val code: String)

data class RulesCatalog(val specs: List<RuleSpec>, val rules: List<AlertRule>, val restaurants: List<RestaurantRef>) {
    fun overrides(ruleId: String): List<AlertRule> = rules.filter { it.ruleId == ruleId }.sortedWith(
        compareBy({ ORDER.indexOf(it.scope) }, { it.ref.orEmpty() }),
    )

    private companion object {
        val ORDER = listOf(RuleScope.Global, RuleScope.Role, RuleScope.Restaurant)
    }
}

interface RulesRepository {
    suspend fun catalog(): Outcome<RulesCatalog, ConsoleError>

    suspend fun create(write: RuleWrite): Outcome<AlertRule, ConsoleError>

    suspend fun update(id: String, write: RuleWrite): Outcome<AlertRule, ConsoleError>

    suspend fun delete(id: String): Outcome<Unit, ConsoleError>
}

class LoadRules(private val repository: RulesRepository) {
    suspend operator fun invoke(): Outcome<RulesCatalog, ConsoleError> = repository.catalog()
}

class DeleteRule(private val repository: RulesRepository) {
    suspend operator fun invoke(id: String): Outcome<Unit, ConsoleError> = repository.delete(id)
}
