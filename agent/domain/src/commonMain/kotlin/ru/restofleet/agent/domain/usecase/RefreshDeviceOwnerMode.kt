package ru.restofleet.agent.domain.usecase

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.restofleet.agent.domain.capability.AgentMode
import ru.restofleet.agent.domain.port.CapabilitiesSource
import kotlin.coroutines.cancellation.CancellationException

/**
 * Режим Device Owner автоматически (ДМ10.2, разд. 4.1): вызывается при старте сервиса и по смене владельца
 * устройства. На переходе в DO (в том числе первом наблюдении) — однократная самовыдача разрешений (D6 ⚠️: Usage
 * Access остаётся ручным, это показывает мастер) и политики сохранённой тени (киоск восстанавливается). Режим
 * отдельных команд по-прежнему читается на каждую команду (`Capabilities`). Сбой источника — `null`, прежний режим
 * не меняется (канон 78).
 */
class RefreshDeviceOwnerMode(
    private val caps: CapabilitiesSource,
    private val grant: GrantSelfPermissions,
    private val reapplyPolicy: ReapplyDevicePolicy,
) {
    private val mutex = Mutex()
    private var last: AgentMode? = null

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // изоляция источника (канон 78)
    suspend operator fun invoke(): AgentMode? = mutex.withLock {
        val mode = try {
            caps.current().mode
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        } ?: return@withLock null
        if (mode == AgentMode.DEVICE_OWNER && last != AgentMode.DEVICE_OWNER) {
            grant()
            reapplyPolicy()
        }
        last = mode
        mode
    }
}
