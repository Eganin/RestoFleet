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

class GroupCommandsTest {
    private fun group(total: Int = 6, counts: Map<String, Int> = emptyMap()) =
        GroupCommand("g1", "r1", "ping", emptyList(), 0L, total, counts)

    private class Repo : GroupCommandsRepository {
        val requests = mutableListOf<Pair<GroupCommandRequest, String?>>()
        var result: Outcome<Dispatch<GroupCommand>, ConsoleError>? = null
        val progress = ArrayDeque<Outcome<GroupCommand, ConsoleError>>()
        var calls = 0

        override suspend fun send(request: GroupCommandRequest, confirmToken: String?): Outcome<Dispatch<GroupCommand>, ConsoleError> {
            requests += request to confirmToken
            return result ?: Outcome.Success(Dispatch.Accepted(GroupCommand("g1", request.restaurantId, request.type.wire, emptyList(), 0L, 3, emptyMap())))
        }

        override suspend fun progress(id: String): Outcome<GroupCommand, ConsoleError> {
            calls++
            return progress.removeFirstOrNull() ?: Outcome.Failure(ConsoleError.Network)
        }
    }

    @Test
    fun `counts, pending and finished`() {
        val running = group(6, mapOf("succeeded" to 2, "queued" to 3, "delivered" to 1))
        assertThat(running.count(CommandState.Succeeded)).isEqualTo(2)
        assertThat(running.count(CommandState.Failed)).isEqualTo(0)
        assertThat(running.pending).isEqualTo(4)
        assertThat(running.finished).isFalse()
        assertThat(group(6, mapOf("succeeded" to 5, "failed" to 1)).finished).isTrue()
        assertThat(group(0).finished).isTrue()
    }

    @Test
    fun `send validates type and params, sends only known params and passes roles and token`() = runTest {
        val repo = Repo()
        val send = SendGroupCommand(repo)

        assertThat(send("r1", CommandType.InstallUpdate, emptyMap(), emptySet()))
            .isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("type", "unsupported")))
        assertThat(send("r1", CommandType.ShowMessage, mapOf("text" to " "), emptySet()))
            .isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("text", "empty")))
        assertThat(repo.requests).isEmpty()

        send("r1", CommandType.ShowMessage, mapOf("text" to " Привет ", "x" to "1"), setOf(GroupRole.Hall), "tok")

        val (request, token) = repo.requests.single()
        assertThat(request).isEqualTo(GroupCommandRequest("r1", CommandType.ShowMessage, mapOf("text" to "Привет"), setOf(GroupRole.Hall)))
        assertThat(token).isEqualTo("tok")
    }

    @Test
    fun `group types are the ones the console can parametrise`() {
        assertThat(GROUP_COMMAND_TYPES).containsExactly(
            CommandType.Ping, CommandType.ShowMessage, CommandType.CollectDiagnostics, CommandType.LaunchApp,
            CommandType.Reboot, CommandType.UnlockTask,
        )
    }

    private fun TestScope.clock() = Clock { currentTime }

    @Test
    fun `progress is polled every 2 seconds until nothing is pending`() = runTest {
        val repo = Repo().apply {
            progress += Outcome.Success(group(3, mapOf("queued" to 3)))
            progress += Outcome.Success(group(3, mapOf("delivered" to 1, "succeeded" to 2)))
            progress += Outcome.Success(group(3, mapOf("succeeded" to 3)))
        }

        TrackGroupCommand(repo, clock())("g1").test {
            assertThat(awaitItem().pending).isEqualTo(3)
            assertThat(awaitItem().pending).isEqualTo(1)
            assertThat(awaitItem().finished).isTrue()
            awaitComplete()
        }
        assertThat(currentTime).isEqualTo(2 * TrackGroupCommand.INTERVAL_MS)
    }

    @Test
    fun `progress gives up after 60 seconds and survives failed polls`() = runTest {
        val repo = Repo()

        TrackGroupCommand(repo, clock())("g1").test { awaitComplete() }

        assertThat(currentTime).isAtLeast(TrackGroupCommand.TIMEOUT_MS)
        assertThat(repo.calls).isEqualTo(31)
    }
}
