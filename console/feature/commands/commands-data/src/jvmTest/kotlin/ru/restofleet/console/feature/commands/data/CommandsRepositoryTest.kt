package ru.restofleet.console.feature.commands.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.testing.Fixtures
import ru.restofleet.console.core.testing.MockHttp
import ru.restofleet.console.core.testing.MockHttp.json
import ru.restofleet.console.feature.commands.domain.CommandState
import ru.restofleet.console.feature.commands.domain.CommandType
import ru.restofleet.console.feature.commands.domain.Dispatch
import ru.restofleet.console.feature.commands.domain.GroupCommandRequest
import ru.restofleet.console.feature.commands.domain.GroupRole
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.rest.console.ConsolePaths

class CommandsRepositoryTest {
    private val log: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val headers: MutableList<String?> = java.util.Collections.synchronizedList(mutableListOf())
    private var confirmation: Boolean = false

    private fun repo(status: HttpStatusCode = HttpStatusCode.OK) = CommandsRepositoryImpl(
        CommandsApi(
            MockHttp.client { req ->
                log += req.method.value + " " + req.url.encodedPath + (req.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: "")
                bodies += String(req.body.toByteArray())
                headers += req.headers[ConsolePaths.CONFIRM_HEADER]
                if (status != HttpStatusCode.OK) return@client respond("", status)
                when {
                    confirmation && req.method.value == "POST" && req.headers[ConsolePaths.CONFIRM_HEADER] == null ->
                        json("""{"confirmToken":"tok-1","expiresAt":1795334520000,"summary":"Перезагрузить устройство Кухня 3"}""", HttpStatusCode.fromValue(428))
                    req.method.value == "POST" && req.url.encodedPath.startsWith("/api/v1/restaurants/") -> json(GROUP)
                    req.url.encodedPath.startsWith("/api/v1/group-commands/") -> json(GROUP)
                    req.url.encodedPath.endsWith("/commands") && req.method.value == "GET" ->
                        json("""{"items":[${Fixtures.text("rest-console-command")},${Fixtures.text("rest-console-command-failed")}]}""")
                    req.url.encodedPath.contains("/commands") -> json(Fixtures.text("rest-console-command"))
                    else -> json(Fixtures.text("rest-console-device-details"))
                }
            },
        ),
    )

    private companion object {
        const val GROUP = """{"id":"g1","restaurantId":"r1","type":"ping","roles":["hall"],"createdAt":1,"createdBy":"u","total":6,"counts":{"succeeded":4,"queued":2}}"""
    }

    @Test
    fun `device info comes from the device card`() = runTest {
        val info = (repo().device("d1") as Outcome.Success).value
        assertThat(info.mode).isEqualTo("normal")
        assertThat(info.name).isNotEmpty()
        assertThat(log.single()).isEqualTo("GET /api/v1/devices/d1")
    }

    @Test
    fun `send posts type and string params`() = runTest {
        val dispatch = (repo().send("d1", CommandType.ShowMessage, mapOf("text" to "Привет"), null) as Outcome.Success).value
        val record = (dispatch as Dispatch.Accepted).value

        assertThat(log.single()).isEqualTo("POST /api/v1/devices/d1/commands")
        assertThat(bodies.single()).contains("\"type\":\"show_message\"")
        assertThat(bodies.single()).contains("\"text\":\"Привет\"")
        assertThat(record.state).isEqualTo(CommandState.Succeeded)
        assertThat(record.deliveredAt).isEqualTo(1795334400400L)
        assertThat(record.result).containsExactly("shown", "true")
    }

    @Test
    fun `history and status are mapped`() = runTest {
        val repo = repo()
        val history = (repo.history("d1", 20) as Outcome.Success).value
        assertThat(history.map { it.state }).containsExactly(CommandState.Succeeded, CommandState.Expired).inOrder()
        assertThat(history[1].reason).isEqualTo("expired")
        assertThat(history[1].result).isEmpty()
        assertThat(log.first()).isEqualTo("GET /api/v1/devices/d1/commands?limit=20")

        assertThat((repo.status("c-0b1f6c2a") as Outcome.Success).value.type).isEqualTo("show_message")
        assertThat(log.last()).isEqualTo("GET /api/v1/commands/c-0b1f6c2a")
    }

    @Test
    fun `server errors are mapped`() = runTest {
        val conflict = repo(HttpStatusCode.Conflict).send("d1", CommandType.Ping, emptyMap(), null)
        assertThat(conflict).isEqualTo(Outcome.Failure(ConsoleError.Conflict(null)))
        assertThat(repo(HttpStatusCode.NotFound).status("x")).isEqualTo(Outcome.Failure(ConsoleError.NotFound))
    }

    @Test
    fun `a dangerous command first asks for confirmation, the retry carries the token in the header only`() = runTest {
        confirmation = true
        val repo = repo()

        val first = (repo.send("d1", CommandType.Reboot, emptyMap(), null) as Outcome.Success).value
        val confirm = (first as Dispatch.NeedsConfirmation).confirmation
        assertThat(confirm.token).isEqualTo("tok-1")
        assertThat(confirm.summary).contains("Кухня 3")

        val second = (repo.send("d1", CommandType.Reboot, emptyMap(), confirm.token) as Outcome.Success).value
        assertThat(second).isInstanceOf(Dispatch.Accepted::class.java)

        assertThat(headers).containsExactly(null, "tok-1").inOrder()
        assertThat(bodies.joinToString()).doesNotContain("tok-1")
        assertThat(log.joinToString()).doesNotContain("tok-1")
    }

    @Test
    fun `group command is posted to the restaurant and mapped`() = runTest {
        val repo = repo()

        val result = (repo.send(GroupCommandRequest("r1", CommandType.ShowMessage, mapOf("text" to "Привет"), setOf(GroupRole.Hall, GroupRole.Kitchen)), null) as Outcome.Success).value
        val group = (result as Dispatch.Accepted).value

        assertThat(log.single()).isEqualTo("POST /api/v1/restaurants/r1/commands")
        assertThat(bodies.single()).contains("\"type\":\"show_message\"")
        assertThat(bodies.single()).contains("\"roles\":[\"hall\",\"kitchen\"]")
        assertThat(group.total).isEqualTo(6)
        assertThat(group.count(CommandState.Succeeded)).isEqualTo(4)
        assertThat(group.pending).isEqualTo(2)
    }

    @Test
    fun `group command for all roles sends no roles and a dangerous one asks for confirmation`() = runTest {
        confirmation = true
        val repo = repo()

        val result = (repo.send(GroupCommandRequest("r1", CommandType.Reboot, emptyMap(), emptySet()), null) as Outcome.Success).value

        assertThat(result).isInstanceOf(Dispatch.NeedsConfirmation::class.java)
        assertThat(bodies.single()).doesNotContain("roles\":[")
    }

    @Test
    fun `group progress is read and failures are mapped`() = runTest {
        assertThat((repo().progress("g1") as Outcome.Success).value.restaurantId).isEqualTo("r1")
        assertThat(log.single()).isEqualTo("GET /api/v1/group-commands/g1")
        assertThat(repo(HttpStatusCode.Forbidden).send(GroupCommandRequest("r1", CommandType.Ping, emptyMap(), emptySet()), null))
            .isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
    }
}
