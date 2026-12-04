package ru.restofleet.server.data.mqtt

import ru.restofleet.shared.protocol.Topics
import ru.restofleet.shared.kernel.flatMap
import ru.restofleet.server.domain.restaurant.RestaurantId
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import ru.restofleet.server.domain.common.ServerError.BrokerUnavailable
import ru.restofleet.server.domain.device.BrokerAccounts
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.UuidIdGenerator
import ru.restofleet.shared.protocol.RfJson
import java.util.concurrent.ConcurrentHashMap

/**
 * Учётки устройств через Mosquitto Dynamic Security (`$CONTROL/dynamic-security/v1`, FR-BR-04): одна команда на
 * запрос, ответ сопоставляется по `correlationData`, ожидание — [timeoutMs]. Клиент создаётся сразу с ролью
 * `device` и `clientid = deviceId` одной командой `createClient` (P5, P6) — частично созданного клиента не бывает.
 * Отключение и удаление отсутствующего клиента — успех (идемпотентность). Пароль в лог не попадает.
 */
class DynSecBrokerAccounts(
    private val client: HiveMqClient,
    private val timeoutMs: Long,
    private val ids: IdGenerator = UuidIdGenerator(),
) : BrokerAccounts {
    private val log = KotlinLogging.logger {}
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()

    init {
        client.onControlMessage { topic, payload -> if (topic == RESPONSE_TOPIC) onResponse(payload) }
    }

    override suspend fun createDevice(
        id: DeviceId,
        password: String,
        restaurantId: RestaurantId,
    ): Outcome<Unit, BrokerUnavailable> =
        execute("createClient") {
            put("username", id.value)
            put("password", password)
            put("clientid", id.value)
            put(
                "roles",
                JsonArray(
                    listOf(DEVICE_ROLE, restaurantRole(restaurantId)).map { buildJsonObject { put("rolename", it) } },
                ),
            )
        }

    override suspend fun disableDevice(id: DeviceId): Outcome<Unit, BrokerUnavailable> =
        execute("disableClient", tolerate = NOT_FOUND) { put("username", id.value) }

    override suspend fun deleteDevice(id: DeviceId): Outcome<Unit, BrokerUnavailable> =
        execute("deleteClient", tolerate = NOT_FOUND) { put("username", id.value) }

    /**
     * Роль `rest-<id>` (реш. 614): подписка и получение только `rf/v1/rest/<id>/broadcast`; публиковать туда
     * устройство не может (по умолчанию всё запрещено, P5). Повтор — «уже существует» не ошибка.
     */
    override suspend fun ensureRestaurantRole(restaurantId: RestaurantId): Outcome<Unit, BrokerUnavailable> {
        val role = restaurantRole(restaurantId)
        val topic = Topics.restaurantBroadcast(restaurantId.value)
        return execute("createRole", tolerate = EXISTS) { put("rolename", role) }
            .flatMap { acl(role, "subscribePattern", topic) }
            .flatMap { acl(role, "publishClientReceive", topic) }
    }

    /** DynSec отвечает «Internal error» на повторное добавление роли: сначала снять, потом выдать (идемпотентно). */
    override suspend fun addRestaurantRole(id: DeviceId, restaurantId: RestaurantId): Outcome<Unit, BrokerUnavailable> =
        removeRestaurantRole(id, restaurantId).flatMap {
            execute("addClientRole") {
                put("username", id.value)
                put("rolename", restaurantRole(restaurantId))
            }
        }

    override suspend fun removeRestaurantRole(
        id: DeviceId,
        restaurantId: RestaurantId,
    ): Outcome<Unit, BrokerUnavailable> =
        execute("removeClientRole", tolerate = NOT_FOUND) {
            put("username", id.value)
            put("rolename", restaurantRole(restaurantId))
        }

    private suspend fun acl(role: String, type: String, topic: String): Outcome<Unit, BrokerUnavailable> =
        execute("addRoleACL", tolerate = EXISTS) {
            put("rolename", role)
            put("acltype", type)
            put("topic", topic)
            put("allow", true)
        }

    /** [tolerate] — фрагмент текста ошибки DynSec, который считается успехом («not found», «already exists»). */
    private suspend fun execute(
        command: String,
        tolerate: String? = null,
        fields: JsonObjectBuilder.() -> Unit,
    ): Outcome<Unit, BrokerUnavailable> {
        val correlation = ids.newId()
        val waiter = CompletableDeferred<JsonObject>()
        pending[correlation] = waiter
        val problem = try {
            client.publish(request(command, correlation, fields))?.let { "not sent ($it)" }
                ?: responseError(waiter, tolerate)
        } finally {
            pending.remove(correlation)
        }
        return if (problem == null) {
            Outcome.Success(Unit)
        } else {
            // В причине — код ответа DynSec или транспорта, не тело запроса (в нём пароль)
            log.warn { "DynSec $command failed: $problem" }
            Outcome.Failure(BrokerUnavailable(OPERATIONS[command] ?: command))
        }
    }

    private fun request(command: String, correlation: String, fields: JsonObjectBuilder.() -> Unit): Mqtt5Publish {
        val body = buildJsonObject {
            put(
                "commands",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put("command", command)
                            fields()
                            put("correlationData", correlation)
                        },
                    ),
                ),
            )
        }
        return Mqtt5Publish.builder()
            .topic(CONTROL_TOPIC)
            .qos(MqttQos.AT_LEAST_ONCE)
            .payload(RfJson.encodeToString(JsonObject.serializer(), body).toByteArray())
            .build()
    }

    /** `null` — команда выполнена (или «не найдено» там, где это успех). */
    private suspend fun responseError(waiter: CompletableDeferred<JsonObject>, tolerate: String?): String? {
        val response = withTimeoutOrNull(timeoutMs) { waiter.await() } ?: return "no response in $timeoutMs ms"
        val error = (response["error"] as? JsonPrimitive)?.content
        return error?.takeUnless { tolerate != null && it.contains(tolerate, ignoreCase = true) }
    }

    private fun onResponse(payload: ByteArray) {
        val responses = try {
            RfJson.parseToJsonElement(payload.decodeToString()).jsonObject["responses"]?.jsonArray.orEmpty()
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            log.warn { "unreadable DynSec response: ${e.javaClass.simpleName}" }
            return
        }
        responses.forEach { item: JsonElement ->
            val response = item as? JsonObject ?: return@forEach
            val correlation = response["correlationData"]?.jsonPrimitive?.content ?: return@forEach
            pending[correlation]?.complete(response)
        }
    }

    companion object {
        const val CONTROL_TOPIC = "\$CONTROL/dynamic-security/v1"
        const val RESPONSE_TOPIC = "\$CONTROL/dynamic-security/v1/response"
        const val DEVICE_ROLE = "device"
        private const val NOT_FOUND = "not found"
        private const val EXISTS = "already"
        private const val RESTAURANT_ROLE_PREFIX = "rest-"

        fun restaurantRole(restaurantId: RestaurantId): String = "$RESTAURANT_ROLE_PREFIX${restaurantId.value}"
        private val OPERATIONS = mapOf(
            "createClient" to "create_client",
            "disableClient" to "disable_client",
            "deleteClient" to "delete_client",
            "createRole" to "create_role",
            "addRoleACL" to "create_role",
            "addClientRole" to "add_client_role",
            "removeClientRole" to "remove_client_role",
        )
    }
}
