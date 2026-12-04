package ru.restofleet.console.feature.auth.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.UserPermissions
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.feature.auth.domain.CurrentUser
import ru.restofleet.console.feature.auth.domain.CurrentUserRepository
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.MeDto

/** `GET /me`. Клиент — с токеном (AUTHORIZED). */
class MeApi(private val client: HttpClient) {
    suspend fun me(): Outcome<MeDto, ConsoleError> = apiCall { client.get(ConsolePaths.ME) }
}

/** Права пользователя: после загрузки попадают в [UserPermissions], откуда их читают все фичи. */
class CurrentUserRepositoryImpl(
    private val api: MeApi,
    private val permissions: UserPermissions,
) : CurrentUserRepository {
    private val state = MutableStateFlow<CurrentUser?>(null)
    override val user: Flow<CurrentUser?> = state

    override suspend fun load(): Outcome<CurrentUser, ConsoleError> =
        api.me().map { CurrentUser(it.login, it.role, it.permissions.toSet()) }.also { result ->
            when (result) {
                is Outcome.Success -> {
                    state.value = result.value
                    permissions.set(result.value.permissions)
                }
                // Нет ответа — запрещено всё (deny by default)
                is Outcome.Failure -> clear()
            }
        }

    override fun clear() {
        state.value = null
        permissions.clear()
    }
}
