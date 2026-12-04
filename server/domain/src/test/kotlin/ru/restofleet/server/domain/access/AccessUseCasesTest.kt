package ru.restofleet.server.domain.access

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.access.usecase.CheckDeviceAccess
import ru.restofleet.server.domain.access.usecase.ResolvePrincipal
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Outcome

class AccessUseCasesTest {
    private val w = World()
    private val resolve = ResolvePrincipal(w.userRestaurants, w.tx, w.clock)
    private val check = CheckDeviceAccess(w.devices, w.tx)

    @Test
    fun observerGetsRestaurantsFromDbWithCache() = runTest {
        w.seed { it.copy(userRestaurants = mapOf("u-1" to setOf(RestaurantId("r-1")))) }

        val first = resolve("u-1", "obs", "observer")
        w.seed { it.copy(userRestaurants = mapOf("u-1" to setOf(RestaurantId("r-2")))) }
        val cached = resolve("u-1", "obs", "observer")
        w.clock.now += 30_000
        val fresh = resolve("u-1", "obs", "observer")

        assertThat(first?.restaurantIds).containsExactly(RestaurantId("r-1"))
        assertThat(cached?.restaurantIds).containsExactly(RestaurantId("r-1"))
        assertThat(fresh?.restaurantIds).containsExactly(RestaurantId("r-2"))
    }

    @Test
    fun adminAndSupportHaveNoRestaurantListAndUnknownRoleIsRejected() = runTest {
        assertThat(resolve("u-2", "admin", "admin")).isEqualTo(Principal("u-2", "admin", Role.ADMIN))
        assertThat(resolve("u-3", "support", "support")?.role).isEqualTo(Role.SUPPORT)
        assertThat(resolve("u-4", "x", "root")).isNull()
        assertThat(resolve("u-4", "x", null)).isNull()
    }

    @Test
    fun foreignDeviceIsNotFoundForObserver() = runTest {
        w.restaurant("r-1")
        w.device("d-1", restaurantId = "r-1")
        w.device("d-2", restaurantId = "r-2")
        val scope = RestaurantScope.Only(setOf(RestaurantId("r-1")))

        assertThat(check(World.deviceId("d-1"), scope)).isEqualTo(Outcome.Success(Unit))
        assertThat(check(World.deviceId("d-2"), scope))
            .isEqualTo(Outcome.Failure(ServerError.NotFound("device", "d-2")))
        assertThat(check(World.deviceId("d-9"), scope)).isInstanceOf(Outcome.Failure::class.java)
        assertThat(check(World.deviceId("d-9"), RestaurantScope.All)).isEqualTo(Outcome.Success(Unit))
    }
}
