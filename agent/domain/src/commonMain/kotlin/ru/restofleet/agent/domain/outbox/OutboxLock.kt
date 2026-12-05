package ru.restofleet.agent.domain.outbox

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Общий замок outbox (RV-7, реш. 777): `FlushOutbox` держит пачку в памяти и удаляет записи по `id`, а
 * `TelemetryCompactor` заменяет записи часа одной записью с `id` самой старой. Без общего замка свёртка посреди пачки
 * удаляла свёрнутую запись вместо исходной (потеря телеметрии часа) и отправляла дубли. Досылка берёт замок на пачку,
 * свёртка — на весь проход; один экземпляр на процесс (Koin).
 */
class OutboxLock {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
