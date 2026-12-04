package ru.restofleet.server.data.support

import ru.restofleet.shared.kernel.flatMap
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.restaurant.RestaurantId
import kotlinx.coroutines.runBlocking
import ru.restofleet.server.data.db.ExposedDeviceRepository
import ru.restofleet.server.data.db.ExposedRestaurantRepository
import ru.restofleet.server.data.mqtt.DynSecBrokerAccounts
import ru.restofleet.server.data.mqtt.HiveMqClient
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/** Устройство есть и в DynSec [TestBroker] (отдельным соединением-администратором), и в реестре [TestDatabase]. */
fun registeredDevice(): Pair<DeviceId, String> {
    val admin = HiveMqClient(TestBroker.backendConfig(), trust = null)
    val id = Samples.deviceId()
    val password = "pw-${Samples.uuid()}"
    runBlocking {
        admin.connect()
        admin.subscribe(listOf(DynSecBrokerAccounts.RESPONSE_TOPIC))
        check(DynSecBrokerAccounts(admin, 5_000).createTestDevice(id, password) is Outcome.Success)
        admin.disconnect()
    }
    val restaurant = Samples.restaurant()
    TestDatabase.inTx {
        ExposedRestaurantRepository().insert(restaurant)
        ExposedDeviceRepository().insert(Samples.device(restaurant, id))
    }
    return id to password
}

/** Клиент устройства в DynSec так же, как при провижининге: роль ресторана + клиент с ролями `device` и `rest-<id>`. */
suspend fun DynSecBrokerAccounts.createTestDevice(
    id: DeviceId,
    password: String,
    restaurant: RestaurantId = RestaurantId(Samples.uuid()),
): Outcome<Unit, ServerError.BrokerUnavailable> =
    ensureRestaurantRole(restaurant).flatMap { createDevice(id, password, restaurant) }
