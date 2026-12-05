package ru.restofleet.server.domain.command.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.command.Command
import ru.restofleet.server.domain.command.CommandConfirmations
import ru.restofleet.server.domain.command.CommandReasons
import ru.restofleet.server.domain.command.CommandRepository
import ru.restofleet.server.domain.command.CommandRequest
import ru.restofleet.server.domain.command.CommandStatus
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.command.GroupCommandRepository
import ru.restofleet.server.domain.command.GroupCommandRequest
import ru.restofleet.server.domain.command.GroupCommandView
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.MessagePublisher
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome

/**
 * Групповая команда ресторана (FR-BE-42, реш. 614): строка `commands` (`queued`, `group_id`,
 * `cmdId = <groupId>:<deviceId>`) на каждое активное устройство ресторана с подходящей ролью, затем — **одна**
 * публикация в `rf/v1/rest/{id}/broadcast` после commit. Отказ брокера — строки группы `failed/broker_unavailable`.
 * Опасная команда — с подтверждением (как одиночная, цель `restaurant:<id>`).
 */
@Suppress("LongParameterList")
class SendGroupCommand(
    private val restaurants: RestaurantRepository,
    private val devices: DeviceRepository,
    private val commands: CommandRepository,
    private val groups: GroupCommandRepository,
    private val publisher: MessagePublisher,
    private val confirmations: CommandConfirmations,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        request: GroupCommandRequest,
        actor: AuditActor,
        confirmToken: String? = null,
    ): Outcome<GroupCommandView, ServerError> {
        val invalid = when {
            !CommandRequest.TYPE.matches(request.type) -> ServerError.Validation("type", "invalid")
            request.ttlSec !in CommandRequest.TTL_SEC -> ServerError.Validation("ttlSec", "out_of_range")
            else -> null
        }
        val dangerous = request.type in CommandRequest.DANGEROUS
        val target = CommandConfirmations.restaurantTarget(request.restaurantId.value)
        return when {
            invalid != null -> Outcome.Failure(invalid)
            dangerous && confirmToken == null -> Outcome.Failure(
                tx.inTransaction {
                    restaurantError(request) ?: confirmations.issue(
                        actor, target, request.type, request.params, qualifier(request),
                        "${rolesText(request)}; ${targetsOf(request).size} устр.",
                    )
                },
            )
            else -> send(request, actor, confirmToken?.takeIf { dangerous }, target)
        }
    }

    private suspend fun send(
        request: GroupCommandRequest,
        actor: AuditActor,
        confirmToken: String?,
        target: String,
    ): Outcome<GroupCommandView, ServerError> {
        val stored = tx.transactional<Pair<GroupCommandView, Long>, ServerError> {
            val rejected = restaurantError(request)
                ?: confirmToken?.let {
                    confirmations.consume(actor, target, request.type, request.params, it, qualifier(request))
                }
            if (rejected != null) Outcome.Failure(rejected) else Outcome.Success(store(request, actor))
        }
        return when (stored) {
            is Outcome.Failure -> stored
            is Outcome.Success -> publish(stored.value.first, stored.value.second)
        }
    }

    private suspend fun targetsOf(request: GroupCommandRequest) =
        devices.list(DeviceFilter(restaurantId = request.restaurantId), PageRequest.of(MAX_DEVICES))
            .filter { !it.isDecommissioned && (request.roles.isEmpty() || it.role in request.roles) }

    /** Роли и срок определяют групповую команду наравне с типом и параметрами (RV-4, реш. 766). */
    private fun qualifier(request: GroupCommandRequest): String =
        "roles=${request.roles.map { it.code }.sorted().joinToString(",")};ttlSec=${request.ttlSec}"

    private fun rolesText(request: GroupCommandRequest): String =
        if (request.roles.isEmpty()) {
            "все роли"
        } else {
            "роли: ${request.roles.map { it.code }.sorted().joinToString(", ")}"
        }

    private suspend fun restaurantError(request: GroupCommandRequest): ServerError? =
        if (restaurants.findById(request.restaurantId) == null) {
            ServerError.NotFound("restaurant", request.restaurantId.value)
        } else {
            null
        }

    private suspend fun store(request: GroupCommandRequest, actor: AuditActor): Pair<GroupCommandView, Long> {
        val now = clock.nowMillis()
        val expiresAt = now + request.ttlSec * MS_PER_SEC
        val group = GroupCommand(
            id = "$GROUP_PREFIX${ids.newId()}",
            restaurantId = request.restaurantId,
            type = request.type,
            params = request.params,
            roles = request.roles,
            createdBy = actor.login,
            createdAt = now,
        )
        groups.insert(group)
        val targets = targetsOf(request)
        targets.forEach { device ->
            commands.insert(
                Command(
                    group.cmdIdFor(device.id), device.id, request.type, request.params, CommandStatus.QUEUED, now,
                    expiresAt, null, null, null, null, groupId = group.id,
                ),
            )
        }
        audit.record(
            actor, AuditActions.GROUP_COMMAND_SEND, AuditObjects.GROUP_COMMAND, group.id,
            "${request.type} → ресторан ${request.restaurantId.value}: ${targets.size} устройств",
            AuditTrail.details(
                "restaurantId" to request.restaurantId.value, "type" to request.type,
                "roles" to request.roles.joinToString(",") { it.code }, "total" to targets.size.toString(),
            ),
        )
        val counts = mapOf(CommandStatus.QUEUED to targets.size).filterValues { it > 0 }
        return GroupCommandView(group, targets.size, counts) to expiresAt
    }

    private suspend fun publish(view: GroupCommandView, expiresAt: Long): Outcome<GroupCommandView, ServerError> {
        if (view.total == 0) return Outcome.Success(view)
        return when (val published = publisher.publishGroupCommand(view.group, expiresAt)) {
            is Outcome.Success -> Outcome.Success(view)
            is Outcome.Failure -> {
                tx.inTransaction {
                    commands.listByGroup(view.group.id).filter { it.status == CommandStatus.QUEUED }.forEach {
                        commands.update(
                            it.copy(
                                status = CommandStatus.FAILED, finishedAt = clock.nowMillis(),
                                reason = CommandReasons.BROKER_UNAVAILABLE,
                            ),
                        )
                    }
                }
                published
            }
        }
    }

    private companion object {
        const val GROUP_PREFIX = "g-"
        const val MS_PER_SEC = 1_000L
        const val MAX_DEVICES = PageRequest.MAX_LIMIT
    }
}
