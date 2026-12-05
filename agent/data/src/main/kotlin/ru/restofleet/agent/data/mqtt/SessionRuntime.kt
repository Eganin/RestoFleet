package ru.restofleet.agent.data.mqtt

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.restofleet.agent.data.probes.ProbeLoop
import ru.restofleet.agent.domain.model.AgentEvent
import ru.restofleet.agent.domain.usecase.PublishEvent
import ru.restofleet.shared.kernel.Clock
import kotlin.coroutines.cancellation.CancellationException

/**
 * Всё, что агент делает с брокером, под одним стартом и одной остановкой для сервиса: события жизненного цикла
 * (`boot` при запуске после перезагрузки, иначе `start`; `stop` до отключения), источники событий, цикл проб,
 * циклы вокруг
 * сессии. Сама телеметрия публикуется тиком цикла M1. Остановка идёт в процессном scope: к `onDestroy` сервиса
 * `lifecycleScope` уже отменён, а `offline` нужно успеть отправить.
 *
 * При старте пересчитывается режим Device Owner ([refreshDeviceOwner], ДМ10.2): самовыдача разрешений и политики
 * сохранённой тени (киоск после перезагрузки восстанавливается и без связи). Сбой не мешает старту.
 */
class SessionRuntime(
    private val supervisor: SessionSupervisor,
    private val pump: EventPump,
    private val probes: ProbeLoop,
    private val publishEvent: PublishEvent,
    private val clock: Clock,
    private val log: (String) -> Unit = {},
    private val refreshDeviceOwner: suspend () -> Unit = {},
) {
    private val lock = Mutex()
    private var started = false

    suspend fun start(reason: String) = lock.withLock {
        if (started) return@withLock
        started = true
        val phase = if (reason == BOOT_REASON) AgentEvent.Lifecycle.Phase.BOOT else AgentEvent.Lifecycle.Phase.START
        supervisor.start()
        pump.start()
        probes.start()
        lifecycle(phase)
        isolated("device owner refresh") { refreshDeviceOwner() }
    }

    suspend fun stop() = lock.withLock {
        if (!started) return@withLock
        started = false
        lifecycle(AgentEvent.Lifecycle.Phase.STOP)
        probes.stop()
        pump.stop()
        supervisor.stop()
    }

    private suspend fun lifecycle(phase: AgentEvent.Lifecycle.Phase) {
        isolated("lifecycle $phase") { publishEvent(AgentEvent.Lifecycle(clock.nowMillis(), phase)) }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // событие не должно мешать старту и остановке
    private suspend fun isolated(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        } catch (e: Exception) {
            log("$name failed: ${e::class.java.simpleName}")
        }
    }

    private companion object {
        const val BOOT_REASON = "boot"
    }
}
