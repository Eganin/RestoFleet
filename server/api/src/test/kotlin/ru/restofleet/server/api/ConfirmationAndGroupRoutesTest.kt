package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.slot
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.domain.command.CommandStatus
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.command.GroupCommandRequest
import ru.restofleet.server.domain.command.GroupCommandView
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument

/** Подтверждение опасных команд (428 → `X-RF-Confirm`, реш. 613) и групповые команды (реш. 614) в API. */
class ConfirmationAndGroupRoutesTest {
    private val kit = ApiTestKit()
    private val group = GroupCommand(
        "g-1", RestaurantId("r-1"), "show_message", ShadowDocument.EMPTY, setOf(DeviceRole.KITCHEN), "support", 5,
    )

    @Test
    fun `dangerous command without the header is 428 with a token and the header reaches the use case`() = kit.run {
        coEvery { kit.commands.send(any(), any(), null) } returns
            Outcome.Failure(ServerError.ConfirmationRequired("tok-1", 99, "reboot: device:d-1"))
        coEvery { kit.commands.send(any(), any(), "tok-1") } returns Outcome.Success(Samples.command)
        coEvery { kit.commands.send(any(), any(), "tok-old") } returns
            Outcome.Failure(ServerError.ConfirmationInvalid("used"))
        val admin = kit.token()

        val first = client.post("/api/v1/devices/d-1/commands") { bearer(admin); json("""{"type":"reboot"}""") }
        val second = client.post("/api/v1/devices/d-1/commands") {
            bearer(admin)
            header("X-RF-Confirm", "tok-1")
            json("""{"type":"reboot"}""")
        }
        val replay = client.post("/api/v1/devices/d-1/commands") {
            bearer(admin)
            header("X-RF-Confirm", "tok-old")
            json("""{"type":"reboot"}""")
        }

        assertThat(first.status).isEqualTo(HttpStatusCode.PreconditionRequired)
        assertThat(first.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
        assertThat(first.json()["confirmToken"]!!.jsonPrimitive.content).isEqualTo("tok-1")
        assertThat(second.status).isEqualTo(HttpStatusCode.Created)
        assertThat(replay.status).isEqualTo(HttpStatusCode.PreconditionFailed)
        assertThat(replay.json()["reason"]!!.jsonPrimitive.content).isEqualTo("used")
    }

    @Test
    fun `group command maps roles, reports progress and support cannot send a dangerous one`() = kit.run {
        val request = slot<GroupCommandRequest>()
        coEvery { kit.commands.sendGroup(capture(request), any(), null) } returns
            Outcome.Success(GroupCommandView(group, 2, mapOf(CommandStatus.QUEUED to 2)))
        coEvery { kit.commands.getGroup("g-1") } returns
            Outcome.Success(
                GroupCommandView(group, 2, mapOf(CommandStatus.SUCCEEDED to 1, CommandStatus.DELIVERED to 1)),
            )
        val support = kit.token(kit.support)

        val sent = client.post("/api/v1/restaurants/r-1/commands") {
            bearer(support)
            json("""{"type":"show_message","params":{"text":"Обед"},"roles":["kitchen"]}""")
        }
        val progress = client.get("/api/v1/group-commands/g-1") { bearer(support) }.json()
        val unknownRole = client.post("/api/v1/restaurants/r-1/commands") {
            bearer(support)
            json("""{"type":"ping","roles":["chef"]}""")
        }
        val dangerous = client.post("/api/v1/restaurants/r-1/commands") {
            bearer(support)
            json("""{"type":"reboot"}""")
        }

        assertThat(sent.status).isEqualTo(HttpStatusCode.Created)
        assertThat(sent.headers[HttpHeaders.Location]).isEqualTo("/api/v1/group-commands/g-1")
        assertThat(request.captured.roles).containsExactly(DeviceRole.KITCHEN)
        assertThat(request.captured.restaurantId).isEqualTo(RestaurantId("r-1"))
        assertThat(progress["total"]!!.jsonPrimitive.content).isEqualTo("2")
        assertThat(progress["counts"].toString()).contains("\"succeeded\":1")
        assertThat(unknownRole.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(dangerous.status).isEqualTo(HttpStatusCode.Forbidden)
    }
}
