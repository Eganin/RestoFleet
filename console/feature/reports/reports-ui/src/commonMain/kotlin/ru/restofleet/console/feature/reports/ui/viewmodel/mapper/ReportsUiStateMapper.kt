package ru.restofleet.console.feature.reports.ui.viewmodel.mapper

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.LocalTime
import ru.restofleet.console.core.common.Percent
import ru.restofleet.console.core.common.TimeZones
import ru.restofleet.console.feature.reports.domain.AuditLink
import ru.restofleet.console.feature.reports.domain.AuditLinks
import ru.restofleet.console.feature.reports.domain.AuditPage
import ru.restofleet.console.feature.reports.domain.AvailabilityRow
import ru.restofleet.console.feature.reports.domain.BackendRow
import ru.restofleet.console.feature.reports.domain.LoadAudit
import ru.restofleet.console.feature.reports.domain.ProblemDeviceRow
import ru.restofleet.console.feature.reports.domain.ReportPeriod
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.reports.domain.TabData
import ru.restofleet.console.feature.reports.ui.viewmodel.AuditRowUi
import ru.restofleet.console.feature.reports.ui.viewmodel.AuditUi
import ru.restofleet.console.feature.reports.ui.viewmodel.ChoiceUi
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsSession
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsUiState
import ru.restofleet.console.feature.reports.ui.viewmodel.TabUi
import ru.restofleet.console.feature.reports.ui.viewmodel.TableUi

/** Известные действия и объекты аудита для фильтров (значения — коды контракта). */
internal object AuditChoices {
    val ACTIONS = listOf(
        "restaurant.create", "restaurant.update", "shadow.update", "profile.update", "rule.create", "rule.update", "rule.delete",
        "command.send", "group_command.send", "alert.acknowledge", "alert.resolve", "provisioning.issue", "auth.login_failed",
    )
    val OBJECTS = listOf("restaurant", "device", "command", "alert", "incident", "profile", "rule", "user")
}

class ReportsUiStateMapper(private val offset: (Long) -> Int = TimeZones::offsetMinutes) {
    fun map(s: ReportsSession): ReportsUiState {
        val table = tableOf(s.data)
        val audit = s.audit?.takeIf { s.tab == ReportTab.Audit }?.let { audit(it, s) }
        return ReportsUiState(
            tabs = ReportTab.entries.filter { visible(it, s) }.map { TabUi(it, it.title, it == s.tab) },
            periods = ReportPeriod.entries.map { ChoiceUi(it.name, it.title, it == s.period) },
            restaurants = if (s.tab == ReportTab.Audit) emptyList() else listOf(ChoiceUi(null, "Все рестораны", s.restaurantId == null)) +
                s.restaurants.map { ChoiceUi(it.id, it.name, it.id == s.restaurantId) },
            table = table.takeIf { s.tab != ReportTab.Audit },
            audit = audit,
            loading = s.loading,
            errorText = s.error?.let(::errorText),
            emptyText = emptyText(s, table, audit),
            canExport = s.canReport && s.tab != ReportTab.Audit && !s.exporting && s.data != null,
            exporting = s.exporting,
            notice = s.notice,
        )
    }

    private fun visible(tab: ReportTab, s: ReportsSession) = if (tab == ReportTab.Audit) s.canAudit else s.canReport

    private fun emptyText(s: ReportsSession, table: TableUi?, audit: AuditUi?): String? = when {
        s.loading || s.error != null -> null
        s.tab == ReportTab.Audit -> if (audit != null && audit.rows.isEmpty()) "Записей за период нет" else null
        else -> if (table != null && table.rows.isEmpty()) "Данных за период нет" else null
    }

    private fun tableOf(data: TabData?): TableUi? = when (data) {
        null -> null
        is TabData.Restaurants -> TableUi(
            listOf("Ресторан", "Устройств", "Устройства онлайн", "Доступность бэкенда"),
            data.data.rows.map(::row),
        )
        is TabData.ProblemDevices -> TableUi(
            listOf("Устройство", "Ресторан", "Тревог", "Офлайн"),
            data.data.rows.map(::row),
        )
        is TabData.Backend -> TableUi(
            listOf("Ресторан", "Доступность", "p95, мс", "Инциденты"),
            data.data.rows.map(::row),
        )
    }

    private fun row(r: AvailabilityRow) =
        listOf("${r.restaurant.name} · ${r.restaurant.code}", r.devices.toString(), ratio(r.deviceOnlineRatio), ratio(r.backendUpRatio))

    private fun row(r: ProblemDeviceRow) =
        listOf(r.name ?: r.deviceId, "${r.restaurant.name} · ${r.restaurant.code}", r.alerts.toString(), "${r.offlineMin} мин")

    private fun row(r: BackendRow) = listOf(
        "${r.restaurant.name} · ${r.restaurant.code}",
        ratio(r.upRatio),
        r.p95Ms?.toString() ?: "—",
        r.incidents.filterValues { it > 0 }.entries.joinToString(", ") { "${it.key}: ${it.value}" }.ifEmpty { "нет" },
    )

    private fun ratio(v: Double?) = v?.let { Percent.format(it) } ?: "—"

    private fun audit(page: AuditPage, s: ReportsSession) = AuditUi(
        rows = page.records.map { r ->
            AuditRowUi(
                id = r.id,
                time = LocalTime.dayMonthTime(r.ts, offset(r.ts)),
                who = if (r.login.isEmpty()) "—" else "${r.login}${if (r.role.isEmpty()) "" else " · ${r.role}"}",
                action = r.action,
                target = r.objectType + (r.objectId?.let { " · $it" } ?: ""),
                summary = r.summary,
                details = r.details.map { "${it.key}: ${it.value}" },
                canOpen = AuditLinks.of(r) != null,
            )
        },
        user = s.auditFilter.user,
        actions = listOf(ChoiceUi(null, "Все действия", s.auditFilter.action == null)) +
            AuditChoices.ACTIONS.map { ChoiceUi(it, it, it == s.auditFilter.action) },
        objectTypes = listOf(ChoiceUi(null, "Все объекты", s.auditFilter.objectType == null)) +
            AuditChoices.OBJECTS.map { ChoiceUi(it, it, it == s.auditFilter.objectType) },
        page = page.offset / LoadAudit.PAGE_SIZE + 1,
        hasPrev = page.offset > 0,
        hasNext = page.hasMore,
    )

    private fun errorText(e: ConsoleError) = when (e) {
        ConsoleError.Network -> "Нет связи с сервером"
        ConsoleError.Forbidden -> "Недостаточно прав для просмотра"
        else -> "Не удалось загрузить данные"
    }
}
