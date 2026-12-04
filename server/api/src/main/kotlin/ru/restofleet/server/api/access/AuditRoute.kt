package ru.restofleet.server.api.access

import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import ru.restofleet.server.api.AuditUseCases
import ru.restofleet.server.api.http.page
import ru.restofleet.server.api.http.queryParam
import ru.restofleet.server.api.http.requireText
import ru.restofleet.server.api.http.timeRange
import ru.restofleet.server.domain.audit.AuditFilter
import ru.restofleet.server.domain.audit.AuditRecord
import ru.restofleet.shared.protocol.ShadowJson
import ru.restofleet.shared.protocol.rest.console.AuditRecordDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto

/** `GET /audit` (FR-BE-53, реш. 615): admin и support; фильтры — логин, действие, объект, интервал; новые сначала. */
fun Route.auditRoute(useCases: AuditUseCases) {
    get("/audit") {
        call.respond(ItemsDto(useCases.list(call.auditFilter(), call.page()).map { it.toDto() }))
    }
}

private fun ApplicationCall.auditFilter() = AuditFilter(
    range = timeRange(),
    login = queryParam("user")?.let { requireText("user", it, MAX_TEXT) },
    action = queryParam("action")?.let { requireText("action", it, MAX_TEXT) },
    objectType = queryParam("objectType")?.let { requireText("objectType", it, MAX_TEXT) },
    objectId = queryParam("objectId")?.let { requireText("objectId", it, MAX_OBJECT_ID) },
)

private const val MAX_TEXT = 64
private const val MAX_OBJECT_ID = 128

internal fun AuditRecord.toDto() = AuditRecordDto(
    id = id,
    ts = ts,
    userId = actor.userId,
    login = actor.login,
    role = actor.role,
    action = action,
    objectType = objectType,
    objectId = objectId,
    summary = summary,
    details = ShadowJson.toJson(details),
)
