package ru.restofleet.console.feature.auth.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.UserPermissions
import ru.restofleet.console.core.testing.MockHttp
import ru.restofleet.console.core.testing.MockHttp.json
import ru.restofleet.shared.kernel.Outcome

class CurrentUserRepositoryTest {
    private val body = """{"userId":"u1","login":"ivanova","role":"support","restaurantIds":[],
        "permissions":["device.read","command.send"]}"""

    @Test
    fun `load fills user and permissions, clear removes them`() = runTest {
        val permissions = UserPermissions()
        var path = ""
        val repo = CurrentUserRepositoryImpl(MeApi(MockHttp.client { path = it.url.encodedPath; json(body) }), permissions)

        val result = repo.load() as Outcome.Success

        assertThat(path).isEqualTo("/api/v1/me")
        assertThat(result.value.role).isEqualTo("support")
        assertThat(permissions.current.value.has("command.send")).isTrue()

        repo.clear()
        assertThat(permissions.current.value.permissions).isEmpty()
    }

    @Test
    fun `failure denies everything`() = runTest {
        val permissions = UserPermissions().apply { set(listOf("device.read")) }
        val repo = CurrentUserRepositoryImpl(
            MeApi(MockHttp.client { respond("", HttpStatusCode.NotFound) }),
            permissions,
        )

        assertThat(repo.load()).isEqualTo(Outcome.Failure(ConsoleError.NotFound))
        assertThat(permissions.current.value.permissions).isEmpty()
    }
}
