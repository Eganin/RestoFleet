package ru.restofleet.agent.data.mqtt

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.tls.HeldCertificate
import org.junit.Test
import ru.restofleet.agent.domain.model.IssuedCertificate
import ru.restofleet.agent.domain.model.MtlsCredentials
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome
import javax.net.ssl.KeyManagerFactory

/** Выбор листенера (ДМ11.2): действующий сертификат и ключ — mTLS, иначе пароль (реш. 705). */
class MtlsListenerTest {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("stand-ca").build()
    private val now = 50_000L
    private val certificate = IssuedCertificate("CHAIN", 0, 100_000)
    private val mtls = MtlsCredentials("broker", 8884, certificate, "rf_mtls_a")
    private val password = BrokerSettings("broker", 8883, DeviceId.parse("d-1")!!, "pw")
    private val kmf: KeyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())

    private data class Row(val settings: BrokerSettings, val port: Int, val mtls: Boolean)

    @Test
    fun listenerFollowsTheCertificate() {
        val rows = listOf(
            Row(password, 8883, false),
            Row(password.copy(mtls = mtls), 8884, true),
            Row(password.copy(mtls = mtls.copy(certificate = certificate.copy(notAfter = now))), 8883, false),
            Row(password.copy(mtls = mtls.copy(certificate = certificate.copy(notAfter = now + 1))), 8884, true),
        )
        rows.forEach { row ->
            val config = MqttSessionConfigFactory.from(row.settings, "k-1", Clock { now })
            assertThat(config.port).isEqualTo(row.port)
            assertThat(config.mtls).isEqualTo(row.mtls)
            assertThat(config.toString()).contains("mtls=${row.mtls}")
        }
    }

    private val trace = mutableListOf<String>()
    private val factory = FakeLinkFactory(trace)
    private val log = mutableListOf<String>()

    private fun TestScope.connect(settings: BrokerSettings, keys: ClientKeyMaterial?) {
        factory.queue += FakeLink("k-1", trace = trace)
        val store = object : CredentialStore {
            override suspend fun save(s: BrokerSettings) = Unit
            override suspend fun load(): BrokerSettings = settings
        }
        val session = MqttBrokerSession(
            credentials = store,
            caSource = { ca.certificatePem().toByteArray() },
            changes = CredentialChanges(),
            linkFactory = factory,
            ids = IdGenerator { "k-1" },
            clock = Clock { now },
            statusPayloads = StatusPayloads(DeviceFacts("m", "Google", "16", 36), "0.1.0", { false }, { "boot-1" }),
            scope = backgroundScope,
            log = { log += it },
            clientKeys = keys,
        )
        backgroundScope.launch { session.connect() }
        runCurrent()
        assertThat(session.status.value.endpoint).isEqualTo(
            if (factory.configsSeen.last().mtls) "broker:8884" else "broker:8883",
        )
    }

    @Test
    fun sessionConnectsToTheMtlsListenerWithTheSlotKey() = runTest {
        val asked = mutableListOf<String>()

        connect(password.copy(mtls = mtls)) { alias, chain ->
            asked += "$alias/$chain"
            Outcome.Success(kmf)
        }

        assertThat(asked).containsExactly("rf_mtls_a/CHAIN")
        assertThat(factory.keysSeen.single()).isSameInstanceAs(kmf)
        assertThat(factory.configsSeen.single().port).isEqualTo(8884)
    }

    @Test
    fun unusableKeyFallsBackToThePasswordListener() = runTest {
        connect(password.copy(mtls = mtls)) { _, _ -> Outcome.Failure(MqttError.Failed("mtls_key_mismatch")) }

        assertThat(factory.keysSeen.single()).isNull()
        assertThat(factory.configsSeen.single().port).isEqualTo(8883)
        assertThat(log).contains("mtls key unavailable: Failed(detail=mtls_key_mismatch)")
    }

    @Test
    fun withoutKeyMaterialOrCertificateThePasswordListenerIsUsed() = runTest {
        connect(password.copy(mtls = mtls), keys = null)
        connect(password, keys = { _, _ -> error("not asked") })

        assertThat(factory.keysSeen).containsExactly(null, null)
        assertThat(factory.configsSeen.map { it.port }).containsExactly(8883, 8883)
    }
}
