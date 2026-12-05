package ru.restofleet.console.feature.restaurants.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.WeekDay
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

/** Ошибка поля: [field] — имя поля контракта (`code`, `workHours.mon[0]`), [reason] — код причины. */
data class FieldError(val field: String, val reason: String)

/** Правила полей ресторана — те же, что на сервере (`RestaurantRules`); общий набор случаев — фикстура (реш. 620). */
object RestaurantRules {
    const val CODE_MAX = 32
    const val TEXT_MAX = 200
    const val REQUIRED = "required"
    const val INVALID_FORMAT = "invalid_format"
    const val TOO_LONG = "too_long"
    const val UNKNOWN_ZONE = "unknown_zone"
    const val TAKEN = "taken"
    val CODE_FORMAT = Regex("^[A-Za-z0-9_-]{1,$CODE_MAX}$")
}

/**
 * Клиентская проверка перед отправкой: ошибки по полям в порядке формы. При правке код не проверяется (неизменяем).
 * [knownZone] — каталог часовых поясов платформы.
 */
class ValidateRestaurant(private val knownZone: (String) -> Boolean) {
    operator fun invoke(draft: RestaurantDraft, creating: Boolean): List<FieldError> = buildList {
        if (creating && !RestaurantRules.CODE_FORMAT.matches(draft.code.trim())) {
            add(FieldError(FIELD_CODE, RestaurantRules.INVALID_FORMAT))
        }
        text(FIELD_NAME, draft.name, required = true)?.let(::add)
        text(FIELD_CITY, draft.city, required = true)?.let(::add)
        text(FIELD_ADDRESS, draft.address, required = false)?.let(::add)
        if (!knownZone(draft.timezone.trim())) add(FieldError(FIELD_TIMEZONE, RestaurantRules.UNKNOWN_ZONE))
        draft.workHours?.validate().orEmpty().forEach { add(FieldError(it.field, it.code)) }
    }

    private fun text(field: String, value: String, required: Boolean): FieldError? = when {
        required && value.isBlank() -> FieldError(field, RestaurantRules.REQUIRED)
        value.trim().length > RestaurantRules.TEXT_MAX -> FieldError(field, RestaurantRules.TOO_LONG)
        else -> null
    }

    companion object {
        const val FIELD_CODE = "code"
        const val FIELD_NAME = "name"
        const val FIELD_CITY = "city"
        const val FIELD_ADDRESS = "address"
        const val FIELD_TIMEZONE = "timezone"
    }
}

/** Итог сохранения: ошибки у полей (клиентские и серверные) отделены от сбоя запроса. */
sealed interface SaveResult {
    data class Saved(val restaurant: Restaurant) : SaveResult

    data class Invalid(val errors: List<FieldError>) : SaveResult

    data class Failed(val error: ConsoleError) : SaveResult
}

private fun Outcome<Restaurant, ConsoleError>.toSaveResult(creating: Boolean): SaveResult = when (this) {
    is Outcome.Success -> SaveResult.Saved(value)
    is Outcome.Failure -> when (val e = error) {
        // Ошибки сервера привязываются к полю; без поля это общий сбой (реш. 620: сообщения у поля)
        is ConsoleError.Validation ->
            e.field?.let { SaveResult.Invalid(listOf(FieldError(it, e.message))) } ?: SaveResult.Failed(e)
        is ConsoleError.Conflict -> if (creating) {
            SaveResult.Invalid(listOf(FieldError(ValidateRestaurant.FIELD_CODE, RestaurantRules.TAKEN)))
        } else {
            SaveResult.Failed(e)
        }
        else -> SaveResult.Failed(e)
    }
}

/** Создание: проверка, обрезка пробелов, запрос. Ошибки кода и часов возвращаются у поля. */
class CreateRestaurant(private val repository: RestaurantsRepository, private val validate: ValidateRestaurant) {
    suspend operator fun invoke(draft: RestaurantDraft): SaveResult {
        val clean = draft.trimmed()
        val errors = validate(clean, creating = true)
        return if (errors.isNotEmpty()) SaveResult.Invalid(errors) else repository.create(clean).toSaveResult(creating = true)
    }
}

/**
 * Правка: в запрос попадают только изменённые поля (код не передаётся). Нет изменений — запрос не уходит, результат —
 * сам ресторан.
 */
class UpdateRestaurant(private val repository: RestaurantsRepository, private val validate: ValidateRestaurant) {
    suspend operator fun invoke(original: Restaurant, draft: RestaurantDraft): SaveResult {
        val clean = draft.trimmed()
        val errors = validate(clean, creating = false)
        if (errors.isNotEmpty()) return SaveResult.Invalid(errors)
        val patch = RestaurantPatch(
            name = clean.name.takeIf { it != original.name },
            city = clean.city.takeIf { it != original.city },
            address = clean.address.takeIf { it != original.address },
            timezone = clean.timezone.takeIf { it != original.timezone },
            workHours = clean.workHours.takeIf { it != original.workHours },
            clearWorkHours = clean.workHours == null && original.workHours != null,
        )
        return if (patch.isEmpty) SaveResult.Saved(original) else repository.update(original.id, patch).toSaveResult(creating = false)
    }
}

/** Сохранение формы: новый ресторан (`original == null`) создаётся, существующий — правится. */
class SaveRestaurant(private val create: CreateRestaurant, private val update: UpdateRestaurant) {
    suspend operator fun invoke(original: Restaurant?, draft: RestaurantDraft): SaveResult =
        if (original == null) create(draft) else update(original, draft)
}

private fun RestaurantDraft.trimmed() = copy(
    code = code.trim(), name = name.trim(), city = city.trim(), address = address.trim(), timezone = timezone.trim(),
)

/**
 * Форма ресторана: строки полей и рабочие часы как редактируемые интервалы. [alwaysOpen] — часы не заданы
 * (ресторан открыт всегда); при выключении появляется неделя по умолчанию.
 */
data class RestaurantForm(
    val code: String = "",
    val name: String = "",
    val city: String = "",
    val address: String = "",
    val timezone: String = DEFAULT_ZONE,
    val alwaysOpen: Boolean = true,
    val hours: Map<String, List<WorkInterval>> = emptyMap(),
) {
    fun toDraft() = RestaurantDraft(
        code, name, city, address, timezone,
        workHours = if (alwaysOpen) null else WorkSchedule(hours.filterValues { it.isNotEmpty() }),
    )

    /** Меняет текстовое поле формы по имени контракта (`code`, `name`, `city`, `address`, `timezone`). */
    fun withText(field: String, value: String): RestaurantForm = when (field) {
        ValidateRestaurant.FIELD_CODE -> copy(code = value)
        ValidateRestaurant.FIELD_NAME -> copy(name = value)
        ValidateRestaurant.FIELD_CITY -> copy(city = value)
        ValidateRestaurant.FIELD_ADDRESS -> copy(address = value)
        ValidateRestaurant.FIELD_TIMEZONE -> copy(timezone = value)
        else -> this
    }

    fun withAlwaysOpen(value: Boolean): RestaurantForm =
        copy(alwaysOpen = value, hours = if (!value && hours.isEmpty()) defaultWeek() else hours)

    fun addInterval(day: WeekDay): RestaurantForm {
        val current = hours[day.code].orEmpty()
        if (current.size >= WorkSchedule.MAX_INTERVALS_PER_DAY) return this
        return copy(hours = hours + (day.code to current + DEFAULT_INTERVAL))
    }

    fun removeInterval(day: WeekDay, index: Int): RestaurantForm {
        val current = hours[day.code].orEmpty()
        return if (index !in current.indices) this else copy(hours = hours + (day.code to current.filterIndexed { i, _ -> i != index }))
    }

    /** Меняет начало или конец интервала; текст не проверяется — это делает `WorkSchedule.validate()` при сохранении. */
    fun setTime(day: WeekDay, index: Int, from: Boolean, text: String): RestaurantForm {
        val current = hours[day.code].orEmpty()
        if (index !in current.indices) return this
        val changed = current.mapIndexed { i, interval ->
            when {
                i != index -> interval
                from -> interval.copy(from = text)
                else -> interval.copy(to = text)
            }
        }
        return copy(hours = hours + (day.code to changed))
    }

    /** «Копировать на будни»: интервалы понедельника — во вторник…пятницу. */
    fun copyMondayToWeekdays(): RestaurantForm {
        val monday = hours[WeekDay.MON.code].orEmpty()
        return copy(hours = hours + WEEKDAYS.drop(1).associate { it.code to monday })
    }

    companion object {
        const val DEFAULT_ZONE = "Europe/Moscow"
        val DEFAULT_INTERVAL = WorkInterval("10:00", "22:00")
        private val WEEKDAYS = listOf(WeekDay.MON, WeekDay.TUE, WeekDay.WED, WeekDay.THU, WeekDay.FRI)

        private fun defaultWeek(): Map<String, List<WorkInterval>> = WeekDay.entries.associate { it.code to listOf(DEFAULT_INTERVAL) }

        fun from(restaurant: Restaurant): RestaurantForm = RestaurantForm(
            code = restaurant.code,
            name = restaurant.name,
            city = restaurant.city,
            address = restaurant.address,
            timezone = restaurant.timezone.ifEmpty { DEFAULT_ZONE },
            alwaysOpen = restaurant.workHours == null,
            hours = restaurant.workHours?.days.orEmpty(),
        )
    }
}
