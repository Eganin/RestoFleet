package ru.restofleet.console.feature.reports.ui.viewmodel

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.core.ui.SaveResult
import ru.restofleet.console.feature.reports.domain.AuditFilter
import ru.restofleet.console.feature.reports.domain.AuditPage
import ru.restofleet.console.feature.reports.domain.CsvFile
import ru.restofleet.console.feature.reports.domain.ReportPeriod
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.reports.domain.RestaurantRef
import ru.restofleet.console.feature.reports.domain.TabData

data class ReportsSession(
    val tab: ReportTab = ReportTab.Restaurants,
    val period: ReportPeriod = ReportPeriod.Week,
    val restaurantId: String? = null,
    val restaurants: List<RestaurantRef> = emptyList(),
    val data: TabData? = null,
    val audit: AuditPage? = null,
    val auditFilter: AuditFilter = AuditFilter(),
    val loading: Boolean = true,
    val error: ConsoleError? = null,
    val exporting: Boolean = false,
    /** Сообщение об итоге выгрузки (RV-12): ошибка сервера, сбой записи, «сохранён»; `null` — нет. */
    val notice: String? = null,
    val canReport: Boolean = false,
    val canAudit: Boolean = false,
) : MviState

sealed interface ReportsIntent : MviIntent {
    sealed interface User : ReportsIntent {
        data class SelectTab(val tab: ReportTab) : User
        data class SelectPeriod(val period: ReportPeriod) : User
        data class SelectRestaurant(val id: String?) : User
        data object Refresh : User
        data object Export : User
        data class AuditUserChanged(val text: String) : User
        data class AuditActionChanged(val action: String?) : User
        data class AuditObjectChanged(val objectType: String?) : User
        data object ApplyAuditFilter : User
        data object NextPage : User
        data object PrevPage : User
        data class OpenAuditRow(val id: String) : User

        /** Итог сохранения файла платформой после [ReportsEffect.SaveCsv] (RV-12, реш. 780). */
        data class ExportSaved(val result: SaveResult) : User
        data object DismissNotice : User
    }
}

sealed interface ReportsAction : MviAction {
    data object LoadStarted : ReportsAction
    data class ReportLoaded(val data: TabData) : ReportsAction
    data class AuditLoaded(val page: AuditPage) : ReportsAction
    data class LoadFailed(val error: ConsoleError) : ReportsAction
    data class TabSelected(val tab: ReportTab) : ReportsAction
    data class PeriodSelected(val period: ReportPeriod) : ReportsAction
    data class RestaurantSelected(val id: String?) : ReportsAction
    data class RestaurantsLoaded(val restaurants: List<RestaurantRef>) : ReportsAction
    data class AuditFilterChanged(val filter: AuditFilter) : ReportsAction
    data class RightsChanged(val canReport: Boolean, val canAudit: Boolean) : ReportsAction
    data object ExportStarted : ReportsAction
    data object ExportFinished : ReportsAction
    data class NoticeChanged(val text: String?) : ReportsAction
}

sealed interface ReportsEffect : MviEffect {
    /** Файл выгрузки готов: сохраняет платформа (диалог «Сохранить как»). */
    data class SaveCsv(val file: CsvFile) : ReportsEffect
}

@Immutable
data class TabUi(val tab: ReportTab, val title: String, val selected: Boolean)

@Immutable
data class ChoiceUi(val id: String?, val title: String, val selected: Boolean)

@Immutable
data class TableUi(val columns: List<String>, val rows: List<List<String>>)

@Immutable
data class AuditRowUi(
    val id: String,
    val time: String,
    val who: String,
    val action: String,
    val target: String,
    val summary: String,
    val details: List<String>,
    val canOpen: Boolean,
)

@Immutable
data class AuditUi(
    val rows: List<AuditRowUi>,
    val user: String,
    val actions: List<ChoiceUi>,
    val objectTypes: List<ChoiceUi>,
    val page: Int,
    val hasPrev: Boolean,
    val hasNext: Boolean,
)

@Immutable
data class ReportsUiState(
    val tabs: List<TabUi>,
    val periods: List<ChoiceUi>,
    val restaurants: List<ChoiceUi>,
    val table: TableUi?,
    val audit: AuditUi?,
    val loading: Boolean,
    val errorText: String?,
    val emptyText: String?,
    val canExport: Boolean,
    val exporting: Boolean,
    val notice: String?,
)
