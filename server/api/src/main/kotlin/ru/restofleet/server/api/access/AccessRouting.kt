package ru.restofleet.server.api.access

import ru.restofleet.server.domain.audit.AuditActor
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.util.AttributeKey
import ru.restofleet.server.api.AccessUseCases
import ru.restofleet.server.api.auth.JwtClaims
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.pathDeviceId
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.ErrorCodes
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.access.Principal
import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.access.usecase.ResolvePrincipal
import ru.restofleet.shared.protocol.rest.ApiErrorDto

/** Узел маршрута «нужно право» (реш. 612): прозрачен для разбора пути, виден тесту матрицы доступа. */
class PermissionSelector(val permission: Permission) : RouteSelector() {
    override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int): RouteSelectorEvaluation =
        RouteSelectorEvaluation.Transparent

    override fun toString(): String = "(permission ${permission.code})"
}

internal class PermissionConfig {
    var permission: Permission = Permission.AUDIT_READ
}

/**
 * Проверка права после аутентификации: нет права — `403 forbidden`. Пользователь запроса строится один раз на вызов
 * ([principalUser]); неизвестная роль в токене — `401`.
 */
internal val RequirePermission = createRouteScopedPlugin("RequirePermission", ::PermissionConfig) {
    val permission = pluginConfig.permission
    on(AuthenticationChecked) { call ->
        if (call.principal<JWTPrincipal>() == null) return@on
        val principal = call.principalUser()
        when {
            principal == null -> call.respond(
                HttpStatusCode.Unauthorized, ApiErrorDto(ErrorCodes.UNAUTHORIZED, "unknown role"),
            )
            !principal.can(permission) -> call.respond(
                HttpStatusCode.Forbidden, ApiErrorDto(ErrorCodes.FORBIDDEN, "permission ${permission.code} required"),
            )
        }
    }
}

/** Маршруты [build] доступны только пользователям с правом [permission]. */
fun Route.permitted(permission: Permission, build: Route.() -> Unit): Route {
    val child = createChild(PermissionSelector(permission))
    child.install(RequirePermission) { this.permission = permission }
    child.build()
    return child
}

private val PrincipalKey = AttributeKey<Principal>("rf-principal")

/** Резолвер пользователя кладёт `restofleetApi` в атрибуты приложения. */
internal val ResolverKey = AttributeKey<ResolvePrincipal>("rf-principal-resolver")

/** Пользователь запроса из access JWT; `null` — нет токена или неизвестная роль. */
suspend fun ApplicationCall.principalUser(): Principal? {
    val cached = attributes.getOrNull(PrincipalKey)
    val jwt = principal<JWTPrincipal>()?.payload
    return when {
        cached != null -> cached
        jwt == null -> null
        else -> {
            val login = jwt.getClaim(JwtClaims.LOGIN).asString().orEmpty()
            application.attributes[ResolverKey](
                jwt.subject, login, jwt.getClaim(JwtClaims.ROLE).asString(), jwt.issuedAt?.time,
            )?.also { attributes.put(PrincipalKey, it) }
        }
    }
}

/** Пользователь маршрута под аутентификацией и правом (иначе — 401). */
suspend fun ApplicationCall.requireUser(): Principal = principalUser()
    ?: throw ApiException(HttpStatusCode.Unauthorized, ApiErrorDto(ErrorCodes.UNAUTHORIZED, "authentication required"))

suspend fun ApplicationCall.scope(): RestaurantScope = requireUser().scope

/** Рестораны области для фильтров списков: `null` — все (admin, support). */
fun RestaurantScope.restaurantIdsOrNull(): Set<RestaurantId>? = (this as? RestaurantScope.Only)?.ids

/** `{id}` устройства из пути в области пользователя: чужое для наблюдателя — 404 (реш. 612). */
suspend fun ApplicationCall.accessibleDevice(access: AccessUseCases): DeviceId {
    val id = pathDeviceId()
    access.device(id, scope()).orThrow()
    return id
}

/** Автор действия для аудита (реш. 615). */
suspend fun ApplicationCall.actor(): AuditActor = AuditActor.of(requireUser())
