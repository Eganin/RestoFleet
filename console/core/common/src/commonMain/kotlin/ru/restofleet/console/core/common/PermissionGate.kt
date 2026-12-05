package ru.restofleet.console.core.common

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Доступность действия в интерфейсе: скрыто, видно, но выключено (с объяснением), включено. */
enum class Access { Hidden, ReadOnly, Enabled }

/**
 * Чистая функция «права → видимость и доступность» (реш. 612, 623). Права приходят с сервера (`GET /me.permissions`);
 * таблицу «роль → права» консоль не дублирует.
 */
data class PermissionGate(val permissions: Set<String>) {
    fun has(code: String): Boolean = code in permissions

    fun hasAny(vararg codes: String): Boolean = codes.any { it in permissions }

    /** Раздел или экран виден, если есть право на чтение. */
    fun canSee(read: String?): Boolean = read == null || read in permissions

    /**
     * [read] — право на просмотр (нет — [Access.Hidden]), [write] — право на действие (нет — [Access.ReadOnly]).
     * Без права на чтение действие скрыто, даже если право на запись есть.
     */
    fun access(read: String?, write: String? = read): Access = when {
        !canSee(read) -> Access.Hidden
        write == null || write in permissions -> Access.Enabled
        else -> Access.ReadOnly
    }

    companion object {
        /** Права неизвестны (нет сессии или `GET /me` не ответил): всё запрещено. */
        val NONE = PermissionGate(emptySet())
    }
}

/** Права текущего пользователя на время сессии; пишет `auth-data` после `GET /me`, читают все фичи. */
class UserPermissions {
    private val state = MutableStateFlow(PermissionGate.NONE)
    val current: StateFlow<PermissionGate> = state

    fun set(permissions: Collection<String>) {
        state.value = PermissionGate(permissions.toSet())
    }

    fun clear() {
        state.value = PermissionGate.NONE
    }
}

/** Use case для ViewModel: права текущего пользователя потоком. */
class ObservePermissions(private val permissions: UserPermissions) {
    operator fun invoke(): Flow<PermissionGate> = permissions.current
}
