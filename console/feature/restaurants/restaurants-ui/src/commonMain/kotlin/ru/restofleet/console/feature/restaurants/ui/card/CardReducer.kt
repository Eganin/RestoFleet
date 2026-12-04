package ru.restofleet.console.feature.restaurants.ui.card

import ru.restofleet.console.core.mvi.Reducer
import ru.restofleet.console.feature.restaurants.domain.RestaurantForm

class CardReducer : Reducer<CardAction, CardSession> {
    override fun reduce(action: CardAction, state: CardSession): CardSession = when (action) {
        CardAction.LoadStarted -> state.copy(loading = true, loadError = null)
        is CardAction.Loaded -> state.copy(
            restaurantId = action.restaurant.id,
            original = action.restaurant,
            form = RestaurantForm.from(action.restaurant),
            loading = false,
            loadError = null,
            errors = emptyList(),
        )
        is CardAction.LoadFailed -> state.copy(loading = false, loadError = action.error)
        is CardAction.FormChanged -> state.copy(
            form = action.form,
            saved = false,
            saveError = null,
            // Ошибка поля снимается, когда его начали править; часы — одним блоком
            errors = state.errors.filterNot {
                it.field == action.touched || action.touched == HOURS && it.field.startsWith(HOURS)
            },
        )
        CardAction.Reverted -> state.copy(
            form = state.original?.let(RestaurantForm::from) ?: RestaurantForm(),
            errors = emptyList(),
            saveError = null,
            saved = false,
        )
        CardAction.SaveStarted -> state.copy(saving = true, saveError = null, saved = false)
        is CardAction.SaveSucceeded -> state.copy(
            restaurantId = action.restaurant.id,
            original = action.restaurant,
            form = RestaurantForm.from(action.restaurant),
            saving = false,
            saved = true,
            errors = emptyList(),
        )
        is CardAction.SaveInvalid -> state.copy(saving = false, errors = action.errors)
        is CardAction.SaveFailed -> state.copy(saving = false, saveError = action.error)
        is CardAction.CanWriteChanged -> state.copy(canWrite = action.canWrite)
    }

    companion object {
        const val HOURS = "workHours"
    }
}
