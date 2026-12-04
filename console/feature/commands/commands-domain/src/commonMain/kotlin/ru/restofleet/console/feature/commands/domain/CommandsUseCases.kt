package ru.restofleet.console.feature.commands.domain

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/** Устройство, его команды и история — один запрос экрана. */
data class CommandsOverview(val device: DeviceInfo, val specs: List<CommandSpec>, val history: List<CommandRecord>)

class LoadCommandsOverview(private val repository: CommandsRepository, private val available: AvailableCommands) {
    suspend operator fun invoke(deviceId: String): Outcome<CommandsOverview, ConsoleError> =
        when (val device = repository.device(deviceId)) {
            is Outcome.Failure -> device
            is Outcome.Success -> when (val history = repository.history(deviceId, HISTORY_LIMIT)) {
                is Outcome.Failure -> history
                is Outcome.Success ->
                    Outcome.Success(CommandsOverview(device.value, available(device.value.mode), history.value))
            }
        }

    companion object {
        const val HISTORY_LIMIT = 20
    }
}

/** Обязательные параметры проверяются до запроса, пустые значения не отправляются; лишние ключи отбрасываются. */
internal fun cleanParams(type: CommandType, params: Map<String, String>): Outcome<Map<String, String>, ConsoleError> {
    val clean = params.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
    val missing = type.params.firstOrNull { it !in clean }
    return if (missing != null) {
        Outcome.Failure(ConsoleError.InvalidInput(missing, "empty"))
    } else {
        Outcome.Success(clean.filterKeys { it in type.params })
    }
}

/**
 * Отправка. Опасная команда первым запросом получает [Dispatch.NeedsConfirmation]; после подтверждения тот же
 * вызов повторяется с [confirmToken] (реш. 613).
 */
class SendCommand(private val repository: CommandsRepository) {
    suspend operator fun invoke(
        deviceId: String,
        type: CommandType,
        params: Map<String, String>,
        confirmToken: String? = null,
    ): Outcome<Dispatch<CommandRecord>, ConsoleError> = when (val clean = cleanParams(type, params)) {
        is Outcome.Failure -> clean
        is Outcome.Success -> repository.send(deviceId, type, clean.value, confirmToken)
    }
}

/**
 * Опрос статуса раз в 2 с до итогового состояния или 60 с (FR-CN-07). Каждое наблюдение отдаётся потоком;
 * ошибка одного запроса не прерывает опрос — он продолжается до таймаута.
 */
class TrackCommand(private val repository: CommandsRepository, private val clock: Clock) {
    operator fun invoke(cmdId: String): Flow<CommandRecord> = flow {
        val deadline = clock.nowMillis() + TIMEOUT_MS
        while (true) {
            val record = (repository.status(cmdId) as? Outcome.Success)?.value
            if (record != null) emit(record)
            if (record?.state?.final == true || clock.nowMillis() >= deadline) break
            delay(INTERVAL_MS)
        }
    }

    companion object {
        const val INTERVAL_MS = 2_000L
        const val TIMEOUT_MS = 60_000L
    }
}

class RefreshHistory(private val repository: CommandsRepository) {
    suspend operator fun invoke(deviceId: String): Outcome<List<CommandRecord>, ConsoleError> =
        repository.history(deviceId, LoadCommandsOverview.HISTORY_LIMIT)
}

/** Имя устройства (или ресторана) введено верно: без учёта регистра и пробелов по краям; пустое имя не совпадает. */
fun confirmationMatches(input: String, expected: String): Boolean =
    expected.isNotBlank() && input.trim().equals(expected.trim(), ignoreCase = true)
