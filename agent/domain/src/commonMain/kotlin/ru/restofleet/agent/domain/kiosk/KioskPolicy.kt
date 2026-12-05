package ru.restofleet.agent.domain.kiosk

import ru.restofleet.agent.domain.capability.Capabilities
import ru.restofleet.agent.domain.model.KioskSpec
import ru.restofleet.shared.shadow.isValidPackageName

/** Действие с киоском по `desired.kiosk`. */
sealed interface KioskDecision {
    /** Войти в lock task с [pkg] (и страницей [url]). */
    data class Enter(val pkg: String, val url: String?) : KioskDecision

    /** Выйти из lock task. */
    data object Exit : KioskDecision

    /** Ничего не делать. */
    data object None : KioskDecision

    /** Применить нельзя: [code] уходит в `reported.errors`. */
    data class Error(val code: String) : KioskDecision
}

/**
 * Чистая таблица решений киоска (AG-52, ДМ10.3): желаемый киоск × Device Owner × текущий lock task.
 * - `kiosk` не задан — киоск не управляется (`None`), в том числе ручное закрепление экрана не трогается;
 * - вне Device Owner включённый киоск — `kiosk:requires_device_owner`, выключенный — `None` (выйти нечем);
 * - DO, включён: неверный пакет или адрес — ошибка, иначе вход, если lock task не идёт; идёт — `None` (какой пакет
 *   закреплён, система не сообщает; повторный вход не нужен);
 * - DO, выключен: идёт lock task — выход, иначе `None`.
 * Рабочие часы в решение не входят (реш. 701): киоск — режим устройства, а не смены, и должен восстанавливаться после
 * ночной перезагрузки.
 */
object KioskPolicy {
    const val REQUIRES_DEVICE_OWNER = "kiosk:requires_device_owner"
    const val INVALID_PACKAGE = "kiosk:invalid_package"
    const val INVALID_URL = "kiosk:invalid_url"

    fun decide(desired: KioskSpec?, deviceOwner: Boolean, lockTaskActive: Boolean): KioskDecision = when {
        desired == null -> KioskDecision.None
        !desired.enabled -> if (deviceOwner && lockTaskActive) KioskDecision.Exit else KioskDecision.None
        !deviceOwner -> KioskDecision.Error(REQUIRES_DEVICE_OWNER)
        !isValidPackageName(desired.pkg) -> KioskDecision.Error(INVALID_PACKAGE)
        desired.url != null && !Capabilities.isHttpsUrl(desired.url) -> KioskDecision.Error(INVALID_URL)
        lockTaskActive -> KioskDecision.None
        else -> KioskDecision.Enter(desired.pkg, desired.url)
    }
}
