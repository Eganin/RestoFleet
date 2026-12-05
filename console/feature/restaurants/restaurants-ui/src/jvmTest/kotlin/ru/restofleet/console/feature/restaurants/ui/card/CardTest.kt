package ru.restofleet.console.feature.restaurants.ui.card

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.common.UserPermissions
import ru.restofleet.console.feature.restaurants.domain.FieldError
import ru.restofleet.console.feature.restaurants.domain.LoadRestaurant
import ru.restofleet.console.feature.restaurants.domain.Restaurant
import ru.restofleet.console.feature.restaurants.domain.RestaurantDraft
import ru.restofleet.console.feature.restaurants.domain.RestaurantForm
import ru.restofleet.console.feature.restaurants.domain.SaveResult
import ru.restofleet.console.feature.restaurants.domain.SaveRestaurant
import ru.restofleet.console.feature.restaurants.ui.api.IRestaurantCardRouter
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.WeekDay
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

class CardTest {
    private val sokol = Restaurant("1", "MSK-01", "Сокол", "Москва", "ул. А", "Europe/Moscow", null, 5, 6)
    private val reducer = CardReducer()
    private val mapper = CardUiStateMapper { listOf("Europe/Moscow", "Europe/Minsk", "Asia/Omsk") }
    private val permissions = UserPermissions()
    private val router = mockk<IRestaurantCardRouter>(relaxed = true)

    private fun vm(
        id: String? = "1",
        load: Outcome<Restaurant, ConsoleError> = Outcome.Success(sokol),
        save: SaveResult = SaveResult.Saved(sokol),
        write: Boolean = true,
        saved: MutableList<Pair<Restaurant?, RestaurantDraft>> = mutableListOf(),
    ): RestaurantCardViewModel {
        if (write) permissions.set(listOf(Rights.RESTAURANT_WRITE)) else permissions.clear()
        val loader = mockk<LoadRestaurant>()
        coEvery { loader(any()) } returns load
        val saver = mockk<SaveRestaurant>()
        coEvery { saver(any(), any()) } coAnswers { saved += firstArg<Restaurant?>() to secondArg<RestaurantDraft>(); save }
        return RestaurantCardViewModel(
            id, loader, saver, ObservePermissions(permissions), router,
            CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )
    }

    @Test
    fun `an existing restaurant is loaded into the form, the code is not editable`() = runTest {
        val vm = vm()

        val ui = vm.uiState.value
        assertThat(ui.title).isEqualTo("Сокол · MSK-01")
        assertThat(ui.name.value).isEqualTo("Сокол")
        assertThat(ui.codeEditable).isFalse()
        assertThat(ui.creating).isFalse()
        assertThat(ui.devicesText).isEqualTo("Устройства: 5 из 6 онлайн")
        assertThat(ui.hint).isEqualTo("Код ресторана после создания не меняется")
        assertThat(ui.alwaysOpen).isTrue()
        vm.onDestroy()
    }

    @Test
    fun `a new restaurant starts with an editable code`() = runTest {
        val vm = vm(id = null)

        val ui = vm.uiState.value
        assertThat(ui.creating).isTrue()
        assertThat(ui.codeEditable).isTrue()
        assertThat(ui.title).isEqualTo("Новый ресторан")
        assertThat(ui.canOpenDevices).isFalse()
        assertThat(ui.hint).isNull()
        vm.onDestroy()
    }

    @Test
    fun `without the write right the card is read only and edits are ignored`() = runTest {
        val vm = vm(write = false)

        vm.onIntent(CardIntent.User.FieldChanged(CardField.Name, "Другое"))
        vm.onIntent(CardIntent.User.Save)

        val ui = vm.uiState.value
        assertThat(ui.readOnly).isTrue()
        assertThat(ui.name.value).isEqualTo("Сокол")
        assertThat(ui.canSave).isFalse()
        assertThat(ui.zoneSuggestions).isEmpty()
        assertThat(ui.hint).contains("Только просмотр")
        vm.onDestroy()
    }

    @Test
    fun `editing and saving sends the form, shows the notice and keeps the saved restaurant`() = runTest {
        val calls = mutableListOf<Pair<Restaurant?, RestaurantDraft>>()
        val updated = sokol.copy(name = "Сокол-2")
        val vm = vm(save = SaveResult.Saved(updated), saved = calls)

        vm.onIntent(CardIntent.User.FieldChanged(CardField.Name, "Сокол-2"))
        vm.onIntent(CardIntent.User.Save)

        assertThat(calls.single().first).isEqualTo(sokol)
        assertThat(calls.single().second.name).isEqualTo("Сокол-2")
        assertThat(vm.uiState.value.savedText).contains("аудит")
        assertThat(vm.uiState.value.name.value).isEqualTo("Сокол-2")
        vm.onIntent(CardIntent.User.FieldChanged(CardField.City, "Тула"))
        assertThat(vm.uiState.value.savedText).isNull()
        vm.onDestroy()
    }

    @Test
    fun `field errors are shown at the field and cleared when it is edited`() = runTest {
        val vm = vm(
            id = null,
            save = SaveResult.Invalid(
                listOf(
                    FieldError("code", "taken"), FieldError("name", "required"), FieldError("workHours.mon[0]", "overlap"),
                    FieldError("workHours.tue", "too_many_intervals"), FieldError("timezone", "unknown_zone"),
                ),
            ),
        )
        vm.onIntent(CardIntent.User.AlwaysOpenChanged(false))
        vm.onIntent(CardIntent.User.Save)

        val ui = vm.uiState.value
        assertThat(ui.code.error).isEqualTo("Ресторан с таким кодом уже есть")
        assertThat(ui.name.error).isEqualTo("Обязательное поле")
        assertThat(ui.timezone.error).contains("часовой пояс")
        assertThat(ui.days.first { it.day == WeekDay.MON }.intervals.single().error).isEqualTo("Пересекается с другим интервалом")
        assertThat(ui.days.first { it.day == WeekDay.TUE }.error).contains("Не больше")

        vm.onIntent(CardIntent.User.FieldChanged(CardField.Code, "MSK-77"))
        assertThat(vm.uiState.value.code.error).isNull()
        assertThat(vm.uiState.value.name.error).isNotNull()
        vm.onIntent(CardIntent.User.AddInterval(WeekDay.MON))
        assertThat(vm.uiState.value.days.first { it.day == WeekDay.MON }.intervals.all { it.error == null }).isTrue()
        assertThat(vm.uiState.value.days.first { it.day == WeekDay.TUE }.error).isNull()
        vm.onDestroy()
    }

    @Test
    fun `work hours editing through intents`() = runTest {
        val vm = vm()
        vm.onIntent(CardIntent.User.AlwaysOpenChanged(false))
        vm.onIntent(CardIntent.User.TimeChanged(WeekDay.MON, 0, true, "08:00"))
        vm.onIntent(CardIntent.User.TimeChanged(WeekDay.MON, 0, false, "23:30"))
        vm.onIntent(CardIntent.User.AddInterval(WeekDay.SAT))
        vm.onIntent(CardIntent.User.RemoveInterval(WeekDay.SUN, 0))
        vm.onIntent(CardIntent.User.CopyToWeekdays)

        val days = vm.uiState.value.days.associateBy { it.day }
        assertThat(days.getValue(WeekDay.WED).intervals.single()).isEqualTo(IntervalUi("08:00", "23:30", null))
        assertThat(days.getValue(WeekDay.SAT).intervals).hasSize(2)
        assertThat(days.getValue(WeekDay.SUN).intervals).isEmpty()
        assertThat(days.getValue(WeekDay.SAT).canAdd).isTrue()
        vm.onDestroy()
    }

    @Test
    fun `revert returns the form to the loaded restaurant`() = runTest {
        val vm = vm()
        vm.onIntent(CardIntent.User.FieldChanged(CardField.Name, "xxx"))
        assertThat(vm.uiState.value.canRevert).isTrue()

        vm.onIntent(CardIntent.User.Revert)

        assertThat(vm.uiState.value.name.value).isEqualTo("Сокол")
        vm.onDestroy()
    }

    @Test
    fun `save failures and load failures are explained`() = runTest {
        val rows = listOf(
            ConsoleError.Network to "Нет связи с сервером, изменения не сохранены",
            ConsoleError.Forbidden to "Недостаточно прав для изменения ресторана",
            ConsoleError.Conflict("x") to "Ресторан уже изменён, обновите карточку",
            ConsoleError.Server(500, null) to "Не удалось сохранить ресторан",
        )
        rows.forEach { (error, text) ->
            val vm = vm(save = SaveResult.Failed(error))
            vm.onIntent(CardIntent.User.Save)
            assertThat(vm.uiState.value.saveErrorText).isEqualTo(text)
            vm.onDestroy()
        }
        val loadRows = listOf(
            ConsoleError.Network to "Нет связи с сервером",
            ConsoleError.NotFound to "Ресторан не найден или недоступен",
            ConsoleError.Server(500, null) to "Не удалось загрузить ресторан",
        )
        loadRows.forEach { (error, text) ->
            val vm = vm(load = Outcome.Failure(error))
            assertThat(vm.uiState.value.loadErrorText).isEqualTo(text)
            assertThat(vm.uiState.value.canSave).isFalse()
            vm.onIntent(CardIntent.User.Refresh)
            vm.onDestroy()
        }
    }

    @Test
    fun `open devices goes through the router`() = runTest {
        val vm = vm()
        vm.onIntent(CardIntent.User.OpenDevices)
        verify(exactly = 1) { router.openDevices("1", "Сокол") }
        vm.onDestroy()
    }

    @Test
    fun `zone suggestions follow the typed text`() {
        fun suggestions(text: String) = mapper.map(CardSession("1", canWrite = true, form = RestaurantForm(timezone = text))).zoneSuggestions
        assertThat(suggestions("")).isEmpty()
        assertThat(suggestions("eur")).containsExactly("Europe/Moscow", "Europe/Minsk").inOrder()
        assertThat(suggestions("Europe/Moscow")).isEmpty()
        assertThat(suggestions("zzz")).isEmpty()
    }

    @Test
    fun `reducer keeps unrelated errors and tracks permissions`() {
        val s = CardSession("1", errors = listOf(FieldError("name", "required"), FieldError("workHours.mon", "x")))
        assertThat(reducer.reduce(CardAction.FormChanged(RestaurantForm(), "workHours"), s).errors).containsExactly(FieldError("name", "required"))
        assertThat(reducer.reduce(CardAction.CanWriteChanged(true), s).canWrite).isTrue()
        assertThat(reducer.reduce(CardAction.SaveInvalid(emptyList()), s.copy(saving = true)).saving).isFalse()
        val hours = WorkSchedule(mapOf("mon" to listOf(WorkInterval("09:00", "18:00"))))
        val loaded = reducer.reduce(CardAction.Loaded(sokol.copy(workHours = hours)), s)
        assertThat(loaded.form.alwaysOpen).isFalse()
        assertThat(reducer.reduce(CardAction.Reverted, CardSession(null, form = RestaurantForm(name = "x"))).form).isEqualTo(RestaurantForm())
    }
}
