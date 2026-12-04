package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.alert.Alert
import ru.restofleet.server.domain.alert.AlertState
import ru.restofleet.server.domain.alert.AlertSubject
import ru.restofleet.server.domain.alert.AlertView
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.protocol.rest.console.ws.WsServerMessage

/** WebSocket наблюдателя (реш. 612) и закрытие при отзыве сессий (RV-15, реш. 643) — на уровне хаба. */
class RealtimeScopeTest {
    private val kit = ApiTestKit()
    private val own = RestaurantId("r-own")
    private val foreign = RestaurantId("r-foreign")

    private fun alertIn(restaurant: RestaurantId, id: String) = AlertView(
        Alert(id, AlertSubject(RuleId.R03, Samples.deviceId), restaurant, AlertState.OPEN, 1),
        "Кухня", "MSK", "Ресторан",
    )

    @Test
    fun `observer receives only events of its restaurants while admin receives all`() = runBlocking {
        val job = launch(start = CoroutineStart.UNDISPATCHED) { kit.hub.start(this).join() }
        val observer = checkNotNull(kit.hub.register("observer", "u-3", RestaurantScope.Only(setOf(own))))
        val admin = checkNotNull(kit.hub.register("admin", "u-1"))
        delay(SETTLE)

        kit.bus.publish(RealtimeEvent.AlertChanged(alertIn(foreign, "a-foreign")))
        kit.bus.publish(RealtimeEvent.AlertChanged(alertIn(own, "a-own")))
        kit.bus.publish(RealtimeEvent.DeviceStatusChanged(Samples.deviceId, foreign, DeviceStatus.ONLINE, 1, null))

        val adminSeen = withTimeout(TIMEOUT) { List(3) { admin.queue.receive() } }
        val observerSeen = withTimeout(TIMEOUT) { observer.queue.receive() }
        delay(SETTLE)

        assertThat(adminSeen).hasSize(3)
        assertThat((observerSeen as WsServerMessage.Alert).data.id).isEqualTo("a-own")
        assertThat(observer.queue.tryReceive().getOrNull()).isNull()
        job.cancel()
    }

    @Test
    fun `revoked sessions close only the connections of that user`() = runBlocking {
        val job = launch(start = CoroutineStart.UNDISPATCHED) { kit.hub.start(this).join() }
        val revoked = checkNotNull(kit.hub.register("support", "u-2"))
        val other = checkNotNull(kit.hub.register("admin", "u-1"))
        delay(SETTLE)

        kit.bus.publish(RealtimeEvent.SessionsRevoked("u-2"))
        withTimeout(TIMEOUT) { while (!revoked.revoked) delay(POLL) }

        assertThat(revoked.queue.isClosedForSend).isTrue()
        assertThat(other.revoked).isFalse()
        assertThat(other.queue.isClosedForSend).isFalse()
        job.cancel()
    }

    private companion object {
        const val TIMEOUT = 5_000L
        const val SETTLE = 100L
        const val POLL = 10L
    }
}
