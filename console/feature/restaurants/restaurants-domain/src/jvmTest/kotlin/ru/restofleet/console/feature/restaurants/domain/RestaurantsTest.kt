package ru.restofleet.console.feature.restaurants.domain

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

class RestaurantsTest {
    private val all = listOf(
        Restaurant("1", "MSK-01", "Северная кухня", "Москва", "ул. Учебная, 10"),
        Restaurant("2", "SPB-02", "Пять специй", "Санкт-Петербург", "Невский, 1"),
    )

    @Test
    fun `search table`() {
        val filter = FilterRestaurants()
        assertThat(filter(all, "")).isEqualTo(all)
        assertThat(filter(all, "   ")).isEqualTo(all)
        assertThat(filter(all, "северная").map { it.id }).containsExactly("1")
        assertThat(filter(all, "SPB").map { it.id }).containsExactly("2")
        assertThat(filter(all, "москва").map { it.id }).containsExactly("1")
        assertThat(filter(all, "невск").map { it.id }).containsExactly("2")
        assertThat(filter(all, "zzz")).isEmpty()
    }

    @Test
    fun `load passes through the repository result`() = runTest {
        val repo = FakeRestaurantsRepository(all)
        assertThat(LoadRestaurants(repo)()).isEqualTo(Outcome.Success(all))
        repo.listResult = Outcome.Failure(ConsoleError.Network)
        assertThat(LoadRestaurants(repo)()).isEqualTo(Outcome.Failure(ConsoleError.Network))
    }

    @Test
    fun `load one restaurant and observe changes`() = runTest {
        val repo = FakeRestaurantsRepository(all)
        assertThat(LoadRestaurant(repo)("2")).isEqualTo(Outcome.Success(all[1]))
        assertThat(LoadRestaurant(repo)("zz")).isEqualTo(Outcome.Failure(ConsoleError.NotFound))

        ObserveRestaurantChanges(repo)().test {
            repo.changeEvents.emit(Unit)
            assertThat(awaitItem()).isEqualTo(Unit)
        }
    }

    @Test
    fun `an empty patch is empty and any field makes it non-empty`() {
        assertThat(RestaurantPatch().isEmpty).isTrue()
        assertThat(RestaurantPatch(name = "x").isEmpty).isFalse()
        assertThat(RestaurantPatch(city = "x").isEmpty).isFalse()
        assertThat(RestaurantPatch(address = "x").isEmpty).isFalse()
        assertThat(RestaurantPatch(timezone = "x").isEmpty).isFalse()
    }
}
