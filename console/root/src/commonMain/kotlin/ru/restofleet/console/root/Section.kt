package ru.restofleet.console.root

import ru.restofleet.shared.protocol.rest.console.PermissionCodes

/**
 * Секции боковой навигации Desktop (FR-CN-01…15, реш. 623). [read] — право, без которого секция скрыта;
 * [root] — экран списка (панель `main`).
 */
enum class Section(val title: String, val glyph: String, val read: String?, val root: Screen) {
    Overview("Обзор", "◉", PermissionCodes.SUMMARY_READ, Screen.Dashboard),
    Incidents("Инциденты", "⚑", PermissionCodes.INCIDENT_READ, Screen.IncidentList),
    Availability("Доступность", "▦", PermissionCodes.AVAILABILITY_READ, Screen.Availability),
    Restaurants("Рестораны", "⌂", PermissionCodes.RESTAURANT_READ, Screen.Restaurants),
    Devices("Устройства", "▤", PermissionCodes.DEVICE_READ, Screen.Devices(problemsOnly = true)),
    Alerts("Тревоги", "▲", PermissionCodes.ALERT_READ, Screen.AlertList),
    Profiles("Профили", "☰", PermissionCodes.PROFILE_READ, Screen.Profiles),
    Rules("Правила", "⚙", PermissionCodes.RULE_READ, Screen.Rules),
    Reports("Отчёты", "▥", PermissionCodes.REPORT_READ, Screen.Reports),
    Audit("Аудит", "✎", PermissionCodes.AUDIT_READ, Screen.Audit),
}

/** Вкладка Android → секция Desktop (экраны вызывают `switchTab`, не зная о раскладке). */
fun Tab.toSection(): Section = when (this) {
    Tab.Overview -> Section.Overview
    Tab.Devices -> Section.Devices
    Tab.Alerts -> Section.Alerts
    Tab.Restaurants -> Section.Restaurants
}

/**
 * Экран, который на Desktop заменяет список секции (а не открывается карточкой рядом): список устройств с фильтром
 * ресторана. Остальное открывается в панели `details` активной секции.
 */
internal fun Screen.listSection(): Section? = if (this is Screen.Devices) Section.Devices else null
