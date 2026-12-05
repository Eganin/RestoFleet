package ru.restofleet.console.feature.auth.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

class CurrentUserTest {
    private class FakeRepo : CurrentUserRepository {
        val state = MutableStateFlow<CurrentUser?>(null)
        var loads = 0
        var clears = 0
        override val user: Flow<CurrentUser?> = state
        override suspend fun load(): Outcome<CurrentUser, ConsoleError> {
            loads++
            val user = CurrentUser("u", "admin", setOf("device.read"))
            state.value = user
            return Outcome.Success(user)
        }
        override fun clear() {
            clears++
            state.value = null
        }
    }

    @Test
    fun `sync loads on login and clears on logout`() = runTest {
        val repo = FakeRepo()
        val sync = SyncCurrentUser(repo)

        sync(true)
        assertThat(repo.loads).isEqualTo(1)
        assertThat(ObserveCurrentUser(repo)().first()!!.permissions).containsExactly("device.read")

        sync(false)
        assertThat(repo.clears).isEqualTo(1)
        assertThat(ObserveCurrentUser(repo)().first()).isNull()
    }
}
