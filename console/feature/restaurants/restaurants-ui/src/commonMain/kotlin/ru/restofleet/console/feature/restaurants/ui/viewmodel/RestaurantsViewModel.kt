package ru.restofleet.console.feature.restaurants.ui.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.restaurants.domain.LoadRestaurants
import ru.restofleet.console.feature.restaurants.domain.ObserveRestaurantChanges
import ru.restofleet.console.feature.restaurants.ui.api.IRestaurantsRouter
import ru.restofleet.console.feature.restaurants.ui.viewmodel.mapper.RestaurantsUiStateMapper
import ru.restofleet.shared.kernel.Outcome

/**
 * Список ресторанов. [editable] — экран умеет создавать рестораны (Desktop); кнопка «Добавить» видна при праве
 * `restaurant.write`. Список перезагружается после создания и правки (`changes`).
 */
class RestaurantsViewModel(
    private val loadRestaurants: LoadRestaurants,
    observeChanges: ObserveRestaurantChanges,
    observePermissions: ObservePermissions,
    private val router: IRestaurantsRouter,
    private val editable: Boolean,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<RestaurantsSession, RestaurantsUiState, RestaurantsIntent, RestaurantsAction, RestaurantsEffect>(
    store = MviStore(RestaurantsSession(), RestaurantsReducer(), RestaurantsUiStateMapper()::map),
    scope = scope,
) {
    init {
        scope.launch { observeChanges().collect { load() } }
        scope.launch {
            observePermissions().collect { reduce(RestaurantsAction.CanAddChanged(editable && it.has(Rights.RESTAURANT_WRITE))) }
        }
        load()
    }

    override fun onIntent(intent: RestaurantsIntent) {
        when (intent) {
            is RestaurantsIntent.User.SearchChanged -> reduce(RestaurantsAction.QueryChanged(intent.query))
            RestaurantsIntent.User.Refresh -> load()
            is RestaurantsIntent.User.Open ->
                state.all.firstOrNull { it.id == intent.restaurantId }?.let { router.openRestaurant(it.id, it.name) }
            RestaurantsIntent.User.Add -> if (state.canAdd) router.createRestaurant()
        }
    }

    private fun load() {
        reduce(RestaurantsAction.LoadStarted)
        scope.launch {
            when (val result = loadRestaurants()) {
                is Outcome.Success -> reduce(RestaurantsAction.Loaded(result.value))
                is Outcome.Failure -> reduce(RestaurantsAction.LoadFailed(result.error))
            }
        }
    }
}
