package ru.restofleet.server.domain.auth

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.access.usecase.ResolvePrincipal
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.auth.usecase.DisableUser
import ru.restofleet.server.domain.auth.usecase.Login
import ru.restofleet.server.domain.auth.usecase.RefreshSession
import ru.restofleet.server.domain.auth.usecase.UpsertUser
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Outcome

/**
 * Жизненный цикл прав пользователя (RV-1, RV-2, RV-3; реш. 767): роль и блокировка читаются из БД (кэш 30 с), смена
 * пароля или роли и блокировка отзывают сессии и выпущенные раньше access-токены, изменения пользователя — в аудите.
 */
class UserLifecycleTest {
    private val w = World()
    private val upsert =
        UpsertUser(w.users, w.userRestaurants, w.restaurants, w.refreshTokens, w.hasher, w.audit, w.tx, w.ids, w.clock)
    private val disable = DisableUser(w.users, w.refreshTokens, w.audit, w.tx, w.clock)
    private val login = Login(w.users, w.sessionIssuer, w.hasher, w.tx, w.clock, w.audit)
    private val refresh =
        RefreshSession(w.refreshTokens, w.users, w.sessionIssuer, w.digest, w.tx, w.clock, w.authSettings, w.bus)
    private val resolve = ResolvePrincipal(w.users, w.userRestaurants, w.tx, w.clock)
    private val password = "correct horse battery"

    private suspend fun created(login: String = "support", role: Role = Role.SUPPORT): User =
        (upsert(login, password, role) as Outcome.Success).value

    private suspend fun signIn(login: String = "support") = (login(login, password) as Outcome.Success).value

    private fun activeTokens(userId: String) = w.db.state.refreshTokens.values.count {
        it.userId == userId && it.revokedAt == null
    }

    @Test
    fun principalComesFromTheDatabaseRoleBlockAndSessionEpochWithinTheCacheWindow() = runTest {
        val user = created()
        val issuedAt = w.clock.now

        assertThat(resolve(user.id, "support", "support", issuedAt)?.role).isEqualTo(Role.SUPPORT)
        // Роль в токене не та, что в БД (понижен/повышен), — 401 (после истечения кэша 30 с)
        w.clock.now += 1_000
        upsert("support", password, Role.OBSERVER)
        assertThat(resolve(user.id, "support", "support", issuedAt)?.role).isEqualTo(Role.SUPPORT)
        w.clock.now += 30_000
        assertThat(resolve(user.id, "support", "support", issuedAt)).isNull()
        assertThat(resolve(user.id, "support", "observer", w.clock.now)?.role).isEqualTo(Role.OBSERVER)
        assertThat(resolve("u-missing", "x", "admin", w.clock.now)).isNull()
    }

    @Test
    fun passwordOrRoleChangeRevokesSessionsAndOlderAccessTokensButARepeatedUpsertDoesNot() = runTest {
        val user = created()
        signIn()
        val beforeChange = w.clock.now

        w.clock.now += 1_000
        upsert("support", password, Role.SUPPORT)
        assertWithMessage("same password and role").that(activeTokens(user.id)).isEqualTo(1)

        w.clock.now += 1_000
        upsert("support", "another long password", Role.SUPPORT)
        assertWithMessage("password changed").that(activeTokens(user.id)).isEqualTo(0)
        w.clock.now += 31_000
        assertThat(resolve(user.id, "support", "support", beforeChange)).isNull()
        assertThat(resolve(user.id, "support", "support", w.clock.now)).isNotNull()

        (login("support", "another long password") as Outcome.Success).value
        w.clock.now += 1_000
        upsert("support", "another long password", Role.ADMIN)
        assertWithMessage("role changed").that(activeTokens(user.id)).isEqualTo(0)
    }

    @Test
    fun disabledUserCannotLoginRefreshOrUseAnAccessTokenAndUpsertEnablesAgain() = runTest {
        val user = created()
        val tokens = signIn()
        w.clock.now += 1_000

        assertThat(disable("support")).isEqualTo(Outcome.Success(Unit))
        w.clock.now += 31_000

        assertThat(login("support", password)).isEqualTo(Outcome.Failure(ServerError.Unauthorized))
        assertThat(refresh(tokens.refreshToken)).isEqualTo(Outcome.Failure(ServerError.Unauthorized))
        assertThat(resolve(user.id, "support", "support", w.clock.now)).isNull()
        assertThat(disable("nobody")).isEqualTo(Outcome.Failure(ServerError.NotFound("user", "nobody")))

        upsert("support", password, Role.SUPPORT)
        assertThat(login("support", password)).isInstanceOf(Outcome.Success::class.java)
    }

    @Test
    fun userChangesAreAuditedWithoutThePassword() = runTest {
        w.restaurant("r-1", code = "MSK-01")
        created()
        upsert("obs", password, Role.OBSERVER, listOf("MSK-01"))
        w.clock.now += 1_000
        upsert("support", "another long password", Role.SUPPORT)
        disable("obs")

        val records = w.db.state.audit.filter { it.objectType == "user" }
        assertThat(records.map { it.action }).containsExactly(
            AuditActions.USER_UPSERT, AuditActions.USER_UPSERT, AuditActions.USER_UPSERT, AuditActions.USER_DISABLE,
        ).inOrder()
        val details = records.map { it.details.toString() }
        assertThat(details[1]).contains("observer")
        assertThat(details[1]).contains("MSK-01")
        assertThat(details[2]).contains("passwordChanged")
        details.forEach { assertThat(it).doesNotContain(password) }
        assertThat(records.all { it.actor.login == "system" }).isTrue()
        assertThat(w.db.state.userRestaurants.values.flatten()).containsExactly(RestaurantId("r-1"))
    }
}
