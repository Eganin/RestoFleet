package ru.restofleet.server.domain.command

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.command.usecase.GetGroupCommand
import ru.restofleet.server.domain.command.usecase.SendCommand
import ru.restofleet.server.domain.command.usecase.SendGroupCommand
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.fake.World.Companion.deviceId
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowValue

/** Подтверждение опасных команд (реш. 613) и групповые команды (реш. 614). */
class DangerousAndGroupCommandsTest {
    private val w = World()
    private val admin = AuditActor("u-1", "admin", "admin")
    private val other = AuditActor("u-2", "admin2", "admin")
    private val send = SendCommand(w.devices, w.commands, w.publisher, w.audit, w.confirmations, w.tx, w.ids, w.clock)
    private val sendGroup = SendGroupCommand(
        w.restaurants, w.devices, w.commands, w.groups, w.publisher, w.confirmations, w.audit, w.tx, w.ids, w.clock,
    )
    private val getGroup = GetGroupCommand(w.groups, w.commands, w.tx)

    private fun reboot(device: String = "d-1", params: ShadowDocument = ShadowDocument.EMPTY) =
        CommandRequest(deviceId(device), "reboot", params)

    private suspend fun tokenFor(request: CommandRequest, actor: AuditActor = admin): String {
        val asked = send(request, actor) as Outcome.Failure
        return (asked.error as ServerError.ConfirmationRequired).token
    }

    @Test
    fun dangerousCommandNeedsTwoStepsAndTheTokenIsOneTime() = runTest {
        w.device("d-1")
        val first = send(reboot(), admin)
        val token = ((first as Outcome.Failure).error as ServerError.ConfirmationRequired).token

        assertThat(w.db.state.commands).isEmpty()
        assertThat(w.db.state.confirmations.values.single().tokenHash).isEqualTo("sha($token)")
        assertThat(w.db.state.confirmations.values.single().expiresAt).isEqualTo(w.clock.now + 120_000)
        val sent = send(reboot(), admin, token)
        assertThat(sent).isInstanceOf(Outcome.Success::class.java)
        assertThat(w.publisher.commands.single().type).isEqualTo("reboot")
        assertThat(send(reboot(), admin, token)).isEqualTo(Outcome.Failure(ServerError.ConfirmationInvalid("used")))
        assertThat(w.db.state.audit.map { it.action })
            .containsExactly(AuditActions.COMMAND_CONFIRM_REQUEST, AuditActions.COMMAND_SEND).inOrder()
        assertThat(first.toString()).doesNotContain(token)
    }

    private data class Case(
        val name: String,
        val reason: String,
        val act: suspend (String) -> Outcome<Command, ServerError>,
    )

    @Test
    fun tokenIsBoundToUserTargetAndParamsAndExpires() = runTest {
        w.device("d-1")
        w.device("d-2")
        val cases = listOf(
            Case("other user", "mismatch") { send(reboot(), other, it) },
            Case("other device", "mismatch") { send(reboot("d-2"), admin, it) },
            Case("other params", "mismatch") {
                send(reboot(params = ShadowDocument(mapOf("x" to ShadowValue.Num(1)))), admin, it)
            },
            Case("other type", "mismatch") { send(CommandRequest(deviceId("d-1"), "lock_task"), admin, it) },
            Case("unknown token", "unknown") { send(reboot(), admin, "forged-$it") },
            Case("expired", "expired") {
                w.clock.now += 120_000
                send(reboot(), admin, it)
            },
        )
        cases.forEach { case ->
            val token = tokenFor(reboot())
            assertWithMessage(case.name).that(case.act(token))
                .isEqualTo(Outcome.Failure(ServerError.ConfirmationInvalid(case.reason)))
        }
        assertThat(w.db.state.commands).isEmpty()
    }

    @Test
    fun safeCommandDoesNotNeedConfirmationAndMissingDeviceIsNotFoundBeforeAToken() = runTest {
        w.device("d-1")

        assertThat(send(CommandRequest(deviceId("d-1"), "ping"), admin)).isInstanceOf(Outcome.Success::class.java)
        assertThat(send(reboot("d-9"), admin)).isEqualTo(Outcome.Failure(ServerError.NotFound("device", "d-9")))
        assertThat(w.db.state.confirmations).isEmpty()
        val params = ShadowValue.Obj(mapOf("b" to ShadowValue.Num(1), "a" to ShadowValue.Str("x")))
        assertThat(CommandConfirmations.canonical(params))
            .isEqualTo("""{"a":"x","b":1.0}""")
    }

    @Test
    fun groupCommandCreatesARowPerMatchingDeviceAndPublishesOnce() = runTest {
        w.restaurant("r-1")
        w.restaurant("r-2")
        w.device("d-1", restaurantId = "r-1")
        w.device("d-2", restaurantId = "r-1")
        w.device("d-3", restaurantId = "r-2")
        w.device("d-4", restaurantId = "r-1", status = DeviceStatus.DECOMMISSIONED)
        w.seed { s ->
            val hall = s.devices.getValue(deviceId("d-2")).copy(role = DeviceRole.HALL)
            s.copy(devices = s.devices + (hall.id to hall))
        }

        val all = sendGroup(GroupCommandRequest(RestaurantId("r-1"), "ping"), admin) as Outcome.Success
        val kitchen = sendGroup(
            GroupCommandRequest(RestaurantId("r-1"), "show_message", roles = setOf(DeviceRole.KITCHEN)), admin,
        ) as Outcome.Success

        assertThat(all.value.total).isEqualTo(2)
        assertThat(kitchen.value.total).isEqualTo(1)
        val rows = w.db.state.commands.values.filter { it.groupId == all.value.group.id }
        assertThat(rows.map { it.cmdId }).containsExactly("${all.value.group.id}:d-1", "${all.value.group.id}:d-2")
        assertThat(w.publisher.groups.map { it.first.id }).containsExactly(all.value.group.id, kitchen.value.group.id)
        assertThat(w.db.state.audit.last().action).isEqualTo(AuditActions.GROUP_COMMAND_SEND)
        val progress = getGroup(all.value.group.id) as Outcome.Success
        assertThat(progress.value.counts).containsExactly(CommandStatus.QUEUED, 2)
        assertThat(getGroup("g-none")).isEqualTo(Outcome.Failure(ServerError.NotFound("group_command", "g-none")))
    }

    @Test
    fun groupConfirmationIsBoundToRolesAndTtlAndTheSummaryNamesThemWithTheRecipientCount() = runTest {
        // RV-4 (реш. 766): подтверждённый reboot кухни нельзя отправить всему ресторану или с другим сроком
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1")
        w.device("d-2", restaurantId = "r-1")
        w.seed { s ->
            val hall = s.devices.getValue(deviceId("d-2")).copy(role = DeviceRole.HALL)
            s.copy(devices = s.devices + (hall.id to hall))
        }
        val kitchen = GroupCommandRequest(RestaurantId("r-1"), "reboot", roles = setOf(DeviceRole.KITCHEN))
        fun tokenOf(asked: Outcome<*, ServerError>) =
            ((asked as Outcome.Failure).error as ServerError.ConfirmationRequired)

        val cases = listOf(
            "all roles" to kitchen.copy(roles = emptySet()),
            "other roles" to kitchen.copy(roles = setOf(DeviceRole.HALL)),
            "other ttl" to kitchen.copy(ttlSec = kitchen.ttlSec + 60),
        )
        cases.forEach { (name, changed) ->
            val token = tokenOf(sendGroup(kitchen, admin)).token
            assertWithMessage(name).that(sendGroup(changed, admin, token))
                .isEqualTo(Outcome.Failure(ServerError.ConfirmationInvalid("mismatch")))
        }
        val asked = tokenOf(sendGroup(kitchen, admin))
        assertThat(asked.summary).contains("kitchen")
        assertThat(asked.summary).contains("1 устр.")
        assertThat(sendGroup(kitchen, admin, asked.token)).isInstanceOf(Outcome.Success::class.java)
    }

    @Test
    fun dangerousGroupCommandNeedsConfirmationAndBrokerFailureFailsTheRows() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1")
        val request = GroupCommandRequest(RestaurantId("r-1"), "reboot")

        val asked = sendGroup(request, admin) as Outcome.Failure
        val token = (asked.error as ServerError.ConfirmationRequired).token
        w.publisher.fail = true
        val sent = sendGroup(request, admin, token)

        assertThat(sent).isEqualTo(Outcome.Failure(ServerError.BrokerUnavailable("publish")))
        assertThat(w.db.state.commands.values.single().status).isEqualTo(CommandStatus.FAILED)
        assertThat(w.db.state.commands.values.single().reason).isEqualTo(CommandReasons.BROKER_UNAVAILABLE)
        assertThat(sendGroup(GroupCommandRequest(RestaurantId("r-9"), "ping"), admin))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("restaurant", "r-9")))
        assertThat(sendGroup(GroupCommandRequest(RestaurantId("r-1"), "Bad Type"), admin))
            .isEqualTo(Outcome.Failure(ServerError.Validation("type", "invalid")))
    }
}
