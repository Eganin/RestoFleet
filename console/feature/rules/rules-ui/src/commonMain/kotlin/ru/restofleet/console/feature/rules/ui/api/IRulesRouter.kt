package ru.restofleet.console.feature.rules.ui.api

interface IRulesRouter {
    /** Открыть правило: переопределения по областям и редактор. */
    fun openRule(ruleId: String)
}
