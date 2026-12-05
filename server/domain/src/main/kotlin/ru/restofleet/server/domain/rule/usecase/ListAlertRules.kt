package ru.restofleet.server.domain.rule.usecase

import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.AlertRuleRepository

/** `GET /alert-rules?ruleId=`: переопределения по областям. */
class ListAlertRules(
    private val rules: AlertRuleRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(rule: RuleId? = null): List<AlertRuleOverride> = tx.inTransaction { rules.list(rule) }
}
