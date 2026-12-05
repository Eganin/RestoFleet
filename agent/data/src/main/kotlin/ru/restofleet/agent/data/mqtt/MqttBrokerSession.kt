package ru.restofleet.agent.data.mqtt

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.model.IncomingCommand
import ru.restofleet.agent.domain.model.OutgoingMessage
import ru.restofleet.agent.domain.port.BrokerSession
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.agent.domain.port.MessagePublisher
import ru.restofleet.agent.domain.port.SessionState
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DomainError
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome
import kotlin.coroutines.cancellation.CancellationException

/** Состояние сессии с причиной: [error] объясняет `DISCONNECTED`/`CONNECTING` (виден в Lab). */
data class SessionStatus(
    val state: SessionState,
    val error: MqttError? = null,
    val endpoint: String? = null,
    val connId: String? = null,
)

/**
 * MQTT-сессия агента: логика над тонкой границей [MqttLink] (HiveMQ), без сети в тестах.
 *
 * Жизненный цикл ([connect] запускает его один раз в [scope], результат виден в [status]):
 * учётка → CA (fail closed: нет учётки `not_configured`, нет CA `ca_missing`, битый `ca_invalid`; системное
 * хранилище не используется) → подключение → на каждое подключение `online` с `connId` его will (retained, QoS 1),
 * подписки QoS 1, и только потом `CONNECTED`. Первое подключение при ретрайных отказах (в том числе временно
 * недоступное хранилище учётки, `credentials_unavailable`) повторяется с паузой 1..120 с; отказ учётки `auth_failed`
 * повторяется редко, 15..60 мин ([ReconnectPauses]); любую паузу прерывает смена учётки ([CredentialChanges]).
 * Потерянное соединение клиент восстанавливает сам и сообщает `Connected` с новым `connId`. Смена учётки во время
 * работы: `offline`/`reconfigure`, закрытие, новое подключение.
 *
 * Возврат сети (V-4, [networkAvailable] → [NetworkReturns]) прерывает паузу 1..120 с ретрайного отказа, а у
 * потерянного соединения — паузу автопереподключения клиента: клиент закрывается без `offline` (связи нет, сработает
 * will) и подключение начинается сразу. Пауза `auth_failed` и ожидание смены учётки возвратом сети не прерываются.
 *
 * Входящие команды и `desired` отдаются холодными потоками [commands]/[desired] для одного потребителя: ack брокеру
 * уходит после возврата потребителя (`emit` не возвращается, пока блок `collect` не завершён). Если процесс умрёт до
 * ack, брокер передоставит сообщение, дубль команды отбросит `ProcessedCommands`.
 *
 * Остановка: [disconnect] публикует `offline` с `reason=stop` и тем же `connId`, затем штатный DISCONNECT (will не
 * срабатывает). Выбран явный `offline`, а не DISCONNECT 0x04: причина `stop` отличима от обрыва связи (`lwt`).
 */
internal class MqttBrokerSession(
    private val credentials: CredentialStore,
    private val caSource: CaSource,
    private val changes: CredentialChanges,
    private val linkFactory: MqttLinkFactory,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val statusPayloads: StatusPayloads,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    /** Есть ли сеть сейчас (`NetworkChangeObserver`); холодный поток собирается на время работы цикла. */
    private val networkAvailable: () -> Flow<Boolean> = { emptyFlow() },
    /** Клиентский ключ для mTLS-листенера (ДМ11.2); `null` — только пароль. */
    clientKeys: ClientKeyMaterial? = null,
) : BrokerSession, MessagePublisher {
    private val _status = MutableStateFlow(SessionStatus(SessionState.DISCONNECTED))
    private val _state = MutableStateFlow(SessionState.DISCONNECTED)
    private val _epoch = MutableStateFlow(0)
    private val incomingRouter = IncomingRouter(log)
    private val prerequisites = SessionPrerequisites(credentials, caSource, log, clientKeys)
    private val returns = NetworkReturns()
    private val waits = ReconnectWaits(changes, returns)

    @Volatile private var active: Active? = null
    private var job: Job? = null

    val status: StateFlow<SessionStatus> = _status
    override val state: StateFlow<SessionState> = _state

    /** Растёт при каждом `online`+подписках; по нему запускается досылка (состояние может не успеть смениться). */
    val connectedEpoch: StateFlow<Int> = _epoch

    override val commands: Flow<IncomingCommand> = incomingRouter.commands
    override val desired: Flow<DesiredShadow> = incomingRouter.desired

    private class Active(val link: MqttLink, val router: TopicRouter)

    /** Запускает цикл сессии (повторный вызов ничего не делает); сбои подключения видны в [status], не в результате. */
    override suspend fun connect(): Outcome<Unit, DomainError> {
        if (job?.isActive != true) job = scope.launch { runLoop() }
        return Outcome.Success(Unit)
    }

    override suspend fun disconnect() {
        job?.cancelAndJoin()
        job = null
        publishStatus(SessionState.DISCONNECTED)
    }

    override suspend fun publish(message: OutgoingMessage): Outcome<Unit, DomainError> {
        val current = active
        if (current == null || _state.value != SessionState.CONNECTED) return Outcome.Failure(MqttError.NotConnected)
        return current.link.publish(current.router.outbound(message))
    }

    /**
     * Публикация в произвольный топик, минуя [TopicRouter]. Нужна только debug-адаптеру проверки ACL (M2); в
     * release адаптера нет, вызвать метод больше некому.
     */
    internal suspend fun publishTo(topic: String, payload: ByteArray, qos: Int): Outcome<Unit, MqttError> {
        val current = active
        if (current == null || _state.value != SessionState.CONNECTED) return Outcome.Failure(MqttError.NotConnected)
        return current.link.publish(OutboundMessage(topic, payload, qos, retain = false, correlationData = null))
    }

    /**
     * Каждая итерация изолирована (решение 175): неожиданное исключение (CA, фабрика клиента, кодирование `status`,
     * маршрутизация входящих) не убивает цикл и не роняет процесс, а даёт `internal_error` и паузу 1..120 с.
     * Настоящая отмена и `Error` пробрасываются.
     */
    private suspend fun runLoop() = coroutineScope {
        // UNDISPATCHED: текущее состояние сети учтено до первой паузы, иначе оно прервало бы её как «возврат»
        val network = launch(start = CoroutineStart.UNDISPATCHED) {
            networkAvailable().catch { log("network observer failed: ${it::class.java.simpleName}") }
                .collect(returns::onNetwork)
        }
        val pauses = ReconnectPauses()
        while (currentCoroutineContext().isActive) {
            val seen = changes.current()
            val crash = isolatedIteration { iteration(seen, pauses) } ?: continue
            log("session iteration failed: ${crash.detail}")
            publishStatus(SessionState.DISCONNECTED, crash)
            waits.pauseAfter(crash, seen, pauses)
        }
        network.cancel()
    }

    /** Учётка -> CA -> подключение; нет учётки или CA — статус с причиной и пауза по [ReconnectPauses]. */
    private suspend fun iteration(seen: Long, pauses: ReconnectPauses) {
        val loaded = prerequisites.settings()
        val settings = (loaded as? Outcome.Success)?.value
        val trust = settings?.let { prerequisites.trust() }
        if (settings != null && trust is Outcome.Success) {
            val (effective, keys) = prerequisites.listener(settings, clock.nowMillis())
            return attempt(effective, trust.value, keys, seen, pauses)
        }
        val error = (loaded as? Outcome.Failure)?.error ?: (trust as Outcome.Failure).error
        publishStatus(SessionState.DISCONNECTED, error, settings?.let(::endpointOf))
        waits.pauseAfter(error, seen, pauses)
    }

    private suspend fun attempt(
        settings: BrokerSettings,
        trust: javax.net.ssl.TrustManagerFactory,
        keys: javax.net.ssl.KeyManagerFactory?,
        seen: Long,
        pauses: ReconnectPauses,
    ) {
        publishStatus(SessionState.CONNECTING, endpoint = endpointOf(settings))
        val link = linkFactory.create(settings, trust, keys, ConnectionConfigs(settings, ids, clock))
        when (val first = link.connect()) {
            is Outcome.Failure -> {
                link.closeQuietly(log)
                log("connect failed: ${first.error.code}")
                publishStatus(SessionState.DISCONNECTED, first.error, endpointOf(settings))
                waits.pauseAfter(first.error, seen, pauses)
            }
            is Outcome.Success -> {
                pauses.reset()
                val end = serve(link, settings, first.value, seen)
                if (end is Ended.WithError) {
                    publishStatus(SessionState.DISCONNECTED, end.error, endpointOf(settings))
                    waits.pauseAfter(end.error, seen, pauses)
                }
            }
        }
    }

    private sealed interface Ended {
        data object Reconfigure : Ended

        /** Сеть вернулась, пока клиент ждал автопереподключения: новое подключение без паузы (V-4). */
        data object NetworkBack : Ended
        data class WithError(val error: MqttError) : Ended
    }

    /** Одно подключение: события клиента, входящие, наблюдение за сменой учётки. */
    private suspend fun serve(link: MqttLink, settings: BrokerSettings, firstConnId: String, seen: Long): Ended {
        val router = TopicRouter(settings.deviceId, settings.restaurantId, settings.role)
        val endpoint = endpointOf(settings)
        var connId = firstConnId
        var goodbyeReason: String? = STOP_REASON
        active = Active(link, router)
        return try {
            val ended = CompletableDeferred<Ended>()
            coroutineScope {
                val readers = launch { for (m in link.incoming) incomingRouter.route(m, router) }
                val watcher = launch {
                    changes.awaitChangeFrom(seen)
                    ended.complete(Ended.Reconfigure)
                }
                val network = launch {
                    waits.awaitNetworkBack { _state.value == SessionState.CONNECTING }
                    ended.complete(Ended.NetworkBack)
                }
                val events = launch {
                    connId = firstConnId
                    onConnected(link, router, connId, endpoint, settings)
                    for (event in link.events) {
                        when (event) {
                            is LinkEvent.Connected -> {
                                connId = event.connId
                                onConnected(link, router, connId, endpoint, settings)
                            }
                            is LinkEvent.Lost -> {
                                log("connection lost: ${event.error.code}")
                                publishStatus(SessionState.CONNECTING, event.error, endpoint)
                            }
                            is LinkEvent.Closed -> {
                                goodbyeReason = null
                                ended.complete(Ended.WithError(event.error))
                            }
                        }
                    }
                    ended.complete(Ended.WithError(MqttError.Failed("link_closed")))
                }
                val result = ended.await()
                if (result is Ended.Reconfigure) goodbyeReason = RECONFIGURE_REASON
                if (result is Ended.NetworkBack) {
                    log("network is back: reconnecting now")
                    goodbyeReason = null
                }
                readers.cancel()
                watcher.cancel()
                network.cancel()
                events.cancel()
                result
            }
        } finally {
            active = null
            withContext(NonCancellable) { goodbye(link, router, connId, goodbyeReason) }
            publishStatus(SessionState.DISCONNECTED)
        }
    }

    private suspend fun onConnected(
        link: MqttLink,
        router: TopicRouter,
        connId: String,
        endpoint: String,
        settings: BrokerSettings,
    ) {
        val online = OutboundMessage(
            topic = router.statusTopic,
            // status.role — из сохранённой учётки (реш. 210)
            payload = statusPayloads.online(connId, clock.nowMillis(), settings.role),
            qos = STATUS_QOS,
            retain = true,
            correlationData = null,
        )
        val published = link.publish(online)
        val subscribed = link.subscribe(listOf(router.desiredTopic, router.cmdReqTopic))
        val error = (published as? Outcome.Failure)?.error ?: (subscribed as? Outcome.Failure)?.error
        if (error != null) log("online/subscribe failed: ${error.code}")
        // Отдельно: отказ DynSec в роли ресторана (брокер до ДМ3) не должен портить подписки и статус устройства
        router.broadcastTopic?.let { topic ->
            val broadcast = link.subscribe(listOf(topic))
            if (broadcast is Outcome.Failure) log("broadcast subscribe failed: ${broadcast.error.code}")
        }
        _status.value = SessionStatus(SessionState.CONNECTED, error, endpoint, connId)
        _state.value = SessionState.CONNECTED
        _epoch.value += 1
    }

    private suspend fun goodbye(link: MqttLink, router: TopicRouter, connId: String, reason: String?) {
        if (reason != null) {
            val offline = OutboundMessage(
                topic = router.statusTopic,
                payload = statusPayloads.offline(connId, clock.nowMillis(), reason),
                qos = STATUS_QOS,
                retain = true,
                correlationData = null,
            )
            withTimeoutOrNull(GOODBYE_TIMEOUT_MS) { link.publish(offline) }
        }
        link.closeQuietly(log)
    }

    private fun publishStatus(state: SessionState, error: MqttError? = null, endpoint: String? = null) {
        _status.value = SessionStatus(state, error, endpoint ?: _status.value.endpoint.takeIf { error != null }, null)
        _state.value = state
    }

    private companion object {
        const val STATUS_QOS = 1
        const val STOP_REASON = "stop"
        const val RECONFIGURE_REASON = "reconfigure"
        const val GOODBYE_TIMEOUT_MS = 3_000L
    }
}

/** Адрес, к которому идёт подключение: mTLS-листенер, если он выбран, иначе парольный. */
private fun endpointOf(s: BrokerSettings) = s.mtls?.let { "${it.host}:${it.port}" } ?: "${s.host}:${s.port}"

/** Изоляция итерации цикла (решение 175): `null` — без сбоя; в причину попадает только класс исключения. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // изоляция итерации (канон 78)
private suspend fun isolatedIteration(block: suspend () -> Unit): MqttError.Internal? =
    try {
        block()
        null
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        MqttError.Internal(e::class.java.simpleName)
    } catch (e: Exception) {
        MqttError.Internal(e::class.java.simpleName.ifEmpty { "unknown" })
    }

@Suppress("TooGenericExceptionCaught", "SwallowedException") // закрытие клиента не должно ронять цикл
private suspend fun MqttLink.closeQuietly(log: (String) -> Unit) {
    try {
        close()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
    } catch (e: Exception) {
        log("close failed: ${e::class.java.simpleName}")
    }
}
