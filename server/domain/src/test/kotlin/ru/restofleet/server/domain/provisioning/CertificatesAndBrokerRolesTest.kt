package ru.restofleet.server.domain.provisioning

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.device.usecase.DecommissionDevice
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.provisioning.usecase.IssueProvisioningTokens
import ru.restofleet.server.domain.provisioning.usecase.ProvisionDevice
import ru.restofleet.server.domain.provisioning.usecase.RenewCertificate
import ru.restofleet.server.domain.provisioning.usecase.SyncBrokerAccounts
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/** mTLS (реш. 616, 630): сертификат при провижининге, продление, отзыв; DynSec-роли ресторанов (реш. 614, 650). */
class CertificatesAndBrokerRolesTest {
    private val w = World()
    private val mtls = BrokerEndpoint("10.0.2.2", 8884)
    private val settings = w.provisioningSettings.copy(mtls = mtls)
    private val issue = IssueProvisioningTokens(
        w.tokens, w.restaurants, w.secrets, w.digest, settings, w.tx, w.ids, w.clock, w.audit,
    )

    private fun provision(with: ProvisioningSettings = settings) = ProvisionDevice(
        w.tokens, w.restaurants, w.devices, w.credentials, w.shadows, w.broker, w.publisher, w.hasher, w.secrets,
        w.digest, with, w.tx, w.ids, w.clock, w.authority, w.certificates, w.audit, w.resolver,
    )

    private val renew = RenewCertificate(w.devices, w.authority, w.certificates, settings, w.audit, w.tx, w.clock)
    private val decommission = DecommissionDevice(
        w.devices, w.credentials, w.sessions, w.commands, w.alerts, w.conditions, w.broker, w.publisher, w.cache,
        w.tx, w.clock, w.audit, w.certificates,
    )
    private val sync = SyncBrokerAccounts(w.restaurants, w.devices, w.broker, w.tx)

    private suspend fun code(): String {
        if (w.db.state.restaurants.isEmpty()) w.restaurant()
        val issued = issue(IssueTokensRequest(RestaurantId("r-1"), DeviceRole.KITCHEN)) as Outcome.Success
        return issued.value.single().code
    }

    private suspend fun provisioned(csr: String? = "csr", with: ProvisioningSettings = settings): ProvisionedDevice =
        (provision(with)(ProvisionRequest(code(), World.INFO, "2.0.0", csr)) as Outcome.Success).value

    @Test
    fun csrGivesACertificateAndTheMtlsEndpointAndTheRestaurantRole() = runTest {
        val device = provisioned()

        assertThat(device.certificate).isEqualTo("PEM(${device.deviceId.value})")
        assertThat(device.mtls).isEqualTo(mtls)
        assertThat(w.db.state.certificates.single().deviceId).isEqualTo(device.deviceId)
        assertThat(w.broker.restaurantRoles).containsExactly(RestaurantId("r-1"))
        assertThat(w.broker.clientRestaurants[device.deviceId]).isEqualTo(RestaurantId("r-1"))
        assertThat(w.db.state.audit.map { it.action }).contains(AuditActions.CERTIFICATE_ISSUE)
        assertThat(w.db.state.audit.joinToString()).doesNotContain("PEM(")
        assertThat(device.toString()).doesNotContain("PEM(")
    }

    @Test
    fun withoutCsrOrWithMtlsOffThereIsNoCertificate() = runTest {
        val plain = provisioned(csr = null)
        val off = provisioned(with = w.provisioningSettings)

        assertThat(plain.certificate).isNull()
        assertThat(plain.mtls).isNull()
        assertThat(off.certificate).isNull()
        assertThat(w.db.state.certificates).isEmpty()
    }

    @Test
    fun badCsrRejectsProvisioningAndKeepsTheCode() = runTest {
        val code = code()

        val result = provision()(ProvisionRequest(code, World.INFO, "2.0.0", "bad"))

        assertThat(result).isEqualTo(Outcome.Failure(ServerError.Validation("csr", "invalid")))
        assertThat(w.db.state.devices).isEmpty()
        assertThat(w.db.state.tokens.values.single().usedAt).isNull()
    }

    @Test
    fun renewalIsDailyReplacesThePreviousAndIsRefusedAfterDecommission() = runTest {
        // RV-5 (реш. 769): не чаще раза в сутки — не больше ≈ 90 параллельно действующих сертификатов за срок 90 сут
        val id = provisioned().deviceId

        assertThat(renew(id, "csr")).isEqualTo(Outcome.Failure(ServerError.Conflict("renew_too_soon")))
        w.clock.now += 23L * 60 * 60 * 1000
        assertThat(renew(id, "csr")).isEqualTo(Outcome.Failure(ServerError.Conflict("renew_too_soon")))
        w.clock.now += 60L * 60 * 1000
        val renewed = renew(id, "csr") as Outcome.Success
        assertThat(w.certificates.lockedForRenewal).contains(id)

        assertThat(w.db.state.certificates).hasSize(2)
        assertThat(w.db.state.certificates.first().replacedAt).isEqualTo(w.clock.now)
        assertThat(w.db.state.certificates.last().serial).isEqualTo(renewed.value.serial)
        decommission(id)
        assertThat(w.db.state.certificates.all { it.revokedAt == w.clock.now }).isTrue()
        assertThat(w.broker.clientRestaurants).doesNotContainKey(id)
        w.clock.now += 60L * 60 * 1000
        assertThat(renew(id, "csr")).isEqualTo(Outcome.Failure(ServerError.DeviceDecommissioned(id.value)))
        assertThat(renew(DeviceId.parse("d-none")!!, "csr"))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("device", "d-none")))
    }

    @Test
    fun renewalNeedsMtls() = runTest {
        val id = provisioned().deviceId
        val off =
            RenewCertificate(w.devices, w.authority, w.certificates, w.provisioningSettings, w.audit, w.tx, w.clock)

        assertThat(off(id, "csr")).isEqualTo(Outcome.Failure(ServerError.Conflict("mtls_disabled")))
    }

    @Test
    fun syncRestoresRolesOfActiveDevicesAndDisablesDecommissioned() = runTest {
        w.restaurant("r-1")
        w.restaurant("r-2", code = "MSK-002")
        w.device("d-1", restaurantId = "r-1", status = DeviceStatus.ONLINE)
        w.device("d-2", restaurantId = "r-2")
        w.device("d-3", restaurantId = "r-2", status = DeviceStatus.DECOMMISSIONED)
        w.broker.failing += "create_role"

        val failed = sync()
        w.broker.failing.clear()
        val report = sync()

        assertThat(failed.failures).isEqualTo(2)
        assertThat(report).isEqualTo(BrokerSyncReport(restaurants = 2, active = 2, disabled = 1, failures = 0))
        assertThat(w.broker.restaurantRoles).containsExactly(RestaurantId("r-1"), RestaurantId("r-2"))
        assertThat(w.broker.clientRestaurants[World.deviceId("d-2")]).isEqualTo(RestaurantId("r-2"))
        assertThat(w.broker.disabled).contains(World.deviceId("d-3"))
    }

    @Test
    fun brokerFailureOnTheRestaurantRoleRollsBackProvisioning() = runTest {
        val code = code()
        w.broker.failing += "create_role"

        val result = provision()(ProvisionRequest(code, World.INFO, "2.0.0", "csr"))

        assertThat(result).isEqualTo(Outcome.Failure(ServerError.BrokerUnavailable("create_role")))
        assertThat(w.db.state.devices).isEmpty()
        assertThat(w.db.state.certificates).isEmpty()
    }
}
