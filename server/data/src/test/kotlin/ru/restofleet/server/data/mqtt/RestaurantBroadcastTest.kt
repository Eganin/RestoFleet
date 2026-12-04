package ru.restofleet.server.data.mqtt

import com.google.common.truth.Truth.assertThat
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubAckException
import com.hivemq.client.mqtt.mqtt5.message.connect.connack.Mqtt5ConnAckReasonCode
import com.hivemq.client.mqtt.mqtt5.message.publish.puback.Mqtt5PubAckReasonCode
import kotlinx.coroutines.runBlocking
import org.junit.Test
import ru.restofleet.server.data.support.Samples
import ru.restofleet.server.data.support.TestBroker
import ru.restofleet.server.data.support.TestBroker.connectAs
import ru.restofleet.server.data.support.TestBroker.next
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.Topics
import ru.restofleet.shared.protocol.dto.BroadcastCommandDto
import ru.restofleet.shared.shadow.ShadowDocument

/**
 * DynSec-роли ресторанов (FR-BR-04, 05, реш. 614): устройство ресторана A получает broadcast A и не получает B,
 * публиковать в broadcast не может (0x87), после снятия роли и отключения — не подключается.
 */
internal class RestaurantBroadcastTest : BrokerTest() {

    @Test
    fun `devices get the broadcast of their own restaurant only and cannot publish into it`() {
        val backend = backend()
        val accounts = accounts(backend)
        val publisher = HiveMqPublisher(backend, clock)
        val a = RestaurantId(Samples.uuid())
        val b = RestaurantId(Samples.uuid())
        val (inA, passwordA) = provisionedDevice(accounts, a)
        val (inB, passwordB) = provisionedDevice(accounts, b)
        val deviceA = client(inA.value).also { assertThat(it.connectAs(inA.value, passwordA)).isNull() }
        val deviceB = client(inB.value).also { assertThat(it.connectAs(inB.value, passwordB)).isNull() }
        val group = GroupCommand("g-1", a, "ping", ShadowDocument.EMPTY, setOf(DeviceRole.KITCHEN), "admin", clock.now)

        deviceA.publishes(MqttGlobalPublishFilter.ALL).use { inboxA ->
            deviceB.publishes(MqttGlobalPublishFilter.ALL).use { inboxB ->
                deviceA.subscribeWith().topicFilter(Topics.restaurantBroadcast(a.value)).qos(MqttQos.AT_LEAST_ONCE)
                    .send()
                val foreign = runCatching {
                    deviceB.subscribeWith().topicFilter(Topics.restaurantBroadcast(a.value)).qos(MqttQos.AT_LEAST_ONCE)
                        .send()
                }
                assertThat(runBlocking { publisher.publishGroupCommand(group, clock.now + 60_000) })
                    .isEqualTo(Outcome.Success(Unit))

                val received = inboxA.next(5_000)!!
                val dto = RfJson.decodeFromString(
                    BroadcastCommandDto.serializer(), received.payloadAsBytes.decodeToString(),
                )
                assertThat(dto.groupId).isEqualTo("g-1")
                assertThat(dto.roles).containsExactly("kitchen")
                assertThat(received.messageExpiryInterval.isPresent).isTrue()
                // Подписка на чужой ресторан отклонена (SUBACK с ошибкой) или ничего не доставляет
                assertThat(foreign.isFailure || inboxB.next(1_500) == null).isTrue()
            }
        }

        val denied = runCatching {
            deviceA.publishWith().topic(Topics.restaurantBroadcast(a.value)).qos(MqttQos.AT_LEAST_ONCE)
                .payload("x".toByteArray()).send()
        }.exceptionOrNull() as? Mqtt5PubAckException
        assertThat(denied?.mqttMessage?.reasonCode).isEqualTo(Mqtt5PubAckReasonCode.NOT_AUTHORIZED)
    }

    @Test
    fun `roles are idempotent and a decommissioned device loses the role and cannot connect`() {
        val accounts = accounts(backend())
        val restaurant = RestaurantId(Samples.uuid())
        val (id, password) = provisionedDevice(accounts, restaurant)

        assertThat(runBlocking { accounts.ensureRestaurantRole(restaurant) }).isEqualTo(Outcome.Success(Unit))
        assertThat(runBlocking { accounts.addRestaurantRole(id, restaurant) }).isEqualTo(Outcome.Success(Unit))
        assertThat(TestBroker.describeRole(DynSecBrokerAccounts.restaurantRole(restaurant)))
            .contains(Topics.restaurantBroadcast(restaurant.value))
        assertThat(runBlocking { accounts.removeRestaurantRole(id, restaurant) }).isEqualTo(Outcome.Success(Unit))
        assertThat(runBlocking { accounts.removeRestaurantRole(id, restaurant) }).isEqualTo(Outcome.Success(Unit))
        assertThat(runBlocking { accounts.disableDevice(id) }).isEqualTo(Outcome.Success(Unit))

        assertThat(client(id.value).connectAs(id.value, password)).isEqualTo(Mqtt5ConnAckReasonCode.NOT_AUTHORIZED)
    }
}
