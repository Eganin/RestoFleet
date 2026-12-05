package ru.restofleet.server.api.profile

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.serialization.SerializationException
import ru.restofleet.server.api.AccessUseCases
import ru.restofleet.server.api.ProfileUseCases
import ru.restofleet.server.api.access.accessibleDevice
import ru.restofleet.server.api.access.actor
import ru.restofleet.server.api.access.permitted
import ru.restofleet.server.api.access.requireUser
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.parseJsonObject
import ru.restofleet.server.api.http.pathParam
import ru.restofleet.server.api.http.queryParam
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.profile.AppliedReport
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.profile.ResolvedDesired
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.ShadowJson
import ru.restofleet.shared.protocol.rest.ApiErrorDto
import ru.restofleet.shared.protocol.rest.console.AppliedReportDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.ParamProfileDto
import ru.restofleet.shared.protocol.rest.console.ParamProfilePutDto
import ru.restofleet.shared.protocol.rest.console.PendingDeviceDto
import ru.restofleet.shared.protocol.rest.console.ResolvedDesiredDto
import ru.restofleet.shared.protocol.rest.console.ResolvedLayerDto

/**
 * Профили параметров (FR-BE-22, 23, реш. 618, 653): чтение — `profile.read`; запись — `profile.write`, глобального
 * слоя — `profile.write_global` (403 иначе); `applied` — «X из Y»; итоговый `desired` устройства.
 */
fun Route.profileRoutes(useCases: ProfileUseCases, access: AccessUseCases) {
    route("/param-profiles") {
        permitted(Permission.PROFILE_READ) {
            get {
                val scope = call.queryParam("scope")?.let {
                    ProfileScope.fromCode(it) ?: throw ApiException.validation("scope", "unknown")
                }
                call.respond(ItemsDto(useCases.list(scope).map { it.toDto() }))
            }
            get("/{scope}/{ref}") {
                call.respond(useCases.get(call.profileKey()).orThrow().toDto())
            }
            get("/{scope}/{ref}/applied") {
                call.respond(useCases.applied(call.profileKey()).orThrow().toDto())
            }
        }
        permitted(Permission.PROFILE_WRITE) {
            put("/{scope}/{ref}") {
                val key = call.profileKey()
                call.requireGlobalPermission(key)
                val body = call.putBody()
                val layer = ShadowJson.layerFromJson(body.document)
                call.respond(useCases.update(key, layer, body.expectedVersion, call.actor()).orThrow().toDto())
            }
        }
    }
    permitted(Permission.PROFILE_READ) {
        get("/devices/{id}/desired/resolved") {
            call.respond(useCases.resolved(call.accessibleDevice(access)).orThrow().toDto())
        }
    }
}

/** Глобальный слой — только `profile.write_global` (admin, реш. 612). */
private suspend fun ApplicationCall.requireGlobalPermission(key: ProfileKey) {
    if (key.scope == ProfileScope.GLOBAL && !requireUser().can(Permission.PROFILE_WRITE_GLOBAL)) {
        throw ApiException(
            HttpStatusCode.Forbidden,
            ApiErrorDto("forbidden", "permission ${Permission.PROFILE_WRITE_GLOBAL.code} required"),
        )
    }
}

private suspend fun ApplicationCall.putBody(): ParamProfilePutDto = try {
    RfJson.decodeFromJsonElement(ParamProfilePutDto.serializer(), parseJsonObject(receiveText()))
} catch (_: SerializationException) {
    throw ApiException(HttpStatusCode.BadRequest, ApiErrorDto("bad_request", "malformed request body"))
}

private fun ApplicationCall.profileKey(): ProfileKey {
    val scope = ProfileScope.fromCode(pathParam("scope")) ?: throw ApiException.validation("scope", "unknown")
    return ProfileKey(scope, pathParam("ref"))
}

internal fun ParamProfile.toDto() = ParamProfileDto(
    scope = key.scope.code,
    ref = key.ref.takeUnless { key.scope == ProfileScope.GLOBAL },
    document = ShadowJson.layerToJson(layer),
    version = version,
    updatedAt = updatedAt,
    updatedBy = updatedBy,
)

private fun AppliedReport.toDto() = AppliedReportDto(
    applied = applied,
    total = total,
    pending = pending.map { PendingDeviceDto(it.device.id.value, it.device.name, it.reason) },
    errors = errors,
)

private fun ResolvedDesired.toDto() = ResolvedDesiredDto(
    document = ShadowJson.toJson(published),
    layers = layers.map { layer ->
        ResolvedLayerDto(
            scope = layer.key.scope.code,
            ref = layer.key.ref.takeUnless { layer.key.scope == ProfileScope.GLOBAL },
            keys = layer.keys.sorted(),
        )
    },
)
