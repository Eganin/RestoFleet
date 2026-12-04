package ru.restofleet.console.feature.restaurants.component

import androidx.compose.runtime.Composable
import com.arkivanov.decompose.ComponentContext
import ru.restofleet.console.core.decompose.ContentComponent
import ru.restofleet.console.core.decompose.retainedViewModel
import ru.restofleet.console.feature.restaurants.ui.RestaurantsContainer
import ru.restofleet.console.feature.restaurants.ui.api.IRestaurantCardRouter
import ru.restofleet.console.feature.restaurants.ui.api.IRestaurantsRouter
import ru.restofleet.console.feature.restaurants.ui.card.RestaurantCardContainer
import ru.restofleet.console.feature.restaurants.ui.card.RestaurantCardViewModel
import ru.restofleet.console.feature.restaurants.ui.viewmodel.RestaurantsViewModel

sealed interface RestaurantsOutput {
    /** Выбран ресторан в списке: родитель решает, что показать (Android — устройства, Desktop — карточку). */
    data class OpenRestaurant(val restaurantId: String, val name: String) : RestaurantsOutput

    /** «Добавить ресторан» (Desktop). */
    data object CreateRestaurant : RestaurantsOutput

    /** Из карточки: устройства ресторана. */
    data class OpenRestaurantDevices(val restaurantId: String, val name: String) : RestaurantsOutput
}

class RestaurantsComponent(
    componentContext: ComponentContext,
    createViewModel: (IRestaurantsRouter) -> RestaurantsViewModel,
    private val output: (RestaurantsOutput) -> Unit,
) : ContentComponent, ComponentContext by componentContext {
    private val router = object : IRestaurantsRouter {
        override fun openRestaurant(restaurantId: String, name: String) =
            output(RestaurantsOutput.OpenRestaurant(restaurantId, name))

        override fun createRestaurant() = output(RestaurantsOutput.CreateRestaurant)
    }
    private val viewModel = retainedViewModel { createViewModel(router) }

    @Composable
    override fun Content() {
        RestaurantsContainer(viewModel)
    }
}

/** Карточка ресторана; [extra] — слот родителя (команды ресторану), фича о его содержимом не знает. */
class RestaurantCardComponent(
    componentContext: ComponentContext,
    createViewModel: (IRestaurantCardRouter) -> RestaurantCardViewModel,
    private val extra: ContentComponent?,
    private val output: (RestaurantsOutput) -> Unit,
) : ContentComponent, ComponentContext by componentContext {
    private val router = object : IRestaurantCardRouter {
        override fun openDevices(restaurantId: String, name: String) =
            output(RestaurantsOutput.OpenRestaurantDevices(restaurantId, name))
    }
    private val viewModel = retainedViewModel { createViewModel(router) }

    @Composable
    override fun Content() {
        RestaurantCardContainer(viewModel) { extra?.Content() }
    }
}

/** [editable] — экран умеет создавать рестораны (Desktop, FR-CN-15). */
fun interface RestaurantsComponentFactory {
    fun create(componentContext: ComponentContext, editable: Boolean, output: (RestaurantsOutput) -> Unit): ContentComponent
}

/** [restaurantId] `null` — создание нового ресторана. */
fun interface RestaurantCardComponentFactory {
    fun create(
        componentContext: ComponentContext,
        restaurantId: String?,
        extra: ContentComponent?,
        output: (RestaurantsOutput) -> Unit,
    ): ContentComponent
}
