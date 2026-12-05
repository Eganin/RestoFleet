package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.agent.domain.model.BrokerEndpoint
import ru.restofleet.agent.domain.model.ClientKeyRequest
import ru.restofleet.agent.domain.model.DeviceRole
import ru.restofleet.agent.domain.model.IssuedCertificate
import ru.restofleet.agent.domain.model.MtlsCredentials
import ru.restofleet.agent.domain.model.ProvisionedDevice
import ru.restofleet.agent.domain.model.QrProvisioning
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.ClientKeySource
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.agent.domain.port.DeviceDataReset
import ru.restofleet.agent.domain.port.ProvisioningApi
import ru.restofleet.agent.domain.port.ProvisioningQrParser
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/** ДМ11: CSR при регистрации, сохранение сертификата и mTLS-листенера; регистрация по QR. */
class ProvisionMtlsTest {
    private val certificate = IssuedCertificate("-----BEGIN CERTIFICATE-----", 1_000, 91_000)
    private val device = ProvisionedDevice(
        DeviceId.parse("d-1")!!, "pw", "r-1", DeviceRole.KITCHEN, "broker", 8883,
        certificate = certificate, mtlsEndpoint = BrokerEndpoint("broker", 8884),
    )
    private val csrs = mutableListOf<String?>()
    private var answer: Outcome<ProvisionedDevice, ProvisionError> = Outcome.Success(device)
    private val api = ProvisioningApi { _, _, csr ->
        csrs += csr
        answer
    }
    private val saved = mutableListOf<BrokerSettings>()
    private val store = object : CredentialStore {
        override suspend fun save(s: BrokerSettings) {
            saved += s
        }

        override suspend fun load(): BrokerSettings? = saved.lastOrNull()
    }
    private val keyCalls = mutableListOf<Pair<String, String?>>()
    private var keyFailure: Exception? = null
    private val keys = ClientKeySource { cn, active ->
        keyCalls += cn to active
        keyFailure?.let { throw it }
        ClientKeyRequest(if (active == "rf_mtls_a") "rf_mtls_b" else "rf_mtls_a", "CSR")
    }
    private val sut = Provision(api, store, DeviceDataReset {}, keys)

    @Test
    fun csrIsSentAndCertificateIsStoredWithKeySlotAndApiUrl() = runTest {
        sut("https://stand.example:8443/", "CODE-1")

        assertThat(csrs).containsExactly("CSR")
        val stored = saved.single()
        assertThat(stored.apiBaseUrl).isEqualTo("https://stand.example:8443")
        assertThat(stored.mtls).isEqualTo(MtlsCredentials("broker", 8884, certificate, "rf_mtls_a"))
        assertThat(stored.toString()).doesNotContain("BEGIN")
    }

    @Test
    fun reprovisioningUsesTheFreeSlotNotTheActiveKey() = runTest {
        saved += BrokerSettings(
            "broker", 8883, DeviceId.parse("d-1")!!, "pw",
            mtls = MtlsCredentials("broker", 8884, certificate, "rf_mtls_a"),
        )

        sut("https://stand.example", "CODE-1")

        assertThat(keyCalls.single().second).isEqualTo("rf_mtls_a")
        assertThat(saved.last().mtls!!.keyAlias).isEqualTo("rf_mtls_b")
    }

    @Test
    fun answerWithoutCertificateMeansPasswordOnly() = runTest {
        answer = Outcome.Success(device.copy(certificate = null, mtlsEndpoint = null))

        sut("https://stand.example", "CODE-1")

        assertThat(saved.single().mtls).isNull()
    }

    @Test
    fun keyFailureFallsBackToPasswordRegistration() = runTest {
        keyFailure = IllegalStateException("keystore")

        val result = sut("https://stand.example", "CODE-1")

        assertThat(result).isInstanceOf(Outcome.Success::class.java)
        assertThat(csrs).containsExactly(null)
        assertThat(saved.single().mtls).isNull()
    }

    @Test
    fun withoutKeySourceNoCsrIsSent() = runTest {
        Provision(api, store, DeviceDataReset {})("https://stand.example", "CODE-1")

        assertThat(csrs).containsExactly(null)
        assertThat(keyCalls).isEmpty()
    }

    @Test
    fun invalidInputDoesNotCreateAKey() = runTest {
        sut("http://stand.example", "CODE-1")
        sut("https://stand.example", " ")

        assertThat(keyCalls).isEmpty()
    }

    @Test
    fun qrPayloadIsProvisionedWithItsAddressAndCode() = runTest {
        val qr = ProvisionFromQr(
            ProvisioningQrParser { Outcome.Success(QrProvisioning("https://qr.example", "QR-CODE")) },
            sut,
        )

        qr("restofleet://provision?...")

        assertThat(saved.single().apiBaseUrl).isEqualTo("https://qr.example")
    }

    @Test
    fun unreadableQrIsInvalidQrWithTheParserCode() = runTest {
        val qr = ProvisionFromQr(ProvisioningQrParser { Outcome.Failure("api_not_https") }, sut)

        val result = qr("restofleet://provision?v=1&api=http://x&code=AAAA")

        assertThat(result).isEqualTo(Outcome.Failure(ProvisionError.InvalidQr("api_not_https")))
        assertThat(result.toString()).doesNotContain("AAAA")
        assertThat(csrs).isEmpty()
        assertThat(QrProvisioning("https://a", "SECRET").toString()).doesNotContain("SECRET")
    }
}
