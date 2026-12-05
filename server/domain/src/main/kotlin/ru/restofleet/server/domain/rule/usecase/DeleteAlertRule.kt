package ru.restofleet.server.domain.rule.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.shared.kernel.Outcome

/** `DELETE /alert-rules/{id}`: действует нижний уровень; аудит `rule.delete`. */
class DeleteAlertRule(
    private val rules: AlertRuleRepository,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(id: String, actor: AuditActor): Outcome<Unit, ServerError> = tx.transactional {
        val current = rules.find(id) ?: return@transactional Outcome.Failure(ServerError.NotFound("alert_rule", id))
        rules.delete(id)
        audit.record(
            actor, AuditActions.RULE_DELETE, AuditObjects.RULE, id,
            "${current.rule.code} ${current.scope.code}/${current.ref}: удалено",
        )
        Outcome.Success(Unit)
    }
}
