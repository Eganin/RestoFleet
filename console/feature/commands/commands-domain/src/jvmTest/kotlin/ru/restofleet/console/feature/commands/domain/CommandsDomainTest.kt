package ru.restofleet.console.feature.commands.domain

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

class CommandsDomainTest {
    private fun record(id: String = "c1", state: CommandState = CommandState.Queued) =
        CommandRecord(id, "ping", state, 0L, null, null, null, emptyMap())

    private class Repo : CommandsRepository {
        var device: Outcome<DeviceInfo, ConsoleError> = Outcome.Success(DeviceInfo("normal", "Кухня 3"))
        var history: Outcome<List<CommandRecord>, ConsoleError> = Outcome.Success(emptyList())
        val sent = mutableListOf<Triple<String, CommandType, Map<String, String>>>()
        val tokens = mutableListOf<String?>()
        var dispatch: Dispatch<CommandRecord>? = null
        val statuses = ArrayDeque<Outcome<CommandRecord, ConsoleError>>()
        var statusCalls = 0
        override suspend fun device(deviceId: String) = device
        override suspend fun send(
            deviceId: String,
            type: CommandType,
            params: Map<String, String>,
            confirmToken: String?,
        ): Outcome<Dispatch<CommandRecord>, ConsoleError> {
            sent += Triple(deviceId, type, params)
            tokens += confirmToken
            return Outcome.Success(
                dispatch ?: Dispatch.Accepted(CommandRecord("c1", type.wire, CommandState.Queued, 0L, null, null, null, emptyMap())),
            )
        }
        override suspend fun history(deviceId: String, limit: Int) = history
        override suspend fun status(cmdId: String): Outcome<CommandRecord, ConsoleError> {
            statusCalls++
            return statuses.removeFirstOrNull() ?: Outcome.Failure(ConsoleError.Network)
        }
    }

    @Test
    fun `availability table by mode`() {
        val available = AvailableCommands()
        fun disabled(mode: String?) = available(mode).associate { it.type to it.disabled }

        val normal = disabled("normal")
        assertThat(normal[CommandType.Ping]).isNull()
        assertThat(normal[CommandType.ShowMessage]).isNull()
        assertThat(normal[CommandType.CollectDiagnostics]).isNull()
        assertThat(normal[CommandType.LaunchApp]).isNull()
        assertThat(normal[CommandType.Reboot]).isEqualTo(Disabled.NeedsDeviceOwner)
        assertThat(normal[CommandType.LockTask]).isEqualTo(Disabled.NeedsDeviceOwner)
        assertThat(normal[CommandType.UnlockTask]).isEqualTo(Disabled.NeedsDeviceOwner)
        assertThat(disabled(null)[CommandType.Reboot]).isEqualTo(Disabled.NeedsDeviceOwner)

        val owner = disabled("device_owner")
        assertThat(owner[CommandType.Reboot]).isNull()
        assertThat(owner[CommandType.UnlockTask]).isNull()
        assertThat(owner[CommandType.LockTask]).isEqualTo(Disabled.NotInThisStage)
        assertThat(owner[CommandType.InstallUpdate]).isEqualTo(Disabled.NotInThisStage)
        assertThat(available("normal").first { it.type == CommandType.Reboot }.enabled).isFalse()
        assertThat(available("normal").first { it.type == CommandType.Ping }.enabled).isTrue()
    }

    @Test
    fun `wire names round trip and unknown status is not final`() {
        CommandType.entries.forEach { assertThat(CommandType.fromWire(it.wire)).isEqualTo(it) }
        assertThat(CommandType.fromWire("nope")).isNull()
        assertThat(CommandState.fromWire("succeeded").final).isTrue()
        assertThat(CommandState.fromWire("expired").final).isTrue()
        assertThat(CommandState.fromWire("delivered").final).isFalse()
        assertThat(CommandState.fromWire("???")).isEqualTo(CommandState.Queued)
    }

    @Test
    fun `overview combines mode, specs and history and stops at the first failure`() = runTest {
        val repo = Repo().apply { history = Outcome.Success(listOf(record())) }
        val ok = (LoadCommandsOverview(repo, AvailableCommands())("d") as Outcome.Success).value
        assertThat(ok.device).isEqualTo(DeviceInfo("normal", "Кухня 3"))
        assertThat(ok.history).hasSize(1)
        assertThat(ok.specs).hasSize(CommandType.entries.size)

        repo.device = Outcome.Failure(ConsoleError.NotFound)
        assertThat(LoadCommandsOverview(repo, AvailableCommands())("d")).isEqualTo(Outcome.Failure(ConsoleError.NotFound))
        repo.device = Outcome.Success(DeviceInfo(null, "x"))
        repo.history = Outcome.Failure(ConsoleError.Network)
        assertThat(LoadCommandsOverview(repo, AvailableCommands())("d")).isEqualTo(Outcome.Failure(ConsoleError.Network))
        assertThat(RefreshHistory(repo)("d")).isEqualTo(Outcome.Failure(ConsoleError.Network))
    }

    @Test
    fun `send validates required params, trims, drops empty and unknown ones`() = runTest {
        val repo = Repo()
        val send = SendCommand(repo)

        assertThat(send("d", CommandType.ShowMessage, emptyMap()))
            .isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("text", "empty")))
        assertThat(send("d", CommandType.ShowMessage, mapOf("text" to "   ")))
            .isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("text", "empty")))
        assertThat(repo.sent).isEmpty()

        send("d", CommandType.ShowMessage, mapOf("text" to "  Привет ", "extra" to "x"))
        send("d", CommandType.Ping, mapOf("junk" to "1"))

        assertThat(repo.sent.map { it.third }).containsExactly(mapOf("text" to "Привет"), emptyMap<String, String>()).inOrder()
    }

    private fun TestScope.clock() = Clock { currentTime }

    @Test
    fun `tracking polls every 2 seconds until a final state`() = runTest {
        val repo = Repo().apply {
            statuses += Outcome.Success(record(state = CommandState.Queued))
            statuses += Outcome.Success(record(state = CommandState.Delivered))
            statuses += Outcome.Success(record(state = CommandState.Succeeded))
        }

        TrackCommand(repo, clock())("c1").test {
            assertThat(awaitItem().state).isEqualTo(CommandState.Queued)
            assertThat(awaitItem().state).isEqualTo(CommandState.Delivered)
            assertThat(awaitItem().state).isEqualTo(CommandState.Succeeded)
            awaitComplete()
        }
        assertThat(currentTime).isEqualTo(2 * TrackCommand.INTERVAL_MS)
        assertThat(repo.statusCalls).isEqualTo(3)
    }

    @Test
    fun `tracking gives up after 60 seconds and survives failed polls`() = runTest {
        val repo = Repo()

        TrackCommand(repo, clock())("c1").test { awaitComplete() }

        assertThat(currentTime).isAtLeast(TrackCommand.TIMEOUT_MS)
        assertThat(repo.statusCalls).isEqualTo(31)
    }

    @Test
    fun `rights table - dangerous commands need their own right`() {
        val available = AvailableCommands()
        val specs = available("device_owner")
        fun denied(canSend: Boolean, canDangerous: Boolean) =
            available.withRights(specs, canSend, canDangerous).associate { it.type to it.disabled }

        val admin = denied(canSend = true, canDangerous = true)
        assertThat(admin[CommandType.Reboot]).isNull()
        assertThat(admin[CommandType.UnlockTask]).isNull()

        val support = denied(canSend = true, canDangerous = false)
        assertThat(support[CommandType.Ping]).isNull()
        assertThat(support[CommandType.Reboot]).isEqualTo(Disabled.AdminOnly)
        assertThat(support[CommandType.UnlockTask]).isEqualTo(Disabled.AdminOnly)
        // Причина «нужен Device Owner» важнее прав: её нельзя исправить повышением роли
        assertThat(available.withRights(available("normal"), true, false).first { it.type == CommandType.Reboot }.disabled)
            .isEqualTo(Disabled.NeedsDeviceOwner)

        val observer = denied(canSend = false, canDangerous = false)
        assertThat(observer[CommandType.Ping]).isEqualTo(Disabled.NoRights)
        assertThat(observer[CommandType.Reboot]).isEqualTo(Disabled.NoRights)
    }

    @Test
    fun `dangerous commands are exactly the server list`() {
        assertThat(CommandType.entries.filter { it.dangerous }.map { it.wire })
            .containsExactly("reboot", "lock_task", "unlock_task", "install_update")
    }

    @Test
    fun `send passes the confirm token and the server request for confirmation`() = runTest {
        val repo = Repo()
        val confirmation = Confirmation("tk-9f2", "Перезагрузить устройство Кухня 3", 120_000L)
        repo.dispatch = Dispatch.NeedsConfirmation(confirmation)

        val first = SendCommand(repo)("d", CommandType.Reboot, emptyMap())
        assertThat((first as Outcome.Success).value).isEqualTo(Dispatch.NeedsConfirmation(confirmation))

        SendCommand(repo)("d", CommandType.Reboot, emptyMap(), confirmToken = "tk-9f2")
        assertThat(repo.tokens).containsExactly(null, "tk-9f2").inOrder()
        assertThat(confirmation.toString()).doesNotContain("tk-9f2")
    }

    @Test
    fun `confirmation by name ignores case and edge blanks and never matches an empty name`() {
        assertThat(confirmationMatches("кухня 3", "Кухня 3")).isTrue()
        assertThat(confirmationMatches("  Кухня 3 ", "Кухня 3")).isTrue()
        assertThat(confirmationMatches("Кухня", "Кухня 3")).isFalse()
        assertThat(confirmationMatches("", "")).isFalse()
        assertThat(confirmationMatches("x", "  ")).isFalse()
    }
}
