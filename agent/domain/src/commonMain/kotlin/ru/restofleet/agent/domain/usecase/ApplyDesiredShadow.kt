package ru.restofleet.agent.domain.usecase

import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.model.MessageKind
import ru.restofleet.agent.domain.model.OutgoingMessage
import ru.restofleet.agent.domain.model.ProbeTarget
import ru.restofleet.agent.domain.port.PayloadEncoder
import ru.restofleet.agent.domain.port.ShadowStore
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.shadow.DesiredLimits
import ru.restofleet.shared.shadow.VersionDecision
import ru.restofleet.shared.shadow.isValidPackageName
import ru.restofleet.shared.shadow.validateDesired

/**
 * Применяет `shadow/desired`: решение по версии и валидация — общие из `shared:shadow` ([VersionDecision],
 * [validateDesired], реш. 225). Версия старее сохранённой игнорируется, новее — сохраняется, и в обоих «неигнорируемых»
 * случаях публикуется `reported` (повтор той же версии только повторяет `reported`). Невалидные поля не применяются:
 * интервал вне диапазона оставляет прежний применённый (без прежней тени — 30 с), причины идут в `errors`. Сохранённую
 * тень циклы читают сами (интервал телеметрии, цели проб, отслеживаемые пакеты, 3.6b). Сбой хранилища пробрасывается:
 * `reported` о неприменённой версии не публикуется.
 *
 * Поля Д (AG-52): неверные имена `allowedApps` отбрасываются (`allowedApps:empty`, `allowedApps:invalid_name:<имя>`),
 * ошибки `workHours` идут в `errors` как `workHours:<день>[i]:<код>` (часы сохраняются: неверные интервалы
 * `WorkSchedule.isOpen` игнорирует). Политики устройства ([devicePolicy]: киоск, allowlist) применяются и для новой,
 * и для той же версии — так киоск восстанавливается после перезагрузки по retained `desired`; их ошибки дописываются
 * в `errors`. Без связи то же делает `ReapplyDevicePolicy` при старте агента.
 */
class ApplyDesiredShadow(
    private val store: ShadowStore,
    private val publish: PublishOrBuffer,
    private val encoder: PayloadEncoder,
    private val clock: Clock,
    private val devicePolicy: ApplyDevicePolicy? = null,
) {
    suspend operator fun invoke(d: DesiredShadow) {
        val decision = VersionDecision.of(store.appliedVersion(), d.version)
        if (decision == VersionDecision.IGNORE_OLDER) return
        val check = validateDesired(
            d.telemetryIntervalSec, d.watchedApps, d.probes, ProbeTarget::id, ProbeTarget::url, { it.kind.code },
        )
        // Неверный интервал поле не меняет: берётся интервал прежней тени (Ruling 279, решение 177)
        val interval = check.telemetryIntervalSec
            ?: store.load()?.telemetryIntervalSec
            ?: DesiredLimits.DEFAULT_TELEMETRY_INTERVAL_SEC
        val allowed = d.allowedApps?.let(::validateAllowedApps)
        val hoursErrors = d.workHours?.validate().orEmpty().map { "$WORK_HOURS:$it" }
        val valid = d.copy(
            telemetryIntervalSec = interval,
            watchedApps = check.watchedApps,
            probes = check.probes,
            allowedApps = allowed?.first,
        )
        if (decision == VersionDecision.APPLY_NEWER) store.save(valid)
        val policyErrors = devicePolicy?.invoke(valid).orEmpty()
        val now = clock.nowMillis()
        publish(
            OutgoingMessage(
                kind = MessageKind.SHADOW_REPORTED,
                payload = encoder.reported(
                    valid,
                    now,
                    check.errors + allowed?.second.orEmpty() + hoursErrors + policyErrors,
                ),
                qos = REPORTED_QOS,
                createdAt = now,
            ),
        )
    }

    /** Пакеты allowlist: пустые и с неверным именем отбрасываются с ошибкой, повторы схлопываются. */
    private fun validateAllowedApps(apps: List<String>): Pair<List<String>, List<String>> {
        val errors = mutableListOf<String>()
        val valid = apps.filter { name ->
            when {
                name.isBlank() -> false.also { errors += "$ALLOWED_APPS:empty" }
                !isValidPackageName(name) -> false.also { errors += "$ALLOWED_APPS:invalid_name:$name" }
                else -> true
            }
        }.distinct()
        return valid to errors
    }

    private companion object {
        const val REPORTED_QOS = 1
        const val ALLOWED_APPS = "allowedApps"
        const val WORK_HOURS = "workHours"
    }
}
