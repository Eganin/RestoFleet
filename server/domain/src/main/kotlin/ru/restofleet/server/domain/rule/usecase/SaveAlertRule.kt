package ru.restofleet.server.domain.rule.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.rule.AlertRuleValidator
import ru.restofleet.server.domain.rule.AlertRuleWrite
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome

/**
 * `POST /alert-rules` ([id] = `null`) и `PUT /alert-rules/{id}` (FR-BE-32, реш. 619, 656): проверка по каталогу,
 * пара «правило + область + ref» уникальна (409 `rule_override_exists`), изменение — с `expectedVersion` (409
 * `version_mismatch`). Аудит `rule.create` / `rule.update`.
 */
class SaveAlertRule(
    private val rules: AlertRuleRepository,
    private val validator: AlertRuleValidator,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        id: String?,
        write: AlertRuleWrite,
        actor: AuditActor,
    ): Outcome<AlertRuleOverride, ServerError> =
        tx.transactional {
            val current = id?.let { rules.find(it) }
            val error = validator.validate(write) ?: conflict(id, current, write)
            if (error != null) return@transactional Outcome.Failure(error)
            val saved = AlertRuleOverride(
                id =
                    id ?: ids.newId(), rule = write.rule, scope = write.scope, ref = write.ref, enabled = write.enabled,
                params = write.params, durationSec = write.durationSec, workHoursOnly = write.workHoursOnly,
                version = (current?.version ?: 0) + 1, updatedAt = clock.nowMillis(), updatedBy = actor.login,
            )
            if (current == null) {
                rules.insert(saved)
            } else if (!rules.update(saved, current.version)) {
                return@transactional Outcome.Failure(ServerError.Conflict("version_mismatch"))
            }
            audit.record(
                actor, if (current == null) AuditActions.RULE_CREATE else AuditActions.RULE_UPDATE, AuditObjects.RULE,
                saved.id, "${saved.rule.code} ${saved.scope.code}/${saved.ref}: версия ${saved.version}",
            )
            Outcome.Success(saved)
        }

    private suspend fun conflict(id: String?, current: AlertRuleOverride?, write: AlertRuleWrite): ServerError? {
        val clash = rules.list(write.rule).firstOrNull { it.scope == write.scope && it.ref == write.ref && it.id != id }
        return when {
            id == null -> ServerError.Conflict("rule_override_exists").takeIf { clash != null }
            current == null -> ServerError.NotFound("alert_rule", id)
            current.version != write.expectedVersion -> ServerError.Conflict("version_mismatch")
            current.rule != write.rule -> ServerError.Validation("ruleId", "immutable")
            clash != null -> ServerError.Conflict("rule_override_exists")
            else -> null
        }
    }
}
