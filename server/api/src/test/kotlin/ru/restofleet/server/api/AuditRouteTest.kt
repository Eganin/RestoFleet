package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.slot
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditFilter
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditRecord
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.shared.protocol.rest.console.AuditObjectTypes
import ru.restofleet.shared.protocol.rest.console.AuditActions as ProtocolAuditActions

/** `GET /audit` (реш. 615): фильтры доходят до use case, запись — в формате `AuditRecordDto`. */
class AuditRouteTest {
    private val kit = ApiTestKit()

    @Test
    fun `filters reach the use case and records are mapped`() = kit.run {
        val filter = slot<AuditFilter>()
        val record = AuditRecord(
            "a-1", 5, AuditActor("u-1", "admin", "admin"), AuditActions.RESTAURANT_UPDATE, AuditObjects.RESTAURANT,
            "r-1", "Ресторан MSK-01: name", AuditTrail.diff(mapOf("name" to "A"), mapOf("name" to "B")),
        )
        coEvery { kit.audit.list(capture(filter), PageRequest.of(limit = 10)) } returns listOf(record)

        val query = "user=admin&action=restaurant.update&objectType=restaurant&objectId=r-1&from=1&limit=10"
        val response = client.get("/api/v1/audit?$query") {
            bearer(kit.token(kit.support))
        }
        val item = response.json()["items"]!!.jsonArray.single().jsonObject

        assertThat(response.status).isEqualTo(HttpStatusCode.OK)
        assertThat(filter.captured.login).isEqualTo("admin")
        assertThat(filter.captured.action).isEqualTo("restaurant.update")
        assertThat(filter.captured.objectId).isEqualTo("r-1")
        assertThat(filter.captured.range.from).isEqualTo(1)
        assertThat(item["login"]!!.jsonPrimitive.content).isEqualTo("admin")
        assertThat(item["details"]!!.jsonObject["name"]!!.jsonObject["to"]!!.jsonPrimitive.content).isEqualTo("B")
    }

    @Test
    fun `observer is forbidden and codes equal the protocol`() = kit.run {
        val response = client.get("/api/v1/audit") { bearer(kit.token(kit.observer)) }

        assertThat(response.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(AuditActions.ALL).containsExactlyElementsIn(ProtocolAuditActions.ALL).inOrder()
        assertThat(AuditObjects.ALL).containsExactlyElementsIn(AuditObjectTypes.ALL).inOrder()
    }
}
