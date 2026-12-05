package ru.restofleet.server.domain.profile

import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.DeviceId

/** Устройства области слоя и проверка ключа (вызывается в транзакции). */
class ProfileArea(
    private val devices: DeviceRepository,
    private val restaurants: RestaurantRepository,
) {
    /**
     * `null` — ключ корректен; иначе 404 (нет ресторана или устройства) или 400 (неизвестная роль, `ref`
     * глобального).
     */
    suspend fun check(key: ProfileKey): ServerError? = when (key.scope) {
        ProfileScope.GLOBAL ->
            if (key.ref == ProfileKey.GLOBAL_REF) null else ServerError.Validation("ref", "must_be_dash")
        ProfileScope.RESTAURANT ->
            ServerError.NotFound("restaurant", key.ref)
                .takeIf { restaurants.findById(RestaurantId(key.ref)) == null }
        ProfileScope.ROLE ->
            ServerError.Validation("ref", "unknown_role").takeIf { DeviceRole.fromCode(key.ref) == null }
        ProfileScope.DEVICE -> {
            val device = DeviceId.parse(key.ref)?.let { devices.findById(it) }
            if (device == null) ServerError.NotFound("device", key.ref) else null
        }
    }

    /** Все активные устройства области (RV-16: список читается один раз, пересчёт — пачками отдельных транзакций). */
    suspend fun devices(key: ProfileKey): List<Device> {
        val all = mutableListOf<Device>()
        forEachBatch(key) { all += it }
        return all
    }

    /**
     * Типовые устройства области для проверки слоя (RV-19, реш. 772): по одному на роль (у области роли — только эта
     * роль, у ресторана — в этом ресторане); у области устройства — нет (проверяется само устройство). Устройства
     * не существуют в БД: тень и слой устройства у них не ищутся.
     */
    fun samples(key: ProfileKey): List<Device> {
        val roles =
            if (key.scope == ProfileScope.ROLE) listOfNotNull(DeviceRole.fromCode(key.ref)) else DeviceRole.entries
        val restaurant = RestaurantId(if (key.scope == ProfileScope.RESTAURANT) key.ref else SAMPLE_RESTAURANT)
        return if (key.scope == ProfileScope.DEVICE) {
            emptyList()
        } else {
            roles.map { role ->
                Device(
                    checkNotNull(DeviceId.parse("$SAMPLE_PREFIX${role.code}")), restaurant, role, null,
                    DeviceStatus.PROVISIONED, null, null, null, 0, null, null, null,
                )
            }
        }
    }

    /** Активные устройства области, страницами по [BATCH] (реш. 618: пересчёт пачками). */
    suspend fun forEachBatch(key: ProfileKey, action: suspend (List<Device>) -> Unit) {
        if (key.scope == ProfileScope.DEVICE) {
            DeviceId.parse(key.ref)?.let { devices.findById(it) }?.takeUnless { it.isDecommissioned }
                ?.let { action(listOf(it)) }
            return
        }
        val filter = when (key.scope) {
            ProfileScope.RESTAURANT -> DeviceFilter(restaurantId = RestaurantId(key.ref))
            ProfileScope.ROLE -> DeviceFilter(role = DeviceRole.fromCode(key.ref))
            else -> DeviceFilter()
        }
        var offset = 0L
        do {
            val page = devices.list(filter, PageRequest.of(BATCH, offset))
            action(page.filterNot { it.isDecommissioned })
            offset += page.size
        } while (page.size == BATCH)
    }

    private companion object {
        const val BATCH = 500
        const val SAMPLE_PREFIX = "sample-"
        const val SAMPLE_RESTAURANT = "-"
    }
}
