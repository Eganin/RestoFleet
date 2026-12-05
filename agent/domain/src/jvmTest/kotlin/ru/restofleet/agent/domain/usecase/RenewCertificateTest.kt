package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.certificate.RenewalOutcome
import ru.restofleet.agent.domain.error.ProvisionError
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
    private var answer: Outcome<IssuedCertificate, ProvisionError> = Outcome.Success(fresh)
    private val api = CertificateApi { url, id, password, csr ->
        requests += "$url|${id.value}|$password|$csr"
        answer
    }
    private val keys = ClientKeySource { cn, active ->
        ClientKeyRequest(if (active == "rf_mtls_a") "rf_mtls_b" else "x", "CSR-$cn")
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
        answer = Outcome.Success(fresh)
        assertThat(sut()).isEqualTo(RenewalOutcome.Renewed(150 * day))
    }

    @Test
    fun withoutMtlsOrCredentialsThereIsNothingToRenew() = runTest {
        settings = settings!!.copy(mtls = null)
        assertThat(sut()).isEqualTo(RenewalOutcome.NotEnrolled)
        settings = null
        assertThat(sut()).isEqualTo(RenewalOutcome.NotEnrolled)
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
        val broken = RenewCertificate(store, { _, _ -> error("keystore") }, api, Clock { now })

        assertThat(broken()).isEqualTo(RenewalOutcome.Failed("exception:IllegalStateException"))
        assertThat(settings!!.mtls).isEqualTo(mtls)
    }
}
