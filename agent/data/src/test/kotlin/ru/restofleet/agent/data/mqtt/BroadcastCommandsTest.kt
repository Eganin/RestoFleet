package ru.restofleet.agent.data.mqtt

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.tls.HeldCertificate
import org.junit.Test
import ru.restofleet.agent.domain.command.Command
import ru.restofleet.agent.domain.command.Level
import ru.restofleet.agent.domain.model.DeviceRole
import ru.restofleet.agent.domain.model.IncomingCommand
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.agent.domain.port.SessionState
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome

/**
 * Групповые команды ресторана (ДМ10.4, реш. 614, 637): подписка на `rf/v1/rest/<id>/broadcast` по ресторану из
 * регистрации, фильтр `roles`, исполнение как обычной команды с `cmdId = <groupId>:<deviceId>`.
 */
class BroadcastCommandsTest {
    private val ca = HeldCertificate.Builder().certificateAuthority(0).commonName("stand-ca").build()
    private val device = DeviceId.parse("d-kitchen-1")!!
    private val trace = mutableListOf<String>()
    private val factory = FakeLinkFactory(trace)
    private val log = mutableListOf<String>()
    private val broadcast = "rf/v1/rest/r-1/broadcast"
    private var settings: BrokerSettings? =
        BrokerSettings("h", 8883, device, "pw", role = DeviceRole.KITCHEN, restaurantId = "r-1")

    private fun TestScope.session(): MqttBrokerSession {
        val store = object : CredentialStore {
            override suspend fun save(s: BrokerSettings) = Unit
            override suspend fun load(): BrokerSettings? = settings
        }
        return MqttBrokerSession(
            credentials = store,
            caSource = { ca.certificatePem().toByteArray() },
            changes = CredentialChanges(),
            linkFactory = factory,
            ids = IdGenerator { "k-1" },
            clock = Clock { 1_000 },
            statusPayloads = StatusPayloads(DeviceFacts("m", "Google", "16", 36), "0.1.0", { false }, { "boot-1" }),
            scope = backgroundScope,
            log = { log += it },
        )
    }

    private fun TestScope.connected(): Pair<FakeLink, MqttBrokerSession> {
        val link = FakeLink("k-1", trace = trace).also { factory.queue += it }
        val s = session()
        backgroundScope.launch { s.connect() }
        runCurrent()
        return link to s
    }

    private fun message(topic: String, body: String, acks: MutableList<String>) =
        IncomingMessage(topic, body.toByteArray(), "rf/v1/dev/other/cmd/res", "corr".toByteArray()) { acks += topic }

    private fun body(roles: String) =
        """{"groupId":"g-7","type":"show_message","params":{"text":"Меню","level":"info"},""" +
            """"expiresAt":5000,"roles":$roles}"""

    @Test
    fun restaurantBroadcastIsSubscribedSeparatelyAfterDeviceTopics() = runTest {
        val (link, s) = connected()

        assertThat(link.subscriptions).containsExactly(
            listOf("rf/v1/dev/d-kitchen-1/shadow/desired", "rf/v1/dev/d-kitchen-1/cmd/req"),
            listOf(broadcast),
        ).inOrder()
        assertThat(s.status.value.error).isNull()
    }

    @Test
    fun deniedBroadcastSubscriptionIsOnlyLoggedAndTheSessionStaysHealthy() = runTest {
        // До ДМ3 DynSec не даёт роли ресторана: SUBACK 0x87 не должен портить статус сессии
        val link = FakeLink("k-1", trace = trace).also { factory.queue += it }
        link.subscribeResultFor = {
            if (it == listOf(broadcast)) Outcome.Failure(MqttError.NotAuthorized) else Outcome.Success(Unit)
        }
        val s = session()
        backgroundScope.launch { s.connect() }
        runCurrent()

        assertThat(s.status.value.state).isEqualTo(SessionState.CONNECTED)
        assertThat(s.status.value.error).isNull()
        assertThat(log.single { it.startsWith("broadcast") }).isEqualTo("broadcast subscribe failed: not_authorized")
    }

    @Test
    fun withoutRestaurantThereIsNoBroadcastSubscription() = runTest {
        settings = settings!!.copy(restaurantId = null)

        val (link, _) = connected()

        assertThat(link.subscriptions).hasSize(1)
    }

    @Test
    fun broadcastForTheDeviceRoleIsDeliveredAsAnOwnCommand() = runTest {
        val (link, s) = connected()
        val acks = mutableListOf<String>()
        val got = mutableListOf<IncomingCommand>()
        backgroundScope.launch { s.commands.collect { got += it } }

        link.incoming.trySend(message(broadcast, body("""["kitchen","assembly"]"""), acks))
        runCurrent()

        val cmd = got.single()
        assertThat(cmd.cmdId).isEqualTo("g-7:d-kitchen-1")
        assertThat(cmd.command).isEqualTo(Command.ShowMessage("Меню", Level.INFO))
        assertThat(cmd.expiresAt).isEqualTo(5000)
        // Ответ идёт в свой cmd/res: Response Topic и Correlation Data публикации ресторана не переносятся
        assertThat(cmd.responseTopic).isNull()
        assertThat(cmd.correlationData).isNull()
        assertThat(acks).containsExactly(broadcast)
    }

    @Test
    fun broadcastForAnotherRoleIsAckedAndDropped() = runTest {
        val (link, s) = connected()
        val acks = mutableListOf<String>()
        val got = mutableListOf<IncomingCommand>()
        backgroundScope.launch { s.commands.collect { got += it } }

        link.incoming.trySend(message(broadcast, body("""["hall"]"""), acks))
        runCurrent()

        assertThat(got).isEmpty()
        assertThat(acks).hasSize(1)
    }

    @Test
    fun deviceWithoutRoleGetsOnlyBroadcastsForEveryone() = runTest {
        settings = settings!!.copy(role = null)
        val (link, s) = connected()
        val acks = mutableListOf<String>()
        val got = mutableListOf<String>()
        backgroundScope.launch { s.commands.collect { got += it.cmdId } }

        link.incoming.trySend(message(broadcast, body("""["kitchen"]"""), acks))
        link.incoming.trySend(message(broadcast, body("[]"), acks))
        runCurrent()

        assertThat(got).containsExactly("g-7:d-kitchen-1")
        assertThat(acks).hasSize(2)
    }

    @Test
    fun broadcastOfAnotherRestaurantAndBrokenBodiesAreAckedAndDropped() = runTest {
        val (link, s) = connected()
        val acks = mutableListOf<String>()
        val got = mutableListOf<String>()
        backgroundScope.launch { s.commands.collect { got += it.cmdId } }

        link.incoming.trySend(message("rf/v1/rest/r-2/broadcast", body("[]"), acks))
        link.incoming.trySend(message(broadcast, "{ not json", acks))
        link.incoming.trySend(message(broadcast, """{"type":"ping"}""", acks))
        runCurrent()

        assertThat(got).isEmpty()
        assertThat(acks).hasSize(3)
    }

    @Test
    fun unknownBroadcastTypeIsDeliveredSoTheDeviceAnswersUnsupported() = runTest {
        val (link, s) = connected()
        val got = mutableListOf<IncomingCommand>()
        backgroundScope.launch { s.commands.collect { got += it } }

        link.incoming.trySend(message(broadcast, """{"groupId":"g-8","type":"teleport"}""", mutableListOf()))
        runCurrent()

        assertThat(got.single().command).isNull()
        assertThat(got.single().rawType).isEqualTo("teleport")
    }
}
