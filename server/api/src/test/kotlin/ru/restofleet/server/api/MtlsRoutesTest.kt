package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.basicAuth
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.slot
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.provisioning.BrokerEndpoint
import ru.restofleet.server.domain.provisioning.IssuedCertificate
import ru.restofleet.server.domain.provisioning.ProvisionRequest
import ru.restofleet.server.domain.provisioning.ProvisionedDevice
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Outcome

/** mTLS в API (реш. 616, 630): CSR при провижининге, сертификат и адрес листенера в ответе, продление по Basic. */
class MtlsRoutesTest {
    private val kit = ApiTestKit()
    private val id = Samples.deviceId

    @Test
    fun `provision passes the csr and returns the certificate with the mtls endpoint`() = kit.run {
        val request = slot<ProvisionRequest>()
        coEvery { kit.provisioning.provision(capture(request)) } returns Outcome.Success(
            ProvisionedDevice(
                id, "pw", RestaurantId("r-1"), DeviceRole.KITCHEN, BrokerEndpoint("10.0.2.2", 8883), "MSK", "Кухня",
                "-----BEGIN CERTIFICATE-----\nX\n", BrokerEndpoint("10.0.2.2", 8884),
            ),
        )
        val body = """{"code":"C","deviceInfo":{"model":"m","manufacturer":"g","osVersion":"16","apiLevel":36},""" +
            """"agentVersion":"2.0.0","csr":"-----BEGIN CERTIFICATE REQUEST-----"}"""

        val response = client.post("/api/v1/provision") { json(body) }
        val json = response.json()

        assertThat(response.status).isEqualTo(HttpStatusCode.Created)
        assertThat(request.captured.csr).isEqualTo("-----BEGIN CERTIFICATE REQUEST-----")
        assertThat(json["certificate"]!!.jsonPrimitive.content).startsWith("-----BEGIN CERTIFICATE-----")
        assertThat(json["mtls"]!!.jsonObject["port"]!!.jsonPrimitive.content).isEqualTo("8884")
    }

    @Test
    fun `renewal needs the device password and maps domain refusals`() = kit.run {
        coEvery { kit.poll.authenticate("d-1", "pw-1") } returns Outcome.Success(id)
        coEvery { kit.provisioning.renewCertificate(id, "csr-ok") } returns
            Outcome.Success(IssuedCertificate("ab", id, "PEM-CHAIN", 1, 2))
        coEvery { kit.provisioning.renewCertificate(id, "csr-soon") } returns
            Outcome.Failure(ServerError.Conflict("renew_too_soon"))

        val anonymous = client.post("/api/v1/devices/self/certificate") { json("""{"csr":"csr-ok"}""") }
        val renewed = client.post("/api/v1/devices/self/certificate") {
            basicAuth("d-1", "pw-1")
            json("""{"csr":"csr-ok"}""")
        }
        val soon = client.post("/api/v1/devices/self/certificate") {
            basicAuth("d-1", "pw-1")
            json("""{"csr":"csr-soon"}""")
        }

        assertThat(anonymous.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(renewed.status).isEqualTo(HttpStatusCode.Created)
        assertThat(renewed.json()["certificate"]!!.jsonPrimitive.content).isEqualTo("PEM-CHAIN")
        assertThat(renewed.json()["notAfter"]!!.jsonPrimitive.content).isEqualTo("2")
        // RV-9 (реш. 776): адрес mTLS-листенера — для дозаписи агента, зарегистрированного без сертификата
        assertThat(renewed.json()["mtls"]!!.jsonObject["port"]!!.jsonPrimitive.content).isEqualTo("8884")
        assertThat(soon.status).isEqualTo(HttpStatusCode.Conflict)
        assertThat(soon.json()["reason"]!!.jsonPrimitive.content).isEqualTo("renew_too_soon")
    }
}
