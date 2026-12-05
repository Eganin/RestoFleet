package ru.restofleet.server.domain.profile

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.MessagePublisher
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.shadow.DesiredRules
import ru.restofleet.server.domain.shadow.DesiredState
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.shadow.ShadowLayer

/**
 * Пересчёт `desired` области профиля (FR-BE-22, 23; RV-14, RV-16, RV-19; реш. 772):
 * - [validate] — до записи слоя: итог каждого активного устройства области **и** типового устройства каждой роли
 *   (область без устройств тоже проверяется) с подменой несохранённого слоя; слои читаются один раз ([LayerCache]);
 * - [apply] — после commit слоя: устройства области пачками по [batch], каждая пачка — своя транзакция (блокировки
 *   теней держатся секунды, приём `reported` не стоит весь пересчёт); после commit пачки — публикация retained
 *   (до [publishParallelism] одновременно) и `shadow_changed`. Итог, не прошедший [DesiredRules] (слой изменился
 *   между проверкой и пачкой), не пишется. Вызывается в фоне ([ru.restofleet.server.domain.common.BackgroundJobs]).
 */
@Suppress("LongParameterList")
class DesiredRecompute(
    private val area: ProfileArea,
    private val resolver: DesiredResolver,
    private val shadows: ShadowRepository,
    private val publisher: MessagePublisher,
    private val bus: EventBus,
    private val tx: TransactionRunner,
    private val clock: Clock,
    private val batch: Int = DEFAULT_BATCH,
    private val publishParallelism: Int = DEFAULT_PUBLISH_PARALLELISM,
) {
    /** Вызывается в транзакции; `null` — слой [layer] под ключом [key] допустим для всей области. */
    suspend fun validate(key: ProfileKey, layer: ShadowLayer): ServerError.Validation? {
        val cache = resolver.cache(overrides = mapOf(key to layer), bulkDevices = true)
        val devices = area.devices(key) + area.samples(key)
        for (device in devices) {
            val invalid = DesiredRules.validate(resolver.resolve(device, cache = cache).published)
            if (invalid != null) return ServerError.Validation("document.${invalid.field}", invalid.reason)
        }
        return null
    }

    /** Число теней с новой версией `desired`. */
    suspend fun apply(key: ProfileKey): Int {
        val devices = tx.inTransaction { area.devices(key) }
        var changed = 0
        devices.chunked(batch).forEach { part ->
            val updates = tx.inTransaction { update(part) }
            publish(updates)
            changed += updates.size
        }
        return changed
    }

    private suspend fun update(devices: List<Device>): List<Pair<Device, DesiredState>> {
        val cache = resolver.cache(bulkDevices = true)
        val now = clock.nowMillis()
        return devices.mapNotNull { device ->
            val desired = resolver.resolve(device, cache = cache).published
            val shadow = if (DesiredRules.validate(desired) == null) shadows.findForUpdate(device.id) else null
            if (shadow == null || shadow.desired == desired) {
                null
            } else {
                val version = shadow.desiredVersion + 1
                shadows.updateDesired(device.id, desired, version, now)
                device to DesiredState(version, desired)
            }
        }
    }

    private suspend fun publish(updates: List<Pair<Device, DesiredState>>) {
        updates.chunked(publishParallelism).forEach { part ->
            coroutineScope {
                part.map { (device, state) -> async { publisher.publishDesired(device.id, state) } }.awaitAll()
            }
            part.forEach { (device, state) ->
                bus.publish(RealtimeEvent.ShadowChanged(device.id, device.restaurantId, state.version))
            }
        }
    }

    companion object {
        const val DEFAULT_BATCH = 500
        const val DEFAULT_PUBLISH_PARALLELISM = 32
    }
}
