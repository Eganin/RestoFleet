package ru.restofleet.console.feature.commands.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

/**
 * Команды консоли (FR-CN-07). [wire] — значение поля `type` в API. [dangerous] — опасные команды (реш. 613): их
 * отправляет только admin и только после двухшагового подтверждения; список совпадает с `CommandTypes.DANGEROUS`.
 */
enum class CommandType(val wire: String, val params: List<String>, val needsDeviceOwner: Boolean, val dangerous: Boolean = false) {
    Ping("ping", emptyList(), false),
    ShowMessage("show_message", listOf("text"), false),
    CollectDiagnostics("collect_diagnostics", emptyList(), false),
    LaunchApp("launch_app", listOf("pkg"), false),
    Reboot("reboot", emptyList(), true, dangerous = true),
    LockTask("lock_task", listOf("pkg"), true, dangerous = true),
    UnlockTask("unlock_task", emptyList(), true, dangerous = true),
    InstallUpdate("install_update", listOf("package", "url", "sha256"), true, dangerous = true),
    ;

    companion object {
        fun fromWire(wire: String): CommandType? = entries.firstOrNull { it.wire == wire }
    }
}

/** Причина, по которой команда выключена; `null` в [CommandSpec.disabled] — доступна. */
enum class Disabled { NeedsDeviceOwner, NotInThisStage, NoRights, AdminOnly }

data class CommandSpec(val type: CommandType, val disabled: Disabled?) {
    val enabled: Boolean get() = disabled == null
}

/**
 * Какие команды доступны устройству. Недоступные видны, но выключены с объяснением (решение макета FR-CN-07):
 * `reboot` и киоск требуют Device Owner; установка и закрепление имеют параметры (url, sha256), которых в консоли нет.
 * Права пользователя накладываются отдельно — [withRights].
 */
class AvailableCommands {
    operator fun invoke(mode: String?): List<CommandSpec> = CommandType.entries.map { type ->
        val deviceOwner = mode == MODE_DEVICE_OWNER
        CommandSpec(
            type,
            when {
                !type.needsDeviceOwner -> null
                !deviceOwner -> Disabled.NeedsDeviceOwner
                type in DEFERRED -> Disabled.NotInThisStage
                else -> null
            },
        )
    }

    /** Накладывает права: без `command.send` выключено всё, опасные — без `command.send_dangerous` (реш. 613). */
    fun withRights(specs: List<CommandSpec>, canSend: Boolean, canSendDangerous: Boolean): List<CommandSpec> =
        specs.map { it.copy(disabled = it.disabled ?: denial(it.type, canSend, canSendDangerous)) }

    companion object {
        const val MODE_DEVICE_OWNER = "device_owner"
        private val DEFERRED = setOf(CommandType.LockTask, CommandType.InstallUpdate)

        /** Причина отказа по правам; `null` — права есть. */
        fun denial(type: CommandType, canSend: Boolean, canSendDangerous: Boolean): Disabled? = when {
            !canSend -> Disabled.NoRights
            type.dangerous && !canSendDangerous -> Disabled.AdminOnly
            else -> null
        }
    }
}

enum class CommandState(val wire: String, val final: Boolean) {
    Queued("queued", false),
    Delivered("delivered", false),
    Succeeded("succeeded", true),
    Failed("failed", true),
    Unsupported("unsupported", true),
    Expired("expired", true),
    ;

    companion object {
        /** Неизвестный статус считается неоконченным: опрос продолжится до таймаута. */
        fun fromWire(wire: String): CommandState = entries.firstOrNull { it.wire == wire } ?: Queued
    }
}

data class CommandRecord(
    val cmdId: String,
    val type: String,
    val state: CommandState,
    val createdAt: Long,
    val deliveredAt: Long?,
    val finishedAt: Long?,
    val reason: String?,
    val result: Map<String, String>,
)

/** Что нужно подтвердить: сводка от сервера и одноразовый токен (реш. 613). Токен — секрет: в `toString` не попадает. */
data class Confirmation(val token: String, val summary: String, val expiresAt: Long) {
    override fun toString(): String = "Confirmation(token=***, expiresAt=$expiresAt)"
}

/** Ответ на отправку: принята или нужно подтверждение (HTTP 428). */
sealed interface Dispatch<out T> {
    data class Accepted<T>(val value: T) : Dispatch<T>

    data class NeedsConfirmation(val confirmation: Confirmation) : Dispatch<Nothing>
}

/** Устройство для карточки: режим (Device Owner) и имя, которое вводят при подтверждении опасной команды. */
data class DeviceInfo(val mode: String?, val name: String)

interface CommandsRepository {
    suspend fun device(deviceId: String): Outcome<DeviceInfo, ConsoleError>

    /** [confirmToken] — токен подтверждения, его повторная отправка с заголовком (реш. 613). */
    suspend fun send(
        deviceId: String,
        type: CommandType,
        params: Map<String, String>,
        confirmToken: String? = null,
    ): Outcome<Dispatch<CommandRecord>, ConsoleError>

    suspend fun history(deviceId: String, limit: Int): Outcome<List<CommandRecord>, ConsoleError>

    suspend fun status(cmdId: String): Outcome<CommandRecord, ConsoleError>
}
