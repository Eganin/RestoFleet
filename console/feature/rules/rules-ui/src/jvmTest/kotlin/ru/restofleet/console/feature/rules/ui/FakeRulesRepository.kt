package ru.restofleet.console.feature.rules.ui

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.rules.domain.AlertRule
import ru.restofleet.console.feature.rules.domain.ParamKind
import ru.restofleet.console.feature.rules.domain.ParamSpec
import ru.restofleet.console.feature.rules.domain.RestaurantRef
import ru.restofleet.console.feature.rules.domain.RuleScope
import ru.restofleet.console.feature.rules.domain.RuleSpec
import ru.restofleet.console.feature.rules.domain.RuleWrite
import ru.restofleet.console.feature.rules.domain.RulesCatalog
import ru.restofleet.console.feature.rules.domain.RulesRepository
import ru.restofleet.shared.kernel.Outcome

val BATTERY = RuleSpec(
    "R-02", "Низкий заряд", listOf(ParamSpec("batteryLowPct", ParamKind.Int, 5.0, 50.0, 20.0)),
    supportsDuration = true, supportsWorkHours = true,
)
val TEMPERATURE = RuleSpec(
    "R-03", "Перегрев", listOf(ParamSpec("tempHighC", ParamKind.Number, 30.0, null, 45.0)),
    supportsDuration = false, supportsWorkHours = false,
)
val SOKOL = RestaurantRef("r1", "Сокол", "MSK-01")

fun rule(id: String, scope: RuleScope, ref: String?, version: Long = 1, params: Map<String, Double> = mapOf("batteryLowPct" to 25.0)) =
    AlertRule(id, "R-02", scope, ref, true, params, 60, true, version, 1L, "admin")

class FakeRulesRepository(var rules: MutableList<AlertRule> = mutableListOf()) : RulesRepository {
    var catalogResult: Outcome<RulesCatalog, ConsoleError>? = null
    var writeResult: Outcome<AlertRule, ConsoleError>? = null
    var deleteResult: Outcome<Unit, ConsoleError> = Outcome.Success(Unit)
    val created = mutableListOf<RuleWrite>()
    val updated = mutableListOf<Pair<String, RuleWrite>>()
    val deleted = mutableListOf<String>()

    override suspend fun catalog() = catalogResult ?: Outcome.Success(RulesCatalog(listOf(BATTERY, TEMPERATURE), rules.toList(), listOf(SOKOL)))

    override suspend fun create(write: RuleWrite): Outcome<AlertRule, ConsoleError> {
        created += write
        val result = writeResult ?: Outcome.Success(rule("new", write.scope, write.ref, 1, write.params))
        if (result is Outcome.Success) rules += result.value
        return result
    }

    override suspend fun update(id: String, write: RuleWrite): Outcome<AlertRule, ConsoleError> {
        updated += id to write
        return writeResult ?: Outcome.Success(rule(id, write.scope, write.ref, (write.expectedVersion ?: 0) + 1, write.params))
    }

    override suspend fun delete(id: String): Outcome<Unit, ConsoleError> {
        deleted += id
        if (deleteResult is Outcome.Success) rules.removeAll { it.id == id }
        return deleteResult
    }
}
