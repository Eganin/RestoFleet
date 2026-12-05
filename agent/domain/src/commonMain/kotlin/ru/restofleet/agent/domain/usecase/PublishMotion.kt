package ru.restofleet.agent.domain.usecase

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.restofleet.agent.domain.model.AgentEvent
import ru.restofleet.agent.domain.model.MotionKind
import ru.restofleet.shared.kernel.Clock

/**
 * Событие `motion` (AG-45, ДМ12.5): не чаще одного раза в [minIntervalMs] (5 мин) на вид — датчик срабатывает пачками,
 * а сервер ждёт факт перемещения, а не поток. Отброшенное ограничителем — `false`. Ограничитель в памяти: после
 * перезапуска агента первое событие уходит сразу.
 */
class PublishMotion(
    private val publishEvent: PublishEvent,
    private val clock: Clock,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
) {
    private val mutex = Mutex()
    private val lastSent = mutableMapOf<MotionKind, Long>()

    suspend operator fun invoke(kind: MotionKind): Boolean = mutex.withLock {
        val now = clock.nowMillis()
        val last = lastSent[kind]
        if (last != null && now - last < minIntervalMs) return@withLock false
        publishEvent(AgentEvent.Motion(now, kind))
        lastSent[kind] = now
        true
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 5 * 60_000L
    }
}
