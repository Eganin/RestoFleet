package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.certificate.RenewalOutcome
import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.agent.domain.model.BrokerEndpoint
import ru.restofleet.agent.domain.model.CertificateGrant
import ru.restofleet.agent.domain.model.ClientKeyRequest
import ru.restofleet.agent.domain.model.IssuedCertificate
import ru.restofleet.agent.domain.model.MtlsCredentials
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.CertificateApi
import ru.restofleet.agent.domain.port.ClientKeySource
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

class RenewCertificateTest {
    private val day = 86_400_000L
    private val old = IssuedCertificate("OLD", 0, 90 * day)
    private val fresh = IssuedCertificate("NEW", 60 * day, 150 * day)
    private val mtls = MtlsCredentials("broker", 8884, old, "rf_mtls_a")
    private var settings: BrokerSettings? = BrokerSettings(
        "broker", 8883, DeviceId.parse("d-1")!!, "pw", apiBaseUrl = "https://stand.example", mtls = mtls,
    )
    private val store = object : CredentialStore {
        override suspend fun save(s: BrokerSettings) {
            settings = s
        }

        override suspend fun load(): BrokerSettings? = settings
    }
    private val requests = mutableListOf<String>()
    private var answer: Outcome<CertificateGrant, ProvisionError> = Outcome.Success(CertificateGrant(fresh, null))
    private val api = CertificateApi { url, id, password, csr ->
        requests += "$url|${id.value}|$password|$csr"
        answer
    }
    private var keyProblem: String? = null
    private val keys = object : ClientKeySource {
        override suspend fun newKey(commonName: String, activeAlias: String?) =
            ClientKeyRequest(if (activeAlias == "rf_mtls_a") "rf_mtls_b" else "x", "CSR-$commonName")

        override fun keyProblem(alias: String, chainPem: String): String? = keyProblem
    }
    private var now = 10 * day
    private val sut = RenewCertificate(store, keys, api, Clock { now })

    @Test
    fun notDueDoesNothing() = runTest {
        assertThat(sut()).isEqualTo(RenewalOutcome.NotDue)
        assertThat(requests).isEmpty()
    }

    @Test
    fun dueRenewsWithBasicCredentialsAndStoresTheNewCertificateAndSlot() = runTest {
        now = 61 * day

        assertThat(sut()).isEqualTo(RenewalOutcome.Renewed(150 * day))

        assertThat(requests).containsExactly("https://stand.example|d-1|pw|CSR-d-1")
        assertThat(settings!!.mtls).isEqualTo(mtls.copy(certificate = fresh, keyAlias = "rf_mtls_b"))
        assertThat(settings!!.password).isEqualTo("pw")
    }

    @Test
    fun failureKeepsTheCurrentCertificateAndThrottlesTheNextAttempt() = runTest {
        now = 61 * day
        answer = Outcome.Failure(ProvisionError.RateLimited(3600))

        assertThat(sut()).isEqualTo(RenewalOutcome.Failed("rate_limited"))
        assertThat(settings!!.mtls).isEqualTo(mtls)

        now += sut.minAttemptIntervalMs - 1
        assertThat(sut()).isEqualTo(RenewalOutcome.Throttled)
        now += 1
        answer = Outcome.Success(CertificateGrant(fresh, null))
        assertThat(sut()).isEqualTo(RenewalOutcome.Renewed(150 * day))
    }

    @Test
    fun withoutMtlsOrCredentialsThereIsNothingToRenew() = runTest {
        settings = settings!!.copy(mtls = null, apiBaseUrl = null)
        assertThat(sut()).isEqualTo(RenewalOutcome.NotEnrolled)
        settings = null
        assertThat(sut()).isEqualTo(RenewalOutcome.NotEnrolled)
    }

    @Test
    fun brokenOrMissingKeyIsRepairedAtOnceEvenLongBeforeTheDueDate() = runTest {
        // RV-9 (реш. 776): сброс хранилища ключей или обновление ОС — без ремонта устройство офлайн на VPS до 2/3 срока
        listOf("mtls_key_missing", "mtls_key_mismatch", "mtls_chain_invalid").forEach { code ->
            settings = settings!!.copy(mtls = mtls)
            keyProblem = code
            val repair = RenewCertificate(store, keys, api, Clock { now })

            assertThat(repair()).isEqualTo(RenewalOutcome.Renewed(150 * day))
            assertThat(settings!!.mtls).isEqualTo(mtls.copy(certificate = fresh, keyAlias = "rf_mtls_b"))
        }
    }

    @Test
    fun deviceRegisteredWithoutCertificateEnrollsOnTheListenerFromTheAnswer() = runTest {
        // RV-9: сбой ключа при регистрации — учётка без mTLS; на VPS парольный листенер закрыт
        settings = settings!!.copy(mtls = null)
        answer = Outcome.Success(CertificateGrant(fresh, BrokerEndpoint("fleet.example.org", 8883)))

        assertThat(sut()).isEqualTo(RenewalOutcome.Renewed(150 * day))

        assertThat(requests).containsExactly("https://stand.example|d-1|pw|CSR-d-1")
        assertThat(settings!!.mtls).isEqualTo(MtlsCredentials("fleet.example.org", 8883, fresh, "x"))
    }

    @Test
    fun enrollmentWithoutListenerInTheAnswerFailsAndRetriesHourlyNotDaily() = runTest {
        settings = settings!!.copy(mtls = null)

        assertThat(sut()).isEqualTo(RenewalOutcome.Failed(RenewCertificate.NO_MTLS_ENDPOINT))
        assertThat(settings!!.mtls).isNull()

        now += RenewCertificate.REPAIR_RETRY_MS - 1
        assertThat(sut()).isEqualTo(RenewalOutcome.Throttled)
        now += 1
        answer = Outcome.Success(CertificateGrant(fresh, BrokerEndpoint("fleet.example.org", 8883)))
        assertThat(sut()).isEqualTo(RenewalOutcome.Renewed(150 * day))
    }

    @Test
    fun renewalTakesTheListenerFromTheAnswerWhenItMoved() = runTest {
        now = 61 * day
        answer = Outcome.Success(CertificateGrant(fresh, BrokerEndpoint("fleet.example.org", 8883)))

        sut()

        assertThat(settings!!.mtls).isEqualTo(MtlsCredentials("fleet.example.org", 8883, fresh, "rf_mtls_b"))
    }

    @Test
    fun withoutApiAddressRenewalFails() = runTest {
        now = 61 * day
        settings = settings!!.copy(apiBaseUrl = null)

        assertThat(sut()).isEqualTo(RenewalOutcome.Failed(RenewCertificate.NO_API_URL))
    }

    @Test
    fun brokenKeyStoreIsIsolated() = runTest {
        now = 61 * day
        val broken = RenewCertificate(store, ClientKeySource { _, _ -> error("keystore") }, api, Clock { now })

        assertThat(broken()).isEqualTo(RenewalOutcome.Failed("exception:IllegalStateException"))
        assertThat(settings!!.mtls).isEqualTo(mtls)
    }
}
