package ru.restofleet.console.feature.restaurants.component.di

import org.koin.core.qualifier.named
import org.koin.dsl.module
import ru.restofleet.console.core.common.TimeZones
import ru.restofleet.console.core.network.HttpQualifiers
import ru.restofleet.console.feature.restaurants.component.RestaurantCardComponent
import ru.restofleet.console.feature.restaurants.component.RestaurantCardComponentFactory
import ru.restofleet.console.feature.restaurants.component.RestaurantsComponent
import ru.restofleet.console.feature.restaurants.component.RestaurantsComponentFactory
import ru.restofleet.console.feature.restaurants.data.RestaurantsApi
import ru.restofleet.console.feature.restaurants.data.RestaurantsRepositoryImpl
import ru.restofleet.console.feature.restaurants.domain.CreateRestaurant
import ru.restofleet.console.feature.restaurants.domain.LoadRestaurant
import ru.restofleet.console.feature.restaurants.domain.LoadRestaurants
import ru.restofleet.console.feature.restaurants.domain.ObserveRestaurantChanges
import ru.restofleet.console.feature.restaurants.domain.RestaurantsRepository
import ru.restofleet.console.feature.restaurants.domain.SaveRestaurant
import ru.restofleet.console.feature.restaurants.domain.UpdateRestaurant
import ru.restofleet.console.feature.restaurants.domain.ValidateRestaurant
import ru.restofleet.console.feature.restaurants.ui.card.RestaurantCardViewModel
import ru.restofleet.console.feature.restaurants.ui.viewmodel.RestaurantsViewModel

val restaurantsModule = module {
    single { RestaurantsApi(get(named(HttpQualifiers.AUTHORIZED))) }
    single<RestaurantsRepository> { RestaurantsRepositoryImpl(get()) }
    factory { LoadRestaurants(get()) }
    factory { LoadRestaurant(get()) }
    factory { ObserveRestaurantChanges(get()) }
    factory { ValidateRestaurant(TimeZones::isKnown) }
    factory { CreateRestaurant(get(), get()) }
    factory { UpdateRestaurant(get(), get()) }
    factory { SaveRestaurant(get(), get()) }
    single<RestaurantsComponentFactory> {
        RestaurantsComponentFactory { context, editable, output ->
            RestaurantsComponent(context, { router -> RestaurantsViewModel(get(), get(), get(), router, editable) }, output)
        }
    }
    single<RestaurantCardComponentFactory> {
        RestaurantCardComponentFactory { context, restaurantId, extra, output ->
            RestaurantCardComponent(
                context,
                { router -> RestaurantCardViewModel(restaurantId, get(), get(), get(), router) },
                extra,
                output,
            )
        }
    }
}
