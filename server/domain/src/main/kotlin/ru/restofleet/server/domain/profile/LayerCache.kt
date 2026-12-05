package ru.restofleet.server.domain.profile

import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.shadow.ShadowLayer

/**
 * Слои профилей и рестораны, прочитанные один раз на проход пересчёта (RV-16, реш. 772): глобальный, роли и
 * рестораны — по первому обращению, слои устройств — одним списком при [bulkDevices] (пересчёт области) или по одному.
 * [overrides] подменяет слой ещё не сохранённой правки (проверка до записи). Не потокобезопасен: один проход — один
 * экземпляр. Вызывается в транзакции.
 */
class LayerCache(
    private val profiles: ParamProfileRepository,
    private val restaurants: RestaurantRepository,
    private val overrides: Map<ProfileKey, ShadowLayer> = emptyMap(),
    private val bulkDevices: Boolean = false,
) {
    private val layers = HashMap<ProfileKey, ShadowLayer?>()
    private val restaurantsById = HashMap<RestaurantId, Restaurant?>()
    private var deviceLayers: Map<String, ShadowLayer>? = null

    suspend fun layer(key: ProfileKey): ShadowLayer? = when {
        key in overrides -> overrides[key]
        key.scope == ProfileScope.DEVICE && bulkDevices -> deviceLayers()[key.ref]
        layers.containsKey(key) -> layers[key]
        else -> profiles.find(key)?.layer.also { layers[key] = it }
    }

    private suspend fun deviceLayers(): Map<String, ShadowLayer> = deviceLayers
        ?: profiles.list(ProfileScope.DEVICE).associate { it.key.ref to it.layer }.also { deviceLayers = it }

    suspend fun restaurant(id: RestaurantId): Restaurant? = if (restaurantsById.containsKey(id)) {
        restaurantsById[id]
    } else {
        restaurants.findById(id).also { restaurantsById[id] = it }
    }
}
