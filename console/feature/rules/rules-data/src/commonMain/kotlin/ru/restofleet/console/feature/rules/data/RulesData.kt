package ru.restofleet.console.feature.rules.data

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.core.network.apiCallUnit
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
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.rest.console.AlertRuleDto
import ru.restofleet.shared.protocol.rest.console.AlertRuleWriteDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.RestaurantDto
import ru.restofleet.shared.protocol.rest.console.RuleParamSpecDto
import ru.restofleet.shared.protocol.rest.console.RuleParamTypes
import ru.restofleet.shared.protocol.rest.console.RuleSpecDto

class RulesApi(private val client: HttpClient) {
    suspend fun specs(): Outcome<ItemsDto<RuleSpecDto>, ConsoleError> = apiCall { client.get(ConsolePaths.ALERT_RULE_SPECS) }

    suspend fun list(): Outcome<ItemsDto<AlertRuleDto>, ConsoleError> = apiCall { client.get(ConsolePaths.ALERT_RULES) }

    suspend fun create(body: AlertRuleWriteDto): Outcome<AlertRuleDto, ConsoleError> =
        apiCall { client.post(ConsolePaths.ALERT_RULES) { setBody(body) } }

    suspend fun update(id: String, body: AlertRuleWriteDto): Outcome<AlertRuleDto, ConsoleError> =
        apiCall { client.put(ConsolePaths.alertRule(id)) { setBody(body) } }

    suspend fun delete(id: String): Outcome<Unit, ConsoleError> = apiCallUnit { client.delete(ConsolePaths.alertRule(id)) }

    suspend fun restaurants(): Outcome<ItemsDto<RestaurantDto>, ConsoleError> = apiCall { client.get(ConsolePaths.RESTAURANTS) }
}

class RulesRepositoryImpl(private val api: RulesApi) : RulesRepository {
    /** Каталог и переопределения обязательны; список ресторанов нужен только для выбора области, без него он пуст. */
    override suspend fun catalog(): Outcome<RulesCatalog, ConsoleError> = when (val specs = api.specs()) {
        is Outcome.Failure -> specs
        is Outcome.Success -> when (val rules = api.list()) {
            is Outcome.Failure -> rules
            is Outcome.Success -> Outcome.Success(
                RulesCatalog(
                    specs = specs.value.items.map { it.toDomain() }.sortedBy { it.ruleId },
                    rules = rules.value.items.mapNotNull { it.toDomain() },
                    restaurants = (api.restaurants() as? Outcome.Success)?.value?.items.orEmpty()
                        .map { RestaurantRef(it.id, it.name, it.code) }.sortedBy { it.name },
                ),
            )
        }
    }

    override suspend fun create(write: RuleWrite): Outcome<AlertRule, ConsoleError> =
        api.create(write.toDto()).mapRule()

    override suspend fun update(id: String, write: RuleWrite): Outcome<AlertRule, ConsoleError> =
        api.update(id, write.toDto()).mapRule()

    override suspend fun delete(id: String): Outcome<Unit, ConsoleError> = api.delete(id)

    private fun Outcome<AlertRuleDto, ConsoleError>.mapRule(): Outcome<AlertRule, ConsoleError> = when (this) {
        is Outcome.Failure -> this
        is Outcome.Success -> value.toDomain()?.let { Outcome.Success(it) } ?: Outcome.Failure(ConsoleError.Server(0, "bad_response"))
    }
}

private fun RuleSpecDto.toDomain() = RuleSpec(ruleId, title, params.map { it.toDomain() }, supportsDuration, supportsWorkHours)

private fun RuleParamSpecDto.toDomain() =
    ParamSpec(key, if (type == RuleParamTypes.INT) ParamKind.Int else ParamKind.Number, min, max, default)

/** Область неизвестного вида пропускается: редактор не должен показывать то, что не умеет сохранить. */
private fun AlertRuleDto.toDomain(): AlertRule? = RuleScope.entries.firstOrNull { it.wire == scope }?.let { s ->
    AlertRule(id, ruleId, s, ref, enabled, params, durationSec, workHoursOnly, version, updatedAt, updatedBy)
}

private fun RuleWrite.toDto() =
    AlertRuleWriteDto(ruleId, scope.wire, ref, enabled, params, durationSec, workHoursOnly, expectedVersion)
