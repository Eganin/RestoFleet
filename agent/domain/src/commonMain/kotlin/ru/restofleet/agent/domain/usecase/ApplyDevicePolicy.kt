package ru.restofleet.agent.domain.usecase

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import ru.restofleet.agent.domain.capability.AgentMode
import ru.restofleet.agent.domain.kiosk.KioskDecision
import ru.restofleet.agent.domain.kiosk.KioskPolicy
import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.model.KioskSpec
import ru.restofleet.agent.domain.port.CapabilitiesSource
import ru.restofleet.agent.domain.port.DeviceAdmin
import ru.restofleet.agent.domain.port.LocalTimeSource
import ru.restofleet.shared.kernel.DomainError
import ru.restofleet.shared.kernel.Outcome
import kotlin.coroutines.cancellation.CancellationException

/**
 * Политики устройства из `desired` (AG-52, ДМ10.3); возвращает коды для `reported.errors`.
 * - `timezone` неизвестен — `timezone:unknown` (рабочие часы тогда считаются открытыми, реш. 701);
 * - `allowedApps` задан: Device Owner — allowlist lock task = список плюс пакет включённого киоска (агент добавляет
 *   адаптер); пока lock task активен, текущие пакеты списка сохраняются (RV-10, реш. 778: `lock_task <pkg>`
 *   вне `desired.kiosk` не снимается повтором `desired`), сужение — после выхода; иначе
 *   `allowedApps:requires_device_owner`; отказ порта — `allowedApps:<код>`;
 * - `kiosk` — по таблице [KioskPolicy]: вход, выход, ошибка; отказ порта — `kiosk:<код>`.
 * Сбой источника возможностей или порта изолируется (канон 78): `device_policy:exception:<Класс>`.
 */
class ApplyDevicePolicy(
    private val caps: CapabilitiesSource,
    private val admin: DeviceAdmin,
    private val localTime: LocalTimeSource,
) {
    @Suppress("TooGenericExceptionCaught") // изоляция сбоя порта (канон 78)
    suspend operator fun invoke(shadow: DesiredShadow): List<String> {
        val errors = mutableListOf<String>()
        try {
            if (shadow.timezone != null && localTime.now(shadow.timezone) == null) errors += TIMEZONE_UNKNOWN
            val current = caps.current()
            val owner = current.mode == AgentMode.DEVICE_OWNER
            shadow.allowedApps?.let { allowed ->
                errors += allowlist(owner, allowed, shadow.kiosk, current.kioskActive)
            }
            errors += kiosk(KioskPolicy.decide(shadow.kiosk, owner, current.kioskActive))
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            errors += exception(e)
        } catch (e: Exception) {
            errors += exception(e)
        }
        return errors
    }

    private suspend fun allowlist(
        owner: Boolean,
        allowed: List<String>,
        kiosk: KioskSpec?,
        lockTaskActive: Boolean,
    ): List<String> {
        if (!owner) return listOf(ALLOWED_APPS_REQUIRES_DEVICE_OWNER)
        val kept = if (lockTaskActive) admin.lockTaskPackages() else emptyList()
        val packages = (allowed + listOfNotNull(kiosk?.takeIf { it.enabled }?.pkg) + kept).distinct()
        return listOfNotNull(admin.setLockTaskPackages(packages).failureCode()?.let { "$ALLOWED_APPS:$it" })
    }

    private suspend fun kiosk(decision: KioskDecision): List<String> {
        val result = when (decision) {
            is KioskDecision.Enter -> admin.startLockTask(decision.pkg, decision.url)
            KioskDecision.Exit -> admin.stopLockTask()
            KioskDecision.None -> null
            is KioskDecision.Error -> return listOf(decision.code)
        }
        return listOfNotNull(result?.failureCode()?.let { "$KIOSK:$it" })
    }

    private fun Outcome<Unit, DomainError>.failureCode(): String? = (this as? Outcome.Failure)?.error?.code

    private fun exception(e: Exception) = "device_policy:exception:${e::class.simpleName ?: "Unknown"}"

    companion object {
        const val TIMEZONE_UNKNOWN = "timezone:unknown"
        const val ALLOWED_APPS_REQUIRES_DEVICE_OWNER = "allowedApps:requires_device_owner"
        private const val ALLOWED_APPS = "allowedApps"
        private const val KIOSK = "kiosk"
    }
}
