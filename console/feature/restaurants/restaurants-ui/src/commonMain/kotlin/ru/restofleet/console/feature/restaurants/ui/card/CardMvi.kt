package ru.restofleet.console.feature.restaurants.ui.card

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.restaurants.domain.FieldError
import ru.restofleet.console.feature.restaurants.domain.Restaurant
import ru.restofleet.console.feature.restaurants.domain.RestaurantForm
import ru.restofleet.shared.shadow.WeekDay

/** Поля формы с текстовым вводом. */
enum class CardField(val wire: String) {
    Code("code"),
    Name("name"),
    City("city"),
    Address("address"),
    Timezone("timezone"),
}

/** Источник истины карточки: [restaurantId] `null` — создание, иначе правка (код неизменяем). */
data class CardSession(
    val restaurantId: String?,
    val original: Restaurant? = null,
    val form: RestaurantForm = RestaurantForm(),
    val loading: Boolean = false,
    val loadError: ConsoleError? = null,
    val errors: List<FieldError> = emptyList(),
    val saving: Boolean = false,
    val saveError: ConsoleError? = null,
    val saved: Boolean = false,
    val canWrite: Boolean = false,
) : MviState

sealed interface CardIntent : MviIntent {
    sealed interface User : CardIntent {
        data class FieldChanged(val field: CardField, val value: String) : User
        data class AlwaysOpenChanged(val value: Boolean) : User
        data class AddInterval(val day: WeekDay) : User
        data class RemoveInterval(val day: WeekDay, val index: Int) : User
        data class TimeChanged(val day: WeekDay, val index: Int, val from: Boolean, val text: String) : User
        data object CopyToWeekdays : User
        data object Save : User
        data object Revert : User
        data object Refresh : User
        data object OpenDevices : User
    }
}

sealed interface CardAction : MviAction {
    data object LoadStarted : CardAction
    data class Loaded(val restaurant: Restaurant) : CardAction
    data class LoadFailed(val error: ConsoleError) : CardAction
    data class FormChanged(val form: RestaurantForm, val touched: String) : CardAction
    data object Reverted : CardAction
    data object SaveStarted : CardAction
    data class SaveSucceeded(val restaurant: Restaurant) : CardAction
    data class SaveInvalid(val errors: List<FieldError>) : CardAction
    data class SaveFailed(val error: ConsoleError) : CardAction
    data class CanWriteChanged(val canWrite: Boolean) : CardAction
}

sealed interface CardEffect : MviEffect {
    data class ShowMessage(val text: String) : CardEffect
}

@Immutable
data class TextFieldUi(val value: String, val error: String?)

@Immutable
data class IntervalUi(val from: String, val to: String, val error: String?)

@Immutable
data class DayUi(val day: WeekDay, val title: String, val intervals: List<IntervalUi>, val error: String?, val canAdd: Boolean)

@Immutable
data class CardUiState(
    val title: String,
    val creating: Boolean,
    val loading: Boolean,
    val loadErrorText: String?,
    val readOnly: Boolean,
    val codeEditable: Boolean,
    val code: TextFieldUi,
    val name: TextFieldUi,
    val city: TextFieldUi,
    val address: TextFieldUi,
    val timezone: TextFieldUi,
    val zoneSuggestions: List<String>,
    val alwaysOpen: Boolean,
    val days: List<DayUi>,
    val saving: Boolean,
    val canSave: Boolean,
    val canRevert: Boolean,
    val saveErrorText: String?,
    val savedText: String?,
    val canOpenDevices: Boolean,
    val devicesText: String?,
    val hint: String?,
)
