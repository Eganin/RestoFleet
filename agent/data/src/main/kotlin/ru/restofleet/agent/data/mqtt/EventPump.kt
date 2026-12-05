package ru.restofleet.agent.data.mqtt

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.restofleet.agent.data.collectors.PackageChange
import ru.restofleet.agent.domain.model.AgentEvent
import ru.restofleet.agent.domain.model.MotionKind
import ru.restofleet.agent.domain.model.NetworkState
import ru.restofleet.agent.domain.usecase.PublishEvent
import ru.restofleet.agent.domain.usecase.PublishPackageChange
import ru.restofleet.shared.kernel.Clock
import kotlin.coroutines.cancellation.CancellationException

/**
 * Источники событий, которые есть потоками: смена сети (R14) идёт в топик `events` через [PublishEvent], пакеты
 * отслеживаемых приложений (R12) — через [PublishPackageChange] (дубль в окне 5 с отбрасывается, реш. 204).
 * `probe_state` шлёт `RunProbes`, пороги и передний план — `EvaluateThresholds` из цикла телеметрии. Сбой публикации
 * одного события не прерывает приём; упавший источник подписывается заново через [retryDelayMs]. В лог идёт только
 * класс исключения.
 *
 * Д: список отслеживаемых пакетов берётся из [watchedChanges] (статический ∪ `desired.watchedApps`) и при его смене
 * ресивер переподписывается без перезапуска агента (AG-46, ДМ12.2); перемещение и падение ([motionEvents], AG-45)
 * уходят в [onMotion] (там ограничитель частоты `PublishMotion`).
 */
class EventPump(
    private val scope: CoroutineScope,
    private val networkChanges: () -> Flow<NetworkState>,
    private val packageEvents: (Set<String>) -> Flow<PackageChange>,
    private val watchedChanges: () -> Flow<Set<String>>,
    private val publishEvent: PublishEvent,
    private val publishPackageChange: PublishPackageChange,
    private val clock: Clock,
    private val retryDelayMs: Long = DEFAULT_RETRY_MS,
    private val log: (String) -> Unit = {},
    private val motionEvents: () -> Flow<MotionKind> = { emptyFlow() },
    private val onMotion: suspend (MotionKind) -> Unit = {},
) {
    private var jobs: List<Job> = emptyList()

    @Synchronized
    fun start() {
        if (jobs.any { it.isActive }) return
        jobs = listOf(
            scope.launch {
                resilient("network") {
                    networkChanges().collect { publish(AgentEvent.NetworkChanged(clock.nowMillis(), it)) }
                }
            },
            scope.launch {
                resilient("packages") {
                    watchedChanges().distinctUntilChanged().collectLatest { watched -> packages(watched) }
                }
            },
            scope.launch {
                resilient("motion") {
                    motionEvents().collect { kind -> guarded("publish Motion") { onMotion(kind) } }
                }
            },
        )
    }

    private suspend fun packages(watched: Set<String>) {
        packageEvents(watched).collect { change ->
            guarded("publish PackageChanged") {
                publishPackageChange(
                    change.pkg,
                    AgentEvent.PackageChanged.Change.valueOf(change.change.name),
                    change.versionCode,
                )
            }
        }
    }

    @Synchronized
    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    private suspend fun publish(event: AgentEvent) = guarded("publish ${event::class.java.simpleName}") {
        publishEvent(event)
    }

    private suspend fun resilient(name: String, block: suspend () -> Unit) {
        while (currentCoroutineContext().isActive) {
            guarded(name, block)
            delay(retryDelayMs)
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // изоляция источника (канон 78); Error не ловится
    private suspend fun guarded(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            log("$name: stray cancellation")
        } catch (e: Exception) {
            log("$name failed: ${e::class.java.simpleName}")
        }
    }

    companion object {
        const val DEFAULT_RETRY_MS = 10_000L
    }
}
