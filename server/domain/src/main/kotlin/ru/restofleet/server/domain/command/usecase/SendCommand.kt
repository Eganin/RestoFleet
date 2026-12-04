package ru.restofleet.server.domain.command.usecase

import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.server.domain.command.CommandConfirmations
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.command.Command
import ru.restofleet.server.domain.command.CommandReasons
import ru.restofleet.server.domain.command.CommandRepository
import ru.restofleet.server.domain.command.CommandRequest
import ru.restofleet.server.domain.command.CommandStatus
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.MessagePublisher
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome

/**
 * Команда устройству (FR-BE-40). Команда записывается `queued` с `expiresAt = now + ttl`, после commit публикуется
 * `cmd/req` (Response Topic, Correlation Data = `cmdId`, Message Expiry = ttl). Офлайн-устройству брокер доставит
 * её при подключении (постоянная сессия, FR-BR-07). Отказ брокера: команда завершается `failed/broker_unavailable`
 * (реш. 238), результат — [ServerError.BrokerUnavailable].
 */
@Suppress("LongParameterList")
class SendCommand(
    private val devices: DeviceRepository,
    private val commands: CommandRepository,
    private val publisher: MessagePublisher,
    private val audit: AuditTrail,
    private val confirmations: CommandConfirmations,
    private val tx: TransactionRunner,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    /**
     * [confirmToken] — `X-RF-Confirm` (реш. 613): опасная команда без него — [ServerError.ConfirmationRequired]
     * (токен сохранён отдельной транзакцией), с ним — проверка и погашение в транзакции отправки.
     */
    suspend operator fun invoke(
        request: CommandRequest,
        actor: AuditActor = AuditActor.SYSTEM,
        confirmToken: String? = null,
    ): Outcome<Command, ServerError> {
        val invalid = when {
            !CommandRequest.TYPE.matches(request.type) -> ServerError.Validation("type", "invalid")
            request.ttlSec !in CommandRequest.TTL_SEC -> ServerError.Validation("ttlSec", "out_of_range")
            else -> null
        }
        val dangerous = request.type in CommandRequest.DANGEROUS
        val target = CommandConfirmations.deviceTarget(request.deviceId.value)
        return when {
            invalid != null -> Outcome.Failure(invalid)
            dangerous && confirmToken == null -> Outcome.Failure(
                tx.inTransaction {
                    deviceError(request.deviceId)
                        ?: confirmations.issue(actor, target, request.type, request.params)
                },
            )
            else -> store(request, actor, confirmToken?.takeIf { dangerous }, target)
        }
    }

    private suspend fun store(
        request: CommandRequest,
        actor: AuditActor,
        confirmToken: String?,
        target: String,
    ): Outcome<Command, ServerError> {
        val stored = tx.transactional<Command, ServerError> {
            val rejected = deviceError(request.deviceId)
                ?: confirmToken?.let { confirmations.consume(actor, target, request.type, request.params, it) }
            if (rejected != null) return@transactional Outcome.Failure(rejected)
            val now = clock.nowMillis()
            val command = Command(
                cmdId = "$CMD_PREFIX${ids.newId()}",
                deviceId = request.deviceId,
                type = request.type,
                params = request.params,
                status = CommandStatus.QUEUED,
                createdAt = now,
                expiresAt = now + request.ttlSec * MS_PER_SEC,
                deliveredAt = null,
                finishedAt = null,
                result = null,
                reason = null,
            )
            commands.insert(command)
            audit.record(
                actor, AuditActions.COMMAND_SEND, AuditObjects.COMMAND, command.cmdId,
                "${command.type} → ${request.deviceId.value}",
                AuditTrail.details("deviceId" to request.deviceId.value, "type" to command.type),
            )
            Outcome.Success(command)
        }
        return if (stored is Outcome.Success) publish(stored.value) else stored
    }

    private suspend fun deviceError(id: DeviceId): ServerError? {
        val device = devices.findById(id)
        return when {
            device == null -> ServerError.NotFound("device", id.value)
            device.isDecommissioned -> ServerError.DeviceDecommissioned(id.value)
            else -> null
        }
    }

    private suspend fun publish(command: Command): Outcome<Command, ServerError> =
        when (val published = publisher.publishCommand(command)) {
            is Outcome.Success -> Outcome.Success(command)
            is Outcome.Failure -> {
                tx.inTransaction {
                    commands.findForUpdate(command.cmdId)
                        ?.takeIf { it.status == CommandStatus.QUEUED }
                        ?.let {
                            commands.update(
                                it.copy(
                                    status = CommandStatus.FAILED,
                                    finishedAt = clock.nowMillis(),
                                    reason = CommandReasons.BROKER_UNAVAILABLE,
                                ),
                            )
                        }
                }
                published
            }
        }

    private companion object {
        const val CMD_PREFIX = "c-"
        const val MS_PER_SEC = 1_000L
    }
}
