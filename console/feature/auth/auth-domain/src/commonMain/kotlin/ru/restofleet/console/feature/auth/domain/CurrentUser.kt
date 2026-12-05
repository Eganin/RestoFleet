package ru.restofleet.console.feature.auth.domain

import kotlinx.coroutines.flow.Flow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

/** Текущий пользователь (`GET /me`): логин, роль и права; политику «роль → права» консоль не дублирует (реш. 612). */
data class CurrentUser(val login: String, val role: String, val permissions: Set<String>)

interface CurrentUserRepository {
    /** Текущий пользователь; `null` — не загружен или сессии нет. */
    val user: Flow<CurrentUser?>

    suspend fun load(): Outcome<CurrentUser, ConsoleError>

    /** Забывает пользователя и его права (выход, потеря сессии). */
    fun clear()
}

class ObserveCurrentUser(private val repository: CurrentUserRepository) {
    operator fun invoke(): Flow<CurrentUser?> = repository.user
}

/**
 * Синхронизирует права с сессией: после входа или восстановления грузит `GET /me`, при выходе стирает. Ошибка
 * загрузки не прерывает вход: права остаются пустыми (запрещено всё), следующий вход или восстановление повторит.
 */
class SyncCurrentUser(private val repository: CurrentUserRepository) {
    suspend operator fun invoke(loggedIn: Boolean) {
        if (loggedIn) repository.load() else repository.clear()
    }
}
