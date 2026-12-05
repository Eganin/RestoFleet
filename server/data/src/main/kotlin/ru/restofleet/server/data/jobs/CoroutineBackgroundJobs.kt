package ru.restofleet.server.data.jobs

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ru.restofleet.server.domain.common.BackgroundJobs

private val log = KotlinLogging.logger {}

/**
 * Фоновая работа сервера (RV-16, реш. 772): своя область корутин (`SupervisorJob`, `Dispatchers.IO`) — пересчёт и
 * публикация не отменяются обрывом HTTP-запроса; сбой одного запуска пишется в лог (имя и класс ошибки) и не мешает
 * другим. [close] — при остановке приложения (Koin `onClose`).
 */
class CoroutineBackgroundJobs : BackgroundJobs, AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun launch(name: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                log.debug { "background job done: $name" }
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                log.error { "background job failed: $name (${e.javaClass.name})" }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }
}
