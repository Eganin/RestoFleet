package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.ktor.client.request.request
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.post
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.plugin
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.api.access.PermissionSelector
import ru.restofleet.server.domain.access.AccessPolicy
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.access.Permission.ALERT_MANAGE
import ru.restofleet.server.domain.access.Permission.ALERT_READ
import ru.restofleet.server.domain.access.Permission.COMMAND_SEND
import ru.restofleet.server.domain.access.Permission.DEVICE_DECOMMISSION
import ru.restofleet.server.domain.access.Permission.DEVICE_READ
import ru.restofleet.server.domain.access.Permission.INCIDENT_MANAGE
import ru.restofleet.server.domain.access.Permission.INCIDENT_READ
import ru.restofleet.server.domain.access.Permission.PROVISIONING_ISSUE
import ru.restofleet.server.domain.access.Permission.RESTAURANT_READ
import ru.restofleet.server.domain.access.Permission.RESTAURANT_WRITE
import ru.restofleet.server.domain.access.Permission.SHADOW_WRITE
import ru.restofleet.server.domain.access.Permission.SUMMARY_READ
import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.protocol.rest.console.PermissionCodes

/**
 * Матрица доступа (реш. 612, план 2.4): каждый маршрут Ktor есть в таблице с ожидаемым правом, и каждая роль получает
 * ровно то, что разрешает `AccessPolicy` (403 без права, без токена — 401). Новый маршрут без строки таблицы роняет
 * тест.
 */
class EndpointAccessMatrixTest {
    private val kit = ApiTestKit()

    /** Доступ маршрута: [Public] — без JWT, [Device] — Basic устройства, [Authenticated] — любой пользователь. */
    private sealed interface Access {
        data object Public : Access
        data object Device : Access
        data object Authenticated : Access
        data class Needs(val permission: Permission) : Access
    }

    private val table: Map<String, Access> = mapOf(
        "GET /health" to Access.Public,
        "GET /api/v1/health" to Access.Public,
        "POST /api/v1/auth/login" to Access.Public,
        "POST /api/v1/auth/refresh" to Access.Public,
        "POST /api/v1/auth/logout" to Access.Public,
        "POST /api/v1/provision" to Access.Public,
        "POST /api/v1/poll/telemetry" to Access.Device,
        "GET /api/v1/poll/commands" to Access.Device,
        "POST /api/v1/poll/commands/result" to Access.Device,
        "POST /api/v1/devices/self/certificate" to Access.Device,
        "GET /api/v1/me" to Access.Authenticated,
        "GET /api/v1/audit" to Access.Needs(Permission.AUDIT_READ),
        "GET /api/v1/restaurants" to Access.Needs(RESTAURANT_READ),
        "GET /api/v1/restaurants/{id}" to Access.Needs(RESTAURANT_READ),
        "POST /api/v1/restaurants" to Access.Needs(RESTAURANT_WRITE),
        "PATCH /api/v1/restaurants/{id}" to Access.Needs(RESTAURANT_WRITE),
        "GET /api/v1/devices" to Access.Needs(DEVICE_READ),
        "GET /api/v1/devices/{id}" to Access.Needs(DEVICE_READ),
        "DELETE /api/v1/devices/{id}" to Access.Needs(DEVICE_DECOMMISSION),
        "GET /api/v1/devices/{id}/telemetry" to Access.Needs(DEVICE_READ),
        "GET /api/v1/devices/{id}/probes" to Access.Needs(DEVICE_READ),
        "GET /api/v1/devices/{id}/events" to Access.Needs(DEVICE_READ),
        "GET /api/v1/devices/{id}/shadow" to Access.Needs(DEVICE_READ),
        "PUT /api/v1/devices/{id}/shadow" to Access.Needs(SHADOW_WRITE),
        "POST /api/v1/devices/{id}/commands" to Access.Needs(COMMAND_SEND),
        "GET /api/v1/devices/{id}/commands" to Access.Needs(DEVICE_READ),
        "GET /api/v1/commands/{cmdId}" to Access.Needs(DEVICE_READ),
        "POST /api/v1/restaurants/{id}/commands" to Access.Needs(Permission.COMMAND_GROUP),
        "GET /api/v1/group-commands/{id}" to Access.Needs(Permission.COMMAND_GROUP),
        "POST /api/v1/provisioning/tokens" to Access.Needs(PROVISIONING_ISSUE),
        "POST /api/v1/provisioning/tokens:batch" to Access.Needs(PROVISIONING_ISSUE),
        "GET /api/v1/alerts" to Access.Needs(ALERT_READ),
        "PATCH /api/v1/alerts/{id}" to Access.Needs(ALERT_MANAGE),
        "GET /api/v1/summary" to Access.Needs(SUMMARY_READ),
        "GET /api/v1/incidents" to Access.Needs(INCIDENT_READ),
        "GET /api/v1/incidents/{id}" to Access.Needs(INCIDENT_READ),
        "PATCH /api/v1/incidents/{id}" to Access.Needs(INCIDENT_MANAGE),
        "GET /api/v1/ws" to Access.Needs(SUMMARY_READ),
        "GET /api/v1/param-profiles" to Access.Needs(Permission.PROFILE_READ),
        "GET /api/v1/param-profiles/{scope}/{ref}" to Access.Needs(Permission.PROFILE_READ),
        "PUT /api/v1/param-profiles/{scope}/{ref}" to Access.Needs(Permission.PROFILE_WRITE),
        "GET /api/v1/param-profiles/{scope}/{ref}/applied" to Access.Needs(Permission.PROFILE_READ),
        "GET /api/v1/devices/{id}/desired/resolved" to Access.Needs(Permission.PROFILE_READ),
        "GET /api/v1/alert-rules/specs" to Access.Needs(Permission.RULE_READ),
        "GET /api/v1/alert-rules" to Access.Needs(Permission.RULE_READ),
        "POST /api/v1/alert-rules" to Access.Needs(Permission.RULE_WRITE),
        "PUT /api/v1/alert-rules/{id}" to Access.Needs(Permission.RULE_WRITE),
        "DELETE /api/v1/alert-rules/{id}" to Access.Needs(Permission.RULE_WRITE),
        "GET /api/v1/availability" to Access.Needs(Permission.AVAILABILITY_READ),
        "GET /api/v1/reports/restaurants" to Access.Needs(Permission.REPORT_READ),
        "GET /api/v1/reports/problem-devices" to Access.Needs(Permission.REPORT_READ),
        "GET /api/v1/reports/backend" to Access.Needs(Permission.REPORT_READ),
    )

    /** Маршрут → право ближайшего [PermissionSelector] (или `null`). */
    private fun routes(): Map<String, Permission?> {
        var nodes: List<RoutingNode> = emptyList()
        testApplication {
            application {
                restofleetApi(kit.useCases, kit.settings)
                nodes = plugin(RoutingRoot).getAllRoutes()
            }
            startApplication()
        }
        return nodes.mapNotNull { route ->
            val chain = generateSequence(route) { it.parent }.toList()
            val method = chain.firstNotNullOfOrNull { (it.selector as? HttpMethodRouteSelector)?.method }
                ?: return@mapNotNull null
            val path = chain.reversed().mapNotNull { node ->
                when (val s = node.selector) {
                    is PathSegmentConstantRouteSelector -> s.value
                    is PathSegmentParameterRouteSelector -> "${s.prefix.orEmpty()}{${s.name}}${s.suffix.orEmpty()}"
                    else -> null
                }
            }.joinToString("/", prefix = "/")
            val permission = chain.firstNotNullOfOrNull { (it.selector as? PermissionSelector)?.permission }
            "${method.value} $path" to permission
        }.filterNot { it.first.contains(" /${ApiPaths.SWAGGER}") }.toMap()
    }

    @Test
    fun `every route is in the table with the permission it is mounted under`() {
        val routes = routes()

        assertWithMessage("routes missing from the access table").that(routes.keys - table.keys).isEmpty()
        assertWithMessage("table rows without a route").that(table.keys - routes.keys).isEmpty()
        table.forEach { (route, access) ->
            val expected = (access as? Access.Needs)?.permission
            assertWithMessage(route).that(routes[route]).isEqualTo(expected)
        }
    }

    @Test
    fun `each role gets 403 exactly where the policy denies and 401 without a token`() = kit.run {
        val tokens = mapOf(
            Role.ADMIN to kit.token(kit.admin),
            Role.SUPPORT to kit.token(kit.support),
            Role.OBSERVER to kit.token(kit.observer),
        )
        table.filterKeys { it != "GET /api/v1/ws" }.forEach { (route, access) ->
            val (method, template) = route.split(' ', limit = 2)
            val path = template.replace(Regex("\\{[^}]+}"), "d-1")
            if (access is Access.Needs || access == Access.Authenticated) {
                val anonymous = client.request(path) { this.method = HttpMethod.parse(method); json("{}") }
                assertWithMessage("$route without token").that(anonymous.status).isEqualTo(HttpStatusCode.Unauthorized)
            }
            if (access !is Access.Needs) return@forEach
            tokens.forEach { (role, token) ->
                val status = client.request(path) {
                    this.method = HttpMethod.parse(method)
                    bearer(token)
                    json("{}")
                }.status
                val allowed = AccessPolicy.allows(role, access.permission)
                if (allowed) {
                    assertWithMessage("$route as $role").that(status).isNotIn(DENIED)
                } else {
                    assertWithMessage("$route as $role").that(status).isEqualTo(HttpStatusCode.Forbidden)
                }
            }
        }
    }

    @Test
    fun `support cannot send a dangerous command and observer cannot write the shadow`() = kit.run {
        val dangerous = client.post("/api/v1/devices/d-1/commands") {
            bearer(kit.token(kit.support))
            json("""{"type":"reboot"}""")
        }
        val shadow = client.put("/api/v1/devices/d-1/shadow") {
            bearer(kit.token(kit.observer))
            json("""{"telemetry":{"intervalSec":60}}""")
        }

        assertThat(dangerous.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(dangerous.errorCode()).isEqualTo("forbidden")
        assertThat(shadow.status).isEqualTo(HttpStatusCode.Forbidden)
    }

    @Test
    fun `observer sees a foreign device as not found and me lists its restaurants`() = kit.run {
        val own = RestaurantId("r-own")
        kit.observerRestaurants[kit.observer.id] = setOf(own)
        kit.deviceRestaurants[Samples.deviceId] = RestaurantId("r-foreign")
        val token = kit.token(kit.observer)

        val device = client.get("/api/v1/devices/d-1") { bearer(token) }
        val telemetry = client.get("/api/v1/devices/d-1/telemetry") { bearer(token) }
        val restaurant = client.get("/api/v1/restaurants/r-foreign") { bearer(token) }
        val me = client.get("/api/v1/me") { bearer(token) }.json()

        assertThat(device.status).isEqualTo(HttpStatusCode.NotFound)
        assertThat(telemetry.status).isEqualTo(HttpStatusCode.NotFound)
        assertThat(restaurant.status).isEqualTo(HttpStatusCode.NotFound)
        assertThat(me["role"]!!.jsonPrimitive.content).isEqualTo("observer")
        assertThat(me["restaurantIds"]!!.jsonArray.map { it.jsonPrimitive.content }).containsExactly("r-own")
        assertThat(me["permissions"]!!.jsonArray.map { it.jsonPrimitive.content })
            .containsExactlyElementsIn(AccessPolicy.permissions(Role.OBSERVER).map { it.code })
    }

    @Test
    fun `permission codes of the domain equal the protocol codes`() {
        assertThat(Permission.entries.map { it.code }).containsExactlyElementsIn(PermissionCodes.ALL).inOrder()
    }

    private companion object {
        val DENIED = listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)
    }
}
