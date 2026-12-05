package ru.restofleet.console.feature.restaurants.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.TimeZones
import ru.restofleet.console.core.testing.RestaurantCase
import ru.restofleet.console.core.testing.RestaurantCases
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.WeekDay
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

class RestaurantEditingTest {
    private val validate = ValidateRestaurant(TimeZones::isKnown)

    private fun RestaurantCase.draft() = RestaurantDraft(
        code, title, city, address, timezone,
        workHours = workHours?.let { days -> WorkSchedule(days.mapValues { (_, v) -> v.map { WorkInterval(it.first, it.second) } }) },
    )

    @Test
    fun `shared validation fixture - first error of every case matches the server`() {
        val cases = RestaurantCases.load()
        assertThat(cases.size).isAtLeast(30)
        cases.forEach { case ->
            val first = validate(case.draft(), creating = true).firstOrNull()
            assertThat(first?.field).isEqualTo(case.field)
            assertThat(first?.reason).isEqualTo(case.reason)
        }
    }

    @Test
    fun `update does not validate the immutable code`() {
        val draft = RestaurantDraft("мск 50!", "Имя", "Город", "", "Europe/Moscow", null)
        assertThat(validate(draft, creating = true).map { it.field }).containsExactly("code")
        assertThat(validate(draft, creating = false)).isEmpty()
    }

    @Test
    fun `every invalid field is reported, not only the first`() {
        val draft = RestaurantDraft("", " ", "", "a".repeat(201), "x", WorkSchedule(mapOf("mon" to listOf(WorkInterval("09:00", "09:00")))))

        val errors = validate(draft, creating = true)

        assertThat(errors.map { it.field }).containsExactly("code", "name", "city", "address", "timezone", "workHours.mon[0]").inOrder()
        assertThat(errors.map { it.reason }).containsExactly(
            "invalid_format", "required", "required", "too_long", "unknown_zone", "empty_interval",
        ).inOrder()
    }

    private val base = Restaurant("r1", "MSK-01", "Сокол", "Москва", "ул. А", "Europe/Moscow", null)
    private val draft = RestaurantDraft(" MSK-02 ", " Арбат ", " Москва ", "", " Europe/Moscow ", null)

    @Test
    fun `create trims fields and sends the draft`() = runTest {
        val repo = FakeRestaurantsRepository()

        val result = CreateRestaurant(repo, validate)(draft)

        assertThat(result).isInstanceOf(SaveResult.Saved::class.java)
        assertThat(repo.created.single()).isEqualTo(RestaurantDraft("MSK-02", "Арбат", "Москва", "", "Europe/Moscow", null))
    }

    @Test
    fun `create with invalid fields does not call the server`() = runTest {
        val repo = FakeRestaurantsRepository()

        val result = CreateRestaurant(repo, validate)(draft.copy(code = "bad code"))

        assertThat(result).isEqualTo(SaveResult.Invalid(listOf(FieldError("code", "invalid_format"))))
        assertThat(repo.created).isEmpty()
    }

    @Test
    fun `server answers are mapped to field errors or a general failure`() = runTest {
        val rows = listOf(
            Outcome.Failure(ConsoleError.Conflict("code_taken")) to SaveResult.Invalid(listOf(FieldError("code", "taken"))),
            Outcome.Failure(ConsoleError.Validation("city", "too_long")) to SaveResult.Invalid(listOf(FieldError("city", "too_long"))),
            Outcome.Failure(ConsoleError.Validation(null, "bad")) to SaveResult.Failed(ConsoleError.Validation(null, "bad")),
            Outcome.Failure(ConsoleError.Network) to SaveResult.Failed(ConsoleError.Network),
            Outcome.Failure(ConsoleError.Forbidden) to SaveResult.Failed(ConsoleError.Forbidden),
        )
        rows.forEach { (response, expected) ->
            val repo = FakeRestaurantsRepository().apply { createResult = response }
            assertThat(CreateRestaurant(repo, validate)(draft)).isEqualTo(expected)
        }
    }

    @Test
    fun `update sends only changed fields and never the code`() = runTest {
        val repo = FakeRestaurantsRepository(listOf(base))

        val result = UpdateRestaurant(repo, validate)(
            base,
            RestaurantDraft("OTHER", "Арбат", "Москва", "ул. А", "Europe/Moscow", WorkSchedule(mapOf("mon" to listOf(WorkInterval("10:00", "22:00"))))),
        )

        assertThat(result).isInstanceOf(SaveResult.Saved::class.java)
        val (id, patch) = repo.updated.single()
        assertThat(id).isEqualTo("r1")
        assertThat(patch).isEqualTo(
            RestaurantPatch(name = "Арбат", workHours = WorkSchedule(mapOf("mon" to listOf(WorkInterval("10:00", "22:00"))))),
        )
    }

    @Test
    fun `switching to always open clears the stored hours, an untouched always-open restaurant sends nothing`() = runTest {
        val hours = WorkSchedule(mapOf("mon" to listOf(WorkInterval("10:00", "22:00"))))
        val withHours = base.copy(workHours = hours)
        val repo = FakeRestaurantsRepository(listOf(withHours))

        UpdateRestaurant(repo, validate)(withHours, RestaurantForm.from(withHours).withAlwaysOpen(true).toDraft())

        assertThat(repo.updated.single().second).isEqualTo(RestaurantPatch(clearWorkHours = true))
        assertThat(RestaurantPatch(clearWorkHours = true).isEmpty).isFalse()

        val open = FakeRestaurantsRepository(listOf(base))
        UpdateRestaurant(open, validate)(base, RestaurantForm.from(base).toDraft())
        assertThat(open.updated).isEmpty()
    }

    @Test
    fun `update without changes does not call the server`() = runTest {
        val repo = FakeRestaurantsRepository(listOf(base))

        val result = UpdateRestaurant(repo, validate)(base, RestaurantForm.from(base).toDraft())

        assertThat(result).isEqualTo(SaveResult.Saved(base))
        assertThat(repo.updated).isEmpty()
    }

    @Test
    fun `update maps validation, conflict and invalid input`() = runTest {
        val repo = FakeRestaurantsRepository(listOf(base)).apply { updateResult = Outcome.Failure(ConsoleError.Conflict("x")) }
        val changed = RestaurantForm.from(base).copy(name = "Новое").toDraft()

        assertThat(UpdateRestaurant(repo, validate)(base, changed)).isEqualTo(SaveResult.Failed(ConsoleError.Conflict("x")))
        val bad = RestaurantForm.from(base).copy(name = "").toDraft()
        assertThat(UpdateRestaurant(repo, validate)(base, bad)).isEqualTo(SaveResult.Invalid(listOf(FieldError("name", "required"))))
    }

    @Test
    fun `save creates a new restaurant and updates an existing one`() = runTest {
        val repo = FakeRestaurantsRepository(listOf(base))
        val save = SaveRestaurant(CreateRestaurant(repo, validate), UpdateRestaurant(repo, validate))

        save(null, draft)
        save(base, RestaurantForm.from(base).copy(name = "Другое").toDraft())

        assertThat(repo.created).hasSize(1)
        assertThat(repo.updated.single().second.name).isEqualTo("Другое")
    }

    @Test
    fun `form from restaurant and back`() {
        val hours = WorkSchedule(mapOf("fri" to listOf(WorkInterval("22:00", "02:00"))))
        val restaurant = base.copy(workHours = hours, timezone = "")

        val form = RestaurantForm.from(restaurant)

        assertThat(form.alwaysOpen).isFalse()
        assertThat(form.timezone).isEqualTo(RestaurantForm.DEFAULT_ZONE)
        assertThat(form.toDraft().workHours).isEqualTo(hours)
        assertThat(RestaurantForm.from(base).alwaysOpen).isTrue()
        assertThat(RestaurantForm.from(base).toDraft().workHours).isNull()
    }

    @Test
    fun `turning always-open off gives a default week and on keeps it for later`() {
        val form = RestaurantForm().withAlwaysOpen(false)

        assertThat(form.hours.keys).containsExactlyElementsIn(WeekDay.entries.map { it.code })
        assertThat(form.hours.getValue("mon")).containsExactly(RestaurantForm.DEFAULT_INTERVAL)
        assertThat(form.withAlwaysOpen(true).toDraft().workHours).isNull()
        assertThat(form.withAlwaysOpen(true).withAlwaysOpen(false).hours).isEqualTo(form.hours)
    }

    @Test
    fun `interval editing table`() {
        val form = RestaurantForm().withAlwaysOpen(false)

        val added = form.addInterval(WeekDay.MON)
        assertThat(added.hours.getValue("mon")).hasSize(2)
        val full = (1..5).fold(form) { f, _ -> f.addInterval(WeekDay.TUE) }
        assertThat(full.hours.getValue("tue")).hasSize(WorkSchedule.MAX_INTERVALS_PER_DAY)

        assertThat(added.removeInterval(WeekDay.MON, 1).hours.getValue("mon")).hasSize(1)
        assertThat(added.removeInterval(WeekDay.MON, 5)).isEqualTo(added)

        val edited = form.setTime(WeekDay.MON, 0, from = true, text = "08:30").setTime(WeekDay.MON, 0, from = false, text = "23:00")
        assertThat(edited.hours.getValue("mon")).containsExactly(WorkInterval("08:30", "23:00"))
        assertThat(form.setTime(WeekDay.MON, 3, from = true, text = "x")).isEqualTo(form)
    }

    @Test
    fun `copy monday to weekdays leaves the weekend alone`() {
        val form = RestaurantForm().withAlwaysOpen(false)
            .setTime(WeekDay.MON, 0, from = true, text = "07:00")
            .addInterval(WeekDay.MON)

        val copied = form.copyMondayToWeekdays()

        listOf("tue", "wed", "thu", "fri").forEach { assertThat(copied.hours.getValue(it)).isEqualTo(copied.hours.getValue("mon")) }
        assertThat(copied.hours.getValue("sat")).isEqualTo(form.hours.getValue("sat"))
        assertThat(copied.hours.getValue("mon")).hasSize(2)
    }

    @Test
    fun `days without intervals are not sent`() {
        val form = RestaurantForm().withAlwaysOpen(false).removeInterval(WeekDay.SUN, 0)

        assertThat(form.toDraft().workHours!!.days.keys).doesNotContain("sun")
    }
}
