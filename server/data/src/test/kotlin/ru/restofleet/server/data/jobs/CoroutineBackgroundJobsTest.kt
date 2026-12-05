package ru.restofleet.server.data.jobs

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

/** Фоновая работа сервера (RV-16, реш. 772): не ждёт блок, сбой не валит следующие запуски, закрытие отменяет. */
class CoroutineBackgroundJobsTest {
    @Test
    fun `launch returns before the block finishes, a failure is isolated and close cancels the rest`() = runBlocking {
        val jobs = CoroutineBackgroundJobs()
        val gate = CompletableDeferred<Unit>()
        val done = CompletableDeferred<String>()

        jobs.launch("slow") {
            gate.await()
            done.complete("slow")
        }
        jobs.launch("broken") { error("boom") }
        assertThat(done.isCompleted).isFalse()
        gate.complete(Unit)

        assertThat(withTimeout(5_000) { done.await() }).isEqualTo("slow")
        val after = CompletableDeferred<Unit>()
        jobs.launch("after failure") { after.complete(Unit) }
        withTimeout(5_000) { after.await() }
        jobs.close()
        val cancelled = CompletableDeferred<Unit>()
        jobs.launch("after close") { cancelled.complete(Unit) }
        assertThat(cancelled.isCompleted).isFalse()
    }
}
