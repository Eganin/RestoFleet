package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable

/**
 * Описание правила из каталога R-01…R-12 (`GET /alert-rules/specs`, FR-BE-32, реш. 619): параметры для редактора,
 * поддерживает ли правило длительность и «только в рабочие часы».
 */
@Serializable
data class RuleSpecDto(
    val ruleId: String,
    val title: String,
    val params: List<RuleParamSpecDto> = emptyList(),
    val supportsDuration: Boolean,
    val supportsWorkHours: Boolean,
)

/** Числовой параметр правила: [type] — [RuleParamTypes]; [default] — умолчание каталога. */
@Serializable
data class RuleParamSpecDto(
    val key: String,
    val type: String,
    val min: Double? = null,
    val max: Double? = null,
    val default: Double,
)

object RuleParamTypes {
    const val INT = "int"
    const val NUMBER = "number"
    val ALL: List<String> = listOf(INT, NUMBER)
}

/** Области переопределения правила; приоритет «ресторан > роль > глобально > умолчание каталога». */
object RuleScopes {
    const val GLOBAL = "global"
    const val RESTAURANT = "restaurant"
    const val ROLE = "role"
    val ALL: List<String> = listOf(GLOBAL, RESTAURANT, ROLE)
}

/**
 * Переопределение правила (`GET /alert-rules`): [params] — ключи из спецификации, отсутствующие — из нижнего
 * уровня.
 */
@Serializable
data class AlertRuleDto(
    val id: String,
    val ruleId: String,
    val scope: String,
    val ref: String? = null,
    val enabled: Boolean,
    val params: Map<String, Double> = emptyMap(),
    val durationSec: Int = 0,
    val workHoursOnly: Boolean = false,
    val version: Long,
    val updatedAt: Long,
    val updatedBy: String,
)

/**
 * `POST /alert-rules` (новое переопределение, [expectedVersion] не нужен) и `PUT /alert-rules/{id}` ([expectedVersion]
 * обязателен, не совпал — `409`). Пара `ruleId + scope + ref` уникальна (`409`).
 */
@Serializable
data class AlertRuleWriteDto(
    val ruleId: String,
    val scope: String,
    val ref: String? = null,
    val enabled: Boolean = true,
    val params: Map<String, Double> = emptyMap(),
    val durationSec: Int = 0,
    val workHoursOnly: Boolean = false,
    val expectedVersion: Long? = null,
)
