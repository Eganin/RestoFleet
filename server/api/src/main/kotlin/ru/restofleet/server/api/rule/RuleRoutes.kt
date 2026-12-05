package ru.restofleet.server.api.rule

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import ru.restofleet.server.api.RuleUseCases
import ru.restofleet.server.api.access.actor
import ru.restofleet.server.api.access.permitted
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.pathParam
import ru.restofleet.server.api.http.queryParam
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.AlertRuleValidator
import ru.restofleet.server.domain.rule.AlertRuleWrite
import ru.restofleet.server.domain.rule.RuleCatalog
import ru.restofleet.server.domain.rule.RuleScope
import ru.restofleet.server.domain.rule.RuleSpec
import ru.restofleet.shared.protocol.rest.console.AlertRuleDto
import ru.restofleet.shared.protocol.rest.console.AlertRuleWriteDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.RuleParamSpecDto
import ru.restofleet.shared.protocol.rest.console.RuleSpecDto

/** Редактор правил (FR-BE-32, реш. 619, 656): каталог и переопределения читают `rule.read`, пишет `rule.write`. */
fun Route.ruleRoutes(useCases: RuleUseCases) {
    route("/alert-rules") {
        permitted(Permission.RULE_READ) {
            get("/specs") { call.respond(ItemsDto(RuleCatalog.specs.map { it.toDto() })) }
            get {
                val rule = call.queryParam("ruleId")
                    ?.let { RuleId.fromCode(it) ?: throw ApiException.validation("ruleId", "unknown") }
                call.respond(ItemsDto(useCases.list(rule).map { it.toDto() }))
            }
        }
        permitted(Permission.RULE_WRITE) {
            post {
                val saved = useCases.save(null, call.write(), call.actor()).orThrow()
                call.response.header(HttpHeaders.Location, "/api/v1/alert-rules/${saved.id}")
                call.respond(HttpStatusCode.Created, saved.toDto())
            }
            put("/{id}") {
                call.respond(useCases.save(call.pathParam("id"), call.write(), call.actor()).orThrow().toDto())
            }
            delete("/{id}") {
                useCases.delete(call.pathParam("id"), call.actor()).orThrow()
                call.respond(HttpStatusCode.NoContent)
            }
        }
    }
}

private suspend fun ApplicationCall.write(): AlertRuleWrite {
    val body = receive<AlertRuleWriteDto>()
    return AlertRuleWrite(
        rule = RuleId.fromCode(body.ruleId) ?: throw ApiException.validation("ruleId", "unknown"),
        scope = RuleScope.fromCode(body.scope) ?: throw ApiException.validation("scope", "unknown"),
        ref = body.ref ?: AlertRuleValidator.GLOBAL_REF,
        enabled = body.enabled,
        params = body.params,
        durationSec = body.durationSec,
        workHoursOnly = body.workHoursOnly,
        expectedVersion = body.expectedVersion,
    )
}

private fun RuleSpec.toDto() = RuleSpecDto(
    ruleId = rule.code,
    title = title,
    params = params.map { RuleParamSpecDto(it.key, it.type, it.min, it.max, it.default) },
    supportsDuration = supportsDuration,
    supportsWorkHours = supportsWorkHours,
)

private fun AlertRuleOverride.toDto() = AlertRuleDto(
    id = id,
    ruleId = rule.code,
    scope = scope.code,
    ref = ref.takeUnless { scope == RuleScope.GLOBAL },
    enabled = enabled,
    params = params,
    durationSec = durationSec,
    workHoursOnly = workHoursOnly,
    version = version,
    updatedAt = updatedAt,
    updatedBy = updatedBy,
)
