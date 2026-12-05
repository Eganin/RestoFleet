package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.model.MessageKind
import ru.restofleet.agent.domain.model.OutgoingMessage
import ru.restofleet.agent.domain.port.MessagePublisher
import ru.restofleet.agent.domain.port.TelemetryAggregator
import ru.restofleet.shared.kernel.DomainError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.agent.domain.outbox.OutboxLock

/**
 * RV-7 (ДМ18, реш. 777): досылка держит пачку в памяти и удаляет записи по `id`, а свёртка заменяет записи часа одной
 * с `id` самой старой. Без общего замка свёртка посреди пачки теряла записи часа и слала дубли.
 */
class OutboxLockTest {
    private val hour = 3_600_000L

    @Test
    fun compactionWaitsForTheFlushBatchSoNothingIsLostOrSentTwice() = runTest {
        val outbox = FakeOutboxWithCapacity(10)
        repeat(4) {
            outbox.enqueue(OutgoingMessage(MessageKind.TELEMETRY, "a$it".toByteArray(), 1, createdAt = it.toLong()))
        }
        repeat(5) {
            outbox.enqueue(OutgoingMessage(MessageKind.TELEMETRY, "now$it".toByteArray(), 0, createdAt = 5 * hour + it))
        }
        val firstPublish = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        val publisher = object : MessagePublisher {
            override suspend fun publish(message: OutgoingMessage): Outcome<Unit, DomainError> {
                sent += String(message.payload)
                if (sent.size == 1) firstPublish.await()
                return Outcome.Success(Unit)
            }
        }
        val aggregator = TelemetryAggregator { payloads ->
            "agg(${payloads.joinToString(",") { String(it) }})".toByteArray()
        }
        val lock = OutboxLock()
        val flush = FlushOutbox(publisher, outbox, batch = 2, ratePerSec = 1_000, lock = lock)
        val compactor = TelemetryCompactor(outbox, aggregator, lock = lock)

        val flushing = launch { flush() }
        runCurrent()
        val compacting = launch { compactor() }
        runCurrent()
        assertThat(compacting.isCompleted).isFalse()
        firstPublish.complete(Unit)
        joinAll(flushing, compacting)

        assertThat(sent).containsExactly("a0", "a1", "a2", "a3", "now0", "now1", "now2", "now3", "now4").inOrder()
        assertThat(outbox.size()).isEqualTo(0)
    }
}
