package ru.restofleet.server.domain.audit

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.alert.Alert
import ru.restofleet.server.domain.alert.AlertState
import ru.restofleet.server.domain.alert.AlertSubject
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.alert.usecase.AcknowledgeAlert
import ru.restofleet.server.domain.alert.usecase.ResolveAlert
import ru.restofleet.server.domain.audit.usecase.ListAudit
import ru.restofleet.server.domain.auth.usecase.Login
import ru.restofleet.server.domain.auth.usecase.Logout
import ru.restofleet.server.domain.auth.usecase.UpsertUser
import ru.restofleet.server.domain.command.CommandRequest
import ru.restofleet.server.domain.command.usecase.SendCommand
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TimeRange
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.device.usecase.DecommissionDevice
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.fake.World.Companion.deviceId
import ru.restofleet.server.domain.provisioning.IssueTokensRequest
import ru.restofleet.server.domain.provisioning.usecase.IssueProvisioningTokens
import ru.restofleet.server.domain.restaurant.RestaurantDraft
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantPatch
import ru.restofleet.server.domain.restaurant.usecase.CreateRestaurant
import ru.restofleet.server.domain.restaurant.usecase.UpdateRestaurant
import ru.restofleet.server.domain.shadow.usecase.UpdateDesired
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowValue

/** Аудит (реш. 615): каждое изменяющее действие → запись с полями; откат изменения откатывает запись; секретов нет. */
class AuditTrailTest {
    private val w = World()
    private val admin = AuditActor("u-1", "admin", "admin")

    private val create = CreateRestaurant(w.restaurants, w.audit, w.tx, w.ids, w.clock)
    private val update = UpdateRestaurant(w.restaurants, w.audit, w.tx, w.clock, w.recompute, w.jobs)
    private val desired =
        UpdateDesired(w.devices, w.shadows, w.publisher, w.audit, w.tx, w.clock, w.profiles, w.resolver, w.bus)
    private val send = SendCommand(w.devices, w.commands, w.publisher, w.audit, w.confirmations, w.tx, w.ids, w.clock)
    private val ack = AcknowledgeAlert(w.alerts, w.tx, w.bus, w.clock, w.audit)
    private val resolve = ResolveAlert(w.alerts, w.tx, w.bus, w.clock, w.audit)
    private val issue = IssueProvisioningTokens(
        w.tokens, w.restaurants, w.secrets, w.digest, w.provisioningSettings, w.tx, w.ids, w.clock, w.audit,
    )
    private val decommission = DecommissionDevice(
        w.devices, w.credentials, w.sessions, w.commands, w.alerts, w.conditions, w.broker, w.publisher, w.cache,
        w.tx, w.clock, w.audit, w.certificates,
    )
    private val upsertUser = UpsertUser(
        w.users, w.userRestaurants, w.restaurants, w.refreshTokens, w.hasher, w.audit, w.tx, w.ids, w.clock,
    )
    private val login = Login(w.users, w.sessionIssuer, w.hasher, w.tx, w.clock, w.audit)
    private val logout = Logout(w.refreshTokens, w.digest, w.tx, w.clock, w.bus, w.users, w.audit)
    private val list = ListAudit(w.auditLog, w.tx)

    private fun alert(id: String, rule: RuleId) =
        Alert(id, AlertSubject(rule, deviceId("d-1")), RestaurantId("r-1"), AlertState.OPEN, 1)

    private fun last(): AuditRecord = w.db.state.audit.last()

    private data class Row(val name: String, val action: String, val objectType: String, val run: suspend () -> Unit)

    @Test
    fun everyMutatingUseCaseWritesARecordWithActorAndObject() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1")
        w.device("d-2", restaurantId = "r-1")
        w.shadow("d-1")
        w.seed {
            it.copy(
                alerts = mapOf(
                    "a-1" to alert("a-1", RuleId.R01),
                    "a-2" to alert("a-2", RuleId.R02),
                ),
            )
        }
        val rows = listOf(
            Row("create restaurant", AuditActions.RESTAURANT_CREATE, AuditObjects.RESTAURANT) {
                create(RestaurantDraft("NEW-1", "Новый", "Москва", "", "Europe/Moscow"), admin)
            },
            Row("update restaurant", AuditActions.RESTAURANT_UPDATE, AuditObjects.RESTAURANT) {
                update(RestaurantId("r-1"), RestaurantPatch(name = "Другое имя"), admin)
            },
            Row("desired", AuditActions.SHADOW_UPDATE, AuditObjects.DEVICE) {
                val interval = ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(77)))
                desired(deviceId("d-1"), ShadowDocument(mapOf("telemetry" to interval)), admin)
            },
            Row("command", AuditActions.COMMAND_SEND, AuditObjects.COMMAND) {
                send(CommandRequest(deviceId("d-1"), "ping"), admin)
            },
            Row("alert ack", AuditActions.ALERT_ACKNOWLEDGE, AuditObjects.ALERT) { ack("a-1", "admin", null, admin) },
            Row("alert resolve", AuditActions.ALERT_RESOLVE, AuditObjects.ALERT) {
                resolve("a-2", "admin", "заменили кабель", admin)
            },
            Row("provisioning", AuditActions.PROVISIONING_ISSUE, AuditObjects.PROVISIONING_TOKEN) {
                issue(IssueTokensRequest(RestaurantId("r-1"), DeviceRole.KITCHEN), admin)
            },
            Row("decommission", AuditActions.DEVICE_DECOMMISSION, AuditObjects.DEVICE) {
                decommission(deviceId("d-2"), admin)
            },
        )
        rows.forEach { row ->
            val before = w.db.state.audit.size
            row.run()
            assertWithMessage(row.name).that(w.db.state.audit.size).isEqualTo(before + 1)
            assertWithMessage(row.name).that(last().action).isEqualTo(row.action)
            assertWithMessage(row.name).that(last().objectType).isEqualTo(row.objectType)
            assertWithMessage(row.name).that(last().actor).isEqualTo(admin)
            assertWithMessage(row.name).that(last().objectId).isNotNull()
        }
    }

    @Test
    fun restaurantUpdateStoresTheFieldDiff() = runTest {
        w.restaurant("r-1", code = "MSK-001")

        update(RestaurantId("r-1"), RestaurantPatch(name = "Новое", city = "Москва"), admin)

        val details = last().details.fields
        assertThat(details.keys).containsExactly("name")
        assertThat(details["name"]).isEqualTo(
            ShadowValue.Obj(mapOf("from" to ShadowValue.Str("Ресторан MSK-001"), "to" to ShadowValue.Str("Новое"))),
        )
    }

    @Test
    fun failedChangeLeavesNoRecordAndNoChangeIsNotAudited() = runTest {
        w.restaurant("r-1", code = "MSK-001")
        w.restaurant("r-2", code = "MSK-002")

        create(RestaurantDraft("MSK-001", "Дубль", "Москва", "", "Europe/Moscow"), admin)
        update(RestaurantId("r-2"), RestaurantPatch(timezone = "Mars/Olympus"), admin)
        update(RestaurantId("r-2"), RestaurantPatch(name = "Ресторан MSK-002"), admin)
        send(CommandRequest(deviceId("d-9"), "ping"), admin)

        assertThat(w.db.state.audit).isEmpty()
    }

    @Test
    fun loginSuccessFailureAndLogoutAreAuditedWithoutSecrets() = runTest {
        upsertUser("support", "support-password-1")
        val tokens = (login("support", "support-password-1") as Outcome.Success).value
        login("support", "wrong-password-xyz")
        login("ghost", "ghost-password-1")
        logout(tokens.refreshToken)
        w.restaurant("r-1")
        val request = IssueTokensRequest(RestaurantId("r-1"), DeviceRole.KITCHEN, count = 2)
        val codes = (issue(request, admin) as Outcome.Success).value.map { it.code }

        assertThat(w.db.state.audit.map { it.action }).containsExactly(
            AuditActions.USER_UPSERT, AuditActions.LOGIN, AuditActions.LOGIN_FAILED, AuditActions.LOGIN_FAILED,
            AuditActions.LOGOUT, AuditActions.PROVISIONING_ISSUE,
        ).inOrder()
        assertThat(w.db.state.audit[3].actor).isEqualTo(AuditActor(null, "ghost", ""))
        val dump = w.db.state.audit.joinToString()
        listOf("support-password-1", "wrong-password-xyz", "ghost-password-1", tokens.refreshToken, tokens.accessToken)
            .plus(codes)
            .forEach { secret -> assertWithMessage("secret in audit").that(dump).doesNotContain(secret) }
    }

    @Test
    fun listFiltersNewestFirst() = runTest {
        w.restaurant("r-1", code = "MSK-001")
        update(RestaurantId("r-1"), RestaurantPatch(name = "Один"), admin)
        w.clock.now += 10
        update(RestaurantId("r-1"), RestaurantPatch(name = "Два"), AuditActor("u-2", "support", "support"))

        val all = list(AuditFilter())
        val bySupport = list(AuditFilter(login = "support"))
        val window = list(AuditFilter(range = TimeRange(from = w.clock.now)), PageRequest.of(limit = 1))

        assertThat(all.map { it.actor.login }).containsExactly("support", "admin").inOrder()
        assertThat(bySupport).hasSize(1)
        assertThat(window.single().actor.login).isEqualTo("support")
        assertThat(list(AuditFilter(objectType = AuditObjects.DEVICE))).isEmpty()
    }

    @Test
    fun actionAndObjectCodesAreStable() {
        assertThat(AuditActions.ALL).containsNoDuplicates()
        assertThat(AuditObjects.ALL).containsNoDuplicates()
        assertThat(AuditActor.ofLogin("x")).isEqualTo(AuditActor(null, "x", ""))
        assertThat(DeviceStatus.DECOMMISSIONED.code).isEqualTo("decommissioned")
    }
}
