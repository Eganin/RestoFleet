package ru.restofleet.console.feature.reports.ui.viewmodel

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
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
import ru.restofleet.console.core.ui.SaveResult
import ru.restofleet.console.feature.reports.domain.AuditFilter
import ru.restofleet.console.feature.reports.domain.AuditRecord
import ru.restofleet.console.feature.reports.domain.AvailabilityRow
import ru.restofleet.console.feature.reports.domain.BackendRow
import ru.restofleet.console.feature.reports.domain.CsvFile
import ru.restofleet.console.feature.reports.domain.ExportReportCsv
import ru.restofleet.console.feature.reports.domain.LoadAudit
import ru.restofleet.console.feature.reports.domain.LoadReport
import ru.restofleet.console.feature.reports.domain.LoadReportRestaurants
import ru.restofleet.console.feature.reports.domain.ProblemDeviceRow
import ru.restofleet.console.feature.reports.domain.ReportData
import ru.restofleet.console.feature.reports.domain.ReportPeriod
import ru.restofleet.console.feature.reports.domain.ReportQuery
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.reports.domain.ReportsRepository
import ru.restofleet.console.feature.reports.domain.RestaurantRef
import ru.restofleet.console.feature.reports.ui.api.IReportsRouter
import ru.restofleet.console.feature.reports.ui.viewmodel.mapper.ReportsUiStateMapper
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

class ReportsTest {
    private val sokol = RestaurantRef("r1", "MSK-01", "Сокол")

    private class Repo : ReportsRepository {
        var availability: Outcome<ReportData<AvailabilityRow>, ConsoleError>? = null
        var csv: Outcome<CsvFile, ConsoleError> = Outcome.Success(CsvFile("r.csv", byteArrayOf(1, 2)))
        var audit: Outcome<List<AuditRecord>, ConsoleError> = Outcome.Success(emptyList())
        val queries = mutableListOf<ReportQuery>()
        val auditCalls = mutableListOf<Triple<AuditFilter, Int, Int>>()
        val sokol = RestaurantRef("r1", "MSK-01", "Сокол")
        override suspend fun restaurants(): Outcome<List<RestaurantRef>, ConsoleError> = Outcome.Success(listOf(sokol))
        override suspend fun availability(query: ReportQuery): Outcome<ReportData<AvailabilityRow>, ConsoleError> {
            queries += query
            return availability ?: Outcome.Success(ReportData(query.from, query.to, listOf(AvailabilityRow(sokol, 6, 0.9, null))))
        }
        override suspend fun problemDevices(query: ReportQuery): Outcome<ReportData<ProblemDeviceRow>, ConsoleError> =
            Outcome.Success(ReportData(query.from, query.to, listOf(ProblemDeviceRow("d1", null, sokol, 2, 75))))
        override suspend fun backend(query: ReportQuery): Outcome<ReportData<BackendRow>, ConsoleError> =
            Outcome.Success(ReportData(query.from, query.to, listOf(BackendRow(sokol, 0.997, 820, mapOf("degradation" to 1, "x" to 0)))))
        override suspend fun csv(tab: ReportTab, query: ReportQuery) = csv
        override suspend fun audit(filter: AuditFilter, from: Long, to: Long, offset: Int, limit: Int): Outcome<List<AuditRecord>, ConsoleError> {
            auditCalls += Triple(filter, offset, limit)
            return audit
        }
    }

    private fun record(id: String, type: String = "device", objectId: String? = "d1") =
        AuditRecord(id, 1_796_468_400_000L, "ivanova", "support", "shadow.update", type, objectId, "Изменена тень", mapOf("telemetry.intervalSec" to "60"))

    private val clock = Clock { 1_796_468_400_000L }
    private val permissions = UserPermissions()
    private val router = mockk<IReportsRouter>(relaxed = true)

    private fun vm(repo: Repo, tab: ReportTab = ReportTab.Restaurants, rights: List<String> = listOf(Rights.REPORT_READ, Rights.AUDIT_READ)): ReportsViewModel {
        permissions.set(rights)
        return ReportsViewModel(
            tab, LoadReportRestaurants(repo), LoadReport(repo, clock), ExportReportCsv(repo, clock), LoadAudit(repo, clock),
            ObservePermissions(permissions), router, CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )
    }

    @Test
    fun `restaurants report is a table, empty ratios are dashes`() = runTest {
        val vm = vm(Repo())

        val ui = vm.uiState.value
        assertThat(ui.tabs.map { it.title }).containsExactly("Доступность ресторанов", "Проблемные устройства", "Бэкенд", "Аудит").inOrder()
        assertThat(ui.table!!.columns).containsExactly("Ресторан", "Устройств", "Устройства онлайн", "Доступность бэкенда").inOrder()
        assertThat(ui.table!!.rows.single()).containsExactly("Сокол · MSK-01", "6", "90.0 %", "—").inOrder()
        assertThat(ui.restaurants.map { it.title }).containsExactly("Все рестораны", "Сокол").inOrder()
        assertThat(ui.periods.single { it.selected }.title).isEqualTo("7 сут")
        assertThat(ui.canExport).isTrue()
        vm.onDestroy()
    }

    @Test
    fun `other tabs render their own columns and rows`() = runTest {
        val vm = vm(Repo())

        vm.onIntent(ReportsIntent.User.SelectTab(ReportTab.ProblemDevices))
        assertThat(vm.uiState.value.table!!.rows.single()).containsExactly("d1", "Сокол · MSK-01", "2", "75 мин").inOrder()

        vm.onIntent(ReportsIntent.User.SelectTab(ReportTab.Backend))
        assertThat(vm.uiState.value.table!!.rows.single()).containsExactly("Сокол · MSK-01", "99.7 %", "820", "degradation: 1").inOrder()
        vm.onDestroy()
    }

    @Test
    fun `period and restaurant narrow the query`() = runTest {
        val repo = Repo()
        val vm = vm(repo)

        vm.onIntent(ReportsIntent.User.SelectPeriod(ReportPeriod.Day))
        vm.onIntent(ReportsIntent.User.SelectRestaurant("r1"))

        assertThat(repo.queries.last().restaurantId).isEqualTo("r1")
        assertThat(repo.queries.last().to - repo.queries.last().from).isEqualTo(86_400_000L)
        assertThat(vm.uiState.value.restaurants.single { it.selected }.id).isEqualTo("r1")
        vm.onIntent(ReportsIntent.User.SelectRestaurant(null))
        assertThat(repo.queries.last().restaurantId).isNull()
        vm.onDestroy()
    }

    @Test
    fun `export hands the file to the platform and only report tabs can export`() = runTest {
        val vm = vm(Repo())

        vm.effect.test {
            vm.onIntent(ReportsIntent.User.Export)
            val effect = awaitItem() as ReportsEffect.SaveCsv
            assertThat(effect.file.name).isEqualTo("r.csv")
        }
        assertThat(vm.uiState.value.exporting).isFalse()
        vm.onIntent(ReportsIntent.User.SelectTab(ReportTab.Audit))
        assertThat(vm.uiState.value.canExport).isFalse()
        vm.onIntent(ReportsIntent.User.Export)
        assertThat(vm.uiState.value.exporting).isFalse()
        vm.onDestroy()
    }

    @Test
    fun `a failed export is reported with a message`() = runTest {
        // RV-12 (реш. 780): сообщение — в состоянии экрана, а не в эффекте, который контейнер не показывал
        val repo = Repo().apply { csv = Outcome.Failure(ConsoleError.Network) }
        val vm = vm(repo)

        vm.onIntent(ReportsIntent.User.Export)

        assertThat(vm.uiState.value.notice).contains("CSV")
        assertThat(vm.uiState.value.exporting).isFalse()
        vm.onIntent(ReportsIntent.User.DismissNotice)
        assertThat(vm.uiState.value.notice).isNull()
        vm.onDestroy()
    }

    @Test
    fun `the save outcome of the platform becomes a notice, a cancel says nothing`() = runTest {
        val vm = vm(Repo())

        vm.onIntent(ReportsIntent.User.ExportSaved(SaveResult.FAILED))
        assertThat(vm.uiState.value.notice).isEqualTo("Не удалось сохранить файл")
        vm.onIntent(ReportsIntent.User.ExportSaved(SaveResult.SAVED))
        assertThat(vm.uiState.value.notice).isEqualTo("Файл CSV сохранён")
        vm.onIntent(ReportsIntent.User.ExportSaved(SaveResult.UNSUPPORTED))
        assertThat(vm.uiState.value.notice).isEqualTo("Сохранение файлов здесь недоступно")
        vm.onIntent(ReportsIntent.User.ExportSaved(SaveResult.CANCELLED))
        assertThat(vm.uiState.value.notice).isNull()
        vm.onDestroy()
    }

    @Test
    fun `audit tab shows rows with filters, readable time and links`() = runTest {
        val repo = Repo().apply { audit = Outcome.Success(listOf(record("a"), record("b", "command", "c1"))) }
        val vm = vm(repo, ReportTab.Audit)

        val audit = vm.uiState.value.audit!!
        assertThat(audit.rows.map { it.canOpen }).containsExactly(true, false).inOrder()
        assertThat(audit.rows.first().who).isEqualTo("ivanova · support")
        assertThat(audit.rows.first().target).isEqualTo("device · d1")
        assertThat(audit.rows.first().details).containsExactly("telemetry.intervalSec: 60")
        assertThat(audit.rows.first().time).matches("\\d\\d\\.\\d\\d \\d\\d:\\d\\d")
        assertThat(audit.actions.first().title).isEqualTo("Все действия")
        assertThat(vm.uiState.value.restaurants).isEmpty()
        assertThat(vm.uiState.value.table).isNull()
        vm.onDestroy()
    }

    @Test
    fun `audit filters apply by action and object at once, by user on request`() = runTest {
        val repo = Repo()
        val vm = vm(repo, ReportTab.Audit)
        val before = repo.auditCalls.size

        vm.onIntent(ReportsIntent.User.AuditUserChanged(" ivanova "))
        assertThat(repo.auditCalls).hasSize(before)
        vm.onIntent(ReportsIntent.User.ApplyAuditFilter)
        assertThat(repo.auditCalls.last().first.user).isEqualTo("ivanova")

        vm.onIntent(ReportsIntent.User.AuditActionChanged("shadow.update"))
        vm.onIntent(ReportsIntent.User.AuditObjectChanged("device"))
        assertThat(repo.auditCalls.last().first).isEqualTo(AuditFilter("ivanova", "shadow.update", "device", ReportPeriod.Week))
        assertThat(vm.uiState.value.audit!!.actions.single { it.selected }.id).isEqualTo("shadow.update")

        vm.onIntent(ReportsIntent.User.SelectPeriod(ReportPeriod.Day))
        assertThat(repo.auditCalls.last().first.period).isEqualTo(ReportPeriod.Day)
        vm.onDestroy()
    }

    @Test
    fun `audit pages go forward and back by fifty`() = runTest {
        val repo = Repo().apply { audit = Outcome.Success(List(LoadAudit.PAGE_SIZE) { record("a$it") }) }
        val vm = vm(repo, ReportTab.Audit)
        assertThat(vm.uiState.value.audit!!.hasNext).isTrue()
        assertThat(vm.uiState.value.audit!!.hasPrev).isFalse()

        vm.onIntent(ReportsIntent.User.NextPage)
        assertThat(repo.auditCalls.last().second).isEqualTo(50)
        assertThat(vm.uiState.value.audit!!.page).isEqualTo(2)
        assertThat(vm.uiState.value.audit!!.hasPrev).isTrue()

        repo.audit = Outcome.Success(listOf(record("z")))
        vm.onIntent(ReportsIntent.User.NextPage)
        assertThat(repo.auditCalls.last().second).isEqualTo(100)
        assertThat(vm.uiState.value.audit!!.hasNext).isFalse()
        val calls = repo.auditCalls.size
        vm.onIntent(ReportsIntent.User.NextPage)
        assertThat(repo.auditCalls).hasSize(calls)

        vm.onIntent(ReportsIntent.User.PrevPage)
        assertThat(repo.auditCalls.last().second).isEqualTo(50)
        vm.onIntent(ReportsIntent.User.Refresh)
        assertThat(repo.auditCalls.last().second).isEqualTo(50)
        vm.onDestroy()
    }

    @Test
    fun `a row leads to its object, rows without a screen do nothing`() = runTest {
        val repo = Repo().apply {
            audit = Outcome.Success(listOf(record("d"), record("r", "restaurant", "r1"), record("i", "incident", "i1"), record("c", "command", "c1")))
        }
        val vm = vm(repo, ReportTab.Audit)

        listOf("d", "r", "i", "c", "unknown").forEach { vm.onIntent(ReportsIntent.User.OpenAuditRow(it)) }

        verify(exactly = 1) { router.openDevice("d1") }
        verify(exactly = 1) { router.openRestaurant("r1") }
        verify(exactly = 1) { router.openIncident("i1") }
        vm.onDestroy()
    }

    @Test
    fun `rights - audit only users start on the audit tab, others cannot open tabs they may not see`() = runTest {
        val auditOnly = vm(Repo(), ReportTab.Restaurants, rights = listOf(Rights.AUDIT_READ))
        assertThat(auditOnly.uiState.value.tabs.map { it.tab }).containsExactly(ReportTab.Audit)
        assertThat(auditOnly.uiState.value.audit).isNotNull()
        auditOnly.onIntent(ReportsIntent.User.SelectTab(ReportTab.Backend))
        assertThat(auditOnly.uiState.value.tabs.single().selected).isTrue()
        auditOnly.onDestroy()

        val reportsOnly = vm(Repo(), ReportTab.Audit, rights = listOf(Rights.REPORT_READ))
        assertThat(reportsOnly.uiState.value.tabs.map { it.tab }).doesNotContain(ReportTab.Audit)
        assertThat(reportsOnly.uiState.value.table).isNotNull()
        reportsOnly.onIntent(ReportsIntent.User.SelectTab(ReportTab.Audit))
        assertThat(reportsOnly.uiState.value.table).isNotNull()
        reportsOnly.onDestroy()

        val nothing = vm(Repo(), rights = emptyList())
        assertThat(nothing.uiState.value.tabs).isEmpty()
        assertThat(nothing.uiState.value.errorText).contains("прав")
        nothing.onDestroy()
    }

    @Test
    fun `states - empty, error and loading texts`() {
        val mapper = ReportsUiStateMapper { 0 }
        val data = ReportsSession(loading = false, canReport = true, canAudit = true)
        assertThat(mapper.map(data.copy(data = ru.restofleet.console.feature.reports.domain.TabData.Restaurants(ReportData(0, 1, emptyList())))).emptyText)
            .isEqualTo("Данных за период нет")
        assertThat(mapper.map(data.copy(tab = ReportTab.Audit, audit = ru.restofleet.console.feature.reports.domain.AuditPage(emptyList(), 0, false))).emptyText)
            .isEqualTo("Записей за период нет")
        assertThat(mapper.map(data.copy(error = ConsoleError.Network)).errorText).isEqualTo("Нет связи с сервером")
        assertThat(mapper.map(data.copy(error = ConsoleError.Server(500, null))).errorText).contains("Не удалось")
        assertThat(mapper.map(ReportsSession()).emptyText).isNull()
        assertThat(ReportsReducer().reduce(ReportsAction.TabSelected(ReportTab.Backend), ReportsSession()).tab).isEqualTo(ReportTab.Backend)
    }
}
