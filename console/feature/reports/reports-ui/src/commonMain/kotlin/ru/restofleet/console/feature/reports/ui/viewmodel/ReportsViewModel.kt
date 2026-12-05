package ru.restofleet.console.feature.reports.ui.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.core.ui.SaveResult
import ru.restofleet.console.feature.reports.domain.AuditFilter
import ru.restofleet.console.feature.reports.domain.AuditLink
import ru.restofleet.console.feature.reports.domain.AuditLinks
import ru.restofleet.console.feature.reports.domain.ExportReportCsv
import ru.restofleet.console.feature.reports.domain.LoadAudit
import ru.restofleet.console.feature.reports.domain.LoadReport
import ru.restofleet.console.feature.reports.domain.LoadReportRestaurants
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.reports.ui.api.IReportsRouter
import ru.restofleet.console.feature.reports.ui.viewmodel.mapper.ReportsUiStateMapper
import ru.restofleet.shared.kernel.Outcome

/**
 * Отчёты и аудит (FR-CN-14): вкладки, период, ресторан, таблицы, экспорт CSV (файл сохраняет платформа),
 * аудит с фильтрами «пользователь, действие, объект, период», постранично; строка аудита ведёт к объекту.
 */
class ReportsViewModel(
    initialTab: ReportTab,
    private val loadRestaurants: LoadReportRestaurants,
    private val loadReport: LoadReport,
    private val exportCsv: ExportReportCsv,
    private val loadAudit: LoadAudit,
    observePermissions: ObservePermissions,
    private val router: IReportsRouter,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<ReportsSession, ReportsUiState, ReportsIntent, ReportsAction, ReportsEffect>(
    store = MviStore(ReportsSession(tab = initialTab), ReportsReducer(), ReportsUiStateMapper()::map),
    scope = scope,
) {
    private var loading: Job? = null

    init {
        scope.launch {
            observePermissions().collect {
                reduce(ReportsAction.RightsChanged(it.has(Rights.REPORT_READ), it.has(Rights.AUDIT_READ)))
                fallbackTab()
                if (it.has(Rights.REPORT_READ)) loadRestaurantList()
                load(0)
            }
        }
    }

    override fun onIntent(intent: ReportsIntent) {
        when (intent) {
            is ReportsIntent.User.SelectTab -> select(intent.tab)
            is ReportsIntent.User.SelectPeriod -> reloadAfter(ReportsAction.PeriodSelected(intent.period))
            is ReportsIntent.User.SelectRestaurant -> reloadAfter(ReportsAction.RestaurantSelected(intent.id))
            ReportsIntent.User.Refresh -> load(state.audit?.offset ?: 0)
            ReportsIntent.User.Export -> export()
            is ReportsIntent.User.ExportSaved -> reduce(ReportsAction.NoticeChanged(savedNotice(intent.result)))
            ReportsIntent.User.DismissNotice -> reduce(ReportsAction.NoticeChanged(null))
            is ReportsIntent.User.AuditUserChanged -> filter { it.copy(user = intent.text) }
            is ReportsIntent.User.AuditActionChanged -> filterAndLoad { it.copy(action = intent.action) }
            is ReportsIntent.User.AuditObjectChanged -> filterAndLoad { it.copy(objectType = intent.objectType) }
            ReportsIntent.User.ApplyAuditFilter -> load(0)
            ReportsIntent.User.NextPage -> state.audit?.takeIf { it.hasMore }?.let { load(it.offset + LoadAudit.PAGE_SIZE) }
            ReportsIntent.User.PrevPage ->
                state.audit?.takeIf { it.offset > 0 }?.let { load((it.offset - LoadAudit.PAGE_SIZE).coerceAtLeast(0)) }
            is ReportsIntent.User.OpenAuditRow -> open(intent.id)
        }
    }

    /** Первая вкладка недоступна по правам — открывается первая доступная. */
    private fun fallbackTab() {
        val allowed = if (state.tab == ReportTab.Audit) state.canAudit else state.canReport
        val alternative = when {
            state.canReport -> ReportTab.Restaurants
            state.canAudit -> ReportTab.Audit
            else -> null
        }
        if (!allowed && alternative != null) reduce(ReportsAction.TabSelected(alternative))
    }

    private fun select(tab: ReportTab) {
        val allowed = if (tab == ReportTab.Audit) state.canAudit else state.canReport
        if (allowed && tab != state.tab) {
            reduce(ReportsAction.TabSelected(tab))
            load(0)
        }
    }

    private fun reloadAfter(action: ReportsAction) {
        reduce(action)
        load(0)
    }

    private fun filter(change: (AuditFilter) -> AuditFilter) = reduce(ReportsAction.AuditFilterChanged(change(state.auditFilter)))

    private fun filterAndLoad(change: (AuditFilter) -> AuditFilter) {
        filter(change)
        load(0)
    }

    private fun open(id: String) {
        val record = state.audit?.records?.firstOrNull { it.id == id } ?: return
        when (val link = AuditLinks.of(record)) {
            is AuditLink.Device -> router.openDevice(link.id)
            is AuditLink.Restaurant -> router.openRestaurant(link.id)
            is AuditLink.Incident -> router.openIncident(link.id)
            null -> Unit
        }
    }

    private fun export() {
        if (state.exporting || state.tab == ReportTab.Audit || !state.canReport) return
        reduce(ReportsAction.ExportStarted)
        scope.launch {
            when (val result = exportCsv(state.tab, state.period, state.restaurantId)) {
                is Outcome.Success -> emitEffect(ReportsEffect.SaveCsv(result.value))
                is Outcome.Failure -> reduce(ReportsAction.NoticeChanged("Не удалось сформировать CSV"))
            }
            reduce(ReportsAction.ExportFinished)
        }
    }

    private fun savedNotice(result: SaveResult): String? = when (result) {
        SaveResult.SAVED -> "Файл CSV сохранён"
        SaveResult.FAILED -> "Не удалось сохранить файл"
        SaveResult.UNSUPPORTED -> "Сохранение файлов здесь недоступно"
        SaveResult.CANCELLED -> null
    }

    private fun loadRestaurantList() {
        scope.launch { (loadRestaurants() as? Outcome.Success)?.let { reduce(ReportsAction.RestaurantsLoaded(it.value)) } }
    }

    private fun load(offset: Int) {
        val tab = state.tab
        val allowed = if (tab == ReportTab.Audit) state.canAudit else state.canReport
        if (!allowed) {
            reduce(ReportsAction.LoadFailed(ConsoleError.Forbidden))
            return
        }
        loading?.cancel()
        reduce(ReportsAction.LoadStarted)
        loading = scope.launch {
            if (tab == ReportTab.Audit) {
                when (val r = loadAudit(state.auditFilter, offset)) {
                    is Outcome.Success -> reduce(ReportsAction.AuditLoaded(r.value))
                    is Outcome.Failure -> reduce(ReportsAction.LoadFailed(r.error))
                }
            } else {
                when (val r = loadReport(tab, state.period, state.restaurantId)) {
                    is Outcome.Success -> reduce(ReportsAction.ReportLoaded(r.value))
                    is Outcome.Failure -> reduce(ReportsAction.LoadFailed(r.error))
                }
            }
        }
    }
}
