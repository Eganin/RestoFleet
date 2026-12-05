package ru.restofleet.console.feature.restaurants.ui.card

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.TimeZones
import ru.restofleet.console.feature.restaurants.domain.FieldError
import ru.restofleet.console.feature.restaurants.domain.Restaurant
import ru.restofleet.console.feature.restaurants.domain.RestaurantForm
import ru.restofleet.console.feature.restaurants.domain.RestaurantRules
import ru.restofleet.console.feature.restaurants.domain.ValidateRestaurant
import ru.restofleet.shared.shadow.WeekDay
import ru.restofleet.shared.shadow.WorkSchedule
import ru.restofleet.shared.shadow.WorkScheduleError

class CardUiStateMapper(private val zones: () -> List<String> = TimeZones::all) {
    fun map(s: CardSession): CardUiState {
        val creating = s.restaurantId == null
        val byField = s.errors.groupBy { it.field }
        fun text(field: CardField, value: String) = TextFieldUi(value, byField[field.wire]?.firstOrNull()?.let { reason(field.wire, it) })
        return CardUiState(
            title = if (creating) "Новый ресторан" else s.original?.let { "${it.name} · ${it.code}" } ?: "Ресторан",
            creating = creating,
            loading = s.loading,
            loadErrorText = s.loadError?.let { loadText(it) },
            readOnly = !s.canWrite,
            codeEditable = creating && s.canWrite,
            code = text(CardField.Code, s.form.code),
            name = text(CardField.Name, s.form.name),
            city = text(CardField.City, s.form.city),
            address = text(CardField.Address, s.form.address),
            timezone = text(CardField.Timezone, s.form.timezone),
            zoneSuggestions = if (s.canWrite) suggestions(s.form.timezone) else emptyList(),
            alwaysOpen = s.form.alwaysOpen,
            days = WeekDay.entries.map { day -> day(day, s, byField) },
            saving = s.saving,
            canSave = s.canWrite && !s.saving && !s.loading && s.loadError == null,
            canRevert = s.canWrite && !s.saving && (s.original != null || s.form != RestaurantForm()),
            saveErrorText = s.saveError?.let(::saveText),
            savedText = if (s.saved) "Сохранено. Изменение попадёт в журнал аудита." else null,
            canOpenDevices = s.original != null,
            devicesText = s.original?.let(::devices),
            hint = when {
                !s.canWrite -> "Только просмотр: изменять рестораны могут администратор и поддержка"
                !creating -> "Код ресторана после создания не меняется"
                else -> null
            },
        )
    }

    private fun devices(r: Restaurant): String? =
        if (r.devicesOnline != null && r.devicesTotal != null) "Устройства: ${r.devicesOnline} из ${r.devicesTotal} онлайн" else null

    private fun day(day: WeekDay, s: CardSession, byField: Map<String, List<FieldError>>): DayUi {
        val intervals = s.form.hours[day.code].orEmpty()
        return DayUi(
            day = day,
            title = DAY_TITLES.getValue(day),
            intervals = intervals.mapIndexed { i, interval ->
                IntervalUi(interval.from, interval.to, byField["workHours.${day.code}[$i]"]?.firstOrNull()?.let { reason("workHours", it) })
            },
            error = byField["workHours.${day.code}"]?.firstOrNull()?.let { reason("workHours", it) },
            canAdd = s.canWrite && intervals.size < WorkSchedule.MAX_INTERVALS_PER_DAY,
        )
    }

    private fun suggestions(query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val matches = zones().filter { q in it.lowercase() }
        return if (matches.size == 1 && matches.first().lowercase() == q) emptyList() else matches.take(MAX_SUGGESTIONS)
    }

    private fun reason(field: String, e: FieldError): String = when (e.reason) {
        RestaurantRules.REQUIRED -> "Обязательное поле"
        RestaurantRules.INVALID_FORMAT -> "Латиница, цифры, «-» и «_», до ${RestaurantRules.CODE_MAX} символов"
        RestaurantRules.TOO_LONG -> "Не длиннее ${RestaurantRules.TEXT_MAX} символов"
        RestaurantRules.UNKNOWN_ZONE -> "Неизвестный часовой пояс (например, Europe/Moscow)"
        RestaurantRules.TAKEN -> "Ресторан с таким кодом уже есть"
        WorkScheduleError.INVALID_TIME -> "Время в формате ЧЧ:ММ"
        WorkScheduleError.EMPTY_INTERVAL -> "Начало и конец совпадают"
        WorkScheduleError.OVERLAP -> "Пересекается с другим интервалом"
        WorkScheduleError.TOO_MANY_INTERVALS -> "Не больше ${WorkSchedule.MAX_INTERVALS_PER_DAY} интервалов в день"
        WorkScheduleError.UNKNOWN_DAY -> "Неизвестный день недели"
        else -> if (field == ValidateRestaurant.FIELD_CODE) "Неверный код" else "Сервер отклонил значение: ${e.reason}"
    }

    private fun loadText(e: ConsoleError): String = when (e) {
        ConsoleError.Network -> "Нет связи с сервером"
        ConsoleError.NotFound -> "Ресторан не найден или недоступен"
        else -> "Не удалось загрузить ресторан"
    }

    private fun saveText(e: ConsoleError): String = when (e) {
        ConsoleError.Network -> "Нет связи с сервером, изменения не сохранены"
        ConsoleError.Forbidden -> "Недостаточно прав для изменения ресторана"
        is ConsoleError.Conflict -> "Ресторан уже изменён, обновите карточку"
        else -> "Не удалось сохранить ресторан"
    }

    private companion object {
        const val MAX_SUGGESTIONS = 6
        val DAY_TITLES = mapOf(
            WeekDay.MON to "Пн", WeekDay.TUE to "Вт", WeekDay.WED to "Ср", WeekDay.THU to "Чт",
            WeekDay.FRI to "Пт", WeekDay.SAT to "Сб", WeekDay.SUN to "Вс",
        )
    }
}
