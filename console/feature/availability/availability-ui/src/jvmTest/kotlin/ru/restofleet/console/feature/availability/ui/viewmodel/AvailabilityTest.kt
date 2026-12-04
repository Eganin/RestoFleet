package ru.restofleet.console.feature.availability.ui.viewmodel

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
import ru.restofleet.console.feature.availability.domain.AvailabilityBucket
import ru.restofleet.console.feature.availability.domain.AvailabilityIncident
import ru.restofleet.console.feature.availability.domain.AvailabilityLevel
import ru.restofleet.console.feature.availability.domain.AvailabilityMap
import ru.restofleet.console.feature.availability.domain.AvailabilityPeriod
import ru.restofleet.console.feature.availability.domain.AvailabilityTarget
import ru.restofleet.console.feature.availability.domain.LoadAvailability
import ru.restofleet.console.feature.availability.domain.RestaurantAvailability
import ru.restofleet.console.feature.availability.ui.api.IAvailabilityRouter
import ru.restofleet.console.feature.availability.ui.viewmodel.mapper.AvailabilityUiStateMapper
import ru.restofleet.shared.kernel.Outcome

class AvailabilityTest {
    private val hour = 3_600_000L
    private val t0 = 1_796_468_400_000L // 2026-12-05 11:00 UTC

    private val incident = AvailabilityIncident("i1", "outage", t0 + hour + 600_000, t0 + 2 * hour)
    private val sokol = RestaurantAvailability(
        "r1", "MSK-01", "Сокол",
        listOf(
            AvailabilityBucket(t0, 1.0, 300, 100),
            AvailabilityBucket(t0 + hour, 0.6, 2_400, 80),
            AvailabilityBucket(t0 + 2 * hour, null, null, 0),
        ),
        listOf(incident),
    )
    private val map = AvailabilityMap(AvailabilityTarget.Api, t0, t0 + 3 * hour, 3_600, listOf(sokol))
    private val session = AvailabilitySession(map = map, loadedAt = t0 + 3 * hour, loading = false)
    private val mapper = AvailabilityUiStateMapper { 0 }
    private val reducer = AvailabilityReducer()

    @Test
    fun `mapper builds tiles, rows with levels and bands, labels and legend`() {
        val ui = mapper.map(session)

        assertThat(ui.tiles.map { it.value }).containsExactly("82.2 %", "2400 мс", "1", "50 мин").inOrder()
        assertThat(ui.tiles.first().label).isEqualTo("Доступность api")
        val row = ui.rows.single()
        assertThat(row.name).isEqualTo("Сокол · MSK-01")
        assertThat(row.levels).containsExactly(
            AvailabilityLevel.Excellent.ordinal, AvailabilityLevel.Bad.ordinal, AvailabilityLevel.NoData.ordinal,
        ).inOrder()
        assertThat(row.bands).hasSize(1)
        assertThat(ui.columnLabels).containsExactly("11:00", "12:00", "13:00").inOrder()
        assertThat(ui.legend.map { it.text }).containsExactly("≥ 99", "95–99", "80–95", "< 80", "нет данных").inOrder()
        assertThat(ui.targets.single { it.selected }.id).isEqualTo("api")
        assertThat(ui.periods.single { it.selected }.title).isEqualTo("24 ч")
    }

    @Test
    fun `labels follow the local offset and daily buckets show dates`() {
        val moscow = AvailabilityUiStateMapper { 180 }
        assertThat(moscow.map(session).columnLabels.first()).isEqualTo("14:00")
        val daily = session.copy(map = map.copy(bucketSec = 86_400))
        assertThat(mapper.map(daily).columnLabels.first()).isEqualTo("05.12")
    }

    @Test
    fun `selected cell opens the interval panel with incidents`() {
        val ui = mapper.map(session.copy(cell = CellRef(0, 1)))

        val cell = ui.cell!!
        assertThat(cell.title).isEqualTo("Сокол · 05.12 12:00–13:00")
        assertThat(cell.ratioText).isEqualTo("Доступность 60.0 %")
        assertThat(cell.p95Text).isEqualTo("p95 2400 мс")
        assertThat(cell.samplesText).isEqualTo("Проверок: 80")
        assertThat(cell.incidents.single().id).isEqualTo("i1")
        assertThat(cell.incidents.single().text).isEqualTo("Недоступность · с 12:10 до 13:00")
        assertThat(ui.selected).isEqualTo(CellRef(0, 1))

        val empty = mapper.map(session.copy(cell = CellRef(0, 2))).cell!!
        assertThat(empty.ratioText).contains("Нет данных")
        assertThat(empty.p95Text).isEqualTo("p95 —")
        assertThat(empty.incidents).isEmpty()
        assertThat(mapper.map(session.copy(cell = CellRef(5, 5))).cell).isNull()
        assertThat(mapper.map(session.copy(cell = CellRef(0, 9))).cell).isNull()
    }

    @Test
    fun `open incident texts`() {
        val running = sokol.copy(incidents = listOf(AvailabilityIncident("i2", "degradation", t0 + hour, null)))
        val cell = mapper.map(session.copy(map = map.copy(rows = listOf(running)), cell = CellRef(0, 1))).cell!!
        assertThat(cell.incidents.single().text).isEqualTo("Деградация · с 12:00 · идёт")
        val other = sokol.copy(incidents = listOf(AvailabilityIncident("i3", "weird", t0 + hour, null)))
        assertThat(mapper.map(session.copy(map = map.copy(rows = listOf(other)), cell = CellRef(0, 1))).cell!!.incidents.single().text)
            .startsWith("weird")
    }

    @Test
    fun `states - loading, error, empty and no data`() {
        assertThat(mapper.map(AvailabilitySession()).loading).isTrue()
        assertThat(mapper.map(AvailabilitySession()).tiles).isEmpty()
        assertThat(mapper.map(AvailabilitySession(loading = false, error = ConsoleError.Network)).errorText).isEqualTo("Нет связи с сервером")
        assertThat(mapper.map(AvailabilitySession(loading = false, error = ConsoleError.Forbidden)).errorText).contains("прав")
        assertThat(mapper.map(AvailabilitySession(loading = false, error = ConsoleError.Server(500, null))).errorText).contains("Не удалось")
        assertThat(mapper.map(session.copy(map = map.copy(rows = emptyList()))).emptyText).isEqualTo("Нет данных за период")
        val none = session.copy(map = map.copy(rows = listOf(sokol.copy(buckets = listOf(AvailabilityBucket(t0, null, null, 0)), incidents = emptyList()))))
        assertThat(mapper.map(none).tiles.first().value).isEqualTo("—")
        assertThat(mapper.map(none).tiles[1].value).isEqualTo("—")
    }

    @Test
    fun `reducer table`() {
        val loaded = reducer.reduce(AvailabilityAction.Loaded(map, 7), AvailabilitySession())
        assertThat(loaded.loading).isFalse()
        assertThat(loaded.loadedAt).isEqualTo(7)
        assertThat(reducer.reduce(AvailabilityAction.LoadStarted, loaded).loading).isFalse()
        assertThat(reducer.reduce(AvailabilityAction.LoadStarted, AvailabilitySession()).loading).isTrue()
        assertThat(reducer.reduce(AvailabilityAction.LoadFailed(ConsoleError.Network), loaded).error).isEqualTo(ConsoleError.Network)
        val picked = reducer.reduce(AvailabilityAction.CellSelected(CellRef(0, 1)), loaded)
        assertThat(picked.cell).isEqualTo(CellRef(0, 1))
        assertThat(reducer.reduce(AvailabilityAction.CellClosed, picked).cell).isNull()
        val target = reducer.reduce(AvailabilityAction.TargetSelected(AvailabilityTarget.Kds), picked)
        assertThat(target.map).isNull()
        assertThat(target.cell).isNull()
        assertThat(target.loading).isTrue()
        assertThat(reducer.reduce(AvailabilityAction.PeriodSelected(AvailabilityPeriod.Month), picked).period).isEqualTo(AvailabilityPeriod.Month)
        assertThat(reducer.reduce(AvailabilityAction.Loaded(map, 8), picked).cell).isNull()
    }

    private val asked = mutableListOf<Pair<AvailabilityTarget, AvailabilityPeriod>>()

    private fun vm(router: IAvailabilityRouter, result: Outcome<AvailabilityMap, ConsoleError> = Outcome.Success(map)): AvailabilityViewModel {
        val load = mockk<LoadAvailability>()
        coEvery { load(any(), any(), any()) } coAnswers { asked += firstArg<AvailabilityTarget>() to secondArg<AvailabilityPeriod>(); result }
        return AvailabilityViewModel(load, router, CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()))
    }

    @Test
    fun `target and period changes reload the map`() = runTest {
        val vm = vm(mockk(relaxed = true))
        assertThat(vm.uiState.value.rows).hasSize(1)

        vm.onIntent(AvailabilityIntent.User.SelectTarget(AvailabilityTarget.Kds))
        vm.onIntent(AvailabilityIntent.User.SelectPeriod(AvailabilityPeriod.Week))
        vm.onIntent(AvailabilityIntent.User.Refresh)

        assertThat(asked).containsExactly(
            AvailabilityTarget.Api to AvailabilityPeriod.Day,
            AvailabilityTarget.Kds to AvailabilityPeriod.Day,
            AvailabilityTarget.Kds to AvailabilityPeriod.Week,
            AvailabilityTarget.Kds to AvailabilityPeriod.Week,
        ).inOrder()
        vm.onDestroy()
    }

    @Test
    fun `cell click selects it only inside the map, panel links go through the router`() = runTest {
        val router = mockk<IAvailabilityRouter>(relaxed = true)
        val vm = vm(router)

        vm.onIntent(AvailabilityIntent.User.SelectCell(3, 0))
        vm.onIntent(AvailabilityIntent.User.SelectCell(0, 7))
        assertThat(vm.uiState.value.cell).isNull()

        vm.onIntent(AvailabilityIntent.User.SelectCell(0, 1))
        assertThat(vm.uiState.value.cell).isNotNull()
        vm.onIntent(AvailabilityIntent.User.OpenIncident("i1"))
        vm.onIntent(AvailabilityIntent.User.OpenDevices)
        verify(exactly = 1) { router.openIncident("i1") }
        verify(exactly = 1) { router.openRestaurantDevices("r1", "Сокол") }

        vm.onIntent(AvailabilityIntent.User.CloseCell)
        assertThat(vm.uiState.value.cell).isNull()
        vm.onIntent(AvailabilityIntent.User.OpenDevices)
        verify(exactly = 1) { router.openRestaurantDevices(any(), any()) }
        vm.onDestroy()
    }

    @Test
    fun `failure is shown`() = runTest {
        val vm = vm(mockk(relaxed = true), Outcome.Failure(ConsoleError.Network))
        assertThat(vm.uiState.value.errorText).isEqualTo("Нет связи с сервером")
        vm.onDestroy()
    }
}
