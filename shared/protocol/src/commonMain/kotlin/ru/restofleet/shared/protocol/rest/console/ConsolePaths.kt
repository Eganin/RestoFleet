package ru.restofleet.shared.protocol.rest.console

import ru.restofleet.shared.protocol.rest.RestPaths

/**
 * Пути REST API консоли (ТЗ 8.2, `docs/openapi.yaml`). [ALL] — шаблоны с `{id}`: тест `server:api` сверяет их со
 * спецификацией, функции подставляют идентификатор (он должен быть уже проверен: `DeviceId` и UUID без `/`).
 */
@Suppress("TooManyFunctions") // по функции на путь с идентификатором
object ConsolePaths {
    private const val P = RestPaths.API_PREFIX

    const val LOGIN = "$P/auth/login"
    const val REFRESH = "$P/auth/refresh"
    const val LOGOUT = "$P/auth/logout"
    const val SUMMARY = "$P/summary"
    const val RESTAURANTS = "$P/restaurants"
    const val DEVICES = "$P/devices"
    const val ALERTS = "$P/alerts"
    const val INCIDENTS = "$P/incidents"
    const val PROVISIONING_TOKENS = "$P/provisioning/tokens"
    const val WS = "$P/ws"

    // Д (ДМ1, реш. 611)
    const val ME = "$P/me"
    const val AUDIT = "$P/audit"
    const val GROUP_COMMANDS = "$P/group-commands"
    const val PARAM_PROFILES = "$P/param-profiles"
    const val ALERT_RULES = "$P/alert-rules"
    const val ALERT_RULE_SPECS = "$ALERT_RULES/specs"
    const val AVAILABILITY = "$P/availability"
    const val REPORTS = "$P/reports"

    /** Заголовок подтверждения опасной команды (реш. 613): значение — `CommandConfirmationDto.confirmToken`. */
    const val CONFIRM_HEADER = "X-RF-Confirm"

    val ALL: List<String> = listOf(
        LOGIN, REFRESH, LOGOUT, SUMMARY, RESTAURANTS, "$RESTAURANTS/{id}", DEVICES, "$DEVICES/{id}",
        "$DEVICES/{id}/telemetry", "$DEVICES/{id}/probes", "$DEVICES/{id}/events", "$DEVICES/{id}/shadow",
        "$DEVICES/{id}/commands", "$P/commands/{cmdId}", ALERTS, "$ALERTS/{id}", INCIDENTS, "$INCIDENTS/{id}",
        PROVISIONING_TOKENS, WS,
        ME, AUDIT, "$RESTAURANTS/{id}/commands", "$GROUP_COMMANDS/{id}", PARAM_PROFILES,
        "$PARAM_PROFILES/{scope}/{ref}", "$PARAM_PROFILES/{scope}/{ref}/applied", "$DEVICES/{id}/desired/resolved",
        ALERT_RULE_SPECS, ALERT_RULES, "$ALERT_RULES/{id}", AVAILABILITY, "$REPORTS/${ReportKinds.RESTAURANTS}",
        "$REPORTS/${ReportKinds.PROBLEM_DEVICES}", "$REPORTS/${ReportKinds.BACKEND}",
    )

    fun restaurant(id: String): String = "$RESTAURANTS/$id"
    fun device(id: String): String = "$DEVICES/$id"
    fun deviceTelemetry(id: String): String = "$DEVICES/$id/telemetry"
    fun deviceProbes(id: String): String = "$DEVICES/$id/probes"
    fun deviceEvents(id: String): String = "$DEVICES/$id/events"
    fun deviceShadow(id: String): String = "$DEVICES/$id/shadow"
    fun deviceCommands(id: String): String = "$DEVICES/$id/commands"
    fun command(cmdId: String): String = "$P/commands/$cmdId"
    fun alert(id: String): String = "$ALERTS/$id"
    fun incident(id: String): String = "$INCIDENTS/$id"
    fun restaurantCommands(id: String): String = "$RESTAURANTS/$id/commands"
    fun groupCommand(id: String): String = "$GROUP_COMMANDS/$id"

    /** [ref] = `null` — глобальный профиль (`ProfileScopes.GLOBAL_REF`). */
    fun paramProfile(scope: String, ref: String?): String = "$PARAM_PROFILES/$scope/${ref ?: ProfileScopes.GLOBAL_REF}"
    fun paramProfileApplied(scope: String, ref: String?): String = "${paramProfile(scope, ref)}/applied"
    fun deviceDesiredResolved(id: String): String = "$DEVICES/$id/desired/resolved"
    fun alertRule(id: String): String = "$ALERT_RULES/$id"
    fun report(kind: String): String = "$REPORTS/$kind"
}
