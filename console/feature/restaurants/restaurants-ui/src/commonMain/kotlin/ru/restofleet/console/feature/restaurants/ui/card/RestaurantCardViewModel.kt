package ru.restofleet.console.feature.restaurants.ui.card

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.restaurants.domain.LoadRestaurant
import ru.restofleet.console.feature.restaurants.domain.RestaurantForm
import ru.restofleet.console.feature.restaurants.domain.SaveResult
import ru.restofleet.console.feature.restaurants.domain.SaveRestaurant
import ru.restofleet.console.feature.restaurants.ui.api.IRestaurantCardRouter
import ru.restofleet.shared.kernel.Outcome

/**
 * Карточка ресторана: просмотр и правка (admin, support), создание — когда [restaurantId] `null`. Код вводится только
 * при создании. Ошибки сервера и клиентской проверки показываются у поля.
 */
class RestaurantCardViewModel(
    private val restaurantId: String?,
    private val loadRestaurant: LoadRestaurant,
    private val saveRestaurant: SaveRestaurant,
    observePermissions: ObservePermissions,
    private val router: IRestaurantCardRouter,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<CardSession, CardUiState, CardIntent, CardAction, CardEffect>(
    store = MviStore(CardSession(restaurantId), CardReducer(), CardUiStateMapper()::map),
    scope = scope,
) {
    init {
        scope.launch { observePermissions().collect { reduce(CardAction.CanWriteChanged(it.has(Rights.RESTAURANT_WRITE))) } }
        if (restaurantId != null) load(restaurantId)
    }

    override fun onIntent(intent: CardIntent) {
        when (intent) {
            is CardIntent.User.FieldChanged -> edit(intent.field.wire) { it.withText(intent.field.wire, intent.value) }
            is CardIntent.User.AlwaysOpenChanged -> edit(HOURS) { it.withAlwaysOpen(intent.value) }
            is CardIntent.User.AddInterval -> edit(HOURS) { it.addInterval(intent.day) }
            is CardIntent.User.RemoveInterval -> edit(HOURS) { it.removeInterval(intent.day, intent.index) }
            is CardIntent.User.TimeChanged -> edit(HOURS) { it.setTime(intent.day, intent.index, intent.from, intent.text) }
            CardIntent.User.CopyToWeekdays -> edit(HOURS) { it.copyMondayToWeekdays() }
            CardIntent.User.Save -> save()
            CardIntent.User.Revert -> reduce(CardAction.Reverted)
            CardIntent.User.Refresh -> restaurantId?.let(::load)
            CardIntent.User.OpenDevices -> state.original?.let { router.openDevices(it.id, it.name) }
        }
    }

    private fun edit(
        touched: String,
        change: (RestaurantForm) -> RestaurantForm,
    ) {
        if (state.canWrite && !state.saving) reduce(CardAction.FormChanged(change(state.form), touched))
    }

    private fun load(id: String) {
        reduce(CardAction.LoadStarted)
        scope.launch {
            when (val result = loadRestaurant(id)) {
                is Outcome.Success -> reduce(CardAction.Loaded(result.value))
                is Outcome.Failure -> reduce(CardAction.LoadFailed(result.error))
            }
        }
    }

    private fun save() {
        val s = state
        if (!s.canWrite || s.saving) return
        reduce(CardAction.SaveStarted)
        scope.launch {
            when (val result = saveRestaurant(s.original, s.form.toDraft())) {
                is SaveResult.Saved -> reduce(CardAction.SaveSucceeded(result.restaurant))
                is SaveResult.Invalid -> reduce(CardAction.SaveInvalid(result.errors))
                is SaveResult.Failed -> reduce(CardAction.SaveFailed(result.error))
            }
        }
    }

    private companion object {
        const val HOURS = CardReducer.HOURS
    }
}
